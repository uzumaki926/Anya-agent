package com.anyaagent.app.core

import com.anyaagent.app.agent.ScreenSnapshot

/**
 * Builds the prompt the model reads at every step, and computes the cache key so a
 * repeated goal + screen does not cost another model call.
 */
object ContextManager {

    /** Cache key: normalized goal + screen text, so identical situations reuse the action. */
    fun cacheKey(task: String, screen: String): String {
        val norm = task.lowercase().replace(Regex("\\s+"), " ").trim()
        val screenHash = screen.take(200).hashCode().toString()
        return "cache:$norm|$screenHash"
    }

    /**
     * One compact prompt per step. Short screen text first (tokens cost money),
     * then goal, plan progress, recent steps, hint from memory, and user note.
     */
    fun buildPrompt(
        goal: String,
        plan: List<String>,
        steps: List<String>,
        screen: String,
        vision: Boolean,
        hint: String?,
        userNote: String
    ): String {
        val sb = StringBuilder()
        sb.append("GOAL: $goal\n")
        if (plan.isNotEmpty()) {
            sb.append("PLAN: " + plan.joinToString(" → ") + "\n")
        }
        if (steps.isNotEmpty()) {
            sb.append("LAST STEPS: " + steps.takeLast(3).joinToString(" | ") + "\n")
        }
        if (userNote.isNotBlank()) {
            sb.append("ABOUT USER: $userNote\n")
        }
        if (hint != null) {
            sb.append("MEMORY: $hint\n")
        }
        sb.append("SCREEN:\n$screen\n")
        if (vision) {
            sb.append("(screenshot attached)\n")
        }
        sb.append("Next action (JSON):")
        return sb.toString()
    }
}
