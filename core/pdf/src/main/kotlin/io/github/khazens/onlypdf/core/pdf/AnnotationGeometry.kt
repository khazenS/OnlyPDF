package io.github.khazens.onlypdf.core.pdf

import kotlin.math.hypot

/** Hit testing for the eraser. Pure math, so it is easy to test. */
internal object AnnotationGeometry {

    /** Shortest distance from ([x], [y]) to the segment ([ax], [ay])-([bx], [by]). */
    fun distanceToSegment(x: Float, y: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val lengthSquared = dx * dx + dy * dy
        if (lengthSquared == 0f) return hypot(x - ax, y - ay)
        val t = (((x - ax) * dx + (y - ay) * dy) / lengthSquared).coerceIn(0f, 1f)
        return hypot(x - (ax + t * dx), y - (ay + t * dy))
    }

    /** True if the point is within [tolerance] of any stroke of an ink annotation. */
    fun touchesInk(strokes: List<List<PdfPoint>>, x: Float, y: Float, tolerance: Float): Boolean =
        strokes.any { stroke ->
            when (stroke.size) {
                0 -> false
                1 -> hypot(x - stroke[0].x, y - stroke[0].y) <= tolerance
                else -> stroke.zipWithNext().any { (a, b) -> distanceToSegment(x, y, a.x, a.y, b.x, b.y) <= tolerance }
            }
        }
}
