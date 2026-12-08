package io.github.khazens.onlypdf.core.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BookmarkDao {

    @Query("SELECT * FROM bookmarks WHERE documentUri = :uri ORDER BY pageIndex")
    fun observe(uri: String): Flow<List<Bookmark>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(bookmark: Bookmark)

    @Query("DELETE FROM bookmarks WHERE documentUri = :uri AND pageIndex = :page")
    suspend fun delete(uri: String, page: Int): Int

    @Query("DELETE FROM bookmarks WHERE documentUri = :uri")
    suspend fun deleteAll(uri: String)

    /** Moves bookmarks of [from] to [to]; pages [to] already has stay as they are. */
    @Query("UPDATE OR IGNORE bookmarks SET documentUri = :to WHERE documentUri = :from")
    suspend fun move(from: String, to: String)
}
