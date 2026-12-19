package com.example.data.vault

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * Wraps the vault key with a key that lives in the Android Keystore and can't leave this device,
 * so fingerprint unlock can open the vault without the PIN. Returns null wherever the keystore
 * isn't available; the caller then asks for the PIN instead.
 */
object DeviceKeyWrapper {
    private const val ALIAS = "mykeep_vault_device_key"
    private const val PROVIDER = "AndroidKeyStore"

    fun wrap(vaultKey: SecretKey): String? = runCatching {
        VaultCrypto.PREFIX + Base64.encodeToString(VaultCrypto.encrypt(vaultKey.encoded, deviceKey()), Base64.NO_WRAP)
    }.getOrNull()

    fun unwrap(wrapped: String): SecretKey? = runCatching {
        if (!VaultCrypto.isSealed(wrapped)) return null
        val bytes = VaultCrypto.decrypt(wrapped.removePrefix(VaultCrypto.PREFIX), deviceKey()) ?: return null
        SecretKeySpec(bytes, "AES")
    }.getOrNull()

    private fun deviceKey(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }
}
