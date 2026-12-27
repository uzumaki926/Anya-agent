package com.anyaagent.app.agent

/**
 * Keeps the prompt small in the right place.
 *
 * Token bachane ke liye instructions chhota karna galat hai (usme se quality
 * aati hai). Bachat history aur tool outputs se hoti hai: purane steps ki ek
 * line ki summary reh jaati hai, poora text nahi.
 */
object ContextManager {

    private const val MAX_STEP_CHARS = 70
    private const val WINDOW = 3
    private const val SUMMARISE_AFTER = 5

    /** Ek step line ko chhota karta hai (tool output compress). */
    fun compress(step: String): String =
        if (step.length <= MAX_STEP_CHARS) step else step.take(MAX_STEP_CHARS - 1) + "…"

    /**
     * Purane steps ko 1-2 line ki summary me badal deta hai, aur aakhri
     * [WINDOW] steps poore rakhta hai.
     */
    fun windowed(steps: List<String>): List<String> {
        if (steps.size <= SUMMARISE_AFTER) return steps.map(::compress)
        val old = steps.dropLast(WINDOW)
        val recent = steps.takeLast(WINDOW)
        val okCount = old.count { it.endsWith("ok") }
        val failCount = old.count { it.contains("fail") || it.contains("did not change") }
        val summary = "pehle $okCount step ok, $failCount fail hue"
        return listOf(summary) + recent.map(::compress)
    }

    fun buildPrompt(
        goal: String,
        plan: List<String>,
        steps: List<String>,
        screen: String,
        vision: Boolean,
        hint: String? = null,
        userNote: String? = null,
        appsLine: String? = null,
        appTip: String? = null
    ): String = buildString {
        // Exactly three blocks, nothing else. The whole history never goes to the model:
        // the goal, the last two action results, and the current screen.
        append("GOAL: ").appendLine(goal)
        if (plan.isNotEmpty()) append("PLAN: ").appendLine(plan.joinToString(" | "))
        if (!userNote.isNullOrBlank()) append("USER: ").appendLine(userNote.take(400))
        if (!appsLine.isNullOrBlank()) append("APPS: ").appendLine(appsLine.take(300))
        if (!appTip.isNullOrBlank()) append("TIP: ").appendLine(appTip.take(180))
        if (!hint.isNullOrBlank()) append("PAST: ").appendLine(hint.take(160))
        val last = steps.takeLast(2).joinToString(" -> ") { compress(it) }
        append("LAST: ").appendLine(last.ifBlank { "nothing yet" })
        append(if (vision) "SCREEN (screenshot attached; red boxes are ids, or 4x6 grid A1-D6 if empty):\n" else "SCREEN:\n")
        append(screen)
    }

    /** Repeat command cache ka key: goal + screen ka hash. */
    fun cacheKey(goal: String, screen: String): String =
        (goal.trim().lowercase() + "|" + screen.trim().lowercase()).hashCode().toString()
}
