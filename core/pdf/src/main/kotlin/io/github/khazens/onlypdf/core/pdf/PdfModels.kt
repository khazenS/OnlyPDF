package io.github.khazens.onlypdf.core.pdf

/** A rectangle on a page, in PDF points with the origin at the page's top-left corner. */
data class PdfRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom
}

/** A point on a page, in PDF points. */
data class PdfPoint(val x: Float, val y: Float)

/** One entry of the document's table of contents. [pageIndex] is null if it points nowhere. */
data class OutlineItem(val title: String, val pageIndex: Int?, val children: List<OutlineItem> = emptyList())

/** One match of a text search. A match that wraps over lines has several rectangles. */
data class SearchHit(val pageIndex: Int, val rects: List<PdfRect>)

sealed interface PdfLink {
    val bounds: PdfRect

    /** A link to another place in the same document. */
    data class Internal(override val bounds: PdfRect, val pageIndex: Int) : PdfLink

    /** A link to a web page, e-mail address or other app. */
    data class External(override val bounds: PdfRect, val uri: String) : PdfLink
}

/** Selected text on one page and the rectangles to highlight it. */
data class TextSelection(val pageIndex: Int, val text: String, val rects: List<PdfRect>)
