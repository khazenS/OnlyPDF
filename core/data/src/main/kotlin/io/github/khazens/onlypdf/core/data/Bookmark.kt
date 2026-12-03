package io.github.khazens.onlypdf.core.data

import androidx.room.Entity

/** A page the user marked in a document. */
@Entity(tableName = "bookmarks", primaryKeys = ["documentUri", "pageIndex"])
data class Bookmark(
    val documentUri: String,
    /** Zero-based page index. */
    val pageIndex: Int,
    val createdAt: Long,
)
