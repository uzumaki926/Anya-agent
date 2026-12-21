package com.turbospork.agent.data.api

import com.turbospork.agent.data.security.PrivacySanitizer
import com.turbospork.agent.data.security.SecretRedactor
import org.json.JSONObject

/**
 * Strictly extracts and validates the JSON Action Schema from any LLM response.
 * Handles reasoning blocks (<think>...</think>), markdown code fences, coordinate clamping,
 * optional submit flag for smart keyboard typing, and rejects malformed/unknown actions.
 */
object ActionParser {

    fun parse(
        rawText: String,
        screenWidth: Int,
        screenHeight: Int
    ): Result<AgentAction> {
        if (rawText.isBlank()) {
            return Result.failure(IllegalArgumentException("Empty AI response"))
        }

        val jsonString = extractJsonObject(rawText)
            ?: return Result.failure(IllegalArgumentException("No valid JSON object found in AI response"))

        return try {
            val obj = JSONObject(jsonString)
            val actionRaw = obj.optString("action", "").trim().uppercase()
            if (actionRaw.isBlank()) {
                return Result.failure(IllegalArgumentException("Missing 'action' field"))
            }

            val actionType = AgentActionType.entries.firstOrNull { it.name == actionRaw }
                ?: return Result.failure(IllegalArgumentException("Unsupported action: $actionRaw"))

            val maxW = screenWidth.coerceAtLeast(1)
            val maxH = screenHeight.coerceAtLeast(1)

            val x = obj.optIntOrNull("x")?.coerceIn(0, maxW)
            val y = obj.optIntOrNull("y")?.coerceIn(0, maxH)
            val endX = obj.optIntOrNull("endX")?.coerceIn(0, maxW)
            val endY = obj.optIntOrNull("endY")?.coerceIn(0, maxH)

            val thought = SecretRedactor.redact(obj.optString("thought", "").trim()).take(240)
            val text = obj.optStringOrNull("text")?.take(500)
            val packageName = obj.optStringOrNull("packageName")?.take(160)
            val speakMessage = obj.optStringOrNull("speakMessage")
                ?.let { PrivacySanitizer.sanitizeText(it, maskCurrencyAmounts = false) }
                ?.let { SecretRedactor.redact(it) }
                ?.take(400)
            val submit = if (obj.has("submit") && !obj.isNull("submit")) {
                when (val rawSubmit = obj.opt("submit")) {
                    is Boolean -> rawSubmit
                    is String -> rawSubmit.equals("true", ignoreCase = true)
                    else -> null
                }
            } else {
                null
            }

            when (actionType) {
                AgentActionType.TAP, AgentActionType.LONG_PRESS -> {
                    if (x == null || y == null) {
                        return Result.failure(IllegalArgumentException("$actionType requires numeric x and y"))
                    }
                }
                AgentActionType.SWIPE -> {
                    if (x == null || y == null || endX == null || endY == null) {
                        return Result.failure(IllegalArgumentException("SWIPE requires x, y, endX, endY"))
                    }
                }
                AgentActionType.TYPE -> {
                    if (text.isNullOrEmpty()) {
                        return Result.failure(IllegalArgumentException("TYPE requires non-empty text"))
                    }
                }
                AgentActionType.SEARCH_GOOGLE -> {
                    if (text.isNullOrBlank()) {
                        return Result.failure(IllegalArgumentException("SEARCH_GOOGLE requires query in text"))
                    }
                }
                AgentActionType.OPEN_APP -> {
                    if (packageName.isNullOrBlank() && text.isNullOrBlank()) {
                        return Result.failure(IllegalArgumentException("OPEN_APP requires packageName or app name in text"))
                    }
                }
                AgentActionType.SPEAK -> {
                    if (speakMessage.isNullOrBlank() && text.isNullOrBlank()) {
                        return Result.failure(IllegalArgumentException("SPEAK requires speakMessage"))
                    }
                }
                AgentActionType.PRESS_BACK,
                AgentActionType.PRESS_HOME,
                AgentActionType.READ_NOTIFICATIONS,
                AgentActionType.DONE -> Unit
            }

            Result.success(
                AgentAction(
                    thought = thought,
                    action = actionType,
                    x = x,
                    y = y,
                    endX = endX,
                    endY = endY,
                    text = text,
                    packageName = packageName,
                    speakMessage = speakMessage ?: if (actionType == AgentActionType.SPEAK) text else null,
                    submit = submit
                )
            )
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Invalid JSON action: ${SecretRedactor.redact(e.message.orEmpty())}", e))
        }
    }

    internal fun extractJsonObject(raw: String): String? {
        val cleaned = raw
            .replace(Regex("(?is)<think>.*?</think>"), "")
            .replace(Regex("(?is)```json\\s*"), "")
            .replace(Regex("```"), "")
            .trim()

        val start = cleaned.indexOf('{')
        if (start < 0) return null

        var depth = 0
        var inString = false
        var escaped = false

        for (i in start until cleaned.length) {
            val ch = cleaned[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return cleaned.substring(start, i + 1)
                        }
                    }
                }
            }
        }
        return null
    }

    private fun JSONObject.optIntOrNull(key: String): Int? {
        if (!has(key) || isNull(key)) return null
        val value = opt(key) ?: return null
        return when (value) {
            is Number -> value.toInt()
            is String -> value.trim().toDoubleOrNull()?.toInt()
            else -> null
        }
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val s = optString(key, "").trim()
        return if (s.isEmpty() || s.equals("null", ignoreCase = true)) null else s
    }
}
