package io.github.khazens.onlypdf.feature.reader.annotate

import io.github.khazens.onlypdf.core.pdf.AnnotationEditor
import io.github.khazens.onlypdf.core.pdf.AnnotationInfo
import io.github.khazens.onlypdf.core.pdf.AnnotationKind
import io.github.khazens.onlypdf.core.pdf.DocumentChange
import io.github.khazens.onlypdf.core.pdf.MarkupStyle
import io.github.khazens.onlypdf.core.pdf.PdfPoint
import io.github.khazens.onlypdf.core.pdf.PdfRect
import io.github.khazens.onlypdf.core.pdf.SavePoint
import io.github.khazens.onlypdf.core.pdf.UndoState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow

/** Records edits in memory, like a tiny PDF. */
internal class FakeEditor : AnnotationEditor {
    val items = mutableListOf<AnnotationInfo>()
    val inks = mutableListOf<Pair<List<List<PdfPoint>>, Float>>()
    var lookups = 0
    var inkGate: CompletableDeferred<Unit>? = null
    var lookupGate: CompletableDeferred<Unit>? = null
    var failInk = false
    override val isEditable = true
    override val changes = MutableStateFlow(DocumentChange(0, null))
    override val undoState = MutableStateFlow(UndoState())
    override val revision get() = changes.value.revision
    val savePoint = SavePoint()
    override val hasUnsavedChanges get() = savePoint.hasUnsavedChanges

    /** Undo and redo only move the save point; [items] stay as they are. */
    private fun bump(page: Int?, history: Boolean = false) {
        if (!history) savePoint.onEdit()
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
        items[items.indexOf(note)] = note.copy(text = text)
        bump(note.pageIndex)
        return true
    }

    override suspend fun delete(annotation: AnnotationInfo): Boolean {
        items.remove(annotation)
        bump(annotation.pageIndex)
        return true
    }

    override suspend fun annotationAt(pageIndex: Int, point: PdfPoint, tolerance: Float): AnnotationInfo? {
        lookups++
        lookupGate?.await()
        return items.lastOrNull { it.pageIndex == pageIndex && it.bounds.contains(point.x, point.y) }
    }

    override suspend fun annotatedPages() = items.groupBy { it.pageIndex }.map { it.key to it.value.size }

    override suspend fun undo() {
        savePoint.onUndo()
        bump(null, history = true)
    }

    override suspend fun redo() {
        savePoint.onRedo()
        bump(null, history = true)
    }
}
