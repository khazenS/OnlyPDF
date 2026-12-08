package io.github.khazens.onlypdf.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun TestScope.dataStore() = PreferenceDataStoreFactory.create(
        scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        produceFile = { File(tempFolder.root, "settings.preferences_pb") },
    )

    @Test
    fun defaultsWhenNothingStored() = runTest {
        assertEquals(Settings(), SettingsRepository(dataStore()).settings.first())
    }

    @Test
    fun changesAreStored() = runTest {
        val repo = SettingsRepository(dataStore())
        repo.setTheme(AppTheme.DARK)
        repo.setPageColorMode(PageColorMode.SEPIA)
        repo.setKeepScreenOn(true)
        repo.setTwoPageView(true)
        repo.setFingerDrawing(false)

        assertEquals(
            Settings(
                AppTheme.DARK,
                PageColorMode.SEPIA,
                keepScreenOn = true,
                twoPageView = true,
                fingerDrawing = false,
            ),
            repo.settings.first(),
        )
    }

    @Test
    fun unknownStoredValueFallsBackToDefault() = runTest {
        val store = dataStore()
        store.edit { it[stringPreferencesKey("theme")] = "NEON" }
        assertEquals(AppTheme.SYSTEM, SettingsRepository(store).settings.first().theme)
    }

    @Test
    fun firstStylusTurnsFingerDrawingOffOnlyOnce() = runTest {
        val repo = SettingsRepository(dataStore())
        assertTrue(repo.onStylusUsed())
        assertFalse(repo.settings.first().fingerDrawing)

        // The user turns it back on; later stylus use leaves it on.
        repo.setFingerDrawing(true)
        assertFalse(repo.onStylusUsed())
        assertFalse(repo.onStylusUsed())
        assertTrue(repo.settings.first().fingerDrawing)
        assertTrue(repo.settings.first().stylusSeen)
    }
}
