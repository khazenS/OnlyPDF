package io.github.khazens.onlypdf

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner

/** A document shown in the reader. [external] is true when another app sent it. */
data class OpenDocument(val uri: Uri, val canReopen: Boolean, val external: Boolean)

/**
 * Tracks which screen is shown: the library, or the reader for one document.
 *
 * The reader gets its own [ViewModelStore], which is cleared when the reader
 * closes. That releases the PDF right away instead of when the activity ends,
 * while still surviving screen rotation.
 */
class MainViewModel(private val savedState: SavedStateHandle) : ViewModel() {

    var openDocument: OpenDocument? by mutableStateOf(restore())
        private set

    private var readerStore: ViewModelStore? = null

    /** Owner for the reader's view models; valid until the document is closed. */
    val readerOwner: ViewModelStoreOwner
        get() {
            val store = readerStore ?: ViewModelStore().also { readerStore = it }
            return object : ViewModelStoreOwner {
                override val viewModelStore = store
            }
        }

    /**
     * Shows [document]. A different open document is closed first, which saves its
     * notes (see ReaderViewModel.onCleared). The same document just stays open.
     */
    fun open(document: OpenDocument) {
        if (openDocument?.uri != document.uri) clearReader()
        openDocument = document
        savedState[KEY_URI] = document.uri.toString()
        savedState[KEY_CAN_REOPEN] = document.canReopen
        savedState[KEY_EXTERNAL] = document.external
    }

    fun close() {
        clearReader()
        openDocument = null
        savedState.remove<String>(KEY_URI)
    }

    override fun onCleared() = clearReader()

    private fun clearReader() {
        readerStore?.clear()
        readerStore = null
    }

    private fun restore(): OpenDocument? {
        val uri = savedState.get<String>(KEY_URI) ?: return null
        return OpenDocument(
            uri = Uri.parse(uri),
            canReopen = savedState[KEY_CAN_REOPEN] ?: false,
            external = savedState[KEY_EXTERNAL] ?: false,
        )
    }

    private companion object {
        const val KEY_URI = "open_uri"
        const val KEY_CAN_REOPEN = "open_can_reopen"
        const val KEY_EXTERNAL = "open_external"
    }
}
