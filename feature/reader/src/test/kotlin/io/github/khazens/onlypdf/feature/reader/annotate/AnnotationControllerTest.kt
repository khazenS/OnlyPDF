package io.github.khazens.onlypdf.feature.reader.annotate

import io.github.khazens.onlypdf.core.pdf.AnnotationInfo
import io.github.khazens.onlypdf.core.pdf.AnnotationKind
import io.github.khazens.onlypdf.core.pdf.MarkupStyle
import io.github.khazens.onlypdf.core.pdf.PdfPoint
import io.github.khazens.onlypdf.core.pdf.PdfRect
import io.github.khazens.onlypdf.core.pdf.TextSelection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AnnotationControllerTest {

    private val editor = FakeEditor()
    private val line = listOf(PdfPoint(0f, 0f), PdfPoint(10f, 10f))

    @Test
    fun strokeIsPreviewedUntilSavedThenMarkedWithRevision() = runTest {
        val notes = AnnotationController(editor, backgroundScope)
        editor.inkGate = CompletableDeferred()

        notes.addStroke(0, listOf(line), PenStyle(0, 2f))
        runCurrent()
        // Still saving: the preview is shown without a revision.
        assertNull(notes.previews.value.single().revision)

        editor.inkGate!!.complete(Unit)
        runCurrent()
        assertEquals(1, notes.previews.value.single().revision)

        advanceTimeBy(AnnotationController.PREVIEW_LIFETIME_MS + 1)
        assertTrue(notes.previews.value.isEmpty())
    }

    @Test
    fun awaitEditsWaitsForAStrokeStillBeingAdded() = runTest {
        val notes = AnnotationController(editor, backgroundScope)
        editor.inkGate = CompletableDeferred()
        notes.addStroke(0, listOf(line), PenStyle(0, 2f))
        val waiting = async { notes.awaitEdits() }
        runCurrent()
        assertFalse(waiting.isCompleted)

        editor.inkGate!!.complete(Unit)
        runCurrent()
        // Done once the stroke is in, not when its preview goes away later.
        assertTrue(waiting.isCompleted)
        assertEquals(1, editor.inks.size)
    }

    @Test
    fun failedStrokeRemovesItsPreview() = runTest {
        val notes = AnnotationController(editor, backgroundScope)
        editor.failInk = true
        notes.addStroke(0, listOf(line), PenStyle(0, 2f))
        runCurrent()
        assertTrue(notes.previews.value.isEmpty())
    }

    @Test
    fun tapWithPenMakesADot() = runTest {
        val notes = AnnotationController(editor, backgroundScope)
        notes.addStroke(0, listOf(listOf(PdfPoint(5f, 5f))), PenStyle(0, 2f))
        runCurrent()
        assertEquals(2, editor.inks.single().first.single().size)
    }

    @Test
    fun emptyStrokeIsIgnored() = runTest {
        val notes = AnnotationController(editor, backgroundScope)
        notes.addStroke(0, listOf(emptyList()), PenStyle(0, 2f))
        runCurrent()
        assertTrue(editor.inks.isEmpty() && notes.previews.value.isEmpty())
    }

    @Test
    fun highlighterUsesItsOwnStyle() = runTest {
        val notes = AnnotationController(editor, backgroundScope)
        notes.setStyle(AnnotationTool.HIGHLIGHTER, PenStyle(HIGHLIGHTER_COLORS[2], 18f))
        val style = notes.state.value.styleFor(AnnotationTool.HIGHLIGHTER)
        assertEquals(18f, style.width)
        assertEquals(notes.state.value.pen, notes.state.value.styleFor(null))
    }

    @Test
    fun eraserDeletesTouchedAnnotation() = runTest {
        val notes = AnnotationController(editor, this)
        notes.addStroke(0, listOf(line), PenStyle(0, 2f))
        advanceUntilIdle()

        notes.eraseAt(0, PdfPoint(0.5f, 0.5f), 4f)
        advanceUntilIdle()

        assertTrue(editor.items.isEmpty())
        assertEquals(1, editor.lookups)
    }

    @Test
    fun fastEraserSwipeErasesEveryStrokeItCrosses() = runTest {
        val notes = AnnotationController(editor, this)
        // Three small strokes side by side; each lookup takes a while.
        listOf(10f, 30f, 50f).forEach { x ->
            editor.items += AnnotationInfo(0, editor.items.size, AnnotationKind.INK, PdfRect(x, 0f, x + 4f, 4f))
        }
        editor.lookupGate = CompletableDeferred()

        // Touches arrive while the first lookup is still running.
        notes.eraseAt(0, PdfPoint(12f, 2f), 1f)
        runCurrent()
        notes.eraseAt(0, PdfPoint(32f, 2f), 1f)
        notes.eraseAt(0, PdfPoint(52f, 2f), 1f)
        editor.lookupGate!!.complete(Unit)
        advanceUntilIdle()

        assertTrue(editor.items.isEmpty())
    }

    @Test
    fun eraserSwipeAlsoErasesBetweenFarApartTouches() = runTest {
        val notes = AnnotationController(editor, this)
        editor.items += AnnotationInfo(0, 0, AnnotationKind.INK, PdfRect(48f, 0f, 52f, 4f))
        // Two touches 100 pt apart, with the stroke halfway between them.
        notes.eraseAlong(0, PdfPoint(0f, 2f), PdfPoint(100f, 2f), tolerance = 3f)
        advanceUntilIdle()
        assertTrue(editor.items.isEmpty())
    }

    @Test
    fun strokeThatLeftThePageIsOneAnnotationWithSeveralLines() = runTest {
        val notes = AnnotationController(editor, this)
        val other = listOf(PdfPoint(50f, 50f), PdfPoint(60f, 60f))
        notes.addStroke(0, listOf(line, other), PenStyle(0, 2f))
        runCurrent()
        assertEquals(2, notes.previews.value.size)
        advanceUntilIdle()
        assertEquals(listOf(line, other), editor.inks.single().first)
        assertTrue(notes.previews.value.isEmpty())
    }

    @Test
    fun notesAreAddedEditedAndDeletedWhenEmptied() = runTest {
        val notes = AnnotationController(editor, this)
        notes.addNote(1, PdfPoint(10f, 10f), "  Sınav  ")
        notes.addNote(1, PdfPoint(10f, 10f), "   ") // blank: ignored
        advanceUntilIdle()
        val note = notes.noteAt(1, PdfPoint(15f, 15f), 2f)!!
        assertEquals("Sınav", note.text)

        notes.editNote(note, "Final")
        advanceUntilIdle()
        assertEquals("Final", editor.items.single().text)

        notes.editNote(editor.items.single(), "")
        advanceUntilIdle()
        assertTrue(editor.items.isEmpty())
    }

    @Test
    fun noteAtIgnoresOtherKinds() = runTest {
        val notes = AnnotationController(editor, this)
        notes.addMarkup(TextSelection(0, "x", listOf(PdfRect(0f, 0f, 50f, 10f))), MarkupStyle.UNDERLINE, 0)
        advanceUntilIdle()
        assertNull(notes.noteAt(0, PdfPoint(5f, 5f), 2f))
        assertEquals(AnnotationKind.UNDERLINE, editor.items.single().kind)
    }

    @Test
    fun strokeThenUndoLeavesNothingToSave() = runTest {
        val notes = AnnotationController(editor, backgroundScope)
        notes.addStroke(0, listOf(line), PenStyle(0, 2f))
        runCurrent()
        assertTrue(editor.hasUnsavedChanges)

        notes.undo()
        runCurrent()
        assertFalse(editor.hasUnsavedChanges)
    }

    @Test
    fun editAfterUndoPastTheSavedStateStaysUnsaved() = runTest {
        val notes = AnnotationController(editor, backgroundScope)
        notes.addStroke(0, listOf(line), PenStyle(0, 2f))
        runCurrent()
        editor.savePoint.markSaved(editor.savePoint.current)

        notes.undo()
        runCurrent()
        assertTrue(editor.hasUnsavedChanges)
        notes.redo()
        runCurrent()
        assertFalse(editor.hasUnsavedChanges)

        notes.undo()
        notes.addStroke(0, listOf(line), PenStyle(0, 2f))
        runCurrent()
        assertTrue(editor.hasUnsavedChanges)
    }
}
