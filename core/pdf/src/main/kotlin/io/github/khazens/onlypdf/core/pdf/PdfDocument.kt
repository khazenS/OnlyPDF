package io.github.khazens.onlypdf.core.pdf

import android.graphics.Bitmap
import com.artifex.mupdf.fitz.Cookie
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.android.AndroidDrawDevice
import java.io.Closeable
import java.util.concurrent.Executors
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * An opened PDF document.
 *
 * MuPDF documents are not thread safe, so every call runs on one private
 * background thread. All public functions are safe to call from any thread.
 */
class PdfDocument internal constructor(
    private val document: Document,
    private val source: Closeable,
    /** Size of every page in points, loaded once when the document is opened. */
    val pageSizes: List<PageSize>,
) : Closeable {

    private val executor = Executors.newSingleThreadExecutor { Thread(it, "pdf-worker") }
    private val dispatcher = executor.asCoroutineDispatcher()

    @Volatile
    private var closed = false

    val pageCount: Int get() = pageSizes.size

    /**
     * Draws part of a page into [bitmap].
     *
     * The page is scaled by [scale] (bitmap pixels per PDF point). [left] and [top]
     * are the position of the bitmap's top-left corner inside the scaled page, which
     * makes it possible to render a single tile of a zoomed-in page.
     *
     * Returns false if the document was closed or the page could not be drawn.
     */
    suspend fun renderInto(pageIndex: Int, bitmap: Bitmap, scale: Float, left: Int = 0, top: Int = 0): Boolean {
        require(pageIndex in 0 until pageCount) { "Page $pageIndex out of range 0 until $pageCount" }
        require(bitmap.config == Bitmap.Config.ARGB_8888) { "Bitmap must be ARGB_8888" }
        if (closed) return false
        return try {
            renderOnWorker(pageIndex, bitmap, scale, left, top)
        } catch (e: CancellationException) {
            // The worker rejects new tasks once the document is closed. Only a real
            // cancellation of the caller should propagate.
            if (closed && currentCoroutineContext().isActive) false else throw e
        }
    }

    private suspend fun renderOnWorker(pageIndex: Int, bitmap: Bitmap, scale: Float, left: Int, top: Int): Boolean =
        withContext(dispatcher) {
            if (closed) return@withContext false
            ensureActive()
            val page = try {
                document.loadPage(pageIndex)
            } catch (e: RuntimeException) {
                // MuPDF reports damaged pages as RuntimeException.
                return@withContext false
            }
            val device = AndroidDrawDevice(bitmap, left, top)
            val cookie = Cookie()
            try {
                page.run(device, Matrix(scale), cookie)
                device.close()
                true
            } catch (e: RuntimeException) {
                false
            } finally {
                device.destroy()
                cookie.destroy()
                page.destroy()
            }
        }

    /** Renders a whole page so that it is [widthPx] pixels wide. */
    suspend fun renderPage(pageIndex: Int, widthPx: Int): Bitmap? {
        require(widthPx > 0) { "widthPx must be positive" }
        val size = pageSizes[pageIndex]
        val scale = widthPx / size.width
        val heightPx = (size.height * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.WHITE)
        return if (renderInto(pageIndex, bitmap, scale)) {
            bitmap
        } else {
            bitmap.recycle()
            null
        }
    }

    /** Releases native memory. Waits for any running render to finish first. */
    override fun close() {
        if (closed) return
        closed = true
        executor.execute {
            document.destroy()
            source.close()
        }
        executor.shutdown()
    }
}
