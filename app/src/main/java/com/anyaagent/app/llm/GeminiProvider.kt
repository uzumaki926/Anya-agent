package com.anyaagent.app.llm

import com.anyaagent.app.core.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Google AI Studio free tier. Vision works on the free Flash models, so the
 * screenshot of the phone screen can be sent along with the text.
 */
class GeminiProvider(
    private val secure: SecureStore,
    private val client: OkHttpClient = defaultClient()
) : LlmProvider {

    override val id = "gemini"
    override val label = "Google Gemini (free tier)"
    override val defaultModel: String get() = ProviderConfigs.gemini.defaultModel

    override fun hasKey(): Boolean = secure.has(id)

    override suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val key = secure.get(id) ?: throw LlmException(LlmFailure.AUTH, "Gemini API key is not set")
        val request = Request.Builder()
            .url("$BASE/models?pageSize=200")
            .header("x-goog-api-key", key)
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw mapError(response.code, body, response.header(RETRY_AFTER_HEADER))
            }
            val models = JSONObject(body).optJSONArray("models") ?: JSONArray()
            (0 until models.length()).mapNotNull { i ->
                val o = models.getJSONObject(i)
                val methods = o.optJSONArray("supportedGenerationMethods") ?: JSONArray()
                val canGenerate = (0 until methods.length())
                    .any { methods.optString(it) == "generateContent" }
                if (!canGenerate) null else o.optString("name").removePrefix("models/")
            }
        }
    }

    override suspend fun chat(
        model: String,
        system: String,
        turns: List<LlmTurn>,
        image: LlmImage?,
        json: Boolean
    ): LlmReply = withContext(Dispatchers.IO) {
        val key = secure.get(id) ?: throw LlmException(LlmFailure.AUTH, "Gemini API key is not set")
        val contents = JSONArray()
        turns.forEach { turn ->
            val parts = JSONArray().put(JSONObject().put("text", turn.text))
            contents.put(
                JSONObject()
                    .put("role", if (turn.fromUser) "user" else "model")
                    .put("parts", parts)
            )
        }
        if (image != null && turns.isNotEmpty()) {
            val last = contents.getJSONObject(contents.length() - 1)
            last.getJSONArray("parts").put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", image.base64Jpeg)
                )
            )
        }

        val generationConfig = JSONObject()
            .put("temperature", 0.2)
            .put("maxOutputTokens", 600)
        // Forcing JSON on a plain-text reply (chat, link summary, YES/NO) made the
        // model wrap spoken lines in braces; only structured callers ask for it.
        if (json) generationConfig.put("responseMimeType", "application/json")
        val payload = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system)))
            )
            .put("contents", contents)
            .put("generationConfig", generationConfig)

        val request = Request.Builder()
            .url("$BASE/models/$model:generateContent")
            .header("x-goog-api-key", key)
            .post(payload.toString().toRequestBody(JSON))
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw mapError(response.code, body, response.header(RETRY_AFTER_HEADER))
            }
            val root = JSONObject(body)
            val candidates = root.optJSONArray("candidates")
                ?: throw LlmException(LlmFailure.BAD_RESPONSE, "Gemini returned no candidates")
            if (candidates.length() == 0) {
                throw LlmException(LlmFailure.BAD_RESPONSE, "Gemini returned an empty answer")
            }
            val parts = candidates.getJSONObject(0)
                .optJSONObject("content")
                ?.optJSONArray("parts")
                ?: throw LlmException(LlmFailure.BAD_RESPONSE, "Gemini answer had no parts")
            val text = buildString {
                for (i in 0 until parts.length()) {
                    append(parts.getJSONObject(i).optString("text"))
                }
            }
            if (text.isBlank()) throw LlmException(LlmFailure.BAD_RESPONSE, "Gemini answer was empty")
            val usage = root.optJSONObject("usageMetadata")
            val tokens = usage?.let {
                val total = it.optInt("totalTokenCount", 0)
                if (total > 0) total
                else it.optInt("promptTokenCount", 0) + it.optInt("candidatesTokenCount", 0)
            } ?: 0
            LlmReply(text, model, id, tokens)
        }
    }

    private fun mapError(
        code: Int,
        body: String,
        retryAfterHeader: String? = null
    ): LlmException = mapGeminiHttpError(code, body, retryAfterHeader)

    companion object {
        private const val BASE = "https://generativelanguage.googleapis.com/v1beta"
        private const val RETRY_AFTER_HEADER = "Retry-After"
        private val JSON = "application/json; charset=utf-8".toMediaType()

        fun short(text: String): String = text.replace("\n", " ").take(180)

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

/** Wraps an [IOException] so the router can treat it as a network failure. */
fun ioFailure(e: IOException): LlmException = LlmException(LlmFailure.NETWORK, e.message ?: "Network error")

/** 30 minutes: fallback cooldown for a daily quota reset when Google sends no delay. */
internal const val DAILY_QUOTA_HINT_MS = 30L * 60L * 1000L

/**
 * Maps a Gemini HTTP error response to a typed [LlmException], extracting any
 * Retry-After / quota reset hint. Shared by [GeminiProvider] and the lightweight
 * SmartChatEngine direct client so both pace and fail over identically.
 */
internal fun mapGeminiHttpError(
    code: Int,
    body: String,
    retryAfterHeader: String? = null
): LlmException {
    val quotaLike = code == 429 ||
        body.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
        isDailyGeminiQuota(body)
    if (quotaLike) {
        val daily = isDailyGeminiQuota(body)
        val hinted = extractRetryAfterMs(retryAfterHeader, body)
        // A daily free-tier reset is far away; with no explicit delay, back off long
        // enough to avoid hammering a closed quota while still allowing failover.
        val delay = hinted ?: if (daily) DAILY_QUOTA_HINT_MS else null
        return LlmException(
            LlmFailure.RATE_LIMIT,
            "Gemini free-tier limit reached",
            retryAfterMs = delay
        )
    }
    return when (code) {
        400 -> if (body.contains("API key", true)) {
            LlmException(LlmFailure.AUTH, "Gemini rejected the API key")
        } else {
            LlmException(LlmFailure.BAD_RESPONSE, "Gemini: ${GeminiProvider.short(body)}")
        }
        401, 403 -> LlmException(LlmFailure.AUTH, "Gemini key is not allowed: ${GeminiProvider.short(body)}")
        404 -> LlmException(LlmFailure.MODEL_MISSING, "Gemini model not found: ${GeminiProvider.short(body)}")
        in 500..599 -> LlmException(LlmFailure.SERVER, "Gemini server error $code")
        else -> LlmException(LlmFailure.BAD_RESPONSE, "Gemini error $code: ${GeminiProvider.short(body)}")
    }
}

/**
 * True when a Gemini error body describes the DAILY free-tier quota rather than a
 * short per-minute burst. Google uses several spellings across API versions.
 */
internal fun isDailyGeminiQuota(body: String?): Boolean {
    if (body.isNullOrEmpty()) return false
    val b = body.lowercase()
    return b.contains("perday") ||
        b.contains("per_day") ||
        b.contains("daily") ||
        b.contains("generate_content_free_tier_requests") ||
        b.contains("free_tier_requests")
}

/**
 * Extracts a retry delay in milliseconds from a Retry-After header and/or a provider
 * error body. Dependency-free and defensive: understands delta-seconds, an HTTP date,
 * protobuf-style `"retryDelay":"42s"` and `"seconds":42` / `"retry_after":42` fields.
 * Returns null when no delay is present or parseable.
 */
internal fun extractRetryAfterMs(headerValue: String?, body: String?): Long? {
    parseRetryAfterHeader(headerValue)?.let { return it }
    if (body.isNullOrEmpty()) return null
    // "retryDelay": "42s" / "42.5s" (google.rpc.RetryInfo).
    Regex(
        "\"retryDelay\"\\s*:\\s*\"([0-9]+(?:\\.[0-9]+)?)s\"",
        RegexOption.IGNORE_CASE
    )
        .find(body)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let {
            return (it * 1000L).toLong()
        }
    // "seconds": "42" or "seconds": 42, plus OpenAI-style retry_after/retryAfter.
    Regex(
        "\"(?:seconds|retry_after|retryAfter)\"\\s*:\\s*\"?([0-9]+)\"?",
        RegexOption.IGNORE_CASE
    ).find(body)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
        return it * 1000L
    }
    return null
}

private fun parseRetryAfterHeader(value: String?): Long? {
    val v = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    // Delta-seconds form.
    v.toLongOrNull()?.let { return it.coerceAtLeast(0L) * 1000L }
    // HTTP-date form (RFC 7231): "Wed, 21 Oct 2015 07:28:00 GMT".
    return runCatching {
        val format = java.text.SimpleDateFormat(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            java.util.Locale.US
        )
        format.timeZone = java.util.TimeZone.getTimeZone("GMT")
        val date = format.parse(v) ?: return@runCatching null
        (date.time - System.currentTimeMillis()).coerceAtLeast(0L)
    }.getOrNull()
}
