package io.github.khazens.onlypdf.feature.reader.viewer

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.abs

/**
 * Pan, pinch-zoom and fling handling for the viewer.
 *
 * Movements smaller than the touch slop are ignored so taps stay taps.
 * Moves are consumed, which also cancels tap detection for drags.
 */
internal suspend fun PointerInputScope.detectViewerGestures(
    onGestureStart: () -> Unit,
    onPan: (Offset) -> Unit,
    onZoom: (factor: Float, centroid: Offset) -> Unit,
    onGestureEnd: (velocity: Offset, wasPinch: Boolean) -> Unit,
) {
    awaitEachGesture {
        // A down consumed by the drawing layer (a pen stroke) is not a scroll.
        val down = awaitFirstDown(requireUnconsumed = true)
        onGestureStart()
        val tracker = VelocityTracker()
        tracker.addPosition(down.uptimeMillis, down.position)
        var pastSlop = false
        var totalPan = Offset.Zero
        var wasPinch = false
        var trackedId = down.id

        while (true) {
            val event = awaitPointerEvent()
            val pressed = event.changes.filter { it.pressed }
            if (pressed.isEmpty()) break
            // The drawing layer took over (e.g. a pen touched down): stop scrolling.
            if (event.changes.any { it.isConsumed && it.pressed && !pastSlop }) break
            if (pressed.size > 1) wasPinch = true

            val zoom = event.calculateZoom()
            val pan = event.calculatePan()
            if (!pastSlop) {
                totalPan += pan
                pastSlop = abs(zoom - 1f) > 0.01f || totalPan.getDistance() > viewConfiguration.touchSlop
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
