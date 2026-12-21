package com.turbospork.agent.data.api

import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Response
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.math.pow

/**
 * Provider interface implemented by Gemini, Groq, and OpenAI-compatible clients.
 */
interface LlmProvider {
    suspend fun nextAction(config: ProviderConfig, request: AgentRequest): LlmResult
    suspend fun testConnection(config: ProviderConfig): Result<String>
}

/**
 * Shared HTTPS-only HTTP client, prompt builder, rate-limiter, and provider dispatcher.
 * Zero logging of request/response bodies or API keys.
 */
object LlmClient {

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val providers: Map<LlmProviderType, LlmProvider> = mapOf(
        LlmProviderType.GEMINI to GeminiProvider(httpClient),
        LlmProviderType.GROQ to GroqProvider(httpClient),
        LlmProviderType.OPENAI_COMPAT to OpenAICompatProvider(httpClient)
    )

    fun providerFor(type: LlmProviderType): LlmProvider {
        return providers[type] ?: GeminiProvider(httpClient)
    }

    /**
     * Executes an LLM step with free-tier rate-limit exponential backoff on HTTP 429.
     */
    suspend fun requestActionWithBackoff(
        config: ProviderConfig,
        request: AgentRequest,
        maxRetries: Int = 2,
        onRateLimitWait: (seconds: Long, message: String) -> Unit = { _, _ -> }
    ): LlmResult {
        if (config.apiKey.isBlank()) {
            return LlmResult.Error(
                code = 401,
                message = "No API key configured for ${config.provider.displayName}. Open API Settings to add your free-tier key.",
                recoverable = false
            )
        }
        val urlError = validateHttpsBaseUrl(config.baseUrl)
        if (urlError != null) {
            return LlmResult.Error(code = 400, message = urlError, recoverable = false)
        }

        val provider = providerFor(config.provider)
        var attempt = 0
        while (true) {
            val result = provider.nextAction(config, request)
            if (result is LlmResult.RateLimited && attempt < maxRetries) {
                attempt++
                val backoff = min(
                    30L,
                    if (result.retryAfterSeconds > 0) result.retryAfterSeconds
                    else (2.0.pow(attempt.toDouble()) * 2).toLong()
                )
                onRateLimitWait(backoff, "Rate limit (429). Retrying in ${backoff}s...")
                delay(backoff * 1000L)
            } else {
                return result
            }
        }
    }

    suspend fun testConnection(config: ProviderConfig): Result<String> {
        if (config.apiKey.isBlank()) {
            return Result.failure(IllegalArgumentException("Please enter an API key first."))
        }
        val urlError = validateHttpsBaseUrl(config.baseUrl)
        if (urlError != null) {
            return Result.failure(IllegalArgumentException(urlError))
        }
        return providerFor(config.provider).testConnection(config)
    }

    /**
     * Strictly enforces HTTPS endpoints so API keys and sanitized screen data are never
     * transmitted over cleartext HTTP.
     */
    fun validateHttpsBaseUrl(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return "Base URL cannot be empty."
        return try {
            val uri = URI(trimmed)
            if (!uri.scheme.equals("https", ignoreCase = true)) {
                "Only HTTPS endpoints are permitted for security."
            } else if (uri.host.isNullOrBlank()) {
                "Invalid endpoint host."
            } else {
                null
            }
        } catch (e: Exception) {
            "Invalid endpoint URL: ${e.message}"
        }
    }

    fun parseRetryAfterSeconds(response: Response, bodyText: String): Long {
        response.header("Retry-After")?.trim()?.toLongOrNull()?.let {
            return it.coerceIn(1L, 60L)
        }
        // Google Gemini sometimes returns `"retryDelay": "12s"` in JSON error body
        Regex(""""retryDelay"\s*:\s*"(\d+(?:\.\d+)?)s"""").find(bodyText)?.let {
            val secs = it.groupValues[1].toDoubleOrNull()?.toLong()
            if (secs != null && secs > 0) return secs.coerceIn(1L, 60L)
        }
        return 4L
    }

    val SYSTEM_PROMPT: String = """
You are SporkAgent, a privacy-first autonomous Android phone assistant.
Understand commands in English, Hindi, and Hinglish seamlessly.
Reply ONLY with ONE valid JSON object matching this exact schema (no markdown, no explanation):
{
  "thought": "Short reasoning under 20 words",
  "action": "TAP | LONG_PRESS | SWIPE | TYPE | PRESS_BACK | PRESS_HOME | OPEN_APP | SEARCH_GOOGLE | SPEAK | READ_NOTIFICATIONS | DONE",
  "x": null,
  "y": null,
  "endX": null,
  "endY": null,
  "text": null,
  "packageName": null,
  "speakMessage": null
}

Rules:
1. Coordinates are pixels inside the provided screenWidth x screenHeight. For UI element bounds b=[left,top,width,height], tap center: x=left+width/2, y=top+height/2.
2. NEVER attempt to guess or type values replacing [REDACTED_*] tokens (passwords, OTPs, phones, UPI, Aadhaar, PAN, cards, balances).
3. If isLocked is true and the task requires interacting with an app or tapping buttons, return DONE with speakMessage politely asking the user to unlock the phone first. Safe spoken queries (like answering questions or READ_NOTIFICATIONS) are allowed while locked.
4. If privacyBlockedReason is present, DO NOT guess screen contents; return DONE with speakMessage explaining the Privacy Shield blocked that screen.
5. For web lookups or general info questions, use SEARCH_GOOGLE with text set to the clean query; once search results appear on screen, summarize concisely and return DONE with speakMessage.
6. For "who messaged me" / "kiska message aya" / "last SMS", use READ_NOTIFICATIONS (or summarize notificationsSummary if already provided, then return DONE with speakMessage).
7. For OPEN_APP, provide known packageName (e.g. com.google.android.youtube, com.android.chrome) or human app name in text.
8. When the user's goal is accomplished, return DONE with a brief helpful speakMessage matching the user's language (English/Hinglish/Hindi).
9. Keep speakMessage concise, natural for TextToSpeech (no emojis, no markdown, no raw URLs).
10. Do NOT repeat identical failing taps; adapt or explain clearly via DONE.
    """.trimIndent()

    fun buildUserPrompt(request: AgentRequest): String {
        val sb = StringBuilder()
        sb.append("USER_COMMAND: ").append(request.userCommand).append('\n')
        sb.append("STEP: ").append(request.stepNumber).append('/').append(request.maxSteps).append('\n')
        sb.append("PREFERRED_LANG: ").append(request.preferredLanguage).append('\n')
        sb.append("SCREEN_SIZE: ").append(request.screenWidth).append('x').append(request.screenHeight).append('\n')
        sb.append("DEVICE_LOCKED: ").append(request.isLocked).append('\n')
        sb.append("CURRENT_PACKAGE: ").append(request.currentPackage ?: "unknown").append('\n')

        if (!request.privacyBlockedReason.isNullOrBlank()) {
            sb.append("PRIVACY_BLOCKED: ").append(request.privacyBlockedReason).append('\n')
        }
        if (!request.notificationsSummary.isNullOrBlank()) {
            sb.append("LOCAL_SANITIZED_NOTIFICATIONS:\n").append(request.notificationsSummary).append('\n')
        }
        if (request.history.isNotEmpty()) {
            sb.append("PREVIOUS_STEPS:\n")
            request.history.takeLast(6).forEach {
                sb.append("  #").append(it.step).append(": ").append(it.actionSummary)
                    .append(" -> ").append(it.result).append('\n')
            }
        }
        sb.append("UI_NODES_JSON (i=idx,c=class,t=text,d=desc,b=[x,y,w,h],cl=clickable,ed=editable,f=focused):\n")
        sb.append(request.sanitizedUiJson)
        if (!request.screenshotJpegBase64.isNullOrBlank()) {
            sb.append("\n(A privacy-redacted screenshot is attached; black boxes mark redacted sensitive regions.)")
        }
        return sb.toString()
    }
}
