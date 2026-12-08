package io.github.khazens.onlypdf.feature.reader.viewer

import androidx.compose.animation.core.exponentialDecay
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import io.github.khazens.onlypdf.core.pdf.PageSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Frames every 16 ms of virtual test time, so animations run in runTest. */
private class TestFrameClock : MonotonicFrameClock {
    private var time = 0L

    override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
        delay(16)
        time += 16_000_000L
        return onFrame(time)
    }
}

class PdfViewerStateTest {

    private fun state() = PdfViewerState(List(50) { PageSize(100f, 200f) }).apply {
        onLayoutChanged(1000f, 2000f, pageGap = 0f, topPadding = 0f, bottomPadding = 0f, columns = 1)
    }

    private fun TestScope.animationScope() = TestScope(testScheduler + TestFrameClock())

    @Test
    fun touchThatStopsAFlingKeepsScrolling() = runTest {
        val state = state()
        val scope = animationScope()
        state.startFling(scope, Offset(0f, -3000f), exponentialDecay())
        scope.testScheduler.advanceTimeBy(100)
        assertTrue(state.isScrolling)

        // A finger catches the fling and starts dragging.
        assertTrue(state.stopFling())
        state.isTouching = true
        // The cancelled fling finishes its cleanup afterwards.
        scope.testScheduler.advanceUntilIdle()

        assertTrue(state.isScrolling)
        state.isTouching = false
        assertFalse(state.isScrolling)
    }

    @Test
    fun newFlingIsNotEndedByTheOldOne() = runTest {
        val state = state()
        val scope = animationScope()
        state.startFling(scope, Offset(0f, -3000f), exponentialDecay())
        scope.testScheduler.advanceTimeBy(100)
        state.startFling(scope, Offset(0f, -3000f), exponentialDecay())
        scope.testScheduler.advanceTimeBy(50)
        assertTrue(state.isScrolling)

        scope.testScheduler.advanceUntilIdle()
        assertFalse(state.isScrolling)
    }

    @Test
    fun flingKeepsScrollingAfterTheFirstFrame() = runTest {
        val state = state()
        val scope = animationScope()
        // Finger moved up: the content keeps scrolling down.
        state.startFling(scope, Offset(0f, -3000f), exponentialDecay())
        scope.testScheduler.advanceTimeBy(100)
        assertTrue(state.viewport!!.offsetY > 50f)

        scope.testScheduler.advanceUntilIdle()
        assertFalse(state.isScrolling)
    }

    @Test
    fun flingStopsAtTheTop() = runTest {
        val state = state()
        val scope = animationScope()
        state.startFling(scope, Offset(0f, 3000f), exponentialDecay())
        scope.testScheduler.advanceTimeBy(100)
        assertFalse(state.isScrolling)
        assertEquals(0f, state.viewport!!.offsetY)
    }

    @Test
    fun stopFlingWithoutFlingReportsNothing() {
        assertFalse(state().stopFling())
    }

    @Test
    fun flingSpeedIsLimited() {
        val clamped = PdfViewerState.clampVelocity(Offset(30_000f, 40_000f), max = 8_000f)
        assertEquals(8_000f, clamped.getDistance(), 0.1f)
        // The direction stays the same.
        assertEquals(0.75f, clamped.x / clamped.y, 0.001f)
        assertEquals(Offset(100f, 0f), PdfViewerState.clampVelocity(Offset(100f, 0f), max = 8_000f))
    }

    @Test
    fun hugeFlingTravelsLikeTheMaximumOne() = runTest {
        val fast = state()
        val limited = state()
        val scope = animationScope()
        fast.startFling(scope, Offset(0f, -500_000f), exponentialDecay(), maxVelocity = 8_000f)
        limited.startFling(scope, Offset(0f, -8_000f), exponentialDecay(), maxVelocity = 8_000f)
        scope.testScheduler.advanceUntilIdle()
        assertEquals(limited.viewport!!.offsetY, fast.viewport!!.offsetY, 1f)
    }

    @Test
    fun secondDoubleTapReplacesTheFirstAnimation() = runTest {
        val state = state()
        val scope = animationScope()
        state.toggleZoom(scope, Offset(500f, 500f))
        scope.testScheduler.advanceTimeBy(100)
        assertTrue(state.isZooming)
        val midway = state.zoom
        assertTrue(midway > 1f && midway < Viewport.DOUBLE_TAP_ZOOM)

        // Zoomed above fit width, so the second double tap zooms back out.
        state.toggleZoom(scope, Offset(500f, 500f))
        scope.testScheduler.advanceTimeBy(100)
        assertTrue(state.isZooming)

        scope.testScheduler.advanceUntilIdle()
        assertFalse(state.isZooming)
        assertEquals(Viewport.MIN_ZOOM, state.zoom, 0.001f)
    }

    @Test
    fun newGestureStopsTheZoomAnimation() = runTest {
        val state = state()
        val scope = animationScope()
        state.toggleZoom(scope, Offset(500f, 500f))
        scope.testScheduler.advanceTimeBy(100)

        state.stopZoomAnimation()
        assertFalse(state.isZooming)
        val zoom = state.zoom
        scope.testScheduler.advanceUntilIdle()
        assertEquals(zoom, state.zoom)
        assertFalse(state.isZooming)
    }

    @Test
    fun currentPageFollowsTheViewport() {
        val state = state()
        assertEquals(0, state.currentPage)
        state.goToPage(10)
        assertEquals(10, state.currentPage)
    }
}
