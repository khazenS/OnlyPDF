package io.github.khazens.onlypdf.feature.reader.viewer

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.abs

/**
 * Pan, pinch-zoom and fling handling for the viewer.
 *
 * Movements smaller than the touch slop are ignored so taps stay taps.
 * Moves are consumed, which also cancels tap detection for drags.
 * [onGestureStart] runs on touch down; if it returns true the down is consumed,
 * so the touch is not seen as a tap (used when it stopped a fling).
 */
internal suspend fun PointerInputScope.detectViewerGestures(
    onGestureStart: () -> Boolean,
    onPan: (Offset) -> Unit,
    onZoom: (factor: Float, centroid: Offset) -> Unit,
    onGestureEnd: (velocity: Offset, wasPinch: Boolean) -> Unit,
) {
    awaitEachGesture {
        // A down consumed by the drawing layer (a pen stroke) is not a scroll.
        val down = awaitFirstDown(requireUnconsumed = true)
        if (onGestureStart()) down.consume()
        val tracker = VelocityTracker()
        tracker.addPosition(down.uptimeMillis, down.position)
        val slop = TouchSlop(viewConfiguration.touchSlop)
        var pastSlop = false
        var wasPinch = false
        var trackedId = down.id

        while (true) {
            val event = awaitPointerEvent()
            val pressed = event.changes.filter { it.pressed }
            if (pressed.isEmpty()) break
            // The drawing layer took over (e.g. a pen touched down, also while the palm
            // was already scrolling): stop at once, without a fling.
            if (event.changes.any { it.isConsumed && it.pressed && (!pastSlop || it.changedToDownIgnoreConsumed()) }) {
                pastSlop = false
                break
            }
            if (pressed.size > 1) wasPinch = true

            var zoom = event.calculateZoom()
            var pan = event.calculatePan()
            if (!pastSlop) {
                pastSlop = slop.add(zoom, pan, event.calculateCentroidSize(useCurrent = false))
                // Apply everything since touch down, so a slow pinch neither stalls nor jumps.
                zoom = slop.zoom
                pan = slop.pan
            }
            if (pastSlop) {
                if (zoom != 1f) onZoom(zoom, event.calculateCentroid())
                if (pan != Offset.Zero) onPan(pan)
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }

            // Follow one finger for the fling velocity; switch if it is lifted.
            val tracked = pressed.firstOrNull { it.id == trackedId } ?: pressed.first().also {
                trackedId = it.id
                tracker.resetTracking()
            }
            tracker.addPosition(tracked.uptimeMillis, tracked.position)
        }

        val velocity = if (pastSlop) tracker.calculateVelocity().let { Offset(it.x, it.y) } else Offset.Zero
        onGestureEnd(velocity, wasPinch)
    }
}

/**
 * Adds up pan and zoom until the gesture moved more than [touchSlop], the same
 * way as Compose's detectTransformGestures. Single events of a slow pinch are
 * all tiny, so only their total counts.
 */
internal class TouchSlop(private val touchSlop: Float) {
    var zoom = 1f
        private set
    var pan = Offset.Zero
        private set

    /**
     * Adds one event. [centroidSize] is the average finger distance from their
     * center (0 for one finger). Returns true once past the slop.
     */
    fun add(zoomChange: Float, panChange: Offset, centroidSize: Float): Boolean {
        zoom *= zoomChange
        pan += panChange
        return abs(1f - zoom) * centroidSize > touchSlop || pan.getDistance() > touchSlop
    }
}
