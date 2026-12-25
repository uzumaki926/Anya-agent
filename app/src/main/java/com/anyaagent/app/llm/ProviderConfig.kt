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
 * z.ai REMOVED — it does not work reliably. Replaced with Kilo AI Gateway
 * (Nemotron models, anonymous, no signup) and GrexLabs (India-based, Nemotron,
 * no signup/key/card/phone).
 */
object ProviderConfigs {

    val gemini = ProviderConfig(
        id = "gemini",
        label = "Google Gemini",
        defaultModel = "gemini-3.8-flash",
        limits = Limits(rpm = 10, tpm = 250_000, rpd = 250)
    )

    val groq = ProviderConfig(
        id = "groq",
        label = "Groq",
        defaultModel = "openai/gpt-oss-120b",
        limits = Limits(rpm = 30, tpm = 8_000, rpd = 1_000)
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
     * Kilo AI Gateway — free models with no signup, no key, no phone, works in India.
     * Includes NVIDIA Nemotron 3 Ultra, Nemotron 3.5 Lightning, Nemotron 3.5 Super VL.
     * ~200 requests/hour per IP (anonymous). OpenAI-compatible.
     * Catch: free models may train on your prompts — Anya already redacts OTP/card/phone.
     */
    val kilo = ProviderConfig(
        id = "kilo",
        label = "Kilo AI Gateway (Nemotron)",
        defaultModel = "nvidia/nemotron-3-ultra-550b-a55b:free",
        limits = Limits(rpm = 10, tpm = 0, rpd = 0)
    )

    /**
     * GrexLabs — India-based free provider. Nemotron 3 Ultra 550B, DeepSeek v4.
     * No signup, no key, no card, no phone. 20 req/10s, 60/min, 100/day per IP.
     * OpenAI-compatible.
     */
    val grexlabs = ProviderConfig(
        id = "grexlabs",
        label = "GrexLabs (India, Nemotron)",
        defaultModel = "nvidia/nemotron-3-ultra-550b:free",
        limits = Limits(rpm = 6, tpm = 0, rpd = 0)
    )

    val all: List<ProviderConfig> = listOf(kilo, grexlabs, gemini, groq, cloudflare, openrouter)

    fun byId(id: String): ProviderConfig? = all.firstOrNull { it.id == id }
}
