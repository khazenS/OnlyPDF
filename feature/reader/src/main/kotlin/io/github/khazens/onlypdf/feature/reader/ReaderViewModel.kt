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
import io.github.khazens.onlypdf.feature.reader.annotate.AnnotationController
import io.github.khazens.onlypdf.feature.reader.text.LinkFinder
import io.github.khazens.onlypdf.feature.reader.text.SearchController
import io.github.khazens.onlypdf.feature.reader.text.SelectionController
import io.github.khazens.onlypdf.feature.reader.viewer.PdfViewerState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
        val annotations: AnnotationController,
    ) : ReaderUiState
}

/** Things the reader needs from the platform, kept small so tests can fake them. */
interface DocumentSource {
    suspend fun open(uri: Uri, password: String?): OpenResult

    fun displayName(uri: Uri): String

    fun saveThumbnail(uri: Uri, bitmap: Bitmap)

    fun hasThumbnail(uri: Uri): Boolean

    /** True if notes can be written back to [uri]. */
    fun isWritable(uri: Uri): Boolean

    /** Writes [document] to [target], or to a new copy if [target] is null or read-only. */
    suspend fun save(document: PdfDocument, target: Uri?, displayName: String): SaveResult

    /** Writes [document] to a file the user picked ("save as"). */
    suspend fun saveAs(document: PdfDocument, destination: Uri): Boolean

    /** Writes [document] to a temporary shareable file and returns its URI. */
    suspend fun shareableCopy(document: PdfDocument, displayName: String): Uri?

    /** Keeps access to [uri] after restarts; false if that is not allowed. */
    fun persistPermission(uri: Uri): Boolean
}

class ReaderViewModel(
    private val uri: Uri,
    private val canReopen: Boolean,
    private val source: DocumentSource,
    private val recents: RecentDocumentsRepository,
    private val settingsRepository: SettingsRepository,
    private val bookmarksRepository: BookmarksRepository,
    /** Outlives this view model, so notes are still saved after the reader closes. */
    private val appScope: CoroutineScope,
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

    /** Where notes are saved: the opened file if writable, later a copy or a "save as" file. */
    private var saveTarget: Uri? = null
    private val saveLock = Mutex()

    private val _saveMessage = MutableStateFlow<SaveResult?>(null)

    /** Result of the last save the user should hear about; cleared by [saveMessageShown]. */
    val saveMessage: StateFlow<SaveResult?> = _saveMessage.asStateFlow()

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

    fun setFingerDrawing(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setFingerDrawing(enabled) }
    }

    /** Saves notes now, e.g. from the menu or when the app goes to the background. */
    fun save(): Job = viewModelScope.launch { saveNotes(announceSaved = true) }

    fun saveMessageShown() {
        _saveMessage.value = null
    }

    /** "Save as": writes to a file the user created; later saves go there too. */
    fun saveAs(destination: Uri): Job = viewModelScope.launch {
        val document = (_state.value as? ReaderUiState.Ready)?.document ?: return@launch
        saveLock.withLock {
            val saved = source.saveAs(document, destination)
            if (saved) {
                saveTarget = destination
                val canReopen = withContext(ioDispatcher) { source.persistPermission(destination) }
                recents.recordOpened(
                    destination.toString(),
                    source.displayName(destination),
                    document.pageCount,
                    canReopen,
                )
            }
            _saveMessage.value = if (saved) SaveResult.Saved else SaveResult.Failed
        }
    }

    /** A copy of the PDF with its notes, ready to share. */
    suspend fun shareableCopy(): Uri? {
        val ready = _state.value as? ReaderUiState.Ready ?: return null
        return source.shareableCopy(ready.document, ready.title)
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
        saveTarget = uri.takeIf { withContext(ioDispatcher) { source.isWritable(it) } }
        return ReaderUiState.Ready(
            document = document,
            title = title,
            viewerState = PdfViewerState(document.pageSizes, recent.lastPage, recent.zoom),
            search = SearchController(document, viewModelScope),
            selection = SelectionController(document, viewModelScope),
            links = LinkFinder(document),
            annotations = AnnotationController(document.annotator, viewModelScope),
        )
    }

    /**
     * Writes unsaved notes. A read-only file gets a copy in Documents/OnlyPDF,
     * which then becomes the save target and appears in recent files.
     */
    private suspend fun saveNotes(announceSaved: Boolean) {
        val ready = _state.value as? ReaderUiState.Ready ?: return
        saveLock.withLock {
            if (!ready.document.annotator.hasUnsavedChanges) {
                if (announceSaved) _saveMessage.value = SaveResult.Saved
                return
            }
            val result = source.save(ready.document, saveTarget, ready.title)
            if (result is SaveResult.SavedCopy) {
                saveTarget = result.uri
                recents.recordOpened(result.uri.toString(), ready.title, ready.document.pageCount, canReopen = true)
            }
            if (announceSaved || result !is SaveResult.Saved) _saveMessage.value = result
        }
    }

    /**
     * Called when the app goes to the background: save quietly. Runs in the app
     * scope so it still finishes if the reader closes right after.
     */
    fun saveInBackground(): Job = appScope.launch { saveNotes(announceSaved = false) }

    override fun onCleared() {
        val document = (_state.value as? ReaderUiState.Ready)?.document ?: return
        // Save before closing; this view model's own scope is already cancelled.
        appScope.launch {
            try {
                saveNotes(announceSaved = false)
            } finally {
                document.close()
            }
        }
    }

    private companion object {
        const val THUMBNAIL_WIDTH = 240
    }
}
