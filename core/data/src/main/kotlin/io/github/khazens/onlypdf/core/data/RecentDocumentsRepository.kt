package io.github.khazens.onlypdf.core.data

import java.io.File
import kotlinx.coroutines.flow.Flow

class RecentDocumentsRepository(
    private val dao: RecentDocumentDao,
    private val thumbnails: ThumbnailStore,
    private val bookmarks: BookmarkDao,
    private val maxEntries: Int = MAX_ENTRIES,
    /** Gives up the persisted access to a uri that is no longer listed (the platform limits how many we keep). */
    private val releasePermission: (String) -> Unit = {},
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
        // Bookmarks of dropped entries are kept: they come back if the file is opened again.
        dao.urisBeyond(maxEntries).forEach { forget(it) }
        return document
    }

    /**
     * Replaces the entry of [oldUri] with [newUri], keeping the reading position,
     * bookmarks and thumbnail. Used when notes of a read-only file went to a copy,
     * so opening the entry again shows the notes.
     */
    suspend fun replace(oldUri: String, newUri: String, displayName: String, pageCount: Int): RecentDocument {
        if (oldUri == newUri) return recordOpened(newUri, displayName, pageCount, canReopen = true)
        val old = dao.get(oldUri)
        val document = RecentDocument(
            uri = newUri,
            displayName = displayName,
            pageCount = pageCount,
            lastPage = old?.lastPage ?: 0,
            zoom = old?.zoom ?: 1f,
            lastOpenedAt = clock(),
            canReopen = true,
        )
        dao.upsert(document)
        bookmarks.move(oldUri, newUri)
        bookmarks.deleteAll(oldUri)
        thumbnails.move(oldUri, newUri)
        forget(oldUri)
        return document
    }

    suspend fun savePosition(uri: String, page: Int, zoom: Float) = dao.updatePosition(uri, page, zoom)

    /** Forgets a document: its entry, thumbnail, bookmarks and file permission. */
    suspend fun remove(uri: String) {
        forget(uri)
        bookmarks.deleteAll(uri)
    }

    fun thumbnailFile(uri: String): File = thumbnails.fileFor(uri)

    private suspend fun forget(uri: String) {
        dao.delete(uri)
        thumbnails.delete(uri)
        // The uri is the key, so no other entry can still need this permission.
        releasePermission(uri)
    }

    companion object {
        const val MAX_ENTRIES = 50
    }
}
