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
            if (!response.isSuccessful) throw mapError(response.code, body)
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
        image: LlmImage?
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

        val payload = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system)))
            )
            .put("contents", contents)
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.2)
                    .put("maxOutputTokens", 600)
                    .put("responseMimeType", "application/json")
            )

        val request = Request.Builder()
            .url("$BASE/models/$model:generateContent")
            .header("x-goog-api-key", key)
            .post(payload.toString().toRequestBody(JSON))
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw mapError(response.code, body)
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

    private fun mapError(code: Int, body: String): LlmException = when (code) {
        400 -> if (body.contains("API key", true)) {
            LlmException(LlmFailure.AUTH, "Gemini rejected the API key")
        } else {
            LlmException(LlmFailure.BAD_RESPONSE, "Gemini: ${short(body)}")
        }
        401, 403 -> LlmException(LlmFailure.AUTH, "Gemini key is not allowed: ${short(body)}")
        404 -> LlmException(LlmFailure.MODEL_MISSING, "Gemini model not found: ${short(body)}")
        429 -> LlmException(LlmFailure.RATE_LIMIT, "Gemini free-tier limit reached")
        in 500..599 -> LlmException(LlmFailure.SERVER, "Gemini server error $code")
        else -> LlmException(LlmFailure.BAD_RESPONSE, "Gemini error $code: ${short(body)}")
    }

    companion object {
        private const val BASE = "https://generativelanguage.googleapis.com/v1beta"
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
