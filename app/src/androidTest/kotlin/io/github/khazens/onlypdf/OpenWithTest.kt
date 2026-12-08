package io.github.khazens.onlypdf

import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** End-to-end tests for opening PDFs that another app shares with us. */
@RunWith(AndroidJUnit4::class)
class OpenWithTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun clearRecentFiles() = runBlocking {
        // The database stays open between tests (same process), so clear it through the app.
        val container = (context.applicationContext as OnlyPdfApplication).container
        container.recentDocuments.recentDocuments.first().forEach { container.recentDocuments.remove(it.uri) }
        container.settings.setTwoPageView(false)
    }

    private fun viewIntent(name: String) = Intent(Intent.ACTION_VIEW, TestPdfProvider.uri(name))
        .setClassName(context, MainActivity::class.java.name)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    private fun waitForText(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitForTag(tag: String) {
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun opensSharedPdf() {
        ActivityScenario.launch<MainActivity>(viewIntent("small.pdf")).use {
            waitForText("1 / 3")
            compose.onNodeWithText("small.pdf").assertIsDisplayed()
        }
    }

    @Test
    fun opensPdfServedThroughAPipe() {
        val intent = Intent(Intent.ACTION_VIEW, TestPdfProvider.pipeUri("small.pdf"))
            .setClassName(context, MainActivity::class.java.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ActivityScenario.launch<MainActivity>(intent).use { waitForText("1 / 3") }
    }

    @Test
    fun encryptedPdfAsksForPasswordAndRejectsWrongOne() {
        ActivityScenario.launch<MainActivity>(viewIntent("encrypted.pdf")).use {
            waitForTag("password_field")
            compose.onNodeWithTag("password_field").performTextInput("wrong")
            compose.onNodeWithText("Open").performClick()
            waitForText("Wrong password, try again")

            compose.onNodeWithTag("password_field").performTextClearance()
            compose.onNodeWithTag("password_field").performTextInput("test123")
            compose.onNodeWithText("Open").performClick()
            waitForText("1 / 2")
        }
    }

    @Test
    fun corruptPdfShowsErrorInsteadOfCrashing() {
        ActivityScenario.launch<MainActivity>(viewIntent("not_a_pdf.pdf")).use {
            waitForTag("reader_error")
            compose.onNodeWithText("This file is damaged or is not a PDF.").assertIsDisplayed()
        }
    }

    @Test
    fun missingFileShowsUnreadableError() {
        ActivityScenario.launch<MainActivity>(viewIntent("does_not_exist.pdf")).use {
            waitForTag("reader_error")
            compose.onNodeWithText("Remove from recent files").assertIsDisplayed()
        }
    }

    @Test
    fun backReturnsToTheAppThatSharedTheFile() {
        val scenario = ActivityScenario.launch<MainActivity>(viewIntent("small.pdf"))
        waitForText("1 / 3")
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(5_000) { scenario.state == Lifecycle.State.DESTROYED }
    }

    @Test
    fun readingPositionIsRestoredOnNextOpen() {
        ActivityScenario.launch<MainActivity>(viewIntent("large.pdf")).use {
            goToPage(120)
            waitForText("120 / 320")
            // Give the position save a moment to reach the database.
            Thread.sleep(500)
        }
        ActivityScenario.launch<MainActivity>(viewIntent("large.pdf")).use {
            waitForText("120 / 320")
        }
    }

    @Test
    fun rotationKeepsCurrentPage() = rotateAndCheckPage(twoPageView = false)

    @Test
    fun rotationIntoTwoPageViewAndBackKeepsCurrentPage() = rotateAndCheckPage(twoPageView = true)

    private fun rotateAndCheckPage(twoPageView: Boolean) {
        runBlocking {
            (context.applicationContext as OnlyPdfApplication).container.settings.setTwoPageView(twoPageView)
        }
        ActivityScenario.launch<MainActivity>(viewIntent("large.pdf")).use { scenario ->
            goToPage(42)
            waitForText("42 / 320")
            scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            compose.waitForIdle()
            // In two-page view the indicator shows the row's first page.
            waitForText(if (twoPageView) "41 / 320" else "42 / 320")
            scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            compose.waitForIdle()
            waitForText("42 / 320")
        }
    }

    @Test
    fun sharedFileAppearsInRecentFiles() {
        ActivityScenario.launch<MainActivity>(viewIntent("turkish.pdf")).use { waitForText("1 / 2") }
        val launcher = Intent(Intent.ACTION_MAIN).setClassName(context, MainActivity::class.java.name)
        ActivityScenario.launch<MainActivity>(launcher).use {
            waitForText("turkish.pdf")
            waitForText("Page 1 of 2")
        }
    }

    private fun goToPage(page: Int) {
        waitForTag("page_indicator")
        compose.onNode(hasContentDescription("More options")).performClick()
        compose.onNodeWithText("Go to page").performClick()
        waitForTag("page_field")
        compose.onNodeWithTag("page_field").performTextInput(page.toString())
        compose.onNodeWithText("Go").performClick()
    }
}
