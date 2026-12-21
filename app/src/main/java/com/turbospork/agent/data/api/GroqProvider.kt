package com.turbospork.agent.data.api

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
 * Groq API client (OpenAI-compatible chat/completions endpoint).
 * Supports multimodal vision models (e.g. qwen/qwen3.8-27b) and fast text models
 * (e.g. openai/gpt-oss-120b, openai/gpt-oss-20b) on Groq's free tier.
 */
class GroqProvider(private val client: OkHttpClient) : LlmProvider {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun nextAction(
        config: ProviderConfig,
        request: AgentRequest
    ): LlmResult = withContext(Dispatchers.IO) {
        val endpoint = normalizeCompletionsUrl(config.baseUrl)
        val allowVision = isLikelyVisionModel(config.model)

        // First attempt with json_object response_format
        val first = sendRequest(
            endpoint = endpoint,
            apiKey = config.apiKey,
            model = config.model,
            request = request,
            includeVision = allowVision && !request.screenshotJpegBase64.isNullOrBlank(),
            useJsonMode = true
        )

        // If the model rejects json_object mode or image_url, retry gracefully without it
        if (first is LlmResult.Error && first.code == 400) {
            if (allowVision && !request.screenshotJpegBase64.isNullOrBlank() &&
                first.message.contains("image", ignoreCase = true)
            ) {
                return@withContext sendRequest(
                    endpoint, config.apiKey, config.model, request,
                    includeVision = false, useJsonMode = false
                )
            }
            if (first.message.contains("response_format", ignoreCase = true) ||
                first.message.contains("json", ignoreCase = true)
            ) {
                return@withContext sendRequest(
                    endpoint, config.apiKey, config.model, request,
                    includeVision = allowVision && !request.screenshotJpegBase64.isNullOrBlank(),
                    useJsonMode = false
                )
            }
        }
        first
    }

    override suspend fun testConnection(config: ProviderConfig): Result<String> = withContext(Dispatchers.IO) {
        val endpoint = normalizeCompletionsUrl(config.baseUrl)
        val payload = JSONObject()
            .put("model", config.model.trim())
            .put("max_completion_tokens", 16)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject().put("role", "user").put("content", "Reply with only: OK")
                )
            )

        val httpRequest = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer ${config.apiKey}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        try {
            client.newCall(httpRequest).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val reply = extractContent(body).ifBlank { "OK" }.take(60)
                    Result.success("Connected to Groq ${config.model} ($reply)")
                } else {
                    Result.failure(Exception(formatError(response.code, body, config.model)))
                }
            }
        } catch (e: IOException) {
            Result.failure(Exception("Network error: ${e.message ?: "check internet connection"}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun sendRequest(
        endpoint: String,
        apiKey: String,
        model: String,
        request: AgentRequest,
        includeVision: Boolean,
        useJsonMode: Boolean
    ): LlmResult {
        val userContent: Any = if (includeVision && !request.screenshotJpegBase64.isNullOrBlank()) {
            JSONArray()
                .put(JSONObject().put("type", "text").put("text", LlmClient.buildUserPrompt(request)))
                .put(
                    JSONObject()
                        .put("type", "image_url")
                        .put(
                            "image_url",
                            JSONObject().put("url", "data:image/jpeg;base64,${request.screenshotJpegBase64}")
                        )
                )
        } else {
            LlmClient.buildUserPrompt(request)
        }

        val payload = JSONObject()
            .put("model", model.trim())
            .put("temperature", 0.2)
            .put("max_completion_tokens", 512)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", LlmClient.SYSTEM_PROMPT))
                    .put(JSONObject().put("role", "user").put("content", userContent))
            )

        if (useJsonMode) {
            payload.put("response_format", JSONObject().put("type", "json_object"))
        }

        val httpRequest = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        return try {
            client.newCall(httpRequest).execute().use { response ->
                val body = response.body?.string().orEmpty()
                when {
                    response.code == 429 -> {
                        val retry = LlmClient.parseRetryAfterSeconds(response, body)
                        LlmResult.RateLimited(
                            retryAfterSeconds = retry,
                            message = "Groq rate limit hit (HTTP 429). Retry after ${retry}s."
                        )
                    }
                    !response.isSuccessful -> {
                        LlmResult.Error(
                            code = response.code,
                            message = formatError(response.code, body, model),
                            recoverable = response.code >= 500
                        )
                    }
                    else -> {
                        val text = extractContent(body)
                        ActionParser.parse(text, request.screenWidth, request.screenHeight).fold(
                            onSuccess = { LlmResult.Success(text, it) },
                            onFailure = {
                                LlmResult.Error(422, "Invalid AI action JSON: ${it.message}", recoverable = true)
                            }
                        )
                    }
                }
            }
        } catch (e: IOException) {
            LlmResult.Error(0, "Network error: ${e.message ?: "connection dropped"}", recoverable = true)
        } catch (e: Exception) {
            LlmResult.Error(-1, "Groq request error: ${e.message}", recoverable = false)
        }
    }

    private fun extractContent(body: String): String {
        return try {
            val choices = JSONObject(body).optJSONArray("choices") ?: return ""
            if (choices.length() == 0) return ""
            choices.getJSONObject(0)
                .optJSONObject("message")
                ?.optString("content", "")
                .orEmpty()
                .trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun formatError(code: Int, body: String, model: String): String {
        val msg = try {
            JSONObject(body).optJSONObject("error")?.optString("message", "").orEmpty()
        } catch (_: Exception) {
            ""
        }
        return when (code) {
            401, 403 -> "Groq API key unauthorized ($code). Check your key in API Settings."
            404 -> "Groq model '$model' not found (404). Try qwen/qwen3.8-27b or openai/gpt-oss-120b."
            429 -> "Groq free-tier rate limit hit (429)."
            else -> "Groq HTTP $code: ${msg.take(140)}"
        }
    }

    private fun isLikelyVisionModel(model: String): Boolean {
        val lower = model.lowercase()
        return lower.contains("qwen3.8") ||
            lower.contains("vision") ||
            lower.contains("vl") ||
            lower.contains("scout") ||
            lower.contains("maverick") ||
            lower.contains("muse-spark")
    }

    companion object {
        fun normalizeCompletionsUrl(baseUrl: String): String {
            val trimmed = baseUrl.trim().trimEnd('/')
            return if (trimmed.endsWith("/chat/completions")) {
                trimmed
            } else {
                "$trimmed/chat/completions"
            }
        }
    }
}
