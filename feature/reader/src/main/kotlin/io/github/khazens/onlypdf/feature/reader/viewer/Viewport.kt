package io.github.khazens.onlypdf.feature.reader.viewer

import androidx.compose.ui.geometry.Rect
import io.github.khazens.onlypdf.core.pdf.PdfPoint
import io.github.khazens.onlypdf.core.pdf.PdfRect

/**
 * The visible window onto a [DocumentLayout]: zoom level and scroll offset.
 *
 * Offsets are in zoomed content pixels, so the visible area is
 * `[offsetX, offsetX + width] x [offsetY, offsetY + height]` of the content
 * scaled by [zoom]. This class is immutable and has no Android dependencies.
 *
 * Page coordinates (PDF points from a page's top-left corner) convert to screen
 * pixels as: `(pageLeft + point * baseScale) * zoom - offset`.
 */
data class Viewport(
    val layout: DocumentLayout,
    val height: Float,
    val zoom: Float = MIN_ZOOM,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
) {
    val width: Float get() = layout.viewportWidth

    private val maxOffsetX: Float get() = (width * zoom - width).coerceAtLeast(0f)
    private val maxOffsetY: Float get() = (layout.totalHeight * zoom - height).coerceAtLeast(0f)

    /** Page under the center of the screen (see [DocumentLayout.pageAt]). */
    val currentPage: Int get() = layout.pageAt((offsetX + width / 2f) / zoom, (offsetY + height / 2f) / zoom)

    val visiblePages: IntRange get() = layout.pagesBetween(offsetY / zoom, (offsetY + height) / zoom)

    /** Scroll progress from 0 (top) to 1 (bottom). */
    val scrollFraction: Float get() = if (maxOffsetY > 0f) offsetY / maxOffsetY else 0f

    fun scrollBy(dx: Float, dy: Float): Viewport = copy(offsetX = offsetX + dx, offsetY = offsetY + dy).clamped()

    /** Changes zoom by [factor] while keeping the content under ([focusX], [focusY]) in place. */
    fun zoomBy(factor: Float, focusX: Float, focusY: Float): Viewport {
        val newZoom = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        return zoomTo(newZoom, focusX, focusY)
    }

    fun zoomTo(newZoom: Float, focusX: Float, focusY: Float): Viewport {
        val target = newZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val contentX = (offsetX + focusX) / zoom
        val contentY = (offsetY + focusY) / zoom
        return copy(zoom = target, offsetX = contentX * target - focusX, offsetY = contentY * target - focusY)
            .clamped()
    }

    /**
     * Shows the top of page [index] just below the top padding (the toolbar area),
     * keeping the zoom.
     */
    fun scrollToPage(index: Int): Viewport {
        val page = index.coerceIn(0, layout.pageCount - 1)
        return copy(offsetY = layout.rowTop(page) * zoom - layout.topPadding).clamped()
    }

    /** Converts a point on the screen to the page under it, in PDF points. */
    fun screenToPage(x: Float, y: Float): Pair<Int, PdfPoint>? {
        val contentX = (x + offsetX) / zoom
        val contentY = (y + offsetY) / zoom
        val page = layout.pageAtPoint(contentX, contentY) ?: return null
        val scale = layout.baseScale
        return page to PdfPoint((contentX - layout.pageLeft(page)) / scale, (contentY - layout.pageTop(page)) / scale)
    }

    /**
     * Converts a screen point to the coordinates of a given [page], even if the
     * point is outside it (a pen stroke may leave the page).
     */
    fun screenToPageOf(page: Int, x: Float, y: Float): PdfPoint {
        val scale = layout.baseScale
        return PdfPoint(
            ((x + offsetX) / zoom - layout.pageLeft(page)) / scale,
            ((y + offsetY) / zoom - layout.pageTop(page)) / scale,
        )
    }

    /** Where a rectangle of a page (in PDF points) is on the screen. */
    fun pageToScreen(page: Int, rect: PdfRect): Rect {
        val scale = layout.baseScale * zoom
        val left = layout.pageLeft(page) * zoom - offsetX
        val top = layout.pageTop(page) * zoom - offsetY
        return Rect(
            left + rect.left * scale,
            top + rect.top * scale,
            left + rect.right * scale,
            top + rect.bottom * scale,
        )
    }

    /**
     * Scrolls so that [rect] on [page] is visible, e.g. a search hit. If it is
     * already fully on screen nothing moves; otherwise it is centered.
     * The usable area is [visibleTop]..[visibleBottom]: the toolbar covers the top
     * and the keyboard may cover the bottom.
     */
    fun scrollToShow(page: Int, rect: PdfRect, visibleTop: Float = 0f, visibleBottom: Float = height): Viewport {
        val onScreen = pageToScreen(page, rect)
        var dx = 0f
        var dy = 0f
        if (onScreen.top < visibleTop || onScreen.bottom > visibleBottom) {
            dy = onScreen.center.y - (visibleTop + visibleBottom) / 2f
        }
        if (onScreen.left < 0f || onScreen.right > width) {
            dx = onScreen.center.x - width / 2f
        }
        return scrollBy(dx, dy)
    }

    fun scrollToFraction(fraction: Float): Viewport = copy(offsetY = fraction.coerceIn(0f, 1f) * maxOffsetY)

    /**
     * Same reading position for a new screen size, e.g. after rotation.
     * The content at the center of the screen stays at the center, so the
     * current page does not change. In two-page view the center row has two
     * pages; [preferredPage] picks which one to keep if it is in that row.
     */
    fun resized(newLayout: DocumentLayout, newHeight: Float, preferredPage: Int? = null): Viewport {
        val centerY = (offsetY + height / 2f) / zoom
        val centerPage = layout.pageAt((offsetX + width / 2f) / zoom, centerY)
        val page = preferredPage?.takeIf { layout.rowTop(it) == layout.rowTop(centerPage) } ?: centerPage
        val withinPage = ((centerY - layout.pageTop(page)) / layout.pageHeight(page)).coerceIn(0f, 1f)
        val newCenterY = newLayout.pageTop(page) + withinPage * newLayout.pageHeight(page)
        val xFraction = if (maxOffsetX > 0f) offsetX / maxOffsetX else 0.5f
        val resized = Viewport(newLayout, newHeight, zoom, 0f, newCenterY * zoom - newHeight / 2f)
        return resized.copy(offsetX = xFraction * resized.maxOffsetX).clamped()
    }

    fun clamped(): Viewport = copy(
        offsetX = offsetX.coerceIn(0f, maxOffsetX),
        offsetY = offsetY.coerceIn(0f, maxOffsetY),
    )

    companion object {
        const val MIN_ZOOM = 1f
        const val MAX_ZOOM = 8f
        const val DOUBLE_TAP_ZOOM = 2.5f
    }
}
