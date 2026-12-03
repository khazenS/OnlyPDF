package io.github.khazens.onlypdf.feature.reader.annotate

import androidx.compose.ui.graphics.Color
import io.github.khazens.onlypdf.core.pdf.AnnotationEditor
import io.github.khazens.onlypdf.core.pdf.AnnotationInfo
import io.github.khazens.onlypdf.core.pdf.AnnotationKind
import io.github.khazens.onlypdf.core.pdf.MarkupStyle
import io.github.khazens.onlypdf.core.pdf.PdfPoint
import io.github.khazens.onlypdf.core.pdf.TextSelection
import io.github.khazens.onlypdf.feature.reader.viewer.InkPreview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AnnotationTool { PEN, HIGHLIGHTER, ERASER, NOTE }

/** Color (ARGB) and width (PDF points) of a drawing tool. */
data class PenStyle(val color: Int, val width: Float)

data class AnnotationUiState(
    /** Null when the note toolbar is closed. A stylus still draws with the pen then. */
    val tool: AnnotationTool? = null,
    val pen: PenStyle = PEN_STYLES.first(),
    val highlighter: PenStyle = HIGHLIGHTER_STYLES.first(),
) {
    /** Style for a stroke drawn with [tool] (the pen when no tool is chosen). */
    fun styleFor(tool: AnnotationTool?): PenStyle = if (tool == AnnotationTool.HIGHLIGHTER) highlighter else pen
}

val PEN_COLORS = listOf(0xFF1B1B1B, 0xFF1E5BD8, 0xFFD32F2F, 0xFF2E7D32).map { it.toInt() }
val HIGHLIGHTER_COLORS = listOf(0x66FFEB3B, 0x6669F0AE, 0x66FF80AB, 0x6640C4FF).map { it.toInt() }
val PEN_WIDTHS = listOf(1f, 2f, 4f)
val HIGHLIGHTER_WIDTHS = listOf(8f, 12f, 18f)
private val PEN_STYLES = listOf(PenStyle(PEN_COLORS[0], PEN_WIDTHS[1]))
private val HIGHLIGHTER_STYLES = listOf(PenStyle(HIGHLIGHTER_COLORS[0], HIGHLIGHTER_WIDTHS[1]))

/**
 * The note-taking tools of the reader: pen and highlighter strokes, eraser,
 * sticky notes, text markup and undo/redo. All edits go to [editor].
 */
class AnnotationController(private val editor: AnnotationEditor, private val scope: CoroutineScope) {

    private val _state = MutableStateFlow(AnnotationUiState())
    val state: StateFlow<AnnotationUiState> = _state.asStateFlow()

    private val _previews = MutableStateFlow<List<InkPreview>>(emptyList())

    /** Strokes the viewer draws until the page rendering includes them. */
    val previews: StateFlow<List<InkPreview>> = _previews.asStateFlow()

    val undoState = editor.undoState
    val isEditable: Boolean get() = editor.isEditable

    private var eraseJob: Job? = null

    fun setTool(tool: AnnotationTool?) = _state.update { it.copy(tool = tool) }

    fun setStyle(tool: AnnotationTool, style: PenStyle) = _state.update {
        if (tool == AnnotationTool.HIGHLIGHTER) it.copy(highlighter = style) else it.copy(pen = style)
    }

    /** Saves a finished pen or highlighter stroke. Single points become a dot. */
    fun addStroke(page: Int, points: List<PdfPoint>, style: PenStyle) {
        if (points.isEmpty()) return
        val line = if (points.size == 1) listOf(points[0], points[0]) else points
        val preview = InkPreview(page, line, Color(style.color), style.width)
        _previews.update { it + preview }
        scope.launch {
            val added = editor.addInk(page, listOf(line), style.color, style.width)
            val revision = editor.changes.value.revision
            _previews.update { list ->
                if (added) list.map { if (it === preview) it.copy(revision = revision) else it } else list - preview
            }
            // The viewer hides the preview once the page shows the stroke; this only frees memory.
            delay(PREVIEW_LIFETIME_MS)
            _previews.update { list -> list.filterNot { it.page == page && it.points === line } }
        }
    }

    /** Deletes the annotation under [point]. Calls made while one is still running are skipped. */
    fun eraseAt(page: Int, point: PdfPoint, tolerance: Float) {
        if (eraseJob?.isActive == true) return
        eraseJob = scope.launch {
            editor.annotationAt(page, point, tolerance)?.let { editor.delete(it) }
        }
    }

    fun addMarkup(selection: TextSelection, style: MarkupStyle, color: Int) {
        scope.launch { editor.addMarkup(selection.pageIndex, style, selection.rects, color) }
    }

    /** The sticky note under [point], if any (notes open when tapped). */
    suspend fun noteAt(page: Int, point: PdfPoint, tolerance: Float): AnnotationInfo? =
        editor.annotationAt(page, point, tolerance)?.takeIf { it.kind == AnnotationKind.NOTE }

    fun addNote(page: Int, point: PdfPoint, text: String) {
        if (text.isBlank()) return
        scope.launch { editor.addNote(page, point, text.trim(), NOTE_COLOR) }
    }

    fun editNote(note: AnnotationInfo, text: String) {
        scope.launch { if (text.isBlank()) editor.delete(note) else editor.editNote(note, text.trim()) }
    }

    fun delete(annotation: AnnotationInfo) {
        scope.launch { editor.delete(annotation) }
    }

    suspend fun annotatedPages(): List<Pair<Int, Int>> = editor.annotatedPages()

    fun undo() {
        scope.launch { editor.undo() }
    }

    fun redo() {
        scope.launch { editor.redo() }
    }

    companion object {
        const val NOTE_COLOR = 0xFFFFC107.toInt()
        const val PREVIEW_LIFETIME_MS = 5_000L
    }
}
