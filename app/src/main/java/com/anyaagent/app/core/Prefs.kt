package com.anyaagent.app.core

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("anya_prefs", Context.MODE_PRIVATE)

    var privacyAccepted: Boolean
        get() = sp.getBoolean("privacy_accepted", false)
        set(value) = sp.edit().putBoolean("privacy_accepted", value).apply()

    var userNote: String
        get() = sp.getString("user_note", "") ?: ""
        set(value) = sp.edit().putString("user_note", value.take(200)).apply()

    var wakeWordEnabled: Boolean
        get() = sp.getBoolean("wake_word", false)
        set(value) = sp.edit().putBoolean("wake_word", value).apply()

    var onboardingDone: Boolean
        get() = sp.getBoolean("onboarding_done", false)
        set(value) = sp.edit().putBoolean("onboarding_done", value).apply()

    var providerOrder: String
        get() = sp.getString("provider_order", DEFAULT_ORDER) ?: DEFAULT_ORDER
        set(value) = sp.edit().putString("provider_order", value).apply()

    fun enabled(provider: String): Boolean = sp.getBoolean("enabled_$provider", true)
    fun setEnabled(provider: String, value: Boolean) =
        sp.edit().putBoolean("enabled_$provider", value).apply()

    fun model(provider: String): String =
        sp.getString("model_$provider", "") ?: ""

    fun setModel(provider: String, model: String) =
        sp.edit().putString("model_$provider", model).apply()

    fun customBaseUrl(provider: String): String =
        sp.getString("base_$provider", "") ?: ""

    fun setCustomBaseUrl(provider: String, url: String) =
        sp.edit().putString("base_$provider", url).apply()

    var visionEnabled: Boolean
        get() = sp.getBoolean("vision_enabled", false)
        set(value) = sp.edit().putBoolean("vision_enabled", value).apply()

    var confirmBeforeSend: Boolean
        get() = sp.getBoolean("confirm_send", true)
        set(value) = sp.edit().putBoolean("confirm_send", value).apply()

    var ttsProvider: String
        get() = sp.getString("tts_provider", "system") ?: "system"
        set(value) = sp.edit().putString("tts_provider", value).apply()

    var speakReplies: Boolean
        get() = sp.getBoolean("speak_replies", true)
        set(value) = sp.edit().putBoolean("speak_replies", value).apply()

    var overlayBubble: Boolean
        get() = sp.getBoolean("overlay_bubble", true)
        set(value) = sp.edit().putBoolean("overlay_bubble", value).apply()

    var strictPrivacy: Boolean
        get() = sp.getBoolean("strict_privacy", true)
        set(value) = sp.edit().putBoolean("strict_privacy", value).apply()

    var cloudflareAccountId: String
        get() = sp.getString("cf_account", "") ?: ""
        set(value) = sp.edit().putString("cf_account", value.trim()).apply()

    var maxSteps: Int
        get() = sp.getInt("max_steps", 60)
        set(value) = sp.edit().putInt("max_steps", value).apply()

    var taskTokenBudget: Int
        get() = sp.getInt("task_token_budget", 0)
        set(value) = sp.edit().putInt("task_token_budget", value.coerceIn(0, 200_000)).apply()

    var taskTimeLimitSeconds: Int
        get() = sp.getInt("task_time_limit", 0)
        set(value) = sp.edit().putInt("task_time_limit", value.coerceIn(0, 3600)).apply()

    fun requestCount(provider: String, day: String): Int =
        sp.getInt("req_${provider}_$day", 0)

    fun bumpRequestCount(provider: String, day: String) {
        val key = "req_${provider}_$day"
        sp.edit().putInt(key, sp.getInt(key, 0) + 1).apply()
    }

    companion object {
        const val DEFAULT_ORDER = "kilo,grexlabs,gemini,groq,openrouter"
    }
}
