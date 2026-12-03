package io.github.khazens.onlypdf.core.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/** A document the user opened before, with the place they stopped reading. */
@Entity(tableName = "recent_documents")
data class RecentDocument(
    @PrimaryKey val uri: String,
    val displayName: String,
    val pageCount: Int,
    /** Zero-based page the user was looking at. */
    val lastPage: Int = 0,
    /** Zoom factor where 1.0 means the page fits the screen width. */
    val zoom: Float = 1f,
    val lastOpenedAt: Long,
    /**
     * True when we hold a persistable permission for [uri]. Files shared from other
     * apps (WhatsApp, browsers) usually give only a temporary permission, so they
     * may not open again after the app restarts.
     */
    val canReopen: Boolean,
)
