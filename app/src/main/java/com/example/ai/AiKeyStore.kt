package com.example.ai

import android.app.KeyguardManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts and decrypts the AI key. The real one uses an Android Keystore key that never leaves
 * this phone and only works for 30 seconds after the user unlocks with their fingerprint, face
 * or screen lock; tests use a plain one.
 */
interface AiKeyCipher {
    /** IV and ciphertext, or null when the keystore refused (e.g. no recent unlock). */
    fun encrypt(plain: ByteArray): Pair<ByteArray, ByteArray>?
    fun decrypt(iv: ByteArray, data: ByteArray): ByteArray?
    /** Throws the old keystore key away, so a deleted AI key can never be decrypted again. */
    fun reset()
}

object KeystoreAiCipher : AiKeyCipher {
    private const val ALIAS = "mykeep_ai_api_key"
    private const val PROVIDER = "AndroidKeyStore"
    /** How long after the fingerprint / screen-lock prompt the keystore key may be used. */
    const val AUTH_SECONDS = 30

    private fun store() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private fun key(create: Boolean): SecretKey? {
        (store().getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setUserAuthenticationParameters(AUTH_SECONDS, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
                } else {
                    @Suppress("DEPRECATION")
                    setUserAuthenticationValidityDurationSeconds(AUTH_SECONDS)
                }
            }
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
    }

    override fun encrypt(plain: ByteArray): Pair<ByteArray, ByteArray>? = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        cipher.iv to cipher.doFinal(plain)
    }.getOrNull()

    override fun decrypt(iv: ByteArray, data: ByteArray): ByteArray? = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(create = false) ?: return null, GCMParameterSpec(128, iv))
        cipher.doFinal(data)
    }.getOrNull()

    override fun reset() {
        runCatching { store().deleteEntry(ALIAS) }
    }
}

/** A step the assistant was asked to do but the app can't do yet, and the request it came from. */
data class AiWish(val step: String, val request: String, val at: Long)

data class AiKeyState(
    /** Set once a key is saved; every AI button is hidden until then. */
    val provider: AiProvider? = null,
    val model: String = "",
    val savedAt: Long = 0L,
    val unlocked: Boolean = false,
    val idleMinutes: Int = 15,
    val savedPrompts: List<String> = emptyList(),
    /** Thinking effort picked for each model, keyed "provider:model". */
    val efforts: Map<String, String> = emptyMap(),
    /** Make the weekly digest note by itself every Sunday (when the key is unlocked). */
    val weeklyDigest: Boolean = false,
    /** When the last automatic weekly digest was made. */
    val lastDigestAt: Long = 0L,
    /** The AI wish list: steps the assistant couldn't do, newest first. Same list on the web (wishList.ts). */
    val wishes: List<AiWish> = emptyList(),
    /** A backup key for the same service is saved (used when the main key runs out of credits or quota). */
    val hasBackup: Boolean = false,
    /** Models the saved key can use, as last listed by the service (empty until listed). */
    val models: List<String> = emptyList(),
    /** When [models] was listed. */
    val modelsAt: Long = 0L,
    /** Deeper insights: swap phone numbers, emails, card and ID numbers, passwords and addresses for stand-ins before sending. Off unless turned on. */
    val maskPersonal: Boolean = false,
    /** With masking on, also mask the people the notes mention. */
    val maskNames: Boolean = false,
    /** Opt-in end-to-end encrypted AI key sync (`mykeep_ai_key.enc.json` in Drive appDataFolder). Off by default. */
    val syncEnabled: Boolean = false,
    /** Timestamp (`updatedAt`) of the last encrypted AI key envelope uploaded or imported by this phone. */
    val lastKeySyncedAt: Long = 0L,
    /** Encrypted envelope last seen in Google Drive (ciphertext only, never plaintext keys). */
    val remoteSyncEnvelope: AiKeySyncEnvelope? = null,
    /** Encrypted envelope staged locally waiting for the next Drive sync. */
    val pendingSyncUpload: AiKeySyncEnvelope? = null,
    /** True when the user asked to delete the remote Drive AI key copy while offline. */
    val pendingRemoteDelete: Boolean = false,
    /** Timestamp of a remote update the user dismissed from the update banner. */
    val dismissedRemoteAt: Long = 0L,
) {
    val configured: Boolean get() = provider != null
    /** True when this phone has no local AI key yet and Drive has a synced encrypted key ready to import. */
    val hasImportableRemote: Boolean get() = !configured && !pendingRemoteDelete && remoteSyncEnvelope != null
    /** True when this phone already has a key and Drive holds a newer synced envelope not yet applied or dismissed. */
    val hasNewerRemote: Boolean
        get() = configured && !pendingRemoteDelete && remoteSyncEnvelope != null &&
            remoteSyncEnvelope.updatedAt > lastKeySyncedAt && remoteSyncEnvelope.updatedAt > dismissedRemoteAt
}

/**
 * Where the phone keeps the user's AI key: encrypted with [AiKeyCipher] in its own preferences
 * file, which is left out of backups and device transfers. It is never synced or exported. Once
 * unlocked the key lives in memory only and locks again after [AiKeyState.idleMinutes] without use.
 * The web app does the same with a password (web/src/ai/keyVault.ts).
 */
class AiKeyStore(
    private val prefs: SharedPreferences,
    private val cipher: AiKeyCipher = KeystoreAiCipher,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Volatile private var apiKey: String? = null
    @Volatile private var backupKey: String? = null
    @Volatile private var lastUsed = 0L
    private val _state = MutableStateFlow(read())
    val state: StateFlow<AiKeyState> = _state.asStateFlow()

    private fun read() = AiKeyState(
        provider = prefs.getString(K_PROVIDER, null)?.takeIf { prefs.contains(K_DATA) }?.let { AiProvider.fromId(it) },
        model = prefs.getString(K_MODEL, "").orEmpty(),
        savedAt = prefs.getLong(K_SAVED_AT, 0L),
        hasBackup = prefs.contains(K_BACKUP_DATA),
        models = prefs.getString(K_MODELS, null)?.let { s ->
            runCatching { JSONArray(s).let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrNull()
        }.orEmpty(),
        modelsAt = prefs.getLong(K_MODELS_AT, 0L),
        unlocked = apiKey != null,
        idleMinutes = prefs.getInt(K_IDLE, 15),
        savedPrompts = prefs.getString(K_PROMPTS, null)?.let { s ->
            runCatching { JSONArray(s).let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrNull()
        }.orEmpty(),
        efforts = prefs.getString(K_EFFORTS, null)?.let { s ->
            runCatching { JSONObject(s).let { o -> o.keys().asSequence().associateWith { o.getString(it) } } }.getOrNull()
        }.orEmpty(),
        weeklyDigest = prefs.getBoolean(K_WEEKLY_DIGEST, false),
        maskPersonal = prefs.getBoolean(K_MASK_PERSONAL, false),
        maskNames = prefs.getBoolean(K_MASK_NAMES, false),
        lastDigestAt = prefs.getLong(K_LAST_DIGEST, 0L),
        wishes = prefs.getString(K_WISHES, null)?.let { s ->
            runCatching { JSONArray(s).let { a -> (0 until a.length()).map { a.getJSONObject(it).let { o -> AiWish(o.getString("step"), o.optString("request"), o.optLong("at")) } } } }.getOrNull()
        }.orEmpty(),
        syncEnabled = prefs.getBoolean(K_SYNC_ENABLED, false),
        lastKeySyncedAt = prefs.getLong(K_SYNC_LAST_AT, 0L),
        remoteSyncEnvelope = AiKeySyncEnvelope.fromJsonString(prefs.getString(K_SYNC_REMOTE, null)),
        pendingSyncUpload = AiKeySyncEnvelope.fromJsonString(prefs.getString(K_SYNC_PENDING, null)),
        pendingRemoteDelete = prefs.getBoolean(K_SYNC_PENDING_DELETE, false),
        dismissedRemoteAt = prefs.getLong(K_SYNC_DISMISSED_AT, 0L),
    )
    private fun emit() { _state.value = read() }

    /**
     * Saves a new key and leaves it unlocked. Call right after the fingerprint / screen-lock
     * prompt succeeded. Returns false when the keystore refused.
     */
    fun save(provider: AiProvider, model: String, key: String): Boolean {
        cipher.reset()
        val (iv, data) = cipher.encrypt(key.trim().toByteArray()) ?: return false
        prefs.edit()
            .putString(K_PROVIDER, provider.id)
            .putString(K_MODEL, model.trim().ifEmpty { provider.defaultModel })
            .putString(K_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
            .putString(K_DATA, Base64.encodeToString(data, Base64.NO_WRAP))
            .putLong(K_SAVED_AT, clock())
            // The keystore key was just replaced, so an old backup key could never be opened again.
            .remove(K_BACKUP_IV).remove(K_BACKUP_DATA)
            // A new key may reach different models; list them again.
            .remove(K_MODELS).remove(K_MODELS_AT)
            .apply()
        backupKey = null
        apiKey = key.trim()
        lastUsed = clock()
        emit()
        return true
    }

    /** Opens the key; call right after the fingerprint / screen-lock prompt succeeded. */
    fun unlock(): Boolean {
        val iv = prefs.getString(K_IV, null) ?: return false
        val data = prefs.getString(K_DATA, null) ?: return false
        val plain = cipher.decrypt(Base64.decode(iv, Base64.NO_WRAP), Base64.decode(data, Base64.NO_WRAP)) ?: return false
        apiKey = String(plain)
        backupKey = readBackup()
        lastUsed = clock()
        emit()
        return true
    }

    private fun readBackup(): String? {
        val iv = prefs.getString(K_BACKUP_IV, null) ?: return null
        val data = prefs.getString(K_BACKUP_DATA, null) ?: return null
        return cipher.decrypt(Base64.decode(iv, Base64.NO_WRAP), Base64.decode(data, Base64.NO_WRAP))?.let { String(it) }
    }

    /**
     * Saves a backup key for the same service (say a free key from a second project), encrypted
     * like the main key. Call right after the fingerprint / screen-lock prompt succeeded. Returns
     * false when the keystore refused.
     */
    fun saveBackup(key: String): Boolean {
        if (_state.value.provider == null) return false
        val (iv, data) = cipher.encrypt(key.trim().toByteArray()) ?: return false
        prefs.edit()
            .putString(K_BACKUP_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
            .putString(K_BACKUP_DATA, Base64.encodeToString(data, Base64.NO_WRAP))
            .apply()
        if (apiKey != null) backupKey = key.trim()
        emit()
        return true
    }

    fun removeBackup() {
        prefs.edit().remove(K_BACKUP_IV).remove(K_BACKUP_DATA).apply()
        backupKey = null
        emit()
    }

    fun lock() {
        apiKey = null
        backupKey = null
        emit()
    }

    /** Locks the key when it hasn't been used for the chosen time. */
    fun lockIfIdle() {
        if (apiKey != null && clock() - lastUsed > _state.value.idleMinutes * 60_000L) lock()
    }

    /** Removes the key from this phone for good. */
    fun delete() {
        prefs.edit().remove(K_PROVIDER).remove(K_MODEL).remove(K_IV).remove(K_DATA).remove(K_SAVED_AT).remove(K_BACKUP_IV).remove(K_BACKUP_DATA).remove(K_MODELS).remove(K_MODELS_AT).apply()
        cipher.reset()
        lock()
    }

    fun setModel(model: String) {
        val p = _state.value.provider ?: return
        prefs.edit().putString(K_MODEL, model.trim().ifEmpty { p.defaultModel }).apply()
        emit()
    }

    /** Caches the models the key can use (from [AiProviders.testKey]). */
    fun setModels(models: List<String>) {
        prefs.edit().putString(K_MODELS, JSONArray(models).toString()).putLong(K_MODELS_AT, clock()).apply()
        emit()
    }

    fun setIdleMinutes(minutes: Int) {
        prefs.edit().putInt(K_IDLE, minutes.coerceAtLeast(1)).apply()
        lastUsed = clock()
        emit()
    }

    fun savePrompt(prompt: String) {
        val p = prompt.trim().takeIf { it.isNotEmpty() } ?: return
        writePrompts((listOf(p) + _state.value.savedPrompts.filter { it != p }).take(30))
    }

    /** Saves the thinking effort for a model; empty goes back to the model's default. */
    fun setEffort(provider: AiProvider, model: String, effort: String) {
        val map = _state.value.efforts.toMutableMap()
        if (effort.isEmpty()) map.remove(effortKey(provider, model)) else map[effortKey(provider, model)] = effort
        prefs.edit().putString(K_EFFORTS, JSONObject(map as Map<*, *>).toString()).apply()
        emit()
    }

    fun setMaskPersonal(on: Boolean) {
        prefs.edit().putBoolean(K_MASK_PERSONAL, on).apply()
        emit()
    }

    fun setMaskNames(on: Boolean) {
        prefs.edit().putBoolean(K_MASK_NAMES, on).apply()
        emit()
    }

    fun setWeeklyDigest(on: Boolean) {
        prefs.edit().putBoolean(K_WEEKLY_DIGEST, on).apply()
        emit()
    }

    fun markDigestMade(at: Long) {
        prefs.edit().putLong(K_LAST_DIGEST, at).apply()
        emit()
    }

    /** Adds steps to the AI wish list (newest first); a step already on it moves to the top. */
    fun addWishes(steps: List<String>, request: String) {
        if (steps.isEmpty()) return
        val lower = steps.map { it.lowercase() }.toSet()
        writeWishes((steps.map { AiWish(it, request, clock()) } + _state.value.wishes.filter { it.step.lowercase() !in lower }).take(100))
    }
    fun removeWish(step: String) = writeWishes(_state.value.wishes.filter { it.step != step })
    fun clearWishes() = writeWishes(emptyList())
    private fun writeWishes(list: List<AiWish>) {
        prefs.edit().putString(K_WISHES, JSONArray(list.map { JSONObject().put("step", it.step).put("request", it.request).put("at", it.at) }).toString()).apply()
        emit()
    }

    fun removePrompt(prompt: String) = writePrompts(_state.value.savedPrompts.filter { it != prompt })

    private fun writePrompts(list: List<String>) {
        prefs.edit().putString(K_PROMPTS, JSONArray(list).toString()).apply()
        emit()
    }

    /** Builds a plaintext snapshot of the currently unlocked AI key configuration for encrypted Drive sync. */
    fun buildSyncPayload(serperKey: String? = null): AiKeySyncPayload? {
        lockIfIdle()
        val s = _state.value
        val key = apiKey ?: return null
        val provider = s.provider ?: return null
        lastUsed = clock()
        return AiKeySyncPayload(
            provider = provider,
            apiKey = key,
            backupKey = backupKey,
            model = s.model.ifBlank { provider.defaultModel },
            efforts = s.efforts,
            serperKey = serperKey?.trim()?.takeIf { it.isNotEmpty() },
            savedAt = if (s.savedAt > 0L) s.savedAt else clock(),
        )
    }

    /**
     * Imports a decrypted synced AI key payload into Android Keystore. Call right after the
     * fingerprint / screen-lock prompt succeeded. Returns false if the keystore refused.
     */
    fun importFromSyncPayload(payload: AiKeySyncPayload, envelope: AiKeySyncEnvelope): Boolean {
        cipher.reset()
        val cleanKey = payload.apiKey.trim()
        if (cleanKey.isEmpty()) return false
        val (iv, data) = cipher.encrypt(cleanKey.toByteArray()) ?: return false
        val cleanBackup = payload.backupKey?.trim()?.takeIf { it.isNotEmpty() }
        val backupEnc = cleanBackup?.let { cipher.encrypt(it.toByteArray()) ?: return false }
        val mergedEfforts = _state.value.efforts.toMutableMap().apply { putAll(payload.efforts) }
        val syncAt = maxOf(_state.value.lastKeySyncedAt, envelope.updatedAt)
        val ed = prefs.edit()
            .putString(K_PROVIDER, payload.provider.id)
            .putString(K_MODEL, payload.model.trim().ifEmpty { payload.provider.defaultModel })
            .putString(K_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
            .putString(K_DATA, Base64.encodeToString(data, Base64.NO_WRAP))
            .putLong(K_SAVED_AT, if (payload.savedAt > 0L) payload.savedAt else clock())
            .putString(K_EFFORTS, JSONObject(mergedEfforts as Map<*, *>).toString())
            .remove(K_MODELS).remove(K_MODELS_AT)
            .putBoolean(K_SYNC_ENABLED, true)
            .putLong(K_SYNC_LAST_AT, syncAt)
            .putString(K_SYNC_REMOTE, envelope.toJsonString())
            .remove(K_SYNC_PENDING)
            .putBoolean(K_SYNC_PENDING_DELETE, false)
            .putLong(K_SYNC_DISMISSED_AT, maxOf(_state.value.dismissedRemoteAt, envelope.updatedAt))
        if (backupEnc != null) {
            ed.putString(K_BACKUP_IV, Base64.encodeToString(backupEnc.first, Base64.NO_WRAP))
            ed.putString(K_BACKUP_DATA, Base64.encodeToString(backupEnc.second, Base64.NO_WRAP))
        } else {
            ed.remove(K_BACKUP_IV).remove(K_BACKUP_DATA)
        }
        ed.apply()
        apiKey = cleanKey
        backupKey = cleanBackup
        lastUsed = clock()
        emit()
        return true
    }

    fun stageSyncUpload(envelope: AiKeySyncEnvelope) {
        prefs.edit()
            .putBoolean(K_SYNC_ENABLED, true)
            .putString(K_SYNC_PENDING, envelope.toJsonString())
            .putBoolean(K_SYNC_PENDING_DELETE, false)
            .apply()
        emit()
    }

    fun markSyncUploaded(envelope: AiKeySyncEnvelope) {
        val cur = _state.value
        val ed = prefs.edit()
            .putBoolean(K_SYNC_ENABLED, true)
            .putLong(K_SYNC_LAST_AT, maxOf(cur.lastKeySyncedAt, envelope.updatedAt))
            .putString(K_SYNC_REMOTE, envelope.toJsonString())
            .putBoolean(K_SYNC_PENDING_DELETE, false)
            .putLong(K_SYNC_DISMISSED_AT, maxOf(cur.dismissedRemoteAt, envelope.updatedAt))
        if (cur.pendingSyncUpload == null || cur.pendingSyncUpload.updatedAt <= envelope.updatedAt) {
            ed.remove(K_SYNC_PENDING)
        }
        ed.apply()
        emit()
    }

    fun setRemoteSyncEnvelope(envelope: AiKeySyncEnvelope?) {
        val cur = _state.value
        if (cur.remoteSyncEnvelope == envelope) return
        val ed = prefs.edit()
        if (envelope == null) {
            ed.remove(K_SYNC_REMOTE).putLong(K_SYNC_DISMISSED_AT, 0L)
        } else {
            ed.putString(K_SYNC_REMOTE, envelope.toJsonString())
        }
        ed.apply()
        emit()
    }

    fun dismissRemoteEnvelope(updatedAt: Long) {
        prefs.edit().putLong(K_SYNC_DISMISSED_AT, maxOf(_state.value.dismissedRemoteAt, updatedAt)).apply()
        emit()
    }

    fun stageRemoteDelete() {
        prefs.edit()
            .putBoolean(K_SYNC_ENABLED, false)
            .remove(K_SYNC_PENDING)
            .putBoolean(K_SYNC_PENDING_DELETE, true)
            .remove(K_SYNC_REMOTE)
            .apply()
        emit()
    }

    fun markRemoteDeleted() {
        prefs.edit()
            .putBoolean(K_SYNC_ENABLED, false)
            .putLong(K_SYNC_LAST_AT, 0L)
            .remove(K_SYNC_REMOTE)
            .remove(K_SYNC_PENDING)
            .putBoolean(K_SYNC_PENDING_DELETE, false)
            .putLong(K_SYNC_DISMISSED_AT, 0L)
            .apply()
        emit()
    }

    fun disableSyncLocal() {
        prefs.edit()
            .putBoolean(K_SYNC_ENABLED, false)
            .remove(K_SYNC_PENDING)
            .apply()
        emit()
    }

    /** The config to call the model with; null when locked. Each use pushes the auto-lock back. */
    fun config(): AiConfig? {
        lockIfIdle()
        val s = _state.value
        val key = apiKey ?: return null
        val provider = s.provider ?: return null
        lastUsed = clock()
        val model = s.model.ifBlank { provider.defaultModel }
        return AiConfig(provider, model, key, s.efforts[effortKey(provider, model)], backupKey)
    }

    companion object {
        const val PREFS_FILE = "mykeep_ai_key"
        private const val K_PROVIDER = "provider"
        private const val K_MODEL = "model"
        private const val K_IV = "iv"
        private const val K_DATA = "data"
        private const val K_SAVED_AT = "saved_at"
        private const val K_BACKUP_IV = "backup_iv"
        private const val K_BACKUP_DATA = "backup_data"
        private const val K_IDLE = "idle_minutes"
        private const val K_PROMPTS = "saved_prompts"
        private const val K_EFFORTS = "efforts"
        private const val K_WEEKLY_DIGEST = "weekly_digest"
        private const val K_LAST_DIGEST = "last_digest_at"
        private const val K_WISHES = "wish_list"
        private const val K_MODELS = "model_list"
        private const val K_MODELS_AT = "model_list_at"
        private const val K_MASK_PERSONAL = "mask_personal"
        private const val K_MASK_NAMES = "mask_names"
        private const val K_SYNC_ENABLED = "sync_enabled"
        private const val K_SYNC_LAST_AT = "sync_last_at"
        private const val K_SYNC_REMOTE = "sync_remote_env"
        private const val K_SYNC_PENDING = "sync_pending_env"
        private const val K_SYNC_PENDING_DELETE = "sync_pending_delete"
        private const val K_SYNC_DISMISSED_AT = "sync_dismissed_at"

        fun effortKey(provider: AiProvider, model: String) = "${provider.id}:$model"

        @Volatile private var instance: AiKeyStore? = null

        fun get(context: Context): AiKeyStore = (instance.also { AiUsage.attach(context) }) ?: synchronized(this) {
            instance ?: AiKeyStore(context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)).also { instance = it }
        }

        /** Lets tests swap in a store with a fake cipher; null goes back to the real one. */
        @androidx.annotation.VisibleForTesting
        fun setForTests(store: AiKeyStore?) { instance = store }

        /** True when the phone has a PIN, pattern or password, which the keystore needs to protect the key. */
        fun isDeviceSecure(context: Context): Boolean =
            (context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceSecure == true
    }
}
