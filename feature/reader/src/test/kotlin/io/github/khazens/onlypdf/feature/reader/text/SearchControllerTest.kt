package io.github.khazens.onlypdf.feature.reader.text

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchControllerTest {

    private val source = FakeTextSource(
        listOf(
            listOf("apple", "pear"),
            listOf("plum"),
            listOf("apple", "apple pie"),
            listOf("fig"),
            listOf("Apple"),
        ),
    )

    private fun TestScope.controller() = SearchController(source, this)

    @Test
    fun findsAllHitsInPageOrder() = runTest {
        val search = controller()
        search.search("apple", fromPage = 0)
        advanceUntilIdle()

        val state = search.state.value
        assertEquals(listOf(0, 2, 2, 4), state.hits.map { it.pageIndex })
        assertEquals(0, state.current)
        assertFalse(state.searching)
    }

    @Test
    fun firstHitIsTheOneAtOrAfterReadingPosition() = runTest {
        val search = controller()
        search.search("apple", fromPage = 3)
        advanceUntilIdle()
        assertEquals(4, search.state.value.currentHit?.pageIndex)
    }

    @Test
    fun wrapsToFirstHitWhenNothingFollowsReadingPosition() = runTest {
        val search = controller()
        search.search("pear", fromPage = 3)
        advanceUntilIdle()
        assertEquals(0, search.state.value.currentHit?.pageIndex)
    }

    @Test
    fun nextAndPreviousWrapAround() = runTest {
        val search = controller()
        search.search("apple", fromPage = 0)
        advanceUntilIdle()

        search.previous()
        assertEquals(3, search.state.value.current)
        search.next()
        search.next()
        assertEquals(1, search.state.value.current)
    }

    @Test
    fun nextWithoutHitsDoesNothing() = runTest {
        val search = controller()
        search.search("banana", fromPage = 0)
        advanceUntilIdle()
        search.next()
        assertEquals(-1, search.state.value.current)
        assertNull(search.state.value.currentHit)
    }

    @Test
    fun typingQuicklyOnlySearchesTheLastQuery() = runTest {
        val search = controller()
        search.search("a", fromPage = 0)
        search.search("ap", fromPage = 0)
        search.search("apple pie", fromPage = 0)
        advanceUntilIdle()

        assertEquals(1, search.state.value.hits.size)
        // Each page searched once: the earlier queries were cancelled while waiting.
        assertEquals(source.pageCount, source.searchedPages.size)
    }

    @Test
    fun blankQueryClearsResults() = runTest {
        val search = controller()
        search.search("apple", fromPage = 0)
        advanceUntilIdle()
        search.search("  ", fromPage = 0)
        advanceUntilIdle()
        assertTrue(search.state.value.hits.isEmpty())
        assertFalse(search.state.value.searching)
    }

    @Test
    fun hitsAreCapped() = runTest {
        val many = FakeTextSource(List(50) { List(100) { "x" } })
        val search = SearchController(many, this)
        search.search("x", fromPage = 0)
        advanceUntilIdle()
        assertEquals(SearchController.MAX_HITS, search.state.value.hits.size)
        assertTrue(many.searchedPages.size < 50)
    }
}
