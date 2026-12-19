package com.example

import android.util.Base64
import com.example.data.preferences.PinHasher
import com.example.data.vault.Kdf
import com.example.data.vault.SecureExport
import com.example.data.vault.SensitiveNotes
import com.example.data.vault.VaultCrypto
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Argon2id key derivation against testdata/kdf-vectors.json, the vectors the web app checks too
 * (web/src/kdf.test.ts). They were made with the reference Argon2 C library, so passing here and
 * there means both apps derive the same keys from the same password.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class KdfVectorsTest {

    private val vectors: JSONObject by lazy {
        val file = listOf("../testdata/kdf-vectors.json", "testdata/kdf-vectors.json").map(::File).firstOrNull { it.exists() }
            ?: error("testdata/kdf-vectors.json not found from ${File(".").absolutePath}")
        JSONObject(file.readText(Charsets.UTF_8))
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private fun unb64(s: String) = Base64.decode(s, Base64.NO_WRAP)

    @Test fun `argon2id matches the reference implementation`() {
        val list = vectors.getJSONArray("argon2id")
        assertTrue(list.length() >= 4)
        for (i in 0 until list.length()) {
            val v = list.getJSONObject(i)
            val params = Kdf.Params(v.getInt("memoryKiB"), v.getInt("iterations"), v.getInt("parallelism"))
            val password = v.getString("password")
            val salt = unb64(v.getString("salt"))
            assertEquals(password, v.getString("key"), Kdf.argon2id(password.toByteArray(Charsets.UTF_8), salt, params).hex())
            assertEquals(password, v.getString("key"), Kdf.derive(password, Kdf.format(params, salt)).hex())
        }
    }

    @Test fun `legacy PBKDF2 still derives the same keys`() {
        val list = vectors.getJSONArray("pbkdf2")
        for (i in 0 until list.length()) {
            val v = list.getJSONObject(i)
            assertEquals(v.getString("key"), Kdf.derive(v.getString("password"), v.getString("salt"), v.getInt("iterations")).hex())
        }
    }

    @Test fun `opens a vault key wrapped with Argon2id`() {
        val v = vectors.getJSONObject("vault")
        val key = VaultCrypto.unwrapKey(v.getString("wrappedKey"), VaultCrypto.deriveWrappingKey(v.getString("pin"), v.getString("keySalt")))
        assertEquals(v.getString("plain"), VaultCrypto.open(v.getString("sealed"), key))
        assertNull(VaultCrypto.unwrapKey(v.getString("wrappedKey"), VaultCrypto.deriveWrappingKey("0000", v.getString("keySalt"))))
        assertTrue(Kdf.isCurrent(v.getString("keySalt")))
    }

    @Test fun `opens sensitive notes protected with Argon2id and with PBKDF2`() = runBlocking {
        for (name in listOf("sensitive", "legacySensitive")) {
            val v = vectors.getJSONObject(name)
            val key = SensitiveNotes.open(v.getString("stored"), v.getString("password"))
            assertEquals(name, v.getString("plain"), VaultCrypto.open(v.getString("sealed"), key))
            assertNull(SensitiveNotes.open(v.getString("stored"), "wrong!"))
        }
        assertFalse(SensitiveNotes.needsRewrap(vectors.getJSONObject("sensitive").getString("stored")))
        assertTrue(SensitiveNotes.needsRewrap(vectors.getJSONObject("legacySensitive").getString("stored")))
    }

    @Test fun `opens password-protected exports made with Argon2id and with PBKDF2`() {
        for (name in listOf("secureExport", "legacySecureExport")) {
            val v = vectors.getJSONObject(name)
            assertEquals(name, v.getString("plain"), SecureExport.decrypt(v.getString("file"), v.getString("password")))
            assertNull(SecureExport.decrypt(v.getString("file"), "wrong password"))
        }
    }

    @Test fun `PIN hashes match, in the new and the previous format`() {
        val v = vectors.getJSONObject("pinHash")
        val pin = v.getString("pin")
        val salt = v.getString("saltHex")
        assertEquals(v.getString("hash"), PinHasher.hash(pin, salt))
        assertTrue(PinHasher.verify(pin, salt, v.getString("hash")))
        assertFalse(PinHasher.verify("135791", salt, v.getString("hash")))
        assertEquals(v.getString("pbkdf2Hash"), PinHasher.hashPbkdf2(pin, salt))
        assertTrue(PinHasher.verify(pin, salt, v.getString("pbkdf2Hash")))
        assertTrue(PinHasher.needsUpgrade(v.getString("pbkdf2Hash")))
        assertFalse(PinHasher.needsUpgrade(v.getString("hash")))
    }

    @Test fun `specs are formatted the same way as on the web and bad ones are refused`() {
        val spec = Kdf.newSpec()
        assertTrue(spec, Regex("argon2id\\\$v=19\\\$m=19456,t=2,p=1\\\$[A-Za-z0-9+/]{22}==").matches(spec))
        assertTrue(Kdf.isCurrent(spec))
        assertFalse(Kdf.isCurrent(Kdf.newSpec(Kdf.Params(64, 1, 1))))
        assertFalse(Kdf.isCurrent("DkWh3XAh5wG+eJxOQkQTzw=="))
        assertTrue(Kdf.parse("DkWh3XAh5wG+eJxOQkQTzw==") is Kdf.Spec.Pbkdf2)
        for (bad in listOf(
            "argon2id\$v=16\$m=19456,t=2,p=1\$AAAA", "argon2id\$v=19\$m=99999999,t=2,p=1\$AAAA",
            "argon2id\$v=19\$m=19456,t=-2,p=1\$AAAA", "argon2id\$v=19\$m=19456,t=+2,p=1\$AAAA",
            "argon2i\$v=19\$m=19456,t=2,p=1\$AAAA", "argon2id\$v=19\$m=19456\$AAAA",
        )) {
            assertNull(bad, Kdf.parse(bad))
            try { Kdf.derive("x", bad); fail(bad) } catch (_: IllegalArgumentException) {}
        }
    }
}
