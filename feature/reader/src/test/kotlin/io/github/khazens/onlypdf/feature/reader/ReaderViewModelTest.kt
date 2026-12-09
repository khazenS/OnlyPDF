package io.github.khazens.onlypdf.feature.reader

import android.graphics.Bitmap
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.khazens.onlypdf.core.data.AppDatabase
import io.github.khazens.onlypdf.core.data.BookmarksRepository
import io.github.khazens.onlypdf.core.data.RecentDocumentsRepository
import io.github.khazens.onlypdf.core.data.SettingsRepository
import io.github.khazens.onlypdf.core.data.ThumbnailStore
import io.github.khazens.onlypdf.core.pdf.OpenResult
import io.github.khazens.onlypdf.core.pdf.PdfDocument
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Fake source that returns queued results and records the passwords it was given. */
internal class FakeSource(vararg results: OpenResult) : DocumentSource {
    val queue = ArrayDeque(results.toList())
    val passwords = mutableListOf<String?>()

    override suspend fun open(uri: Uri, password: String?): OpenedFile {
        passwords += password
        return OpenedFile(queue.removeFirst(), canWriteBack = false)
    }

    override fun displayName(uri: Uri) = "test.pdf"

    override fun saveThumbnail(uri: Uri, bitmap: Bitmap) = Unit

    override fun hasThumbnail(uri: Uri) = true

    override suspend fun save(document: PdfDocument, target: Uri?, displayName: String) = SaveResult.Failed

    override suspend fun saveAs(document: PdfDocument, destination: Uri) = false

    override suspend fun shareableCopy(document: PdfDocument, displayName: String): Uri? = null

    override fun persistPermission(uri: Uri) = false

    override fun announce(result: SaveResult) = Unit
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ReaderViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val uri = Uri.parse("content://test/doc.pdf")
    private lateinit var database: AppDatabase
    private lateinit var recents: RecentDocumentsRepository
    private lateinit var settings: SettingsRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        database = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        recents =
            RecentDocumentsRepository(
                database.recentDocumentDao(),
                ThumbnailStore(tempFolder.newFolder()),
                database.bookmarkDao(),
            )
        settings = SettingsRepository(PreferenceDataStoreFactory.create { File(tempFolder.root, "s.preferences_pb") })
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
    }

    private fun viewModel(source: DocumentSource) = ReaderViewModel(
        uri,
        canReopen = true,
        source,
        recents,
        settings,
        BookmarksRepository(database.bookmarkDao()),
        appScope = TestScope(dispatcher),
        ioDispatcher = dispatcher,
    )

    @Test
    fun encryptedFileAsksForPasswordThenReportsWrongPassword() = runTest(dispatcher) {
        val source = FakeSource(
            OpenResult.PasswordRequired(wrongPassword = false),
            OpenResult.PasswordRequired(wrongPassword = true),
        )
        val vm = viewModel(source)
        assertEquals(ReaderUiState.PasswordNeeded(wrongPassword = false), vm.state.value)

        vm.submitPassword("wrong")

        assertEquals(ReaderUiState.PasswordNeeded(wrongPassword = true), vm.state.value)
        assertEquals(listOf(null, "wrong"), source.passwords)
    }

    @Test
    fun brokenFileShowsError() = runTest(dispatcher) {
        val vm = viewModel(FakeSource(OpenResult.Failure(OpenResult.Reason.INVALID)))
        assertEquals(ReaderUiState.Error(OpenResult.Reason.INVALID), vm.state.value)
    }

    @Test
    fun failedOpenIsNotAddedToRecents() = runTest(dispatcher) {
        viewModel(FakeSource(OpenResult.Failure(OpenResult.Reason.UNREADABLE)))
        assertNull(recents.get(uri.toString()))
    }

    @Test
    fun positionIsNotSavedBeforeDocumentIsOpen() = runTest(dispatcher) {
        recents.recordOpened(uri.toString(), "test.pdf", pageCount = 10, canReopen = true)
        val vm = viewModel(FakeSource(OpenResult.PasswordRequired(wrongPassword = false)))

        vm.onPositionChanged(page = 5, zoom = 2f)

        assertEquals(0, recents.get(uri.toString())!!.lastPage)
    }

    @Test
    fun forgetDocumentRemovesItFromRecents() = runTest(dispatcher) {
        recents.recordOpened(uri.toString(), "test.pdf", pageCount = 10, canReopen = false)
        val vm = viewModel(FakeSource(OpenResult.Failure(OpenResult.Reason.UNREADABLE)))

        vm.forgetDocument().join()

        assertNull(recents.get(uri.toString()))
    }
}
