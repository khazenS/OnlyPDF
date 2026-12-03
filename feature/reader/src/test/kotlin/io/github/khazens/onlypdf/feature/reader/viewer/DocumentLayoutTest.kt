package io.github.khazens.onlypdf.feature.reader.viewer

import io.github.khazens.onlypdf.core.pdf.PageSize
import org.junit.Assert.assertEquals
import org.junit.Test

class DocumentLayoutTest {

    private val a4 = PageSize(595f, 842f)
    private val a5 = PageSize(420f, 595f)
    private val a4Landscape = PageSize(842f, 595f)

    @Test
    fun singleSizePagesFillWidth() {
        val layout = DocumentLayout(List(3) { a4 }, viewportWidth = 595f, pageGap = 10f)
        assertEquals(1f, layout.baseScale)
        assertEquals(0f, layout.pageLeft(0))
        assertEquals(852f, layout.pageTop(1))
        assertEquals(842f * 3 + 20f, layout.totalHeight)
    }

    @Test
    fun widestPageDecidesScaleAndNarrowPagesAreCentered() {
        val layout = DocumentLayout(listOf(a4, a5, a4Landscape), viewportWidth = 842f, pageGap = 0f)
        assertEquals(1f, layout.baseScale)
        assertEquals(842f, layout.pageWidth(2))
        assertEquals((842f - 420f) / 2f, layout.pageLeft(1))
    }

    @Test
    fun pageAtFindsPageAndTreatsGapAsPageAbove() {
        val layout = DocumentLayout(List(3) { a4 }, viewportWidth = 595f, pageGap = 10f)
        assertEquals(0, layout.pageAt(0f))
        assertEquals(0, layout.pageAt(845f)) // inside the gap
        assertEquals(1, layout.pageAt(852f))
        assertEquals(2, layout.pageAt(99_999f)) // below the end
        assertEquals(0, layout.pageAt(-50f)) // above the start
    }

    @Test
    fun pagesBetweenSkipsPageWhenOnlyItsGapIsVisible() {
        val layout = DocumentLayout(List(3) { a4 }, viewportWidth = 595f, pageGap = 10f)
        assertEquals(0..0, layout.pagesBetween(0f, 846f))
        assertEquals(0..1, layout.pagesBetween(0f, 900f))
        assertEquals(1..2, layout.pagesBetween(900f, 1800f))
    }

    @Test
    fun manyPagesWork() {
        val layout = DocumentLayout(List(1000) { a4 }, viewportWidth = 1080f, pageGap = 8f)
        val page500Top = layout.pageTop(500)
        assertEquals(500, layout.pageAt(page500Top + 1f))
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptyDocumentIsRejected() {
        DocumentLayout(emptyList(), viewportWidth = 100f, pageGap = 0f)
    }
}
