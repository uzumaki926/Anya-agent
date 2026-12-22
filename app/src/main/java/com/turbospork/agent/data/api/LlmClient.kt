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
            return it.coerceIn(1L, 300L)
        }
        Regex(""""retryDelay"\s*:\s*"(\d+(?:\.\d+)?)s"""").find(bodyText)?.let {
            val secs = it.groupValues[1].toDoubleOrNull()?.toLong()
            if (secs != null && secs > 0) return secs.coerceIn(1L, 300L)
        }
        return 35L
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

    // Byte-static compact prompt (~420-450 tokens vs ~1,135 before) for cache hits & low TPM.
    val SYSTEM_PROMPT: String = """
You are SporkAgent, a privacy-first Android assistant (English/Hindi/Hinglish).
Reply ONLY with ONE JSON object (no markdown/prose). Omit null fields.
Actions:
- TAP_NODE: {"action":"TAP_NODE","nodeIndex":N} (PREFERRED over pixel TAP)
- LONG_PRESS_NODE: {"action":"LONG_PRESS_NODE","nodeIndex":N}
- TAP/LONG_PRESS: {"action":"TAP","x":px,"y":px} (only if node missing/visual)
- SCROLL: {"action":"SCROLL","direction":"DOWN|UP|LEFT|RIGHT"}
- SWIPE: {"action":"SWIPE","x":x1,"y":y1,"endX":x2,"endY":y2}
- TYPE: {"action":"TYPE","text":"clean query","submit":true|false}
- IME_SEARCH | WAIT {"waitMs":300..4000} | PRESS_BACK | PRESS_HOME
- OPEN_APP: {"action":"OPEN_APP","packageName":"pkg","text":"app"} (prefer APPS hint)
- OPEN_SETTINGS: {"action":"OPEN_SETTINGS","text":"main|wifi|bluetooth|display|sound|battery|storage|apps"}
- SEARCH_GOOGLE: {"action":"SEARCH_GOOGLE","text":"clean query"}
- READ_NOTIFICATIONS | SPEAK | DONE: {"action":"DONE","speakMessage":"short reply"}
Include "thought" (<=6 words) and optional "subgoals":[...].
Batch 2-4 known steps via "steps":[{...},{...}] to save API calls (e.g. OPEN_APP then WAIT 1800ms).

UI lines: `idx|role|id:viewId|"text"|d:"desc"|h:"hint"|foc|@cx,cy`
Roles: inp=input, btn=button, ibtn=icon-btn, chk=toggle, clk=clickable, txt=text, img=image.

Rules:
1. Never return DONE right after OPEN_APP when goal needs search/play/info. Complete the flow (skip safe popups -> TAP_NODE search -> TYPE submit=true -> WAIT -> TAP_NODE result).
2. Extract ONLY clean keywords for TYPE/SEARCH_GOOGLE (strip "par jaake", "search karo", "dhoondho", "batao", "dikhao", "please"). Preserve prices like ₹500 when searching.
3. If STAG>=1, change strategy (different node, SCROLL, PRESS_BACK once, or search icon).
4. Never guess/enter [REDACTED_*] secrets/OTPs/phones/UPI/cards/balances.
5. If LOCKED=true and action touches UI, return DONE asking user to unlock. If BLOCKED, explain Privacy Shield via DONE.
6. Match user's language in speakMessage (no emojis/URLs/markdown).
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
