package com.example

import com.example.data.vault.VaultCrypto
import com.example.data.vault.VaultRecovery
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The vault recovery kit, including the vector the web app made (testdata/vault-recovery-vector.json). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VaultRecoveryTest {
    @Test fun `codes use the shared alphabet and normalise`() {
        val code = VaultRecovery.newCode()
        assertTrue(code, Regex("^([A-HJ-NP-Z2-9]{4}-){5}[A-HJ-NP-Z2-9]{4}$").matches(code))
        assertEquals(code.replace("-", ""), VaultRecovery.normalize(code.lowercase().replace('-', ' ')))
        assertNull(VaultRecovery.normalize("ABCD-EFGH"))
        assertNull(VaultRecovery.normalize("O".repeat(24)))
    }

    @Test fun `opens the vault key and rejects other codes`() {
        val key = VaultCrypto.newVaultKey()
        val code = VaultRecovery.newCode()
        val m = VaultRecovery.wrap(key, code, now = 5L)
        assertEquals(5L, m.createdAt)
        val opened = VaultRecovery.open(m, code.lowercase())
        assertNotNull(opened)
        assertEquals("secret", VaultCrypto.open(VaultCrypto.seal("secret", key), opened))
        assertNull(VaultRecovery.open(m, VaultRecovery.newCode()))
    }

    @Test fun `opens the kit the web app made`() {
        val file = listOf("../testdata/vault-recovery-vector.json", "testdata/vault-recovery-vector.json").map(::File).first { it.exists() }
        val v = JSONObject(file.readText())
        val key = VaultRecovery.open(VaultRecovery.Material(v.getString("recoverySalt"), v.getString("recoveryWrappedKey"), 0L), v.getString("code"))
        assertEquals(v.getString("plain"), VaultCrypto.open(v.getString("sealed"), key))
    }
}
