package io.github.khazens.onlypdf.feature.reader.viewer

import io.github.khazens.onlypdf.core.pdf.PageSize
import org.junit.Assert.assertEquals
import org.junit.Test

class TwoPageCurrentPageTest {

    private val a4 = PageSize(600f, 800f)

    // Rows of two 600 px pages with a 20 px gap; the right page starts at x = 620.
    private val layout = DocumentLayout(List(6) { a4 }, viewportWidth = 1220f, pageGap = 20f, columns = 2)

    @Test
    fun fitWidthRowCountsAsItsLeftPage() {
        val viewport = Viewport(layout, height = 800f).scrollToPage(2)
        assertEquals(2, viewport.currentPage)
    }

    @Test
    fun zoomedInOnTheRightPageMakesItCurrent() {
        // Zoom 3 around the middle of the right page of row [2, 3].
        val row = Viewport(layout, height = 800f).scrollToPage(2)
        val zoomed = row.zoomTo(3f, 920f, 400f)
        assertEquals(3, zoomed.currentPage)

        val onLeftPage = row.zoomTo(3f, 300f, 400f)
        assertEquals(2, onLeftPage.currentPage)
    }

    @Test
    fun pageAtUsesTheLeftPageInTheGapAndMargins() {
        assertEquals(0, layout.pageAt(610f, 100f))
        assertEquals(0, layout.pageAt(-5f, 100f))
        assertEquals(1, layout.pageAt(620f, 100f))
        assertEquals(1, layout.pageAt(5000f, 100f))
    }

    @Test
    fun singleColumnIgnoresX() {
        val single = DocumentLayout(List(3) { a4 }, viewportWidth = 600f, pageGap = 20f)
        assertEquals(1, single.pageAt(0f, 900f))
        assertEquals(1, single.pageAt(599f, 900f))
    }

    @Test
    fun leavingTwoPageViewWhileOnTheRightPageKeepsIt() {
        val single = DocumentLayout(List(6) { a4 }, viewportWidth = 600f, pageGap = 20f)
        val zoomed = Viewport(layout, height = 800f).scrollToPage(2).zoomTo(3f, 920f, 400f)
        assertEquals(3, zoomed.resized(single, 1000f).currentPage)
    }
}
