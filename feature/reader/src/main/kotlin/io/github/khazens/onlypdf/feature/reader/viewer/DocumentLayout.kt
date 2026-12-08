package io.github.khazens.onlypdf.feature.reader.viewer

import io.github.khazens.onlypdf.core.pdf.PageSize

/**
 * Positions of all pages in a vertical, continuous strip at zoom 1.
 *
 * Pages are placed in rows of [columns] pages (1 = single page, 2 = two-page
 * view). At zoom 1 the widest row fills [viewportWidth]; every page uses the
 * same scale, so smaller pages stay smaller. Rows are centered horizontally and
 * pages are centered vertically inside their row.
 *
 * [topPadding] and [bottomPadding] add empty space before the first and after the
 * last row, so the toolbar does not cover the start of the document.
 * All values are in pixels.
 */
class DocumentLayout(
    pageSizes: List<PageSize>,
    val viewportWidth: Float,
    val pageGap: Float,
    val topPadding: Float = 0f,
    val bottomPadding: Float = 0f,
    val columns: Int = 1,
) {
    init {
        require(pageSizes.isNotEmpty()) { "A document needs at least one page" }
        require(viewportWidth > 0f) { "viewportWidth must be positive" }
        require(columns in 1..2) { "columns must be 1 or 2" }
    }

    val pageCount: Int = pageSizes.size
    private val rowCount: Int = (pageCount + columns - 1) / columns

    private fun rowPages(row: Int): IntRange = row * columns..minOf(row * columns + columns, pageCount) - 1

    /** Pixels per PDF point at zoom 1. */
    val baseScale: Float = run {
        val widestRow = (0 until rowCount).maxOf { row ->
            rowPages(row).sumOf { pageSizes[it].width.toDouble() }.toFloat()
        }
        // Gaps between pages of a row are not scaled, so take them off first.
        (viewportWidth - (columns - 1) * pageGap) / widestRow
    }

    private val widths = FloatArray(pageCount) { pageSizes[it].width * baseScale }
    private val heights = FloatArray(pageCount) { pageSizes[it].height * baseScale }
    private val rowTops = FloatArray(rowCount)
    private val rowHeights = FloatArray(rowCount) { row -> rowPages(row).maxOf { heights[it] } }
    private val lefts = FloatArray(pageCount)
    private val tops = FloatArray(pageCount)

    init {
        var y = topPadding
        for (row in 0 until rowCount) {
            rowTops[row] = y
            val pages = rowPages(row)
            val rowWidth = pages.sumOf { widths[it].toDouble() }.toFloat() + (pages.count() - 1) * pageGap
            var x = (viewportWidth - rowWidth) / 2f
            for (page in pages) {
                lefts[page] = x
                tops[page] = y + (rowHeights[row] - heights[page]) / 2f
                x += widths[page] + pageGap
            }
            y += rowHeights[row] + pageGap
        }
    }

    val totalHeight: Float = rowTops.last() + rowHeights.last() + bottomPadding

    fun pageTop(index: Int): Float = tops[index]

    fun pageHeight(index: Int): Float = heights[index]

    fun pageWidth(index: Int): Float = widths[index]

    fun pageLeft(index: Int): Float = lefts[index]

    /** Top of the row that contains [index]; used to scroll so the whole row shows. */
    fun rowTop(index: Int): Float = rowTops[index / columns]

    /** First page of the row at vertical position [y]; a gap counts as the row above it. */
    fun pageAt(y: Float): Int = rowPages(rowAt(y)).first

    /**
     * Page of the row at [y] under the horizontal position [x]. In two-page view
     * this is the left page unless [x] is on or past the left edge of the right
     * page, so at fit width (center in the gap) it is the left page, and zoomed
     * in on the right page it is the right page.
     */
    fun pageAt(x: Float, y: Float): Int {
        val pages = rowPages(rowAt(y))
        return pages.lastOrNull { lefts[it] <= x } ?: pages.first
    }

    /** Pages that overlap the vertical range [top, bottom]. */
    fun pagesBetween(top: Float, bottom: Float): IntRange {
        val first = rowAt(top)
        var last = rowAt(bottom)
        // rowAt returns the row above a gap; skip it if only its gap is visible.
        if (last > first && rowTops[last] > bottom) last--
        return rowPages(first).first..rowPages(last).last
    }

    /** The page under the point ([x], [y]), or null if the point is in a gap or margin. */
    fun pageAtPoint(x: Float, y: Float): Int? = rowPages(rowAt(y)).firstOrNull { page ->
        x in lefts[page]..lefts[page] + widths[page] && y in tops[page]..tops[page] + heights[page]
    }

    private fun rowAt(y: Float): Int {
        var low = 0
        var high = rowCount - 1
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (rowTops[mid] <= y) low = mid else high = mid - 1
        }
        return low
    }
}
