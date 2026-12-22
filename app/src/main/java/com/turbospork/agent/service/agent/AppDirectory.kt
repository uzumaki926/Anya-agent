package com.turbospork.agent.service.agent

import android.content.Context
import android.content.Intent
import java.util.Locale

data class InstalledAppEntry(
    val label: String,
    val packageName: String,
    val compactKey: String
)

/**
 * Lightweight in-memory index of launchable apps (5-minute TTL).
 * Instead of wasting 500–800 tokens dumping every installed app on each API call,
 * matches ONLY the top 3–5 relevant candidates locally (~25–40 tokens).
 */
class AppDirectory(private val context: Context) {

    @Volatile
    private var cache: List<InstalledAppEntry> = emptyList()

    @Volatile
    private var cachedAtMs: Long = 0L

    fun getAllApps(forceRefresh: Boolean = false): List<InstalledAppEntry> {
        val now = System.currentTimeMillis()
        val current = cache
        if (!forceRefresh && current.isNotEmpty() && (now - cachedAtMs) < CACHE_TTL_MS) {
            return current
        }
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val loaded = try {
            pm.queryIntentActivities(intent, 0)
                .mapNotNull { ri ->
                    val pkg = ri.activityInfo?.packageName?.trim().orEmpty()
                    if (pkg.isEmpty()) return@mapNotNull null
                    val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank {
                        pkg.substringAfterLast('.')
                    }
                    InstalledAppEntry(
                        label = label,
                        packageName = pkg,
                        compactKey = IntentNormalizer.compactAppKey(label)
                    )
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase(Locale.ROOT) }
        } catch (_: Exception) {
            current
        }
        cache = loaded
        cachedAtMs = now
        return loaded
    }

    /**
     * Returns up to [limit] apps whose label or package matches words inside [queryText].
     */
    fun matchTopApps(queryText: String, limit: Int = 5): List<InstalledAppEntry> {
        val normalized = IntentNormalizer.normalizeTranscript(queryText)
        val lower = normalized.lowercase(Locale.ROOT)
        val tokens = lower.split(Regex("""\s+"""))
            .map { IntentNormalizer.compactAppKey(it) }
            .filter { it.length >= 3 && it !in STOP_WORDS }
        if (tokens.isEmpty()) return emptyList()

        val compactAll = IntentNormalizer.compactAppKey(normalized)
        val apps = getAllApps()
        val scored = mutableListOf<Pair<InstalledAppEntry, Int>>()

        for (app in apps) {
            if (app.compactKey.isEmpty()) continue
            val pkgLower = app.packageName.lowercase(Locale.ROOT)
            var score = 0

            if (lower.contains(app.label.lowercase(Locale.ROOT)) && app.label.length >= 3) {
                score += 120 + app.label.length
            }
            if (app.compactKey.length >= 4 && compactAll.contains(app.compactKey)) {
                score += 95 + app.compactKey.length
            }
            for (tok in tokens) {
                when {
                    app.compactKey == tok -> score += 110
                    app.compactKey.startsWith(tok) -> score += 70
                    app.compactKey.contains(tok) -> score += 45
                    pkgLower.contains(tok) && tok.length >= 4 -> score += 30
                }
            }
            if (score > 0) {
                scored.add(app to score)
            }
        }
        return scored
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    /**
     * Finds a single confident match for fast-path local `open <app>` commands.
     */
    fun findConfidentMatch(appPhrase: String): InstalledAppEntry? {
        val norm = IntentNormalizer.normalizeTranscript(appPhrase).trim()
        val lower = norm.lowercase(Locale.ROOT)
        val compact = IntentNormalizer.compactAppKey(norm)
        if (compact.length < 3) return null

        val apps = getAllApps()
        return apps.firstOrNull { it.label.lowercase(Locale.ROOT) == lower }
            ?: apps.firstOrNull { it.compactKey == compact }
            ?: apps.firstOrNull {
                it.label.lowercase(Locale.ROOT).startsWith(lower) && lower.length >= 4
            }
            ?: apps.firstOrNull {
                it.compactKey.contains(compact) && compact.length >= 5
            }
    }

    fun formatCompactHint(matches: List<InstalledAppEntry>): String? {
        if (matches.isEmpty()) return null
        return matches.joinToString(", ") { "${it.label}=${it.packageName}" }
    }

    companion object {
        private const val CACHE_TTL_MS = 5L * 60L * 1000L

        private val STOP_WORDS = setOf(
            "the", "and", "for", "with", "from", "open", "khol", "kholo", "kholna",
            "par", "mein", "search", "serch", "find", "play", "chala", "chalao",
            "karo", "kar", "kardo", "batao", "dikhao", "mera", "mere", "liye",
            "wala", "wali", "please", "plz", "zara", "app", "video", "song", "gaana"
        )
    }
}
