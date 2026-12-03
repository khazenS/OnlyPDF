package io.github.khazens.onlypdf.feature.reader.viewer

import io.github.khazens.onlypdf.core.pdf.PageSize
import org.junit.Assert.assertEquals
import org.junit.Test

class ViewportTest {

    // Pages are 1000 x 1000 px at zoom 1, no gap. Screen 1000 x 500.
    private val layout = DocumentLayout(List(10) { PageSize(100f, 100f) }, viewportWidth = 1000f, pageGap = 0f)
    private val start = Viewport(layout, height = 500f)

    @Test
    fun cannotScrollAboveTopOrBelowBottom() {
        assertEquals(0f, start.scrollBy(0f, -100f).offsetY)
        assertEquals(9500f, start.scrollBy(0f, 1e9f).offsetY)
    }

    @Test
    fun cannotScrollSidewaysAtFitWidth() {
        assertEquals(0f, start.scrollBy(300f, 0f).offsetX)
    }

    @Test
    fun zoomKeepsPointUnderFingerInPlace() {
        val scrolled = start.scrollBy(0f, 2000f)
        val zoomed = scrolled.zoomBy(2f, focusX = 250f, focusY = 100f)

        assertEquals(2f, zoomed.zoom)
        // The content point under the focus is the same before and after.
        assertEquals((scrolled.offsetX + 250f) / scrolled.zoom, (zoomed.offsetX + 250f) / zoomed.zoom, 0.01f)
        assertEquals((scrolled.offsetY + 100f) / scrolled.zoom, (zoomed.offsetY + 100f) / zoomed.zoom, 0.01f)
    }

    @Test
    fun zoomIsLimited() {
        assertEquals(Viewport.MAX_ZOOM, start.zoomBy(100f, 0f, 0f).zoom)
        assertEquals(Viewport.MIN_ZOOM, start.zoomBy(0.01f, 0f, 0f).zoom)
    }

    @Test
    fun zoomingOutAtBottomDoesNotLeaveEmptySpace() {
        val bottomZoomed = start.zoomTo(4f, 500f, 250f).scrollBy(0f, 1e9f).scrollBy(1e9f, 0f)
        val zoomedOut = bottomZoomed.zoomTo(1f, 500f, 250f)
        assertEquals(9500f, zoomedOut.offsetY)
        assertEquals(0f, zoomedOut.offsetX)
    }

    @Test
    fun currentPageUsesScreenCenter() {
        assertEquals(0, start.currentPage)
        assertEquals(0, start.scrollBy(0f, 600f).currentPage) // center at y = 850
        assertEquals(1, start.scrollBy(0f, 800f).currentPage) // center at y = 1050
        assertEquals(9, start.scrollBy(0f, 1e9f).currentPage)
    }

    @Test
    fun visiblePagesCoverScreen() {
        assertEquals(0..0, start.visiblePages)
        assertEquals(0..1, start.scrollBy(0f, 700f).visiblePages)
    }

    @Test
    fun scrollToPageKeepsZoomAndClampsIndex() {
        val zoomed = start.zoomTo(2f, 0f, 0f)
        assertEquals(3 * 1000f * 2f, zoomed.scrollToPage(3).offsetY)
        assertEquals(0f, zoomed.scrollToPage(-4).offsetY)
        assertEquals(9 * 1000f * 2f, zoomed.scrollToPage(999).offsetY)
    }

    @Test
    fun lastPageCanBeReachedEvenIfShorterThanScreen() {
        // When the last page is at the bottom, it is the current page.
        assertEquals(9, start.scrollToPage(9).currentPage)
    }

    @Test
    fun scrollFractionRoundTrips() {
        val half = start.scrollToFraction(0.5f)
        assertEquals(0.5f, half.scrollFraction, 0.001f)
        assertEquals(0f, start.scrollToFraction(-1f).offsetY)
    }

    @Test
    fun resizeKeepsContentAtScreenCenter() {
        // Screen center is halfway into page 4 (y = 4500), then the screen gets narrower and taller.
        val reading = start.scrollBy(0f, 4250f)
        val narrow = DocumentLayout(List(10) { PageSize(100f, 100f) }, viewportWidth = 500f, pageGap = 0f)

        val rotated = reading.resized(narrow, newHeight = 1000f)

        // Halfway into page 4 is now y = 2250, at the center of the 1000 px tall screen.
        assertEquals(2250f - 500f, rotated.offsetY, 0.01f)
        assertEquals(reading.currentPage, rotated.currentPage)
    }

    @Test
    fun rotatingBackAndForthKeepsCurrentPage() {
        // Phone portrait <-> landscape with a toolbar padding, like the real reader.
        val sizes = List(320) { PageSize(595f, 842f) }
        val portrait = DocumentLayout(sizes, 1440f, pageGap = 20f, topPadding = 300f)
        val landscape = DocumentLayout(sizes, 3120f, pageGap = 20f, topPadding = 230f)
        val reading = Viewport(portrait, height = 3120f).scrollToPage(41)

        val turned = reading.resized(landscape, newHeight = 1440f)
        val back = turned.resized(portrait, newHeight = 3120f)

        assertEquals(reading.currentPage, turned.currentPage)
        assertEquals(reading.currentPage, back.currentPage)
    }

    @Test
    fun documentShorterThanScreenDoesNotScroll() {
        val tiny = DocumentLayout(listOf(PageSize(100f, 20f)), viewportWidth = 1000f, pageGap = 0f)
        val viewport = Viewport(tiny, height = 500f).scrollBy(0f, 300f)
        assertEquals(0f, viewport.offsetY)
        assertEquals(0f, viewport.scrollFraction)
    }

    @Test
    fun paddingKeepsFirstPageBelowToolbarAndGoToPageAlignsWithIt() {
        val padded =
            DocumentLayout(
                List(10) {
                    PageSize(100f, 100f)
                },
                1000f,
                pageGap = 0f,
                topPadding = 150f,
                bottomPadding = 50f,
            )
        val viewport = Viewport(padded, height = 500f)

        assertEquals(150f, padded.pageTop(0))
        assertEquals(0f, viewport.scrollToPage(0).offsetY)
        // Page 3 starts right below the 150 px toolbar area.
        assertEquals(padded.pageTop(3) - 150f, viewport.scrollToPage(3).offsetY)
        // The last page can scroll fully above the bottom padding.
        assertEquals(150f + 10_000f + 50f - 500f, viewport.scrollBy(0f, 1e9f).offsetY)
    }
}
