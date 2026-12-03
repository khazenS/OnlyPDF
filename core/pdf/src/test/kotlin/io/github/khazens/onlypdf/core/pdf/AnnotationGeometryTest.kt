package io.github.khazens.onlypdf.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
