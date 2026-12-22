package com.turbospork.agent.data.api

import com.turbospork.agent.data.security.SecretRedactor
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Provider interface implemented by Gemini, Groq, and OpenAI-compatible clients.
 * Each provider MUST only ever send its own ProviderConfig.apiKey to its own HTTPS baseUrl.
 */
interface LlmProvider {
    suspend fun nextAction(config: ProviderConfig, request: AgentRequest): LlmResult
    suspend fun listModels(config: ProviderConfig): Result<List<DiscoveredModel>>
    suspend fun testConnection(config: ProviderConfig): Result<String>
}

/**
 * Shared HTTPS-only HTTP client, smart Hindi/English system prompt, URL validator,
 * and leak-proof error sanitizer.
 */
object LlmClient {

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(6, 5, TimeUnit.MINUTES))
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /**
     * Executes an OkHttp call cooperatively with coroutine cancellation so mid-loop
     * barge-in / Emergency Stop aborts the in-flight HTTPS request immediately.
     */
    suspend fun executeCancellable(request: Request): Response =
        suspendCancellableCoroutine { cont ->
            val call = httpClient.newCall(request)
            cont.invokeOnCancellation {
                try {
                    call.cancel()
                } catch (_: Exception) {
                }
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response)
                    } else {
                        response.close()
                    }
                }
            })
        }

    private val geminiProvider by lazy { GeminiProvider(httpClient) }
    private val groqProvider by lazy { GroqProvider(httpClient) }
    private val openAiCompatProvider by lazy { OpenAICompatProvider(httpClient) }

    fun providerFor(type: LlmProviderType): LlmProvider {
        return when (type) {
            LlmProviderType.GEMINI -> geminiProvider
            LlmProviderType.GROQ -> groqProvider
            LlmProviderType.OPENROUTER,
            LlmProviderType.MISTRAL,
            LlmProviderType.CEREBRAS,
            LlmProviderType.CUSTOM -> openAiCompatProvider
        }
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
            "Invalid endpoint URL: ${SecretRedactor.redact(e.message.orEmpty())}"
        }
    }

    fun parseRetryAfterSeconds(response: Response, bodyText: String): Long {
        response.header("Retry-After")?.trim()?.toLongOrNull()?.let {
            return it.coerceIn(1L, 21_600L)
        }
        Regex(""""retryDelay"\s*:\s*"(\d+(?:\.\d+)?)s"""").find(bodyText)?.let {
            val secs = it.groupValues[1].toDoubleOrNull()?.toLong()
            if (secs != null && secs > 0) return secs.coerceIn(1L, 21_600L)
        }
        if (isDailyQuotaExhausted(response, bodyText)) {
            return 21_600L // 6 hours cooldown for exhausted daily quota (20 RPD / 100 RPD / TPD)
        }
        return 35L
    }

    fun isDailyQuotaExhausted(response: Response, bodyText: String): Boolean {
        val lower = bodyText.lowercase()
        if (lower.contains("perday") || lower.contains("per day") ||
            lower.contains("generaterequestsperday") || lower.contains("free_model_daily") ||
            lower.contains("daily limit") || lower.contains("daily quota") ||
            lower.contains("tokens per day") || lower.contains("requests per day") ||
            lower.contains("tpd") || lower.contains("rpd")
        ) {
            return true
        }
        val remReq = response.header("x-ratelimit-remaining-requests")?.trim()?.toIntOrNull()
        val resetReq = parseResetSeconds(response.header("x-ratelimit-reset-requests"))
        return remReq == 0 && (resetReq ?: 0L) > 300L
    }

    fun parseRateLimitHeaders(response: Response): RateLimitHeaders {
        val remReq = response.header("x-ratelimit-remaining-requests")?.trim()?.toIntOrNull()
        val remTok = response.header("x-ratelimit-remaining-tokens")?.trim()?.toIntOrNull()
        val resetTok = parseResetSeconds(response.header("x-ratelimit-reset-tokens"))
        val resetReq = parseResetSeconds(response.header("x-ratelimit-reset-requests"))
        val resetSec = when {
            remTok != null && remTok < 1000 && resetTok != null -> resetTok
            remReq != null && remReq <= 1 && resetReq != null -> resetReq
            else -> resetTok ?: resetReq
        }
        return RateLimitHeaders(
            remainingRequests = remReq,
            remainingTokens = remTok,
            resetSeconds = resetSec
        )
    }

    private fun parseResetSeconds(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val s = raw.trim().lowercase()
        s.toDoubleOrNull()?.let { return it.toLong().coerceAtLeast(1L) }
        var total = 0L
        Regex("""(\d+(?:\.\d+)?)h""").find(s)?.let { total += (it.groupValues[1].toDouble() * 3600).toLong() }
        Regex("""(\d+(?:\.\d+)?)m(?!s)""").find(s)?.let { total += (it.groupValues[1].toDouble() * 60).toLong() }
        Regex("""(\d+(?:\.\d+)?)s""").find(s)?.let { total += it.groupValues[1].toDouble().toLong() }
        Regex("""(\d+)ms""").find(s)?.let { total += (it.groupValues[1].toLong() + 999L) / 1000L }
        return total.takeIf { it > 0L }
    }

    fun sanitizeError(raw: String, apiKey: String = ""): String {
        val known = if (apiKey.isNotBlank()) listOf(apiKey) else emptyList()
        return SecretRedactor.redact(raw, known).take(220)
    }

    fun normalizeCompletionsUrl(baseUrl: String): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        return if (trimmed.endsWith("/chat/completions")) {
            trimmed
        } else {
            "$trimmed/chat/completions"
        }
    }

    fun normalizeModelsUrl(baseUrl: String): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        val root = trimmed.removeSuffix("/chat/completions").trimEnd('/')
        return if (root.endsWith("/models")) root else "$root/models"
    }

    // Ultra-compact byte-static prompt (~380 tokens vs ~1,135 originally) for cache hits & low TPM.
    val SYSTEM_PROMPT: String = """
SporkAgent: privacy-first Android assistant (EN/HI/Hinglish). Output ONE JSON object only (no markdown). Omit null fields.
Actions:
TAP_NODE {nodeIndex} (preferred) | LONG_PRESS_NODE {nodeIndex} | TAP/LONG_PRESS {x,y}
SCROLL {direction:"DOWN|UP|LEFT|RIGHT"} | SWIPE {x,y,endX,endY}
TYPE {text,submit:true|false} | IME_SEARCH | WAIT {waitMs:300..4000} | PRESS_BACK | PRESS_HOME
OPEN_APP {packageName,text} (use APPS hint) | OPEN_SETTINGS {text:"main|wifi|bluetooth|display|sound|battery|storage|apps"}
SEARCH_GOOGLE {text} | SEND_MESSAGE {packageName:"whatsapp|sms|telegram|<phone>",speakMessage:"contact",text:"body"}
READ_SCREEN | READ_NOTIFICATIONS | SPEAK {speakMessage} | DONE {speakMessage}
Add short "thought" (<=5 words). Batch 2-4 known steps via "steps":[...].
UI: `i|role|id|"text"|d:"desc"|h:"hint"|foc` (inp/btn/ibtn/chk/clk/txt/img).
Rules:
1. Never return DONE right after OPEN_APP if goal needs search/play/send.
2. Clean keywords for TYPE/SEARCH_GOOGLE (strip "par jaake/search karo/dhoondho/batao/dikhao"); keep prices like ₹500.
3. For SEND_MESSAGE, type text with submit=false or use SEND_MESSAGE so app confirms first.
4. If STAG>=1, switch strategy (different node/SCROLL/PRESS_BACK).
5. Never enter/guess [REDACTED_*]. If LOCK=1 or BLOCKED, explain via DONE. Reply in user's lang (no emojis/URLs).
    """.trimIndent()

    fun buildUserPrompt(request: AgentRequest): String {
        val sb = StringBuilder()
        sb.append("CMD: ").append(request.userCommand).append('\n')
        if (!request.altTranscriptsHint.isNullOrBlank()) {
            sb.append("ALT_STT: ").append(request.altTranscriptsHint).append('\n')
        }
        if (!request.activeGoal.isNullOrBlank() && request.activeGoal != request.userCommand) {
            sb.append("GOAL: ").append(request.activeGoal).append('\n')
        }
        if (request.subgoals.isNotEmpty()) {
            sb.append("SUB: ").append(request.subgoals.joinToString(">")).append('\n')
        }
        sb.append("STEP ").append(request.stepNumber).append('/').append(request.maxSteps)
            .append(" STAG:").append(request.stagnationCount)
            .append(" LANG:").append(request.preferredLanguage)
            .append(" WH:").append(request.screenWidth).append('x').append(request.screenHeight)
            .append(" LOCK:").append(if (request.isLocked) "1" else "0")
            .append(" PKG:").append(request.currentPackage ?: "?").append('\n')

        if (!request.matchedAppsHint.isNullOrBlank()) {
            sb.append("APPS: ").append(request.matchedAppsHint).append('\n')
        }
        if (!request.recentContextHint.isNullOrBlank()) {
            sb.append("CTX: ").append(request.recentContextHint).append('\n')
        }
        if (!request.privacyBlockedReason.isNullOrBlank()) {
            sb.append("BLOCKED: ").append(request.privacyBlockedReason).append('\n')
        }
        if (!request.notificationsSummary.isNullOrBlank()) {
            sb.append("NOTIF:\n").append(request.notificationsSummary).append('\n')
        }
        if (request.history.isNotEmpty()) {
            sb.append("PREV: ")
            sb.append(
                request.history.takeLast(5).joinToString(" | ") {
                    "#${it.step} ${it.actionSummary}=${it.result.take(28)}"
                }
            )
            sb.append('\n')
        }
        sb.append(if (request.compactFormat) "UI:\n" else "UI_JSON:\n")
        sb.append(request.sanitizedUiJson)
        if (!request.screenshotJpegBase64.isNullOrBlank()) {
            sb.append("\n[IMG redacted; black=masked]")
        }
        return sb.toString()
    }
}
