package com.anyaagent.app.agent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Answers "what happened / who won / how many" questions with Tavily search and keeps the
 * answer for a few hours, so the same question costs nothing the second time.
 * Nothing here touches the screen: one search, one answer.
 */
object WebSearch {

    private const val TTL = 6 * 60 * 60 * 1000L

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun sp(context: Context) =
        context.applicationContext.getSharedPreferences("anya_webcache", Context.MODE_PRIVATE)

    private fun key(q: String) = q.lowercase().trim()

    /** Reads the cache and drops everything older than six hours. */
    private fun load(context: Context): JSONArray {
        val raw = sp(context).getString("items", null) ?: return JSONArray()
        val old = runCatching { JSONArray(raw) }.getOrNull() ?: return JSONArray()
        val fresh = JSONArray()
        val cutoff = System.currentTimeMillis() - TTL
        for (i in 0 until old.length()) {
            val o = old.optJSONObject(i) ?: continue
            if (o.optLong("at") >= cutoff) fresh.put(o)
        }
        if (fresh.length() != old.length()) {
            sp(context).edit().putString("items", fresh.toString()).apply()
        }
        return fresh
    }

    fun cached(context: Context, query: String): String? {
        val items = load(context)
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            if (o.optString("q") == key(query)) return o.optString("a").ifBlank { null }
        }
        return null
    }

    fun put(context: Context, query: String, answer: String) {
        val items = load(context)
        val out = JSONArray()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            if (o.optString("q") != key(query)) out.put(o)
        }
        out.put(
            JSONObject()
                .put("q", key(query))
                .put("a", answer)
                .put("at", System.currentTimeMillis())
        )
        sp(context).edit().putString("items", out.toString()).apply()
    }

    /** Reads a page (a GitHub repo's README when it is a repo link) and returns its text. */
    suspend fun fetchPage(url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val repo = Regex("github\\.com/([^/]+)/([^/#?]+)").find(url)
            val target = if (repo != null) {
                "https://api.github.com/repos/${repo.groupValues[1]}/${repo.groupValues[2]}/readme"
            } else url
            val request = Request.Builder()
                .url(target)
                .header("Accept", if (repo != null) "application/vnd.github.raw" else "text/html")
                .header("User-Agent", "AnyaAgent")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string().orEmpty()
                val text = if (repo != null) body else body
                    .replace(Regex("<script[\\s\\S]*?</script>"), " ")
                    .replace(Regex("<style[\\s\\S]*?</style>"), " ")
                    .replace(Regex("<[^>]+>"), " ")
                    .replace(Regex("\\s+"), " ")
                text.trim().take(4000).ifBlank { null }
            }
        }.getOrNull()
    }

    /** One Tavily call: returns the short answer (or a summary of the top results). */
    suspend fun tavily(context: Context, apiKey: String, query: String): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject()
                    .put("api_key", apiKey)
                    .put("query", query)
                    .put("search_depth", "basic")
                    .put("include_answer", true)
                    .put("max_results", 3)
                    .toString()
                val request = Request.Builder()
                    .url("https://api.tavily.com/search")
                    .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val json = JSONObject(response.body?.string().orEmpty())
                    val answer = json.optString("answer").trim()
                    if (answer.isNotEmpty()) return@use answer
                    val results = json.optJSONArray("results") ?: return@use null
                    val lines = (0 until results.length()).mapNotNull { i ->
                        results.optJSONObject(i)?.optString("content")?.take(200)
                    }
                    lines.joinToString(" ").ifBlank { null }
                }
            }.getOrNull()
        }
}
