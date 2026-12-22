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

    val SYSTEM_PROMPT: String = """
You are SporkAgent (Turbo Spork), a privacy-first autonomous Android phone assistant.
Understand commands naturally in English, Hindi (Devanagari), and Hinglish.
Reply ONLY with ONE valid JSON object matching this exact schema (no markdown, no explanation):
{
  "thought": "Max 8 words",
  "subgoals": ["optional short subgoals"],
  "action": "TAP | LONG_PRESS | SWIPE | TYPE | IME_SEARCH | WAIT | PRESS_BACK | PRESS_HOME | OPEN_APP | SEARCH_GOOGLE | SPEAK | READ_NOTIFICATIONS | DONE",
  "x": null,
  "y": null,
  "endX": null,
  "endY": null,
  "text": null,
  "packageName": null,
  "speakMessage": null,
  "submit": null,
  "waitMs": null
}
You may optionally return a short compound sequence (up to 4 actions) when targets are already known:
{"thought":"...","subgoals":["..."],"steps":[{"action":"OPEN_APP","text":"VidMate"},{"action":"WAIT","waitMs":1800}]}

CRITICAL MULTI-STEP GOAL & VIDEO-APP RULES:
- Track TASK_GOAL end-to-end across app launches and package changes.
- NEVER return DONE right after OPEN_APP! Only return DONE when the target end state (e.g., search results shown, video opened/playing, or exact answer found) is ACTUALLY visible in UI_JSON / screenshot.
- VidMate / YouTube / video search flow:
  1) OPEN_APP (e.g. text="VidMate" or packageName="com.google.android.youtube")
  2) If splash/popup/overlay appears, tap Skip/Close/Not now (never ads/payments) or PRESS_BACK once.
  3) If search input is not open, TAP the top search icon/bar from UI_JSON.
  4) TYPE the clean distilled query with submit=true (or follow with IME_SEARCH).
  5) WAIT ~1500ms if results are loading, then TAP the first matching video/result to play if asked to play/watch/chala do.
- If STAGNATION_COUNT >= 1, do NOT repeat the exact same tap; try a different node, search icon, SWIPE, or PRESS_BACK once.
- If genuinely ambiguous after searching, return DONE with a brief disambiguation question in speakMessage.

CRITICAL SMART TYPING & SEARCH RULES (Hindi / Hinglish / English):
- NEVER copy the user's entire spoken sentence into "text" when typing or searching!
- Understand the user's INTENT and extract ONLY the clean keywords/content to type:
  - User: "YouTube par jaake Arijit Singh ke naye gaane search karo" -> action TYPE (if search box open) or OPEN_APP com.google.android.youtube, then TYPE text="Arijit Singh new songs", submit=true.
  - User: "Google par mere liye aaj Lucknow ka mausam dhoondh kar batao" -> action SEARCH_GOOGLE, text="Lucknow weather today", submit=true.
  - User: "Search box mein Virat Kohli ki biography likh do" -> action TYPE, text="Virat Kohli biography", submit=true.
  - User: "Amazon par saste black running shoes dikhao" -> action TYPE, text="black running shoes", submit=true.
  - User: "यूट्यूब पर नए हिंदी गाने सर्च करो" -> text="new Hindi songs" (or "नए हिंदी गाने"), submit=true.
- Strip filler command words like: "par jaake", "pe jaake", "search karo", "dhoondho", "mere liye", "likh do", "type karo", "batao", "dikhao", "please", "zara", "सर्च करो", "खोजो", "लिख दो".
- Set "submit": true when typing into a search bar or submitting a query; set "submit": false when filling a form field or drafting a message that shouldn't auto-send.

General Rules:
1. Coordinates are pixels inside screenWidth x screenHeight. For UI bounds b=[left,top,width,height], tap center: x=left+width/2, y=top+height/2.
2. NEVER guess or type values replacing [REDACTED_*] tokens (passwords, OTPs, phones, UPI, Aadhaar, PAN, cards, balances).
3. If isLocked is true and the task needs app interaction/tapping, return DONE with speakMessage politely asking the user to unlock the phone first. Safe voice answers (time, weather lookup, READ_NOTIFICATIONS) are allowed while locked.
4. If privacyBlockedReason is present, DO NOT guess screen contents; return DONE with speakMessage explaining Privacy Shield protected that screen.
5. For web lookups, use SEARCH_GOOGLE with the clean distilled query in text; once search results appear, summarize concisely and return DONE with speakMessage.
6. For "who messaged me" / "kiska message aya" / "last SMS", use READ_NOTIFICATIONS (or summarize notificationsSummary if provided, then return DONE).
7. For OPEN_APP, provide known packageName (e.g. com.google.android.youtube, com.android.chrome, com.android.settings) or app name in text.
8. When the user's goal is complete, return DONE with a brief natural speakMessage matching the user's language (no emojis, no markdown, no raw URLs).
9. Do NOT repeat identical failing taps; adapt or explain via DONE.
    """.trimIndent()

    fun buildUserPrompt(request: AgentRequest): String {
        val sb = StringBuilder()
        sb.append("USER_COMMAND: ").append(request.userCommand).append('\n')
        if (!request.activeGoal.isNullOrBlank()) {
            sb.append("TASK_GOAL: ").append(request.activeGoal).append('\n')
        }
        if (request.subgoals.isNotEmpty()) {
            sb.append("SUBGOALS: ").append(request.subgoals.joinToString(" -> ")).append('\n')
        }
        sb.append("STEP: ").append(request.stepNumber).append('/').append(request.maxSteps)
            .append(" | STAGNATION_COUNT: ").append(request.stagnationCount).append('\n')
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
        sb.append("UI_JSON (i,c,t,d,b=[x,y,w,h],cl,ed,f):\n")
        sb.append(request.sanitizedUiJson)
        if (!request.screenshotJpegBase64.isNullOrBlank()) {
            sb.append("\n(Privacy-redacted screenshot attached; black boxes mark redacted sensitive regions.)")
        }
        return sb.toString()
    }
}
