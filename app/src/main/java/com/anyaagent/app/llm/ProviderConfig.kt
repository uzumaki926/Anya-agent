package com.anyaagent.app.llm

/** Ek provider ki free-tier limits aur default model — sab ek jagah. */
data class Limits(
    val rpm: Int,   // requests per minute
    val tpm: Int,   // input tokens per minute (0 = koi limit nahi)
    val rpd: Int    // requests per day (0 = koi limit nahi)
)

data class ProviderConfig(
    val id: String,
    val label: String,
    val defaultModel: String,
    val limits: Limits
)

/**
 * Saari limits ek file me, taaki badalna aasan ho. Ye numbers provider ke
 * published free-tier pages se hain (Dec 2026); apne account par exact value
 * provider ke dashboard me dikhti hai.
 *
 * Default path is one free key-based provider (Gemini, Groq, OpenRouter,
 * DeepSeek). Kilo AI Gateway and GrexLabs are keyless trials that stay off
 * until the user explicitly opts in (keylessConsent or an individual switch).
 */
object ProviderConfigs {

    val gemini = ProviderConfig(
        id = "gemini",
        label = "Google Gemini",
        defaultModel = "gemini-3.8-flash",
        // Free tier on 19 Dec 2026: 5 requests/min, 250K input tokens/min, ~20 requests/day.
        // Product decision (Jan 2027): the LOCAL daily hard-stop (rpd) is removed — it made
        // Anya stop early on one free key even when Google still had quota. rpd = 0 means no
        // local day cap. rpm/tpm are KEPT as burst pacing (they prevent real 429 bursts and
        // space concurrent callers). Google's own daily quota is the real ceiling and is
        // surfaced through HTTP 429 + Retry-After / quota details, which the router honors
        // and fails over from.
        limits = Limits(rpm = 5, tpm = 250_000, rpd = 0)
    )

    val groq = ProviderConfig(
        id = "groq",
        label = "Groq",
        defaultModel = "openai/gpt-oss-120b",
        // Free plan from 14 Dec 2026: 10 requests/min, 100 requests/day, 8K tokens/min.
        limits = Limits(rpm = 10, tpm = 8_000, rpd = 100)
    )

    val cloudflare = ProviderConfig(
        id = "cloudflare",
        label = "Cloudflare Workers AI",
        defaultModel = "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
        limits = Limits(rpm = 300, tpm = 0, rpd = 0)
    )

    val openrouter = ProviderConfig(
        id = "openrouter",
        label = "OpenRouter",
        defaultModel = "openrouter/free",
        limits = Limits(rpm = 20, tpm = 0, rpd = 50)
    )

    /**
     * Kilo AI Gateway — keyless free models, no signup/phone, works in India.
     * ~200 req/hour per IP (anonymous). OpenAI-compatible.
     * Default: Nemotron 3.5 Super VL (text + image). Nemotron 3 Ultra 550B and
     * Nemotron 3.5 Lightning are also free but text-only.
     * Catch: free models may train on prompts — Anya redacts OTP/card/phone first.
     */
    val kilo = ProviderConfig(
        id = "kilo",
        label = "Kilo AI Gateway (Nemotron, keyless trial)",
        defaultModel = "nvidia/nemotron-3.5-super-vl:free",
        // 200 requests/hour per IP anonymous → 3 per minute.
        limits = Limits(rpm = 3, tpm = 0, rpd = 0)
    )

    /**
     * GrexLabs — India-based, keyless :free models (no signup/key/card/phone).
     * Use the www host: the apex domain 301-redirects POSTs into a failing GET.
     * Default: DeepSeek V4 :free (fast text). Nemotron Super VL :free and
     * Llama 4 Maverick :free are there for vision when available.
     */
    val grexlabs = ProviderConfig(
        id = "grexlabs",
        label = "GrexLabs (India, keyless trial)",
        defaultModel = "deepseek/deepseek-v4:free",
        // Free tier: 60/min, 20 per 10 s, 100/day per IP.
        limits = Limits(rpm = 10, tpm = 0, rpd = 100)
    )

    /**
     * DeepSeek — key-based (paid, cheap). OpenAI-compatible at api.deepseek.com.
     * Model IDs on 26 Dec 2026: deepseek-flash and deepseek-v4-pro (the old
     * deepseek-chat / deepseek-reasoner names were retired on 24 Jul 2026).
     */
    val deepseek = ProviderConfig(
        id = "deepseek",
        label = "DeepSeek",
        defaultModel = "deepseek-flash",
        limits = Limits(rpm = 0, tpm = 0, rpd = 0)
    )

    val all: List<ProviderConfig> = listOf(kilo, grexlabs, gemini, groq, deepseek, cloudflare, openrouter)

    fun byId(id: String): ProviderConfig? = all.firstOrNull { it.id == id }
}
