package io.github.khazens.onlypdf.core.data

import android.graphics.Bitmap
import java.io.File
import java.security.MessageDigest

/** Keeps small first-page previews of recent documents as files in app storage. */
class ThumbnailStore(private val directory: File) {

    fun fileFor(uri: String): File = File(directory, sha1(uri) + ".webp")

    fun save(uri: String, bitmap: Bitmap) {
        directory.mkdirs()
        val target = fileFor(uri)
        // Write to a temp file first so a crash never leaves a half written thumbnail.
        val temp = File(directory, target.name + ".tmp")
        temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 80, it) }
        temp.renameTo(target)
    }

    fun delete(uri: String) {
        fileFor(uri).delete()
    }

    private fun sha1(text: String): String = MessageDigest.getInstance("SHA-1")
        .digest(text.toByteArray())
        .joinToString("") { "%02x".format(it) }
}
