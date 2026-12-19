package com.bpak.vpn.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM encrypted on-device vault backed by Android Keystore.
 * Imported credentials, private keys and full raw configurations are ONLY ever
 * written through this class; nothing sensitive is placed in SharedPreferences,
 * logcat, backups or exported diagnostic reports.
 */
class SecureStore(context: Context) {
    private val dir = File(context.filesDir, "vault").apply { mkdirs() }
    private val keyAlias = "bpak_vpn_vault_v1"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    fun put(name: String, plaintext: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val encoded = "v1." + Base64.encodeToString(iv, Base64.NO_WRAP) + "." +
            Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        val tmp = File(dir, "$name.tmp")
        tmp.writeText(encoded)
        if (!tmp.renameTo(File(dir, name))) throw IllegalStateException("Unable to persist encrypted vault entry")
    }

    fun get(name: String): String? {
        val file = File(dir, name)
        if (!file.exists()) return null
        val encoded = file.readText()
        val parts = encoded.split('.')
        if (parts.size != 3 || parts[0] != "v1") throw IllegalStateException("Unsupported vault entry format")
        val iv = Base64.decode(parts[1], Base64.NO_WRAP)
        val ciphertext = Base64.decode(parts[2], Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    fun delete(name: String) { File(dir, name).delete() }
    fun exists(name: String): Boolean = File(dir, name).exists()
}
