package io.github.khazens.onlypdf.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class SettingsRepository(private val dataStore: DataStore<Preferences>) {

    val settings: Flow<Settings> = dataStore.data.map { prefs ->
        Settings(
            theme = enumOrDefault(prefs[THEME], AppTheme.SYSTEM),
            pageColorMode = enumOrDefault(prefs[PAGE_COLOR_MODE], PageColorMode.NORMAL),
            keepScreenOn = prefs[KEEP_SCREEN_ON] ?: false,
            twoPageView = prefs[TWO_PAGE_VIEW] ?: false,
            fingerDrawing = prefs[FINGER_DRAWING] ?: true,
            stylusSeen = prefs[STYLUS_SEEN] ?: false,
        )
    }

    suspend fun setTheme(theme: AppTheme) {
        dataStore.edit { it[THEME] = theme.name }
    }

    suspend fun setPageColorMode(mode: PageColorMode) {
        dataStore.edit { it[PAGE_COLOR_MODE] = mode.name }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        dataStore.edit { it[KEEP_SCREEN_ON] = enabled }
    }

    suspend fun setTwoPageView(enabled: Boolean) {
        dataStore.edit { it[TWO_PAGE_VIEW] = enabled }
    }

    suspend fun setFingerDrawing(enabled: Boolean) {
        dataStore.edit { it[FINGER_DRAWING] = enabled }
    }

    /**
     * Turns finger drawing off the first time a stylus is ever used (palm
     * rejection). Returns true only when that happened now, so the user is told once.
     */
    suspend fun onStylusUsed(): Boolean {
        var turnedOff = false
        dataStore.edit {
            if (it[STYLUS_SEEN] != true) {
                it[STYLUS_SEEN] = true
                turnedOff = it[FINGER_DRAWING] ?: true
                it[FINGER_DRAWING] = false
            }
        }
        return turnedOff
    }

    private companion object {
        val THEME = stringPreferencesKey("theme")
        val PAGE_COLOR_MODE = stringPreferencesKey("page_color_mode")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val TWO_PAGE_VIEW = booleanPreferencesKey("two_page_view")
        val FINGER_DRAWING = booleanPreferencesKey("finger_drawing")
        val STYLUS_SEEN = booleanPreferencesKey("stylus_seen")

        /** Falls back to [default] when a stored value is unknown (e.g. after a downgrade). */
        inline fun <reified T : Enum<T>> enumOrDefault(name: String?, default: T): T =
            enumValues<T>().firstOrNull { it.name == name } ?: default
    }
}
