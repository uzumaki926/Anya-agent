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
 * Google Gemini REST API client (v1beta generateContent + dynamic models.list).
 * Uses `x-goog-api-key` header exclusively (never puts API keys in query URLs).
 */
class GeminiProvider(private val client: OkHttpClient) : LlmProvider {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun nextAction(
        config: ProviderConfig,
        request: AgentRequest
    ): LlmResult = withContext(Dispatchers.IO) {
        val base = config.baseUrl.trimEnd('/')
        val model = config.model.trim().removePrefix("models/")
        val endpoint = "$base/v1beta/models/$model:generateContent"

        val parts = JSONArray().apply {
            put(JSONObject().put("text", LlmClient.buildUserPrompt(request)))
            if (!request.screenshotJpegBase64.isNullOrBlank()) {
                put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject()
                            .put("mime_type", "image/jpeg")
                            .put("data", request.screenshotJpegBase64)
                    )
                )
            }
        }

        val lowerModel = model.lowercase()
        val first = sendGeminiRequest(endpoint, model, config.apiKey, request, parts, lowerModel, includeThinkingConfig = true)
        if (first is LlmResult.Error && first.code == 400 &&
            (first.message.contains("thinking", ignoreCase = true) ||
                first.message.contains("unknown name", ignoreCase = true))
        ) {
            return@withContext sendGeminiRequest(endpoint, model, config.apiKey, request, parts, lowerModel, includeThinkingConfig = false)
        }
        first
    }

    private suspend fun sendGeminiRequest(
        endpoint: String,
        model: String,
        apiKey: String,
        request: AgentRequest,
        parts: JSONArray,
        lowerModel: String,
        includeThinkingConfig: Boolean
    ): LlmResult {
        val genConfig = JSONObject()
            .put("responseMimeType", "application/json")
            .put("temperature", 0.2)
            .put("maxOutputTokens", 420)

        if (includeThinkingConfig) {
            // Suppress hidden reasoning tokens that burn free-tier quota & truncate JSON
            val thinkingObj = when {
                lowerModel.contains("gemini-2.5") ->
                    JSONObject().put("thinkingBudget", 0)
                lowerModel.contains("gemini-3.8") || lowerModel.contains("gemini-3.7") ->
                    JSONObject().put("thinkingLevel", "low")
                lowerModel.contains("gemini-3") ->
                    JSONObject().put("thinkingLevel", "minimal")
                else -> null
            }
            if (thinkingObj != null) {
                genConfig.put("thinkingConfig", thinkingObj)
            }
        }

        val payload = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", LlmClient.SYSTEM_PROMPT))
                )
            )
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", parts)
                )
            )
            .put("generationConfig", genConfig)

        val httpRequest = Request.Builder()
            .url(endpoint)
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        return executeGeminiCall(httpRequest, model, apiKey, request.screenWidth, request.screenHeight)
    }

    override suspend fun listModels(config: ProviderConfig): Result<List<DiscoveredModel>> =
        withContext(Dispatchers.IO) {
            val base = config.baseUrl.trimEnd('/')
            val endpoint = "$base/v1beta/models?pageSize=100"

            val httpRequest = Request.Builder()
                .url(endpoint)
                .addHeader("x-goog-api-key", config.apiKey)
                .get()
                .build()

            try {
                client.newCall(httpRequest).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(
                            Exception(formatErrorMessage(response.code, body, "", config.apiKey))
                        )
                    }
                    val modelsArray = JSONObject(body).optJSONArray("models") ?: JSONArray()
                    val discovered = mutableListOf<DiscoveredModel>()
                    for (i in 0 until modelsArray.length()) {
                        val obj = modelsArray.getJSONObject(i)
                        val methods = obj.optJSONArray("supportedGenerationMethods")
                        var supportsGenerate = false
                        if (methods != null) {
                            for (m in 0 until methods.length()) {
                                if (methods.optString(m) == "generateContent") {
                                    supportsGenerate = true
                                    break
                                }
                            }
                        }
                        if (!supportsGenerate) continue

                        val id = obj.optString("name", "").removePrefix("models/").trim()
                        if (id.isBlank()) continue
                        val lower = id.lowercase()
                        if (lower.contains("embedding") || lower.contains("imagen") ||
                            lower.contains("veo") || lower.contains("tts") ||
                            lower.contains("aqa") || lower.contains("whisper") ||
                            lower.contains("robotics")
                        ) continue

                        val displayName = obj.optString("displayName", id).ifBlank { id }
                        val supportsVision = ModelRouter.inferVisionSupport(LlmProviderType.GEMINI, id)
                        val isFast = ModelRouter.inferFastTier(id)
                        val score = ModelRouter.scoreModel(
                            provider = LlmProviderType.GEMINI,
                            modelId = id,
                            supportsVision = supportsVision,
                            isFreeHint = lower.contains("flash") || lower.contains("lite")
                        )
                        if (score > -50) {
                            discovered.add(
                                DiscoveredModel(
                                    id = id,
                                    displayName = displayName,
                                    supportsVision = supportsVision,
                                    isFastTier = isFast,
                                    score = score,
                                    provider = LlmProviderType.GEMINI,
                                    isFreeHint = lower.contains("flash") || lower.contains("lite")
                                )
                            )
                        }
                    }
                    Result.success(discovered.sortedByDescending { it.score })
                }
            } catch (e: IOException) {
                Result.failure(Exception(LlmClient.sanitizeError("Network error: ${e.message}", config.apiKey)))
            } catch (e: Exception) {
                Result.failure(Exception(LlmClient.sanitizeError("Gemini models error: ${e.message}", config.apiKey)))
            }
        }

    override suspend fun testConnection(config: ProviderConfig): Result<String> =
        withContext(Dispatchers.IO) {
            val base = config.baseUrl.trimEnd('/')
            val model = config.model.trim().removePrefix("models/")
            val endpoint = "$base/v1beta/models/$model:generateContent"

            val payload = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", "Reply with only: OK"))
                        )
                    )
                )
                .put("generationConfig", JSONObject().put("maxOutputTokens", 16))

            val httpRequest = Request.Builder()
                .url(endpoint)
                .addHeader("x-goog-api-key", config.apiKey)
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()

            try {
                client.newCall(httpRequest).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        val reply = extractText(body).ifBlank { "OK" }.take(40)
                        Result.success("Connected to $model ($reply)")
                    } else {
                        Result.failure(Exception(formatErrorMessage(response.code, body, model, config.apiKey)))
                    }
                }
            } catch (e: IOException) {
                Result.failure(Exception(LlmClient.sanitizeError("Network error: ${e.message}", config.apiKey)))
            } catch (e: Exception) {
                Result.failure(Exception(LlmClient.sanitizeError(e.message.orEmpty(), config.apiKey)))
            }
        }

    private suspend fun executeGeminiCall(
        httpRequest: Request,
        model: String,
        apiKey: String,
        screenWidth: Int,
        screenHeight: Int
    ): LlmResult {
        return try {
            LlmClient.executeCancellable(httpRequest).use { response ->
                val body = response.body?.string().orEmpty()
                when {
                    response.code == 429 -> {
                        val isDaily = LlmClient.isDailyQuotaExhausted(response, body)
                        val retry = LlmClient.parseRetryAfterSeconds(response, body)
                        val msg = if (isDaily) {
                            "Gemini daily free-tier limit (RPD) reached for $model."
                        } else {
                            "Gemini free-tier rate limit (429). Cooldown ${retry}s."
                        }
                        LlmResult.RateLimited(
                            retryAfterSeconds = retry,
                            message = msg,
                            isDailyQuota = isDaily
                        )
                    }
                    response.code == 401 || response.code == 403 -> {
                        LlmResult.AuthError(
                            code = response.code,
                            message = formatErrorMessage(response.code, body, model, apiKey)
                        )
                    }
                    response.code == 404 -> {
                        LlmResult.ModelUnavailable(
                            code = 404,
                            message = formatErrorMessage(404, body, model, apiKey)
                        )
                    }
                    response.code == 400 && isApiKeyBadBody(body) -> {
                        LlmResult.AuthError(
                            code = 400,
                            message = "Invalid Gemini API key. Check your key in API Settings."
                        )
                    }
                    response.code >= 500 -> {
                        LlmResult.ServerSpike(
                            code = response.code,
                            message = formatErrorMessage(response.code, body, model, apiKey)
                        )
                    }
                    !response.isSuccessful -> {
                        LlmResult.Error(
                            code = response.code,
                            message = formatErrorMessage(response.code, body, model, apiKey),
                            recoverable = false
                        )
                    }
                    else -> {
                        val text = extractText(body)
                        val usage = extractUsage(body)
                        val headers = LlmClient.parseRateLimitHeaders(response)
                        ActionParser.parse(text, screenWidth, screenHeight).fold(
                            onSuccess = { LlmResult.Success(text, it, LlmProviderType.GEMINI, model, usage, headers) },
                            onFailure = {
                                LlmResult.Error(
                                    code = 422,
                                    message = LlmClient.sanitizeError("Invalid AI JSON: ${it.message}", apiKey),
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
            LlmResult.Error(-1, LlmClient.sanitizeError("Gemini error: ${e.message}", apiKey), recoverable = false)
        }
    }

    private fun extractUsage(body: String): TokenUsage {
        return try {
            val meta = JSONObject(body).optJSONObject("usageMetadata") ?: return TokenUsage()
            TokenUsage(
                promptTokens = meta.optInt("promptTokenCount", 0),
                completionTokens = meta.optInt("candidatesTokenCount", 0),
                totalTokens = meta.optInt("totalTokenCount", 0),
                cachedTokens = meta.optInt("cachedContentTokenCount", 0),
                thinkingTokens = meta.optInt("thoughtsTokenCount", 0)
            )
        } catch (_: Exception) {
            TokenUsage()
        }
    }

    private fun isApiKeyBadBody(body: String): Boolean {
        return body.contains("API key", ignoreCase = true) ||
            body.contains("API_KEY_INVALID", ignoreCase = true)
    }

    private fun extractText(body: String): String {
        return try {
            val root = JSONObject(body)
            val candidates = root.optJSONArray("candidates") ?: return ""
            if (candidates.length() == 0) return ""
            val content = candidates.getJSONObject(0).optJSONObject("content") ?: return ""
            val parts = content.optJSONArray("parts") ?: return ""
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                if (!part.optBoolean("thought", false)) {
                    val t = part.optString("text", "")
                    if (t.isNotEmpty()) sb.append(t)
                }
            }
            sb.toString().trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun formatErrorMessage(code: Int, body: String, model: String, apiKey: String): String {
        val rawMsg = try {
            JSONObject(body).optJSONObject("error")?.optString("message", "").orEmpty()
        } catch (_: Exception) {
            ""
        }
        val safeMsg = LlmClient.sanitizeError(rawMsg, apiKey)
        return when (code) {
            400 -> if (isApiKeyBadBody(body)) {
                "Invalid Gemini API key. Check your key in API Settings."
            } else {
                "Gemini rejected request (400): ${safeMsg.take(120)}"
            }
            401, 403 -> "Gemini API key unauthorized ($code). Skipping to next provider."
            404 -> "Gemini model '$model' unavailable (404)."
            429 -> "Gemini rate limit / quota hit (429)."
            else -> "Gemini HTTP $code: ${safeMsg.take(120)}"
        }
    }
}
