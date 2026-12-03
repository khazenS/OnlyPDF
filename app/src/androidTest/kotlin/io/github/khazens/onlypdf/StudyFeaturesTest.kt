package io.github.khazens.onlypdf

import android.content.Intent
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Search, table of contents and bookmarks on a real emulator. */
@RunWith(AndroidJUnit4::class)
class StudyFeaturesTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val container get() = (context.applicationContext as OnlyPdfApplication).container

    @Before
    fun clearRecentFiles() = runBlocking {
        val recents = container.recentDocuments
        recents.recentDocuments.first().forEach { recents.remove(it.uri) }
        container.settings.setTwoPageView(false)
    }

    private fun open(name: String) = ActivityScenario.launch<MainActivity>(
        Intent(Intent.ACTION_VIEW, TestPdfProvider.uri(name))
            .setClassName(context, MainActivity::class.java.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
    )

    private fun waitForText(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitForTag(tag: String) {
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun searchJumpsToTheMatchingPage() {
        open("large.pdf").use {
            waitForText("1 / 320")
            compose.onNode(hasContentDescription("Search")).performClick()
            compose.onNodeWithTag("search_field").performTextInput("Page 300")
            waitForText("1 / 1") // one match
            waitForText("300 / 320") // page indicator
        }
    }

    @Test
    fun searchWithoutMatchesSaysSo() {
        open("small.pdf").use {
            waitForText("1 / 3")
            compose.onNode(hasContentDescription("Search")).performClick()
            compose.onNodeWithTag("search_field").performTextInput("zebra")
            waitForText("No matches")
        }
    }

    @Test
    fun turkishSearchIgnoresCase() {
        open("turkish.pdf").use {
            waitForText("1 / 2")
            compose.onNode(hasContentDescription("Search")).performClick()
            compose.onNodeWithTag("search_field").performTextInput("IĞDIR")
            waitForTag("search_count")
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText("No matches")).fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodes(hasText("1 / ", substring = true)).fetchSemanticsNodes().size >= 1
            }
        }
    }

    @Test
    fun tableOfContentsOpensChapter() {
        open("outline.pdf").use {
            waitForText("1 / 6")
            compose.onNode(hasContentDescription("Contents and pages")).performClick()
            waitForTag("outline_list")
            compose.onNodeWithText("Section 2.1").performClick()
            waitForText("4 / 6")
        }
    }

    @Test
    fun documentWithoutOutlineOpensPageGrid() {
        open("small.pdf").use {
            waitForText("1 / 3")
            compose.onNode(hasContentDescription("Contents and pages")).performClick()
            waitForTag("page_grid")
            compose.onNodeWithText("3").performClick()
            waitForText("3 / 3")
        }
    }

    @Test
    fun bookmarkIsSavedAndListed() {
        open("small.pdf").use {
            waitForText("1 / 3")
            compose.onNode(hasContentDescription("Add bookmark")).performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodes(hasContentDescription("Remove bookmark")).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(hasContentDescription("Contents and pages")).performClick()
            compose.onNodeWithText("Bookmarks").performClick()
            waitForTag("bookmark_list")
            compose.onNodeWithText("Page 1").performClick()
        }
        // Still there after reopening.
        open("small.pdf").use {
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasContentDescription("Remove bookmark")).fetchSemanticsNodes().isNotEmpty()
            }
        }
    }
}
