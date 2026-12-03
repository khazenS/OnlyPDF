package io.github.khazens.onlypdf.feature.reader.annotate

import android.graphics.Matrix
import android.view.MotionEvent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.brush.Brush
import androidx.ink.brush.StockBrushes
import androidx.ink.strokes.Stroke
import io.github.khazens.onlypdf.core.pdf.PdfPoint
import io.github.khazens.onlypdf.feature.reader.viewer.PdfViewerState
import kotlin.math.hypot

/** What a touch does while notes can be drawn. */
internal enum class TouchAction { DRAW, ERASE, PASS }

/**
 * Decides who handles a touch. A stylus always writes (or erases with its
 * eraser tip or side button), so no tool needs to be picked first. A finger
 * only writes when a tool is chosen and finger drawing is on; otherwise it
 * scrolls. Sticky notes are placed with a tap, so they pass through.
 */
internal fun touchAction(
    type: PointerType,
    stylusButton: Boolean,
    tool: AnnotationTool?,
    fingerDrawing: Boolean,
): TouchAction = when (type) {
    PointerType.Eraser -> TouchAction.ERASE
    PointerType.Stylus -> when {
        stylusButton || tool == AnnotationTool.ERASER -> TouchAction.ERASE
        tool == AnnotationTool.NOTE -> TouchAction.PASS
        else -> TouchAction.DRAW
    }
    else -> when {
        tool == null || tool == AnnotationTool.NOTE || !fingerDrawing -> TouchAction.PASS
        tool == AnnotationTool.ERASER -> TouchAction.ERASE
        else -> TouchAction.DRAW
    }
}

/** Holds the native ink view and the style of each stroke while it is drawn. */
internal class InkSurface {
    var view: InProgressStrokesView? = null
    val styles = HashMap<InProgressStrokeId, Pair<PenStyle, Int>>()
}

/** The layer that shows the live pen stroke with low latency (androidx.ink). */
@Composable
internal fun InkLayer(surface: InkSurface, onStrokeFinished: (Stroke, PenStyle, page: Int) -> Unit) {
    val currentOnFinished by rememberUpdatedState(onStrokeFinished)
    AndroidView(
        factory = { context ->
            InProgressStrokesView(context).apply {
                eagerInit()
                addFinishedStrokesListener(
                    object : InProgressStrokesFinishedListener {
                        override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
                            strokes.forEach { (id, stroke) ->
                                surface.styles.remove(id)?.let { (style, page) ->
                                    currentOnFinished(stroke, style, page)
                                }
                            }
                            // The viewer draws a preview from now on, so the live copy can go.
                            removeFinishedStrokes(strokes.keys)
                        }
                    },
                )
                surface.view = this
            }
        },
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coordinates ->
                // Touch positions are relative to the window; the ink view may not start at (0, 0).
                val position = coordinates.positionInWindow()
                surface.view?.motionEventToViewTransform = Matrix().apply { setTranslate(-position.x, -position.y) }
            },
    )
}

/**
 * Touch handling for drawing, installed in the viewer's initial pass. It
 * consumes the touches it uses, so the viewer does not scroll under the pen.
 */
@Composable
internal fun rememberDrawingInput(
    controller: AnnotationController,
    viewerState: PdfViewerState,
    surface: InkSurface,
    fingerDrawing: Boolean,
    onStylusUsed: () -> Unit,
): suspend PointerInputScope.() -> Unit {
    val currentFingerDrawing by rememberUpdatedState(fingerDrawing)
    val currentOnStylusUsed by rememberUpdatedState(onStylusUsed)
    return remember(controller, viewerState, surface) {
        {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val motion = currentEvent.motionEvent
                val stylusButton = motion != null && motion.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0
                if (down.type == PointerType.Stylus || down.type == PointerType.Eraser) currentOnStylusUsed()
                val tool = controller.state.value.tool
                when (touchAction(down.type, stylusButton, tool, currentFingerDrawing)) {
                    TouchAction.PASS -> Unit
                    TouchAction.ERASE -> erase(down, controller, viewerState)
                    TouchAction.DRAW -> draw(down, motion, tool, controller, viewerState, surface)
                }
            }
        }
    }
}

private suspend fun AwaitPointerEventScope.erase(
    down: PointerInputChange,
    controller: AnnotationController,
    viewerState: PdfViewerState,
) {
    fun eraseAt(position: Offset) {
        val viewport = viewerState.viewport ?: return
        val (page, point) = viewport.screenToPage(position.x, position.y) ?: return
        // About a fingertip's width, whatever the zoom.
        val tolerance = ERASER_RADIUS_PX / (viewport.layout.baseScale * viewport.zoom)
        controller.eraseAt(page, point, tolerance)
    }
    down.consume()
    eraseAt(down.position)
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val change = event.changes.firstOrNull { it.id == down.id } ?: break
        event.changes.forEach { it.consume() }
        if (!change.pressed) break
        eraseAt(change.position)
    }
}

private suspend fun AwaitPointerEventScope.draw(
    down: PointerInputChange,
    motion: MotionEvent?,
    tool: AnnotationTool?,
    controller: AnnotationController,
    viewerState: PdfViewerState,
    surface: InkSurface,
) {
    val ink = surface.view ?: return
    val viewport = viewerState.viewport ?: return
    if (motion == null) return
    val page = viewport.screenToPage(down.position.x, down.position.y)?.first ?: return
    down.consume()

    val style = controller.state.value.styleFor(tool)
    val pixelsPerPoint = viewport.layout.baseScale * viewport.zoom
    val family = if (tool == AnnotationTool.HIGHLIGHTER) StockBrushes.highlighter() else StockBrushes.pressurePen()
    val brush = Brush.createWithColorIntArgb(family, style.color, style.width * pixelsPerPoint, BRUSH_EPSILON)
    val pointerId = motion.getPointerId(motion.actionIndex)
    val strokeId = ink.startStroke(motion, pointerId, brush)
    surface.styles[strokeId] = style to page

    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val current = event.motionEvent
        // A second finger means the user wants to scroll or zoom, not draw.
        if (down.type != PointerType.Stylus && event.changes.count { it.pressed } > 1) {
            surface.styles.remove(strokeId)
            ink.cancelStroke(strokeId, current)
            panAndZoom(viewerState)
            return
        }
        val change = event.changes.firstOrNull { it.id == down.id }
        event.changes.forEach { it.consume() }
        if (change == null || current == null) {
            surface.styles.remove(strokeId)
            ink.cancelStroke(strokeId, current)
            return
        }
        if (!change.pressed) {
            ink.finishStroke(current, pointerId, strokeId)
            return
        }
        ink.addToStroke(current, pointerId, strokeId)
    }
}

/** Two-finger scrolling and zooming while a finger-drawing tool is active. */
private suspend fun AwaitPointerEventScope.panAndZoom(viewerState: PdfViewerState) {
    viewerState.isZooming = true
    try {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.none { it.pressed }) break
            val pan = event.calculatePan()
            viewerState.scrollBy(-pan.x, -pan.y)
            viewerState.zoomBy(event.calculateZoom(), event.calculateCentroid())
            event.changes.forEach { it.consume() }
        }
    } finally {
        viewerState.isZooming = false
    }
}

/**
 * Turns a finished ink stroke (in screen pixels) into page points, dropping
 * points closer than [MIN_POINT_DISTANCE] to keep the PDF small.
 */
internal fun strokeToPagePoints(stroke: Stroke, page: Int, viewerState: PdfViewerState): List<PdfPoint> {
    val viewport = viewerState.viewport ?: return emptyList()
    val inputs = stroke.inputs
    val points = ArrayList<PdfPoint>(inputs.size)
    for (i in 0 until inputs.size) {
        val input = inputs.get(i)
        val point = viewport.screenToPageOf(page, input.x, input.y)
        val last = points.lastOrNull()
        if (last == null || hypot(point.x - last.x, point.y - last.y) >= MIN_POINT_DISTANCE) points += point
    }
    return points
}

private const val ERASER_RADIUS_PX = 24f
private const val BRUSH_EPSILON = 0.1f
private const val MIN_POINT_DISTANCE = 0.5f
