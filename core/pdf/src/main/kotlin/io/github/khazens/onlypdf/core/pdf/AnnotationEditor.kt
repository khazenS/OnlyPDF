package io.github.khazens.onlypdf.core.pdf

import kotlinx.coroutines.flow.StateFlow

/** Editing notes in a document. [PdfAnnotator] implements it; tests can fake it. */
interface AnnotationEditor {
    val isEditable: Boolean
    val changes: StateFlow<DocumentChange>
    val undoState: StateFlow<UndoState>
    val hasUnsavedChanges: Boolean

    suspend fun addMarkup(pageIndex: Int, style: MarkupStyle, rects: List<PdfRect>, color: Int): Boolean

    suspend fun addInk(pageIndex: Int, strokes: List<List<PdfPoint>>, color: Int, width: Float): Boolean

    suspend fun addNote(pageIndex: Int, at: PdfPoint, text: String, color: Int): Boolean

    suspend fun editNote(note: AnnotationInfo, text: String): Boolean

    suspend fun delete(annotation: AnnotationInfo): Boolean

    suspend fun annotationAt(pageIndex: Int, point: PdfPoint, tolerance: Float): AnnotationInfo?

    suspend fun annotatedPages(): List<Pair<Int, Int>>

    suspend fun undo()

    suspend fun redo()
}
