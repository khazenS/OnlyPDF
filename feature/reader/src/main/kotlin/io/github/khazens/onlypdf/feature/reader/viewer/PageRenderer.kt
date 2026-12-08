package io.github.khazens.onlypdf.feature.reader.viewer

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Renders page bitmaps in the background and keeps them in a memory-bounded cache.
 *
 * Every page has a "base" bitmap rendered at zoom 1, limited to [MAX_BASE_PIXELS]
 * so that a few pages always fit in memory. When the base is not sharp enough
 * (zoomed in, or a very wide screen), [TILE_SIZE] tiles are rendered for the
 * visible area only and drawn on top.
 * Call [update] whenever the viewport changes; it starts the renders that are
 * needed and cancels the ones that are no longer visible. Must be used from
 * the main thread.
 *
 * Bitmaps belong to one layout scale ([DocumentLayout.baseScale]). When it
 * changes (rotation, two-page view) tiles are dropped and bases are re-rendered.
 */
internal class PageRenderer(
    private val scope: CoroutineScope,
    private val maxCacheBytes: Int = defaultCacheBytes(),
    /** Draws part of a page into a bitmap, like [io.github.khazens.onlypdf.core.pdf.PdfDocument.renderInto]. */
    private val renderPage: suspend (page: Int, bitmap: Bitmap, scale: Float, left: Int, top: Int) -> Boolean,
) {
    /** [zoomKey] is 0 for base bitmaps and the rounded zoom for tiles. */
    data class Key(val page: Int, val zoomKey: Int, val tileX: Int = 0, val tileY: Int = 0)

    /** Number of cached tiles per zoom key, to find a fallback zoom level quickly. */
    private val tileCounts = HashMap<Int, Int>()

    private val cache = object : LruCache<Key, Bitmap>(maxCacheBytes) {
        override fun sizeOf(key: Key, value: Bitmap): Int = value.byteCount

        override fun entryRemoved(evicted: Boolean, key: Key, oldValue: Bitmap, newValue: Bitmap?) {
            if (key.zoomKey != BASE) countTile(key.zoomKey, -1)
        }
    }
    private val jobs = HashMap<Key, Job>()

    /** Layout scale the cached bitmaps were rendered for. */
    private var scale = 0f

    /**
     * Bitmaps of pages that were edited. They are still drawn until the new
     * version is ready, so the page does not flash empty after each pen stroke.
     */
    private val stale = HashMap<Key, Bitmap>()

    /** Document revision shown by each page's base bitmap (see [isShowing]). */
    private val shownRevision = HashMap<Int, Int>()
    private var latestRevision = 0

    /** Changes whenever a new bitmap is ready, so the viewer knows to redraw. */
    var version by mutableIntStateOf(0)
        private set

    fun base(page: Int): Bitmap? = cache.get(Key(page, BASE)) ?: stale[Key(page, BASE)]

    /** A tile, or null if it is not ready or was rendered for another layout than [layout]. */
    fun tile(key: Key, layout: DocumentLayout): Bitmap? =
        if (layout.baseScale != scale) null else cache.get(key) ?: stale[key]

    /**
     * Zoom key of the cached tiles closest to [zoomKey]. They are drawn while the
     * tiles of [zoomKey] are still rendering, e.g. right after a pinch, so the page
     * does not turn blurry in between. Much sharper levels are skipped: they
     * would need many small tiles to cover the screen.
     */
    fun fallbackZoomKey(zoomKey: Int): Int? {
        var best: Int? = null
        var bestDistance = Float.MAX_VALUE
        for (key in tileCounts.keys) {
            if (key == zoomKey || key > zoomKey * 2) continue
            val distance = abs(ln(key.toFloat() / zoomKey))
            if (distance < bestDistance) {
                best = key
                bestDistance = distance
            }
        }
        return best
    }

    /** True once the base bitmap of [page] includes all edits up to [revision]. */
    fun isShowing(page: Int, revision: Int): Boolean = (shownRevision[page] ?: 0) >= revision

    /**
     * Marks pages as out of date after an edit. [page] null means every page.
     * Old bitmaps stay visible until [update] has rendered new ones.
     */
    fun invalidate(page: Int?, revision: Int) {
        latestRevision = revision
        cache.snapshot().keys.filter { page == null || it.page == page }.forEach { key ->
            cache.remove(key)?.let { stale[key] = it }
        }
        jobs.keys.filter { page == null || it.page == page }.forEach { jobs.remove(it)?.cancel() }
    }

    fun update(viewport: Viewport, zooming: Boolean) {
        val layout = viewport.layout
        if (layout.baseScale != scale) {
            onScaleChanged()
            scale = layout.baseScale
        }
        // Leave headroom so new bitmaps never push out ones that are still needed.
        val needed = neededKeys(viewport, zooming, budgetBytes = (maxCacheBytes * 0.8f).toLong())

        jobs.keys.filter { it !in needed }.forEach { jobs.remove(it)?.cancel() }
        // Out of date bitmaps that are no longer on screen are not worth keeping.
        stale.keys.retainAll(needed.toSet())

        for (key in needed) {
            if (key in jobs || cache.get(key) != null) continue
            val revision = latestRevision
            jobs[key] = scope.launch {
                val bitmap = try {
                    render(key, layout)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A broken page must not take the app down; it just stays blank.
                    Log.w(TAG, "Could not render $key", e)
                    null
                }
                // A newer job may have replaced this one; leave that one alone.
                if (jobs[key] === coroutineContext.job) jobs.remove(key)
                if (bitmap != null && layout.baseScale == scale) {
                    if (key.zoomKey != BASE) countTile(key.zoomKey, +1)
                    cache.put(key, bitmap)
                    stale.remove(key)
                    if (key.zoomKey == BASE) shownRevision[key.page] = maxOf(shownRevision[key.page] ?: 0, revision)
                    version++
                }
            }
        }
    }

    fun clear() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        cache.evictAll()
        stale.clear()
    }

    /**
     * Bases still show the right page, only less or more sharp, so they stay as
     * placeholders until re-rendered. Tiles would land in the wrong place.
     */
    private fun onScaleChanged() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        cache.snapshot().keys.forEach { key ->
            val bitmap = cache.remove(key)
            if (bitmap != null && key.zoomKey == BASE) stale[key] = bitmap
        }
        stale.keys.removeAll { it.zoomKey != BASE }
    }

    private fun countTile(zoomKey: Int, delta: Int) {
        val count = (tileCounts[zoomKey] ?: 0) + delta
        if (count > 0) tileCounts[zoomKey] = count else tileCounts.remove(zoomKey)
    }

    private suspend fun render(key: Key, layout: DocumentLayout): Bitmap? {
        val zoom = if (key.zoomKey == BASE) baseZoom(layout, key.page) else key.zoomKey / ZOOM_KEY_SCALE
        val pageWidth = layout.pageWidth(key.page) * zoom
        val pageHeight = layout.pageHeight(key.page) * zoom
        val left = key.tileX * TILE_SIZE
        val top = key.tileY * TILE_SIZE
        val width = if (key.zoomKey == BASE) ceil(pageWidth).toInt() else min(TILE_SIZE, ceil(pageWidth).toInt() - left)
        val height = if (key.zoomKey ==
            BASE
        ) {
            ceil(pageHeight).toInt()
        } else {
            min(TILE_SIZE, ceil(pageHeight).toInt() - top)
        }
        if (width <= 0 || height <= 0) return null

        val bitmap = withContext(Dispatchers.Default) {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        }
        val ok = renderPage(key.page, bitmap, layout.baseScale * zoom, left, top)
        return if (ok) bitmap else null
    }

    companion object {
        private const val TAG = "PageRenderer"
        const val TILE_SIZE = 512

        /** Tiles are used once the screen needs this much more detail than the base has. */
        private const val TILE_THRESHOLD = 1.2f

        /** About 10 MB per base bitmap. */
        const val MAX_BASE_PIXELS = 2_500_000f
        private const val BASE = 0
        const val ZOOM_KEY_SCALE = 100f

        /** Zoom the base bitmap of [page] is rendered at: 1, or less for very large pages. */
        fun baseZoom(layout: DocumentLayout, page: Int): Float {
            val pixels = layout.pageWidth(page) * layout.pageHeight(page)
            return if (pixels <= MAX_BASE_PIXELS) 1f else sqrt(MAX_BASE_PIXELS / pixels)
        }

        /**
         * Bitmaps to keep for [viewport], most important first: visible pages, sharp
         * tiles, then the pages just above and below. Stops when [budgetBytes] is used,
         * so everything returned fits in the cache together.
         */
        fun neededKeys(viewport: Viewport, zooming: Boolean, budgetBytes: Long): List<Key> {
            val layout = viewport.layout
            val visible = viewport.visiblePages
            val candidates = buildList {
                visible.forEach { add(Key(it, BASE)) }
                if (!zooming) visible.filter { needsTiles(viewport, it) }.forEach { addAll(visibleTiles(viewport, it)) }
                listOf(visible.first - 1, visible.last + 1)
                    .filter { it in 0 until layout.pageCount }
                    .forEach { add(Key(it, BASE)) }
            }
            var used = 0L
            return candidates.takeWhile { key ->
                used += estimatedBytes(key, layout)
                used <= budgetBytes
            }
        }

        private fun estimatedBytes(key: Key, layout: DocumentLayout): Long = if (key.zoomKey == BASE) {
            val zoom = baseZoom(layout, key.page)
            (layout.pageWidth(key.page) * zoom).toLong() * (layout.pageHeight(key.page) * zoom).toLong() * 4
        } else {
            TILE_SIZE.toLong() * TILE_SIZE * 4
        }

        fun needsTiles(viewport: Viewport, page: Int): Boolean =
            viewport.zoom >= baseZoom(viewport.layout, page) * TILE_THRESHOLD

        fun zoomKey(zoom: Float): Int = (zoom * ZOOM_KEY_SCALE).roundToInt()

        /**
         * Tiles of [page] that are on screen, rendered at [zoomKey] (by default the
         * viewport's own zoom; another one for the fallback tiles).
         */
        fun visibleTiles(viewport: Viewport, page: Int, zoomKey: Int = zoomKey(viewport.zoom)): List<Key> {
            val layout = viewport.layout
            val zoom = viewport.zoom
            // Render at the rounded zoom so tiles line up with their key.
            val tileZoom = zoomKey / ZOOM_KEY_SCALE
            val pageLeft = layout.pageLeft(page) * zoom - viewport.offsetX
            val pageTop = layout.pageTop(page) * zoom - viewport.offsetY
            val scale = tileZoom / zoom
            // Visible part of the page in tile pixel coordinates.
            val x0 = max(0f, -pageLeft) * scale
            val y0 = max(0f, -pageTop) * scale
            val x1 = min(layout.pageWidth(page) * zoom, viewport.width - pageLeft) * scale
            val y1 = min(layout.pageHeight(page) * zoom, viewport.height - pageTop) * scale
            if (x1 <= x0 || y1 <= y0) return emptyList()

            val tiles = ArrayList<Key>()
            for (ty in floor(y0 / TILE_SIZE).toInt()..((y1 - 1) / TILE_SIZE).toInt()) {
                for (tx in floor(x0 / TILE_SIZE).toInt()..((x1 - 1) / TILE_SIZE).toInt()) {
                    tiles += Key(page, zoomKey, tx, ty)
                }
            }
            return tiles
        }

        /** A third of the app's heap, which leaves plenty for everything else. */
        private fun defaultCacheBytes(): Int =
            (Runtime.getRuntime().maxMemory() / 3).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }
}
