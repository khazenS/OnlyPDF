package io.github.khazens.onlypdf.feature.reader.viewer

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchSlopTest {

    private val touchSlop = 18f

    @Test
    fun slowPinchPassesTheSlopAndKeepsAllItsZoom() {
        val slop = TouchSlop(touchSlop)
        // Fingers 300 px from their center, spreading 0.5 % per event: every single
        // event is far below any per-event threshold.
        var events = 0
        while (!slop.add(1.005f, Offset.Zero, centroidSize = 300f)) {
            events++
            assertTrue("never passed the slop", events < 100)
        }
        events++

        // 300 px * |1 - zoom| > 18 px needs a 6 % zoom: about 12 events.
        assertEquals(12, events)
        // Nothing is lost: the zoom applied at the slop is the whole zoom so far.
        assertEquals(Math.pow(1.005, events.toDouble()).toFloat(), slop.zoom, 0.0001f)
    }

    @Test
    fun smallMovesAddUpToADrag() {
        val slop = TouchSlop(touchSlop)
        repeat(4) { assertFalse(slop.add(1f, Offset(0f, 4f), centroidSize = 0f)) }
        assertTrue(slop.add(1f, Offset(0f, 4f), centroidSize = 0f))
        assertEquals(Offset(0f, 20f), slop.pan)
    }

    @Test
    fun tinyJitterStaysATap() {
        val slop = TouchSlop(touchSlop)
        repeat(20) { i ->
            val jitter = if (i % 2 == 0) 2f else -2f
            assertFalse(slop.add(1f, Offset(jitter, jitter), centroidSize = 0f))
        }
    }
}
