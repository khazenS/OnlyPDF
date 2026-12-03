package io.github.khazens.onlypdf.feature.reader.text

import io.github.khazens.onlypdf.core.pdf.PageSize
import io.github.khazens.onlypdf.core.pdf.PdfLink
import io.github.khazens.onlypdf.core.pdf.PdfPoint
import io.github.khazens.onlypdf.core.pdf.PdfRect
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SelectionControllerTest {

    private val source = FakeTextSource(listOf(listOf("one", "two", "three", "four"), listOf("five")))

    @Test
    fun longPressSelectsWordAndHandlesExtendIt() = runTest {
        val selection = SelectionController(source, this)
        selection.selectWord(0, PdfPoint(50f, 15f))
        advanceUntilIdle()
        assertEquals("two", selection.selection.value?.text)

        selection.moveHandle(SelectionHandle.END, PdfPoint(90f, 35f))
        advanceUntilIdle()
        assertEquals("two three four", selection.selection.value?.text)

        selection.moveHandle(SelectionHandle.START, PdfPoint(10f, 5f))
        advanceUntilIdle()
        assertEquals("one two three four", selection.selection.value?.text)
    }

    @Test
    fun longPressOnEmptyAreaSelectsNothing() = runTest {
        val selection = SelectionController(source, this)
        selection.selectWord(1, PdfPoint(50f, 500f))
        advanceUntilIdle()
        assertNull(selection.selection.value)
    }

    @Test
    fun movingHandleWithoutSelectionIsIgnored() = runTest {
        val selection = SelectionController(source, this)
        selection.moveHandle(SelectionHandle.END, PdfPoint(50f, 35f))
        advanceUntilIdle()
        assertNull(selection.selection.value)
    }

    @Test
    fun selectAllAndClear() = runTest {
        val selection = SelectionController(source, this)
        selection.selectAll(0, PageSize(100f, 40f))
        advanceUntilIdle()
        assertEquals("one two three four", selection.selection.value?.text)

        selection.clear()
        assertNull(selection.selection.value)
    }
}

class LinksTest {

    private val toPage3 = PdfLink.Internal(PdfRect(10f, 10f, 100f, 30f), pageIndex = 2)

    @Test
    fun findsLinkUnderPointWithSmallMargin() = runTest {
        val source = FakeTextSource(listOf(emptyList(), emptyList(), emptyList())).apply {
            links = mapOf(0 to listOf(toPage3))
        }
        val finder = LinkFinder(source)
        assertEquals(toPage3, finder.linkAt(0, PdfPoint(50f, 20f)))
        assertEquals(toPage3, finder.linkAt(0, PdfPoint(8f, 32f)))
        assertNull(finder.linkAt(0, PdfPoint(50f, 60f)))
        assertNull(finder.linkAt(1, PdfPoint(50f, 20f)))
    }

    @Test
    fun linksOfAPageAreReadOnce() = runTest {
        val source = FakeTextSource(listOf(emptyList()))
        val finder = LinkFinder(source)
        repeat(5) { finder.linkAt(0, PdfPoint(1f, 1f)) }
        assertEquals(1, source.linkRequests)
    }

    @Test
    fun onlyWebMailAndPhoneLinksAreOpened() {
        assertTrue(isSafeExternalLink("https://example.com"))
        assertTrue(isSafeExternalLink("HTTP://example.com"))
        assertTrue(isSafeExternalLink("mailto:a@b.c"))
        assertTrue(isSafeExternalLink("tel:+90123"))
        assertFalse(isSafeExternalLink("javascript:alert(1)"))
        assertFalse(isSafeExternalLink("file:///sdcard/x"))
        assertFalse(isSafeExternalLink("intent://scan#Intent;end"))
        assertFalse(isSafeExternalLink("no-scheme"))
    }
}
