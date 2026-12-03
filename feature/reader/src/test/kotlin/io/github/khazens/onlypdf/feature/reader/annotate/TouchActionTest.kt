package io.github.khazens.onlypdf.feature.reader.annotate

import androidx.compose.ui.input.pointer.PointerType
import org.junit.Assert.assertEquals
import org.junit.Test

class TouchActionTest {

    @Test
    fun stylusWritesEvenWithoutATool() {
        assertEquals(TouchAction.DRAW, touchAction(PointerType.Stylus, false, null, fingerDrawing = false))
        assertEquals(TouchAction.DRAW, touchAction(PointerType.Stylus, false, AnnotationTool.HIGHLIGHTER, false))
    }

    @Test
    fun stylusEraserTipAndSideButtonErase() {
        assertEquals(TouchAction.ERASE, touchAction(PointerType.Eraser, false, null, false))
        assertEquals(TouchAction.ERASE, touchAction(PointerType.Stylus, true, AnnotationTool.PEN, false))
        assertEquals(TouchAction.ERASE, touchAction(PointerType.Stylus, false, AnnotationTool.ERASER, false))
    }

    @Test
    fun fingerScrollsUnlessADrawingToolIsOnAndFingerDrawingAllowed() {
        assertEquals(TouchAction.PASS, touchAction(PointerType.Touch, false, null, true))
        // Palm rejection: with finger drawing off, a finger scrolls even in pen mode.
        assertEquals(TouchAction.PASS, touchAction(PointerType.Touch, false, AnnotationTool.PEN, false))
        assertEquals(TouchAction.DRAW, touchAction(PointerType.Touch, false, AnnotationTool.PEN, true))
        assertEquals(TouchAction.ERASE, touchAction(PointerType.Touch, false, AnnotationTool.ERASER, true))
    }

    @Test
    fun notesArePlacedByTapSoTouchesPassThrough() {
        assertEquals(TouchAction.PASS, touchAction(PointerType.Touch, false, AnnotationTool.NOTE, true))
        assertEquals(TouchAction.PASS, touchAction(PointerType.Stylus, false, AnnotationTool.NOTE, true))
    }
}
