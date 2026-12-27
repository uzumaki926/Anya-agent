package com.anyaagent.app.core

import android.content.Context
import android.content.SharedPreferences

/** All user-facing settings. Keys are stored in one small preferences file. */
class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("anya_prefs", Context.MODE_PRIVATE)

    /** Set when the user accepts the privacy policy on first run. */
    var privacyAccepted: Boolean
        get() = sp.getBoolean("privacy_accepted", false)
        set(value) = sp.edit().putBoolean("privacy_accepted", value).apply()

    /** Long-term memory lines about the user (name, language, habits) injected into prompts. */
    var userNote: String
        get() = sp.getString("user_note", "") ?: ""
        set(value) = sp.edit().putString("user_note", value.take(MemoryStore.MAX_FACTS_CHARS)).apply()

    var onboardingDone: Boolean
        get() = sp.getBoolean("onboarding_done", false)
        set(value) = sp.edit().putBoolean("onboarding_done", value).apply()

    var providerOrder: String
        get() = sp.getString("provider_order", DEFAULT_ORDER) ?: DEFAULT_ORDER
        set(value) = sp.edit().putString("provider_order", value).apply()

    /** Kilo and GrexLabs need no key; they stay OFF until the user turns them on. */
    private val KEYLESS = setOf("kilo", "grexlabs")

    fun enabled(provider: String): Boolean =
        sp.getBoolean("enabled_$provider", provider !in KEYLESS)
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

    /** Let the model see a screenshot when the UI tree is poor or taps fail. */
    var visionEnabled: Boolean
        get() = sp.getBoolean("vision_enabled", true)
        set(value) = sp.edit().putBoolean("vision_enabled", value).apply()

    /**
     * Whether a mid-task question from the model is shown to the user. Off by default: Anya
     * decides her own questions. Payments are refused regardless, and password/OTP fields
     * and banking apps stay blocked — those are hard stops, not this switch.
     */
    var confirmBeforeSend: Boolean
        get() = sp.getBoolean("confirm_send", false)
        set(value) = sp.edit().putBoolean("confirm_send", value).apply()

    /** Read the answer out loud. */
    /** "system" (phone voice) or "voicerss" / "google" / "elevenlabs" with a key in SecureStore. */
    var ttsProvider: String
        get() = sp.getString("tts_provider", "system") ?: "system"
        set(value) = sp.edit().putString("tts_provider", value).apply()

    var speakReplies: Boolean
        get() = sp.getBoolean("speak_replies", true)
        set(value) = sp.edit().putBoolean("speak_replies", value).apply()

    var overlayBubble: Boolean
        get() = sp.getBoolean("overlay_bubble", true)
        set(value) = sp.edit().putBoolean("overlay_bubble", value).apply()

    /** Hard privacy guard: banking, UPI and password fields never leave the phone. */
    var strictPrivacy: Boolean
        get() = sp.getBoolean("strict_privacy", true)
        set(value) = sp.edit().putBoolean("strict_privacy", value).apply()

    /** Cloudflare Workers AI is account scoped: it needs the account id too. */
    var cloudflareAccountId: String
        get() = sp.getString("cf_account", "") ?: ""
        set(value) = sp.edit().putString("cf_account", value.trim()).apply()

    /** Ek goal me maximum model calls. 40 was a runaway: 15 poore task ke liye kaafi hai. */
    var maxSteps: Int
        get() = sp.getInt("max_steps", 60)
        set(value) = sp.edit().putInt("max_steps", value).apply()

    /**
     * Ek goal ka hard token budget. Free key khatam hone se pehle Anya saaf ruk
     * jaati hai, beech me adhoora chhod ke nahi marti.
     */
    var taskTokenBudget: Int
        get() = sp.getInt("task_token_budget", 0)
        set(value) = sp.edit().putInt("task_token_budget", value.coerceIn(0, 200_000)).apply()

    /**
     * Ek goal ke liye time limit. Ek agent jo ghanton tak screen par tap karta
     * rahe woh bura hai — 3 minute default, user badal sakta hai.
     */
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
        // Key-based free tiers first (Gemini, Groq, OpenRouter, DeepSeek); the keyless
        // gateways (Kilo, GrexLabs) are last and off by default.
        const val DEFAULT_ORDER = "gemini,groq,openrouter,deepseek,kilo,grexlabs"
    }
}
