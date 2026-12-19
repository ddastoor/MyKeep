package com.example

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.data.preferences.PinHasher
import com.example.data.preferences.PinLockoutPolicy
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.preferences.VaultKeyMaterial
import com.example.data.vault.Kdf
import com.example.data.vault.VaultCrypto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VaultPinSecurityTest {

    private lateinit var dir: File
    private lateinit var scope: CoroutineScope
    private lateinit var prefs: UserPreferencesRepository
    private lateinit var store: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("vault").toFile()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        store = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "p.preferences_pb") })
        prefs = UserPreferencesRepository(store)
    }

    @After
    fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    @Test
    fun `new PINs are stored as Argon2id, never as a fast hash or plaintext`() = runBlocking {
        prefs.setVaultPin("4821")
        val stored = store.data.first()[stringPreferencesKey("vault_pin_hash")]!!
        assertTrue(stored, stored.startsWith("argon2id\$v=19\$m=19456,t=2,p=1\$"))
        assertFalse(PinHasher.needsUpgrade(stored))
        assertFalse(stored.contains("4821"))
        assertTrue(prefs.verifyVaultPin("4821"))
        assertFalse(prefs.verifyVaultPin("4822"))
    }

    @Test
    fun `legacy SHA-256 PINs still unlock and are upgraded to Argon2id`() = runBlocking {
        val salt = "00112233445566778899aabbccddeeff"
        val legacy = MessageDigest.getInstance("SHA-256").digest("$salt:1234".toByteArray())
            .joinToString("") { "%02x".format(it) }
        store.edit {
            it[stringPreferencesKey("vault_pin_salt")] = salt
            it[stringPreferencesKey("vault_pin_hash")] = legacy
        }
        assertTrue(prefs.verifyVaultPin("1234"))
        val upgraded = store.data.first()[stringPreferencesKey("vault_pin_hash")]!!
        assertTrue(upgraded.startsWith("argon2id$"))
        assertTrue(prefs.verifyVaultPin("1234"))
    }

    @Test
    fun `PBKDF2 PINs still unlock and are upgraded to Argon2id`() = runBlocking {
        val salt = "00112233445566778899aabbccddeeff"
        store.edit {
            it[stringPreferencesKey("vault_pin_salt")] = salt
            it[stringPreferencesKey("vault_pin_hash")] = PinHasher.hashPbkdf2("1234", salt)
        }
        assertFalse(prefs.verifyVaultPin("4321"))
        assertTrue(store.data.first()[stringPreferencesKey("vault_pin_hash")]!!.startsWith("pbkdf2-sha256$"))
        assertTrue(prefs.verifyVaultPin("1234"))
        val upgraded = store.data.first()[stringPreferencesKey("vault_pin_hash")]!!
        assertTrue(upgraded.startsWith("argon2id$"))
        assertTrue(prefs.verifyVaultPin("1234"))
        assertFalse(prefs.verifyVaultPin("4321"))
    }

    @Test
    fun `a PBKDF2-wrapped vault key is re-wrapped with Argon2id on unlock, same key`() = runBlocking {
        val salt = VaultCrypto.newSalt()
        val key = VaultCrypto.newVaultKey()
        val oldWrapped = VaultCrypto.wrapKey(key, VaultCrypto.deriveWrappingKey("2468", salt))
        prefs.adoptVaultKeyMaterial(VaultKeyMaterial(salt, oldWrapped))
        assertNull(prefs.openVaultKey("1357"))
        assertEquals(salt, prefs.vaultKeyMaterial()!!.salt)
        val opened = prefs.openVaultKey("2468")!!
        assertArrayEquals(key.encoded, opened.encoded)
        val now = prefs.vaultKeyMaterial()!!
        assertTrue(now.salt, now.salt.startsWith("argon2id\$v=19\$m=19456,t=2,p=1\$"))
        assertTrue(Kdf.isCurrent(now.salt))
        assertArrayEquals(key.encoded, VaultCrypto.unwrapKey(now.wrappedKey, VaultCrypto.deriveWrappingKey("2468", now.salt))!!.encoded)
        // Already current: unlocking again leaves it alone.
        prefs.openVaultKey("2468")
        assertEquals(now, prefs.vaultKeyMaterial())
    }

    @Test
    fun `setting the PIN on a device with a synced PBKDF2 vault key re-wraps it`() = runBlocking {
        val salt = VaultCrypto.newSalt()
        val key = VaultCrypto.newVaultKey()
        prefs.adoptVaultKeyMaterial(VaultKeyMaterial(salt, VaultCrypto.wrapKey(key, VaultCrypto.deriveWrappingKey("2468", salt))))
        val opened = prefs.setVaultPin("2468")
        assertArrayEquals(key.encoded, opened.encoded)
        assertTrue(Kdf.isCurrent(prefs.vaultKeyMaterial()!!.salt))
    }

    @Test
    fun `five wrong PINs lock the vault, even against the right PIN, until the lockout ends`() = runBlocking {
        prefs.setVaultPin("2580")
        val t0 = 1_000_000L
        repeat(PinLockoutPolicy.FREE_ATTEMPTS) { assertFalse(prefs.verifyVaultPin("0000", now = t0)) }
        assertEquals(30_000L, prefs.vaultLockoutRemainingMillis(now = t0))
        assertFalse("locked out: correct PIN must not be checked", prefs.verifyVaultPin("2580", now = t0 + 1_000))
        assertTrue(prefs.verifyVaultPin("2580", now = t0 + 30_001))
        assertEquals(0L, prefs.vaultLockoutRemainingMillis(now = t0 + 30_001))
    }

    @Test
    fun `lockout doubles per extra miss and caps at one hour`() {
        assertEquals(0L, PinLockoutPolicy.lockoutMillisAfter(4))
        assertEquals(30_000L, PinLockoutPolicy.lockoutMillisAfter(5))
        assertEquals(60_000L, PinLockoutPolicy.lockoutMillisAfter(6))
        assertEquals(3_600_000L, PinLockoutPolicy.lockoutMillisAfter(50))
    }
}
