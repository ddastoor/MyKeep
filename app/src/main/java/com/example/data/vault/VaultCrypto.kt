package com.example.data.vault

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encryption for locked (vault) notes.
 *
 * Notes are sealed with a random 256-bit AES "vault key". That key is stored only in wrapped form:
 * encrypted with a key derived from the vault PIN (Argon2id, see [Kdf]), so it can be unwrapped on
 * any device where the PIN is entered, including after a Google Drive sync. Changing devices never
 * re-encrypts notes; only the small wrapped key travels with them.
 *
 * A sealed string is `mkv1:` + Base64(12-byte IV + AES-GCM ciphertext and tag). GCM authenticates
 * the data, so a wrong key or a tampered value fails to open instead of returning garbage.
 * Empty strings are left empty: hiding that a field is blank is not worth the noise.
 */
object VaultCrypto {
    const val PREFIX = "mkv1:"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val KEY_BYTES = 32
    private val random = SecureRandom()

    fun isSealed(value: String?): Boolean = value != null && value.startsWith(PREFIX)

    fun newVaultKey(): SecretKey = SecretKeySpec(ByteArray(KEY_BYTES).also(random::nextBytes), "AES")

    fun newSalt(): String = encode(ByteArray(16).also(random::nextBytes))

    /**
     * The key that wraps the vault key, from the PIN or password. [spec] is a [Kdf] spec (Argon2id
     * with its parameters and salt) or, for keys wrapped before Argon2id, a bare PBKDF2 salt used with
     * [legacyIterations]. Slow on purpose.
     */
    fun deriveWrappingKey(pin: String, spec: String, legacyIterations: Int = Kdf.LEGACY_PBKDF2_ITERATIONS): SecretKey {
        val bytes = Kdf.derive(pin, spec, legacyIterations)
        try {
            return SecretKeySpec(bytes, "AES")
        } finally {
            bytes.fill(0)
        }
    }

    /** A new Argon2id spec (with a fresh salt) to wrap a key under. */
    fun newKdfSpec(): String = Kdf.newSpec()

    fun seal(plain: String, key: SecretKey): String {
        if (plain.isEmpty() || isSealed(plain)) return plain
        return PREFIX + encode(encrypt(plain.toByteArray(Charsets.UTF_8), key))
    }

    /** The plain text of [value], [value] itself when it isn't sealed, or null when [key] can't open it. */
    fun open(value: String, key: SecretKey?): String? {
        if (!isSealed(value)) return value
        if (key == null) return null
        return decrypt(value.removePrefix(PREFIX), key)?.toString(Charsets.UTF_8)
    }

    fun wrapKey(vaultKey: SecretKey, wrappingKey: SecretKey): String =
        PREFIX + encode(encrypt(vaultKey.encoded, wrappingKey))

    fun unwrapKey(wrapped: String, wrappingKey: SecretKey): SecretKey? {
        if (!isSealed(wrapped)) return null
        val bytes = decrypt(wrapped.removePrefix(PREFIX), wrappingKey) ?: return null
        return if (bytes.size == KEY_BYTES) SecretKeySpec(bytes, "AES") else null
    }

    internal fun encrypt(plain: ByteArray, key: SecretKey): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        check(iv.size == IV_BYTES)
        return iv + cipher.doFinal(plain)
    }

    internal fun decrypt(encoded: String, key: SecretKey): ByteArray? = runCatching {
        val data = decode(encoded)
        if (data.size <= IV_BYTES) return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, data, 0, IV_BYTES))
        cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES)
    }.getOrNull()

    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun decode(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)
}
