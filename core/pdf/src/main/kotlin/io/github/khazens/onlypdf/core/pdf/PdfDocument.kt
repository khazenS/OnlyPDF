package io.github.khazens.onlypdf.core.pdf

import android.graphics.Bitmap
import com.artifex.mupdf.fitz.Cookie
import com.artifex.mupdf.fitz.DisplayList
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.Outline
import com.artifex.mupdf.fitz.Point
import com.artifex.mupdf.fitz.Quad
import com.artifex.mupdf.fitz.Rect
import com.artifex.mupdf.fitz.StructuredText
import com.artifex.mupdf.fitz.android.AndroidDrawDevice
import java.io.Closeable
import java.util.concurrent.Executors
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * An opened PDF document.
 *
 * MuPDF documents are not thread safe, so every call runs on one private
 * background thread. All public functions are safe to call from any thread.
 */
class PdfDocument internal constructor(
    internal val document: Document,
    private val source: Closeable,
    /** Size of every page in points, loaded once when the document is opened. */
    val pageSizes: List<PageSize>,
) : Closeable,
    PdfTextSource {

    private val executor = Executors.newSingleThreadExecutor { Thread(it, "pdf-worker") }
    private val dispatcher = executor.asCoroutineDispatcher()

    @Volatile
    private var closed = false

    override val pageCount: Int get() = pageSizes.size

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
        val abort = RenderAbort()
        return try {
            coroutineScope {
                // Stops MuPDF early when the caller no longer needs this render (e.g. a
                // tile that scrolled away), so the worker is free for the next one.
                val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        abort.abort()
                    }
                }
                try {
                    renderOnWorker(pageIndex, bitmap, scale, left, top, abort)
                } finally {
                    watcher.cancel()
                }
            }
        } catch (e: CancellationException) {
            // The worker rejects new tasks once the document is closed. Only a real
            // cancellation of the caller should propagate.
            if (closed && currentCoroutineContext().isActive) false else throw e
        }
    }

    private suspend fun renderOnWorker(
        pageIndex: Int,
        bitmap: Bitmap,
        scale: Float,
        left: Int,
        top: Int,
        abort: RenderAbort,
    ): Boolean = withContext(dispatcher) {
        if (closed || abort.aborted) return@withContext false
        ensureActive()
        val cookie = abort.start()
        var device: AndroidDrawDevice? = null
        try {
            val list = displayListOf(pageIndex)
            device = AndroidDrawDevice(bitmap, left, top)
            // Only the part of the page inside the bitmap is drawn (device pixels).
            val right = left + bitmap.width
            val bottom = top + bitmap.height
            val area = Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
            list.run(device, Matrix(scale), area, cookie)
            device.close()
            // An aborted run returns normally but leaves the bitmap half drawn.
            !abort.aborted
        } catch (e: RuntimeException) {
            // MuPDF reports damaged pages as RuntimeException.
            false
        } finally {
            device?.destroy()
            abort.finish()
        }
    }

    // Recorded drawing commands of recently drawn pages (worker thread only). Drawing
    // a tile from them skips parsing the page's content again, which is what makes
    // zoomed-in tiles of dense pages slow. Most recently used last.
    private val displayLists = object : LinkedHashMap<Int, DisplayList>(MAX_DISPLAY_LISTS + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, DisplayList>): Boolean {
            if (size <= MAX_DISPLAY_LISTS) return false
            eldest.value.destroy()
            return true
        }
    }

    private fun displayListOf(pageIndex: Int): DisplayList {
        displayLists[pageIndex]?.let { return it }
        val page = document.loadPage(pageIndex)
        val list = try {
            page.toDisplayList()
        } finally {
            page.destroy()
        }
        displayLists[pageIndex] = list
        return list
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

    /** Adding, removing and saving annotations (notes). */
    val annotator: PdfAnnotator = PdfAnnotator(this)

    /** The table of contents, or an empty list if the document has none. */
    suspend fun outline(): List<OutlineItem> = onWorker(emptyList()) {
        document.loadOutline()?.map { it.toItem() } ?: emptyList()
    }

    /** Finds [query] on one page, ignoring case (Turkish letters included). One hit per match. */
    override suspend fun search(pageIndex: Int, query: String): List<SearchHit> = onWorker(emptyList()) {
        if (query.isBlank()) return@onWorker emptyList()
        // Page.search is used on purpose: StructuredText.search crashes in MuPDF 1.28's JNI layer.
        val page = document.loadPage(pageIndex)
        val results = try {
            page.search(query.trim()).orEmpty()
        } finally {
            page.destroy()
        }
        results.map { quads -> SearchHit(pageIndex, quads.map { it.toPdfRect(pageIndex) }) }
    }

    override suspend fun links(pageIndex: Int): List<PdfLink> = onWorker(emptyList()) {
        val page = document.loadPage(pageIndex)
        try {
            page.links.orEmpty().mapNotNull { link ->
                val bounds = link.bounds.toPdfRect(pageIndex)
                val uri = link.uri ?: return@mapNotNull null
                if (link.isExternal) {
                    PdfLink.External(bounds, uri)
                } else {
                    val target = document.pageNumberFromLocation(document.resolveLink(link))
                    if (target in 0 until pageCount) PdfLink.Internal(bounds, target) else null
                }
            }
        } finally {
            page.destroy()
        }
    }

    /**
     * Selects the text between two points on a page, like dragging a finger over it.
     * With [words] true the selection snaps to whole words (used for long press).
     */
    override suspend fun selectText(pageIndex: Int, from: PdfPoint, to: PdfPoint, words: Boolean): TextSelection? =
        onWorker(null) {
            val text = textOf(pageIndex)
            val origin = pageOrigin(pageIndex)
            var a = Point(from.x + origin.x, from.y + origin.y)
            var b = Point(to.x + origin.x, to.y + origin.y)
            if (words) {
                val snapped = text.snapSelection(a, b, StructuredText.SELECT_WORDS) ?: return@onWorker null
                a = Point(snapped.ul_x, snapped.ul_y)
                b = Point(snapped.lr_x, snapped.lr_y)
            }
            val copied = text.copy(a, b)
            if (copied.isNullOrBlank()) return@onWorker null
            TextSelection(pageIndex, copied, text.highlight(a, b).map { it.toPdfRect(pageIndex) })
        }

    /** Text of a whole page, used for tests and "select all". */
    suspend fun pageText(pageIndex: Int): String = onWorker("") { textOf(pageIndex).asText() }

    /** Runs [block] on the worker thread; returns [fallback] if the document is closed or damaged. */
    internal suspend fun <T> onWorker(fallback: T, block: () -> T): T {
        if (closed) return fallback
        return try {
            withContext(dispatcher) {
                if (closed) fallback else block()
            }
        } catch (e: CancellationException) {
            if (closed && currentCoroutineContext().isActive) fallback else throw e
        } catch (e: RuntimeException) {
            fallback
        }
    }

    // Cache of the last page's text: selecting by dragging asks for the same page many times.
    private var cachedText: Pair<Int, StructuredText>? = null

    /**
     * Forgets cached page text and recorded drawings after an edit, so new
     * annotations show up. Must run on the worker.
     */
    internal fun clearTextCache() {
        cachedText?.second?.destroy()
        cachedText = null
        displayLists.values.forEach { it.destroy() }
        displayLists.clear()
    }

    private fun textOf(pageIndex: Int): StructuredText {
        cachedText?.let { (index, text) -> if (index == pageIndex) return text }
        val page = document.loadPage(pageIndex)
        val text = try {
            page.toStructuredText()
        } finally {
            page.destroy()
        }
        cachedText?.second?.destroy()
        cachedText = pageIndex to text
        return text
    }

    // Page origins never change (annotations do not move the page box). Worker thread only.
    private val origins = HashMap<Int, Point>()

    /** MuPDF page coordinates may not start at (0, 0); ours always do. Must run on the worker. */
    internal fun pageOrigin(pageIndex: Int): Point = origins.getOrPut(pageIndex) {
        val page = document.loadPage(pageIndex)
        try {
            page.bounds.let { Point(it.x0, it.y0) }
        } finally {
            page.destroy()
        }
    }

    private fun Quad.toPdfRect(pageIndex: Int): PdfRect = toRect().toPdfRect(pageIndex)

    internal fun Rect.toPdfRect(pageIndex: Int): PdfRect {
        val origin = pageOrigin(pageIndex)
        return PdfRect(x0 - origin.x, y0 - origin.y, x1 - origin.x, y1 - origin.y)
    }

    private fun Outline.toItem(): OutlineItem {
        val page = try {
            document.pageNumberFromLocation(document.resolveLink(this)).takeIf { it in 0 until pageCount }
        } catch (e: RuntimeException) {
            null
        }
        return OutlineItem(title.orEmpty().trim(), page, down?.map { it.toItem() } ?: emptyList())
    }

    /**
     * Lets a cancelled caller stop a running render. MuPDF's cookie is made for
     * this: abort() only sets a flag that the drawing code checks, so it is the
     * one MuPDF call made from another thread. The lock makes sure the cookie is
     * never aborted after the worker destroyed it.
     */
    private class RenderAbort {
        private var cookie: Cookie? = null

        @Volatile
        var aborted = false
            private set

        @Synchronized
        fun start(): Cookie = Cookie().also { cookie = it }

        @Synchronized
        fun abort() {
            aborted = true
            cookie?.abort()
        }

        @Synchronized
        fun finish() {
            cookie?.destroy()
            cookie = null
        }
    }

    private companion object {
        /** Enough for the visible pages; each list holds one page's parsed drawing commands. */
        const val MAX_DISPLAY_LISTS = 4
    }

    /** Releases native memory. Waits for any running render to finish first. */
    override fun close() {
        if (closed) return
        closed = true
        executor.execute {
            clearTextCache()
            document.destroy()
            source.close()
        }
        executor.shutdown()
    }
}
