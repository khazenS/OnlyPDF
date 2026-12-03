package io.github.khazens.onlypdf.core.pdf

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.artifex.mupdf.fitz.Document
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Opens PDF files from content URIs or local files. */
object PdfOpener {

    private const val PDF_MAGIC = "application/pdf"

    /** A4 in points, used when a single page's size cannot be read. */
    private val FALLBACK_PAGE_SIZE = PageSize(595f, 842f)

    suspend fun open(context: Context, uri: Uri, password: String? = null): OpenResult = open(password) {
        if (uri.scheme == "file") {
            ParcelFileDescriptor.open(File(requireNotNull(uri.path)), ParcelFileDescriptor.MODE_READ_ONLY)
        } else {
            context.contentResolver.openFileDescriptor(uri, "r")
                ?: throw IOException("No file descriptor for $uri")
        }
    }

    suspend fun open(file: File, password: String? = null): OpenResult = open(password) {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private suspend fun open(password: String?, openDescriptor: () -> ParcelFileDescriptor): OpenResult =
        withContext(Dispatchers.IO) {
            val descriptor = try {
                openDescriptor()
            } catch (e: IOException) {
                return@withContext OpenResult.Failure(OpenResult.Reason.UNREADABLE, e)
            } catch (e: SecurityException) {
                return@withContext OpenResult.Failure(OpenResult.Reason.UNREADABLE, e)
            }

            val input = FileInputStream(descriptor.fileDescriptor)
            val source = java.io.Closeable {
                input.close()
                descriptor.close()
            }

            val document = try {
                Document.openDocument(ChannelInputStream(input.channel), PDF_MAGIC)
            } catch (e: RuntimeException) {
                source.close()
                return@withContext OpenResult.Failure(OpenResult.Reason.INVALID, e)
            }

            try {
                if (document.needsPassword()) {
                    val unlocked = password != null && document.authenticatePassword(password)
                    if (!unlocked) {
                        document.destroy()
                        source.close()
                        return@withContext OpenResult.PasswordRequired(wrongPassword = password != null)
                    }
                }

                val pageCount = document.countPages()
                if (pageCount <= 0) {
                    document.destroy()
                    source.close()
                    return@withContext OpenResult.Failure(OpenResult.Reason.EMPTY)
                }

                OpenResult.Success(PdfDocument(document, source, readPageSizes(document, pageCount)))
            } catch (e: RuntimeException) {
                document.destroy()
                source.close()
                OpenResult.Failure(OpenResult.Reason.INVALID, e)
            }
        }

    private fun readPageSizes(document: Document, pageCount: Int): List<PageSize> = List(pageCount) { index ->
        try {
            val page = document.loadPage(index)
            val bounds = page.bounds
            page.destroy()
            val size = PageSize(bounds.x1 - bounds.x0, bounds.y1 - bounds.y0)
            if (size.width > 0f && size.height > 0f) size else FALLBACK_PAGE_SIZE
        } catch (e: RuntimeException) {
            FALLBACK_PAGE_SIZE
        }
    }
}
