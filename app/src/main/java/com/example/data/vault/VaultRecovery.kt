package com.example.data.vault

import java.security.SecureRandom
import javax.crypto.SecretKey

/**
 * The vault recovery kit: a printable code that opens the vault when the PIN is forgotten. The
 * vault key is wrapped a second time under a key derived (Argon2id, [Kdf]) from the code, exactly
 * like the PIN copy, so the code itself is never stored. Same alphabet, length and derivation as
 * the web app (web/src/vault.ts); shared vector in testdata/vault-recovery-vector.json.
 */
object VaultRecovery {
    /** 32 letters and digits without look-alikes (no 0, O, 1, I). */
    const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    /** 24 characters = 120 random bits, printed in 6 groups of 4. */
    const val LENGTH = 24

    data class Material(val salt: String, val wrappedKey: String, val createdAt: Long)

    private val random = SecureRandom()

    /** A fresh random code, formatted "ABCD-EFGH-…". */
    fun newCode(): String {
        val bytes = ByteArray(LENGTH).also(random::nextBytes)
        // 256 is a multiple of 32, so the low 5 bits of each byte are unbiased.
        return format(String(CharArray(LENGTH) { ALPHABET[bytes[it].toInt() and 31] }))
    }

    fun format(code: String): String = code.chunked(4).joinToString("-")

    /** The code as typed, without case, spaces or dashes; null when it can't be a recovery code. */
    fun normalize(input: String): String? {
        val s = input.uppercase().filterNot { it.isWhitespace() || it == '-' }
        if (s.length != LENGTH || s.any { it !in ALPHABET }) return null
        return s
    }

    fun wrap(vaultKey: SecretKey, code: String, now: Long = System.currentTimeMillis()): Material {
        val norm = requireNotNull(normalize(code)) { "Not a recovery code" }
        val spec = VaultCrypto.newKdfSpec()
        return Material(spec, VaultCrypto.wrapKey(vaultKey, VaultCrypto.deriveWrappingKey(norm, spec)), now)
    }

    /** The vault key, or null when the code is wrong. */
    fun open(material: Material, code: String): SecretKey? {
        val norm = normalize(code) ?: return null
        return runCatching { VaultCrypto.unwrapKey(material.wrappedKey, VaultCrypto.deriveWrappingKey(norm, material.salt)) }.getOrNull()
    }
}
