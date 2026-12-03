package io.github.khazens.onlypdf.feature.reader.viewer

/**
 * The visible window onto a [DocumentLayout]: zoom level and scroll offset.
 *
 * Offsets are in zoomed content pixels, so the visible area is
 * `[offsetX, offsetX + width] x [offsetY, offsetY + height]` of the content
 * scaled by [zoom]. This class is immutable and has no Android dependencies.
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

    /** Page under the vertical center of the screen. */
    val currentPage: Int get() = layout.pageAt((offsetY + height / 2f) / zoom)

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
        return copy(offsetY = layout.pageTop(page) * zoom - layout.topPadding).clamped()
    }

    fun scrollToFraction(fraction: Float): Viewport = copy(offsetY = fraction.coerceIn(0f, 1f) * maxOffsetY)

    /**
     * Same reading position for a new screen size, e.g. after rotation.
     * The content at the center of the screen stays at the center, so the
     * current page does not change.
     */
    fun resized(newLayout: DocumentLayout, newHeight: Float): Viewport {
        val centerY = (offsetY + height / 2f) / zoom
        val page = layout.pageAt(centerY)
        val withinPage = (centerY - layout.pageTop(page)) / layout.pageHeight(page)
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
