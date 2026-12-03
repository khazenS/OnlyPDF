package io.github.khazens.onlypdf.feature.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.khazens.onlypdf.core.data.AppTheme
import io.github.khazens.onlypdf.core.data.RecentDocument
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class LibraryScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val documents = listOf(
        RecentDocument("content://a", "Matematik ödevi.pdf", 12, lastPage = 4, lastOpenedAt = 2, canReopen = true),
        RecentDocument("content://b", "Fizik notları.pdf", 30, lastOpenedAt = 1, canReopen = false),
    )

    private var opened: RecentDocument? = null
    private var removed: RecentDocument? = null
    private var theme: AppTheme? = null
    private var openFileClicks = 0

    private fun show(recents: List<RecentDocument>?) {
        compose.setContent {
            MaterialTheme {
                LibraryScreen(
                    recents = recents,
                    theme = AppTheme.SYSTEM,
                    thumbnailFile = { null },
                    onOpenFile = { openFileClicks++ },
                    onOpenRecent = { opened = it },
                    onRemove = { removed = it },
                    onThemeChange = { theme = it },
                )
            }
        }
    }

    @Test
    fun emptyLibraryShowsHint() {
        show(emptyList())
        compose.onNodeWithTag("empty_state").assertExists()
        compose.onRoot().captureRoboImage("src/test/screenshots/library_empty.png")
    }

    @Test
    fun loadingLibraryShowsNoEmptyHint() {
        // While the database loads the list is null; "No recent files" must not flash.
        show(null)
        compose.onNodeWithTag("empty_state").assertDoesNotExist()
    }

    @Test
    fun recentFilesShowNameAndPage() {
        show(documents)
        compose.onNodeWithText("Matematik ödevi.pdf").assertExists()
        compose.onNodeWithText("Page 5 of 12").assertExists()
        compose.onRoot().captureRoboImage("src/test/screenshots/library_recent.png")
    }

    @Test
    fun tappingRecentFileOpensIt() {
        show(documents)
        compose.onNodeWithText("Fizik notları.pdf").performClick()
        assertEquals(documents[1], opened)
    }

    @Test
    fun removeFromMenuRemovesOnlyThatFile() {
        show(documents)
        compose.onNodeWithText("Fizik notları.pdf").performTouchInput { longClick() }
        compose.onNodeWithText("Remove from list").performClick()
        assertEquals(documents[1], removed)
    }

    @Test
    fun openFileButtonStartsPicker() {
        show(documents)
        compose.onNodeWithTag("open_file").performClick()
        assertEquals(1, openFileClicks)
    }

    @Test
    fun themeCanBeChanged() {
        show(emptyList())
        // With an empty list, the app bar has the only menu button.
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Theme").performClick()
        compose.onNodeWithText("Dark").performClick()
        assertEquals(AppTheme.DARK, theme)
    }

    @Test
    @Config(qualifiers = "tr-w411dp-h891dp-xxhdpi")
    fun turkishTranslationIsUsed() {
        show(documents)
        compose.onNodeWithText("Son dosyalar").assertExists()
        compose.onNodeWithText("Sayfa 5 / 12").assertExists()
        compose.onRoot().captureRoboImage("src/test/screenshots/library_recent_tr.png")
    }
}
