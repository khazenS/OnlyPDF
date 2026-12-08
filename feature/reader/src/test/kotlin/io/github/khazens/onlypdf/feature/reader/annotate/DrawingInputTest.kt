package io.github.khazens.onlypdf.feature.reader.annotate

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.khazens.onlypdf.core.pdf.PageSize
import io.github.khazens.onlypdf.feature.reader.viewer.PdfViewerState
import io.github.khazens.onlypdf.feature.reader.viewer.detectViewerGestures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Records the live strokes the drawing input starts. */
private class FakeInk : LiveInk {
    val started = mutableListOf<StrokeStart>()
    val finished = mutableListOf<StrokeStart>()
    var cancelled = 0

    override fun start(event: MotionEvent, pointerId: Int, stroke: StrokeStart, tool: AnnotationTool?): Any {
        started += stroke
        return started.size - 1
    }

    override fun add(event: MotionEvent, pointerId: Int, key: Any) = Unit

    override fun finish(event: MotionEvent, pointerId: Int, key: Any) {
        finished += started[key as Int]
    }

    override fun cancel(event: MotionEvent?, key: Any) {
        cancelled++
    }
}

/**
 * The drawing input together with the viewer's tap and scroll gestures, fed
 * with real MotionEvents of fingers and a stylus.
 */
@RunWith(RobolectricTestRunner::class)
class DrawingInputTest {

    @get:Rule
    val compose = createComposeRule()

    private val ink = FakeInk()
    private val notes = AnnotationController(FakeEditor(), CoroutineScope(Dispatchers.Unconfined))
    private val state = PdfViewerState(List(3) { PageSize(600f, 800f) })
    private lateinit var view: View
    private lateinit var flingScope: CoroutineScope
    private var taps = 0
    private var longPresses = 0
    private var pans = 0
    private var zooms = 0
    private var stylusUses = 0
    private var fingerDrawing = false

    @Before
    fun setUp() {
        compose.setContent {
            view = LocalView.current
            flingScope = rememberCoroutineScope()
            val decay = splineBasedDecay<Float>(LocalDensity.current)
            val drawingInput = rememberDrawingInput(notes, state, ink, fingerDrawing, onStylusUsed = { stylusUses++ })
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { drawingInput() }
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { taps++ }, onLongPress = { longPresses++ })
                    }
                    .pointerInput(Unit) {
                        detectViewerGestures(
                            onGestureStart = { state.stopFling() },
                            onPan = { pan ->
                                pans++
                                state.scrollBy(-pan.x, -pan.y)
                            },
                            onZoom = { _, _ -> zooms++ },
                            onGestureEnd = { velocity, wasPinch ->
                                if (!wasPinch) state.startFling(flingScope, velocity, decay)
                            },
                        )
                    },
            )
        }
        compose.runOnIdle {
            state.onLayoutChanged(view.width.toFloat(), view.height.toFloat(), 0f, 0f, 0f, 1)
        }
    }

    // --- MotionEvent helpers ---------------------------------------------------------

    private class Pointer(val id: Int, val tool: Int, var x: Float, var y: Float)

    private val down = mutableListOf<Pointer>()

    /**
     * Some tablets report pen and fingers as one touchscreen (one source); on
     * others the source changes when the pen joins, which makes Compose cancel
     * and re-send the palm together with the pen.
     */
    private var oneSource = false
    private val downTime = SystemClock.uptimeMillis()
    private var time = downTime

    private fun send(action: Int, index: Int = 0) {
        val properties = down.map {
            MotionEvent.PointerProperties().apply {
                id = it.id
                toolType = it.tool
            }
        }.toTypedArray()
        val coords = down.map {
            MotionEvent.PointerCoords().apply {
                x = it.x
                y = it.y
                pressure = 1f
                size = 1f
            }
        }.toTypedArray()
        val stylus = down.any { it.tool == MotionEvent.TOOL_TYPE_STYLUS }
        val source = when {
            oneSource -> InputDevice.SOURCE_TOUCHSCREEN or InputDevice.SOURCE_STYLUS
            stylus -> InputDevice.SOURCE_STYLUS
            else -> InputDevice.SOURCE_TOUCHSCREEN
        }
        val event = MotionEvent.obtain(
            downTime, time, action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), down.size,
            properties, coords, 0, 0, 1f, 1f, 0, 0, source, 0,
        )
        compose.runOnIdle { view.dispatchTouchEvent(event) }
        event.recycle()
    }

    private fun press(id: Int, tool: Int, x: Float, y: Float) {
        time += 10
        down += Pointer(id, tool, x, y)
        send(if (down.size == 1) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_POINTER_DOWN, down.size - 1)
    }

    private fun move(id: Int, dx: Float, dy: Float, steps: Int = 5) {
        val pointer = down.first { it.id == id }
        repeat(steps) {
            time += 10
            pointer.x += dx / steps
            pointer.y += dy / steps
            send(MotionEvent.ACTION_MOVE)
        }
    }

    private fun lift(id: Int) {
        time += 10
        val index = down.indexOfFirst { it.id == id }
        send(if (down.size == 1) MotionEvent.ACTION_UP else MotionEvent.ACTION_POINTER_UP, index)
        down.removeAt(index)
        compose.waitForIdle()
    }

    private val finger = MotionEvent.TOOL_TYPE_FINGER
    private val stylus = MotionEvent.TOOL_TYPE_STYLUS

    // --- Tests ---------------------------------------------------------------------------

    @Test
    fun penDrawsWhileThePalmRests() = penDrawsWhileThePalmRests(oneSource = false)

    @Test
    fun penDrawsWhileThePalmRestsOnOneSource() = penDrawsWhileThePalmRests(oneSource = true)

    private fun penDrawsWhileThePalmRests(oneSource: Boolean) {
        this.oneSource = oneSource
        press(0, finger, 250f, 420f) // the hand touches first
        press(1, stylus, 200f, 300f)
        move(1, 100f, 50f)
        move(0, 5f, 30f) // the palm shifts a little while writing
        lift(1)
        lift(0)

        assertEquals(1, ink.finished.size)
        assertEquals(0, taps + zooms + pans)
    }

    @Test
    fun penDrawsAfterThePalmStartedScrolling() = penDrawsAfterThePalmStartedScrolling(oneSource = false)

    @Test
    fun penDrawsAfterThePalmStartedScrollingOnOneSource() = penDrawsAfterThePalmStartedScrolling(oneSource = true)

    private fun penDrawsAfterThePalmStartedScrolling(oneSource: Boolean) {
        this.oneSource = oneSource
        press(0, finger, 250f, 420f)
        move(0, 0f, -60f) // the palm drags the page first
        val pansBeforePen = pans
        assertTrue(pansBeforePen > 0)

        press(1, stylus, 200f, 300f)
        move(1, 100f, 50f)
        move(0, 0f, -60f)
        lift(1)
        lift(0)

        assertEquals(1, ink.finished.size)
        assertEquals(pansBeforePen, pans)
        assertEquals(0, zooms)
        compose.runOnIdle { assertTrue(!state.isScrolling) } // no fling after the palm lifts
    }

    @Test
    fun penStopsAFlingAndKeepsTheViewportOfTheStrokeStart() {
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { state.startFling(flingScope, Offset(0f, -8000f), splineBasedDecay(compose.density)) }
        compose.mainClock.advanceTimeBy(50)
        compose.runOnIdle { assertTrue(state.isScrolling) }

        notes.setTool(AnnotationTool.PEN)
        press(1, stylus, 200f, 300f)
        val atStart = state.viewport
        move(1, 100f, 50f)
        compose.mainClock.advanceTimeBy(500)
        lift(1)

        assertEquals(atStart, state.viewport) // the page did not move under the pen
        assertEquals(atStart, ink.finished.single().viewport)
    }

    @Test
    fun penTapWithoutAToolIsATapNotADot() {
        press(1, stylus, 200f, 300f)
        lift(1)

        assertEquals(1, taps)
        assertTrue(ink.finished.isEmpty())
        assertEquals(1, ink.cancelled)
    }

    @Test
    fun penLongPressWithoutAToolSelectsInsteadOfDrawing() {
        press(1, stylus, 200f, 300f)
        compose.mainClock.advanceTimeBy(1000)
        time += 1000
        move(1, 1f, 0f, steps = 1)
        lift(1)

        assertEquals(1, longPresses)
        assertTrue(ink.finished.isEmpty())
    }

    @Test
    fun penStrokeWithoutAToolDrawsAndIsNotATap() {
        press(1, stylus, 200f, 300f)
        move(1, 100f, 50f)
        lift(1)

        assertEquals(1, ink.finished.size)
        assertEquals(0, taps + pans)
    }

    @Test
    fun penTapWithThePenToolMakesADot() {
        notes.setTool(AnnotationTool.PEN)
        press(1, stylus, 200f, 300f)
        lift(1)

        assertEquals(1, ink.finished.size)
        assertEquals(0, taps)
    }

    @Test
    fun fingerScrollsWhenFingerDrawingIsOff() {
        notes.setTool(AnnotationTool.PEN)
        press(0, finger, 250f, 420f)
        move(0, 0f, -60f)
        lift(0)

        assertTrue(pans > 0)
        assertTrue(ink.started.isEmpty())
    }
}
