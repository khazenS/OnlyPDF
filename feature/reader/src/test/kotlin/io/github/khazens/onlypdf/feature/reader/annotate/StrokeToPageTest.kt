package io.github.khazens.onlypdf.feature.reader.annotate

import io.github.khazens.onlypdf.core.pdf.PageSize
import io.github.khazens.onlypdf.core.pdf.PdfPoint
import io.github.khazens.onlypdf.feature.reader.viewer.DocumentLayout
import io.github.khazens.onlypdf.feature.reader.viewer.Viewport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokeToPageTest {

    @Test
    fun strokeInsideThePageIsKept() {
        val line = listOf(PdfPoint(10f, 10f), PdfPoint(50f, 50f), PdfPoint(90f, 10f))
        assertEquals(listOf(line), clipToPage(line, 100f, 100f))
    }

    @Test
    fun strokeRunningOffTheBottomIsCutAtTheEdge() {
        // Drawn from page 1 down into the gap and page 2.
        val line = listOf(PdfPoint(50f, 80f), PdfPoint(50f, 120f), PdfPoint(60f, 140f))
        assertEquals(listOf(listOf(PdfPoint(50f, 80f), PdfPoint(50f, 100f))), clipToPage(line, 100f, 100f))
    }

    @Test
    fun strokeThatLeavesAndComesBackBecomesTwoLines() {
        val line = listOf(PdfPoint(80f, 50f), PdfPoint(120f, 50f), PdfPoint(120f, 70f), PdfPoint(80f, 70f))
        assertEquals(
            listOf(
                listOf(PdfPoint(80f, 50f), PdfPoint(100f, 50f)),
                listOf(PdfPoint(100f, 70f), PdfPoint(80f, 70f)),
            ),
            clipToPage(line, 100f, 100f),
        )
    }

    @Test
    fun dotsOutsideThePageAreDropped() {
        assertTrue(clipToPage(listOf(PdfPoint(150f, 50f)), 100f, 100f).isEmpty())
        assertEquals(listOf(listOf(PdfPoint(5f, 5f))), clipToPage(listOf(PdfPoint(5f, 5f)), 100f, 100f))
    }

    @Test
    fun pageLinesUseTheStartPageSizeAndDropClosePoints() {
        val layout = DocumentLayout(listOf(PageSize(200f, 100f), PageSize(200f, 100f)), 400f, pageGap = 10f)
        val start = StrokeStart(PenStyle(0, 2f), page = 0, viewport = Viewport(layout, 600f))
        val points = listOf(PdfPoint(10f, 90f), PdfPoint(10.2f, 90f), PdfPoint(10.2f, 110f))
        assertEquals(listOf(listOf(PdfPoint(10f, 90f), PdfPoint(10.2f, 100f))), pageLines(points, start))
    }
}
