package io.github.khazens.onlypdf.core.data

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface RecentDocumentDao {

    @Query("SELECT * FROM recent_documents ORDER BY lastOpenedAt DESC")
    fun observeAll(): Flow<List<RecentDocument>>

    @Query("SELECT * FROM recent_documents WHERE uri = :uri")
    suspend fun get(uri: String): RecentDocument?

    @Upsert
    suspend fun upsert(document: RecentDocument)

    @Query("UPDATE recent_documents SET lastPage = :page, zoom = :zoom WHERE uri = :uri")
    suspend fun updatePosition(uri: String, page: Int, zoom: Float)

    @Query("DELETE FROM recent_documents WHERE uri = :uri")
    suspend fun delete(uri: String)

    /** Uris of the entries that fall outside the newest [keep] documents. */
    @Query("SELECT uri FROM recent_documents ORDER BY lastOpenedAt DESC LIMIT -1 OFFSET :keep")
    suspend fun urisBeyond(keep: Int): List<String>
}
