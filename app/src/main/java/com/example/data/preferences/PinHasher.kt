package com.example.data.preferences

import java.security.MessageDigest
import com.example.data.vault.Kdf

/**
 * Vault PIN hashing. A 4–6 digit PIN has at most a million values, so a single fast SHA-256 (the
 * original scheme) can be brute-forced from a copied preferences file in well under a second.
 * Argon2id (see [Kdf]) makes each guess cost tens of megabytes of memory and real time, which is
 * what slows down GPU and ASIC cracking.
 *
 * Stored formats, newest first; the older two are still accepted and upgraded after a correct PIN:
 *  - `argon2id$v=19$m=<KiB>,t=<passes>,p=<lanes>$<hex>` (salt: the per-install hex salt as UTF-8)
 *  - `pbkdf2-sha256$<iterations>$<hex>`
 *  - legacy `sha256("<salt>:<pin>")` hex digest
 */
object PinHasher {
    /** PBKDF2 iterations of the previous format, still verified. */
    const val ITERATIONS = Kdf.LEGACY_PBKDF2_ITERATIONS
    private const val PBKDF2_PREFIX = "pbkdf2-sha256"
    private const val ARGON2_PREFIX = "${Kdf.ARGON2ID}\$v=19\$"

    fun hash(pin: String, saltHex: String, params: Kdf.Params = Kdf.DEFAULT): String {
        val bytes = Kdf.argon2id(pin.toByteArray(Charsets.UTF_8), saltHex.toByteArray(Charsets.UTF_8), params)
        return "${ARGON2_PREFIX}m=${params.memoryKiB},t=${params.iterations},p=${params.parallelism}\$${bytes.toHex()}"
    }

    /** The previous PBKDF2 format, kept so stored hashes can be checked (and for tests). */
    fun hashPbkdf2(pin: String, saltHex: String, iterations: Int = ITERATIONS): String {
        val bytes = Kdf.pbkdf2(pin, saltHex.toByteArray(Charsets.UTF_8), iterations)
        return "$PBKDF2_PREFIX\$$iterations\$${bytes.toHex()}"
    }

    /** Constant-time check of [pin] against a stored hash in any of the formats. */
    fun verify(pin: String, saltHex: String, stored: String): Boolean {
        val candidate = when {
            stored.startsWith(ARGON2_PREFIX) -> {
                val params = Kdf.parseParams(stored.split('$').getOrNull(2) ?: return false) ?: return false
                hash(pin, saltHex, params)
            }
            stored.startsWith("$PBKDF2_PREFIX\$") -> {
                val iterations = stored.split('$').getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 } ?: return false
                hashPbkdf2(pin, saltHex, iterations)
            }
            else -> legacySha256("$saltHex:$pin")
        }
        return MessageDigest.isEqual(candidate.toByteArray(Charsets.UTF_8), stored.toByteArray(Charsets.UTF_8))
    }

    /** True for the pre-PBKDF2 SHA-256 format. */
    fun isLegacy(stored: String): Boolean = !stored.startsWith(ARGON2_PREFIX) && !stored.startsWith("$PBKDF2_PREFIX\$")

    /** True when [stored] isn't Argon2id at the current cost, so it's re-hashed after a correct PIN. */
    fun needsUpgrade(stored: String): Boolean {
        if (!stored.startsWith(ARGON2_PREFIX)) return true
        val params = Kdf.parseParams(stored.split('$').getOrNull(2) ?: return true) ?: return true
        return !params.isAtLeast(Kdf.DEFAULT)
    }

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
