package com.turbospork.agent.service.agent

import com.turbospork.agent.data.api.AgentAction
import java.util.Locale

/**
 * Strict microphone lifecycle state machine preventing tight restart loops,
 * self-interruption during gestures/typing/WAIT, and BT SCO audio thrashing.
 */
enum class MicState(val label: String) {
    LISTENING_FOR_COMMAND("Ready"),
    EXECUTING_TASK("Locked (Acting)"),
    SPEAKING_TTS("Speaking"),
    PAUSED("Paused")
}

/**
 * Persistent multi-step goal state that survives OPEN_APP and package changes.
 * Cleared ONLY on verified DONE, explicit user stop/ruko, maxSteps hit, or a new barge-in command.
 */
data class TaskSession(
    val goal: String,
    val normalizedGoal: String,
    val subgoals: List<String> = emptyList(),
    val stepCount: Int = 0,
    val maxSteps: Int = 12,
    val lastPackage: String? = null,
    val stagnationCount: Int = 0,
    val openedTargetApp: Boolean = false,
    val searchSubmitted: Boolean = false,
    val prematureDoneRejects: Int = 0,
    val backTriedForOverlay: Boolean = false,
    val pendingSteps: List<AgentAction> = emptyList(),
    val startedAtMs: Long = System.currentTimeMillis()
) {
    fun formatPillText(micState: MicState): String {
        val shortGoal = IntentNormalizer.compactGoalLabel(normalizedGoal, maxLen = 28)
        val displayStep = stepCount.coerceAtLeast(1).coerceAtMost(maxSteps)
        return "Goal: $shortGoal | Step $displayStep/$maxSteps | Mic: ${micState.label}"
    }
}

/**
 * Normalizes common Hinglish / English ASR splits & spelling typos before planning and app lookup
 * without ever bypassing PrivacySanitizer.
 */
object IntentNormalizer {

    private val APP_AND_TYPO_REPLACEMENTS: List<Pair<Regex, String>> = listOf(
        // Common video / Indian daily-use app ASR splits
        Regex("""(?i)\b(?:vid\s+mate|wid\s*mate|vid\s*met|vidmat|veed\s*mate)\b""") to "VidMate",
        Regex("""(?i)\byou\s+tube\b""") to "YouTube",
        Regex("""(?i)\bwhats\s+app\b""") to "WhatsApp",
        Regex("""(?i)\binsta\s+gram\b""") to "Instagram",
        Regex("""(?i)\bface\s+book\b""") to "Facebook",
        Regex("""(?i)\bplay\s*store\b""") to "Play Store",
        Regex("""(?i)\btele\s+gram\b""") to "Telegram",
        Regex("""(?i)\bhot\s+star\b""") to "Hotstar",
        Regex("""(?i)\bg\s+mail\b""") to "Gmail",
        Regex("""(?i)\bspoti\s+fy\b""") to "Spotify",
        Regex("""(?i)\bflip\s+kart\b""") to "Flipkart",
        Regex("""(?i)\bmx\s+player\b""") to "MX Player",
        Regex("""(?i)\bjio\s*cinema\b""") to "JioCinema",
        Regex("""(?i)\bmee\s*sho\b""") to "Meesho",
        Regex("""(?i)\bzo\s*mato\b""") to "Zomato",
        Regex("""(?i)\bswig\s*gy\b""") to "Swiggy",
        Regex("""(?i)\bmynt\s*ra\b""") to "Myntra",
        Regex("""(?i)\bblin\s*kit\b""") to "Blinkit",
        Regex("""(?i)\bzep\s*to\b""") to "Zepto",
        Regex("""(?i)\bama\s+zon\b""") to "Amazon",
        // Devanagari app names -> canonical launcher label for fuzzy match
        Regex("""विडमेट|विड\s*मेट""") to "VidMate",
        Regex("""यूट्यूब|यू\s*ट्यूब""") to "YouTube",
        Regex("""व्हाट्सएप|व्हाट्स\s*एप""") to "WhatsApp",
        Regex("""इंस्टाग्राम""") to "Instagram",
        Regex("""फेसबुक""") to "Facebook",
        Regex("""गूगल""") to "Google",
        Regex("""क्रोम""") to "Chrome",
        Regex("""अमेज़न|अमेजन""") to "Amazon",
        Regex("""फ्लिपकार्ट""") to "Flipkart",
        Regex("""मीशो""") to "Meesho",
        Regex("""ज़ोमैटो|जोमैटो""") to "Zomato",
        Regex("""स्विगी""") to "Swiggy",
        Regex("""जियो\s*सिनेमा|जिओ\s*सिनेमा""") to "JioCinema",
        Regex("""हॉटस्टार""") to "Hotstar",
        Regex("""स्पॉटिफाई""") to "Spotify",
        Regex("""टेलीग्राम""") to "Telegram",
        Regex("""प्ले\s*स्टोर""") to "Play Store",
        Regex("""सेटिंग्स|सेटिंग""") to "Settings",
        // Common academic / Hindi-English ASR spelling slips
        Regex("""(?i)\bdiff(?:er|r)?e?nt(?:ia|a|e)l\b""") to "differential",
        Regex("""(?i)\bdifferencial\b""") to "differential",
        Regex("""(?i)\b(?:equasion|eqation|equetion)\b""") to "equation",
        Regex("""(?i)\b(?:equasions|eqations|equetions)\b""") to "equations",
        Regex("""(?i)\b(?:intigration|integrasion)\b""") to "integration",
        Regex("""(?i)\b(?:calclus|calculas)\b""") to "calculus",
        Regex("""(?i)\b(?:tutorial|tutoreal|tutoiral)\b""") to "tutorial",
        Regex("""(?i)\b(?:vedio|viedo|vidoe)\b""") to "video",
        Regex("""(?i)\b(?:surch|serch|seach)\b""") to "search",
        Regex("""(?i)\b(?:leture|lectur)\b""") to "lecture",
        Regex("""(?i)\b(?:plai|pley)\b""") to "play"
    )

    private val POST_OPEN_ACTION_MARKERS = Regex(
        """(?i)\b(search|find|play|watch|open\s+\S+\s+and|listen|stream|download|browse|scroll|click|tap|type|select|dhoondh\w*|dhund\w*|khoj\w*|chala\w*|baja\w*|dikha\w*|bata\w*|sunao|likh\w*|kar\s*do|karo)\b|सर्च|खोज|ढूंढ|चलाओ|दिखाओ|लिख"""
    )

    private val PLAY_INTENT_MARKERS = Regex(
        """(?i)\b(play|watch|chala\s*do|chalao|baja\s*do|bajao|sunao|video|song|gaana|gana|lecture|tutorial)\b|चलाओ|गाना|वीडियो"""
    )

    fun normalizeTranscript(raw: String): String {
        var out = raw.trim().replace(Regex("""\s+"""), " ")
        if (out.isEmpty()) return out
        for ((pattern, replacement) in APP_AND_TYPO_REPLACEMENTS) {
            out = pattern.replace(out, replacement)
        }
        return out.trim()
    }

    /**
     * Returns true when a user command asks for more than just launching an app
     * (e.g. searching, finding, typing, playing a video/song) so premature DONE after OPEN_APP
     * can be rejected reliably.
     */
    fun requiresPostOpenAction(normalizedGoal: String): Boolean {
        return POST_OPEN_ACTION_MARKERS.containsMatchIn(normalizedGoal)
    }

    fun inferPlayIntent(normalizedGoal: String): Boolean {
        return PLAY_INTENT_MARKERS.containsMatchIn(normalizedGoal)
    }

    fun inferSubgoals(normalizedGoal: String): List<String> {
        val lower = normalizedGoal.lowercase(Locale.ROOT)
        val goals = mutableListOf<String>()
        if (lower.contains("open") || lower.contains("khol") ||
            lower.contains("vidmate") || lower.contains("youtube") ||
            lower.contains("chrome") || lower.contains("spotify")
        ) {
            goals.add("Open target app")
        }
        if (requiresPostOpenAction(normalizedGoal)) {
            goals.add("Find & tap search box")
            goals.add("Type query & submit search")
        }
        if (inferPlayIntent(normalizedGoal)) {
            goals.add("Open matching result")
        }
        if (goals.isEmpty()) {
            goals.add("Observe screen & complete goal")
        }
        return goals.take(5)
    }

    fun compactAppKey(raw: String): String {
        return raw.lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9]"""), "")
    }

    fun compactGoalLabel(goal: String, maxLen: Int = 28): String {
        val clean = goal.trim().replace(Regex("""\s+"""), " ")
        return if (clean.length <= maxLen) clean else clean.take(maxLen - 1).trimEnd() + "…"
    }

    /**
     * Picks the best transcript from top-N SpeechRecognizer alternatives by favoring normalized
     * candidates that match known installed apps or clear action markers.
     */
    fun pickBestTranscript(
        alternatives: List<String>,
        matchesKnownApp: (String) -> Boolean = { false }
    ): Pair<String, List<String>> {
        val cleaned = alternatives
            .map { normalizeTranscript(it) }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.ROOT) }
        if (cleaned.isEmpty()) return "" to emptyList()
        if (cleaned.size == 1) return cleaned.first() to emptyList()

        val scored = cleaned.mapIndexed { idx, candidate ->
            var score = (cleaned.size - idx) * 2
            if (matchesKnownApp(candidate)) score += 12
            if (requiresPostOpenAction(candidate)) score += 3
            candidate to score
        }.sortedByDescending { it.second }

        val best = scored.first().first
        val alts = scored.drop(1).map { it.first }.take(2)
        return best to alts
    }
}
