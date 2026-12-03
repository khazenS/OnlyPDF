package io.github.khazens.onlypdf.feature.reader

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import io.github.khazens.onlypdf.core.data.ThumbnailStore
import io.github.khazens.onlypdf.core.pdf.OpenResult
import io.github.khazens.onlypdf.core.pdf.PdfOpener

class AndroidDocumentSource(private val context: Context, private val thumbnails: ThumbnailStore) : DocumentSource {

    override suspend fun open(uri: Uri, password: String?): OpenResult = PdfOpener.open(context, uri, password)

    override fun displayName(uri: Uri): String {
        val fromProvider = try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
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
}
