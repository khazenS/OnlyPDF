package io.github.khazens.onlypdf.feature.reader

import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Raw access to the bytes behind a uri, so tests can stand in for failing providers. */
internal interface UriFiles {
    fun openInput(uri: Uri): InputStream

    /** Opens [uri] for writing from the start. Old bytes past the new end may remain if the provider can't truncate. */
    fun openOutput(uri: Uri): OutputStream

    /** Size in bytes, or -1 if the provider does not say. */
    fun size(uri: Uri): Long
}

/**
 * Overwrites a document without risking it: the original bytes are copied to
 * [backupFolder] first and put back if writing fails or the result has the
 * wrong size. If the app dies while writing, [recover] handles the leftover
 * backup on the next start.
 */
internal class SafeWriter(private val backupFolder: File, private val files: UriFiles) {

    /** Replaces the content of [target] with [file]. False if [target] was left as it was. */
    fun replace(target: Uri, file: File): Boolean {
        val id = System.nanoTime().toString()
        val backup = File(backupFolder, "$id.pdf")
        val info = File(backupFolder, "$id.info")
        // Without a complete backup the original is never touched.
        if (!makeBackup(target, file.length(), backup, info)) return false
        val output = try {
            files.openOutput(target)
        } catch (e: Exception) {
            // Not writable (SecurityException, FileNotFoundException...): the original was not opened, so it is unchanged.
            null
        }
        val written = output != null &&
            try {
                output.use { out -> file.inputStream().use { it.copyTo(out) } }
                matchesSize(target, file.length())
            } catch (e: Exception) {
                // IOException (disk full, provider died), ...
                false
            }
        if (written || output == null || restore(backup, target)) {
            backup.delete()
            info.delete()
        }
        // If even restoring failed, the backup stays and [recover] tries again later.
        return written
    }

    /**
     * Handles backups of saves that never finished because the app was killed.
     * A finished write is kept; otherwise the original is put back. If that is
     * impossible (e.g. the permission is gone), [keep] gets the backup so the
     * user can still find the old version.
     */
    fun recover(keep: (backup: File, target: Uri) -> Boolean) {
        val leftovers = backupFolder.listFiles().orEmpty()
        for (info in leftovers.filter { it.extension == "info" }) {
            val backup = File(backupFolder, info.nameWithoutExtension + ".pdf")
            val lines = info.readLines()
            val target = lines.getOrNull(0)?.let(Uri::parse)
            val newSize = lines.getOrNull(1)?.toLongOrNull()
            val handled = when {
                target == null || newSize == null || !backup.exists() -> true
                safeSize(target) == newSize -> true
                restore(backup, target) -> true
                else -> keep(backup, target)
            }
            if (handled) {
                backup.delete()
                info.delete()
            }
        }
        // Backups whose description was never written were made before the original was touched.
        backupFolder.listFiles().orEmpty()
            .filter { it.extension != "info" && !File(backupFolder, it.nameWithoutExtension + ".info").exists() }
            .forEach { it.delete() }
    }

    /** Copies [target] to [backup], then records where it belongs in [info]. */
    private fun makeBackup(target: Uri, newSize: Long, backup: File, info: File): Boolean = try {
        backupFolder.mkdirs()
        files.openInput(target).use { input -> backup.outputStream().use { input.copyTo(it) } }
        // The description is written last and atomically: only a complete backup gets one.
        val temp = File(backupFolder, info.name + ".tmp")
        temp.writeText("$target\n$newSize\n")
        temp.renameTo(info) || throw IOException("Could not store backup description")
    } catch (e: Exception) {
        backup.delete()
        File(backupFolder, info.name + ".tmp").delete()
        false
    }

    private fun restore(backup: File, target: Uri): Boolean = try {
        write(backup, target)
        matchesSize(target, backup.length())
    } catch (e: Exception) {
        false
    }

    private fun write(file: File, target: Uri) {
        files.openOutput(target).use { out -> file.inputStream().use { it.copyTo(out) } }
    }

    /** Reopens [target] and checks it has [expected] bytes, i.e. it was written completely. */
    private fun matchesSize(target: Uri, expected: Long): Boolean {
        val size = files.size(target).takeIf { it >= 0 } ?: files.openInput(target).use { countBytes(it) }
        return size == expected
    }

    private fun safeSize(target: Uri): Long = try {
        files.size(target).takeIf { it >= 0 } ?: files.openInput(target).use { countBytes(it) }
    } catch (e: Exception) {
        -1
    }

    private fun countBytes(input: InputStream): Long {
        val buffer = ByteArray(BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return total
            total += read
        }
    }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
    }
}
