package io.github.khazens.onlypdf.feature.reader

import android.graphics.Bitmap
import android.net.Uri
import androidx.core.net.toUri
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
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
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

/**
 * What [DocumentSource.open] found. [canWriteBack] is false when notes must not be
 * written into the opened file (read-only, or it is read directly), so they go to a copy.
 */
data class OpenedFile(val result: OpenResult, val canWriteBack: Boolean)

/** Things the reader needs from the platform, kept small so tests can fake them. */
interface DocumentSource {
    suspend fun open(uri: Uri, password: String?): OpenedFile

    fun displayName(uri: Uri): String

    fun saveThumbnail(uri: Uri, bitmap: Bitmap)

    fun hasThumbnail(uri: Uri): Boolean

    /** Writes [document] to [target], or to a new copy if [target] is null or read-only. */
    suspend fun save(document: PdfDocument, target: Uri?, displayName: String): SaveResult

    /** Writes [document] to a file the user picked ("save as"). */
    suspend fun saveAs(document: PdfDocument, destination: Uri): Boolean

    /** Writes [document] to a temporary shareable file and returns its URI. */
    suspend fun shareableCopy(document: PdfDocument, displayName: String): Uri?

    /** Keeps access to [uri] after restarts; false if that is not allowed. */
    fun persistPermission(uri: Uri): Boolean

    /** Tells the user about a save that finished after the reader was closed. */
    fun announce(result: SaveResult)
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

    /** Which document this reader shows; the screen starts fresh when it changes. */
    val documentKey: String get() = uri.toString()

    private val _state = MutableStateFlow<ReaderUiState>(ReaderUiState.Loading)
    val state: StateFlow<ReaderUiState> = _state.asStateFlow()

    val settings: StateFlow<Settings> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())

    /**
     * The document's key in recent files and bookmarks. When notes of a read-only
     * file go to a copy, the entry moves to the copy.
     */
    private val recentUri = MutableStateFlow(uri.toString())

    /** Bookmarked pages of this document. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val bookmarks: StateFlow<List<Int>> = recentUri
        .flatMapLatest { bookmarksRepository.pages(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var lastSaved: Pair<Int, Float>? = null

    /** Where notes are saved: the opened file if writable, later a copy or a "save as" file. */
    private var saveTarget: Uri? = null
    private val saveLock = Mutex()

    /** Set once the reader is gone; later save results are announced by [DocumentSource.announce]. */
    @Volatile
    private var cleared = false

    /** Set once the document is closed, so a late background save leaves it alone. */
    @Volatile
    private var documentClosed = false

    /** Our own file picker or share sheet is about to cover the reader. */
    private var systemScreenOpening = false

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
        viewModelScope.launch { recents.savePosition(recentUri.value, page, zoom) }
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
        viewModelScope.launch { bookmarksRepository.toggle(recentUri.value, page) }
    }

    fun removeBookmark(page: Int) {
        viewModelScope.launch { bookmarksRepository.remove(recentUri.value, page) }
    }

    fun setFingerDrawing(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setFingerDrawing(enabled) }
    }

    /**
     * Called whenever a stylus touches the page. The very first time, finger
     * drawing is turned off (palm rejection) and [onTurnedOff] runs; after that
     * the user's own choice is kept.
     */
    fun onStylusUsed(onTurnedOff: () -> Unit) {
        if (settings.value.stylusSeen) return
        viewModelScope.launch { if (settingsRepository.onStylusUsed()) onTurnedOff() }
    }

    /** Saves notes now, e.g. from the menu or when the app goes to the background. */
    fun save(): Job = viewModelScope.launch { saveNotes(announceSaved = true) }

    fun saveMessageShown() {
        _saveMessage.value = null
    }

    /** "Save as": writes to a file the user created; later saves go there too. */
    fun saveAs(destination: Uri): Job = viewModelScope.launch {
        val ready = _state.value as? ReaderUiState.Ready ?: return@launch
        val document = ready.document
        ready.annotations.awaitEdits()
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
        ready.annotations.awaitEdits()
        return source.shareableCopy(ready.document, ready.title)
    }

    /** Removes a document that can no longer be opened from the recent list. */
    fun forgetDocument(): Job = viewModelScope.launch { recents.remove(uri.toString()) }

    private fun open(password: String?) {
        viewModelScope.launch {
            // Not cancellable, so a document opened just as the reader closes is not lost unclosed.
            val opened = withContext(NonCancellable) { source.open(uri, password) }
            val document = (opened.result as? OpenResult.Success)?.document
            try {
                ensureActive()
                _state.value = when (val result = opened.result) {
                    is OpenResult.Success -> onOpened(result.document, opened.canWriteBack)
                    is OpenResult.PasswordRequired -> ReaderUiState.PasswordNeeded(result.wrongPassword)
                    is OpenResult.Failure -> ReaderUiState.Error(result.reason)
                }
            } catch (e: CancellationException) {
                // The reader closed before the document was shown, so onCleared can't close it.
                document?.close()
                throw e
            }
        }
    }

    private suspend fun onOpened(document: PdfDocument, canWriteBack: Boolean): ReaderUiState {
        val title = withContext(ioDispatcher) { source.displayName(uri) }
        val recent = recents.recordOpened(uri.toString(), title, document.pageCount, canReopen)
        lastSaved = recent.lastPage to recent.zoom
        viewModelScope.launch {
            if (withContext(ioDispatcher) { source.hasThumbnail(uri) }) return@launch
            val thumbnail = document.renderPage(0, THUMBNAIL_WIDTH) ?: return@launch
            withContext(ioDispatcher) { source.saveThumbnail(uri, thumbnail) }
        }
        saveTarget = uri.takeIf { canWriteBack }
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
     * which then becomes the save target and replaces it in recent files.
     * With [allowNewCopy] false nothing is saved if that would make a new copy.
     */
    private suspend fun saveNotes(announceSaved: Boolean, allowNewCopy: Boolean = true) {
        val ready = _state.value as? ReaderUiState.Ready ?: return
        // A stroke or undo from just before is still on its way to the document.
        ready.annotations.awaitEdits()
        saveLock.withLock {
            if (documentClosed) return
            if (!ready.document.annotator.hasUnsavedChanges) {
                if (announceSaved) report(SaveResult.Saved)
                return
            }
            if (!allowNewCopy && saveTarget == null) return
            val result = source.save(ready.document, saveTarget, ready.title)
            if (result is SaveResult.SavedCopy) {
                saveTarget = result.uri
                // Opening the entry from recent files should show the notes, so it moves to the copy.
                recents.replace(recentUri.value, result.uri.toString(), ready.title, ready.document.pageCount)
                recentUri.value = result.uri.toString()
            }
            if (result != SaveResult.Failed) updateThumbnail(ready.document)
            if (announceSaved || result !is SaveResult.Saved) report(result)
        }
    }

    /** Shows [result] in the reader, or with [DocumentSource.announce] once the reader is gone. */
    private fun report(result: SaveResult) {
        if (cleared) source.announce(result) else _saveMessage.value = result
    }

    /** The preview in recent files should show the notes too. */
    private suspend fun updateThumbnail(document: PdfDocument) {
        val thumbnail = document.renderPage(0, THUMBNAIL_WIDTH) ?: return
        withContext(ioDispatcher) { source.saveThumbnail(recentUri.value.toUri(), thumbnail) }
    }

    /**
     * Call right before opening our own file picker or share sheet. The reader
     * stops then, and a read-only file would otherwise get an unwanted copy.
     */
    fun onSystemScreenOpening() {
        systemScreenOpening = true
    }

    /**
     * Called when the app goes to the background: save quietly. Runs in the app
     * scope so it still finishes if the reader closes right after. Skipped for
     * rotation, which keeps this view model and the document.
     */
    fun saveInBackground(changingConfigurations: Boolean = false): Job? {
        if (changingConfigurations) return null
        // Writable files are still saved; only a new copy is held back for our own picker.
        val allowNewCopy = !systemScreenOpening
        systemScreenOpening = false
        return appScope.launch { saveNotes(announceSaved = false, allowNewCopy = allowNewCopy) }
    }

    override fun onCleared() {
        val document = (_state.value as? ReaderUiState.Ready)?.document ?: return
        // Save before closing; this view model's own scope is already cancelled.
        appScope.launch {
            try {
                saveLock.withLock {
                    cleared = true
                    // A background save may have just failed or made a copy; nobody would see that message.
                    _saveMessage.value?.takeIf { it != SaveResult.Saved }?.let(source::announce)
                    _saveMessage.value = null
                }
                saveNotes(announceSaved = false)
            } finally {
                saveLock.withLock {
                    documentClosed = true
                    document.close()
                }
            }
        }
    }

    private companion object {
        const val THUMBNAIL_WIDTH = 240
    }
}
