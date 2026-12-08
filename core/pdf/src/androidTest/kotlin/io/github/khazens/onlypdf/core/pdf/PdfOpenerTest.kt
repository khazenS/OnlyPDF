package io.github.khazens.onlypdf.core.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.concurrent.thread
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfOpenerTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** Copies a file from the test assets (testdata/) to a real file. */
    private fun testFile(name: String): File {
        val target = File(context.cacheDir, name)
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
        return target
    }

    private suspend fun openOk(name: String, password: String? = null): PdfDocument {
        val result = PdfOpener.open(testFile(name), password)
        assertTrue("Expected success for $name but got $result", result is OpenResult.Success)
        return (result as OpenResult.Success).document
    }

    @Test
    fun opensSmallPdf() = runTest {
        openOk("small.pdf").use { doc ->
            assertEquals(3, doc.pageCount)
            assertEquals(595f, doc.pageSizes[0].width, 1f)
            assertEquals(842f, doc.pageSizes[0].height, 1f)
        }
    }

    @Test
    fun opensThroughFileUri() = runTest {
        val result = PdfOpener.open(context, Uri.fromFile(testFile("small.pdf")))
        assertTrue(result is OpenResult.Success)
        (result as OpenResult.Success).document.close()
    }

    /** Some providers hand out a pipe, which can't seek. It used to be reported as a damaged PDF. */
    @Test
    fun opensPdfThatArrivesThroughAPipe() = runTest {
        val bytes = testFile("small.pdf").readBytes()
        val (read, write) = ParcelFileDescriptor.createPipe()
        thread { ParcelFileDescriptor.AutoCloseOutputStream(write).use { it.write(bytes) } }
        val tempFolder = File(context.cacheDir, "pipe-test").apply { deleteRecursively() }

        val result = PdfOpener.open(read, tempFolder, password = null)

        assertTrue("Expected success but got $result", result is OpenResult.Success)
        (result as OpenResult.Success).document.use { assertEquals(3, it.pageCount) }
        assertTrue("The temporary copy is deleted", tempFolder.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun rendersPageWithVisibleContent() = runTest {
        openOk("small.pdf").use { doc ->
            val bitmap = requireNotNull(doc.renderPage(0, 400))
            assertEquals(400, bitmap.width)
            assertEquals((400 * 842f / 595f).toInt(), bitmap.height)
            assertTrue("Page should contain dark text pixels", bitmap.hasDarkPixel())
        }
    }

    @Test
    fun rendersTileOfZoomedPage() = runTest {
        openOk("small.pdf").use { doc ->
            // A 256px tile from the middle of the page rendered at 4x zoom.
            val tile = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            assertTrue(doc.renderInto(0, tile, scale = 4f, left = 512, top = 512))
        }
    }

    @Test
    fun largePdfOpensQuickly() = runTest {
        lateinit var doc: PdfDocument
        val openMs = measureTimeMillis { doc = openOk("large.pdf") }
        doc.use {
            assertEquals(320, it.pageCount)
            val renderMs = measureTimeMillis { it.renderPage(0, 1080) }
            // Performance goal: first page on screen in under one second.
            assertTrue("open=$openMs ms render=$renderMs ms", openMs + renderMs < 1000)
        }
    }

    @Test
    fun encryptedPdfNeedsPassword() = runTest {
        val noPassword = PdfOpener.open(testFile("encrypted.pdf"))
        assertEquals(OpenResult.PasswordRequired(wrongPassword = false), noPassword)

        val wrong = PdfOpener.open(testFile("encrypted.pdf"), "nope")
        assertEquals(OpenResult.PasswordRequired(wrongPassword = true), wrong)

        openOk("encrypted.pdf", "test123").use { assertEquals(2, it.pageCount) }
    }

    @Test
    fun corruptFilesFailCleanly() = runTest {
        for (name in listOf("corrupt.pdf", "not_a_pdf.pdf")) {
            val result = PdfOpener.open(testFile(name))
            if (result is OpenResult.Success) {
                // MuPDF may repair a damaged file; then rendering must still not crash.
                result.document.use { it.renderPage(0, 200) }
            } else {
                assertTrue("$name -> $result", result is OpenResult.Failure)
            }
        }
    }

    @Test
    fun missingFileIsUnreadable() = runTest {
        val result = PdfOpener.open(File(context.cacheDir, "does-not-exist.pdf"))
        assertEquals(OpenResult.Reason.UNREADABLE, (result as OpenResult.Failure).reason)
    }

    @Test
    fun unknownContentUriIsUnreadable() = runTest {
        val result = PdfOpener.open(context, Uri.parse("content://io.github.khazens.nothing/file.pdf"))
        assertEquals(OpenResult.Reason.UNREADABLE, (result as OpenResult.Failure).reason)
    }

    @Test
    fun mixedPageSizesAreReported() = runTest {
        openOk("mixed_sizes.pdf").use { doc ->
            assertEquals(listOf(595f to 842f, 420f to 595f, 842f to 595f), doc.pageSizes.map { it.width to it.height })
        }
    }

    @Test
    fun scannedAndTurkishPdfsRender() = runTest {
        for (name in listOf("scanned.pdf", "turkish.pdf", "landscape.pdf", "outline.pdf")) {
            openOk(name).use { doc -> assertNotNull(name, doc.renderPage(doc.pageCount - 1, 300)) }
        }
    }

    @Test
    fun renderAfterCloseReturnsFalseInsteadOfCrashing() = runTest {
        val doc = openOk("small.pdf")
        doc.close()
        doc.close() // closing twice is harmless
        val bitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        assertFalse(doc.renderInto(0, bitmap, 1f))
    }

    @Test
    fun concurrentRendersAreSafe() = runTest {
        openOk("large.pdf").use { doc ->
            val bitmaps = (0 until 12).map { page -> async { doc.renderPage(page, 200) } }.awaitAll()
            assertTrue(bitmaps.all { it != null })
        }
    }

    private fun Bitmap.hasDarkPixel(): Boolean {
        for (y in 0 until height step 2) {
            for (x in 0 until width step 2) {
                if (Color.red(getPixel(x, y)) < 100) return true
            }
        }
        return false
    }
}
