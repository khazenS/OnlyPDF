package io.github.khazens.onlypdf.feature.reader.viewer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import io.github.khazens.onlypdf.core.pdf.PageSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * State of the PDF viewer: page layout, zoom and scroll position.
 *
 * The viewport only exists after the viewer has been measured; until then
 * [initialPage] and [initialZoom] are kept and applied on the first layout.
 */
@Stable
class PdfViewerState(
    private val pageSizes: List<PageSize>,
    private val initialPage: Int = 0,
    private val initialZoom: Float = 1f,
) {
    var viewport: Viewport? by mutableStateOf(null)
        private set

    /** True while a pinch or a zoom animation is running. */
    var isZooming: Boolean by mutableStateOf(false)
        internal set

    /** True while the user's finger is on the screen or a fling is running. */
    var isScrolling: Boolean by mutableStateOf(false)
        internal set

    val pageCount: Int get() = pageSizes.size

    val currentPage: Int get() = viewport?.currentPage ?: initialPage

    val zoom: Float get() = viewport?.zoom ?: initialZoom

    internal fun onSizeChanged(width: Float, height: Float, pageGap: Float, topPadding: Float, bottomPadding: Float) {
        if (width <= 0f || height <= 0f) return
        val layout = DocumentLayout(pageSizes, width, pageGap, topPadding, bottomPadding)
        val current = viewport
        viewport = if (current == null) {
            Viewport(layout, height)
                .zoomTo(initialZoom, 0f, 0f)
                .scrollToPage(initialPage)
        } else if (
            current.layout.viewportWidth != width ||
            current.height != height ||
            current.layout.topPadding != topPadding ||
            current.layout.bottomPadding != bottomPadding
        ) {
            current.resized(layout, height)
        } else {
            current
        }
    }

    fun scrollBy(dx: Float, dy: Float) {
        viewport = viewport?.scrollBy(dx, dy)
    }

    fun zoomBy(factor: Float, focus: Offset) {
        viewport = viewport?.zoomBy(factor, focus.x, focus.y)
    }

    fun goToPage(index: Int) {
        viewport = viewport?.scrollToPage(index)
    }

    fun scrollToFraction(fraction: Float) {
        viewport = viewport?.scrollToFraction(fraction)
    }

    private var flingJob: Job? = null

    /** Continues a scroll with the finger's velocity (pixels per second). */
    internal fun startFling(scope: CoroutineScope, velocity: Offset, decay: DecayAnimationSpec<Float>) {
        flingJob?.cancel()
        flingJob = scope.launch { fling(velocity, decay) }
    }

    internal fun stopFling() {
        flingJob?.cancel()
        flingJob = null
    }

    private suspend fun fling(velocity: Offset, decay: DecayAnimationSpec<Float>) {
        isScrolling = true
        try {
            var lastX = 0f
            var lastY = 0f
            val speed = velocity.getDistance()
            if (speed < 1f) return
            // Animate the travelled distance along the fling direction.
            AnimationState(0f, speed).animateDecay(decay) {
                val travelled = value
                val x = -velocity.x / speed * travelled
                val y = -velocity.y / speed * travelled
                val before = viewport
                scrollBy(x - lastX, y - lastY)
                lastX = x
                lastY = y
                if (viewport == before) cancelAnimation() // hit an edge
            }
        } finally {
            isScrolling = false
        }
    }

    /** Double tap: zoom in around [focus], or back to fit width if already zoomed. */
    internal suspend fun toggleZoom(focus: Offset) {
        val start = viewport ?: return
        val target = if (start.zoom > Viewport.MIN_ZOOM + 0.05f) Viewport.MIN_ZOOM else Viewport.DOUBLE_TAP_ZOOM
        isZooming = true
        try {
            val animatable = Animatable(start.zoom)
            animatable.animateTo(target, tween(durationMillis = 250)) {
                viewport = viewport?.zoomTo(value, focus.x, focus.y)
            }
        } finally {
            isZooming = false
        }
    }
}
