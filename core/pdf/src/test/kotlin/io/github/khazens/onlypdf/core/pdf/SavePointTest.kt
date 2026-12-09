package io.github.khazens.onlypdf.core.pdf

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavePointTest {

    @Test
    fun undoBackToTheSavedStateIsClean() {
        val point = SavePoint()
        point.onEdit()
        assertTrue(point.hasUnsavedChanges)
        point.onUndo()
        assertFalse(point.hasUnsavedChanges)
        point.onRedo()
        assertTrue(point.hasUnsavedChanges)
    }

    @Test
    fun redoBackToTheSavedStateIsClean() {
        val point = SavePoint()
        point.onEdit()
        point.markSaved(point.current)
        point.onUndo()
        assertTrue(point.hasUnsavedChanges)
        point.onRedo()
        assertFalse(point.hasUnsavedChanges)
    }

    @Test
    fun newEditAfterUndoStaysDirty() {
        val point = SavePoint()
        point.onEdit()
        point.markSaved(point.current)
        point.onUndo()
        // Drops the saved state from the redo list: it can never come back.
        point.onEdit()
        assertTrue(point.hasUnsavedChanges)
        point.onUndo()
        assertTrue(point.hasUnsavedChanges)
        point.onRedo()
        assertTrue(point.hasUnsavedChanges)
    }

    @Test
    fun undoAndRedoPastTheEndsAreIgnored() {
        val point = SavePoint()
        point.onUndo()
        assertFalse(point.hasUnsavedChanges)
        point.onEdit()
        point.onRedo()
        point.onUndo()
        assertFalse(point.hasUnsavedChanges)
    }
}
