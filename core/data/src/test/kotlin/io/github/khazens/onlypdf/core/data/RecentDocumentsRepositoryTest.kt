package io.github.khazens.onlypdf.core.data

import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RecentDocumentsRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: AppDatabase
    private lateinit var thumbnails: ThumbnailStore
    private var now = 1_000L
    private val released = mutableListOf<String>()

    private fun repository(maxEntries: Int = 50) = RecentDocumentsRepository(
        database.recentDocumentDao(),
        thumbnails,
        database.bookmarkDao(),
        maxEntries,
        releasePermission = { released += it },
    ) { now }

    private val bookmarks get() = BookmarksRepository(database.bookmarkDao())

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        thumbnails = ThumbnailStore(File(tempFolder.root, "thumbs"))
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun newestDocumentComesFirst() = runTest {
        val repo = repository()
        repo.recordOpened("content://a", "a.pdf", 3, canReopen = true)
        now += 10
        repo.recordOpened("content://b", "b.pdf", 3, canReopen = true)

        assertEquals(listOf("content://b", "content://a"), repo.recentDocuments.first().map { it.uri })
    }

    @Test
    fun reopeningKeepsReadingPosition() = runTest {
        val repo = repository()
        repo.recordOpened("content://a", "a.pdf", 10, canReopen = true)
        repo.savePosition("content://a", page = 7, zoom = 2.5f)

        val reopened = repo.recordOpened("content://a", "a.pdf", 10, canReopen = true)

        assertEquals(7, reopened.lastPage)
        assertEquals(2.5f, reopened.zoom)
    }

    @Test
    fun savedPageIsClampedWhenDocumentGotShorter() = runTest {
        // The file at the same uri may be replaced by a shorter version.
        val repo = repository()
        repo.recordOpened("content://a", "a.pdf", 10, canReopen = true)
        repo.savePosition("content://a", page = 9, zoom = 1f)

        val reopened = repo.recordOpened("content://a", "a.pdf", 4, canReopen = true)

        assertEquals(3, reopened.lastPage)
    }

    @Test
    fun temporaryOpenDoesNotLoseExistingPermission() = runTest {
        val repo = repository()
        repo.recordOpened("content://a", "a.pdf", 3, canReopen = true)

        val reopened = repo.recordOpened("content://a", "a.pdf", 3, canReopen = false)

        assertTrue(reopened.canReopen)
    }

    @Test
    fun sharedFileWithoutPermissionIsMarkedNotReopenable() = runTest {
        val repo = repository()
        val doc = repo.recordOpened("content://whatsapp/x", "x.pdf", 3, canReopen = false)
        assertFalse(doc.canReopen)
    }

    @Test
    fun oldestEntriesAreDroppedBeyondLimitTogetherWithThumbnails() = runTest {
        val repo = repository(maxEntries = 2)
        repo.recordOpened("content://old", "old.pdf", 1, canReopen = true)
        thumbnails.save("content://old", Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888))
        assertTrue(thumbnails.fileFor("content://old").exists())
        now += 1
        repo.recordOpened("content://mid", "mid.pdf", 1, canReopen = true)
        now += 1
        repo.recordOpened("content://new", "new.pdf", 1, canReopen = true)

        assertEquals(listOf("content://new", "content://mid"), repo.recentDocuments.first().map { it.uri })
        assertFalse(thumbnails.fileFor("content://old").exists())
    }

    @Test
    fun removeDeletesEntry() = runTest {
        val repo = repository()
        repo.recordOpened("content://a", "a.pdf", 1, canReopen = true)
        repo.remove("content://a")
        assertNull(repo.get("content://a"))
    }

    @Test
    fun savingPositionOfUnknownDocumentDoesNothing() = runTest {
        val repo = repository()
        repo.savePosition("content://missing", 3, 1f)
        assertTrue(repo.recentDocuments.first().isEmpty())
    }

    @Test
    fun droppingOldEntriesKeepsBookmarksButReleasesPermission() = runTest {
        val repo = repository(maxEntries = 1)
        repo.recordOpened("content://old", "old.pdf", 10, canReopen = true)
        bookmarks.toggle("content://old", 4)
        now += 1

        repo.recordOpened("content://new", "new.pdf", 10, canReopen = true)

        assertNull(repo.get("content://old"))
        assertEquals(listOf("content://old"), released)
        // Opening the file again later brings its bookmarks back.
        assertEquals(listOf(4), bookmarks.pages("content://old").first())
    }

    @Test
    fun removeDeletesBookmarksAndReleasesPermission() = runTest {
        val repo = repository()
        repo.recordOpened("content://a", "a.pdf", 10, canReopen = true)
        bookmarks.toggle("content://a", 2)

        repo.remove("content://a")

        assertTrue(bookmarks.pages("content://a").first().isEmpty())
        assertEquals(listOf("content://a"), released)
    }

    @Test
    fun replaceMovesEntryToCopyWithPositionBookmarksAndThumbnail() = runTest {
        val repo = repository()
        repo.recordOpened("content://whatsapp/x", "x.pdf", 10, canReopen = false)
        repo.savePosition("content://whatsapp/x", page = 6, zoom = 1.5f)
        bookmarks.toggle("content://whatsapp/x", 3)
        thumbnails.save("content://whatsapp/x", Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888))
        now += 1

        val copy = repo.replace("content://whatsapp/x", "content://media/copy", "x.pdf", 10)

        assertEquals(listOf("content://media/copy"), repo.recentDocuments.first().map { it.uri })
        assertEquals(6, copy.lastPage)
        assertEquals(1.5f, copy.zoom)
        assertTrue(copy.canReopen)
        assertEquals(listOf(3), bookmarks.pages("content://media/copy").first())
        assertTrue(bookmarks.pages("content://whatsapp/x").first().isEmpty())
        assertTrue(thumbnails.fileFor("content://media/copy").exists())
        assertFalse(thumbnails.fileFor("content://whatsapp/x").exists())
        assertEquals(listOf("content://whatsapp/x"), released)
    }

    @Test
    fun replaceKeepsBookmarksTheCopyAlreadyHad() = runTest {
        val repo = repository()
        repo.recordOpened("content://a", "a.pdf", 10, canReopen = false)
        bookmarks.toggle("content://a", 1)
        bookmarks.toggle("content://a", 2)
        bookmarks.toggle("content://copy", 2)

        repo.replace("content://a", "content://copy", "a.pdf", 10)

        assertEquals(listOf(1, 2), bookmarks.pages("content://copy").first())
    }
}
