package com.anyaagent.app.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One finished task: what was asked, what Anya did, and whether the user said it worked. */
data class Recipe(
    val goal: String,
    val actions: List<String>,
    val ok: Boolean,
    val note: String = "",
    val at: Long = System.currentTimeMillis()
)

/**
 * Anya's memory of finished tasks.
 *
 * A task the user marked "haan" is stored as a recipe and offered to the model next time the
 * same thing is asked ("last time this worked"). A task marked "nahi" stores the reason, so
 * the next attempt is told what went wrong instead of repeating it.
 *
 * Kept in SharedPreferences on purpose: small, no schema migration, and it can be wiped from
 * Settings in one call.
 */
class RecipeStore(context: Context) {

    private val sp = context.getSharedPreferences("anya_recipes", Context.MODE_PRIVATE)

    fun save(goal: String, actions: List<String>, ok: Boolean, note: String = "") {
        if (goal.isBlank()) return
        val key = normalize(goal)
        val list = load()
            .filterNot { normalize(it.goal) == key }
            .toMutableList()
        list.add(Recipe(goal.trim(), actions.take(12), ok, note.trim().take(160)))
        persist(list.sortedByDescending { it.at }.take(MAX))
    }

    fun find(goal: String): Recipe? =
        load().firstOrNull { normalize(it.goal) == normalize(goal) }

    /** The last failure note for this goal, so the next try does not repeat it. */
    fun lastFailure(goal: String): String? =
        find(goal)?.takeIf { !it.ok && it.note.isNotBlank() }?.note

    fun clear() = sp.edit().remove(KEY).apply()

    fun count(): Int = load().size

    private fun load(): List<Recipe> = runCatching {
        val raw = sp.getString(KEY, null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val actions = o.optJSONArray("actions") ?: JSONArray()
            Recipe(
                goal = o.optString("goal"),
                actions = (0 until actions.length()).mapNotNull { actions.optString(it).ifBlank { null } },
                ok = o.optBoolean("ok", false),
                note = o.optString("note"),
                at = o.optLong("at")
            )
        }
    }.getOrDefault(emptyList())

    private fun persist(list: List<Recipe>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(
                JSONObject()
                    .put("goal", r.goal)
                    .put("ok", r.ok)
                    .put("note", r.note)
                    .put("at", r.at)
                    .put("actions", JSONArray(r.actions))
            )
        }
        sp.edit().putString(KEY, arr.toString()).apply()
    }

    private fun normalize(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9\\u0900-\\u097F ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private companion object {
        const val KEY = "recipes"
        const val MAX = 50
    }
}
