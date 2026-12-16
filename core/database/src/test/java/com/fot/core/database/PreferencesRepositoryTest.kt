package com.fot.core.database

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.fot.core.database.preferences.DataStorePreferencesRepository
import com.fot.core.database.preferences.UserPreferences
import com.fot.core.database.preferences.WorkspaceLayoutPreference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PreferencesRepositoryTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
    }

    private fun repositoryFor(file: File): Pair<DataStorePreferencesRepository, CoroutineScope> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scopes.add(scope)
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        return DataStorePreferencesRepository(dataStore) to scope
    }

    @Test
    fun defaults_are_safe_dark_theme_and_auto_layout() = runBlocking {
        val (repository, _) = repositoryFor(File(tempFolder.root, "defaults.preferences_pb"))
        val prefs = repository.preferences.first()
        assertEquals(UserPreferences.APPEARANCE_DEFAULT, prefs.appearance)
        assertFalse(prefs.reduceMotion)
        assertEquals(WorkspaceLayoutPreference.AUTO, prefs.workspaceLayout)
        assertEquals("EURUSD", prefs.defaultInstrumentId)
        assertEquals("1H", prefs.defaultTimeframe)
    }

    @Test
    fun updates_persist_and_round_trip() = runBlocking {
        val file = File(tempFolder.root, "updates.preferences_pb")
        val (repository, _) = repositoryFor(file)
        repository.setAppearance(UserPreferences.APPEARANCE_HIGH_CONTRAST)
        repository.setReduceMotion(true)
        repository.setWorkspaceLayout(WorkspaceLayoutPreference.EXPANDED)
        repository.setDefaultInstrument("XAUUSD")
        repository.setDefaultTimeframe("4H")

        val prefs = repository.preferences.first()
        assertEquals("HIGH_CONTRAST", prefs.appearance)
        assertTrue(prefs.reduceMotion)
        assertEquals(WorkspaceLayoutPreference.EXPANDED, prefs.workspaceLayout)
        assertEquals("XAUUSD", prefs.defaultInstrumentId)
        assertEquals("4H", prefs.defaultTimeframe)
        assertTrue("DataStore file should exist on disk", file.exists() && file.length() > 0)

        // Non-secret file content: verify no obvious secret material is ever written.
        val raw = file.readBytes().toString(Charsets.ISO_8859_1)
        listOf("password", "api_key", "Bearer ", "PRIVATE KEY", "device_token").forEach { marker ->
            assertFalse("Preferences must not contain $marker", raw.contains(marker, ignoreCase = true))
        }
    }

    @Test
    fun invalid_values_are_whitelisted_to_defaults_and_reset_restores_defaults() = runBlocking {
        val (repository, _) = repositoryFor(File(tempFolder.root, "whitelist.preferences_pb"))
        repository.setAppearance("LIGHT")
        repository.setDefaultInstrument("DOGEUSDT")
        repository.setDefaultTimeframe("M1")
        repository.setWorkspaceLayout(WorkspaceLayoutPreference.COMPACT)
        var prefs = repository.preferences.first()
        assertEquals("OBSIDIAN_DARK", prefs.appearance)
        assertEquals("EURUSD", prefs.defaultInstrumentId)
        assertEquals("1H", prefs.defaultTimeframe)
        assertEquals(WorkspaceLayoutPreference.COMPACT, prefs.workspaceLayout)

        repository.setAppearance("HIGH_CONTRAST")
        repository.setReduceMotion(true)
        repository.resetToDefaults()
        prefs = repository.preferences.first()
        assertEquals(UserPreferences(), prefs)
    }

    @Test
    fun corrupt_preferences_file_falls_back_to_defaults_instead_of_crashing() = runBlocking {
        val file = File(tempFolder.root, "corrupt.preferences_pb")
        file.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16))
        val (repository, _) = repositoryFor(file)
        val prefs = repository.preferences.first()
        assertEquals(UserPreferences(), prefs)
    }

    @Test
    fun workspace_layout_preference_parses_unknown_values_as_auto() {
        assertEquals(WorkspaceLayoutPreference.AUTO, WorkspaceLayoutPreference.fromStorage(null))
        assertEquals(WorkspaceLayoutPreference.AUTO, WorkspaceLayoutPreference.fromStorage("WEIRD"))
        assertEquals(WorkspaceLayoutPreference.COMPACT, WorkspaceLayoutPreference.fromStorage("COMPACT"))
        assertEquals(WorkspaceLayoutPreference.EXPANDED, WorkspaceLayoutPreference.fromStorage("EXPANDED"))
    }
}
