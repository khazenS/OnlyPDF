package io.github.khazens.onlypdf

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.khazens.onlypdf.core.data.PageColorMode
import io.github.khazens.onlypdf.core.pdf.OpenResult
import io.github.khazens.onlypdf.core.pdf.PdfDocument
import io.github.khazens.onlypdf.core.pdf.PdfOpener
import io.github.khazens.onlypdf.feature.reader.viewer.PdfViewer
import io.github.khazens.onlypdf.feature.reader.viewer.PdfViewerState
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ViewerNewDocumentTest {

    @get:Rule
    val compose = createComposeRule()

    private fun openTestFile(name: String): PdfDocument {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val file = File(instrumentation.targetContext.cacheDir, name)
        instrumentation.context.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
        return runBlocking { (PdfOpener.open(file) as OpenResult.Success).document }
    }

    /**
     * "Open with" reuses the window (singleTask), so the viewer can get a new
     * document while its size stays the same. The new state must still be laid out,
     * or the reader shows only the grey background.
     */
    @Test
    fun newStateWithTheSameSizeIsLaidOut() {
        val first = openTestFile("small.pdf")
        val second = openTestFile("turkish.pdf")
        val firstState = PdfViewerState(first.pageSizes)
        val secondState = PdfViewerState(second.pageSizes)
        var shown by mutableStateOf(first to firstState)
        compose.setContent {
            PdfViewer(document = shown.first, state = shown.second, colorMode = PageColorMode.NORMAL)
        }
        compose.waitUntil(5_000) { firstState.viewport != null }

        shown = second to secondState
        compose.waitUntil(5_000) { secondState.viewport != null }
        assertNotNull(secondState.viewport)

        first.close()
        second.close()
    }
}
