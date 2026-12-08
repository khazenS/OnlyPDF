package io.github.khazens.onlypdf.core.data

import android.graphics.Bitmap
import android.os.Build
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Keeps small first-page previews of recent documents as files in app storage. */
class ThumbnailStore(private val directory: File) {

    fun fileFor(uri: String): File = File(directory, sha1(uri) + ".webp")

    /** Stores [bitmap] as the preview of [uri]. False if it could not be written, e.g. the disk is full. */
    fun save(uri: String, bitmap: Bitmap): Boolean {
        val target = fileFor(uri)
        // Write to a temp file first so a crash never leaves a half written thumbnail.
        val temp = File(directory, target.name + ".tmp")
        return try {
            directory.mkdirs()
            val written = temp.outputStream().use { bitmap.compress(webpFormat(), QUALITY, it) }
            written && temp.renameTo(target)
        } catch (e: IOException) {
            false
        } finally {
            temp.delete()
        }
    }

    /** Lets the preview of [from] be used for [to], e.g. when notes were saved to a copy. */
    fun move(from: String, to: String) {
        val source = fileFor(from)
        if (source.exists()) source.renameTo(fileFor(to))
    }

    fun delete(uri: String) {
        fileFor(uri).delete()
    }

    private fun sha1(text: String): String = MessageDigest.getInstance("SHA-1")
        .digest(text.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private companion object {
        const val QUALITY = 80

        /** WEBP_LOSSY only exists from Android 11; before that the old WEBP constant is lossy too. */
        @Suppress("DEPRECATION")
        fun webpFormat(): Bitmap.CompressFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }
    }
}
