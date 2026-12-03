package io.github.khazens.onlypdf.feature.reader.viewer

import io.github.khazens.onlypdf.core.pdf.PageSize

/**
 * Positions of all pages in a vertical, continuous strip at zoom 1.
 *
 * [topPadding] and [bottomPadding] add empty space before the first and after the
 * last page, so the toolbar does not cover the start of the document.
 * At zoom 1 the widest page fills [viewportWidth]; every page uses the same
 * scale so smaller pages stay smaller, and narrower pages are centered.
 * All values are in pixels.
 */
class DocumentLayout(
    pageSizes: List<PageSize>,
    val viewportWidth: Float,
    val pageGap: Float,
    val topPadding: Float = 0f,
    val bottomPadding: Float = 0f,
) {
    init {
        require(pageSizes.isNotEmpty()) { "A document needs at least one page" }
        require(viewportWidth > 0f) { "viewportWidth must be positive" }
    }

    /** Pixels per PDF point at zoom 1. */
    val baseScale: Float = viewportWidth / pageSizes.maxOf { it.width }

    val pageCount: Int = pageSizes.size

    private val widths = FloatArray(pageCount) { pageSizes[it].width * baseScale }
    private val heights = FloatArray(pageCount) { pageSizes[it].height * baseScale }
    private val tops = FloatArray(pageCount).also { tops ->
        var y = topPadding
        for (i in 0 until pageCount) {
            tops[i] = y
            y += heights[i] + pageGap
        }
    }

    val totalHeight: Float = tops.last() + heights.last() + bottomPadding

    fun pageTop(index: Int): Float = tops[index]

    fun pageHeight(index: Int): Float = heights[index]

    fun pageWidth(index: Int): Float = widths[index]

    fun pageLeft(index: Int): Float = (viewportWidth - widths[index]) / 2f

    /** Index of the page at vertical position [y]; a gap counts as the page above it. */
    fun pageAt(y: Float): Int {
        var low = 0
        var high = pageCount - 1
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (tops[mid] <= y) low = mid else high = mid - 1
        }
        return low
    }

    /** Pages that overlap the vertical range [top, bottom]. */
    fun pagesBetween(top: Float, bottom: Float): IntRange {
        val first = pageAt(top)
        var last = pageAt(bottom)
        // pageAt returns the page above a gap; skip it if only its gap is visible.
        if (last > first && tops[last] > bottom) last--
        return first..last
    }
}
