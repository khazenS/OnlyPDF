package io.github.khazens.onlypdf.core.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class BookmarksRepository(private val dao: BookmarkDao, private val clock: () -> Long = System::currentTimeMillis) {
    /** Bookmarked page indexes of a document, in page order. */
    fun pages(uri: String): Flow<List<Int>> = dao.observe(uri).map { list -> list.map { it.pageIndex } }

    /** Adds a bookmark for [page], or removes it if it already exists. */
    suspend fun toggle(uri: String, page: Int) {
        val removed = dao.delete(uri, page)
        if (removed == 0) dao.insert(Bookmark(uri, page, clock()))
    }

    suspend fun remove(uri: String, page: Int) {
        dao.delete(uri, page)
    }
}
