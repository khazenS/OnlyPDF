package io.github.khazens.onlypdf.feature.reader.viewer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import io.github.khazens.onlypdf.core.pdf.PageSize
import io.github.khazens.onlypdf.core.pdf.PdfRect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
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

    /** True while the user drags or pinches (past the touch slop, so not for taps). */
    internal var isTouching: Boolean by mutableStateOf(false)

    private var isFlinging: Boolean by mutableStateOf(false)

    /** True while the user is dragging or pinching, or a fling is running. */
    val isScrolling: Boolean get() = isTouching || isFlinging

    val pageCount: Int get() = pageSizes.size

    private var singlePage: Int? = null

    // Derived so that readers are only notified when the page changes, not on
    // every scrolled pixel.
    private val currentPageState = derivedStateOf { viewport?.currentPage ?: initialPage }

    val currentPage: Int get() = currentPageState.value

    val zoom: Float get() = viewport?.zoom ?: initialZoom

    internal fun onLayoutChanged(
        width: Float,
        height: Float,
        pageGap: Float,
        topPadding: Float,
        bottomPadding: Float,
        columns: Int,
    ) {
        if (width <= 0f || height <= 0f) return
        val layout = DocumentLayout(pageSizes, width, pageGap, topPadding, bottomPadding, columns)
        val current = viewport
        viewport = if (current == null) {
            Viewport(layout, height)
                .zoomTo(initialZoom, 0f, 0f)
                .scrollToPage(initialPage)
        } else if (
            current.layout.viewportWidth != width ||
            current.height != height ||
            current.layout.topPadding != topPadding ||
            current.layout.bottomPadding != bottomPadding ||
            current.layout.columns != columns
        ) {
            // Remember the exact page when entering two-page view, so leaving it
            // returns to that page and not to the first page of its row.
            if (current.layout.columns == 1) singlePage = current.currentPage
            current.resized(layout, height, preferredPage = singlePage)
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

    /**
     * Scrolls so that [rect] of [page] is visible below the toolbar ([visibleTop] px)
     * and above the keyboard ([hiddenBottom] px covered at the bottom).
     */
    fun showRect(page: Int, rect: PdfRect, visibleTop: Float, hiddenBottom: Float = 0f) {
        viewport = viewport?.let { it.scrollToShow(page, rect, visibleTop, it.height - hiddenBottom) }
    }

    fun scrollToFraction(fraction: Float) {
        viewport = viewport?.scrollToFraction(fraction)
    }

    private var flingJob: Job? = null
    private var zoomJob: Job? = null

    /**
     * Continues a scroll with the finger's velocity (pixels per second), limited
     * to [maxVelocity].
     */
    internal fun startFling(
        scope: CoroutineScope,
        velocity: Offset,
        decay: DecayAnimationSpec<Float>,
        maxVelocity: Float = Float.MAX_VALUE,
    ) {
        stopFling()
        val clamped = clampVelocity(velocity, maxVelocity)
        if (clamped.getDistance() < 1f) return
        isFlinging = true
        // Started lazily so that flingJob is set before the fling can finish.
        val job = scope.launch(start = CoroutineStart.LAZY) { fling(clamped, decay) }
        flingJob = job
        job.start()
    }

    /** Stops a running fling. Returns true if there was one, e.g. so the touch that stopped it is no tap. */
    internal fun stopFling(): Boolean {
        val wasFlinging = flingJob?.isActive == true
        flingJob?.cancel()
        flingJob = null
        isFlinging = false
        return wasFlinging
    }

    private suspend fun fling(velocity: Offset, decay: DecayAnimationSpec<Float>) {
        val job = currentCoroutineContext().job
        try {
            var lastX = 0f
            var lastY = 0f
            val speed = velocity.getDistance()
            // Animate the travelled distance along the fling direction.
            AnimationState(0f, speed).animateDecay(decay) {
                val travelled = value
                val x = -velocity.x / speed * travelled
                val y = -velocity.y / speed * travelled
                val dx = x - lastX
                val dy = y - lastY
                val before = viewport
                scrollBy(dx, dy)
                lastX = x
                lastY = y
                // Hit an edge. The first frame does not move at all, so it does not count.
                if ((dx != 0f || dy != 0f) && viewport == before) cancelAnimation()
            }
        } finally {
            // A cancelled fling must not reset the state of a newer fling or touch.
            if (flingJob === job) {
                flingJob = null
                isFlinging = false
            }
        }
    }

    /**
     * Double tap: zoom in around [focus], or back to fit width if already zoomed.
     * A running zoom animation is replaced.
     */
    internal fun toggleZoom(scope: CoroutineScope, focus: Offset) {
        stopZoomAnimation()
        val start = viewport ?: return
        val target = if (start.zoom > Viewport.MIN_ZOOM + 0.05f) Viewport.MIN_ZOOM else Viewport.DOUBLE_TAP_ZOOM
        isZooming = true
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                Animatable(start.zoom).animateTo(target, tween(durationMillis = 250)) {
                    viewport = viewport?.zoomTo(value, focus.x, focus.y)
                }
            } finally {
                // A replaced animation must not end the zoom state of the new one.
                if (zoomJob === coroutineContext.job) {
                    zoomJob = null
                    isZooming = false
                }
            }
        }
        zoomJob = job
        job.start()
    }

    /** Stops a double-tap zoom animation, e.g. when a new gesture starts. */
    internal fun stopZoomAnimation() {
        val job = zoomJob ?: return
        job.cancel()
        zoomJob = null
        isZooming = false
    }

    internal companion object {
        /** [velocity] with its speed limited to [max], keeping the direction. */
        fun clampVelocity(velocity: Offset, max: Float): Offset {
            val speed = velocity.getDistance()
            return if (speed > max && speed > 0f) velocity * (max / speed) else velocity
        }
    }
}
