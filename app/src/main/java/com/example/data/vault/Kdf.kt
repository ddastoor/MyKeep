package com.example.data.vault

import android.util.Base64
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Password and PIN key derivation, shared byte for byte with the web app (web/src/kdf.ts).
 *
 * Every key derived from a password carries a "KDF spec" that says how it was made, kept where the
 * salt used to be (the vault's key salt, a sensitive note's `<spec>|<wrapped key>`):
 *  - `argon2id$v=19$m=<KiB>,t=<passes>,p=<lanes>$<Base64 salt>`: Argon2id (version 1.3), 32-byte output.
 *  - a bare Base64 salt (no `$`, which Base64 never contains): the original PBKDF2-HMAC-SHA256 with
 *    [LEGACY_PBKDF2_ITERATIONS] iterations. Still read, and replaced on the next successful unlock.
 *
 * Passwords are always UTF-8. Test vectors shared with the web app: testdata/kdf-vectors.json.
 */
object Kdf {
    const val ARGON2ID = "argon2id"
    const val LEGACY_PBKDF2_ITERATIONS = 120_000
    const val KEY_BYTES = 32
    private const val SALT_BYTES = 16
    private const val VERSION = 19 // Argon2 v1.3 (0x13)

    /** Argon2id cost. [memoryKiB] is in KiB, [iterations] is the number of passes, [parallelism] the lanes. */
    data class Params(val memoryKiB: Int, val iterations: Int, val parallelism: Int) {
        fun isAtLeast(other: Params) =
            memoryKiB >= other.memoryKiB && iterations >= other.iterations && parallelism >= other.parallelism
    }

    /**
     * OWASP's first recommended Argon2id setting (19 MiB, 2 passes, 1 lane): about a quarter of a
     * second on a mid-range phone, and each guess costs an attacker 19 MiB of memory.
     */
    val DEFAULT = Params(memoryKiB = 19_456, iterations = 2, parallelism = 1)

    /** Rejects absurd costs from a damaged or hostile file before they allocate gigabytes. */
    private val MAX = Params(memoryKiB = 1_048_576, iterations = 64, parallelism = 16)

    private val random = SecureRandom()

    sealed interface Spec {
        data class Argon2id(val params: Params, val salt: ByteArray) : Spec
        data class Pbkdf2(val salt: ByteArray, val iterations: Int) : Spec
    }

    /** A fresh spec with a new random salt and the current parameters. */
    fun newSpec(params: Params = DEFAULT): String =
        format(params, ByteArray(SALT_BYTES).also(random::nextBytes))

    fun format(params: Params, salt: ByteArray): String =
        "$ARGON2ID\$v=$VERSION\$m=${params.memoryKiB},t=${params.iterations},p=${params.parallelism}\$${b64(salt)}"

    /** The spec in [text], or null when it can't be read. A bare salt is the legacy PBKDF2 one. */
    fun parse(text: String, legacyIterations: Int = LEGACY_PBKDF2_ITERATIONS): Spec? = runCatching {
        if (!text.contains('$')) return Spec.Pbkdf2(unb64(text), legacyIterations)
        val parts = text.split('$')
        if (parts.size != 4 || parts[0] != ARGON2ID || parts[1] != "v=$VERSION") return null
        val params = parseParams(parts[2]) ?: return null
        Spec.Argon2id(params, unb64(parts[3]))
    }.getOrNull()

    /** `m=…,t=…,p=…`, or null when malformed or out of range. */
    fun parseParams(text: String): Params? {
        val digits = Regex("\\d{1,9}")
        val map = text.split(',').associate { kv ->
            kv.substringBefore('=') to kv.substringAfter('=', "").takeIf { digits.matches(it) }?.toInt()
        }
        val p = Params(map["m"] ?: return null, map["t"] ?: return null, map["p"] ?: return null)
        return p.takeIf { valid(it) }
    }

    fun valid(p: Params): Boolean =
        p.parallelism in 1..MAX.parallelism && p.iterations in 1..MAX.iterations &&
            p.memoryKiB in 8 * p.parallelism..MAX.memoryKiB

    /** True when [spec] is Argon2id at least as strong as [DEFAULT]; anything else is re-wrapped on unlock. */
    fun isCurrent(spec: String): Boolean {
        val s = parse(spec) as? Spec.Argon2id ?: return false
        return s.params.isAtLeast(DEFAULT)
    }

    /** The 32-byte key [password] gives under [spec]. Throws on an unreadable spec. */
    fun derive(password: String, spec: String, legacyIterations: Int = LEGACY_PBKDF2_ITERATIONS): ByteArray =
        when (val s = parse(spec, legacyIterations) ?: throw IllegalArgumentException("Unknown key format")) {
            is Spec.Argon2id -> argon2id(password.toByteArray(Charsets.UTF_8), s.salt, s.params)
            is Spec.Pbkdf2 -> pbkdf2(password, s.salt, s.iterations)
        }

    fun argon2id(password: ByteArray, salt: ByteArray, params: Params, length: Int = KEY_BYTES): ByteArray {
        require(valid(params)) { "Bad Argon2 parameters" }
        val generator = Argon2BytesGenerator()
        generator.init(
            Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withMemoryAsKB(params.memoryKiB)
                .withIterations(params.iterations)
                .withParallelism(params.parallelism)
                .withSalt(salt)
                .build()
        )
        val out = ByteArray(length)
        try {
            generator.generateBytes(password, out)
        } finally {
            password.fill(0)
        }
        return out
    }

    /** PBKDF2-HMAC-SHA256; Java encodes the password as UTF-8, as WebCrypto does. */
    fun pbkdf2(password: String, salt: ByteArray, iterations: Int, length: Int = KEY_BYTES): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, length * 8)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun b64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun unb64(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)
}
