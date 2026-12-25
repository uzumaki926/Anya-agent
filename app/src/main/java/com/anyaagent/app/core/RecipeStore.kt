package com.anyaagent.app.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Recipe(
    val goal: String,
    val actions: List<String>,
    val ok: Boolean,
    val note: String = "",
    val at: Long = System.currentTimeMillis(),
    val plan: List<String> = emptyList()
)

class RecipeStore(context: Context) {

    private val sp = context.getSharedPreferences("anya_recipes", Context.MODE_PRIVATE)

    fun save(goal: String, actions: List<String>, ok: Boolean, note: String = "", plan: List<String> = emptyList()) {
        if (goal.isBlank()) return
        val key = normalize(goal)
        val list = load()
            .filterNot { normalize(it.goal) == key }
            .toMutableList()
        list.add(Recipe(goal.trim(), actions.take(12), ok, note.trim().take(160), plan = plan.take(8)))
        persist(list.sortedByDescending { it.at }.take(MAX))
    }

    fun findTemplate(task: String): Pair<Recipe, List<String>>? {
        val newWords = normalize(task).split(" ").filter { it.isNotBlank() }
        if (newWords.size < 3) return null
        val newSet = newWords.toSet()
        val best = load().firstOrNull { r ->
            if (!r.ok || r.plan.isEmpty()) return@firstOrNull false
            val rw = normalize(r.goal).split(" ").filter { it.isNotBlank() }
            if (rw.size < 3) return@firstOrNull false
            val common = rw.count { it in newSet }
            common.toDouble() / maxOf(rw.size, newWords.size) >= 0.6
        } ?: return null
        val recipeWords = normalize(best.goal).split(" ").filter { it.isNotBlank() }
        val recipeSet = recipeWords.toSet()
        val slots = recipeWords.filter { it !in newSet }
        val fills = newWords.filter { it !in recipeSet }
        if (slots.isEmpty() || slots.size != fills.size) return null
        val map = slots.zip(fills).toMap()
        val steps = best.plan.map { step ->
            map.entries.fold(step) { acc, (slot, fill) ->
                acc.replace(slot, fill, ignoreCase = true)
            }
        }
        return best to steps
    }

    fun find(goal: String): Recipe? =
        load().firstOrNull { normalize(it.goal) == normalize(goal) }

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
                at = o.optLong("at"),
                plan = (o.optJSONArray("plan") ?: JSONArray()).let { arr ->
                    (0 until arr.length()).mapNotNull { arr.optString(it).ifBlank { null } }
                }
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
                    .put("plan", JSONArray(r.plan))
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
