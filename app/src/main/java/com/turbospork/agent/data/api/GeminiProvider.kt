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
 * Google Gemini REST API client (v1beta generateContent).
 * Uses the `x-goog-api-key` header (never places keys in query URLs).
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
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("temperature", 0.2)
                    .put("maxOutputTokens", 512)
            )

        val httpRequest = Request.Builder()
            .url(endpoint)
            .addHeader("x-goog-api-key", config.apiKey)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        executeGeminiCall(httpRequest, request.screenWidth, request.screenHeight)
    }

    override suspend fun testConnection(config: ProviderConfig): Result<String> = withContext(Dispatchers.IO) {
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
                    val reply = extractText(body).ifBlank { "OK" }.take(60)
                    Result.success("Connected to $model ($reply)")
                } else {
                    Result.failure(Exception(formatErrorMessage(response.code, body, model)))
                }
            }
        } catch (e: IOException) {
            Result.failure(Exception("Network error: ${e.message ?: "check internet connection"}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun executeGeminiCall(
        httpRequest: Request,
        screenWidth: Int,
        screenHeight: Int
    ): LlmResult {
        return try {
            client.newCall(httpRequest).execute().use { response ->
                val body = response.body?.string().orEmpty()
                when {
                    response.code == 429 -> {
                        val retry = LlmClient.parseRetryAfterSeconds(response, body)
                        LlmResult.RateLimited(
                            retryAfterSeconds = retry,
                            message = "Gemini free-tier rate limit hit (HTTP 429). Retry after ${retry}s."
                        )
                    }
                    !response.isSuccessful -> {
                        LlmResult.Error(
                            code = response.code,
                            message = formatErrorMessage(response.code, body, ""),
                            recoverable = response.code >= 500
                        )
                    }
                    else -> {
                        val text = extractText(body)
                        val parsed = ActionParser.parse(text, screenWidth, screenHeight)
                        parsed.fold(
                            onSuccess = { LlmResult.Success(text, it) },
                            onFailure = {
                                LlmResult.Error(
                                    code = 422,
                                    message = "Invalid AI action JSON: ${it.message}",
                                    recoverable = true
                                )
                            }
                        )
                    }
                }
            }
        } catch (e: IOException) {
            LlmResult.Error(0, "Network error: ${e.message ?: "connection dropped"}", recoverable = true)
        } catch (e: Exception) {
            LlmResult.Error(-1, "Gemini request error: ${e.message}", recoverable = false)
        }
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
                val isThought = part.optBoolean("thought", false)
                if (!isThought) {
                    val t = part.optString("text", "")
                    if (t.isNotEmpty()) sb.append(t)
                }
            }
            sb.toString().trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun formatErrorMessage(code: Int, body: String, model: String): String {
        val apiMsg = try {
            JSONObject(body).optJSONObject("error")?.optString("message", "").orEmpty()
        } catch (_: Exception) {
            ""
        }
        return when (code) {
            400 -> if (apiMsg.contains("API key", ignoreCase = true)) {
                "Invalid Gemini API key. Check your key in API Settings."
            } else {
                "Gemini request rejected (400): ${apiMsg.take(120)}"
            }
            401, 403 -> "Gemini API key unauthorized ($code). Verify your key and quota."
            404 -> "Model ${model.ifBlank { "selected" }} not found (404). Try gemini-3.1-flash-lite or gemini-2.5-flash-lite in API Settings."
            429 -> "Gemini free-tier rate limit exceeded (429). Wait a moment or switch provider."
            else -> "Gemini HTTP $code: ${apiMsg.take(120)}"
        }
    }
}
