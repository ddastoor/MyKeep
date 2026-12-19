package com.example.data.preferences

import java.security.MessageDigest
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Vault PIN hashing. A 4–6 digit PIN has at most a million values, so a single fast SHA-256 (the
 * original scheme) can be brute-forced from a copied preferences file in well under a second.
 * PBKDF2-HMAC-SHA256 with a per-install salt makes each guess cost ~100k hash rounds.
 *
 * Stored format: `pbkdf2-sha256$<iterations>$<hex>`. Anything else is the legacy
 * `sha256("<salt>:<pin>")` hex digest, which is still accepted once and then upgraded.
 */
object PinHasher {
    const val ITERATIONS = 120_000
    private const val PREFIX = "pbkdf2-sha256"
    private const val KEY_BITS = 256

    fun hash(pin: String, saltHex: String, iterations: Int = ITERATIONS): String {
        val spec = PBEKeySpec(pin.toCharArray(), saltHex.toByteArray(Charsets.UTF_8), iterations, KEY_BITS)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return "$PREFIX$$iterations$${bytes.toHex()}"
        } finally {
            spec.clearPassword()
        }
    }

    /** Constant-time check of [pin] against a stored hash in either format. */
    fun verify(pin: String, saltHex: String, stored: String): Boolean {
        val candidate = if (isLegacy(stored)) {
            legacySha256("$saltHex:$pin")
        } else {
            val iterations = stored.split('$').getOrNull(1)?.toIntOrNull() ?: return false
            hash(pin, saltHex, iterations)
        }
        return MessageDigest.isEqual(candidate.toByteArray(Charsets.UTF_8), stored.toByteArray(Charsets.UTF_8))
    }

    fun isLegacy(stored: String): Boolean = !stored.startsWith("$PREFIX$")

    private fun legacySha256(input: String): String =
        MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8)).toHex()

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}

/**
 * Lockout after repeated wrong PINs: 5 free attempts, then 30s, doubling per further miss, capped
 * at one hour. Pure function so it can be unit tested without a clock.
 */
object PinLockoutPolicy {
    const val FREE_ATTEMPTS = 5
    private const val BASE_MILLIS = 30_000L
    private const val MAX_MILLIS = 60 * 60_000L

    fun lockoutMillisAfter(failedAttempts: Int): Long {
        if (failedAttempts < FREE_ATTEMPTS) return 0L
        val doublings = (failedAttempts - FREE_ATTEMPTS).coerceAtMost(10)
        return (BASE_MILLIS shl doublings).coerceAtMost(MAX_MILLIS)
    }
}
