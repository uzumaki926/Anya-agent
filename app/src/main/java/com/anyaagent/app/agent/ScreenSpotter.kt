package com.anyaagent.app.agent

data class Spot(val cell: String? = null, val label: String? = null)

object ScreenSpotter {

    /** The 4×6 grid cells A1‑D6 (uppercase). */
    private val GridCells = setOf(
        "A1", "A2", "A3", "A4", "A5", "A6",
        "B1", "B2", "B3", "B4", "B5", "B6",
        "C1", "C2", "C3", "C4", "C5", "C6",
        "D1", "D2", "D3", "D4", "D5", "D6"
    )

    /**
     * System prompt: ask the model for exactly one target in JSON.
     * One-liner Hinglish/English wording; refuse guessing.
     */
    fun systemPrompt(): String = """You are helping Anya tap the correct element on a 4×6 grid (cells A1–D6).

Return exactly one JSON object with **either**:
  {"cell":"B3"}   (grid cell), or
  {"label":"Submit"}   (visible text label)

Do NOT return multiple objects, do NOT add extra keys, do NOT include any prose.
If you are unsure, return null: {"cell":null} or {"label":null}.
""".trimIndent()

    /**
     * Build the user prompt with the goal and an optional hint from the previous turn.
     * The model must reply with JSON only; no extra text.
     */
    fun userPrompt(goal: String, hint: String? = null): String {
        val hintLine = hint?.trim()?.takeIf { it.isNotBlank() }?.let { "\nHINT: $it" } ?: ""
        return StringBuilder().apply {
            append("GOAL: $goal")
            append(hintLine)
            append("\n\nTap the correct element. Return JSON only: {\"cell\":\"B3\"} or {\"label\":\"Submit\"}.")
            append("\nDo NOT add any other text, keys, or explanations.")
        }.toString()
    }

    /**
     * Tolerant JSON extraction from the model's reply.
     * - Strips ```json ... ``` and ``` fences.
     * - Extracts the first balanced JSON object.
     * - Reads the "cell" field (case‑insensitive, trimmed) and validates it is A1‑D6.
     * - Reads the "label" field (trimmed, non‑blank).
     * - Returns a Spot, or null when nothing usable is found.
     */
    fun parse(reply: String): Spot? {
        var text = reply.trim()

        // Strip code fences ```json … ``` or bare ```
        text = text.replace("```json", "").replace("```", "").trim()

        // Extract the first balanced JSON object
        val jsonStr = extractFirstJsonObject(text) ?: return null

        // Try "cell" field
        val cellRaw = stringField(jsonStr, "cell")?.trim()?.uppercase()
        val cell = if (cellRaw != null && cellRaw in GridCells) cellRaw else null

        // Try "label" field
        val labelRaw = stringField(jsonStr, "label")?.trim()
        val label = if (!labelRaw.isNullOrBlank()) labelRaw else null

        return if (cell != null || label != null) Spot(cell, label) else null
    }

    /** The string value of a top-level-ish JSON key, or null when absent/not a string. */
    private fun stringField(obj: String, key: String): String? {
        val m = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(obj)
            ?: return null
        return m.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\")
    }

    /** Extract the first balanced {...} substring that looks like a JSON object. */
    private fun extractFirstJsonObject(text: String): String? {
        var i = 0
        while (i < text.length) {
            val start = text.indexOf('{', i)
            if (start < 0) return null
            val candidate = balancedSubstring(text, start, '{', '}')
            if (candidate != null && candidate.contains('"') && candidate.contains(':')) {
                return candidate
            }
            i = start + 1
        }
        return null
    }

    private fun balancedSubstring(text: String, start: Int, open: Char, close: Char): String? {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            when {
                escaped -> escaped = false
                c == '\\' && inString -> escaped = true
                c == '"' -> inString = !inString
                inString -> Unit
                c == open -> depth++
                c == close -> {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        return null
    }

    /**
     * Should we attempt a one‑shot screen spot?
     * True only when the aim streak is >= 2, we have not already spotted for this goal,
     * and a vision screenshot is available within the budget.
     */
    fun shouldSpot(noChangeTapStreak: Int, alreadySpotted: Boolean, vision: Boolean): Boolean {
        return noChangeTapStreak >= 2 && !alreadySpotted && vision
    }
}