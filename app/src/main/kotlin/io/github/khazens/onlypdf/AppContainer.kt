package io.github.khazens.onlypdf

import android.content.Context
import androidx.core.net.toUri
import androidx.datastore.preferences.preferencesDataStore
import io.github.khazens.onlypdf.core.data.AppDatabase
import io.github.khazens.onlypdf.core.data.BookmarksRepository
import io.github.khazens.onlypdf.core.data.RecentDocumentsRepository
import io.github.khazens.onlypdf.core.data.SettingsRepository
import io.github.khazens.onlypdf.core.data.ThumbnailStore
import io.github.khazens.onlypdf.feature.reader.AndroidDocumentSource
import io.github.khazens.onlypdf.feature.reader.DocumentSource
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private val Context.settingsDataStore by preferencesDataStore(name = "settings")

/** Creates the app's shared objects once. This is our whole dependency injection. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    private val database by lazy { AppDatabase.create(appContext) }
    private val thumbnails = ThumbnailStore(File(appContext.filesDir, "thumbnails"))

    val recentDocuments by lazy {
        RecentDocumentsRepository(
            database.recentDocumentDao(),
            thumbnails,
            database.bookmarkDao(),
            releasePermission = { appContext.contentResolver.releasePersistedPermission(it.toUri()) },
        )
    }
    val bookmarks by lazy { BookmarksRepository(database.bookmarkDao()) }
    val settings by lazy { SettingsRepository(appContext.settingsDataStore) }
    private val androidDocumentSource by lazy { AndroidDocumentSource(appContext, thumbnails) }
    val documentSource: DocumentSource get() = androidDocumentSource

    /** For work that must finish even when a screen closes, like saving notes. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Repairs saves an earlier run was killed in and deletes old temporary files. */
    fun startUp() {
        appScope.launch { androidDocumentSource.startUp() }
    }
}
