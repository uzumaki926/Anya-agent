package com.turbospork.agent.data.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.turbospork.agent.data.api.LlmProviderType
import com.turbospork.agent.data.api.ProviderConfig
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore AES-256-GCM manager for API keys and local-only settings.
 * Zero hardcoded keys, zero logging of plaintext secrets, zero third-party cloud backup.
 */
class KeystoreManager(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val lock = Any()

    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun encrypt(plaintext: String): String = synchronized(lock) {
        if (plaintext.isEmpty()) return ""
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String?): String = synchronized(lock) {
        if (encoded.isNullOrBlank()) return ""
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size <= GCM_IV_LENGTH) return ""
            val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
            val ciphertext = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateMasterKey(),
                GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
            )
            String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            // Gracefully return empty if device lockscreen/keystore invalidated
            ""
        }
    }

    private fun putEncrypted(key: String, value: String) {
        if (value.isBlank()) {
            prefs.edit().remove(key).apply()
        } else {
            prefs.edit().putString(key, encrypt(value)).apply()
        }
    }

    private fun getDecrypted(key: String): String {
        return decrypt(prefs.getString(key, null))
    }

    // --- API Provider Configuration ---

    fun getSelectedProvider(): LlmProviderType {
        val raw = prefs.getString(KEY_PROVIDER, LlmProviderType.GEMINI.name)
        return LlmProviderType.entries.firstOrNull { it.name == raw } ?: LlmProviderType.GEMINI
    }

    fun setSelectedProvider(provider: LlmProviderType) {
        prefs.edit().putString(KEY_PROVIDER, provider.name).apply()
    }

    fun getApiKey(provider: LlmProviderType): String = getDecrypted("enc_api_key_${provider.name}")

    fun setApiKey(provider: LlmProviderType, apiKey: String) {
        putEncrypted("enc_api_key_${provider.name}", apiKey.trim())
    }

    fun clearApiKey(provider: LlmProviderType) {
        prefs.edit().remove("enc_api_key_${provider.name}").apply()
    }

    fun hasApiKey(provider: LlmProviderType): Boolean = getApiKey(provider).isNotBlank()

    fun getModel(provider: LlmProviderType): String {
        val stored = prefs.getString("model_${provider.name}", null)
        return if (stored.isNullOrBlank()) provider.defaultModel else stored
    }

    fun setModel(provider: LlmProviderType, model: String) {
        prefs.edit().putString("model_${provider.name}", model.trim().ifBlank { provider.defaultModel }).apply()
    }

    fun getBaseUrl(provider: LlmProviderType): String {
        val stored = prefs.getString("base_url_${provider.name}", null)
        return if (stored.isNullOrBlank()) provider.defaultBaseUrl else stored
    }

    fun setBaseUrl(provider: LlmProviderType, url: String) {
        prefs.edit().putString("base_url_${provider.name}", url.trim().ifBlank { provider.defaultBaseUrl }).apply()
    }

    fun getProviderConfig(provider: LlmProviderType = getSelectedProvider()): ProviderConfig {
        return ProviderConfig(
            provider = provider,
            apiKey = getApiKey(provider),
            model = getModel(provider),
            baseUrl = getBaseUrl(provider),
            maxRequestsPerMinute = getMaxRequestsPerMinute()
        )
    }

    // --- Privacy Settings (Strict defaults!) ---

    fun isStrictPrivacyMode(): Boolean = prefs.getBoolean(KEY_STRICT_PRIVACY, true)

    fun setStrictPrivacyMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_STRICT_PRIVACY, enabled).apply()
    }

    fun isAllowReadMessages(): Boolean = prefs.getBoolean(KEY_ALLOW_MESSAGES, false)

    fun setAllowReadMessages(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ALLOW_MESSAGES, enabled).apply()
    }

    fun isVisualFallbackEnabled(): Boolean = prefs.getBoolean(KEY_VISUAL_FALLBACK, true)

    fun setVisualFallbackEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VISUAL_FALLBACK, enabled).apply()
    }

    fun getCustomBlockedPackages(): Set<String> =
        prefs.getStringSet(KEY_CUSTOM_BLOCKED, emptySet())?.toSet() ?: emptySet()

    fun addCustomBlockedPackage(pkg: String) {
        val clean = pkg.trim().lowercase()
        if (clean.isBlank()) return
        val updated = getCustomBlockedPackages().toMutableSet().apply { add(clean) }
        prefs.edit().putStringSet(KEY_CUSTOM_BLOCKED, updated).apply()
    }

    fun removeCustomBlockedPackage(pkg: String) {
        val updated = getCustomBlockedPackages().toMutableSet().apply { remove(pkg.trim().lowercase()) }
        prefs.edit().putStringSet(KEY_CUSTOM_BLOCKED, updated).apply()
    }

    fun getOverriddenPackages(): Set<String> =
        prefs.getStringSet(KEY_OVERRIDDEN_PACKAGES, emptySet())?.toSet() ?: emptySet()

    fun setPackageOverride(pkg: String, overrideEnabled: Boolean) {
        val clean = pkg.trim().lowercase()
        val updated = getOverriddenPackages().toMutableSet()
        if (overrideEnabled) updated.add(clean) else updated.remove(clean)
        prefs.edit().putStringSet(KEY_OVERRIDDEN_PACKAGES, updated).apply()
    }

    // --- Rate Limit, Safety & Voice Preferences ---

    fun getMaxSteps(): Int = prefs.getInt(KEY_MAX_STEPS, 12).coerceIn(1, 15)

    fun setMaxSteps(steps: Int) {
        prefs.edit().putInt(KEY_MAX_STEPS, steps.coerceIn(1, 15)).apply()
    }

    fun getMaxRequestsPerMinute(): Int = prefs.getInt(KEY_MAX_RPM, 8).coerceIn(2, 30)

    fun setMaxRequestsPerMinute(rpm: Int) {
        prefs.edit().putInt(KEY_MAX_RPM, rpm.coerceIn(2, 30)).apply()
    }

    fun getSpeechLanguage(): String = prefs.getString(KEY_SPEECH_LANG, "en-IN") ?: "en-IN"

    fun setSpeechLanguage(langTag: String) {
        prefs.edit().putString(KEY_SPEECH_LANG, langTag).apply()
    }

    fun isOnboardingDone(): Boolean = prefs.getBoolean(KEY_ONBOARDING_DONE, false)

    fun setOnboardingDone(done: Boolean) {
        prefs.edit().putBoolean(KEY_ONBOARDING_DONE, done).apply()
    }

    fun isSpeakThoughtEnabled(): Boolean = prefs.getBoolean(KEY_SPEAK_STATUS, true)

    fun setSpeakThoughtEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SPEAK_STATUS, enabled).apply()
    }

    fun wipeAllSecrets() {
        val editor = prefs.edit()
        LlmProviderType.entries.forEach {
            editor.remove("enc_api_key_${it.name}")
        }
        editor.apply()
    }

    companion object {
        private const val PREFS_NAME = "spork_agent_secure_prefs"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "spork_agent_aes256_master_key"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_LENGTH_BITS = 128

        private const val KEY_PROVIDER = "selected_provider"
        private const val KEY_STRICT_PRIVACY = "strict_privacy_mode"
        private const val KEY_ALLOW_MESSAGES = "allow_read_messages"
        private const val KEY_VISUAL_FALLBACK = "visual_fallback_enabled"
        private const val KEY_CUSTOM_BLOCKED = "custom_blocked_packages"
        private const val KEY_OVERRIDDEN_PACKAGES = "overridden_packages"
        private const val KEY_MAX_STEPS = "max_steps"
        private const val KEY_MAX_RPM = "max_rpm"
        private const val KEY_SPEECH_LANG = "speech_language"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_SPEAK_STATUS = "speak_status"

        /** Safely masks an API key for display (never returns full secret). */
        fun maskKey(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return "Not set"
            if (trimmed.length <= 8) return "••••••••"
            return "${trimmed.take(4)}••••••${trimmed.takeLast(4)}"
        }
    }
}
