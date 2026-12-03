package io.github.khazens.onlypdf.core.pdf

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Table of contents, search, links and text selection. */
@RunWith(AndroidJUnit4::class)
class PdfTextTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private suspend fun open(name: String, password: String? = null): PdfDocument {
        val target = File(context.cacheDir, name)
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
        return (PdfOpener.open(target, password) as OpenResult.Success).document
    }

    @Test
    fun outlineHasChaptersAndNestedSections() = runTest {
        open("outline.pdf").use { doc ->
            val outline = doc.outline()
            assertEquals(listOf("Chapter 1", "Chapter 2", "Chapter 3"), outline.map { it.title })
            assertEquals(listOf(0, 2, 4), outline.map { it.pageIndex })
            assertEquals(OutlineItem("Section 2.1", 3), outline[1].children.single())
        }
    }

    @Test
    fun documentWithoutOutlineReturnsEmptyList() = runTest {
        open("small.pdf").use { assertTrue(it.outline().isEmpty()) }
    }

    @Test
    fun searchFindsAllMatchesIgnoringCase() = runTest {
        open("small.pdf").use { doc ->
            val hits = doc.search(0, "QUICK BROWN")
            assertTrue("hits=${hits.size}", hits.size >= 10)
            val rect = hits.first().rects.first()
            // Hits are inside the page, in top-left based coordinates.
            assertTrue(rect.left >= 0f && rect.right <= 595f && rect.top >= 0f && rect.bottom <= 842f)
            assertTrue(rect.width > 0f && rect.height > 0f)
        }
    }

    @Test
    fun searchHandlesTurkishCharacters() = runTest {
        open("turkish.pdf").use { doc ->
            assertTrue(doc.search(0, "Şırnak").isNotEmpty())
            assertTrue(doc.search(0, "üsküdar").isNotEmpty())
            assertTrue(doc.search(0, "Iğdır").isNotEmpty())
        }
    }

    @Test
    fun searchWithNoMatchesOrBlankQueryIsEmpty() = runTest {
        open("small.pdf").use { doc ->
            assertTrue(doc.search(0, "zebra crossing").isEmpty())
            assertTrue(doc.search(0, "   ").isEmpty())
        }
    }

    @Test
    fun scannedPageHasNoText() = runTest {
        open("scanned.pdf").use { doc ->
            assertTrue(doc.search(0, "Page").isEmpty())
            assertNull(doc.selectText(0, PdfPoint(0f, 0f), PdfPoint(595f, 842f)))
        }
    }

    @Test
    fun encryptedPdfIsSearchableAfterUnlock() = runTest {
        open("encrypted.pdf", "test123").use { assertTrue(it.pageText(0).isNotBlank()) }
    }

    @Test
    fun linksAreFoundWithTargets() = runTest {
        open("links.pdf").use { doc ->
            val links = doc.links(0)
            val internal = links.filterIsInstance<PdfLink.Internal>().single()
            val external = links.filterIsInstance<PdfLink.External>().single()
            assertEquals(2, internal.pageIndex)
            assertEquals("https://example.com/", external.uri)
            // "Go to page 3" is drawn around y = 842 - 600 = 242 from the top.
            assertTrue(internal.bounds.contains(100f, 235f))
            assertTrue(doc.links(1).isEmpty())
        }
    }

    @Test
    fun longPressSelectsWholeWord() = runTest {
        open("small.pdf").use { doc ->
            val hit = doc.search(0, "quick").first().rects.first()
            val middle = PdfPoint((hit.left + hit.right) / 2, (hit.top + hit.bottom) / 2)
            val selection = assertNotNullAndGet(doc.selectText(0, middle, middle, words = true))
            assertEquals("quick", selection.text.trim())
            assertTrue(selection.rects.isNotEmpty())
        }
    }

    @Test
    fun dragSelectionCoversSeveralLines() = runTest {
        open("small.pdf").use { doc ->
            val lines = doc.search(0, "Lorem ipsum test line").map { it.rects.first() }
            val start = PdfPoint(lines[0].left + 1, (lines[0].top + lines[0].bottom) / 2)
            val end = PdfPoint(lines[2].right, (lines[2].top + lines[2].bottom) / 2)
            val selection = assertNotNullAndGet(doc.selectText(0, start, end))
            assertTrue(selection.text, selection.text.contains("line 2"))
            assertTrue(selection.rects.size >= 3)
        }
    }

    @Test
    fun textCallsAfterCloseReturnEmptyResults() = runTest {
        val doc = open("outline.pdf")
        doc.close()
        assertTrue(doc.outline().isEmpty())
        assertTrue(doc.search(0, "Chapter").isEmpty())
        assertTrue(doc.links(0).isEmpty())
    }

    private fun <T> assertNotNullAndGet(value: T?): T {
        assertNotNull(value)
        return value!!
    }
}
