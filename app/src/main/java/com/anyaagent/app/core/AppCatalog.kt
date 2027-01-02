package com.anyaagent.app.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * The phone's installed apps, read once in the background and kept in categories
 * (music, video, chat, payment, …). The model gets a short list, so it stops guessing
 * names like "YouTube Music" that are not installed.
 */
object AppCatalog {

    private val bg = Executors.newSingleThreadExecutor()

    private fun sp(context: Context) =
        context.applicationContext.getSharedPreferences("anya_apps", Context.MODE_PRIVATE)

    private val CATEGORIES = mapOf(
        "music" to listOf(
            "spotify", "music", "saavn", "gaana", "wynk", "soundcloud", "podcast", "audio",
            "radio", "musicolet", "blackplayer", "ytmusic"
        ),
        "video" to listOf("youtube", "netflix", "prime video", "hotstar", "vlc", "mx player", "sony liv", "zee5"),
        "chat" to listOf("whatsapp", "telegram", "signal", "messenger", "instagram", "snapchat"),
        "payment" to listOf("pay", "phonepe", "paytm", "bhim", "upi", "bank"),
        "maps" to listOf("maps", "ola", "uber", "rapido"),
        "shopping" to listOf("amazon", "flipkart", "myntra", "meesho", "ajio"),
        "browser" to listOf("chrome", "browser", "firefox", "edge", "opera")
    )

    private fun categoryOf(label: String, pkg: String): String {
        val hay = (label + " " + pkg).lowercase()
        return CATEGORIES.entries.firstOrNull { e -> e.value.any { hay.contains(it) } }?.key ?: "other"
    }

    /** Scans launcher apps on a background thread; the UI never waits for it. */
    fun refresh(context: Context) {
        bg.execute {
            runCatching {
                val pm = context.packageManager
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val apps = pm.queryIntentActivities(intent, 0)
                val arr = JSONArray()
                apps.mapNotNull { it.activityInfo }
                    .distinctBy { it.packageName }
                    .sortedBy { it.loadLabel(pm).toString().lowercase() }
                    .forEach { info ->
                        val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(info.packageName)
                        arr.put(
                            JSONObject()
                                .put("label", label)
                                .put("pkg", info.packageName)
                                .put("cat", categoryOf(label, info.packageName))
                        )
                    }
                sp(context).edit().putString("apps", arr.toString()).apply()
            }
        }
    }

    private fun all(context: Context): List<JSONObject> {
        val raw = sp(context).getString("apps", null) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    /** "Spotify (com.spotify.music), …" for one category, or null when nothing is installed. */
    fun namesIn(context: Context, category: String, limit: Int = 4): String? {
        val hits = all(context).filter { it.optString("cat") == category }
        if (hits.isEmpty()) return null
        return hits.take(limit).joinToString(", ") { "${it.optString("label")} (${it.optString("pkg")})" }
    }

    /** The package of the first app in a category — "music app" resolves to what is installed. */
    fun firstPackageIn(context: Context, category: String): String? =
        all(context).firstOrNull { it.optString("cat") == category }?.optString("pkg")

    /** A short list for the prompt: only categories that actually have apps. */
    fun promptLine(context: Context): String {
        val apps = all(context)
        if (apps.isEmpty()) return ""
        return CATEGORIES.keys.mapNotNull { cat ->
            namesIn(context, cat, 3)?.let { "$cat: $it" }
        }.joinToString(" | ")
    }
}
