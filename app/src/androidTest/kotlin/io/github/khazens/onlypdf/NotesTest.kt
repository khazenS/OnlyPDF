package io.github.khazens.onlypdf

import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.khazens.onlypdf.core.pdf.AnnotationInfo
import io.github.khazens.onlypdf.core.pdf.AnnotationKind
import io.github.khazens.onlypdf.core.pdf.OpenResult
import io.github.khazens.onlypdf.core.pdf.PdfOpener
import io.github.khazens.onlypdf.feature.reader.viewer.PDF_VIEWER_TAG
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Pen, eraser, sticky notes, undo and saving on a real emulator. */
@RunWith(AndroidJUnit4::class)
class NotesTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val container get() = (context.applicationContext as OnlyPdfApplication).container
    private val writable = TestPdfProvider.writableUri("small.pdf")

    @Before
    fun reset() = runBlocking<Unit> {
        container.recentDocuments.recentDocuments.first().forEach { container.recentDocuments.remove(it.uri) }
        container.settings.setTwoPageView(false)
        container.settings.setFingerDrawing(true)
        context.contentResolver.delete(writable, null, null)
    }

    private fun open(uri: Uri) = ActivityScenario.launch<MainActivity>(
        Intent(Intent.ACTION_VIEW, uri)
            .setClassName(context, MainActivity::class.java.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION),
    )

    private fun waitFor(text: String, substring: Boolean = false) {
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun enterPenMode() {
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag("page_indicator")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasContentDescription("Notes and drawing")).performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("annotation_toolbar")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** Draws a line across the middle of the screen (on page 1). */
    private fun drawLine() {
        compose.onNodeWithTag(PDF_VIEWER_TAG).performTouchInput {
            swipe(Offset(width * 0.2f, height * 0.5f), Offset(width * 0.8f, height * 0.55f), durationMillis = 400)
        }
        compose.waitForIdle()
    }

    private fun done() = compose.onNode(hasContentDescription("Done")).performClick()

    /** Annotations of [page] in the file behind [uri], read with a fresh MuPDF document. */
    private fun annotationsIn(uri: Uri, page: Int = 0): List<AnnotationInfo> =
        readAnnotations(uri, page) ?: throw AssertionError("Can't open $uri")

    /** Like [annotationsIn], but null if the file can't be opened (e.g. a save is writing it right now). */
    private fun readAnnotations(uri: Uri, page: Int = 0): List<AnnotationInfo>? = runBlocking {
        val file = File(context.cacheDir, "check.pdf")
        context.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
        (PdfOpener.open(file) as? OpenResult.Success)?.document?.use { it.annotator.annotations(page) }
    }

    /** Waits for a save in the background; the file may be read while it is being written. */
    private fun waitForAnnotations(uri: Uri, count: Int) {
        compose.waitUntil(10_000) { readAnnotations(uri)?.size == count }
    }

    @Test
    fun penStrokeIsSavedIntoAWritableFile() {
        open(writable).use {
            enterPenMode()
            drawLine()
            done()
            waitFor("Notes saved")
        }
        assertEquals(listOf(AnnotationKind.INK), annotationsIn(writable).map { it.kind })
    }

    @Test
    fun notesAreSavedWhenLeavingTheReader() {
        val scenario = open(writable)
        enterPenMode()
        drawLine()
        // Back closes note mode, then leaves the reader (back to the sharing app).
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitForAnnotations(writable, 1)
        scenario.close()
    }

    @Test
    fun readOnlyFileGetsACopyWithTheNotes() {
        open(TestPdfProvider.uri("small.pdf")).use {
            enterPenMode()
            drawLine()
            done()
            waitFor("a copy with your notes was saved to Documents/OnlyPDF", substring = true)
        }
        val copies = runBlocking { container.recentDocuments.recentDocuments.first() }
            .filter { it.uri.startsWith("content://media/") }
        try {
            assertEquals(1, copies.size)
            assertEquals(1, annotationsIn(Uri.parse(copies.single().uri)).size)
            // The read-only original is untouched.
            assertTrue(annotationsIn(TestPdfProvider.uri("small.pdf")).isEmpty())
        } finally {
            copies.forEach { context.contentResolver.delete(Uri.parse(it.uri), null, null) }
        }
    }

    @Test
    fun undoAndEraserRemoveStrokes() {
        open(writable).use {
            enterPenMode()
            drawLine()
            drawLine()
            compose.onNode(hasContentDescription("Undo")).performClick()
            compose.onNode(hasContentDescription("Eraser")).performClick()
            // Erase by crossing the remaining line.
            compose.onNodeWithTag(PDF_VIEWER_TAG).performTouchInput {
                swipe(Offset(width * 0.5f, height * 0.4f), Offset(width * 0.5f, height * 0.65f), durationMillis = 400)
            }
            done()
            waitFor("Notes saved")
        }
        assertTrue(annotationsIn(writable).isEmpty())
    }

    @Test
    fun stickyNoteIsAddedAndSaved() {
        open(writable).use {
            enterPenMode()
            compose.onNode(hasContentDescription("Sticky note")).performClick()
            compose.onNodeWithTag(PDF_VIEWER_TAG).performTouchInput { click(center) }
            compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("note_field")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("note_field").performTextInput("Sınavda çıkar")
            compose.onNodeWithText("Save").performClick()
            done()
            waitFor("Notes saved")
        }
        val note = annotationsIn(writable).single()
        assertEquals(AnnotationKind.NOTE, note.kind)
        assertEquals("Sınavda çıkar", note.text)
    }

    private fun viewIntent(uri: Uri) = Intent(Intent.ACTION_VIEW, uri)
        .setClassName(context, MainActivity::class.java.name)
        .addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )

    /** Draws a line and gives the stroke a moment to reach the document. */
    private fun drawLineAndWait() {
        drawLine()
        Thread.sleep(500)
    }

    @Test
    fun providerThatRejectsTruncateModeStillGetsTheNotes() {
        val uri = TestPdfProvider.noTruncateUri("small.pdf")
        context.contentResolver.delete(uri, null, null)
        open(uri).use {
            enterPenMode()
            drawLine()
            done()
            waitFor("Notes saved")
        }
        assertEquals(listOf(AnnotationKind.INK), annotationsIn(uri).map { it.kind })
    }

    @Test
    fun openingAnotherFileSavesNotesOfTheCurrentOneFirst() {
        open(writable).use { scenario ->
            enterPenMode()
            drawLineAndWait()
            // "Open with" from another app while notes are unsaved.
            context.startActivity(viewIntent(TestPdfProvider.uri("turkish.pdf")))
            waitFor("1 / 2")
            waitForAnnotations(writable, 1)
            // One window: the running activity got the new document.
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
        }
    }

    @Test
    fun openingTheSameFileAgainKeepsTheReaderAndItsNotes() {
        open(writable).use {
            enterPenMode()
            drawLineAndWait()
            context.startActivity(viewIntent(writable))
            compose.waitForIdle()
            // Still the same reader: note mode is on and the stroke is still there to save.
            compose.onNode(hasTestTag("annotation_toolbar")).assertExists()
            done()
            waitFor("Notes saved")
        }
        assertEquals(1, annotationsIn(writable).size)
    }

    @Test
    fun rotationDoesNotSave() {
        open(writable).use { scenario ->
            enterPenMode()
            drawLineAndWait()
            scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            compose.waitForIdle()
            Thread.sleep(1_000)
            assertTrue("Rotation must not write the file", annotationsIn(writable).isEmpty())
            scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        }
    }
}
