package com.turbospork.agent.data.api

import com.turbospork.agent.data.security.PrivacySanitizer
import com.turbospork.agent.data.security.SecretRedactor
import org.json.JSONArray
import org.json.JSONObject

/**
 * Strictly extracts and validates single OR compound multi-step JSON actions from any LLM response.
 * Handles reasoning blocks (<think>...</think>), markdown code fences, coordinate clamping,
 * WAIT / IME_SEARCH actions, optional `steps` sequences, and rejects malformed/unknown actions.
 */
object ActionParser {

    private const val MAX_COMPOUND_STEPS = 5
    private const val MAX_SUBGOALS = 6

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
            val thought = SecretRedactor.redact(obj.optString("thought", "").trim()).take(240)
            val subgoals = parseStringList(obj.optJSONArray("subgoals"), MAX_SUBGOALS)

            // Support optional compound multi-step plan: {"thought":"...","subgoals":[...],"steps":[{...},{...}]}
            val stepsArr = obj.optJSONArray("steps")
            if (stepsArr != null && stepsArr.length() > 0 && obj.optString("action", "").isBlank()) {
                val parsedSteps = mutableListOf<AgentAction>()
                val count = minOf(stepsArr.length(), MAX_COMPOUND_STEPS)
                for (i in 0 until count) {
                    val stepObj = stepsArr.optJSONObject(i) ?: continue
                    val stepAction = parseSingleObject(stepObj, thought, screenWidth, screenHeight)
                    if (stepAction.isSuccess) {
                        parsedSteps.add(stepAction.getOrThrow())
                    } else if (parsedSteps.isEmpty()) {
                        return stepAction
                    } else {
                        break
                    }
                }
                if (parsedSteps.isEmpty()) {
                    return Result.failure(IllegalArgumentException("No valid actions in compound 'steps' array"))
                }
                val first = parsedSteps.first()
                return Result.success(
                    first.copy(
                        subgoals = if (subgoals.isNotEmpty()) subgoals else first.subgoals,
                        nextSteps = parsedSteps.drop(1)
                    )
                )
            }

            // Standard single-action object (may also include optional trailing `steps`)
            val single = parseSingleObject(obj, thought, screenWidth, screenHeight)
            if (single.isFailure) return single
            val trailing = if (stepsArr != null && stepsArr.length() > 0) {
                buildList {
                    for (i in 0 until minOf(stepsArr.length(), MAX_COMPOUND_STEPS - 1)) {
                        val stepObj = stepsArr.optJSONObject(i) ?: continue
                        parseSingleObject(stepObj, thought, screenWidth, screenHeight).getOrNull()?.let { add(it) }
                    }
                }
            } else {
                emptyList()
            }
            Result.success(
                single.getOrThrow().copy(
                    subgoals = subgoals,
                    nextSteps = trailing
                )
            )
        } catch (e: Exception) {
            Result.failure(
                IllegalArgumentException("Invalid JSON action: ${SecretRedactor.redact(e.message.orEmpty())}", e)
            )
        }
    }

    private fun parseSingleObject(
        obj: JSONObject,
        fallbackThought: String,
        screenWidth: Int,
        screenHeight: Int
    ): Result<AgentAction> {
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
        val nodeIndex = obj.optIntOrNull("nodeIndex")
            ?: obj.optIntOrNull("idx")
            ?: obj.optIntOrNull("node")
        val direction = obj.optStringOrNull("direction")?.uppercase()?.take(10)

        val thought = SecretRedactor.redact(obj.optString("thought", fallbackThought).trim()).take(240)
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
        val waitMs = obj.optLongOrNull("waitMs")?.coerceIn(300L, 4000L)
            ?: if (actionType == AgentActionType.WAIT) 1500L else null

        when (actionType) {
            AgentActionType.TAP_NODE, AgentActionType.LONG_PRESS_NODE -> {
                if (nodeIndex == null || nodeIndex < 0) {
                    return Result.failure(IllegalArgumentException("$actionType requires non-negative nodeIndex"))
                }
            }
            AgentActionType.SCROLL -> {
                val validDir = direction in setOf("DOWN", "UP", "LEFT", "RIGHT")
                if (!validDir) {
                    // Default safely to DOWN if omitted on SCROLL
                    return Result.success(
                        AgentAction(
                            thought = thought,
                            action = actionType,
                            direction = "DOWN",
                            text = text,
                            speakMessage = speakMessage
                        )
                    )
                }
            }
            AgentActionType.OPEN_SETTINGS -> {
                if (text.isNullOrBlank()) {
                    return Result.success(
                        AgentAction(
                            thought = thought,
                            action = actionType,
                            text = "main",
                            speakMessage = speakMessage
                        )
                    )
                }
            }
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
            AgentActionType.SEND_MESSAGE -> {
                if (text.isNullOrBlank()) {
                    return Result.failure(IllegalArgumentException("SEND_MESSAGE requires message body in text"))
                }
            }
            AgentActionType.IME_SEARCH,
            AgentActionType.WAIT,
            AgentActionType.PRESS_BACK,
            AgentActionType.PRESS_HOME,
            AgentActionType.READ_SCREEN,
            AgentActionType.READ_NOTIFICATIONS,
            AgentActionType.DONE -> Unit
        }

        return Result.success(
            AgentAction(
                thought = thought,
                action = actionType,
                nodeIndex = nodeIndex,
                direction = direction,
                x = x,
                y = y,
                endX = endX,
                endY = endY,
                text = text,
                packageName = packageName,
                speakMessage = speakMessage ?: if (actionType == AgentActionType.SPEAK) text else null,
                submit = submit,
                waitMs = waitMs
            )
        )
    }

    private fun parseStringList(arr: JSONArray?, maxItems: Int): List<String> {
        if (arr == null || arr.length() == 0) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until minOf(arr.length(), maxItems)) {
            val s = arr.optString(i, "").trim().take(60)
            if (s.isNotEmpty()) out.add(PrivacySanitizer.sanitizeText(s, maskCurrencyAmounts = true))
        }
        return out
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

    private fun JSONObject.optLongOrNull(key: String): Long? {
        if (!has(key) || isNull(key)) return null
        val value = opt(key) ?: return null
        return when (value) {
            is Number -> value.toLong()
            is String -> value.trim().toDoubleOrNull()?.toLong()
            else -> null
        }
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val s = optString(key, "").trim()
        return if (s.isEmpty() || s.equals("null", ignoreCase = true)) null else s
    }
}
