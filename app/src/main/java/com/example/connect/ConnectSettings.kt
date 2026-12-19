package com.example.connect

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.SecureRandom

private val Context.connectDataStore: DataStore<Preferences> by preferencesDataStore(name = "mykeep_connect")

/** Settings for the "Connected apps" features: automation, Markdown export, places and Wear OS. */
data class ConnectState(
    val automationEnabled: Boolean = false,
    val automationToken: String = "",
    val exportFolderUri: String? = null,
    val exportAutomatically: Boolean = true,
    val exportIncludeArchived: Boolean = true,
    val lastExportAt: Long = 0L,
    val lastExportSummary: String = "",
    val smartPlaceMatching: Boolean = true,
)

class ConnectSettings(private val dataStore: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.connectDataStore)

    private object Keys {
        val AUTOMATION_ENABLED = booleanPreferencesKey("automation_enabled")
        val AUTOMATION_TOKEN = stringPreferencesKey("automation_token")
        val EXPORT_URI = stringPreferencesKey("export_folder_uri")
        val EXPORT_AUTO = booleanPreferencesKey("export_auto")
        val EXPORT_ARCHIVED = booleanPreferencesKey("export_include_archived")
        val LAST_EXPORT_AT = longPreferencesKey("last_export_at")
        val LAST_EXPORT_SUMMARY = stringPreferencesKey("last_export_summary")
        val SMART_PLACES = booleanPreferencesKey("smart_place_matching")
    }

    val state: Flow<ConnectState> = dataStore.data.map { p ->
        ConnectState(
            automationEnabled = p[Keys.AUTOMATION_ENABLED] ?: false,
            automationToken = p[Keys.AUTOMATION_TOKEN].orEmpty(),
            exportFolderUri = p[Keys.EXPORT_URI],
            exportAutomatically = p[Keys.EXPORT_AUTO] ?: true,
            exportIncludeArchived = p[Keys.EXPORT_ARCHIVED] ?: true,
            lastExportAt = p[Keys.LAST_EXPORT_AT] ?: 0L,
            lastExportSummary = p[Keys.LAST_EXPORT_SUMMARY].orEmpty(),
            smartPlaceMatching = p[Keys.SMART_PLACES] ?: true,
        )
    }

    suspend fun current(): ConnectState = state.first()

    /** Turns automation on or off. Turning it on for the first time creates the secret token. */
    suspend fun setAutomationEnabled(enabled: Boolean) {
        dataStore.edit {
            it[Keys.AUTOMATION_ENABLED] = enabled
            if (enabled && it[Keys.AUTOMATION_TOKEN].isNullOrBlank()) it[Keys.AUTOMATION_TOKEN] = newToken()
        }
    }

    suspend fun regenerateAutomationToken(): String {
        val token = newToken()
        dataStore.edit { it[Keys.AUTOMATION_TOKEN] = token }
        return token
    }

    suspend fun setExportFolder(uri: String?) {
        dataStore.edit { if (uri == null) it.remove(Keys.EXPORT_URI) else it[Keys.EXPORT_URI] = uri }
    }

    suspend fun setExportAutomatically(enabled: Boolean) {
        dataStore.edit { it[Keys.EXPORT_AUTO] = enabled }
    }

    suspend fun setExportIncludeArchived(enabled: Boolean) {
        dataStore.edit { it[Keys.EXPORT_ARCHIVED] = enabled }
    }

    suspend fun recordExport(at: Long, summary: String) {
        dataStore.edit {
            it[Keys.LAST_EXPORT_AT] = at
            it[Keys.LAST_EXPORT_SUMMARY] = summary
        }
    }

    suspend fun setSmartPlaceMatching(enabled: Boolean) {
        dataStore.edit { it[Keys.SMART_PLACES] = enabled }
    }

    companion object {
        private const val TOKEN_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"

        /** 16 characters, no look-alike letters, no commas or colons (Home Assistant splits on them). */
        fun newToken(random: SecureRandom = SecureRandom()): String =
            (1..16).map { TOKEN_ALPHABET[random.nextInt(TOKEN_ALPHABET.length)] }.joinToString("")
    }
}
