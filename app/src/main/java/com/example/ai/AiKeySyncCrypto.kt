package com.example.ai

import com.example.data.vault.Kdf
import com.example.data.vault.VaultCrypto
import org.json.JSONObject

/** Plaintext AI configuration sealed inside [AiKeySyncEnvelope.ciphertext]. */
data class AiKeySyncPayload(
    val provider: AiProvider,
    val apiKey: String,
    val backupKey: String? = null,
    val model: String = "",
    val efforts: Map<String, String> = emptyMap(),
    val serperKey: String? = null,
    val savedAt: Long = 0L,
)

/**
 * Zero-knowledge JSON envelope stored in a dedicated Google Drive appDataFolder file
 * (`mykeep_ai_key.enc.json`), byte-for-byte compatible with Web (`web/src/ai/keySync.ts`).
 */
data class AiKeySyncEnvelope(
    val schemaVersion: Int = SCHEMA_VERSION,
    val provider: AiProvider,
    val updatedAt: Long,
    val updatedBy: String,
    val kdf: String,
    val ciphertext: String,
) {
    fun toJsonObject(): JSONObject = JSONObject()
        .put("schemaVersion", schemaVersion)
        .put("provider", provider.id)
        .put("updatedAt", updatedAt)
        .put("updatedBy", updatedBy)
        .put("kdf", kdf)
        .put("ciphertext", ciphertext)

    fun toJsonString(): String = toJsonObject().toString()

    companion object {
        const val SCHEMA_VERSION = 1

        fun fromJsonString(raw: String?): AiKeySyncEnvelope? {
            if (raw.isNullOrBlank()) return null
            return runCatching { fromJsonObject(JSONObject(raw)) }.getOrNull()
        }

        fun fromJsonObject(obj: JSONObject?): AiKeySyncEnvelope? {
            if (obj == null) return null
            if (obj.optInt("schemaVersion", -1) != SCHEMA_VERSION) return null
            val providerId = obj.optString("provider", "")
            val provider = AiProvider.entries.firstOrNull { it.id == providerId } ?: return null
            val updatedAt = obj.optLong("updatedAt", 0L)
            if (updatedAt <= 0L) return null
            val kdfSpec = obj.optString("kdf", "")
            val parsedSpec = Kdf.parse(kdfSpec)
            if (parsedSpec !is Kdf.Spec.Argon2id) return null
            val ciphertext = obj.optString("ciphertext", "")
            if (!VaultCrypto.isSealed(ciphertext)) return null
            return AiKeySyncEnvelope(
                schemaVersion = SCHEMA_VERSION,
                provider = provider,
                updatedAt = updatedAt,
                updatedBy = obj.optString("updatedBy", "").take(120),
                kdf = kdfSpec,
                ciphertext = ciphertext,
            )
        }
    }
}

/**
 * End-to-end encryption for synced AI keys using MyKeep's shared Argon2id ([Kdf]) and AES-256-GCM
 * ([VaultCrypto], `mkv1:` prefix). Byte-for-byte compatible with `web/src/ai/keySync.ts`.
 * Shared cross-platform test vector: `testdata/ai-key-sync-vector.json`.
 */
object AiKeySyncCrypto {
    const val DRIVE_FILE_NAME = "mykeep_ai_key.enc.json"
    const val MIN_PASSPHRASE_LENGTH = 8

    fun seal(
        payload: AiKeySyncPayload,
        passphrase: String,
        updatedBy: String,
        params: Kdf.Params = Kdf.DEFAULT,
        updatedAt: Long = System.currentTimeMillis(),
    ): AiKeySyncEnvelope {
        require(passphrase.length >= MIN_PASSPHRASE_LENGTH) {
            "Use at least $MIN_PASSPHRASE_LENGTH characters for your AI sync passphrase."
        }
        val cleanKey = payload.apiKey.trim()
        require(cleanKey.isNotEmpty()) { "API key is empty." }

        val effortsJson = JSONObject()
        payload.efforts.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) effortsJson.put(k, v.trim())
        }
        val inner = JSONObject()
            .put("v", 1)
            .put("provider", payload.provider.id)
            .put("apiKey", cleanKey)
            .put("backupKey", payload.backupKey?.trim()?.takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("model", payload.model.trim())
            .put("efforts", effortsJson)
            .put("serperKey", payload.serperKey?.trim()?.takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("savedAt", if (payload.savedAt > 0L) payload.savedAt else updatedAt)

        val spec = Kdf.newSpec(params)
        val key = VaultCrypto.deriveWrappingKey(passphrase, spec)
        val ciphertext = VaultCrypto.seal(inner.toString(), key)
        check(VaultCrypto.isSealed(ciphertext)) { "Failed to encrypt AI key envelope." }

        return AiKeySyncEnvelope(
            schemaVersion = AiKeySyncEnvelope.SCHEMA_VERSION,
            provider = payload.provider,
            updatedAt = updatedAt,
            updatedBy = updatedBy.trim().take(120),
            kdf = spec,
            ciphertext = ciphertext,
        )
    }

    /**
     * Decrypts [envelope] with [passphrase]. Returns null on wrong passphrase, tampered ciphertext,
     * non-Argon2id KDF, malformed JSON, or outer/inner provider mismatch.
     */
    fun open(envelope: AiKeySyncEnvelope, passphrase: String): AiKeySyncPayload? {
        if (passphrase.isEmpty()) return null
        if (envelope.schemaVersion != AiKeySyncEnvelope.SCHEMA_VERSION) return null
        if (!VaultCrypto.isSealed(envelope.ciphertext)) return null
        val spec = Kdf.parse(envelope.kdf) as? Kdf.Spec.Argon2id ?: return null
        if (!Kdf.valid(spec.params)) return null
        return runCatching {
            val key = VaultCrypto.deriveWrappingKey(passphrase, envelope.kdf)
            val plain = VaultCrypto.open(envelope.ciphertext, key) ?: return null
            val obj = JSONObject(plain)
            if (obj.optInt("v", -1) != 1) return null
            val innerProviderId = obj.optString("provider", "")
            val innerProvider = AiProvider.entries.firstOrNull { it.id == innerProviderId } ?: return null
            if (innerProvider != envelope.provider) return null
            val apiKey = obj.optString("apiKey", "").trim()
            if (apiKey.isEmpty()) return null
            val backupKey = if (obj.isNull("backupKey")) null else obj.optString("backupKey", "").trim().takeIf { it.isNotEmpty() }
            val serperKey = if (obj.isNull("serperKey")) null else obj.optString("serperKey", "").trim().takeIf { it.isNotEmpty() }
            val effortsObj = obj.optJSONObject("efforts")
            val efforts = buildMap {
                if (effortsObj != null) {
                    effortsObj.keys().forEach { k ->
                        val v = effortsObj.optString(k, "").trim()
                        if (k.isNotBlank() && v.isNotEmpty()) put(k, v)
                    }
                }
            }
            AiKeySyncPayload(
                provider = innerProvider,
                apiKey = apiKey,
                backupKey = backupKey,
                model = obj.optString("model", "").trim(),
                efforts = efforts,
                serperKey = serperKey,
                savedAt = obj.optLong("savedAt", envelope.updatedAt).takeIf { it > 0L } ?: envelope.updatedAt,
            )
        }.getOrNull()
    }
}
