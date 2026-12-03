package io.github.khazens.onlypdf.core.pdf

import com.artifex.mupdf.fitz.PDFAnnotation
import com.artifex.mupdf.fitz.PDFDocument
import com.artifex.mupdf.fitz.PDFPage
import com.artifex.mupdf.fitz.Point
import com.artifex.mupdf.fitz.Quad
import com.artifex.mupdf.fitz.Rect
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Creates, finds and deletes standard PDF annotations, so notes are visible in
 * other PDF apps too. Every edit is one undo step (MuPDF's journal).
 *
 * Colors are ARGB ints; positions are PDF points from the page's top-left.
 */
class PdfAnnotator internal constructor(private val owner: PdfDocument) : AnnotationEditor {

    private val pdf: PDFDocument? = owner.document as? PDFDocument

    /** False for documents that cannot hold annotations (not a PDF). */
    override val isEditable: Boolean get() = pdf != null

    private val _changes = MutableStateFlow(DocumentChange(revision = 0, pageIndex = null))

    /** The latest change; the renderer redraws [DocumentChange.pageIndex] when it changes. */
    override val changes: StateFlow<DocumentChange> = _changes.asStateFlow()

    private val _undoState = MutableStateFlow(UndoState())
    override val undoState: StateFlow<UndoState> = _undoState.asStateFlow()

    @Volatile
    private var savedRevision = 0

    /** True when there are edits that were not saved yet. */
    override val hasUnsavedChanges: Boolean get() = _changes.value.revision != savedRevision

    private var journalEnabled = false

    override suspend fun addMarkup(pageIndex: Int, style: MarkupStyle, rects: List<PdfRect>, color: Int): Boolean =
        edit(pageIndex, "Markup") { page, origin ->
            if (rects.isEmpty()) return@edit false
            val type = when (style) {
                MarkupStyle.HIGHLIGHT -> PDFAnnotation.TYPE_HIGHLIGHT
                MarkupStyle.UNDERLINE -> PDFAnnotation.TYPE_UNDERLINE
                MarkupStyle.STRIKE_OUT -> PDFAnnotation.TYPE_STRIKE_OUT
            }
            val annotation = page.createAnnotation(type)
            annotation.setColor(rgb(color))
            annotation.setQuadPoints(rects.map { Quad(it.toMuPdf(origin)) }.toTypedArray())
            annotation.update()
            true
        }

    /** Adds a pen drawing. [strokes] are lines of points; [width] is in PDF points. */
    override suspend fun addInk(pageIndex: Int, strokes: List<List<PdfPoint>>, color: Int, width: Float): Boolean =
        edit(pageIndex, "Ink") { page, origin ->
            val lines = strokes.filter { it.isNotEmpty() }
            if (lines.isEmpty()) return@edit false
            val annotation = page.createAnnotation(PDFAnnotation.TYPE_INK)
            annotation.setColor(rgb(color))
            annotation.setOpacity(alpha(color))
            annotation.setBorderWidth(width)
            annotation.setInkList(
                lines.map { line ->
                    line.map { Point(it.x + origin.x, it.y + origin.y) }.toTypedArray()
                }.toTypedArray(),
            )
            annotation.update()
            true
        }

    /** Adds a sticky note icon at [at] holding [text]. */
    override suspend fun addNote(pageIndex: Int, at: PdfPoint, text: String, color: Int): Boolean =
        edit(pageIndex, "Note") { page, origin ->
            val annotation = page.createAnnotation(PDFAnnotation.TYPE_TEXT)
            val x = at.x + origin.x
            val y = at.y + origin.y
            annotation.setRect(Rect(x, y, x + NOTE_SIZE, y + NOTE_SIZE))
            annotation.setContents(text)
            annotation.setIcon("Note")
            annotation.setColor(rgb(color))
            annotation.update()
            true
        }

    override suspend fun editNote(note: AnnotationInfo, text: String): Boolean = edit(note.pageIndex, "Edit note") {
            page,
            _,
        ->
        val annotation = page.annotations?.getOrNull(note.index) ?: return@edit false
        annotation.setContents(text)
        annotation.update()
        true
    }

    override suspend fun delete(annotation: AnnotationInfo): Boolean = edit(annotation.pageIndex, "Delete") { page, _ ->
        val target = page.annotations?.getOrNull(annotation.index) ?: return@edit false
        page.deleteAnnotation(target)
        true
    }

    /** Annotations of a page, oldest first. Links and form fields are not included. */
    suspend fun annotations(pageIndex: Int): List<AnnotationInfo> = owner.onWorker(emptyList()) {
        withPage(pageIndex) { page, origin ->
            page.annotations.orEmpty().mapIndexed { i, a -> a.info(pageIndex, i, origin) }
        }
            ?.filter { it.kind != AnnotationKind.OTHER }
            .orEmpty()
    }

    /**
     * The topmost annotation under [point], or null. Pen strokes only count when the
     * point is near the line itself; other kinds use their rectangle.
     */
    override suspend fun annotationAt(pageIndex: Int, point: PdfPoint, tolerance: Float): AnnotationInfo? =
        owner.onWorker(null) {
            withPage(pageIndex) { page, origin ->
                val all = page.annotations.orEmpty()
                all.indices.reversed().firstNotNullOfOrNull { i ->
                    val annotation = all[i]
                    val info = annotation.info(pageIndex, i, origin)
                    val hit = when (info.kind) {
                        AnnotationKind.OTHER -> false
                        AnnotationKind.INK -> {
                            val strokes = annotation.inkList.orEmpty().map { line ->
                                line.map { PdfPoint(it.x - origin.x, it.y - origin.y) }
                            }
                            val reach = tolerance + annotation.borderWidth / 2
                            AnnotationGeometry.touchesInk(strokes, point.x, point.y, reach)
                        }
                        else -> info.bounds.grow(tolerance).contains(point.x, point.y)
                    }
                    info.takeIf { hit }
                }
            }
        }

    /** Pages that have annotations, with how many each has. */
    override suspend fun annotatedPages(): List<Pair<Int, Int>> = owner.onWorker(emptyList()) {
        (0 until owner.pageCount).mapNotNull { index ->
            val count = withPage(index) { page, origin ->
                page.annotations.orEmpty().count { it.info(index, 0, origin).kind != AnnotationKind.OTHER }
            } ?: 0
            if (count > 0) index to count else null
        }
    }

    override suspend fun undo() = history(canRun = { it.canUndo() }, action = { it.undo() })

    override suspend fun redo() = history(canRun = { it.canRedo() }, action = { it.redo() })

    /**
     * Writes the whole document with its annotations to [file] and returns the
     * revision that was written, or null on failure. Call [markSaved] with it once
     * the file has reached its final place, so a failed copy never looks saved.
     */
    suspend fun saveTo(file: File): Int? = owner.onWorker(null) {
        val document = pdf ?: return@onWorker null
        val revision = _changes.value.revision
        document.save(file.path, "")
        revision
    }

    fun markSaved(revision: Int) {
        savedRevision = revision
    }

    /** Runs one edit as a single undo step and reports the change. */
    private suspend fun edit(pageIndex: Int, name: String, block: (PDFPage, Point) -> Boolean): Boolean =
        owner.onWorker(false) {
            val document = pdf ?: return@onWorker false
            enableJournal(document)
            document.beginOperation(name)
            val changed = try {
                withPage(pageIndex, block) ?: false
            } catch (e: RuntimeException) {
                document.abandonOperation()
                throw e
            }
            if (changed) document.endOperation() else document.abandonOperation()
            if (changed) changed(pageIndex, document)
            changed
        }

    /** Undo and redo may touch any page, so all pages are reported as changed. */
    private suspend fun history(canRun: (PDFDocument) -> Boolean, action: (PDFDocument) -> Unit) {
        owner.onWorker(Unit) {
            val document = pdf ?: return@onWorker
            if (!journalEnabled || !canRun(document)) return@onWorker
            action(document)
            changed(null, document)
        }
    }

    private fun changed(pageIndex: Int?, document: PDFDocument) {
        owner.clearTextCache()
        _changes.value = DocumentChange(_changes.value.revision + 1, pageIndex)
        _undoState.value = UndoState(document.canUndo(), document.canRedo())
    }

    private fun enableJournal(document: PDFDocument) {
        if (!journalEnabled) {
            document.enableJournal()
            journalEnabled = true
        }
    }

    private fun <T> withPage(pageIndex: Int, block: (PDFPage, Point) -> T): T? {
        val page = owner.document.loadPage(pageIndex) as? PDFPage ?: return null
        return try {
            block(page, owner.pageOrigin(pageIndex))
        } finally {
            page.destroy()
        }
    }

    private fun PDFAnnotation.info(pageIndex: Int, index: Int, origin: Point): AnnotationInfo {
        val kind = when (type) {
            PDFAnnotation.TYPE_HIGHLIGHT -> AnnotationKind.HIGHLIGHT
            PDFAnnotation.TYPE_UNDERLINE -> AnnotationKind.UNDERLINE
            PDFAnnotation.TYPE_STRIKE_OUT -> AnnotationKind.STRIKE_OUT
            PDFAnnotation.TYPE_INK -> AnnotationKind.INK
            PDFAnnotation.TYPE_TEXT, PDFAnnotation.TYPE_FREE_TEXT -> AnnotationKind.NOTE
            else -> AnnotationKind.OTHER
        }
        val b = bounds
        val rect = PdfRect(b.x0 - origin.x, b.y0 - origin.y, b.x1 - origin.x, b.y1 - origin.y)
        return AnnotationInfo(pageIndex, index, kind, rect, contents.orEmpty())
    }

    private fun PdfRect.toMuPdf(origin: Point) = Rect(
        left + origin.x,
        top + origin.y,
        right + origin.x,
        bottom + origin.y,
    )

    private fun PdfRect.grow(by: Float) = PdfRect(left - by, top - by, right + by, bottom + by)

    private fun rgb(color: Int) = floatArrayOf(
        (color shr 16 and 0xFF) / 255f,
        (color shr 8 and 0xFF) / 255f,
        (color and 0xFF) / 255f,
    )

    private fun alpha(color: Int) = (color ushr 24) / 255f

    private companion object {
        const val NOTE_SIZE = 20f
    }
}
