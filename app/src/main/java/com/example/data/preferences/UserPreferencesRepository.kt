package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.MessageDigest
import java.security.SecureRandom

private val Context.myKeepDataStore: DataStore<Preferences> by preferencesDataStore(name = "mykeep_prefs")

data class UserPreferences(
    val themeMode: String = "SYSTEM",
    val isGridLayout: Boolean = true,
    val hasVaultPin: Boolean = false,
    val biometricEnabled: Boolean = false,
    val driveAccountEmail: String? = null,
    val driveLastSyncedAt: Long = 0L,
    val autoSyncCalendar: Boolean = true,
    val autoSyncTasks: Boolean = true,
    val lockCheckboxesInReadMode: Boolean = false,
    /** Archive notes not opened for this many months; 0 turns auto-archive off. */
    val autoArchiveMonths: Int = 0,
    val autoArchiveLastRunAt: Long = 0L,
    /** Ticking a checklist item moves it below the open items. */
    val moveCheckedToBottom: Boolean = true,
)

class UserPreferencesRepository(private val dataStore: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.myKeepDataStore)

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val IS_GRID_LAYOUT = booleanPreferencesKey("is_grid_layout")
        val PIN_HASH = stringPreferencesKey("vault_pin_hash")
        val PIN_SALT = stringPreferencesKey("vault_pin_salt")
        val BIOMETRIC_ENABLED = booleanPreferencesKey("biometric_enabled")
        val DRIVE_EMAIL = stringPreferencesKey("drive_account_email")
        val DRIVE_LAST_SYNCED = longPreferencesKey("drive_last_synced_at")
        val AUTO_SYNC_CALENDAR = booleanPreferencesKey("auto_sync_calendar")
        val AUTO_SYNC_TASKS = booleanPreferencesKey("auto_sync_tasks")
        val LOCK_CHECKBOXES_READ = booleanPreferencesKey("lock_checkboxes_read")
        val AUTO_ARCHIVE_MONTHS = intPreferencesKey("auto_archive_months")
        val AUTO_ARCHIVE_LAST_RUN = longPreferencesKey("auto_archive_last_run")
        val MOVE_CHECKED_TO_BOTTOM = booleanPreferencesKey("move_checked_to_bottom")
    }

    val preferencesFlow: Flow<UserPreferences> = dataStore.data.map { prefs ->
        UserPreferences(
            themeMode = prefs[Keys.THEME_MODE] ?: "SYSTEM",
            isGridLayout = prefs[Keys.IS_GRID_LAYOUT] ?: true,
            hasVaultPin = !prefs[Keys.PIN_HASH].isNullOrBlank(),
            biometricEnabled = prefs[Keys.BIOMETRIC_ENABLED] ?: false,
            driveAccountEmail = prefs[Keys.DRIVE_EMAIL],
            driveLastSyncedAt = prefs[Keys.DRIVE_LAST_SYNCED] ?: 0L,
            autoSyncCalendar = prefs[Keys.AUTO_SYNC_CALENDAR] ?: true,
            autoSyncTasks = prefs[Keys.AUTO_SYNC_TASKS] ?: true,
            lockCheckboxesInReadMode = prefs[Keys.LOCK_CHECKBOXES_READ] ?: false,
            autoArchiveMonths = prefs[Keys.AUTO_ARCHIVE_MONTHS] ?: 0,
            autoArchiveLastRunAt = prefs[Keys.AUTO_ARCHIVE_LAST_RUN] ?: 0L,
            moveCheckedToBottom = prefs[Keys.MOVE_CHECKED_TO_BOTTOM] ?: true,
        )
    }

    suspend fun setThemeMode(mode: String) {
        dataStore.edit { it[Keys.THEME_MODE] = mode }
    }

    suspend fun setGridLayout(isGrid: Boolean) {
        dataStore.edit { it[Keys.IS_GRID_LAYOUT] = isGrid }
    }

    suspend fun setLockCheckboxesInReadMode(locked: Boolean) {
        dataStore.edit { it[Keys.LOCK_CHECKBOXES_READ] = locked }
    }

    suspend fun setAutoArchiveMonths(months: Int) {
        dataStore.edit { it[Keys.AUTO_ARCHIVE_MONTHS] = months.coerceAtLeast(0) }
    }

    suspend fun setAutoArchiveLastRunAt(millis: Long) {
        dataStore.edit { it[Keys.AUTO_ARCHIVE_LAST_RUN] = millis }
    }

    suspend fun setMoveCheckedToBottom(enabled: Boolean) {
        dataStore.edit { it[Keys.MOVE_CHECKED_TO_BOTTOM] = enabled }
    }

    suspend fun setAutoSyncCalendar(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_SYNC_CALENDAR] = enabled }
    }

    suspend fun setAutoSyncTasks(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_SYNC_TASKS] = enabled }
    }

    suspend fun setBiometricEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.BIOMETRIC_ENABLED] = enabled }
    }

    suspend fun updateDriveAccount(email: String?, lastSyncedAt: Long? = null) {
        dataStore.edit { prefs ->
            if (email == null) {
                prefs.remove(Keys.DRIVE_EMAIL)
            } else {
                prefs[Keys.DRIVE_EMAIL] = email
            }
            if (lastSyncedAt != null) {
                prefs[Keys.DRIVE_LAST_SYNCED] = lastSyncedAt
            }
        }
    }

    suspend fun setVaultPin(pin: String) {
        val saltBytes = ByteArray(16).apply { SecureRandom().nextBytes(this) }
        val saltHex = saltBytes.joinToString("") { "%02x".format(it) }
        val hashHex = sha256("$saltHex:$pin")
        dataStore.edit {
            it[Keys.PIN_SALT] = saltHex
            it[Keys.PIN_HASH] = hashHex
        }
    }

    suspend fun verifyVaultPin(pin: String): Boolean {
        val prefs = dataStore.data.first()
        val salt = prefs[Keys.PIN_SALT] ?: return false
        val storedHash = prefs[Keys.PIN_HASH] ?: return false
        return sha256("$salt:$pin") == storedHash
    }

    suspend fun clearVaultPin() {
        dataStore.edit {
            it.remove(Keys.PIN_SALT)
            it.remove(Keys.PIN_HASH)
            it[Keys.BIOMETRIC_ENABLED] = false
        }
    }

    companion object {
        fun sha256(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
