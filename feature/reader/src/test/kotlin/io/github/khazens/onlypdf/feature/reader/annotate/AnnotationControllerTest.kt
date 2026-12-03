package io.github.khazens.onlypdf.feature.reader.annotate

import io.github.khazens.onlypdf.core.pdf.AnnotationEditor
import io.github.khazens.onlypdf.core.pdf.AnnotationInfo
import io.github.khazens.onlypdf.core.pdf.AnnotationKind
import io.github.khazens.onlypdf.core.pdf.DocumentChange
import io.github.khazens.onlypdf.core.pdf.MarkupStyle
import io.github.khazens.onlypdf.core.pdf.PdfPoint
import io.github.khazens.onlypdf.core.pdf.PdfRect
import io.github.khazens.onlypdf.core.pdf.TextSelection
import io.github.khazens.onlypdf.core.pdf.UndoState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Records edits in memory, like a tiny PDF. */
private class FakeEditor : AnnotationEditor {
    val items = mutableListOf<AnnotationInfo>()
    val inks = mutableListOf<Pair<List<List<PdfPoint>>, Float>>()
    var lookups = 0
    var inkGate: CompletableDeferred<Unit>? = null
    var failInk = false
    override val isEditable = true
    override val changes = MutableStateFlow(DocumentChange(0, null))
    override val undoState = MutableStateFlow(UndoState())
    override val hasUnsavedChanges get() = changes.value.revision > 0

    private fun bump(page: Int?) {
        changes.value = DocumentChange(changes.value.revision + 1, page)
    }

    override suspend fun addMarkup(pageIndex: Int, style: MarkupStyle, rects: List<PdfRect>, color: Int): Boolean {
        items += AnnotationInfo(pageIndex, items.size, AnnotationKind.valueOf(style.name), rects.first())
        bump(pageIndex)
        return true
    }

    override suspend fun addInk(pageIndex: Int, strokes: List<List<PdfPoint>>, color: Int, width: Float): Boolean {
        inkGate?.await()
        if (failInk) return false
        inks += strokes to width
        items += AnnotationInfo(pageIndex, items.size, AnnotationKind.INK, PdfRect(0f, 0f, 1f, 1f))
        bump(pageIndex)
        return true
    }

    override suspend fun addNote(pageIndex: Int, at: PdfPoint, text: String, color: Int): Boolean {
        items +=
            AnnotationInfo(pageIndex, items.size, AnnotationKind.NOTE, PdfRect(at.x, at.y, at.x + 20, at.y + 20), text)
        bump(pageIndex)
        return true
    }

    override suspend fun editNote(note: AnnotationInfo, text: String): Boolean {
        items[note.index] = note.copy(text = text)
        bump(note.pageIndex)
        return true
    }

    override suspend fun delete(annotation: AnnotationInfo): Boolean {
        items.removeAt(annotation.index)
        bump(annotation.pageIndex)
        return true
    }

    override suspend fun annotationAt(pageIndex: Int, point: PdfPoint, tolerance: Float): AnnotationInfo? {
        lookups++
        return items.lastOrNull { it.pageIndex == pageIndex && it.bounds.contains(point.x, point.y) }
    }

    override suspend fun annotatedPages() = items.groupBy { it.pageIndex }.map { it.key to it.value.size }

    override suspend fun undo() = Unit

    override suspend fun redo() = Unit
}

@OptIn(ExperimentalCoroutinesApi::class)
class AnnotationControllerTest {

    private val editor = FakeEditor()
    private val line = listOf(PdfPoint(0f, 0f), PdfPoint(10f, 10f))

    @Test
    fun strokeIsPreviewedUntilSavedThenMarkedWithRevision() = runTest {
        val notes = AnnotationController(editor, backgroundScope)
        editor.inkGate = CompletableDeferred()

        notes.addStroke(0, line, PenStyle(0, 2f))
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
    fun failedStrokeRemovesItsPreview() = runTest {
        val notes = AnnotationController(editor, backgroundScope)
        editor.failInk = true
        notes.addStroke(0, line, PenStyle(0, 2f))
        runCurrent()
        assertTrue(notes.previews.value.isEmpty())
    }

    @Test
    fun tapWithPenMakesADot() = runTest {
        val notes = AnnotationController(editor, backgroundScope)
        notes.addStroke(0, listOf(PdfPoint(5f, 5f)), PenStyle(0, 2f))
        runCurrent()
        assertEquals(2, editor.inks.single().first.single().size)
    }

    @Test
    fun emptyStrokeIsIgnored() = runTest {
        val notes = AnnotationController(editor, backgroundScope)
        notes.addStroke(0, emptyList(), PenStyle(0, 2f))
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
    fun eraserDeletesTouchedAnnotationAndSkipsWhileBusy() = runTest {
        val notes = AnnotationController(editor, this)
        notes.addStroke(0, line, PenStyle(0, 2f))
        advanceUntilIdle()

        notes.eraseAt(0, PdfPoint(0.5f, 0.5f), 4f)
        notes.eraseAt(0, PdfPoint(0.5f, 0.5f), 4f) // still running: skipped
        advanceUntilIdle()

        assertTrue(editor.items.isEmpty())
        assertEquals(1, editor.lookups)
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
}
