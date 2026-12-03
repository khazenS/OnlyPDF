package io.github.khazens.onlypdf.feature.reader.viewer

import io.github.khazens.onlypdf.core.pdf.PageSize
import io.github.khazens.onlypdf.core.pdf.PdfPoint
import io.github.khazens.onlypdf.core.pdf.PdfRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TwoPageLayoutTest {

    private val a4 = PageSize(600f, 800f)

    @Test
    fun twoPagesShareARow() {
        val layout = DocumentLayout(List(5) { a4 }, viewportWidth = 1220f, pageGap = 20f, columns = 2)
        // Two 600 pt pages + one 20 px gap fill 1220 px exactly.
        assertEquals(1f, layout.baseScale)
        assertEquals(0f, layout.pageLeft(0))
        assertEquals(620f, layout.pageLeft(1))
        assertEquals(layout.pageTop(0), layout.pageTop(1))
        assertEquals(820f, layout.pageTop(2))
    }

    @Test
    fun lastPageAloneIsCentered() {
        val layout = DocumentLayout(List(5) { a4 }, viewportWidth = 1220f, pageGap = 20f, columns = 2)
        assertEquals((1220f - 600f) / 2f, layout.pageLeft(4))
        assertEquals(3 * 800f + 2 * 20f, layout.totalHeight)
    }

    @Test
    fun visiblePagesIncludeBothPagesOfARow() {
        val layout = DocumentLayout(List(6) { a4 }, viewportWidth = 1220f, pageGap = 20f, columns = 2)
        assertEquals(0..1, layout.pagesBetween(0f, 500f))
        assertEquals(0..3, layout.pagesBetween(0f, 900f))
        assertEquals(2, layout.pageAt(850f))
    }

    @Test
    fun pointInGapBetweenPagesHitsNoPage() {
        val layout = DocumentLayout(List(2) { a4 }, viewportWidth = 1220f, pageGap = 20f, columns = 2)
        assertEquals(0, layout.pageAtPoint(300f, 400f))
        assertEquals(1, layout.pageAtPoint(900f, 400f))
        assertNull(layout.pageAtPoint(610f, 400f))
    }

    @Test
    fun shorterPageIsCenteredVerticallyInItsRow() {
        val layout = DocumentLayout(listOf(a4, PageSize(600f, 400f)), viewportWidth = 1220f, pageGap = 20f, columns = 2)
        assertEquals(200f, layout.pageTop(1))
    }

    @Test
    fun rotatingIntoTwoPageViewAndBackKeepsTheExactPage() {
        val sizes = List(320) { PageSize(595f, 842f) }
        val portrait = DocumentLayout(sizes, 1440f, pageGap = 20f, topPadding = 300f)
        val landscape = DocumentLayout(sizes, 3120f, pageGap = 20f, topPadding = 230f, columns = 2)
        val reading = Viewport(portrait, height = 3120f).scrollToPage(41) // second page of row [40, 41]
        assertEquals(41, reading.currentPage)

        val turned = reading.resized(landscape, 1440f, preferredPage = 41)
        val back = turned.resized(portrait, 3120f, preferredPage = 41)

        assertEquals(40, turned.currentPage) // the row starts at 40
        assertEquals(41, back.currentPage)
    }

    @Test
    fun preferredPageOutsideTheCenterRowIsIgnored() {
        val sizes = List(20) { PageSize(595f, 842f) }
        val twoPage = DocumentLayout(sizes, 3120f, pageGap = 20f, columns = 2)
        val single = DocumentLayout(sizes, 1440f, pageGap = 20f)
        // The user scrolled on to row [10, 11] after entering two-page view at page 3.
        val reading = Viewport(twoPage, 1440f).scrollToPage(10)
        assertEquals(10, reading.resized(single, 3120f, preferredPage = 3).currentPage)
    }

    @Test
    fun goToPageInTwoPageViewShowsItsRow() {
        val layout = DocumentLayout(List(10) { a4 }, viewportWidth = 1220f, pageGap = 20f, columns = 2)
        val viewport = Viewport(layout, height = 700f)
        assertEquals(viewport.scrollToPage(4).offsetY, viewport.scrollToPage(5).offsetY)
        assertEquals(4, viewport.scrollToPage(5).currentPage)
    }
}

class ScreenMappingTest {

    // Page is 100 x 200 pt, viewport 1000 px wide -> 10 px per point at zoom 1.
    private val layout = DocumentLayout(List(3) { PageSize(100f, 200f) }, viewportWidth = 1000f, pageGap = 0f)

    @Test
    fun screenPointMapsToPagePoint() {
        val viewport = Viewport(layout, height = 1000f)
        assertEquals(0 to PdfPoint(25f, 50f), viewport.screenToPage(250f, 500f))
    }

    @Test
    fun mappingAccountsForScrollAndZoom() {
        val viewport = Viewport(layout, height = 1000f).zoomTo(2f, 0f, 0f).scrollBy(400f, 4000f)
        // Content point = ((x + 400) / 2, (y + 4000) / 2) = (300, 2100) -> page 1 at (30, 10) pt.
        val (page, point) = viewport.screenToPage(200f, 200f)!!
        assertEquals(1, page)
        assertEquals(30f, point.x, 0.01f)
        assertEquals(10f, point.y, 0.01f)
    }

    @Test
    fun pointOutsideThePageStillMapsToItsCoordinates() {
        val viewport = Viewport(layout, height = 1000f)
        // 2500 px is on page 1, but measured from page 0 it is 250 pt down.
        assertEquals(PdfPoint(25f, 250f), viewport.screenToPageOf(0, 250f, 2500f))
        assertEquals(PdfPoint(-5f, 0f), viewport.screenToPageOf(0, -50f, 0f))
    }

    @Test
    fun pageToScreenIsTheInverse() {
        val viewport = Viewport(layout, height = 1000f).zoomTo(3f, 120f, 80f).scrollBy(50f, 900f)
        val (page, point) = viewport.screenToPage(333f, 444f)!!
        val rect = viewport.pageToScreen(page, PdfRect(point.x, point.y, point.x, point.y))
        assertEquals(333f, rect.left, 0.05f)
        assertEquals(444f, rect.top, 0.05f)
    }

    @Test
    fun scrollToShowCentersHiddenRectAndKeepsVisibleOne() {
        val viewport = Viewport(layout, height = 1000f)
        val visible = PdfRect(10f, 10f, 20f, 20f)
        assertEquals(viewport, viewport.scrollToShow(0, visible))

        val shown = viewport.scrollToShow(2, PdfRect(10f, 100f, 20f, 110f))
        val onScreen = shown.pageToScreen(2, PdfRect(10f, 100f, 20f, 110f))
        assertEquals(500f, onScreen.center.y, 0.5f)
    }

    @Test
    fun scrollToShowRespectsToolbar() {
        val viewport = Viewport(layout, height = 1000f)
        // A rect at the very top would sit under a 150 px toolbar.
        val shown = viewport.scrollBy(0f, 2000f).scrollToShow(1, PdfRect(0f, 0f, 10f, 5f), visibleTop = 150f)
        assertTrue(shown.pageToScreen(1, PdfRect(0f, 0f, 10f, 5f)).top >= 150f)
    }

    @Test
    fun scrollToShowMovesHitOutFromUnderTheKeyboard() {
        val viewport = Viewport(layout, height = 1000f)
        // 90 pt = 900 px down: on screen, but under a 400 px keyboard.
        val hit = PdfRect(10f, 90f, 20f, 95f)
        assertEquals(viewport, viewport.scrollToShow(0, hit))

        val shown = viewport.scrollToShow(0, hit, visibleTop = 0f, visibleBottom = 600f)
        assertTrue(shown.pageToScreen(0, hit).bottom <= 600f)
    }
}
