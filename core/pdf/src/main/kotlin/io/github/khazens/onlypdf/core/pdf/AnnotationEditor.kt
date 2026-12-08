package io.github.khazens.onlypdf.core.pdf

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** Editing notes in a document. [PdfAnnotator] implements it; tests can fake it. */
interface AnnotationEditor {
    val isEditable: Boolean

    /** Every edit, undo and redo, in order (none are merged), the latest replayed to new collectors. */
    val changes: SharedFlow<DocumentChange>

    /** The revision of the latest change. */
    val revision: Int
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
