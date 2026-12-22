package com.turbospork.agent.data.api

import kotlinx.coroutines.CancellationException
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
 * Groq API client (OpenAI-compatible /chat/completions + /models discovery).
 * Supports multimodal vision models (e.g. qwen/qwen3.8-27b) and fast text fallbacks
 * (e.g. openai/gpt-oss-120b, openai/gpt-oss-20b).
 */
class GroqProvider(private val client: OkHttpClient) : LlmProvider {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun nextAction(
        config: ProviderConfig,
        request: AgentRequest
    ): LlmResult = withContext(Dispatchers.IO) {
        val endpoint = LlmClient.normalizeCompletionsUrl(config.baseUrl)
        val allowVision = ModelRouter.inferVisionSupport(LlmProviderType.GROQ, config.model)

        val first = sendRequest(
            endpoint = endpoint,
            apiKey = config.apiKey,
            model = config.model,
            request = request,
            includeVision = allowVision && !request.screenshotJpegBase64.isNullOrBlank(),
            useJsonMode = true,
            includeReasoningEffort = true
        )

        if (first is LlmResult.Error && first.code == 400) {
            if (first.message.contains("reasoning", ignoreCase = true)) {
                return@withContext sendRequest(
                    endpoint, config.apiKey, config.model, request,
                    includeVision = allowVision && !request.screenshotJpegBase64.isNullOrBlank(),
                    useJsonMode = true,
                    includeReasoningEffort = false
                )
            }
            if (allowVision && !request.screenshotJpegBase64.isNullOrBlank() &&
                first.message.contains("image", ignoreCase = true)
            ) {
                return@withContext sendRequest(
                    endpoint, config.apiKey, config.model, request,
                    includeVision = false, useJsonMode = false, includeReasoningEffort = false
                )
            }
            if (first.message.contains("response_format", ignoreCase = true) ||
                first.message.contains("json", ignoreCase = true)
            ) {
                return@withContext sendRequest(
                    endpoint, config.apiKey, config.model, request,
                    includeVision = allowVision && !request.screenshotJpegBase64.isNullOrBlank(),
                    useJsonMode = false,
                    includeReasoningEffort = true
                )
            }
        }
        first
    }

    override suspend fun listModels(config: ProviderConfig): Result<List<DiscoveredModel>> =
        OpenAICompatProvider.fetchOpenAiModels(client, config)

    override suspend fun testConnection(config: ProviderConfig): Result<String> =
        withContext(Dispatchers.IO) {
            val endpoint = LlmClient.normalizeCompletionsUrl(config.baseUrl)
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
                        val reply = extractContent(body).ifBlank { "OK" }.take(40)
                        Result.success("Connected to Groq ${config.model} ($reply)")
                    } else {
                        Result.failure(Exception(formatError(response.code, body, config.model, config.apiKey)))
                    }
                }
            } catch (e: IOException) {
                Result.failure(Exception(LlmClient.sanitizeError("Network error: ${e.message}", config.apiKey)))
            } catch (e: Exception) {
                Result.failure(Exception(LlmClient.sanitizeError(e.message.orEmpty(), config.apiKey)))
            }
        }

    private suspend fun sendRequest(
        endpoint: String,
        apiKey: String,
        model: String,
        request: AgentRequest,
        includeVision: Boolean,
        useJsonMode: Boolean,
        includeReasoningEffort: Boolean = true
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
            .put("max_completion_tokens", 480)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", LlmClient.SYSTEM_PROMPT))
                    .put(JSONObject().put("role", "user").put("content", userContent))
            )

        if (includeReasoningEffort) {
            val lowerModel = model.lowercase()
            when {
                lowerModel.contains("gpt-oss") -> payload.put("reasoning_effort", "low")
                lowerModel.contains("qwen3.8") -> payload.put("reasoning_effort", "none")
            }
        }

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
            LlmClient.executeCancellable(httpRequest).use { response ->
                val body = response.body?.string().orEmpty()
                val headers = LlmClient.parseRateLimitHeaders(response)
                when {
                    response.code == 429 -> {
                        val isDaily = LlmClient.isDailyQuotaExhausted(response, body)
                        val retry = LlmClient.parseRetryAfterSeconds(response, body)
                        val msg = if (isDaily) {
                            "Groq daily limit (RPD/TPD) reached for $model."
                        } else {
                            "Groq rate limit hit (429). Cooldown ${retry}s."
                        }
                        LlmResult.RateLimited(retry, msg, isDailyQuota = isDaily)
                    }
                    response.code == 401 || response.code == 403 -> {
                        LlmResult.AuthError(response.code, formatError(response.code, body, model, apiKey))
                    }
                    response.code == 404 -> {
                        LlmResult.ModelUnavailable(404, formatError(404, body, model, apiKey))
                    }
                    response.code >= 500 -> {
                        LlmResult.ServerSpike(response.code, formatError(response.code, body, model, apiKey))
                    }
                    !response.isSuccessful -> {
                        LlmResult.Error(response.code, formatError(response.code, body, model, apiKey), recoverable = false)
                    }
                    else -> {
                        val text = extractContent(body)
                        val usage = OpenAICompatProvider.extractOpenAiUsage(body)
                        ActionParser.parse(text, request.screenWidth, request.screenHeight).fold(
                            onSuccess = { LlmResult.Success(text, it, LlmProviderType.GROQ, model, usage, headers) },
                            onFailure = {
                                LlmResult.Error(
                                    422,
                                    LlmClient.sanitizeError("Invalid AI JSON: ${it.message}", apiKey),
                                    recoverable = true
                                )
                            }
                        )
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            LlmResult.ServerSpike(0, LlmClient.sanitizeError("Network timeout/drop: ${e.message}", apiKey))
        } catch (e: Exception) {
            LlmResult.Error(-1, LlmClient.sanitizeError("Groq error: ${e.message}", apiKey), recoverable = false)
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

    private fun formatError(code: Int, body: String, model: String, apiKey: String): String {
        val raw = try {
            JSONObject(body).optJSONObject("error")?.optString("message", "").orEmpty()
        } catch (_: Exception) {
            ""
        }
        val safe = LlmClient.sanitizeError(raw, apiKey)
        return when (code) {
            401, 403 -> "Groq API key unauthorized ($code). Skipping to next provider."
            404 -> "Groq model '$model' unavailable (404)."
            429 -> "Groq rate limit hit (429)."
            else -> "Groq HTTP $code: ${safe.take(120)}"
        }
    }
}
