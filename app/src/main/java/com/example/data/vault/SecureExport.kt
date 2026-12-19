package com.example.data.vault

import com.example.data.preferences.PinHasher
import org.json.JSONObject

/**
 * Password-protected backups readable by both apps (web: web/src/domain/secureExport.ts). The file is JSON:
 * `{"mykeepEncrypted":1,"kdf":"PBKDF2WithHmacSHA256","iterations":120000,"salt":…,"content":"bundle","data":"mkv1:…"}`
 * where data is the Drive sync bundle sealed with AES-256-GCM under a key derived from the password,
 * the same scheme as the vault ([VaultCrypto]).
 */
object SecureExport {
    const val VERSION = 1
    const val MIN_PASSWORD = 6
    const val MIME = "application/json"
    const val FILE_EXTENSION = ".mykeep.json"

    fun encrypt(plain: String, password: String, content: String = "bundle", iterations: Int = PinHasher.ITERATIONS): String {
        require(password.length >= MIN_PASSWORD) { "Use at least $MIN_PASSWORD characters" }
        val salt = VaultCrypto.newSalt()
        val key = VaultCrypto.deriveWrappingKey(password, salt, iterations)
        return JSONObject()
            .put("mykeepEncrypted", VERSION)
            .put("kdf", "PBKDF2WithHmacSHA256")
            .put("iterations", iterations)
            .put("salt", salt)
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
        val iterations = j.optInt("iterations", PinHasher.ITERATIONS).takeIf { it > 0 } ?: PinHasher.ITERATIONS
        val key = VaultCrypto.deriveWrappingKey(password, j.getString("salt"), iterations)
        VaultCrypto.open(data, key)
    }.getOrNull()
}
