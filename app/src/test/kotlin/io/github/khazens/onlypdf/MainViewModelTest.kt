package io.github.khazens.onlypdf

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MainViewModelTest {

    /** Stands in for the reader's view model, which closes the PDF in onCleared. */
    class FakeReader : ViewModel() {
        var cleared = false

        override fun onCleared() {
            cleared = true
        }
    }

    private val factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T = FakeReader() as T
    }

    private fun MainViewModel.reader(): FakeReader =
        ViewModelProvider.create(readerOwner, factory)[FakeReader::class.java]

    private val doc = OpenDocument(Uri.parse("content://a/1.pdf"), canReopen = true, external = false)

    @Test
    fun closingReaderReleasesItsViewModels() {
        val main = MainViewModel(SavedStateHandle())
        main.open(doc)
        val reader = main.reader()

        main.close()

        assertTrue(reader.cleared)
        assertNull(main.openDocument)
    }

    @Test
    fun openingAnotherDocumentReleasesThePreviousOne() {
        val main = MainViewModel(SavedStateHandle())
        main.open(doc)
        val first = main.reader()

        main.open(doc.copy(uri = Uri.parse("content://a/2.pdf")))

        assertTrue(first.cleared)
        assertNotSame(first, main.reader())
    }

    @Test
    fun openingTheSameDocumentAgainKeepsItsReader() {
        // "Open with" for the file that is already open: keep its unsaved notes and position.
        val main = MainViewModel(SavedStateHandle())
        main.open(doc)
        val reader = main.reader()

        main.open(doc.copy(external = true))

        assertFalse(reader.cleared)
        assertSame(reader, main.reader())
        assertEquals(doc.copy(external = true), main.openDocument)
    }

    @Test
    fun readerSurvivesWhileDocumentStaysOpen() {
        // Rotation recreates the activity but reuses MainViewModel and the reader store.
        val main = MainViewModel(SavedStateHandle())
        main.open(doc)
        assertSame(main.reader(), main.reader())
    }

    @Test
    fun openDocumentIsRestoredAfterProcessDeath() {
        val saved = SavedStateHandle()
        MainViewModel(saved).open(doc.copy(external = true))

        val restored = MainViewModel(saved).openDocument

        assertEquals(doc.copy(external = true), restored)
    }

    @Test
    fun closedDocumentIsNotRestored() {
        val saved = SavedStateHandle()
        MainViewModel(saved).apply {
            open(doc)
            close()
        }
        assertNull(MainViewModel(saved).openDocument)
    }
}
