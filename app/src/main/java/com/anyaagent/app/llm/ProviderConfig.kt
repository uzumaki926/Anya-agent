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
     * Z.ai GLM Flash models are free (input, output and cached input at $0) and the API is
     * OpenAI-compatible. Z.ai publishes no numeric free-tier limits, so the values here are
     * deliberately conservative — Anya paces herself instead of hammering the endpoint.
     * Text: glm-4.7-flash · Vision (screenshots): glm-4.6v-flash.
     */
    val zai = ProviderConfig(
        id = "zai",
        label = "Z.ai (GLM Flash)",
        defaultModel = "glm-4.7-flash",
        limits = Limits(rpm = 10, tpm = 0, rpd = 0)
    )

    val all: List<ProviderConfig> = listOf(zai, gemini, groq, cloudflare, openrouter)

    fun byId(id: String): ProviderConfig? = all.firstOrNull { it.id == id }
}

