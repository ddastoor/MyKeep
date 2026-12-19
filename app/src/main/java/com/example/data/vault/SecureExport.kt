package com.example.data.vault

import android.util.Base64
import org.json.JSONObject

/**
 * Password-protected backups readable by both apps (web: web/src/domain/secureExport.ts). The file is JSON:
 * `{"mykeepEncrypted":1,"kdf":"argon2id","memoryKiB":19456,"iterations":2,"parallelism":1,"salt":…,"content":"bundle","data":"mkv1:…"}`
 * where data is the Drive sync bundle sealed with AES-256-GCM under a key derived from the password,
 * the same scheme as the vault ([VaultCrypto], [Kdf]). Older files say `"kdf":"PBKDF2WithHmacSHA256"`
 * with an iteration count, and still open.
 */
object SecureExport {
    const val VERSION = 1
    const val MIN_PASSWORD = 6
    const val MIME = "application/json"
    const val FILE_EXTENSION = ".mykeep.json"
    const val LEGACY_KDF = "PBKDF2WithHmacSHA256"

    fun encrypt(plain: String, password: String, content: String = "bundle", params: Kdf.Params = Kdf.DEFAULT): String {
        require(password.length >= MIN_PASSWORD) { "Use at least $MIN_PASSWORD characters" }
        val spec = Kdf.newSpec(params)
        val key = VaultCrypto.deriveWrappingKey(password, spec)
        return JSONObject()
            .put("mykeepEncrypted", VERSION)
            .put("kdf", Kdf.ARGON2ID)
            .put("memoryKiB", params.memoryKiB)
            .put("iterations", params.iterations)
            .put("parallelism", params.parallelism)
            .put("salt", spec.substringAfterLast('$'))
            .put("content", content)
            .put("data", VaultCrypto.seal(plain.ifEmpty { "{}" }, key))
            .toString()
    }

    fun isSecureExport(text: String): Boolean = runCatching {
        val j = JSONObject(text)
        j.has("mykeepEncrypted") && j.optString("data").isNotEmpty()
    }.getOrDefault(false)

    /** The plain text, or null when the password is wrong or the file is damaged. */
    fun decrypt(text: String, password: String): String? = runCatching {
        val j = JSONObject(text)
        val data = j.getString("data")
        if (!VaultCrypto.isSealed(data)) return null
        val salt = j.getString("salt")
        val key = when (j.optString("kdf", LEGACY_KDF)) {
            Kdf.ARGON2ID -> {
                val params = Kdf.Params(j.getInt("memoryKiB"), j.getInt("iterations"), j.getInt("parallelism"))
                if (!Kdf.valid(params) || salt.contains('$')) return null
                VaultCrypto.deriveWrappingKey(password, Kdf.format(params, Base64.decode(salt, Base64.NO_WRAP)))
            }
            LEGACY_KDF -> {
                if (salt.contains('$')) return null
                val iterations = j.optInt("iterations", Kdf.LEGACY_PBKDF2_ITERATIONS).takeIf { it > 0 } ?: Kdf.LEGACY_PBKDF2_ITERATIONS
                VaultCrypto.deriveWrappingKey(password, salt, iterations)
            }
            else -> return null
        }
        VaultCrypto.open(data, key)
    }.getOrNull()
}
