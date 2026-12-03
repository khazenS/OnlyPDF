package io.github.khazens.onlypdf.feature.reader.text

import io.github.khazens.onlypdf.core.pdf.PdfTextSource
import io.github.khazens.onlypdf.core.pdf.SearchHit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchState(
    val query: String = "",
    /** Hits in page order. */
    val hits: List<SearchHit> = emptyList(),
    /** Index into [hits] of the highlighted hit, or -1 if there is none. */
    val current: Int = -1,
    val searching: Boolean = false,
) {
    val currentHit: SearchHit? get() = hits.getOrNull(current)
}

/**
 * Searches the whole document page by page. Results appear while the search
 * runs; typing a new query cancels the previous search.
 */
class SearchController(
    private val source: PdfTextSource,
    private val scope: CoroutineScope,
    private val typingDelayMs: Long = 300,
) {
    private val _state = MutableStateFlow(SearchState())
    val state: StateFlow<SearchState> = _state.asStateFlow()

    private var job: Job? = null

    /** Starts a new search. The first hit at or after [fromPage] becomes current. */
    fun search(query: String, fromPage: Int) {
        job?.cancel()
        _state.value = SearchState(query = query, searching = query.isNotBlank())
        if (query.isBlank()) return

        job = scope.launch {
            delay(typingDelayMs) // wait until the user stops typing
            for (page in 0 until source.pageCount) {
                val found = source.search(page, query)
                if (found.isEmpty()) continue
                _state.update { state ->
                    val hits = (state.hits + found).take(MAX_HITS)
                    // Pick the first hit on or after the page the user is reading.
                    val current = if (state.current < 0 && page >= fromPage) state.hits.size else state.current
                    state.copy(hits = hits, current = current)
                }
                if (_state.value.hits.size >= MAX_HITS) break
            }
            _state.update { state ->
                // Nothing after the reading position: wrap around to the first hit.
                val current = if (state.current < 0 && state.hits.isNotEmpty()) 0 else state.current
                state.copy(current = current, searching = false)
            }
        }
    }

    fun next() = move(1)

    fun previous() = move(-1)

    fun clear() {
        job?.cancel()
        _state.value = SearchState()
    }

    private fun move(step: Int) {
        _state.update { state ->
            if (state.hits.isEmpty()) return@update state
            state.copy(current = (state.current + step).mod(state.hits.size))
        }
    }

    companion object {
        /** Stops very common queries (like "a") from using a lot of memory. */
        const val MAX_HITS = 2000
    }
}
