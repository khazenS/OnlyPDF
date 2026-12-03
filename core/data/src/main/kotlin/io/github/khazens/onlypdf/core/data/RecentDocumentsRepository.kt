package io.github.khazens.onlypdf.core.data

import java.io.File
import kotlinx.coroutines.flow.Flow

class RecentDocumentsRepository(
    private val dao: RecentDocumentDao,
    private val thumbnails: ThumbnailStore,
    private val bookmarks: BookmarkDao,
    private val maxEntries: Int = MAX_ENTRIES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val recentDocuments: Flow<List<RecentDocument>> = dao.observeAll()

    suspend fun get(uri: String): RecentDocument? = dao.get(uri)

    /**
     * Records that [uri] was opened. Keeps the saved reading position when the
     * document is already known, and drops the oldest entries beyond the limit.
     */
    suspend fun recordOpened(uri: String, displayName: String, pageCount: Int, canReopen: Boolean): RecentDocument {
        val existing = dao.get(uri)
        val lastPage = existing?.lastPage?.coerceIn(0, maxOf(0, pageCount - 1)) ?: 0
        val document = RecentDocument(
            uri = uri,
            displayName = displayName,
            pageCount = pageCount,
            lastPage = lastPage,
            zoom = existing?.zoom ?: 1f,
            lastOpenedAt = clock(),
            // Never lose a permission we already had because of a later temporary open.
            canReopen = canReopen || existing?.canReopen == true,
        )
        dao.upsert(document)
        dao.urisBeyond(maxEntries).forEach { remove(it) }
        return document
    }

    suspend fun savePosition(uri: String, page: Int, zoom: Float) = dao.updatePosition(uri, page, zoom)

    /** Forgets a document: its entry, thumbnail and bookmarks. */
    suspend fun remove(uri: String) {
        dao.delete(uri)
        thumbnails.delete(uri)
        bookmarks.deleteAll(uri)
    }

    fun thumbnailFile(uri: String): File = thumbnails.fileFor(uri)

    companion object {
        const val MAX_ENTRIES = 50
    }
}
