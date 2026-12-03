package io.github.khazens.onlypdf.feature.reader

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.khazens.onlypdf.core.data.BookmarksRepository
import io.github.khazens.onlypdf.core.data.PageColorMode
import io.github.khazens.onlypdf.core.data.RecentDocumentsRepository
import io.github.khazens.onlypdf.core.data.Settings
import io.github.khazens.onlypdf.core.data.SettingsRepository
import io.github.khazens.onlypdf.core.pdf.OpenResult
import io.github.khazens.onlypdf.core.pdf.PdfDocument
import io.github.khazens.onlypdf.feature.reader.text.LinkFinder
import io.github.khazens.onlypdf.feature.reader.text.SearchController
import io.github.khazens.onlypdf.feature.reader.text.SelectionController
import io.github.khazens.onlypdf.feature.reader.viewer.PdfViewerState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ReaderUiState {
    data object Loading : ReaderUiState

    data class PasswordNeeded(val wrongPassword: Boolean) : ReaderUiState

    data class Error(val reason: OpenResult.Reason) : ReaderUiState

    /**
     * The open document. [viewerState] and the text controllers live here so the
     * reading position, search and selection survive screen rotation.
     */
    data class Ready(
        val document: PdfDocument,
        val title: String,
        val viewerState: PdfViewerState,
        val search: SearchController,
        val selection: SelectionController,
        val links: LinkFinder,
    ) : ReaderUiState
}

/** Things the reader needs from the platform, kept small so tests can fake them. */
interface DocumentSource {
    suspend fun open(uri: Uri, password: String?): OpenResult

    fun displayName(uri: Uri): String

    fun saveThumbnail(uri: Uri, bitmap: Bitmap)

    fun hasThumbnail(uri: Uri): Boolean
}

class ReaderViewModel(
    private val uri: Uri,
    private val canReopen: Boolean,
    private val source: DocumentSource,
    private val recents: RecentDocumentsRepository,
    private val settingsRepository: SettingsRepository,
    private val bookmarksRepository: BookmarksRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _state = MutableStateFlow<ReaderUiState>(ReaderUiState.Loading)
    val state: StateFlow<ReaderUiState> = _state.asStateFlow()

    val settings: StateFlow<Settings> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())

    /** Bookmarked pages of this document. */
    val bookmarks: StateFlow<List<Int>> =
        bookmarksRepository.pages(uri.toString()).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var lastSaved: Pair<Int, Float>? = null

    init {
        open(password = null)
    }

    fun submitPassword(password: String) {
        _state.value = ReaderUiState.Loading
        open(password)
    }

    /** Saves the reading position; ignored if nothing changed. */
    fun onPositionChanged(page: Int, zoom: Float) {
        val position = page to zoom
        if (position == lastSaved || _state.value !is ReaderUiState.Ready) return
        lastSaved = position
        viewModelScope.launch { recents.savePosition(uri.toString(), page, zoom) }
    }

    fun setPageColorMode(mode: PageColorMode) {
        viewModelScope.launch { settingsRepository.setPageColorMode(mode) }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setKeepScreenOn(enabled) }
    }

    fun setTwoPageView(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setTwoPageView(enabled) }
    }

    fun toggleBookmark(page: Int) {
        viewModelScope.launch { bookmarksRepository.toggle(uri.toString(), page) }
    }

    fun removeBookmark(page: Int) {
        viewModelScope.launch { bookmarksRepository.remove(uri.toString(), page) }
    }

    /** Removes a document that can no longer be opened from the recent list. */
    fun forgetDocument(): Job = viewModelScope.launch { recents.remove(uri.toString()) }

    private fun open(password: String?) {
        viewModelScope.launch {
            _state.value = when (val result = source.open(uri, password)) {
                is OpenResult.Success -> onOpened(result.document)
                is OpenResult.PasswordRequired -> ReaderUiState.PasswordNeeded(result.wrongPassword)
                is OpenResult.Failure -> ReaderUiState.Error(result.reason)
            }
        }
    }

    private suspend fun onOpened(document: PdfDocument): ReaderUiState {
        val title = withContext(ioDispatcher) { source.displayName(uri) }
        val recent = recents.recordOpened(uri.toString(), title, document.pageCount, canReopen)
        lastSaved = recent.lastPage to recent.zoom
        viewModelScope.launch {
            if (withContext(ioDispatcher) { source.hasThumbnail(uri) }) return@launch
            val thumbnail = document.renderPage(0, THUMBNAIL_WIDTH) ?: return@launch
            withContext(ioDispatcher) { source.saveThumbnail(uri, thumbnail) }
        }
        return ReaderUiState.Ready(
            document = document,
            title = title,
            viewerState = PdfViewerState(document.pageSizes, recent.lastPage, recent.zoom),
            search = SearchController(document, viewModelScope),
            selection = SelectionController(document, viewModelScope),
            links = LinkFinder(document),
        )
    }

    override fun onCleared() {
        (_state.value as? ReaderUiState.Ready)?.document?.close()
    }

    private companion object {
        const val THUMBNAIL_WIDTH = 240
    }
}
