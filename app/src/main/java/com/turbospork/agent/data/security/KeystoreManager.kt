package com.turbospork.agent.data.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.turbospork.agent.data.api.DiscoveredModel
import com.turbospork.agent.data.api.LlmProviderType
import com.turbospork.agent.data.api.ProviderConfig
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore AES-256-GCM manager for API keys, provider priority chain,
 * cached discovered models (with TTL), Bluetooth audio preferences, and privacy settings.
 *
 * Zero hardcoded keys, zero plaintext secret prefs, zero BuildConfig secrets, zero cloud backup.
 */
class KeystoreManager(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val lock = Any()

    init {
        migrateLegacyV1KeysIfNeeded()
    }

    private fun migrateLegacyV1KeysIfNeeded() {
        // v1 stored OpenRouter/Custom under "OPENAI_COMPAT"; migrate transparently to OPENROUTER once.
        val legacyKey = prefs.getString("enc_api_key_OPENAI_COMPAT", null)
        if (!legacyKey.isNullOrBlank() && prefs.getString("enc_api_key_OPENROUTER", null).isNullOrBlank()) {
            val editor = prefs.edit()
            editor.putString("enc_api_key_OPENROUTER", legacyKey)
            prefs.getString("model_OPENAI_COMPAT", null)?.let { editor.putString("model_OPENROUTER", it) }
            prefs.getString("base_url_OPENAI_COMPAT", null)?.let { editor.putString("base_url_OPENROUTER", it) }
            editor.remove("enc_api_key_OPENAI_COMPAT")
            editor.apply()
        }
        if (prefs.getString(KEY_PROVIDER, null) == "OPENAI_COMPAT") {
            prefs.edit().putString(KEY_PROVIDER, LlmProviderType.OPENROUTER.name).apply()
        }
    }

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

    // --- API Provider Selection & Strict Per-Provider Key Isolation ---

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

    fun getAllConfiguredKeysForRedaction(): List<String> {
        return LlmProviderType.entries
            .map { getApiKey(it) }
            .filter { it.isNotBlank() }
    }

    fun getModel(provider: LlmProviderType): String {
        val stored = prefs.getString("model_${provider.name}", null)
        return if (stored.isNullOrBlank()) provider.defaultModel else stored
    }

    fun setModel(provider: LlmProviderType, model: String) {
        val clean = model.trim().ifBlank { provider.defaultModel }
        prefs.edit().putString("model_${provider.name}", clean).apply()
    }

    fun isAutoSelectModel(provider: LlmProviderType): Boolean {
        return prefs.getBoolean("auto_model_${provider.name}", true)
    }

    fun setAutoSelectModel(provider: LlmProviderType, enabled: Boolean) {
        prefs.edit().putBoolean("auto_model_${provider.name}", enabled).apply()
    }

    fun getBaseUrl(provider: LlmProviderType): String {
        val stored = prefs.getString("base_url_${provider.name}", null)
        return if (stored.isNullOrBlank()) provider.defaultBaseUrl else stored
    }

    fun setBaseUrl(provider: LlmProviderType, url: String) {
        val clean = url.trim().ifBlank { provider.defaultBaseUrl }
        prefs.edit().putString("base_url_${provider.name}", clean).apply()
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

    // --- User-Ordered Provider Priority Chain ---

    fun getProviderPriority(): List<LlmProviderType> {
        val raw = prefs.getString(KEY_PROVIDER_PRIORITY, null)
        val parsed = raw?.split(',')
            ?.mapNotNull { name -> LlmProviderType.entries.firstOrNull { it.name == name.trim() } }
            ?.distinct()
            .orEmpty()
        val missing = LlmProviderType.entries.filterNot { it in parsed }
        return parsed + missing
    }

    fun setProviderPriority(order: List<LlmProviderType>) {
        val dedup = (order + LlmProviderType.entries).distinct()
        prefs.edit().putString(KEY_PROVIDER_PRIORITY, dedup.joinToString(",") { it.name }).apply()
    }

    /**
     * Returns only providers that have a saved key, strictly in the user's priority order.
     */
    fun getConfiguredProvidersInPriorityOrder(): List<LlmProviderType> {
        return getProviderPriority().filter { hasApiKey(it) }
    }

    // --- Discovered Models Cache with TTL (6-24 hours) ---

    fun getModelCacheTtlHours(): Int = prefs.getInt(KEY_MODEL_CACHE_TTL_HOURS, 12).coerceIn(6, 24)

    fun setModelCacheTtlHours(hours: Int) {
        prefs.edit().putInt(KEY_MODEL_CACHE_TTL_HOURS, hours.coerceIn(6, 24)).apply()
    }

    fun getCachedModelsTimestamp(provider: LlmProviderType): Long {
        return prefs.getLong("models_ts_${provider.name}", 0L)
    }

    fun isModelCacheFresh(provider: LlmProviderType): Boolean {
        val ts = getCachedModelsTimestamp(provider)
        if (ts <= 0L) return false
        val ttlMs = getModelCacheTtlHours() * 3_600_000L
        return (System.currentTimeMillis() - ts) < ttlMs && getCachedModels(provider).isNotEmpty()
    }

    fun saveCachedModels(provider: LlmProviderType, models: List<DiscoveredModel>) {
        val arr = JSONArray()
        models.take(60).forEach { m ->
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("name", m.displayName)
                    .put("vision", m.supportsVision)
                    .put("fast", m.isFastTier)
                    .put("score", m.score)
                    .put("free", m.isFreeHint)
            )
        }
        prefs.edit()
            .putString("models_cache_${provider.name}", arr.toString())
            .putLong("models_ts_${provider.name}", System.currentTimeMillis())
            .apply()
    }

    fun getCachedModels(provider: LlmProviderType): List<DiscoveredModel> {
        val raw = prefs.getString("models_cache_${provider.name}", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val id = obj.optString("id", "").trim()
                    if (id.isNotEmpty()) {
                        add(
                            DiscoveredModel(
                                id = id,
                                displayName = obj.optString("name", id),
                                supportsVision = obj.optBoolean("vision", false),
                                isFastTier = obj.optBoolean("fast", false),
                                score = obj.optInt("score", 0),
                                provider = provider,
                                isFreeHint = obj.optBoolean("free", false)
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    // --- Privacy & Safety Settings (Strict Defaults!) ---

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

    fun isDryRunPreviewEnabled(): Boolean = prefs.getBoolean(KEY_DRY_RUN_PREVIEW, true)

    fun setDryRunPreviewEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DRY_RUN_PREVIEW, enabled).apply()
    }

    fun isClearClipboardAfterPaste(): Boolean = prefs.getBoolean(KEY_CLEAR_CLIPBOARD, true)

    fun setClearClipboardAfterPaste(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CLEAR_CLIPBOARD, enabled).apply()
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

    // --- Rate Limit, Voice, Bluetooth & Onboarding Preferences ---

    fun getMaxSteps(): Int = prefs.getInt(KEY_MAX_STEPS, 12).coerceIn(1, 15)

    fun setMaxSteps(steps: Int) {
        prefs.edit().putInt(KEY_MAX_STEPS, steps.coerceIn(1, 15)).apply()
    }

    fun getMaxRequestsPerMinute(): Int = prefs.getInt(KEY_MAX_RPM, 15).coerceIn(2, 30)

    fun setMaxRequestsPerMinute(rpm: Int) {
        prefs.edit().putInt(KEY_MAX_RPM, rpm.coerceIn(2, 30)).apply()
    }

    fun isPreferOnlineSpeech(): Boolean = prefs.getBoolean(KEY_PREFER_ONLINE_SPEECH, true)

    fun setPreferOnlineSpeech(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PREFER_ONLINE_SPEECH, enabled).apply()
    }

    fun getSpeechLanguage(): String = prefs.getString(KEY_SPEECH_LANG, "en-IN") ?: "en-IN"

    fun setSpeechLanguage(langTag: String) {
        prefs.edit().putString(KEY_SPEECH_LANG, langTag).apply()
    }

    fun isPreferBluetoothAudio(): Boolean = prefs.getBoolean(KEY_PREFER_BT_AUDIO, true)

    fun setPreferBluetoothAudio(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PREFER_BT_AUDIO, enabled).apply()
    }

    fun isContinuousListenMode(): Boolean = prefs.getBoolean(KEY_CONTINUOUS_LISTEN, true)

    fun setContinuousListenMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CONTINUOUS_LISTEN, enabled).apply()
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
        private const val KEY_PROVIDER_PRIORITY = "provider_priority_order"
        private const val KEY_MODEL_CACHE_TTL_HOURS = "model_cache_ttl_hours"
        private const val KEY_STRICT_PRIVACY = "strict_privacy_mode"
        private const val KEY_ALLOW_MESSAGES = "allow_read_messages"
        private const val KEY_VISUAL_FALLBACK = "visual_fallback_enabled"
        private const val KEY_DRY_RUN_PREVIEW = "dry_run_preview_enabled"
        private const val KEY_CLEAR_CLIPBOARD = "clear_clipboard_after_paste"
        private const val KEY_CUSTOM_BLOCKED = "custom_blocked_packages"
        private const val KEY_OVERRIDDEN_PACKAGES = "overridden_packages"
        private const val KEY_MAX_STEPS = "max_steps"
        private const val KEY_MAX_RPM = "max_rpm"
        private const val KEY_PREFER_ONLINE_SPEECH = "prefer_online_speech"
        private const val KEY_SPEECH_LANG = "speech_language"
        private const val KEY_PREFER_BT_AUDIO = "prefer_bluetooth_audio"
        private const val KEY_CONTINUOUS_LISTEN = "continuous_listen_mode"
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
