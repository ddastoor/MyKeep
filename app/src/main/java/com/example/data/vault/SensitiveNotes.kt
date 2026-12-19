package com.example.data.vault

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.crypto.SecretKey

/**
 * Sensitive notes have their own password, separate from the vault PIN. Each one is encrypted with
 * its own random key, stored on the note wrapped by a key derived from that password, so the
 * password works on any device the note syncs to and two notes can have different passwords.
 *
 * Stored form (notes.sensitiveKey): `<salt>|<wrapped key>`.
 */
object SensitiveNotes {
    const val MIN_PASSWORD_LENGTH = 4

    data class Protection(val stored: String, val key: SecretKey)

    /** A new key for a note, protected by [password]. */
    suspend fun protect(password: String): Protection = withContext(Dispatchers.Default) {
        require(password.length >= MIN_PASSWORD_LENGTH) { "Password too short" }
        val key = VaultCrypto.newVaultKey()
        val salt = VaultCrypto.newSalt()
        val wrapped = VaultCrypto.wrapKey(key, VaultCrypto.deriveWrappingKey(password, salt))
        Protection("$salt|$wrapped", key)
    }

    /** The note's key, or null when [password] is wrong. */
    suspend fun open(stored: String, password: String): SecretKey? = withContext(Dispatchers.Default) {
        val salt = stored.substringBefore('|', "")
        val wrapped = stored.substringAfter('|', "")
        if (salt.isEmpty() || wrapped.isEmpty()) return@withContext null
        runCatching { VaultCrypto.unwrapKey(wrapped, VaultCrypto.deriveWrappingKey(password, salt)) }.getOrNull()
    }
}
