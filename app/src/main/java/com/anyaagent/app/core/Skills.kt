package com.anyaagent.app.core

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * User-written skills: one small JSON file per skill in `files/skills/`.
 *
 * {"name": "Good night message", "triggers": ["good night", "gn"], "steps": ["WhatsApp kholo", ...]}
 *
 * When the task matches a trigger, its steps become the plan — no planner call.
 */
object Skills {

    data class Skill(val name: String, val triggers: List<String>, val steps: List<String>)

    fun dir(context: Context): File = File(context.filesDir, "skills").apply { mkdirs() }

    fun load(context: Context): List<Skill> {
        val out = mutableListOf<Skill>()
        val files = dir(context).listFiles { f -> f.name.endsWith(".json") } ?: return out
        for (f in files) {
            runCatching {
                val o = JSONObject(f.readText())
                val name = o.optString("name").ifBlank { f.nameWithoutExtension }
                val triggers = o.optJSONArray("triggers")
                    ?.let { a -> (0 until a.length()).map { a.optString(it) } }?.filter { it.isNotBlank() }
                    ?: emptyList()
                val steps = o.optJSONArray("steps")
                    ?.let { a -> (0 until a.length()).map { a.optString(it) } }?.filter { it.isNotBlank() }
                    ?: emptyList()
                if (steps.isNotEmpty() && triggers.isNotEmpty()) out += Skill(name, triggers, steps)
            }
        }
        return out
    }

    /** The first skill whose trigger appears in the task, or null. */
    fun match(context: Context, task: String): Skill? {
        val t = task.lowercase().trim()
        if (t.isEmpty()) return null
        return load(context).firstOrNull { skill ->
            skill.triggers.any { trigger -> t.contains(trigger.lowercase().trim()) }
        }
    }

    fun count(context: Context): Int = load(context).size
}
