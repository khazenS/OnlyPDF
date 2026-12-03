package io.github.khazens.onlypdf.core.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BookmarksTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var database: AppDatabase
    private lateinit var bookmarks: BookmarksRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        bookmarks = BookmarksRepository(database.bookmarkDao())
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun toggleAddsThenRemoves() = runTest {
        bookmarks.toggle("content://a", 4)
        assertEquals(listOf(4), bookmarks.pages("content://a").first())

        bookmarks.toggle("content://a", 4)
        assertTrue(bookmarks.pages("content://a").first().isEmpty())
    }

    @Test
    fun bookmarksAreSortedByPageAndKeptPerDocument() = runTest {
        bookmarks.toggle("content://a", 9)
        bookmarks.toggle("content://a", 2)
        bookmarks.toggle("content://b", 5)

        assertEquals(listOf(2, 9), bookmarks.pages("content://a").first())
        assertEquals(listOf(5), bookmarks.pages("content://b").first())
    }

    @Test
    fun forgettingDocumentDeletesItsBookmarks() = runTest {
        val recents = RecentDocumentsRepository(
            database.recentDocumentDao(),
            ThumbnailStore(tempFolder.newFolder()),
            database.bookmarkDao(),
        )
        recents.recordOpened("content://a", "a.pdf", 10, canReopen = true)
        bookmarks.toggle("content://a", 3)
        bookmarks.toggle("content://b", 3)

        recents.remove("content://a")

        assertTrue(bookmarks.pages("content://a").first().isEmpty())
        assertEquals(listOf(3), bookmarks.pages("content://b").first())
    }

    @Test
    fun removingMissingBookmarkIsHarmless() = runTest {
        bookmarks.remove("content://a", 1)
        assertTrue(bookmarks.pages("content://a").first().isEmpty())
    }
}

/** Users who installed version 1 of the database must keep their recent files. */
@RunWith(RobolectricTestRunner::class)
class DatabaseMigrationTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "migration-test.db"

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    @Test
    fun upgradeFromVersion1KeepsRecentFiles() = runTest {
        createVersion1Database(context.getDatabasePath(name))

        val database = Room.databaseBuilder(context, AppDatabase::class.java, name).allowMainThreadQueries().build()
        val recent = database.recentDocumentDao().get("content://old")
        BookmarksRepository(database.bookmarkDao()).toggle("content://old", 7)
        val pages = BookmarksRepository(database.bookmarkDao()).pages("content://old").first()
        database.close()

        assertEquals("old.pdf", recent?.displayName)
        assertEquals(5, recent?.lastPage)
        assertEquals(listOf(7), pages)
    }

    /** Builds the exact version 1 schema from the exported schema file. */
    private fun createVersion1Database(file: File) {
        val schema = File("schemas/io.github.khazens.onlypdf.core.data.AppDatabase/1.json").readText()
        val createTable = Regex("\"createSql\": \"(CREATE TABLE[^\"]+)\"").find(schema)!!.groupValues[1]
            .replace("\${TABLE_NAME}", "recent_documents")
        val identityHash = Regex("\"identityHash\": \"([0-9a-f]+)\"").find(schema)!!.groupValues[1]
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(createTable.replace("\\\"", "\""))
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            db.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '$identityHash')")
            db.execSQL(
                "INSERT INTO recent_documents (uri, displayName, pageCount, lastPage, zoom, lastOpenedAt, canReopen) " +
                    "VALUES ('content://old', 'old.pdf', 10, 5, 1.0, 1, 1)",
            )
            db.version = 1
        }
    }
}
