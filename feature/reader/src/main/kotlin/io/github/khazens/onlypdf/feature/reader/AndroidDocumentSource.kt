package io.github.khazens.onlypdf.feature.reader

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.Os
import android.widget.Toast
import androidx.core.content.FileProvider
import io.github.khazens.onlypdf.core.data.ThumbnailStore
import io.github.khazens.onlypdf.core.pdf.PdfDocument
import io.github.khazens.onlypdf.core.pdf.PdfOpener
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class AndroidDocumentSource internal constructor(
    private val context: Context,
    private val thumbnails: ThumbnailStore,
    private val files: UriFiles,
) : DocumentSource {

    constructor(context: Context, thumbnails: ThumbnailStore) :
        this(context, thumbnails, ResolverFiles(context.contentResolver))

    private val resolver: ContentResolver get() = context.contentResolver
    private val safeWriter = SafeWriter(File(context.filesDir, BACKUP_FOLDER), files)

    /**
     * Opening waits for a running save, so a file saved while leaving the reader
     * is never read half written when it is opened again right away.
     */
    private val fileLock = Mutex()

    /**
     * Files we may write back to are opened from a private copy. Otherwise MuPDF
     * would still be reading the original while saving overwrites it. The copy is
     * deleted right after opening; the open file handle keeps it readable.
     */
    override suspend fun open(uri: Uri, password: String?): OpenedFile = fileLock.withLock {
        val working = withContext(Dispatchers.IO) { if (isWritable(uri)) copyToWorkingFile(uri) else null }
        if (working == null) {
            // Read-only, or no room for the private copy. MuPDF then reads the file
            // itself, so notes must never be written back to it: they go to a copy.
            return@withLock OpenedFile(PdfOpener.open(context, uri, password), canWriteBack = false)
        }
        try {
            OpenedFile(PdfOpener.open(working, password), canWriteBack = true)
        } finally {
            working.delete()
        }
    }

    override fun displayName(uri: Uri): String {
        val fromProvider = try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } catch (e: RuntimeException) {
            // Some providers throw for unsupported columns or revoked permissions.
            null
        }
        return fromProvider?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "document.pdf"
    }

    override fun saveThumbnail(uri: Uri, bitmap: Bitmap) {
        thumbnails.save(uri.toString(), bitmap)
    }

    override fun hasThumbnail(uri: Uri): Boolean = thumbnails.fileFor(uri.toString()).exists()

    private fun isWritable(uri: Uri): Boolean = when (uri.scheme) {
        ContentResolver.SCHEME_FILE -> uri.path?.let { File(it).canWrite() } == true
        ContentResolver.SCHEME_CONTENT -> try {
            // Opening for read/write does not change the file; it only checks access.
            resolver.openFileDescriptor(uri, "rw")?.close() != null
        } catch (e: Exception) {
            // Read-only grants throw SecurityException, some providers others.
            false
        }
        else -> false
    }

    override suspend fun save(document: PdfDocument, target: Uri?, displayName: String): SaveResult =
        fileLock.withLock { saveLocked(document, target, displayName) }

    private suspend fun saveLocked(document: PdfDocument, target: Uri?, displayName: String): SaveResult =
        withContext(Dispatchers.IO) {
            val temp = tempFile(SAVE_FOLDER, "out.pdf")
            try {
                val revision = document.annotator.saveTo(temp) ?: return@withContext SaveResult.Failed
                if (target != null && safeWriter.replace(target, temp)) {
                    document.annotator.markSaved(revision)
                    return@withContext SaveResult.Saved
                }
                // The original is untouched; keep the notes in a copy instead.
                val copy = saveCopy(temp, displayName) ?: return@withContext SaveResult.Failed
                document.annotator.markSaved(revision)
                copy
            } finally {
                temp.delete()
            }
        }

    override suspend fun saveAs(document: PdfDocument, destination: Uri): Boolean = fileLock.withLock {
        saveAsLocked(document, destination)
    }

    private suspend fun saveAsLocked(document: PdfDocument, destination: Uri): Boolean = withContext(Dispatchers.IO) {
        val temp = tempFile(SAVE_FOLDER, "save-as.pdf")
        try {
            val revision = document.annotator.saveTo(temp) ?: return@withContext false
            // The user may have picked an existing file, so protect it like the original.
            safeWriter.replace(destination, temp).also { if (it) document.annotator.markSaved(revision) }
        } finally {
            temp.delete()
        }
    }

    override suspend fun shareableCopy(document: PdfDocument, displayName: String): Uri? = withContext(Dispatchers.IO) {
        val file = tempFile(SHARE_FOLDER, safeFileName(displayName))
        document.annotator.saveTo(file) ?: return@withContext null
        FileProvider.getUriForFile(context, context.packageName + ".files", file)
    }

    override fun persistPermission(uri: Uri): Boolean {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        return try {
            resolver.takePersistableUriPermission(uri, flags)
            true
        } catch (e: SecurityException) {
            false
        }
    }

    override fun announce(result: SaveResult) = showMessage(
        when (result) {
            SaveResult.Saved -> context.getString(R.string.reader_saved)
            is SaveResult.SavedCopy -> context.getString(R.string.reader_saved_copy, result.location)
            SaveResult.Failed -> context.getString(R.string.reader_save_failed)
        },
    )

    /**
     * Run once when the app starts: puts back originals of saves the app was
     * killed in, and deletes temporary files nobody uses any more.
     */
    suspend fun startUp() = fileLock.withLock {
        withContext(Dispatchers.IO) {
            safeWriter.recover { backup, target ->
                // The original can't be put back (e.g. the permission is gone): give the user the old version.
                val name = displayName(target)
                val copy = saveCopy(backup, name) ?: return@recover false
                showMessage(context.getString(R.string.reader_recovered_copy, name, copy.location))
                true
            }
            cleanTempFiles(System.currentTimeMillis())
        }
    }

    /** Deletes leftovers of earlier runs. Must not run while a document is being opened or saved. */
    internal fun cleanTempFiles(now: Long) {
        for (folder in listOf(WORKING_FOLDER, SAVE_FOLDER, PdfOpener.PIPE_FOLDER)) {
            File(context.cacheDir, folder).deleteRecursively()
        }
        // A shared copy may still be read by the app it was sent to, so only old ones go.
        File(context.cacheDir, SHARE_FOLDER).listFiles().orEmpty()
            .filter { now - it.lastModified() > SHARE_MAX_AGE_MS }
            .forEach { it.delete() }
    }

    /** A private copy of [uri], or null (and no partial file left) if copying failed. */
    internal fun copyToWorkingFile(uri: Uri): File? {
        val file = tempFile(WORKING_FOLDER, "${System.nanoTime()}.pdf")
        return try {
            files.openInput(uri).use { input -> file.outputStream().use { input.copyTo(it) } }
            file
        } catch (e: Exception) {
            // Disk full, I/O error, revoked permission or a provider failing in its own way.
            file.delete()
            null
        }
    }

    /** Writes [file] to a new, empty [uri]. False if that failed. */
    private fun writeNew(uri: Uri, file: File): Boolean = try {
        files.openOutput(uri).use { out -> file.inputStream().use { it.copyTo(out) } }
        true
    } catch (e: Exception) {
        // SecurityException, FileNotFoundException, IOException (disk full)...
        false
    }

    /** Saves a copy where the user can find it: Documents/OnlyPDF. */
    private fun saveCopy(file: File, displayName: String): SaveResult.SavedCopy? = try {
        val name = safeFileName(displayName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$COPY_FOLDER")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            when {
                uri == null -> null
                !writeNew(uri, file) -> {
                    resolver.delete(uri, null, null)
                    null
                }
                else -> {
                    val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                    resolver.update(uri, done, null, null)
                    SaveResult.SavedCopy(uri, "${Environment.DIRECTORY_DOCUMENTS}/$COPY_FOLDER")
                }
            }
        } else {
            // Before Android 10 public folders need a storage permission, so use the app's own folder.
            context.getExternalFilesDir(COPY_FOLDER)?.let { folder ->
                val target = uniqueFile(folder, name)
                if (writeNew(Uri.fromFile(target), file)) {
                    SaveResult.SavedCopy(Uri.fromFile(target), folder.path)
                } else {
                    target.delete()
                    null
                }
            }
        }
    } catch (e: Exception) {
        // MediaStore may refuse the insert, e.g. when storage is not available.
        null
    }

    private fun showMessage(text: String) {
        Handler(Looper.getMainLooper()).post { Toast.makeText(context, text, Toast.LENGTH_LONG).show() }
    }

    private fun tempFile(folder: String, name: String): File =
        File(context.cacheDir, folder).apply { mkdirs() }.resolve(name)

    private fun uniqueFile(folder: File, name: String): File {
        val base = name.removeSuffix(".pdf")
        return generateSequence(0) { it + 1 }
            .map { if (it == 0) File(folder, name) else File(folder, "$base ($it).pdf") }
            .first { !it.exists() }
    }

    private companion object {
        const val COPY_FOLDER = "OnlyPDF"
        const val BACKUP_FOLDER = "save-backup"
        const val WORKING_FOLDER = "working"
        const val SAVE_FOLDER = "save"
        const val SHARE_FOLDER = "share"
        const val SHARE_MAX_AGE_MS = 24 * 60 * 60 * 1000L

        fun safeFileName(name: String): String {
            val cleaned = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "document" }
            return if (cleaned.endsWith(".pdf", ignoreCase = true)) cleaned else "$cleaned.pdf"
        }
    }
}

/** [UriFiles] backed by the content resolver, for both `content://` and `file://` uris. */
internal class ResolverFiles(private val resolver: ContentResolver) : UriFiles {

    override fun openInput(uri: Uri): InputStream = if (uri.scheme == ContentResolver.SCHEME_FILE) {
        FileInputStream(File(requireNotNull(uri.path)))
    } else {
        resolver.openInputStream(uri) ?: throw FileNotFoundException("No input stream for $uri")
    }

    override fun openOutput(uri: Uri): OutputStream {
        if (uri.scheme == ContentResolver.SCHEME_FILE) return FileOutputStream(File(requireNotNull(uri.path)))
        // "wt" truncates, so a shorter PDF does not leave old bytes at the end.
        val truncating = try {
            resolver.openOutputStream(uri, "wt")
        } catch (e: FileNotFoundException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: UnsupportedOperationException) {
            null
        }
        return truncating ?: openAndTruncate(uri)
    }

    /** For providers that reject "wt": open with "w" and truncate the file ourselves. */
    private fun openAndTruncate(uri: Uri): OutputStream {
        val descriptor = resolver.openFileDescriptor(uri, "w") ?: throw FileNotFoundException("Can't write $uri")
        try {
            Os.ftruncate(descriptor.fileDescriptor, 0)
        } catch (e: ErrnoException) {
            // A pipe can't be truncated. The size check after writing notices old bytes left behind.
        }
        return ParcelFileDescriptor.AutoCloseOutputStream(descriptor)
    }

    override fun size(uri: Uri): Long = try {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            File(requireNotNull(uri.path)).length()
        } else {
            resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1
        }
    } catch (e: Exception) {
        -1
    }
}
