package com.anyaagent.app.ai

import com.anyaagent.app.llm.ProviderConfigs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
 * Small, direct Gemini chat client for natural voice conversation.
 *
 * Unlike the agent brain it does not ask for JSON or tools: it returns spoken-style
 * plain text and keeps the last few turns for simple follow-ups. Function calling
 * will be added later in the marked place.
 */
class SmartChatEngine(private val apiKey: String) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    /** Rolling context: role ("user"/"model") to text, capped to the last 10 messages. */
    private val history = mutableListOf<Pair<String, String>>()
    private val askLock = Mutex()

    private val systemPrompt =
        "Tum ek smart, natural voice assistant ho jo Android phone par bol kar baat karta hai. " +
            "Rules: (1) User ki baat Android SpeechRecognizer se aa rahi hai, isliye chhoti " +
            "spelling/word galtiyan (jaise 'call subah' = 'kal subah') context se khud samajh lo. " +
            "(2) Hindi, English aur Hinglish teenon ko easily samjho. (3) Kabhi bhi markdown " +
            "(*, #, -, backticks), emojis, ya lambi bullet lists mat likho — sirf seedhe bolne wale " +
            "sentences do. (4) Jawab short aur crisp rakho (1 se 3 lines), jab tak user detail na maange."

    val hasKey: Boolean get() = apiKey.isNotBlank()

    suspend fun ask(userText: String): String = withContext(Dispatchers.IO) {
        askLock.withLock {
            val text = userText.trim()
            if (text.isEmpty()) return@withLock "Boliye, main sun rahi hoon."
            if (apiKey.isBlank()) {
                return@withLock "Gemini API key set nahi hai. Settings me Gemini key add karo."
            }

            val contents = JSONArray()
            history.forEach { (role, message) ->
                contents.put(messageJson(role, message))
            }
            contents.put(messageJson("user", text))

            val payload = JSONObject()
                .put(
                    "system_instruction",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", systemPrompt))
                    )
                )
                .put("contents", contents)
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.7)
                        .put("maxOutputTokens", 400)
                )
            // TODO (Next step): Add "tools" JSONArray here for Function Calling (alarm, open app, etc.)

            val request = Request.Builder()
                .url("$BASE/models/${ProviderConfigs.gemini.defaultModel}:generateContent")
                .header("x-goog-api-key", apiKey)
                .post(payload.toString().toRequestBody(JSON))
                .build()

            try {
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withLock spokenError(response.code)
                    }
                    val reply = parseReply(body)
                    if (reply.isBlank()) {
                        return@withLock "Jawab khali aaya. Phir se puchiye."
                    }
                    history += "user" to text
                    history += "model" to reply
                    while (history.size > MAX_HISTORY) history.removeAt(0)
                    reply
                }
            } catch (e: IOException) {
                "Internet connection check karo, phir se bolo."
            } catch (e: Exception) {
                "Kuch galat ho gaya. Phir se bolo."
            }
        }
    }

    /** Forgets the current conversation without touching the API key or client. */
    fun clearHistory() {
        synchronized(history) {
            history.clear()
        }
    }

    private fun messageJson(role: String, text: String): JSONObject =
        JSONObject()
            .put("role", role)
            .put("parts", JSONArray().put(JSONObject().put("text", text)))

    private fun parseReply(body: String): String {
        val root = JSONObject(body)
        val candidates = root.optJSONArray("candidates") ?: return ""
        if (candidates.length() == 0) return ""
        val parts = candidates.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
            ?: return ""
        val raw = buildString {
            for (i in 0 until parts.length()) {
                append(parts.optJSONObject(i)?.optString("text").orEmpty())
            }
        }
        return raw
            .replace(Regex("[*#_`]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun spokenError(code: Int): String = when {
        code == 401 || code == 403 || code == 400 ->
            "API key galat lag rahi hai. Settings me Gemini key check karo."
        code == 429 -> "Gemini ki limit abhi khatam ho gayi hai. Thodi der baad phir bolo."
        code in 500..599 -> "Gemini server abhi busy hai. Thodi der baad try karo."
        else -> "Gemini se jawab nahi mila. Phir se bolo."
    }

    companion object {
        private const val BASE = "https://generativelanguage.googleapis.com/v1beta"
        private const val MAX_HISTORY = 10
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
