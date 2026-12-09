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
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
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
import io.github.khazens.onlypdf.feature.reader.viewer.Viewport
import kotlin.math.hypot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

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

/** Shows the live stroke under the pen. [InkSurface] in the app; tests use a fake. */
internal interface LiveInk {
    /** Starts a stroke; returns its key, or null if it cannot be drawn yet. */
    fun start(event: MotionEvent, pointerId: Int, stroke: StrokeStart, tool: AnnotationTool?): Any?

    fun add(event: MotionEvent, pointerId: Int, key: Any)

    fun finish(event: MotionEvent, pointerId: Int, key: Any)

    fun cancel(event: MotionEvent?, key: Any)
}

/** Holds the native ink view and how each stroke being drawn began. */
internal class InkSurface : LiveInk {
    var view: InProgressStrokesView? = null
    private val strokes = HashMap<InProgressStrokeId, StrokeStart>()

    /** Strokes started but not yet handed over by the ink view (or cancelled). */
    private val pending = MutableStateFlow(0)

    override fun start(event: MotionEvent, pointerId: Int, stroke: StrokeStart, tool: AnnotationTool?): Any? {
        val ink = view ?: return null
        val viewport = stroke.viewport
        val pixelsPerPoint = viewport.layout.baseScale * viewport.zoom
        val family = if (tool == AnnotationTool.HIGHLIGHTER) StockBrushes.highlighter() else StockBrushes.pressurePen()
        val style = stroke.style
        val brush = Brush.createWithColorIntArgb(family, style.color, style.width * pixelsPerPoint, BRUSH_EPSILON)
        val id = ink.startStroke(event, pointerId, brush)
        strokes[id] = stroke
        pending.value = strokes.size
        return id
    }

    override fun add(event: MotionEvent, pointerId: Int, key: Any) {
        view?.addToStroke(event, pointerId, key as InProgressStrokeId)
    }

    override fun finish(event: MotionEvent, pointerId: Int, key: Any) {
        view?.finishStroke(event, pointerId, key as InProgressStrokeId)
    }

    override fun cancel(event: MotionEvent?, key: Any) {
        strokes.remove(key)
        pending.value = strokes.size
        view?.cancelStroke(key as InProgressStrokeId, event)
    }

    /**
     * Called when the ink view hands the stroke [id] over: passes how it began
     * to [onFinished]. Only then does it stop counting as pending, so whoever
     * waits in [awaitHandover] sees what [onFinished] did.
     */
    fun handOver(id: InProgressStrokeId, onFinished: (StrokeStart) -> Unit) {
        strokes.remove(id)?.let(onFinished)
        pending.value = strokes.size
    }

    /**
     * Waits until the strokes drawn so far reach [InkLayer]'s listener. The ink
     * view hands a finished stroke over only after it has drawn it, which on a
     * slow device comes after a save started right away. A stroke still being
     * drawn is not waited for longer than [HANDOVER_TIMEOUT_MS].
     */
    suspend fun awaitHandover() {
        view?.requestHandoff()
        withTimeoutOrNull(HANDOVER_TIMEOUT_MS) { pending.first { it == 0 } }
    }
}

/**
 * Style and page of a stroke, and the viewport when it began. Its points are
 * converted with that viewport, so a page that moves meanwhile does not shift it.
 */
internal data class StrokeStart(val style: PenStyle, val page: Int, val viewport: Viewport)

/** The layer that shows the live pen stroke with low latency (androidx.ink). */
@Composable
internal fun InkLayer(surface: InkSurface, onStrokeFinished: (Stroke, StrokeStart) -> Unit) {
    val currentOnFinished by rememberUpdatedState(onStrokeFinished)
    AndroidView(
        factory = { context ->
            InProgressStrokesView(context).apply {
                eagerInit()
                addFinishedStrokesListener(
                    object : InProgressStrokesFinishedListener {
                        override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
                            strokes.forEach { (id, stroke) ->
                                surface.handOver(id) { start -> currentOnFinished(stroke, start) }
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
 * A touch it does not use (e.g. a resting palm) is watched until it lifts: a
 * stylus that touches down meanwhile still draws.
 */
@Composable
internal fun rememberDrawingInput(
    controller: AnnotationController,
    viewerState: PdfViewerState,
    surface: LiveInk,
    fingerDrawing: Boolean,
    onStylusUsed: () -> Unit,
): suspend PointerInputScope.() -> Unit {
    val currentFingerDrawing by rememberUpdatedState(fingerDrawing)
    val currentOnStylusUsed by rememberUpdatedState(onStylusUsed)
    return remember(controller, viewerState, surface) {
        {
            awaitEachGesture {
                val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // When the palm and the pen arrive in one event, the pen is the one that counts.
                var down: PointerInputChange? =
                    currentEvent.changes.firstOrNull { it.type.isStylus && it.changedToDownIgnoreConsumed() } ?: first
                while (down != null) {
                    val motion = currentEvent.motionEvent
                    val stylusButton = motion != null && motion.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0
                    if (down.type.isStylus) currentOnStylusUsed()
                    val tool = controller.state.value.tool
                    down = when (touchAction(down.type, stylusButton, tool, currentFingerDrawing)) {
                        TouchAction.PASS -> awaitStylusDown()
                        TouchAction.ERASE -> {
                            erase(down, controller, viewerState)
                            null
                        }
                        TouchAction.DRAW -> {
                            // With no tool chosen, a pen tap stays a tap (links, notes, bars),
                            // unless the palm or a finger is down too.
                            val tapPasses = tool == null && currentEvent.changes.count { it.pressed } == 1
                            draw(
                                down,
                                motion,
                                tool,
                                controller,
                                viewerState,
                                surface,
                                tapPasses,
                                keepDots =
                                tool != null,
                            )
                        }
                    }
                }
            }
        }
    }
}

private val PointerType.isStylus: Boolean get() = this == PointerType.Stylus || this == PointerType.Eraser

/**
 * Lets the touches of a gesture pass to the viewer until they all lift, but
 * returns a stylus that touches down meanwhile (writing with the hand resting
 * on the screen), so it can draw.
 */
private suspend fun AwaitPointerEventScope.awaitStylusDown(): PointerInputChange? {
    // Tracked by id: a hovering stylus is not pressed, but the palm still is.
    val pressed = currentEvent.changes.filter { it.pressed }.map { it.id }.toMutableSet()
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        event.changes.firstOrNull { it.type.isStylus && it.changedToDownIgnoreConsumed() }?.let { return it }
        event.changes.forEach { if (it.pressed) pressed += it.id else pressed -= it.id }
        if (pressed.isEmpty()) return null
    }
}

private suspend fun AwaitPointerEventScope.erase(
    down: PointerInputChange,
    controller: AnnotationController,
    viewerState: PdfViewerState,
) {
    var last: Pair<Int, PdfPoint>? = null
    fun eraseAt(position: Offset) {
        val viewport = viewerState.viewport ?: return
        val (page, point) = viewport.screenToPage(position.x, position.y) ?: return
        // About a fingertip's width, whatever the zoom.
        val tolerance = ERASER_RADIUS_PX / (viewport.layout.baseScale * viewport.zoom)
        val previous = last
        // Also erase between touch points, which are far apart in a fast swipe.
        if (previous != null && previous.first == page) {
            controller.eraseAlong(page, previous.second, point, tolerance)
        } else {
            controller.eraseAt(page, point, tolerance)
        }
        last = page to point
    }
    down.consume()
    // A fling would move the page under the eraser.
    viewerState.stopFling()
    eraseAt(down.position)
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val change = event.changes.firstOrNull { it.id == down.id } ?: break
        event.changes.forEach { it.consume() }
        if (!change.pressed) break
        eraseAt(change.position)
    }
}

/**
 * Draws a stroke with the pointer of [down]. When [tapPasses], the touch is only
 * taken once it moves, so a tap or long press still reaches the viewer. Without
 * [keepDots], a touch that never moved adds nothing. Returns a stylus that
 * touched down while a finger was drawing, so it can draw instead.
 */
private suspend fun AwaitPointerEventScope.draw(
    down: PointerInputChange,
    motion: MotionEvent?,
    tool: AnnotationTool?,
    controller: AnnotationController,
    viewerState: PdfViewerState,
    ink: LiveInk,
    tapPasses: Boolean,
    keepDots: Boolean,
): PointerInputChange? {
    val viewport = viewerState.viewport ?: return null
    if (motion == null) return null
    val page = viewport.screenToPage(down.position.x, down.position.y)?.first ?: return null
    val pointerId = motion.getPointerId(motion.actionIndex)
    val stroke = StrokeStart(controller.state.value.styleFor(tool), page, viewport)
    val key = ink.start(motion, pointerId, stroke, tool) ?: return null
    fun cancel(event: MotionEvent?) = ink.cancel(event, key)

    var taken = !tapPasses
    var moved = false
    if (taken) {
        down.consume()
        // A fling would move the page under the pen.
        viewerState.stopFling()
    }

    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val current = event.motionEvent
        // A second finger means the user wants to scroll or zoom, not draw.
        if (!down.type.isStylus && event.changes.count { it.pressed } > 1) {
            cancel(current)
            event.changes.firstOrNull { it.type.isStylus && it.changedToDownIgnoreConsumed() }?.let { return it }
            panAndZoom(viewerState)
            return null
        }
        val change = event.changes.firstOrNull { it.id == down.id }
        if (change != null && !moved && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
            moved = true
            if (!taken) viewerState.stopFling()
            taken = true
        }
        if (!taken &&
            change != null &&
            change.uptimeMillis - down.uptimeMillis > viewConfiguration.longPressTimeoutMillis
        ) {
            // Held still: a long press (e.g. to select a word), not a stroke.
            cancel(current)
            return null
        }
        if (taken) event.changes.forEach { it.consume() }
        if (change == null || current == null) {
            cancel(current)
            return null
        }
        if (!change.pressed) {
            if (moved || keepDots) ink.finish(current, pointerId, key) else cancel(current)
            return null
        }
        ink.add(current, pointerId, key)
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
 * Turns a finished ink stroke (in screen pixels) into lines of page points. It
 * is cut to the page it started on: parts outside that page are dropped.
 */
internal fun strokeToPageLines(stroke: Stroke, start: StrokeStart): List<List<PdfPoint>> {
    val inputs = stroke.inputs
    val points = List(inputs.size) { i ->
        val input = inputs.get(i)
        start.viewport.screenToPageOf(start.page, input.x, input.y)
    }
    return pageLines(points, start)
}

/** [points] of a stroke cut to its page and thinned out (see [clipToPage] and [thinned]). */
internal fun pageLines(points: List<PdfPoint>, start: StrokeStart): List<List<PdfPoint>> {
    val layout = start.viewport.layout
    val width = layout.pageWidth(start.page) / layout.baseScale
    val height = layout.pageHeight(start.page) / layout.baseScale
    return clipToPage(points, width, height).map(::thinned)
}

/** Drops points closer than [MIN_POINT_DISTANCE] to the previous one, to keep the PDF small. */
internal fun thinned(points: List<PdfPoint>): List<PdfPoint> {
    val result = ArrayList<PdfPoint>(points.size)
    for (point in points) {
        val last = result.lastOrNull()
        if (last == null || hypot(point.x - last.x, point.y - last.y) >= MIN_POINT_DISTANCE) result += point
    }
    return result
}

/**
 * The parts of a line that lie on a page of [width] x [height] points. A line
 * that leaves the page and comes back becomes several lines.
 */
internal fun clipToPage(points: List<PdfPoint>, width: Float, height: Float): List<List<PdfPoint>> {
    if (points.size == 1) {
        val p = points[0]
        return if (p.x in 0f..width && p.y in 0f..height) listOf(points) else emptyList()
    }
    val lines = mutableListOf<MutableList<PdfPoint>>()
    var current: MutableList<PdfPoint>? = null
    for ((a, b) in points.zipWithNext()) {
        val clipped = clipSegment(a, b, width, height)
        if (clipped == null) {
            current = null
            continue
        }
        val (start, end) = clipped
        val line = current ?: mutableListOf(start).also { lines += it }
        line += end
        // Leaving the page ends this line; coming back starts a new one.
        current = if (end == b) line else null
    }
    return lines
}

/** The part of the segment [a]-[b] that is inside the page (Liang-Barsky), or null. */
private fun clipSegment(a: PdfPoint, b: PdfPoint, width: Float, height: Float): Pair<PdfPoint, PdfPoint>? {
    val dx = b.x - a.x
    val dy = b.y - a.y
    var t0 = 0f
    var t1 = 1f
    val p = floatArrayOf(-dx, dx, -dy, dy)
    val q = floatArrayOf(a.x, width - a.x, a.y, height - a.y)
    for (i in 0..3) {
        if (p[i] == 0f) {
            if (q[i] < 0f) return null
            continue
        }
        val t = q[i] / p[i]
        if (p[i] < 0f) {
            if (t > t1) return null
            if (t > t0) t0 = t
        } else {
            if (t < t0) return null
            if (t < t1) t1 = t
        }
    }
    fun at(t: Float) = PdfPoint(a.x + dx * t, a.y + dy * t)
    return (if (t0 == 0f) a else at(t0)) to (if (t1 == 1f) b else at(t1))
}

private const val ERASER_RADIUS_PX = 24f
private const val BRUSH_EPSILON = 0.1f
private const val HANDOVER_TIMEOUT_MS = 2_000L
private const val MIN_POINT_DISTANCE = 0.5f
