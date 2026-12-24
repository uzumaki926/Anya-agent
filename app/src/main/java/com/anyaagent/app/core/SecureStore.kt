package com.anyaagent.app.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * API keys are encrypted with a key that never leaves the Android Keystore.
 * Nothing is written to disk in plain text.
 */
class SecureStore(context: Context) {

    private val sp = context.getSharedPreferences("anya_secrets", Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    fun put(provider: String, value: String) {
        if (value.isBlank()) {
            sp.edit().remove("key_$provider").apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(value.trim().toByteArray())
        val blob = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) +
            ":" + Base64.encodeToString(encrypted, Base64.NO_WRAP)
        sp.edit().putString("key_$provider", blob).apply()
    }

    fun get(provider: String): String? {
        val blob = sp.getString("key_$provider", null) ?: return null
        return runCatching {
            val parts = blob.split(":")
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(),
                GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP))
            )
            String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)))
        }.getOrNull()
    }

    fun has(provider: String): Boolean = !get(provider).isNullOrBlank()

    /** Shows only the last four characters, for the settings screen. */
    fun masked(provider: String): String {
        val key = get(provider) ?: return ""
        if (key.length <= 4) return "••••"
        return "••••" + key.takeLast(4)
    }

    fun clear(provider: String) {
        sp.edit().remove("key_$provider").apply()
    }

    companion object {
        private const val KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "anya_api_keys"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

