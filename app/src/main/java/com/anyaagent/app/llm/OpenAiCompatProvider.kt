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

/**
 * Works with every service that speaks the OpenAI chat-completions format.
 * Used for Kilo, GrexLabs, Groq, OpenRouter, Cloudflare and any custom base URL.
 *
 * Kilo and GrexLabs expose free models without any signup or API key, so
 * [requiresKey] is false for them: they count as available with no saved key,
 * and an Authorization header is only attached when the user saved one.
 * ModelRouter still checks Prefs.enabled() so they are never called until the
 * user explicitly opts in to the keyless trial.
 */
class OpenAiCompatProvider(
    override val id: String,
    override val label: String,
    private val baseUrl: String,
    override val defaultModel: String,
    private val secure: SecureStore,
    private val extraHeaders: Map<String, String> = emptyMap(),
    private val client: OkHttpClient = GeminiProvider.defaultClient(),
    private val requiresKey: Boolean = true
) : LlmProvider {

    override fun hasKey(): Boolean = !requiresKey || secure.has(id)

    /** Bearer header for key-based providers, or for an optional key on a keyless one. */
    private fun authHeader(): String? {
        val key = secure.get(id)
        if (key.isNullOrBlank()) {
            if (requiresKey) throw LlmException(LlmFailure.AUTH, "$label API key is not set")
            return null
        }
        return "Bearer $key"
    }

    private fun Request.Builder.auth(): Request.Builder {
        val header = authHeader()
        if (header != null) header("Authorization", header)
        return this
    }

    override suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/models")
            .auth()
            .apply { extraHeaders.forEach { (k, v) -> header(k, v) } }
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw mapError(response.code, body, response.header("Retry-After"))
            }
            val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
            (0 until data.length()).mapNotNull { i ->
                data.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() }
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
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", system))
        turns.forEach { turn ->
            messages.put(
                JSONObject()
                    .put("role", if (turn.fromUser) "user" else "assistant")
                    .put("content", turn.text)
            )
        }
        if (image != null && turns.isNotEmpty()) {
            val last = messages.getJSONObject(messages.length() - 1)
            val parts = JSONArray()
                .put(JSONObject().put("type", "text").put("text", last.optString("content")))
                .put(
                    JSONObject().put("type", "image_url").put(
                        "image_url",
                        JSONObject().put("url", "data:image/jpeg;base64,${image.base64Jpeg}")
                    )
                )
            last.put("content", parts)
        }

        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.2)
            .put("max_tokens", 600)
        // JSON mode keeps the agent protocol parseable on providers that support it;
        // plain-text callers disable it so a spoken reply is not forced into braces.
        if (json && (id == "groq" || id == "openrouter" || id == "kilo" || id == "grexlabs")) {
            payload.put("response_format", JSONObject().put("type", "json_object"))
        }

        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/chat/completions")
            .auth()
            .apply { extraHeaders.forEach { (k, v) -> header(k, v) } }
            .post(payload.toString().toRequestBody(JSON))
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw mapError(response.code, body, response.header("Retry-After"))
            }
            val root = JSONObject(body)
            val choices = root.optJSONArray("choices")
                ?: throw LlmException(LlmFailure.BAD_RESPONSE, "$label returned no choices")
            if (choices.length() == 0) {
                throw LlmException(LlmFailure.BAD_RESPONSE, "$label returned an empty answer")
            }
            val text = choices.getJSONObject(0)
                .optJSONObject("message")
                ?.optString("content")
                .orEmpty()
            if (text.isBlank()) throw LlmException(LlmFailure.BAD_RESPONSE, "$label answer was empty")
            val usage = root.optJSONObject("usage")
            val tokens = usage?.let {
                val total = it.optInt("total_tokens", 0)
                if (total > 0) total
                else it.optInt("prompt_tokens", 0) + it.optInt("completion_tokens", 0)
            } ?: 0
            LlmReply(text, model, id, tokens)
        }
    }

    private fun mapError(
        code: Int,
        body: String,
        retryAfterHeader: String? = null
    ): LlmException = when (code) {
        // The provider's own words matter here: "key is not allowed" and "quota" look the same
        // to a user, so the status and a slice of the body are shown.
        401, 403 -> LlmException(LlmFailure.AUTH, "$label key not allowed ($code): ${GeminiProvider.short(body)}")
        402 -> LlmException(LlmFailure.AUTH, "$label needs credit ($code): ${GeminiProvider.short(body)}")
        404 -> LlmException(LlmFailure.MODEL_MISSING, "$label model not found ($code): ${GeminiProvider.short(body)}")
        // The response is in scope at the throw site, so honor Retry-After / retry_after
        // instead of always applying the fixed 90s cooldown.
        429 -> LlmException(
            LlmFailure.RATE_LIMIT,
            "$label 429: ${GeminiProvider.short(body)}",
            retryAfterMs = extractRetryAfterMs(retryAfterHeader, body)
        )
        in 500..599 -> LlmException(LlmFailure.SERVER, "$label server error $code: ${GeminiProvider.short(body)}")
        else -> LlmException(LlmFailure.BAD_RESPONSE, "$label error $code: ${GeminiProvider.short(body)}")
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        fun groq(secure: SecureStore) = OpenAiCompatProvider(
            id = "groq",
            label = "Groq (free tier)",
            baseUrl = "https://api.groq.com/openai/v1",
            defaultModel = ProviderConfigs.groq.defaultModel,
            secure = secure
        )

        /**
         * Kilo AI Gateway: free Nemotron models, keyless (~200 req/hour per IP).
         * Default is Nemotron 3.5 Super VL (text + image) so screenshots work too.
         */
        fun kilo(secure: SecureStore, baseUrlOverride: String = "") = OpenAiCompatProvider(
            id = "kilo",
            label = "Kilo AI Gateway (Nemotron, keyless trial)",
            baseUrl = baseUrlOverride.ifBlank { "https://ai-gateway.kilo.ai/api/v1" },
            defaultModel = ProviderConfigs.kilo.defaultModel,
            secure = secure,
            requiresKey = false
        )

        /**
         * GrexLabs (India): keyless :free models. The www host is required — the apex
         * domain answers with a 301 that turns a POST into a failing GET.
         */
        fun grexlabs(secure: SecureStore, baseUrlOverride: String = "") = OpenAiCompatProvider(
            id = "grexlabs",
            label = "GrexLabs (India, keyless trial)",
            baseUrl = baseUrlOverride.ifBlank { "https://www.grexlabs.in/api/v1" },
            defaultModel = ProviderConfigs.grexlabs.defaultModel,
            secure = secure,
            requiresKey = false
        )

        /** DeepSeek — OpenAI-compatible, key-based. Model: deepseek-flash (V4.1 Flash). */
        fun deepseek(secure: SecureStore) = OpenAiCompatProvider(
            id = "deepseek",
            label = "DeepSeek",
            baseUrl = "https://api.deepseek.com",
            defaultModel = ProviderConfigs.deepseek.defaultModel,
            secure = secure
        )

        fun openRouter(secure: SecureStore) = OpenAiCompatProvider(
            id = "openrouter",
            label = "OpenRouter (free models)",
            baseUrl = "https://openrouter.ai/api/v1",
            defaultModel = ProviderConfigs.openrouter.defaultModel,
            secure = secure,
            extraHeaders = mapOf(
                "HTTP-Referer" to "https://github.com/uzumaki926/turbo-spork",
                "X-Title" to "AnyaAgent"
            )
        )

        fun cloudflare(secure: SecureStore, accountId: String) = OpenAiCompatProvider(
            id = "cloudflare",
            label = "Cloudflare Workers AI",
            baseUrl = "https://api.cloudflare.com/client/v4/accounts/$accountId/ai/v1",
            defaultModel = ProviderConfigs.cloudflare.defaultModel,
            secure = secure
        )

        fun custom(secure: SecureStore, baseUrl: String) = OpenAiCompatProvider(
            id = "custom",
            label = "Custom OpenAI-compatible",
            baseUrl = baseUrl,
            defaultModel = "",
            secure = secure
        )
    }
}

internal fun ignoreIo(block: () -> Unit) {
    try {
        block()
    } catch (_: IOException) {
        // deliberately ignored: the caller reports the failure it cares about
    }
}
