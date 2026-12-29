package com.anyaagent.app.core

import android.content.Context
import com.anyaagent.app.agent.MemoryCommand
import org.json.JSONArray
import org.json.JSONObject

/**
 * On-device long-term memory notebook (inspired by Andee's local notebook + scenes):
 *  - User facts & preferences (synced with [Prefs.userNote], up to 1,500 chars)
 *  - Learned/saved routines ("scenes") that map a trigger phrase to a clean goal/steps
 *  - Rolling conversation summary so earlier context is preserved across turns
 */
class MemoryStore(private val context: Context, private val prefs: Prefs = Prefs(context)) {

    private val sp = context.applicationContext.getSharedPreferences("anya_memory", Context.MODE_PRIVATE)

    fun facts(): List<String> = prefs.userNote
        .split(';')
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    fun rememberFact(fact: String): Boolean {
        val clean = fact.replace(Regex("\\s+"), " ").trim().trimEnd('.', '!', '।')
        if (clean.length < 3) return false
        val merged = MemoryCommand.merge(prefs.userNote, clean, limit = MAX_FACTS_CHARS)
        val changed = merged != prefs.userNote
        prefs.userNote = merged
        return changed
    }

    fun forgetTopic(topic: String): Int {
        val q = topic.trim().lowercase()
        if (q.isEmpty()) return 0
        val current = facts()
        val kept = current.filterNot { it.lowercase().contains(q) }
        val removed = current.size - kept.size
        if (removed > 0) {
            prefs.userNote = kept.joinToString("; ")
        }
        return removed
    }

    fun clearFacts() {
        prefs.userNote = ""
    }

    fun summaryForPrompt(maxChars: Int = 500): String {
        val note = prefs.userNote.trim()
        return if (note.length <= maxChars) note else note.takeLast(maxChars).trimStart(' ', ';')
    }

    var conversationSummary: String
        get() = sp.getString(KEY_CONV_SUMMARY, "") ?: ""
        set(value) = sp.edit().putString(KEY_CONV_SUMMARY, value.trim().take(600)).apply()

    fun clearConversationSummary() {
        sp.edit().remove(KEY_CONV_SUMMARY).apply()
    }

    data class Scene(val trigger: String, val goal: String)

    fun scenes(): List<Scene> = runCatching {
        val raw = sp.getString(KEY_SCENES, null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val t = o.optString("trigger").trim()
            val g = o.optString("goal").trim()
            if (t.isNotEmpty() && g.isNotEmpty()) Scene(t, g) else null
        }
    }.getOrDefault(emptyList())

    fun saveScene(trigger: String, goal: String) {
        val t = trigger.trim()
        val g = goal.trim()
        if (t.isEmpty() || g.isEmpty()) return
        val next = scenes().filterNot { it.trigger.equals(t, ignoreCase = true) } + Scene(t, g)
        val arr = JSONArray()
        next.takeLast(MAX_SCENES).forEach { s ->
            arr.put(JSONObject().put("trigger", s.trigger).put("goal", s.goal))
        }
        sp.edit().putString(KEY_SCENES, arr.toString()).apply()
    }

    fun matchScene(utterance: String): Scene? {
        val lower = utterance.lowercase().trim()
        if (lower.isEmpty()) return null
        return scenes().firstOrNull { lower.contains(it.trigger.lowercase()) }
    }

    companion object {
        const val MAX_FACTS_CHARS = 1500
        private const val MAX_SCENES = 25
        private const val KEY_CONV_SUMMARY = "conv_summary"
        private const val KEY_SCENES = "scenes"
    }
}
