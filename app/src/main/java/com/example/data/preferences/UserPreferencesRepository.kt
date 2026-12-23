package com.example.data.preferences

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.datastore.preferences.core.intPreferencesKey
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.MessageDigest
import com.example.data.vault.DeviceKeyWrapper
import com.example.data.vault.Kdf
import com.example.data.vault.VaultCrypto
import com.example.data.vault.VaultRecovery
import java.security.SecureRandom
import javax.crypto.SecretKey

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
    val clipboardCatcherEnabled: Boolean = true,
    val linkPreviewsEnabled: Boolean = true,
    val grabImageTextOnShare: Boolean = true,
    /** The user has signed in with Google or chosen to use MyKeep without an account. */
    val signInPromptDone: Boolean = false,
    /** Searches saved from the filter bar; kept on this device only. */
    val savedSearches: List<com.example.domain.SavedSearch> = emptyList(),
    /** The keyboard underlines misspelt words and suggests corrections. */
    val spellCheck: Boolean = true,
    /** Start each sentence with a capital letter. */
    val autoCapitalize: Boolean = true,
    /** Cards show only titles (for use in public). */
    val hidePreviews: Boolean = false,
    /** Lock the vault and open sensitive notes after this many minutes idle or in the background; 0 = never. */
    val autoLockMinutes: Int = 5,
    /** Weekly JSON backup to a Google Drive folder, keeping the newest 8. */
    val backupWeekly: Boolean = false,
    val backupFolder: String = com.example.domain.BackupSchedule.DEFAULT_FOLDER,
    val lastBackupAt: Long = 0L,
    val lastBackupError: String = "",
    /** When the vault recovery kit was made (0 = none). */
    val vaultRecoveryCreatedAt: Long = 0L,
    /** The last check that the newest Drive backup can be restored. */
    val lastBackupVerifiedAt: Long = 0L,
    val lastBackupVerifyOk: Boolean = false,
    val lastBackupVerifyMessage: String = "",
    /** Device-local note text scale (0.80f..1.60f) and base boldness (400..700). */
    val noteFontScale: Float = com.example.ui.theme.NoteTypographyPrefs.DEFAULT_FONT_SCALE,
    val noteFontWeight: Int = com.example.ui.theme.NoteTypographyPrefs.DEFAULT_FONT_WEIGHT,
) {
    /** The Google account MyKeep is signed in with, when one is known. */
    val signedInEmail: String? get() = driveAccountEmail?.takeIf { it.contains("@") }

    /** Show the first-launch Google sign-in screen. */
    val needsSignInPrompt: Boolean get() = !signInPromptDone && driveAccountEmail == null
}

/** The vault key wrapped with a PIN-derived key, plus that derivation's salt. Safe to sync. */
data class VaultKeyMaterial(val salt: String, val wrappedKey: String)

/** The PIN doesn't open the vault key this device already holds (set up on another device). */
class VaultKeyMismatchException : Exception("This vault was set up with a different PIN")

class UserPreferencesRepository(private val dataStore: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.myKeepDataStore)

    private val _localTombstoneEdits = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    /** Emits whenever this device records local permanent deletions so DriveAutoSync can push them promptly. */
    val localTombstoneEdits: SharedFlow<Unit> = _localTombstoneEdits.asSharedFlow()

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val IS_GRID_LAYOUT = booleanPreferencesKey("is_grid_layout")
        val PIN_HASH = stringPreferencesKey("vault_pin_hash")
        val PIN_SALT = stringPreferencesKey("vault_pin_salt")
        val PIN_FAILED_ATTEMPTS = intPreferencesKey("vault_pin_failed_attempts")
        val PIN_LOCKED_UNTIL = longPreferencesKey("vault_pin_locked_until")
        val BIOMETRIC_ENABLED = booleanPreferencesKey("biometric_enabled")
        val VAULT_KEY_SALT = stringPreferencesKey("vault_key_salt")
        val VAULT_WRAPPED_KEY = stringPreferencesKey("vault_wrapped_key")
        val VAULT_BIOMETRIC_KEY = stringPreferencesKey("vault_biometric_key")
        val DRIVE_EMAIL = stringPreferencesKey("drive_account_email")
        val DRIVE_LAST_SYNCED = longPreferencesKey("drive_last_synced_at")
        val DRIVE_DELETED_NOTES = stringPreferencesKey("drive_deleted_notes")
        val DRIVE_STOPPED_SHARED_LISTS = stringPreferencesKey("drive_stopped_shared_lists")
        val AUTO_SYNC_CALENDAR = booleanPreferencesKey("auto_sync_calendar")
        val AUTO_SYNC_TASKS = booleanPreferencesKey("auto_sync_tasks")
        val LOCK_CHECKBOXES_READ = booleanPreferencesKey("lock_checkboxes_read")
        val AUTO_ARCHIVE_MONTHS = intPreferencesKey("auto_archive_months")
        val AUTO_ARCHIVE_LAST_RUN = longPreferencesKey("auto_archive_last_run")
        val MOVE_CHECKED_TO_BOTTOM = booleanPreferencesKey("move_checked_to_bottom")
        val CLIPBOARD_CATCHER = booleanPreferencesKey("clipboard_catcher_enabled")
        val LINK_PREVIEWS = booleanPreferencesKey("link_previews_enabled")
        val GRAB_IMAGE_TEXT = booleanPreferencesKey("grab_image_text_on_share")
        val LAST_CLIP_FINGERPRINT = stringPreferencesKey("last_clip_fingerprint")
        val LAST_CLIP_TIMESTAMP = longPreferencesKey("last_clip_timestamp")
        val SIGN_IN_PROMPT_DONE = booleanPreferencesKey("sign_in_prompt_done")
        val SAVED_SEARCHES = stringPreferencesKey("saved_searches")
        val SPELL_CHECK = booleanPreferencesKey("spell_check")
        val AUTO_CAPITALIZE = booleanPreferencesKey("auto_capitalize")
        val HIDE_PREVIEWS = booleanPreferencesKey("hide_previews")
        val AUTO_LOCK_MINUTES = intPreferencesKey("auto_lock_minutes")
        val BACKUP_WEEKLY = booleanPreferencesKey("backup_weekly")
        val BACKUP_FOLDER = stringPreferencesKey("backup_folder")
        val LAST_BACKUP_AT = longPreferencesKey("last_backup_at")
        val LAST_BACKUP_ERROR = stringPreferencesKey("last_backup_error")
        val VAULT_RECOVERY_SALT = stringPreferencesKey("vault_recovery_salt")
        val VAULT_RECOVERY_WRAPPED = stringPreferencesKey("vault_recovery_wrapped_key")
        val VAULT_RECOVERY_CREATED = longPreferencesKey("vault_recovery_created_at")
        val BACKUP_VERIFIED_AT = longPreferencesKey("backup_verified_at")
        val BACKUP_VERIFY_OK = booleanPreferencesKey("backup_verify_ok")
        val BACKUP_VERIFY_MESSAGE = stringPreferencesKey("backup_verify_message")
        val TEXT_SNIPPETS = stringPreferencesKey("text_snippets_json")
        val NOTE_FONT_SCALE = floatPreferencesKey("note_font_scale")
        val NOTE_FONT_WEIGHT = intPreferencesKey("note_font_weight")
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
            clipboardCatcherEnabled = prefs[Keys.CLIPBOARD_CATCHER] ?: true,
            linkPreviewsEnabled = prefs[Keys.LINK_PREVIEWS] ?: true,
            grabImageTextOnShare = prefs[Keys.GRAB_IMAGE_TEXT] ?: true,
            signInPromptDone = prefs[Keys.SIGN_IN_PROMPT_DONE] ?: false,
            savedSearches = com.example.domain.SavedSearch.decodeAll(prefs[Keys.SAVED_SEARCHES]),
            spellCheck = prefs[Keys.SPELL_CHECK] ?: true,
            autoCapitalize = prefs[Keys.AUTO_CAPITALIZE] ?: true,
            hidePreviews = prefs[Keys.HIDE_PREVIEWS] ?: false,
            autoLockMinutes = prefs[Keys.AUTO_LOCK_MINUTES] ?: 5,
            backupWeekly = prefs[Keys.BACKUP_WEEKLY] ?: false,
            backupFolder = prefs[Keys.BACKUP_FOLDER] ?: com.example.domain.BackupSchedule.DEFAULT_FOLDER,
            lastBackupAt = prefs[Keys.LAST_BACKUP_AT] ?: 0L,
            lastBackupError = prefs[Keys.LAST_BACKUP_ERROR] ?: "",
            vaultRecoveryCreatedAt = if (prefs[Keys.VAULT_RECOVERY_WRAPPED] != null) prefs[Keys.VAULT_RECOVERY_CREATED] ?: 0L else 0L,
            lastBackupVerifiedAt = prefs[Keys.BACKUP_VERIFIED_AT] ?: 0L,
            lastBackupVerifyOk = prefs[Keys.BACKUP_VERIFY_OK] ?: false,
            lastBackupVerifyMessage = prefs[Keys.BACKUP_VERIFY_MESSAGE] ?: "",
            noteFontScale = com.example.ui.theme.NoteTypographyPrefs.clampFontScale(
                prefs[Keys.NOTE_FONT_SCALE] ?: com.example.ui.theme.NoteTypographyPrefs.DEFAULT_FONT_SCALE
            ),
            noteFontWeight = com.example.ui.theme.NoteTypographyPrefs.clampFontWeight(
                prefs[Keys.NOTE_FONT_WEIGHT] ?: com.example.ui.theme.NoteTypographyPrefs.DEFAULT_FONT_WEIGHT
            ),
        )
    }

    suspend fun setSpellCheck(on: Boolean) { dataStore.edit { it[Keys.SPELL_CHECK] = on } }
    suspend fun setAutoCapitalize(on: Boolean) { dataStore.edit { it[Keys.AUTO_CAPITALIZE] = on } }
    suspend fun setHidePreviews(on: Boolean) { dataStore.edit { it[Keys.HIDE_PREVIEWS] = on } }
    suspend fun setAutoLockMinutes(minutes: Int) { dataStore.edit { it[Keys.AUTO_LOCK_MINUTES] = minutes } }
    suspend fun setNoteFontScale(scale: Float) {
        dataStore.edit { it[Keys.NOTE_FONT_SCALE] = com.example.ui.theme.NoteTypographyPrefs.clampFontScale(scale) }
    }
    suspend fun setNoteFontWeight(weight: Int) {
        dataStore.edit { it[Keys.NOTE_FONT_WEIGHT] = com.example.ui.theme.NoteTypographyPrefs.clampFontWeight(weight) }
    }
    suspend fun setBackupWeekly(on: Boolean) { dataStore.edit { it[Keys.BACKUP_WEEKLY] = on } }
    suspend fun setBackupFolder(name: String) { dataStore.edit { it[Keys.BACKUP_FOLDER] = name } }
    suspend fun setBackupResult(at: Long?, error: String) {
        dataStore.edit { p ->
            if (at != null) p[Keys.LAST_BACKUP_AT] = at
            p[Keys.LAST_BACKUP_ERROR] = error
        }
    }

    suspend fun setBackupVerified(at: Long, ok: Boolean, message: String) {
        dataStore.edit { p ->
            p[Keys.BACKUP_VERIFIED_AT] = at
            p[Keys.BACKUP_VERIFY_OK] = ok
            p[Keys.BACKUP_VERIFY_MESSAGE] = message
        }
    }

    /** The recovery kit's wrapped vault key, as synced through Drive. */
    suspend fun vaultRecoveryMaterial(): VaultRecovery.Material? {
        val p = dataStore.data.first()
        val salt = p[Keys.VAULT_RECOVERY_SALT] ?: return null
        val wrapped = p[Keys.VAULT_RECOVERY_WRAPPED] ?: return null
        return VaultRecovery.Material(salt, wrapped, p[Keys.VAULT_RECOVERY_CREATED] ?: 0L)
    }

    /** Keeps [material] unless this device already has a kit made at the same time or later. */
    suspend fun adoptVaultRecovery(material: VaultRecovery.Material, force: Boolean = false): Boolean {
        var adopted = false
        dataStore.edit {
            val mine = if (it[Keys.VAULT_RECOVERY_WRAPPED] != null) it[Keys.VAULT_RECOVERY_CREATED] ?: 0L else -1L
            if (force || material.createdAt > mine) {
                it[Keys.VAULT_RECOVERY_SALT] = material.salt
                it[Keys.VAULT_RECOVERY_WRAPPED] = material.wrappedKey
                it[Keys.VAULT_RECOVERY_CREATED] = material.createdAt
                adopted = true
            }
        }
        return adopted
    }

    /** Makes a new recovery kit for the open vault [vaultKey] and returns its code (shown once). */
    suspend fun createVaultRecovery(vaultKey: SecretKey): String {
        val code = VaultRecovery.newCode()
        val material = withContext(Dispatchers.Default) { VaultRecovery.wrap(vaultKey, code) }
        adoptVaultRecovery(material, force = true)
        return code
    }

    /**
     * Opens the vault with the recovery [code] and sets [newPin], wrapping the same vault key under
     * it (notes are never re-encrypted). Null when the code is wrong or there is no kit.
     */
    suspend fun recoverVault(code: String, newPin: String): SecretKey? {
        val material = vaultRecoveryMaterial() ?: return null
        val key = withContext(Dispatchers.Default) { VaultRecovery.open(material, code) } ?: return null
        val spec = VaultCrypto.newKdfSpec()
        val wrapped = withContext(Dispatchers.Default) { VaultCrypto.wrapKey(key, VaultCrypto.deriveWrappingKey(newPin, spec)) }
        storePinHash(newPin)
        dataStore.edit {
            it[Keys.VAULT_KEY_SALT] = spec
            it[Keys.VAULT_WRAPPED_KEY] = wrapped
            // The old fingerprint copy still opens the same key, so it can stay.
        }
        return key
    }

    suspend fun setSavedSearches(list: List<com.example.domain.SavedSearch>) {
        dataStore.edit { it[Keys.SAVED_SEARCHES] = com.example.domain.SavedSearch.encodeAll(list) }
    }

    val snippetsFlow: Flow<List<com.example.domain.KnowledgeTools.TextSnippet>> = dataStore.data.map { prefs ->
        com.example.domain.KnowledgeTools.decodeSnippets(prefs[Keys.TEXT_SNIPPETS])
    }

    suspend fun saveSnippet(snippet: com.example.domain.KnowledgeTools.TextSnippet) {
        dataStore.edit { prefs ->
            val current = com.example.domain.KnowledgeTools.decodeSnippets(prefs[Keys.TEXT_SNIPPETS])
            val next = com.example.domain.KnowledgeTools.upsertSnippet(current, snippet)
            prefs[Keys.TEXT_SNIPPETS] = com.example.domain.KnowledgeTools.encodeSnippets(next)
        }
    }

    suspend fun deleteSnippet(id: String) {
        dataStore.edit { prefs ->
            val current = com.example.domain.KnowledgeTools.decodeSnippets(prefs[Keys.TEXT_SNIPPETS])
            val next = com.example.domain.KnowledgeTools.deleteSnippet(current, id)
            prefs[Keys.TEXT_SNIPPETS] = com.example.domain.KnowledgeTools.encodeSnippets(next)
        }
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

    suspend fun setClipboardCatcherEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.CLIPBOARD_CATCHER] = enabled }
    }

    suspend fun setLinkPreviewsEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.LINK_PREVIEWS] = enabled }
    }

    suspend fun setGrabImageTextOnShare(enabled: Boolean) {
        dataStore.edit { it[Keys.GRAB_IMAGE_TEXT] = enabled }
    }

    /** The clip the clipboard catcher last looked at, so each copy is offered at most once. */
    suspend fun lastClipboardSeen(): Pair<String?, Long> {
        val prefs = dataStore.data.first()
        return prefs[Keys.LAST_CLIP_FINGERPRINT] to (prefs[Keys.LAST_CLIP_TIMESTAMP] ?: 0L)
    }

    suspend fun markClipboardSeen(fingerprint: String, timestamp: Long) {
        dataStore.edit {
            it[Keys.LAST_CLIP_FINGERPRINT] = fingerprint
            it[Keys.LAST_CLIP_TIMESTAMP] = timestamp
        }
    }

    suspend fun setSignInPromptDone(done: Boolean = true) {
        dataStore.edit { it[Keys.SIGN_IN_PROMPT_DONE] = done }
    }

    suspend fun setAutoSyncCalendar(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_SYNC_CALENDAR] = enabled }
    }

    suspend fun setAutoSyncTasks(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_SYNC_TASKS] = enabled }
    }

    suspend fun setBiometricEnabled(enabled: Boolean) {
        dataStore.edit {
            it[Keys.BIOMETRIC_ENABLED] = enabled
            if (!enabled) it.remove(Keys.VAULT_BIOMETRIC_KEY)
        }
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

    /**
     * Sets the vault PIN and returns the vault key it opens. When this device already holds a vault
     * key (synced from another device through Drive), [pin] must be the PIN that key was set up with,
     * otherwise [VaultKeyMismatchException] is thrown and nothing changes.
     */
    suspend fun setVaultPin(pin: String): SecretKey {
        val existing = dataStore.data.first()
        val existingSalt = existing[Keys.VAULT_KEY_SALT]
        val existingWrapped = existing[Keys.VAULT_WRAPPED_KEY]
        val vaultKey: SecretKey
        val keySalt: String
        val wrapped: String
        if (existingSalt != null && existingWrapped != null) {
            vaultKey = withContext(Dispatchers.Default) {
                VaultCrypto.unwrapKey(existingWrapped, VaultCrypto.deriveWrappingKey(pin, existingSalt))
            } ?: throw VaultKeyMismatchException()
            if (Kdf.isCurrent(existingSalt)) {
                keySalt = existingSalt
                wrapped = existingWrapped
            } else {
                // Wrapped before Argon2id: the same key, wrapped again. Notes are never re-encrypted.
                keySalt = VaultCrypto.newKdfSpec()
                wrapped = withContext(Dispatchers.Default) { VaultCrypto.wrapKey(vaultKey, VaultCrypto.deriveWrappingKey(pin, keySalt)) }
            }
        } else {
            vaultKey = VaultCrypto.newVaultKey()
            keySalt = VaultCrypto.newKdfSpec()
            wrapped = withContext(Dispatchers.Default) {
                VaultCrypto.wrapKey(vaultKey, VaultCrypto.deriveWrappingKey(pin, keySalt))
            }
        }
        storePinHash(pin)
        dataStore.edit {
            it[Keys.VAULT_KEY_SALT] = keySalt
            it[Keys.VAULT_WRAPPED_KEY] = wrapped
        }
        return vaultKey
    }

    /**
     * The vault key, opened with [pin] (call after [verifyVaultPin] succeeds). Creates the key the
     * first time, for vaults set up before notes were encrypted. Null when the stored key was made
     * with a different PIN, i.e. on another device.
     *
     * A key still wrapped with PBKDF2 is wrapped again with Argon2id once the PIN opens it. Only
     * this device's copy changes: other devices keep their own wrapped copy (Drive sync adopts a
     * vault key only on a device that has none), so older app versions elsewhere keep working.
     */
    suspend fun openVaultKey(pin: String): SecretKey? {
        val prefs = dataStore.data.first()
        val salt = prefs[Keys.VAULT_KEY_SALT]
        val wrapped = prefs[Keys.VAULT_WRAPPED_KEY]
        if (salt != null && wrapped != null) {
            val key = withContext(Dispatchers.Default) {
                VaultCrypto.unwrapKey(wrapped, VaultCrypto.deriveWrappingKey(pin, salt))
            } ?: return null
            if (!Kdf.isCurrent(salt)) rewrapVaultKey(key, pin, expectedWrapped = wrapped)
            return key
        }
        val vaultKey = VaultCrypto.newVaultKey()
        val newSpec = VaultCrypto.newKdfSpec()
        val newWrapped = withContext(Dispatchers.Default) {
            VaultCrypto.wrapKey(vaultKey, VaultCrypto.deriveWrappingKey(pin, newSpec))
        }
        dataStore.edit {
            it[Keys.VAULT_KEY_SALT] = newSpec
            it[Keys.VAULT_WRAPPED_KEY] = newWrapped
        }
        return vaultKey
    }

    /** Wraps [key] again under [pin] with Argon2id, unless the stored copy changed meanwhile. */
    private suspend fun rewrapVaultKey(key: SecretKey, pin: String, expectedWrapped: String) {
        val spec = VaultCrypto.newKdfSpec()
        val rewrapped = runCatching {
            withContext(Dispatchers.Default) { VaultCrypto.wrapKey(key, VaultCrypto.deriveWrappingKey(pin, spec)) }
        }.getOrNull() ?: return
        dataStore.edit {
            if (it[Keys.VAULT_WRAPPED_KEY] == expectedWrapped) {
                it[Keys.VAULT_KEY_SALT] = spec
                it[Keys.VAULT_WRAPPED_KEY] = rewrapped
            }
        }
    }

    /** The PIN-wrapped vault key, as synced through Drive. Null when this device has none yet. */
    /**
     * Notes deleted for good on this device (note id to deletion time), shared through Drive sync
     * so other devices delete them too instead of uploading them again.
     */
    suspend fun syncTombstones(): Map<String, Long> =
        decodeTombstones(dataStore.data.first()[Keys.DRIVE_DELETED_NOTES])

    suspend fun addSyncTombstones(noteIds: Collection<String>, deletedAt: Long = System.currentTimeMillis()) {
        if (noteIds.isEmpty()) return
        dataStore.edit { prefs ->
            val current = decodeTombstones(prefs[Keys.DRIVE_DELETED_NOTES]).toMutableMap()
            noteIds.forEach { current[it] = maxOf(current[it] ?: 0L, deletedAt) }
            prefs[Keys.DRIVE_DELETED_NOTES] = encodeTombstones(current)
        }
        _localTombstoneEdits.tryEmit(Unit)
    }

    /** Shared-list Drive file ids this person stopped syncing, with when, so every device stops. */
    suspend fun stoppedSharedLists(): Map<String, Long> =
        decodeTombstones(dataStore.data.first()[Keys.DRIVE_STOPPED_SHARED_LISTS])

    suspend fun addStoppedSharedList(fileId: String, at: Long = System.currentTimeMillis()) {
        dataStore.edit { prefs ->
            val current = decodeTombstones(prefs[Keys.DRIVE_STOPPED_SHARED_LISTS]).toMutableMap()
            current[fileId] = maxOf(current[fileId] ?: 0L, at)
            prefs[Keys.DRIVE_STOPPED_SHARED_LISTS] = encodeTombstones(current)
        }
    }

    suspend fun setStoppedSharedLists(stopped: Map<String, Long>) {
        dataStore.edit { prefs -> prefs[Keys.DRIVE_STOPPED_SHARED_LISTS] = encodeTombstones(stopped) }
    }

    suspend fun setSyncTombstones(tombstones: Map<String, Long>) {
        dataStore.edit { prefs -> prefs[Keys.DRIVE_DELETED_NOTES] = encodeTombstones(tombstones) }
    }

    private fun encodeTombstones(map: Map<String, Long>): String =
        map.entries.joinToString(";") { "${it.key}:${it.value}" }

    private fun decodeTombstones(raw: String?): Map<String, Long> =
        raw.orEmpty().split(";").mapNotNull { entry ->
            val id = entry.substringBeforeLast(":", "")
            val at = entry.substringAfterLast(":", "").toLongOrNull()
            if (id.isBlank() || at == null) null else id to at
        }.toMap()

    suspend fun vaultKeyMaterial(): VaultKeyMaterial? {
        val prefs = dataStore.data.first()
        val salt = prefs[Keys.VAULT_KEY_SALT] ?: return null
        val wrapped = prefs[Keys.VAULT_WRAPPED_KEY] ?: return null
        return VaultKeyMaterial(salt, wrapped)
    }

    /** Takes over the vault key from another device, unless this device already has one. */
    suspend fun adoptVaultKeyMaterial(material: VaultKeyMaterial): Boolean {
        var adopted = false
        dataStore.edit {
            if (it[Keys.VAULT_WRAPPED_KEY] == null) {
                it[Keys.VAULT_KEY_SALT] = material.salt
                it[Keys.VAULT_WRAPPED_KEY] = material.wrappedKey
                adopted = true
            }
        }
        return adopted
    }

    /** Keeps a device-bound copy of the vault key for fingerprint unlock. False when the keystore can't. */
    suspend fun storeBiometricVaultKey(vaultKey: SecretKey): Boolean {
        val wrapped = DeviceKeyWrapper.wrap(vaultKey) ?: return false
        dataStore.edit { it[Keys.VAULT_BIOMETRIC_KEY] = wrapped }
        return true
    }

    /** The vault key for fingerprint unlock, or null if it hasn't been stored on this device. */
    suspend fun biometricVaultKey(): SecretKey? {
        val wrapped = dataStore.data.first()[Keys.VAULT_BIOMETRIC_KEY] ?: return null
        return DeviceKeyWrapper.unwrap(wrapped)
    }

    private suspend fun storePinHash(pin: String) {
        val saltBytes = ByteArray(16).apply { SecureRandom().nextBytes(this) }
        val saltHex = saltBytes.joinToString("") { "%02x".format(it) }
        val hash = withContext(Dispatchers.Default) { PinHasher.hash(pin, saltHex) }
        dataStore.edit {
            it[Keys.PIN_SALT] = saltHex
            it[Keys.PIN_HASH] = hash
            it.remove(Keys.PIN_FAILED_ATTEMPTS)
            it.remove(Keys.PIN_LOCKED_UNTIL)
        }
    }

    /** Milliseconds until another PIN attempt is allowed (0 when not locked out). */
    suspend fun vaultLockoutRemainingMillis(now: Long = System.currentTimeMillis()): Long {
        val until = dataStore.data.first()[Keys.PIN_LOCKED_UNTIL] ?: return 0L
        return (until - now).coerceAtLeast(0L)
    }

    /**
     * Checks [pin]. Wrong attempts count towards a lockout (see [PinLockoutPolicy]); while locked
     * out every attempt fails without being checked. A correct PIN stored in an older format
     * (SHA-256 or PBKDF2) is re-hashed with Argon2id on the spot.
     */
    suspend fun verifyVaultPin(pin: String, now: Long = System.currentTimeMillis()): Boolean {
        val prefs = dataStore.data.first()
        val salt = prefs[Keys.PIN_SALT] ?: return false
        val storedHash = prefs[Keys.PIN_HASH] ?: return false
        if ((prefs[Keys.PIN_LOCKED_UNTIL] ?: 0L) > now) return false

        val ok = withContext(Dispatchers.Default) { PinHasher.verify(pin, salt, storedHash) }
        if (ok) {
            val upgraded = if (PinHasher.needsUpgrade(storedHash)) {
                withContext(Dispatchers.Default) { PinHasher.hash(pin, salt) }
            } else {
                null
            }
            dataStore.edit {
                it.remove(Keys.PIN_FAILED_ATTEMPTS)
                it.remove(Keys.PIN_LOCKED_UNTIL)
                if (upgraded != null) it[Keys.PIN_HASH] = upgraded
            }
        } else {
            dataStore.edit {
                val failed = (it[Keys.PIN_FAILED_ATTEMPTS] ?: 0) + 1
                it[Keys.PIN_FAILED_ATTEMPTS] = failed
                val lockout = PinLockoutPolicy.lockoutMillisAfter(failed)
                if (lockout > 0) it[Keys.PIN_LOCKED_UNTIL] = now + lockout
            }
        }
        return ok
    }

    suspend fun clearVaultPin() {
        dataStore.edit {
            it.remove(Keys.PIN_SALT)
            it.remove(Keys.PIN_HASH)
            it.remove(Keys.PIN_FAILED_ATTEMPTS)
            it.remove(Keys.PIN_LOCKED_UNTIL)
            it.remove(Keys.VAULT_KEY_SALT)
            it.remove(Keys.VAULT_WRAPPED_KEY)
            it.remove(Keys.VAULT_BIOMETRIC_KEY)
            it.remove(Keys.VAULT_RECOVERY_SALT)
            it.remove(Keys.VAULT_RECOVERY_WRAPPED)
            it.remove(Keys.VAULT_RECOVERY_CREATED)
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
