package com.anyaagent.app.core

import android.content.Context
import android.content.SharedPreferences

/** All user-facing settings. Keys are stored in one small preferences file. */
class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("anya_prefs", Context.MODE_PRIVATE)

    init {
        migrateLegacyKeylessChoice()
    }

    /**
     * v5.0 users could switch Kilo/GrexLabs on without a separate consent key. Keep that
     * explicit choice on upgrade and record it as consent; providers they had not enabled
     * stay off instead of inheriting consent's Kilo-on default.
     */
    private fun migrateLegacyKeylessChoice() {
        if (sp.contains("keyless_consent")) return
        val hadKilo = sp.contains("enabled_kilo")
        val hadGrex = sp.contains("enabled_grexlabs")
        if (!hadKilo && !hadGrex) return
        val kilo = hadKilo && sp.getBoolean("enabled_kilo", false)
        val grex = hadGrex && sp.getBoolean("enabled_grexlabs", false)
        if (!kilo && !grex) return
        sp.edit()
            .putBoolean("keyless_consent", true)
            .putBoolean("enabled_kilo", kilo)
            .putBoolean("enabled_grexlabs", grex)
            .apply()
    }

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

    /**
     * Kilo and GrexLabs need no key. They are a trial path, not the default: nothing is sent
     * to them until the user explicitly opts in (checkbox in onboarding or the switch in
     * Settings -> Models). Key-based providers (Gemini/Groq/OpenRouter/...) stay the default
     * path once the user adds one free key.
     */
    private val KEYLESS = setOf("kilo", "grexlabs")

    /**
     * Explicit opt-in to the keyless free-model trial. Off by default.
     * Turning it off forgets the per-provider choices; turning it on again starts from
     * the documented default (Kilo on, GrexLabs off).
     */
    var keylessConsent: Boolean
        get() = sp.getBoolean("keyless_consent", false)
        set(value) {
            val edit = sp.edit().putBoolean("keyless_consent", value)
            if (!value) {
                edit.remove("enabled_kilo").remove("enabled_grexlabs")
            }
            edit.apply()
        }

    fun enabled(provider: String): Boolean {
        if (provider in KEYLESS) {
            if (!keylessConsent) return false
            // Consent enables the single trial provider (Kilo) by default; GrexLabs is a
            // separate opt-in switch. Both remain user-switchable in Settings.
            return sp.getBoolean("enabled_$provider", provider == "kilo")
        }
        return sp.getBoolean("enabled_$provider", true)
    }

    fun setEnabled(provider: String, value: Boolean) {
        if (provider in KEYLESS && value) {
            // Flipping a keyless provider on is itself an explicit opt-in.
            sp.edit().putBoolean("keyless_consent", true).putBoolean("enabled_$provider", true).apply()
        } else {
            sp.edit().putBoolean("enabled_$provider", value).apply()
        }
    }

    /** Call assistant (announce caller, Answer/Decline notification, voice commands). Off by default. */
    var callAssistantEnabled: Boolean
        get() = sp.getBoolean("call_assistant", false)
        set(value) = sp.edit().putBoolean("call_assistant", value).apply()

    /** Speakerphone/mode takeover and ringtone muting during calls. Separate explicit opt-in. */
    var callAudioTakeover: Boolean
        get() = sp.getBoolean("call_audio_takeover", false)
        set(value) = sp.edit().putBoolean("call_audio_takeover", value).apply()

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
        get() = sp.getBoolean("vision_enabled", false)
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
    /** "system" (phone voice) or optional "voicerss" / "google" / "elevenlabs" with a key. */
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

    /** Maximum model calls per goal (steps). Clamped to 6..300; generous so long tasks fit. */
    var maxSteps: Int
        get() = sp.getInt("max_steps", DEFAULT_MAX_STEPS).coerceIn(6, 300)
        set(value) = sp.edit().putInt("max_steps", value.coerceIn(6, 300)).apply()

    /**
     * Per-goal token budget. 0 means no explicit cap (the default is finite so a broken
     * loop stops cleanly before the free daily quota is gone).
     */
    var taskTokenBudget: Int
        get() = sp.getInt("task_token_budget", DEFAULT_TOKEN_BUDGET).coerceIn(0, 500_000)
        set(value) = sp.edit().putInt("task_token_budget", value.coerceIn(0, 500_000)).apply()

    /** Per-goal time limit in seconds. 0 means no explicit cap. */
    var taskTimeLimitSeconds: Int
        get() = sp.getInt("task_time_limit", DEFAULT_TIME_LIMIT_SECONDS).coerceIn(0, 3600)
        set(value) = sp.edit().putInt("task_time_limit", value.coerceIn(0, 3600)).apply()

    /**
     * Resume state of an interrupted task, as one JSON string:
     * {"fingerprint", "spentTokens", "visionShots", "failures", "remainingMs"}.
     * Null clears it.
     */
    var runStateJson: String?
        get() = sp.getString(RUN_STATE_KEY, null)
        set(value) {
            val edit = sp.edit()
            if (value == null) edit.remove(RUN_STATE_KEY).apply()
            else edit.putString(RUN_STATE_KEY, value).apply()
        }

    fun requestCount(provider: String, day: String): Int =
        sp.getInt("req_${provider}_$day", 0)

    fun bumpRequestCount(provider: String, day: String) {
        val key = "req_${provider}_$day"
        sp.edit().putInt(key, sp.getInt(key, 0) + 1).apply()
    }

    /** Local token ledger per provider/day so the UI can show real usage across restarts. */
    fun tokenCount(provider: String, day: String): Int =
        sp.getInt("tok_${provider}_$day", 0)

    fun addTokenUsage(provider: String, day: String, tokens: Int) {
        if (tokens <= 0) return
        val key = "tok_${provider}_$day"
        sp.edit().putInt(key, sp.getInt(key, 0) + tokens).apply()
    }

    companion object {
        const val DEFAULT_MAX_STEPS = 40
        const val DEFAULT_TOKEN_BUDGET = 120_000
        const val DEFAULT_TIME_LIMIT_SECONDS = 600

        // One free key path first (Gemini, Groq, OpenRouter, DeepSeek); keyless trial
        // providers (Kilo, GrexLabs) stay off unless the user explicitly opts in.
        const val DEFAULT_ORDER = "gemini,groq,openrouter,deepseek,kilo,grexlabs"
    }
}

/** SharedPreferences key for the resume run state (one JSON string). */
private const val RUN_STATE_KEY = "run_state_v1"
