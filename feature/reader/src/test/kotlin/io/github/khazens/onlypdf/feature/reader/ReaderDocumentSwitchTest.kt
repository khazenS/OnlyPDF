package io.github.khazens.onlypdf.feature.reader

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.khazens.onlypdf.core.data.AppDatabase
import io.github.khazens.onlypdf.core.data.BookmarksRepository
import io.github.khazens.onlypdf.core.data.RecentDocumentsRepository
import io.github.khazens.onlypdf.core.data.SettingsRepository
import io.github.khazens.onlypdf.core.data.ThumbnailStore
import io.github.khazens.onlypdf.core.pdf.OpenResult
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "Open with" while a document is open swaps the document under the same reader screen. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ReaderDocumentSwitchTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        database = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
    }

    private fun lockedDocument(name: String) = ReaderViewModel(
        Uri.parse("content://test/$name.pdf"),
        canReopen = true,
        FakeSource(OpenResult.PasswordRequired(wrongPassword = false)),
        RecentDocumentsRepository(
            database.recentDocumentDao(),
            ThumbnailStore(tempFolder.newFolder()),
            database.bookmarkDao(),
        ),
        SettingsRepository(PreferenceDataStoreFactory.create { File(tempFolder.root, "$name.preferences_pb") }),
        BookmarksRepository(database.bookmarkDao()),
        appScope = TestScope(dispatcher),
        ioDispatcher = dispatcher,
    )

    @Test
    fun newDocumentStartsWithFreshScreenState() {
        var viewModel by mutableStateOf(lockedDocument("first"))
        compose.setContent { ReaderRoute(viewModel, onBack = {}) }

        compose.onNodeWithTag("password_field").performTextInput("secret")
        compose.onNodeWithContentDescription("Show password").performClick()
        compose.onNodeWithContentDescription("Hide password").assertExists()

        viewModel = lockedDocument("second")
        compose.waitForIdle()

        // Same kind of screen, but nothing typed or toggled for the first document is kept.
        compose.onNodeWithContentDescription("Show password").assertExists()
        compose.onNodeWithTag("password_field")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
    }

    @Test
    fun rotationKeepsScreenState() {
        val restorer = StateRestorationTester(compose)
        val viewModel = lockedDocument("only")
        restorer.setContent { ReaderRoute(viewModel, onBack = {}) }

        compose.onNodeWithContentDescription("Show password").performClick()
        restorer.emulateSavedInstanceStateRestore()

        compose.onNodeWithContentDescription("Hide password").assertExists()
    }
}
