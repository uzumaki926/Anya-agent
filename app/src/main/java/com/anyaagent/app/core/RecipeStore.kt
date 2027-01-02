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
    val at: Long = System.currentTimeMillis(),
    /** The planner's steps when the user said it worked: replay them next time, no call. */
    val plan: List<String> = emptyList(),
    /** Fingerprint of the screen this task started on; a matching screen can be replayed. */
    val sig: String = ""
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

    fun save(
        goal: String,
        actions: List<String>,
        ok: Boolean,
        note: String = "",
        plan: List<String> = emptyList(),
        sig: String = ""
    ) {
        if (goal.isBlank()) return
        val key = normalize(goal)
        val list = load()
            .filterNot { normalize(it.goal) == key }
            .toMutableList()
        list.add(
            Recipe(
                goal.trim(), actions.take(12), ok, note.trim().take(160),
                plan = plan.take(8), sig = sig.take(80)
            )
        )
        persist(list.sortedByDescending { it.at }.take(MAX))
    }

    /**
     * Same task, different name or message: "whatsapp par ratna ko msg karo hi" and
     * "whatsapp par aayush ko msg karo main ghar se nikal diya hu" are the same shape.
     * Returns the stored recipe and its steps with the old words swapped for the new ones,
     * so the planner does not have to be called again.
     */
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
        if (fills.any { it.length < 3 }) return null
        val steps = best.plan.map { step ->
            map.entries.fold(step) { acc, (slot, fill) ->
                Regex("(?i)\\b" + Regex.escape(slot) + "\\b").replace(acc) { fill }
            }
        }
        // A half-swapped plan is worse than no plan: if a step still names an old word,
        // the words did not line up, so let the planner write it fresh.
        val stillOld = steps.any { step ->
            map.keys.any { slot ->
                Regex("(?i)\\b" + Regex.escape(slot) + "\\b").containsMatchIn(step)
            }
        }
        if (stillOld) return null
        return best to steps
    }

    fun find(goal: String): Recipe? =
        load().firstOrNull { normalize(it.goal) == normalize(goal) }

    /** The last failure note for this goal, so the next try does not repeat it. */
    fun lastFailure(goal: String): String? =
        find(goal)?.takeIf { !it.ok && it.note.isNotBlank() }?.note

    fun clear() = sp.edit().remove(KEY).apply()

    /** Every stored recipe, newest first (for the Tasks screen). */
    fun list(): List<Recipe> = load().sortedByDescending { it.at }

    /** Replaces the whole recipe list — used when a backup is imported. */
    fun replaceAll(list: List<Recipe>) {
        persist(list.sortedByDescending { it.at }.take(MAX))
    }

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
                },
                sig = o.optString("sig")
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
                    .put("sig", r.sig)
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
