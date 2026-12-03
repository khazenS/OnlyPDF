package io.github.khazens.onlypdf

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri

/**
 * Tries to keep access to [uri] after the app restarts.
 *
 * Works for files picked with the system file picker. Files shared from other
 * apps usually only grant temporary access, so this returns false for them.
 */
fun ContentResolver.tryPersistPermission(uri: Uri): Boolean {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return false
    val readWrite = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    for (flags in listOf(readWrite, Intent.FLAG_GRANT_READ_URI_PERMISSION)) {
        try {
            takePersistableUriPermission(uri, flags)
            return true
        } catch (e: SecurityException) {
            // Not granted with these flags; try the next option.
        }
    }
    return false
}
