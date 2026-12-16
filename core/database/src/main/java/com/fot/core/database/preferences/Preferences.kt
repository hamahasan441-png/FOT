package com.fot.core.database.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/** Workspace layout override. AUTO follows window size classes; D13-13 device priority stays UNDECIDED. */
enum class WorkspaceLayoutPreference(val label: String) {
    AUTO("Auto"),
    COMPACT("Phone"),
    EXPANDED("Wide");

    companion object {
        fun fromStorage(value: String?): WorkspaceLayoutPreference = entries.firstOrNull { it.name == value } ?: AUTO
    }
}

/**
 * Non-secret application preferences. Credentials, API keys, tokens, broker secrets and
 * Keystore ciphertext must never be added to this model or to DataStore.
 */
data class UserPreferences(
    val appearance: String = APPEARANCE_DEFAULT,
    val reduceMotion: Boolean = false,
    val workspaceLayout: WorkspaceLayoutPreference = WorkspaceLayoutPreference.AUTO,
    val defaultInstrumentId: String = "EURUSD",
    val defaultTimeframe: String = "1H",
) {
    companion object {
        const val APPEARANCE_DEFAULT = "OBSIDIAN_DARK"
        const val APPEARANCE_HIGH_CONTRAST = "HIGH_CONTRAST"
        val ALLOWED_APPEARANCES = setOf(APPEARANCE_DEFAULT, APPEARANCE_HIGH_CONTRAST)
        val ALLOWED_INSTRUMENTS = setOf("EURUSD", "XAUUSD", "NAS100", "BTCUSD")
        val ALLOWED_TIMEFRAMES = setOf("5m", "15m", "30m", "1H", "4H", "1D")

        fun normalizeAppearance(value: String): String = if (value in ALLOWED_APPEARANCES) value else APPEARANCE_DEFAULT
        fun normalizeInstrument(value: String): String = if (value in ALLOWED_INSTRUMENTS) value else "EURUSD"
        fun normalizeTimeframe(value: String): String = if (value in ALLOWED_TIMEFRAMES) value else "1H"
    }
}

object PreferencesKeys {
    val APPEARANCE = stringPreferencesKey("appearance")
    val REDUCE_MOTION = booleanPreferencesKey("reduce_motion")
    val WORKSPACE_LAYOUT = stringPreferencesKey("workspace_layout")
    val DEFAULT_INSTRUMENT = stringPreferencesKey("default_instrument")
    val DEFAULT_TIMEFRAME = stringPreferencesKey("default_timeframe")
}

interface PreferencesRepository {
    val preferences: Flow<UserPreferences>
    suspend fun setAppearance(value: String)
    suspend fun setReduceMotion(value: Boolean)
    suspend fun setWorkspaceLayout(value: WorkspaceLayoutPreference)
    suspend fun setDefaultInstrument(instrumentId: String)
    suspend fun setDefaultTimeframe(timeframe: String)
    suspend fun resetToDefaults()
}

/** DataStore-backed implementation. Whitelists values; unknown or corrupt content falls back to safe defaults. */
class DataStorePreferencesRepository(private val dataStore: DataStore<Preferences>) : PreferencesRepository {
    override val preferences: Flow<UserPreferences> = dataStore.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map { prefs ->
            UserPreferences(
                appearance = UserPreferences.normalizeAppearance(prefs[PreferencesKeys.APPEARANCE] ?: UserPreferences.APPEARANCE_DEFAULT),
                reduceMotion = prefs[PreferencesKeys.REDUCE_MOTION] ?: false,
                workspaceLayout = WorkspaceLayoutPreference.fromStorage(prefs[PreferencesKeys.WORKSPACE_LAYOUT]),
                defaultInstrumentId = UserPreferences.normalizeInstrument(prefs[PreferencesKeys.DEFAULT_INSTRUMENT] ?: "EURUSD"),
                defaultTimeframe = UserPreferences.normalizeTimeframe(prefs[PreferencesKeys.DEFAULT_TIMEFRAME] ?: "1H"),
            )
        }

    override suspend fun setAppearance(value: String) {
        val safe = UserPreferences.normalizeAppearance(value)
        dataStore.edit { it[PreferencesKeys.APPEARANCE] = safe }
    }

    override suspend fun setReduceMotion(value: Boolean) {
        dataStore.edit { it[PreferencesKeys.REDUCE_MOTION] = value }
    }

    override suspend fun setWorkspaceLayout(value: WorkspaceLayoutPreference) {
        dataStore.edit { it[PreferencesKeys.WORKSPACE_LAYOUT] = value.name }
    }

    override suspend fun setDefaultInstrument(instrumentId: String) {
        val safe = UserPreferences.normalizeInstrument(instrumentId)
        dataStore.edit { it[PreferencesKeys.DEFAULT_INSTRUMENT] = safe }
    }

    override suspend fun setDefaultTimeframe(timeframe: String) {
        val safe = UserPreferences.normalizeTimeframe(timeframe)
        dataStore.edit { it[PreferencesKeys.DEFAULT_TIMEFRAME] = safe }
    }

    override suspend fun resetToDefaults() {
        dataStore.edit { it.clear() }
    }
}

private val Context.fotPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(name = "fot_prefs")

/** Single process-wide non-secret DataStore. File is excluded from backup by the app backup rules. */
fun Context.fotPreferences(): DataStore<Preferences> = applicationContext.fotPreferencesDataStore
