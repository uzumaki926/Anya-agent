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
 * Generic OpenAI-compatible HTTPS client (OpenRouter or any custom HTTPS endpoint).
 */
class OpenAICompatProvider(private val client: OkHttpClient) : LlmProvider {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun nextAction(
        config: ProviderConfig,
        request: AgentRequest
    ): LlmResult = withContext(Dispatchers.IO) {
        val endpoint = GroqProvider.normalizeCompletionsUrl(config.baseUrl)
        val hasImage = !request.screenshotJpegBase64.isNullOrBlank()

        val first = sendChatCompletion(endpoint, config, request, includeImage = hasImage)
        if (first is LlmResult.Error && first.code == 400 && hasImage &&
            (first.message.contains("image", ignoreCase = true) ||
                first.message.contains("multimodal", ignoreCase = true) ||
                first.message.contains("vision", ignoreCase = true))
        ) {
            return@withContext sendChatCompletion(endpoint, config, request, includeImage = false)
        }
        first
    }

    override suspend fun testConnection(config: ProviderConfig): Result<String> = withContext(Dispatchers.IO) {
        val endpoint = GroqProvider.normalizeCompletionsUrl(config.baseUrl)
        val payload = JSONObject()
            .put("model", config.model.trim())
            .put("max_tokens", 16)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject().put("role", "user").put("content", "Reply with only: OK")
                )
            )

        val requestBuilder = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer ${config.apiKey}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
        applyOptionalOpenRouterHeaders(requestBuilder, endpoint)

        try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val reply = extractContent(body).ifBlank { "OK" }.take(60)
                    Result.success("Connected to ${config.model} ($reply)")
                } else {
                    Result.failure(Exception(formatError(response.code, body)))
                }
            }
        } catch (e: IOException) {
            Result.failure(Exception("Network error: ${e.message ?: "check internet connection"}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun sendChatCompletion(
        endpoint: String,
        config: ProviderConfig,
        request: AgentRequest,
        includeImage: Boolean
    ): LlmResult {
        val userContent: Any = if (includeImage && !request.screenshotJpegBase64.isNullOrBlank()) {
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
            .put("model", config.model.trim())
            .put("temperature", 0.2)
            .put("max_tokens", 512)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", LlmClient.SYSTEM_PROMPT))
                    .put(JSONObject().put("role", "user").put("content", userContent))
            )

        val requestBuilder = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer ${config.apiKey}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
        applyOptionalOpenRouterHeaders(requestBuilder, endpoint)

        return try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                val body = response.body?.string().orEmpty()
                when {
                    response.code == 429 -> {
                        val retry = LlmClient.parseRetryAfterSeconds(response, body)
                        LlmResult.RateLimited(
                            retryAfterSeconds = retry,
                            message = "Provider rate limit hit (HTTP 429). Retry after ${retry}s."
                        )
                    }
                    !response.isSuccessful -> {
                        LlmResult.Error(
                            code = response.code,
                            message = formatError(response.code, body),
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
            LlmResult.Error(-1, "API request error: ${e.message}", recoverable = false)
        }
    }

    private fun applyOptionalOpenRouterHeaders(builder: Request.Builder, endpoint: String) {
        if (endpoint.contains("openrouter.ai", ignoreCase = true)) {
            builder.addHeader("HTTP-Referer", "https://github.com/uzumaki926/turbo-spork")
            builder.addHeader("X-Title", "SporkAgent")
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

    private fun formatError(code: Int, body: String): String {
        val msg = try {
            JSONObject(body).optJSONObject("error")?.optString("message", "").orEmpty()
        } catch (_: Exception) {
            ""
        }
        return when (code) {
            401, 403 -> "API key rejected ($code). Verify your key and model permissions."
            404 -> "Endpoint or model not found (404). Check Base URL and model name."
            429 -> "Rate limit hit (429). Wait or try another free model."
            else -> "HTTP $code: ${msg.take(140)}"
        }
    }
}
