package io.github.khazens.onlypdf.feature.reader

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import io.github.khazens.onlypdf.core.data.ThumbnailStore
import io.github.khazens.onlypdf.core.pdf.OpenResult
import io.github.khazens.onlypdf.core.pdf.PdfDocument
import io.github.khazens.onlypdf.core.pdf.PdfOpener
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class AndroidDocumentSource(private val context: Context, private val thumbnails: ThumbnailStore) : DocumentSource {

    private val resolver: ContentResolver get() = context.contentResolver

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
    override suspend fun open(uri: Uri, password: String?): OpenResult = fileLock.withLock {
        val working = withContext(Dispatchers.IO) { if (isWritable(uri)) copyToWorkingFile(uri) else null }
            ?: return@withLock PdfOpener.open(context, uri, password)
        try {
            PdfOpener.open(working, password)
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

    override fun saveThumbnail(uri: Uri, bitmap: Bitmap) = thumbnails.save(uri.toString(), bitmap)

    override fun hasThumbnail(uri: Uri): Boolean = thumbnails.fileFor(uri.toString()).exists()

    override fun isWritable(uri: Uri): Boolean = when (uri.scheme) {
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
            val temp = tempFile("save", "out.pdf")
            val revision = document.annotator.saveTo(temp) ?: return@withContext SaveResult.Failed
            try {
                if (target != null && writeTo(target, temp)) {
                    document.annotator.markSaved(revision)
                    return@withContext SaveResult.Saved
                }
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
        val temp = tempFile("save", "save-as.pdf")
        try {
            val revision = document.annotator.saveTo(temp) ?: return@withContext false
            writeTo(destination, temp).also { if (it) document.annotator.markSaved(revision) }
        } finally {
            temp.delete()
        }
    }

    override suspend fun shareableCopy(document: PdfDocument, displayName: String): Uri? = withContext(Dispatchers.IO) {
        val file = tempFile("share", safeFileName(displayName))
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

    private fun copyToWorkingFile(uri: Uri): File? = try {
        val file = tempFile("working", "${System.nanoTime()}.pdf")
        resolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } } ?: return null
        file
    } catch (e: IOException) {
        null
    } catch (e: SecurityException) {
        null
    }

    /** Replaces the content of [uri] with [file]. False if the provider refuses. */
    private fun writeTo(uri: Uri, file: File): Boolean = try {
        val output = if (uri.scheme == ContentResolver.SCHEME_FILE) {
            FileOutputStream(File(requireNotNull(uri.path)))
        } else {
            // "wt" truncates, so a shorter PDF does not leave old bytes at the end.
            resolver.openOutputStream(uri, "wt")
        }
        output?.use { out -> file.inputStream().use { it.copyTo(out) } } != null
    } catch (e: Exception) {
        // SecurityException, FileNotFoundException, IOException, IllegalArgumentException...
        false
    }

    /** Saves a copy where the user can find it: Documents/OnlyPDF. */
    private fun saveCopy(file: File, displayName: String): SaveResult.SavedCopy? {
        val name = safeFileName(displayName)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$COPY_FOLDER")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: return null
            if (!writeTo(uri, file)) {
                resolver.delete(uri, null, null)
                return null
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            SaveResult.SavedCopy(uri, "${Environment.DIRECTORY_DOCUMENTS}/$COPY_FOLDER")
        } else {
            // Before Android 10 public folders need a storage permission, so use the app's own folder.
            val folder = context.getExternalFilesDir(COPY_FOLDER) ?: return null
            val target = uniqueFile(folder, name)
            if (!writeTo(Uri.fromFile(target), file)) return null
            SaveResult.SavedCopy(Uri.fromFile(target), folder.path)
        }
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

        fun safeFileName(name: String): String {
            val cleaned = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "document" }
            return if (cleaned.endsWith(".pdf", ignoreCase = true)) cleaned else "$cleaned.pdf"
        }
    }
}
