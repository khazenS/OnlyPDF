package io.github.khazens.onlypdf.feature.reader.viewer

import io.github.khazens.onlypdf.core.pdf.PageSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageRendererTilesTest {

    // One page of 1000 x 2000 px at zoom 1 on a 1000 x 1000 screen.
    private val layout = DocumentLayout(listOf(PageSize(100f, 200f), PageSize(100f, 200f)), 1000f, pageGap = 0f)

    @Test
    fun tilesCoverOnlyTheVisibleArea() {
        // At zoom 2 the page is 2000 x 4000; the screen shows its top-left 1000 x 1000.
        val viewport = Viewport(layout, height = 1000f).zoomTo(2f, 0f, 0f)
        val tiles = PageRenderer.visibleTiles(viewport, page = 0)

        // 1000 / 512 -> tiles 0 and 1 in both directions.
        assertEquals(setOf(0 to 0, 1 to 0, 0 to 1, 1 to 1), tiles.map { it.tileX to it.tileY }.toSet())
        assertTrue(tiles.all { it.zoomKey == 200 })
    }

    @Test
    fun scrolledViewportPicksMatchingTiles() {
        val viewport = Viewport(layout, height = 1000f).zoomTo(2f, 0f, 0f).scrollBy(1000f, 1100f)
        val tiles = PageRenderer.visibleTiles(viewport, page = 0)
        // Visible x 1000..2000 -> tiles 1..3, y 1100..2100 -> tiles 2..4.
        assertEquals(1, tiles.minOf { it.tileX })
        assertEquals(3, tiles.maxOf { it.tileX })
        assertEquals(2, tiles.minOf { it.tileY })
        assertEquals(4, tiles.maxOf { it.tileY })
    }

    @Test
    fun pageOffScreenHasNoTiles() {
        val viewport = Viewport(layout, height = 1000f).zoomTo(2f, 0f, 0f)
        assertTrue(PageRenderer.visibleTiles(viewport, page = 1).isEmpty())
    }

    @Test
    fun tilesNeverStartBeyondThePageEdge() {
        // Scrolled to the bottom-right corner of the last page.
        val viewport = Viewport(layout, height = 1000f).zoomTo(3f, 0f, 0f).scrollBy(1e9f, 1e9f)
        val tiles = PageRenderer.visibleTiles(viewport, page = 1)
        val pageWidthPx = 1000f * 3f
        val pageHeightPx = 2000f * 3f
        assertTrue(tiles.isNotEmpty())
        assertTrue(tiles.all { it.tileX * PageRenderer.TILE_SIZE < pageWidthPx })
        assertTrue(tiles.all { it.tileY * PageRenderer.TILE_SIZE < pageHeightPx })
    }
}

class PageRendererBaseSizeTest {

    @Test
    fun phonePortraitPageUsesFullResolutionBase() {
        val layout = DocumentLayout(listOf(PageSize(595f, 842f)), 1080f, pageGap = 0f)
        assertEquals(1f, PageRenderer.baseZoom(layout, 0))
        assertEquals(false, PageRenderer.needsTiles(Viewport(layout, 2400f), 0))
    }

    @Test
    fun hugePageGetsSmallerBaseAndTilesAtZoomOne() {
        // A landscape tablet/phone screen makes an A4 page about 3120 x 4415 px.
        val layout = DocumentLayout(listOf(PageSize(595f, 842f)), 3120f, pageGap = 0f)
        val baseZoom = PageRenderer.baseZoom(layout, 0)
        val basePixels = layout.pageWidth(0) * baseZoom * layout.pageHeight(0) * baseZoom

        assertTrue(baseZoom < 1f)
        assertTrue(basePixels <= PageRenderer.MAX_BASE_PIXELS + 1f)
        // The base alone would be blurry, so tiles are used even without zooming.
        assertTrue(PageRenderer.needsTiles(Viewport(layout, 1440f), 0))
    }

    @Test
    fun baseBitmapAlwaysFitsInTheSmallestCache() {
        // 192 MB heap / 4 = 48 MB cache; several bases must fit at once.
        val bytes = PageRenderer.MAX_BASE_PIXELS * 4
        assertTrue(bytes * 4 < 48 * 1024 * 1024)
    }
}

class PageRendererBudgetTest {

    private val layout = DocumentLayout(List(20) { PageSize(595f, 842f) }, 1440f, pageGap = 0f)

    @Test
    fun visiblePagesComeFirstThenTilesThenPrefetch() {
        val viewport = Viewport(layout, 3120f).scrollToPage(5).zoomTo(2f, 720f, 1560f)
        val keys = PageRenderer.neededKeys(viewport, zooming = false, budgetBytes = Long.MAX_VALUE)

        val firstTile = keys.indexOfFirst { it.zoomKey != 0 }
        val lastTile = keys.indexOfLast { it.zoomKey != 0 }
        val prefetch = keys.filter { it.zoomKey == 0 && it.page !in viewport.visiblePages }
        assertTrue(keys.take(firstTile).all { it.zoomKey == 0 && it.page in viewport.visiblePages })
        assertTrue(prefetch.isNotEmpty())
        assertTrue(prefetch.all { keys.indexOf(it) > lastTile })
    }

    @Test
    fun smallBudgetDropsPrefetchBeforeVisiblePages() {
        val viewport = Viewport(layout, 3120f).scrollToPage(5)
        val all = PageRenderer.neededKeys(viewport, zooming = false, budgetBytes = Long.MAX_VALUE)
        val oneBase = 1440L * (1440 * 842 / 595) * 4

        val limited = PageRenderer.neededKeys(
            viewport,
            zooming = false,
            budgetBytes =
            oneBase * viewport.visiblePages.count(),
        )

        assertEquals(viewport.visiblePages.toList(), limited.map { it.page })
        assertTrue(all.size > limited.size)
    }

    @Test
    fun noTilesWhilePinching() {
        val viewport = Viewport(layout, 3120f).zoomTo(3f, 0f, 0f)
        val keys = PageRenderer.neededKeys(viewport, zooming = true, budgetBytes = Long.MAX_VALUE)
        assertTrue(keys.all { it.zoomKey == 0 })
    }

    @Test
    fun fullScreenOfTilesFitsTypicalCache() {
        // 192 MB heap -> 64 MB cache -> 51 MB budget; the visible page and its tiles must fit.
        val viewport = Viewport(layout, 3120f).scrollToPage(5).zoomTo(4f, 720f, 1560f)
        val budget = (192L * 1024 * 1024 / 3 * 0.8).toLong()
        val keys = PageRenderer.neededKeys(viewport, zooming = false, budgetBytes = budget)
        val visibleTiles = viewport.visiblePages.sumOf { PageRenderer.visibleTiles(viewport, it).size }
        assertEquals(visibleTiles, keys.count { it.zoomKey != 0 })
    }
}
