package io.github.khazens.onlypdf.core.pdf

import kotlin.math.abs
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

    /** True if the point is within [tolerance] of one of [rects] (e.g. the lines of a highlight). */
    fun touchesRects(rects: List<PdfRect>, x: Float, y: Float, tolerance: Float): Boolean = rects.any {
        x >= it.left - tolerance && x <= it.right + tolerance && y >= it.top - tolerance && y <= it.bottom + tolerance
    }

    /**
     * Index in [current] of the annotation [target] was read from: the same kind
     * and bounds, preferring the remembered index, or null if it is gone.
     */
    fun indexOf(target: AnnotationInfo, current: List<AnnotationInfo>): Int? = current.indices
        .filter { current[it].kind == target.kind && sameRect(current[it].bounds, target.bounds) }
        .minByOrNull { abs(it - target.index) }

    private fun sameRect(a: PdfRect, b: PdfRect): Boolean = abs(a.left - b.left) < SAME_EPSILON &&
        abs(a.top - b.top) < SAME_EPSILON &&
        abs(a.right - b.right) < SAME_EPSILON &&
        abs(a.bottom - b.bottom) < SAME_EPSILON

    private const val SAME_EPSILON = 0.5f
}
