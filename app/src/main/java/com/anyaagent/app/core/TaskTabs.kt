package com.anyaagent.app.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * "Tabs" for tasks: every task Anya starts is remembered with the app it was working in,
 * what it was doing, and whether it finished. A new task parks the old one instead of
 * forgetting it, so "tasks" can list them and nothing is lost.
 */
object TaskTabs {

    data class Tab(
        val id: Int,
        val goal: String,
        val app: String,
        val steps: List<String>,
        val status: String,   // running / done / not done
        val note: String,
        val at: Long
    )

    private fun sp(context: Context) =
        context.applicationContext.getSharedPreferences("anya_tabs", Context.MODE_PRIVATE)

    fun list(context: Context): List<Tab> {
        val raw = sp(context).getString("tabs", null) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Tab(
                id = o.optInt("id"),
                goal = o.optString("goal"),
                app = o.optString("app"),
                steps = (o.optJSONArray("steps") ?: JSONArray()).let { s ->
                    (0 until s.length()).mapNotNull { s.optString(it).ifBlank { null } }
                },
                status = o.optString("status"),
                note = o.optString("note"),
                at = o.optLong("at")
            )
        }
    }

    private fun save(context: Context, tabs: List<Tab>) {
        val arr = JSONArray()
        tabs.take(10).forEach { t ->
            arr.put(
                JSONObject()
                    .put("id", t.id).put("goal", t.goal).put("app", t.app)
                    .put("steps", JSONArray(t.steps)).put("status", t.status)
                    .put("note", t.note).put("at", t.at)
            )
        }
        sp(context).edit().putString("tabs", arr.toString()).apply()
    }

    /** A new task opens a new tab; the earlier ones stay as they were. */
    fun open(context: Context, goal: String, app: String, steps: List<String>) {
        if (goal.isBlank()) return
        val tabs = list(context).filterNot { it.goal == goal }.toMutableList()
        val nextId = (tabs.maxOfOrNull { it.id } ?: 0) + 1
        tabs.add(0, Tab(nextId, goal, app, steps.take(8), "running", "", System.currentTimeMillis()))
        save(context, tabs)
    }

    fun finish(context: Context, goal: String, status: String, note: String) {
        val tabs = list(context).toMutableList()
        val i = tabs.indexOfFirst { it.goal == goal }
        if (i == -1) return
        tabs[i] = tabs[i].copy(status = status, note = note.take(120))
        save(context, tabs)
    }

    /** Spoken answer for "tasks" / "kaam list". */
    fun summary(context: Context): String {
        val tabs = list(context)
        if (tabs.isEmpty()) return "No tasks yet."
        return tabs.take(5).joinToString(". ") { t ->
            val state = when (t.status) {
                "done" -> "done"
                "not done" -> "not done" + if (t.note.isNotBlank()) " — ${t.note}" else ""
                else -> "still open"
            }
            "Task ${t.id}: ${t.goal.take(40)} (${t.app.ifBlank { "phone" }}) — $state"
        } + "."
    }
}

