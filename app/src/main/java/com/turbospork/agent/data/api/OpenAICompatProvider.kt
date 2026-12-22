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
 * OpenAI-compatible HTTPS provider supporting OpenRouter, Mistral AI, Cerebras,
 * and any user-configured custom OpenAI-compatible HTTPS endpoint.
 */
class OpenAICompatProvider(private val client: OkHttpClient) : LlmProvider {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun nextAction(
        config: ProviderConfig,
        request: AgentRequest
    ): LlmResult = withContext(Dispatchers.IO) {
        val endpoint = LlmClient.normalizeCompletionsUrl(config.baseUrl)
        val hasImage = !request.screenshotJpegBase64.isNullOrBlank() &&
            ModelRouter.inferVisionSupport(config.provider, config.model)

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

    override suspend fun listModels(config: ProviderConfig): Result<List<DiscoveredModel>> =
        fetchOpenAiModels(client, config)

    override suspend fun testConnection(config: ProviderConfig): Result<String> =
        withContext(Dispatchers.IO) {
            val endpoint = LlmClient.normalizeCompletionsUrl(config.baseUrl)
            val payload = JSONObject()
                .put("model", config.model.trim())
                .put("max_tokens", 16)
                .put(
                    "messages",
                    JSONArray().put(
                        JSONObject().put("role", "user").put("content", "Reply with only: OK")
                    )
                )

            val builder = Request.Builder()
                .url(endpoint)
                .addHeader("Authorization", "Bearer ${config.apiKey}")
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(jsonMediaType))
            applyOptionalOpenRouterHeaders(builder, endpoint)

            try {
                client.newCall(builder.build()).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        val reply = extractContent(body).ifBlank { "OK" }.take(40)
                        Result.success("Connected to ${config.provider.shortName} ${config.model} ($reply)")
                    } else {
                        Result.failure(Exception(formatError(config.provider, response.code, body, config.model, config.apiKey)))
                    }
                }
            } catch (e: IOException) {
                Result.failure(Exception(LlmClient.sanitizeError("Network error: ${e.message}", config.apiKey)))
            } catch (e: Exception) {
                Result.failure(Exception(LlmClient.sanitizeError(e.message.orEmpty(), config.apiKey)))
            }
        }

    private suspend fun sendChatCompletion(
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
            .put("max_tokens", 340)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", LlmClient.SYSTEM_PROMPT))
                    .put(JSONObject().put("role", "user").put("content", userContent))
            )

        val builder = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer ${config.apiKey}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
        applyOptionalOpenRouterHeaders(builder, endpoint)

        return try {
            LlmClient.executeCancellable(builder.build()).use { response ->
                val body = response.body?.string().orEmpty()
                val headers = LlmClient.parseRateLimitHeaders(response)
                when {
                    response.code == 429 -> {
                        val isDaily = LlmClient.isDailyQuotaExhausted(response, body)
                        val retry = LlmClient.parseRetryAfterSeconds(response, body)
                        val msg = if (isDaily) {
                            "${config.provider.shortName} daily quota (RPD/TPD) reached."
                        } else {
                            "${config.provider.shortName} rate limit (429). Cooldown ${retry}s."
                        }
                        LlmResult.RateLimited(retry, msg, isDailyQuota = isDaily)
                    }
                    response.code == 402 -> {
                        // OpenRouter / Mistral free-credit or balance exhausted -> cool provider & fail over
                        LlmResult.RateLimited(
                            retryAfterSeconds = 21_600L,
                            message = "${config.provider.shortName} credits/quota depleted (402). Skipping to next provider.",
                            isDailyQuota = true
                        )
                    }
                    response.code == 401 || response.code == 403 -> {
                        LlmResult.AuthError(
                            response.code,
                            formatError(config.provider, response.code, body, config.model, config.apiKey)
                        )
                    }
                    response.code == 404 -> {
                        LlmResult.ModelUnavailable(
                            404,
                            formatError(config.provider, 404, body, config.model, config.apiKey)
                        )
                    }
                    response.code >= 500 -> {
                        LlmResult.ServerSpike(
                            response.code,
                            formatError(config.provider, response.code, body, config.model, config.apiKey)
                        )
                    }
                    !response.isSuccessful -> {
                        LlmResult.Error(
                            response.code,
                            formatError(config.provider, response.code, body, config.model, config.apiKey),
                            recoverable = false
                        )
                    }
                    else -> {
                        val text = extractContent(body)
                        val usage = extractOpenAiUsage(body)
                        ActionParser.parse(text, request.screenWidth, request.screenHeight).fold(
                            onSuccess = { LlmResult.Success(text, it, config.provider, config.model, usage, headers) },
                            onFailure = {
                                LlmResult.Error(
                                    422,
                                    LlmClient.sanitizeError("Invalid AI JSON: ${it.message}", config.apiKey),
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
            LlmResult.ServerSpike(0, LlmClient.sanitizeError("Network timeout/drop: ${e.message}", config.apiKey))
        } catch (e: Exception) {
            LlmResult.Error(-1, LlmClient.sanitizeError("${config.provider.shortName} error: ${e.message}", config.apiKey), recoverable = false)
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

    private fun formatError(
        provider: LlmProviderType,
        code: Int,
        body: String,
        model: String,
        apiKey: String
    ): String {
        val raw = try {
            JSONObject(body).optJSONObject("error")?.optString("message", "").orEmpty()
        } catch (_: Exception) {
            ""
        }
        val safe = LlmClient.sanitizeError(raw, apiKey)
        return when (code) {
            401, 403 -> "${provider.shortName} key rejected ($code). Skipping to next provider."
            404 -> "${provider.shortName} model '$model' unavailable (404)."
            429 -> "${provider.shortName} rate limit hit (429)."
            else -> "${provider.shortName} HTTP $code: ${safe.take(120)}"
        }
    }

    companion object {
        fun extractOpenAiUsage(body: String): TokenUsage {
            return try {
                val u = JSONObject(body).optJSONObject("usage") ?: return TokenUsage()
                val promptDetails = u.optJSONObject("prompt_tokens_details")
                TokenUsage(
                    promptTokens = u.optInt("prompt_tokens", 0),
                    completionTokens = u.optInt("completion_tokens", 0),
                    totalTokens = u.optInt("total_tokens", 0),
                    cachedTokens = promptDetails?.optInt("cached_tokens", 0) ?: 0
                )
            } catch (_: Exception) {
                TokenUsage()
            }
        }

        private fun applyOptionalOpenRouterHeaders(builder: Request.Builder, endpoint: String) {
            if (endpoint.contains("openrouter.ai", ignoreCase = true)) {
                builder.addHeader("HTTP-Referer", "https://github.com/uzumaki926/turbo-spork")
                builder.addHeader("X-Title", "SporkAgent")
            }
        }

        /**
         * Queries /models on OpenAI-compatible providers (Groq, OpenRouter, Mistral, Cerebras, Custom).
         * For Cerebras, falls back to /public/v1/models if authenticated /v1/models returns 404.
         */
        suspend fun fetchOpenAiModels(
            client: OkHttpClient,
            config: ProviderConfig
        ): Result<List<DiscoveredModel>> = withContext(Dispatchers.IO) {
            val primaryUrl = LlmClient.normalizeModelsUrl(config.baseUrl)
            val attemptUrls = buildList {
                add(primaryUrl)
                if (config.provider == LlmProviderType.CEREBRAS &&
                    !primaryUrl.contains("/public/", ignoreCase = true)
                ) {
                    add("https://api.cerebras.ai/public/v1/models")
                }
            }

            var lastErr = "Failed to load models"
            for (url in attemptUrls) {
                val isPublic = url.contains("/public/", ignoreCase = true)
                val builder = Request.Builder().url(url).get()
                if (!isPublic && config.apiKey.isNotBlank()) {
                    builder.addHeader("Authorization", "Bearer ${config.apiKey}")
                }
                applyOptionalOpenRouterHeaders(builder, url)

                try {
                    client.newCall(builder.build()).execute().use { response ->
                        val body = response.body?.string().orEmpty()
                        if (!response.isSuccessful) {
                            lastErr = "${config.provider.shortName} /models HTTP ${response.code}"
                            return@use
                        }
                        val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
                        val list = mutableListOf<DiscoveredModel>()
                        for (i in 0 until data.length()) {
                            val obj = data.getJSONObject(i)
                            val id = obj.optString("id", "").trim()
                            if (id.isBlank()) continue
                            val lower = id.lowercase()
                            if (lower.contains("embed") || lower.contains("whisper") ||
                                lower.contains("tts") || lower.contains("guard") ||
                                lower.contains("moderation") || lower.contains("rerank") ||
                                lower.contains("playai")
                            ) continue

                            val name = obj.optString("name", id).ifBlank { id }
                            // Parse OpenRouter rich metadata when present
                            val modality = obj.optJSONObject("architecture")?.optString("modality", "").orEmpty()
                            val pricingPrompt = obj.optJSONObject("pricing")?.optString("prompt", "").orEmpty()
                            val isFreeHint = lower.endsWith(":free") || pricingPrompt == "0" || pricingPrompt == "0.0"
                            val hasVisionMeta = modality.contains("image", ignoreCase = true)
                            val supportsVision = hasVisionMeta || ModelRouter.inferVisionSupport(config.provider, id)
                            val isFast = ModelRouter.inferFastTier(id)
                            val score = ModelRouter.scoreModel(config.provider, id, supportsVision, isFreeHint)

                            if (score > -50) {
                                list.add(
                                    DiscoveredModel(
                                        id = id,
                                        displayName = name,
                                        supportsVision = supportsVision,
                                        isFastTier = isFast,
                                        score = score,
                                        provider = config.provider,
                                        isFreeHint = isFreeHint
                                    )
                                )
                            }
                        }
                        if (list.isNotEmpty()) {
                            return@withContext Result.success(list.sortedByDescending { it.score })
                        }
                    }
                } catch (e: IOException) {
                    lastErr = LlmClient.sanitizeError("Network error: ${e.message}", config.apiKey)
                } catch (e: Exception) {
                    lastErr = LlmClient.sanitizeError(e.message.orEmpty(), config.apiKey)
                }
            }
            Result.failure(Exception(lastErr))
        }
    }
}
