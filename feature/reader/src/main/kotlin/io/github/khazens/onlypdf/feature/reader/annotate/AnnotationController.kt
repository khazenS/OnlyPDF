package io.github.khazens.onlypdf.feature.reader.annotate

import androidx.compose.ui.graphics.Color
import io.github.khazens.onlypdf.core.pdf.AnnotationEditor
import io.github.khazens.onlypdf.core.pdf.AnnotationInfo
import io.github.khazens.onlypdf.core.pdf.AnnotationKind
import io.github.khazens.onlypdf.core.pdf.MarkupStyle
import io.github.khazens.onlypdf.core.pdf.PdfPoint
import io.github.khazens.onlypdf.core.pdf.TextSelection
import io.github.khazens.onlypdf.feature.reader.viewer.InkPreview
import kotlin.math.ceil
import kotlin.math.hypot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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

    /** Eraser touches waiting to be looked up, oldest first. Only used on the main thread. */
    private val pendingErase = ArrayDeque<Triple<Int, PdfPoint, Float>>()
    private var eraseJob: Job? = null

    /** Edits started but not yet in the document; see [awaitEdits]. */
    private val pendingEdits = MutableStateFlow(0)

    fun setTool(tool: AnnotationTool?) = _state.update { it.copy(tool = tool) }

    fun setStyle(tool: AnnotationTool, style: PenStyle) = _state.update {
        if (tool == AnnotationTool.HIGHLIGHTER) it.copy(highlighter = style) else it.copy(pen = style)
    }

    /**
     * Saves a finished pen or highlighter stroke as one annotation. A stroke
     * that left the page and came back has several [lines]. Single points become a dot.
     */
    fun addStroke(page: Int, lines: List<List<PdfPoint>>, style: PenStyle) {
        val ink = lines.filter { it.isNotEmpty() }.map { if (it.size == 1) listOf(it[0], it[0]) else it }
        if (ink.isEmpty()) return
        val previews = ink.map { InkPreview(page, it, Color(style.color), style.width) }
        _previews.update { it + previews }
        launchEdit {
            val added = editor.addInk(page, ink, style.color, style.width)
            val revision = editor.revision
            _previews.update { list ->
                if (added) {
                    list.map { preview ->
                        if (previews.any { it === preview }) preview.copy(revision = revision) else preview
                    }
                } else {
                    list.filterNot { preview -> previews.any { it === preview } }
                }
            }
            // The viewer hides the preview once the page shows the stroke; this only frees memory.
            scope.launch {
                delay(PREVIEW_LIFETIME_MS)
                _previews.update { list -> list.filterNot { preview -> ink.any { it === preview.points } } }
            }
        }
    }

    /**
     * Deletes the annotation under [point]. Touches that arrive while earlier
     * ones are still being looked up wait their turn, so a fast swipe misses nothing.
     */
    fun eraseAt(page: Int, point: PdfPoint, tolerance: Float) {
        pendingErase.addLast(Triple(page, point, tolerance))
        if (eraseJob?.isActive == true) return
        eraseJob = launchEdit {
            while (true) {
                val (pageIndex, at, reach) = pendingErase.removeFirstOrNull() ?: break
                editor.annotationAt(pageIndex, at, reach)?.let { editor.delete(it) }
            }
        }
    }

    /**
     * Erases along the line from [from] to [to], so a fast swipe also erases
     * strokes between two touch points.
     */
    fun eraseAlong(page: Int, from: PdfPoint, to: PdfPoint, tolerance: Float) {
        val steps = ceil(hypot(to.x - from.x, to.y - from.y) / tolerance).toInt().coerceAtLeast(1)
        for (i in 1..steps) {
            val t = i.toFloat() / steps
            eraseAt(page, PdfPoint(from.x + (to.x - from.x) * t, from.y + (to.y - from.y) * t), tolerance)
        }
    }

    fun addMarkup(selection: TextSelection, style: MarkupStyle, color: Int) {
        launchEdit { editor.addMarkup(selection.pageIndex, style, selection.rects, color) }
    }

    /** The sticky note under [point], if any (notes open when tapped). */
    suspend fun noteAt(page: Int, point: PdfPoint, tolerance: Float): AnnotationInfo? =
        editor.annotationAt(page, point, tolerance)?.takeIf { it.kind == AnnotationKind.NOTE }

    fun addNote(page: Int, point: PdfPoint, text: String) {
        if (text.isBlank()) return
        launchEdit { editor.addNote(page, point, text.trim(), NOTE_COLOR) }
    }

    fun editNote(note: AnnotationInfo, text: String) {
        launchEdit { if (text.isBlank()) editor.delete(note) else editor.editNote(note, text.trim()) }
    }

    fun delete(annotation: AnnotationInfo) {
        launchEdit { editor.delete(annotation) }
    }

    suspend fun annotatedPages(): List<Pair<Int, Int>> = editor.annotatedPages()

    fun undo() {
        launchEdit { editor.undo() }
    }

    fun redo() {
        launchEdit { editor.redo() }
    }

    /**
     * Waits until every edit started so far has reached the document, so a
     * save right after the last stroke or undo includes it.
     */
    suspend fun awaitEdits() {
        pendingEdits.first { it == 0 }
    }

    /** Starts an edit of the document; counted until it is done, even if it is cancelled. */
    private fun launchEdit(block: suspend () -> Unit): Job {
        pendingEdits.update { it + 1 }
        return scope.launch { block() }.apply { invokeOnCompletion { pendingEdits.update { it - 1 } } }
    }

    companion object {
        const val NOTE_COLOR = 0xFFFFC107.toInt()
        const val PREVIEW_LIFETIME_MS = 5_000L
    }
}
