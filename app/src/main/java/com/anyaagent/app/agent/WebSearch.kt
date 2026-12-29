package com.anyaagent.app.agent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Answers "what happened / who won / how many" questions with Tavily search and keeps the
 * answer for a few hours, so the same question costs nothing the second time.
 * Nothing here touches the screen: one search, one answer.
 */
object WebSearch {

    private const val TTL = 6 * 60 * 60 * 1000L
    private const val MAX_PAGE_BYTES = 200_000

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /**
     * Page fetcher: HTTPS only, no automatic redirects (each hop is re-checked),
     * and DNS answers pointing at loopback/private/link-local ranges are refused.
     */
    private val pageClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val resolved = Dns.SYSTEM.lookup(hostname)
                if (resolved.isEmpty() || resolved.any { WebUrlPolicy.isPrivateAddress(it) }) {
                    throw java.net.UnknownHostException("blocked private address for $hostname")
                }
                return resolved
            }
        })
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

    /** Removes control chars and fence markers, then caps length. */
    fun sanitize(text: String, maxChars: Int = 2000): String {
        val cleaned = text
            .replace(ContextManager.UNTRUSTED_BEGIN, "[data]")
            .replace(ContextManager.UNTRUSTED_END, "[end]")
            .replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (cleaned.length <= maxChars) cleaned else cleaned.take(maxChars) + "…"
    }

    fun fence(label: String, text: String, maxChars: Int = 4000): String = buildString {
        append(ContextManager.UNTRUSTED_BEGIN).append(" ").append(label).append("\n")
        append(sanitize(text, maxChars))
        append("\n").append(ContextManager.UNTRUSTED_END)
    }

    /** Reads a page (a GitHub repo's README when it is a repo link) and returns sanitized text. */
    suspend fun fetchPage(url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            if (!WebUrlPolicy.isSafeFetchUrl(url)) return@runCatching null
            val repo = githubRepo(url)
            val target = if (repo != null) {
                "https://api.github.com/repos/${repo.first}/${repo.second}/readme"
            } else {
                url.trim()
            }
            if (!WebUrlPolicy.isSafeFetchUrl(target)) return@runCatching null

            fun requestFor(u: String) = Request.Builder()
                .url(u)
                .header("Accept", if (repo != null) "application/vnd.github.raw" else "text/html")
                .header("User-Agent", "AnyaAgent")
                .build()

            var request = requestFor(target)
            var decoded: String? = null
            var hops = 0
            while (decoded == null && hops <= 3) {
                var nextUrl: String? = null
                pageClient.newCall(request).execute().use { response ->
                    if (response.isRedirect) {
                        val location = response.header("Location")
                        if (location != null) {
                            val resolved = response.request.url.resolve(location)?.toString()
                            if (resolved != null && WebUrlPolicy.isSafeFetchUrl(resolved)) {
                                nextUrl = resolved
                            }
                        }
                    } else if (response.isSuccessful) {
                        val body = runCatching {
                            response.peekBody(MAX_PAGE_BYTES.toLong()).string()
                        }.getOrDefault("").take(MAX_PAGE_BYTES)
                        val text = if (repo != null) body else stripHtml(body)
                        decoded = sanitize(text, 4000).ifBlank { null }
                    }
                }
                if (decoded != null) break
                val next = nextUrl ?: return@runCatching null
                hops++
                request = requestFor(next)
            }
            decoded
        }.getOrNull()
    }

    private fun stripHtml(body: String): String = body
        .replace(Regex("<script[\\s\\S]*?</script>"), " ")
        .replace(Regex("<style[\\s\\S]*?</style>"), " ")
        .replace(Regex("<[^>]+>"), " ")
        .replace(Regex("\\s+"), " ")

    private fun githubRepo(url: String): Pair<String, String>? {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host != "github.com" && host != "www.github.com") return null
        val parts = uri.path.orEmpty().trim('/').split('/')
        if (parts.size < 2) return null
        val owner = parts[0]
        val repo = parts[1].removeSuffix(".git")
        val valid = Regex("[A-Za-z0-9_.-]+")
        if (!valid.matches(owner) || !valid.matches(repo)) return null
        return owner to repo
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
                    val json = JSONObject(response.body?.string().orEmpty().take(60_000))
                    val answer = sanitize(json.optString("answer"), 900)
                    if (answer.isNotEmpty()) return@use answer
                    val results = json.optJSONArray("results") ?: return@use null
                    val lines = (0 until results.length()).mapNotNull { i ->
                        results.optJSONObject(i)?.optString("content")
                            ?.let { sanitize(it, 240) }?.takeIf { it.isNotBlank() }
                    }
                    sanitize(lines.joinToString(" "), 900).ifBlank { null }
                }
            }.getOrNull()
        }

    /** Keyless fallback: DuckDuckGo Instant Answer API (no account/key). */
    suspend fun keyless(query: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val q = URLEncoder.encode(query, "UTF-8")
            val request = Request.Builder()
                .url("https://api.duckduckgo.com/?q=$q&format=json&no_html=1&skip_disambig=1")
                .header("User-Agent", "AnyaAgent")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val json = JSONObject(response.body?.string().orEmpty().take(60_000))
                val direct = json.optString("AbstractText").ifBlank { json.optString("Answer") }
                if (direct.isNotBlank()) return@use sanitize(direct, 700)
                val topics = json.optJSONArray("RelatedTopics")
                val parts = mutableListOf<String>()
                if (topics != null) {
                    for (i in 0 until topics.length()) {
                        val o = topics.optJSONObject(i) ?: continue
                        val t = o.optString("Text").ifBlank { o.optString("FirstURL") }
                        if (t.isNotBlank()) parts += sanitize(t, 200)
                        if (parts.size >= 4) break
                    }
                }
                parts.joinToString(" ").takeIf { it.isNotBlank() }?.let { sanitize(it, 800) }
            }
        }.getOrNull()
    }

    /**
     * Cached answer, then Tavily when a key is saved, else the keyless fallback.
     * Returned text is sanitized and length-capped; callers that send it to a model
     * must wrap it with [fence].
     */
    suspend fun answer(context: Context, query: String, tavilyKey: String = ""): String? {
        cached(context, query)?.let { return sanitize(it, 900) }
        val found = if (tavilyKey.isNotBlank()) {
            tavily(context, tavilyKey, query) ?: keyless(query)
        } else {
            keyless(query)
        }
        if (!found.isNullOrBlank()) {
            val clean = sanitize(found, 900)
            if (clean.isNotBlank()) {
                put(context, query, clean)
                return clean
            }
        }
        return null
    }
}
