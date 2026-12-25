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

class OpenAiCompatProvider(
    override val id: String,
    override val label: String,
    private val baseUrl: String,
    override val defaultModel: String,
    private val secure: SecureStore,
    private val extraHeaders: Map<String, String> = emptyMap(),
    private val client: OkHttpClient = GeminiProvider.defaultClient()
) : LlmProvider {

    override fun hasKey(): Boolean = secure.has(id)

    override suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/models")
            .header("Authorization", "Bearer ${keyOrThrow()}")
            .apply { extraHeaders.forEach { (k, v) -> header(k, v) } }
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw mapError(response.code, body)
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
        image: LlmImage?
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
        if (id == "groq" || id == "openrouter" || id == "kilo" || id == "grexlabs") {
            payload.put("response_format", JSONObject().put("type", "json_object"))
        }

        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/chat/completions")
            .header("Authorization", "Bearer ${keyOrThrow()}")
            .apply { extraHeaders.forEach { (k, v) -> header(k, v) } }
            .post(payload.toString().toRequestBody(JSON))
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw mapError(response.code, body)
            val choices = JSONObject(body).optJSONArray("choices")
                ?: throw LlmException(LlmFailure.BAD_RESPONSE, "$label returned no choices")
            if (choices.length() == 0) {
                throw LlmException(LlmFailure.BAD_RESPONSE, "$label returned an empty answer")
            }
            val text = choices.getJSONObject(0)
                .optJSONObject("message")
                ?.optString("content")
                .orEmpty()
            if (text.isBlank()) throw LlmException(LlmFailure.BAD_RESPONSE, "$label answer was empty")
            LlmReply(text, model, id)
        }
    }

    private fun keyOrThrow(): String =
        secure.get(id) ?: throw LlmException(LlmFailure.AUTH, "$label API key is not set")

    private fun mapError(code: Int, body: String): LlmException = when (code) {
        401, 403 -> LlmException(LlmFailure.AUTH, "$label key not allowed ($code): ${GeminiProvider.short(body)}")
        402 -> LlmException(LlmFailure.AUTH, "$label needs credit ($code): ${GeminiProvider.short(body)}")
        404 -> LlmException(LlmFailure.MODEL_MISSING, "$label model not found ($code): ${GeminiProvider.short(body)}")
        429 -> LlmException(LlmFailure.RATE_LIMIT, "$label 429: ${GeminiProvider.short(body)}")
        in 500..599 -> LlmException(LlmFailure.SERVER, "$label server error $code: ${GeminiProvider.short(body)}")
        else -> LlmException(LlmFailure.BAD_RESPONSE, "$label error $code: ${GeminiProvider.short(body)}")
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        fun groq(secure: SecureStore) = OpenAiCompatProvider(
            id = "groq",
            label = "Groq (free tier)",
            baseUrl = "https://api.groq.com/openai/v1",
            defaultModel = "qwen/qwen3.8-27b",
            secure = secure
        )

        fun kilo(secure: SecureStore, baseUrlOverride: String = "") = OpenAiCompatProvider(
            id = "kilo",
            label = "Kilo AI Gateway (Nemotron)",
            baseUrl = baseUrlOverride.ifBlank { "https://ai-gateway.kilo.ai/api/v1" },
            defaultModel = "nvidia/nemotron-3-ultra-550b-a55b:free",
            secure = secure
        )

        fun grexlabs(secure: SecureStore, baseUrlOverride: String = "") = OpenAiCompatProvider(
            id = "grexlabs",
            label = "GrexLabs (India, Nemotron)",
            baseUrl = baseUrlOverride.ifBlank { "https://grexlabs.in/api/v1" },
            defaultModel = "nvidia/nemotron-3-ultra-550b:free",
            secure = secure
        )

        fun openRouter(secure: SecureStore) = OpenAiCompatProvider(
            id = "openrouter",
            label = "OpenRouter (free models)",
            baseUrl = "https://openrouter.ai/api/v1",
            defaultModel = "openrouter/free",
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
            defaultModel = "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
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
    }
}
