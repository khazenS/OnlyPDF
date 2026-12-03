package io.github.khazens.onlypdf.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.khazens.onlypdf.core.data.AppTheme
import io.github.khazens.onlypdf.core.data.RecentDocument
import io.github.khazens.onlypdf.core.data.RecentDocumentsRepository
import io.github.khazens.onlypdf.core.data.Settings
import io.github.khazens.onlypdf.core.data.SettingsRepository
import java.io.File
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LibraryViewModel(
    private val recents: RecentDocumentsRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    /** Null until the list has loaded, so the empty state does not flash. */
    val recentDocuments: StateFlow<List<RecentDocument>?> =
        recents.recentDocuments.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val settings: StateFlow<Settings> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())

    fun thumbnailFile(document: RecentDocument): File = recents.thumbnailFile(document.uri)

    fun remove(document: RecentDocument) {
        viewModelScope.launch { recents.remove(document.uri) }
    }

    fun setTheme(theme: AppTheme) {
        viewModelScope.launch { settingsRepository.setTheme(theme) }
    }
}
