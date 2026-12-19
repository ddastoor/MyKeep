package com.example.data.vault

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.crypto.SecretKey

/**
 * Sensitive notes have their own password, separate from the vault PIN. Each one is encrypted with
 * its own random key, stored on the note wrapped by a key derived from that password, so the
 * password works on any device the note syncs to and two notes can have different passwords.
 *
 * Stored form (notes.sensitiveKey): `<kdf spec>|<wrapped key>`, where the spec is Argon2id with its
 * parameters and salt, or a bare salt for notes protected before Argon2id (PBKDF2, see [Kdf]).
 */
object SensitiveNotes {
    const val MIN_PASSWORD_LENGTH = 4

    data class Protection(val stored: String, val key: SecretKey)

    /** A new key for a note, protected by [password]. */
    suspend fun protect(password: String): Protection = withContext(Dispatchers.Default) {
        require(password.length >= MIN_PASSWORD_LENGTH) { "Password too short" }
        val key = VaultCrypto.newVaultKey()
        Protection(wrap(key, password), key)
    }

    /** The note's key, or null when [password] is wrong. */
    suspend fun open(stored: String, password: String): SecretKey? = withContext(Dispatchers.Default) {
        val spec = stored.substringBefore('|', "")
        val wrapped = stored.substringAfter('|', "")
        if (spec.isEmpty() || wrapped.isEmpty()) return@withContext null
        runCatching { VaultCrypto.unwrapKey(wrapped, VaultCrypto.deriveWrappingKey(password, spec)) }.getOrNull()
    }

    /** True when [stored] was wrapped with an older KDF and should be re-wrapped once opened. */
    fun needsRewrap(stored: String): Boolean = !Kdf.isCurrent(stored.substringBefore('|', ""))

    /** The same [key] wrapped again under [password] with the current KDF. The note's text is untouched. */
    suspend fun rewrap(key: SecretKey, password: String): String = withContext(Dispatchers.Default) { wrap(key, password) }

    private fun wrap(key: SecretKey, password: String): String {
        val spec = VaultCrypto.newKdfSpec()
        return "$spec|${VaultCrypto.wrapKey(key, VaultCrypto.deriveWrappingKey(password, spec))}"
    }
}
