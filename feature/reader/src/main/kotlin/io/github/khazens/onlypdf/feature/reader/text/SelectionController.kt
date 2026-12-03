package io.github.khazens.onlypdf.feature.reader.text

import io.github.khazens.onlypdf.core.pdf.PageSize
import io.github.khazens.onlypdf.core.pdf.PdfPoint
import io.github.khazens.onlypdf.core.pdf.PdfTextSource
import io.github.khazens.onlypdf.core.pdf.TextSelection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class SelectionHandle { START, END }

/**
 * Text selection on one page: started by a long press on a word, then changed
 * by dragging its two handles.
 */
class SelectionController(private val source: PdfTextSource, private val scope: CoroutineScope) {

    private val _selection = MutableStateFlow<TextSelection?>(null)
    val selection: StateFlow<TextSelection?> = _selection.asStateFlow()

    private var start = PdfPoint(0f, 0f)
    private var end = PdfPoint(0f, 0f)
    private var job: Job? = null

    /** Selects the word at [point]. Does nothing if there is no text there. */
    fun selectWord(page: Int, point: PdfPoint) = launchLatest {
        val result = source.selectText(page, point, point, words = true) ?: return@launchLatest
        val first = result.rects.first()
        val last = result.rects.last()
        start = PdfPoint(first.left, (first.top + first.bottom) / 2)
        end = PdfPoint(last.right, (last.top + last.bottom) / 2)
        _selection.value = result
    }

    fun selectAll(page: Int, size: PageSize) = launchLatest {
        start = PdfPoint(0f, 0f)
        end = PdfPoint(size.width, size.height)
        source.selectText(page, start, end)?.let { _selection.value = it }
    }

    /** Moves one handle to [point]; the selection keeps its page. */
    fun moveHandle(handle: SelectionHandle, point: PdfPoint) {
        val page = _selection.value?.pageIndex ?: return
        if (handle == SelectionHandle.START) start = point else end = point
        launchLatest { source.selectText(page, start, end)?.let { _selection.value = it } }
    }

    fun clear() {
        job?.cancel()
        _selection.value = null
    }

    /** Only the newest request matters while a handle is being dragged. */
    private fun launchLatest(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch { block() }
    }
}
