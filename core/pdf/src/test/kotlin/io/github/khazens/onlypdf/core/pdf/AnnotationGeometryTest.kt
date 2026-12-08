package io.github.khazens.onlypdf.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnotationGeometryTest {

    @Test
    fun distanceToSegmentMiddleAndEnds() {
        assertEquals(5f, AnnotationGeometry.distanceToSegment(5f, 5f, 0f, 0f, 10f, 0f), 0.001f)
        // Beyond the end the distance is to the end point.
        assertEquals(5f, AnnotationGeometry.distanceToSegment(13f, 4f, 0f, 0f, 10f, 0f), 0.001f)
        // A zero-length segment is a point.
        assertEquals(5f, AnnotationGeometry.distanceToSegment(3f, 4f, 0f, 0f, 0f, 0f), 0.001f)
    }

    @Test
    fun inkHitUsesTolerance() {
        val stroke = listOf(listOf(PdfPoint(0f, 0f), PdfPoint(100f, 0f), PdfPoint(100f, 100f)))
        assertTrue(AnnotationGeometry.touchesInk(stroke, 50f, 3f, tolerance = 4f))
        assertTrue(AnnotationGeometry.touchesInk(stroke, 103f, 50f, tolerance = 4f))
        assertFalse(AnnotationGeometry.touchesInk(stroke, 50f, 50f, tolerance = 4f))
    }

    @Test
    fun singlePointAndEmptyStrokes() {
        assertTrue(AnnotationGeometry.touchesInk(listOf(listOf(PdfPoint(10f, 10f))), 11f, 11f, 2f))
        assertFalse(AnnotationGeometry.touchesInk(listOf(emptyList()), 0f, 0f, 100f))
    }

    @Test
    fun multiLineHighlightIsNotHitInTheGapBetweenLines() {
        // Two lines: the end of one line and the start of the next.
        val lines = listOf(PdfRect(300f, 100f, 500f, 112f), PdfRect(50f, 120f, 200f, 132f))
        assertTrue(AnnotationGeometry.touchesRects(lines, 400f, 105f, tolerance = 2f))
        assertTrue(AnnotationGeometry.touchesRects(lines, 100f, 133f, tolerance = 2f))
        // Inside the union of both lines, but on neither of them.
        assertFalse(AnnotationGeometry.touchesRects(lines, 100f, 105f, tolerance = 2f))
        assertFalse(AnnotationGeometry.touchesRects(lines, 400f, 126f, tolerance = 2f))
    }

    @Test
    fun annotationIsFoundByKindAndBoundsNotOnlyByIndex() {
        val ink = AnnotationInfo(0, 1, AnnotationKind.INK, PdfRect(10f, 10f, 50f, 50f))
        val note = AnnotationInfo(0, 0, AnnotationKind.NOTE, PdfRect(100f, 100f, 120f, 120f))
        // Unchanged list: the remembered index.
        assertEquals(1, AnnotationGeometry.indexOf(ink, listOf(note, ink)))
        // After an undo the index points at another annotation: the matching one is used.
        assertEquals(0, AnnotationGeometry.indexOf(ink, listOf(ink.copy(index = 0))))
        val other = AnnotationInfo(0, 1, AnnotationKind.INK, PdfRect(60f, 60f, 90f, 90f))
        assertNull(AnnotationGeometry.indexOf(ink, listOf(note, other)))
        // Same bounds but a different kind is not the same annotation.
        assertNull(AnnotationGeometry.indexOf(ink.copy(kind = AnnotationKind.HIGHLIGHT), listOf(note, ink)))
    }
}
