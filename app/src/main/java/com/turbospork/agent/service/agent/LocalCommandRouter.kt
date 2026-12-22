package com.turbospork.agent.service.agent

import com.turbospork.agent.data.security.PrivacySanitizer
import java.util.Locale

data class TurnMemory(
    val goal: String,
    val lastAction: String,
    val packageName: String?,
    val timestampMs: Long
)

sealed class LocalFastAction {
    data object Status : LocalFastAction()
    data object TestBluetooth : LocalFastAction()
    data object Time : LocalFastAction()
    data object GoHome : LocalFastAction()
    data object GoBack : LocalFastAction()
    data class Scroll(val direction: String, val amountLabel: String = "normal") : LocalFastAction()
    data class AdjustVolume(val direction: Int) : LocalFastAction()
    data class OpenSettings(val section: String) : LocalFastAction()
    data class OpenAppByName(val appName: String) : LocalFastAction()
    data class TapNodeIndex(val nodeIndex: Int) : LocalFastAction()
    data class TapOrdinal(val ordinalIndex: Int) : LocalFastAction()
    data class ReadNotifications(val smsOnly: Boolean) : LocalFastAction()
}

/**
 * Pure local zero-token, zero-RPM fast-path parser for common single, chained (`then` / `aur phir`),
 * numbered (`tap 7`), ordinal (`doosra wala`), and follow-up (`thoda aur neeche`) commands.
 */
object LocalCommandRouter {

    const val FOLLOW_UP_WINDOW_MS = 60_000L

    private val CHAIN_SPLIT_REGEX = Regex("""(?iu)\s+(?:and\s+then|then|aur\s+phir|uske\s+baad|ke\s+baad|phir)\s+""")
    private val TAP_NUMBER_REGEX = Regex("""(?iu)^(?:tap|click|press|select|open|kholo|number|no\.?)\s*#?\s*(\d{1,3})(?:\s*(?:par|pe|ko|tap|click|karo|kholo))*$""")
    private val OPEN_ONLY_PREFIX = Regex("""(?iu)^(?:open|launch|start|khol|kholo|chalu\s*karo)\s+(.+)$""")
    private val OPEN_ONLY_SUFFIX = Regex("""(?iu)^(.+?)\s+(?:kholo|khol\s*do|khol\s*de|open\s*karo|open\s*kar\s*do|launch\s*karo)$""")

    private val FOLLOW_UP_CUE_REGEX = Regex(
        """(?iu)\b(?:aur|thoda|more|again|dubara|phir\s+se|next|agla|pichhla|previous|same|wahi|that|this|isko|use|it|pehla|pehle|doosra|dusra|teesra|second|third|first|better|another|wala|wali)\b|और|थोड़ा|दूसरा|तीसरा|पहला|अगला|वही|फिर"""
    )

    // Words indicating the command requires search/play/typing AFTER opening an app (must go to LLM)
    private val MULTI_STEP_VERB_REGEX = Regex(
        """(?iu)\b(search|find|play|watch|type|write|likh|dhoondh|dhundh|khoj|send|message|msg|call|order|buy|download|check|read|batao|dikhao|chala|baja|sunao|and|aur)\b|सर्च|खोज|ढूंढ|चलाओ|दिखाओ|लिख"""
    )

    fun parseChained(normalizedCommand: String, lastAction: LocalFastAction? = null): List<LocalFastAction> {
        val trimmed = normalizedCommand.trim().trimEnd('.', '?', '!', '।')
        if (trimmed.isEmpty()) return emptyList()

        val parts = CHAIN_SPLIT_REGEX.split(trimmed)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.size > 3) return emptyList()

        val resolved = mutableListOf<LocalFastAction>()
        for (part in parts) {
            val single = parseSingle(part, lastAction ?: resolved.lastOrNull()) ?: return emptyList()
            resolved.add(single)
        }
        return resolved
    }

    fun parseSingle(part: String, lastAction: LocalFastAction? = null): LocalFastAction? {
        val lower = part.lowercase(Locale.ROOT).trim().trimEnd('.', '?', '!', '।')
        if (lower.isEmpty()) return null

        // Status / BT Test / Time
        if (lower == "status" || lower.contains("agent status") || lower.contains("kya chal raha") ||
            lower.contains("what's your status") || lower.contains("what is your status")
        ) return LocalFastAction.Status

        if (lower == "test bt" || lower.contains("bluetooth test") ||
            lower.contains("test bluetooth") || lower.contains("bt test")
        ) return LocalFastAction.TestBluetooth

        if (lower.contains("time kya") || lower.contains("what time") || lower == "time" ||
            lower.contains("kitne baje") || lower.contains("samay kya")
        ) return LocalFastAction.Time

        // Volume
        if (lower.contains("volume up") || lower.contains("awaaz badhao") || lower.contains("awaj badhao") ||
            lower.contains("sound badhao") || lower.contains("louder")
        ) return LocalFastAction.AdjustVolume(1)

        if (lower.contains("volume down") || lower.contains("awaaz kam") || lower.contains("awaj kam") ||
            lower.contains("sound kam") || lower.contains("quieter")
        ) return LocalFastAction.AdjustVolume(-1)

        if (lower == "mute" || lower == "unmute" || lower.contains("sound band") || lower.contains("awaaz band")) {
            return LocalFastAction.AdjustVolume(0)
        }

        // Settings shortcuts (zero tokens!)
        when {
            lower == "wifi" || lower == "wi-fi" || lower.contains("wifi setting") || lower.contains("wi-fi setting") ->
                return LocalFastAction.OpenSettings("wifi")
            lower == "bluetooth" || lower.contains("bluetooth setting") || lower.contains("bt setting") ->
                return LocalFastAction.OpenSettings("bluetooth")
            lower.contains("display setting") || lower.contains("brightness setting") || lower.contains("screen setting") ->
                return LocalFastAction.OpenSettings("display")
            lower.contains("sound setting") || lower.contains("audio setting") ->
                return LocalFastAction.OpenSettings("sound")
            lower.contains("battery setting") ->
                return LocalFastAction.OpenSettings("battery")
            lower.contains("storage setting") ->
                return LocalFastAction.OpenSettings("storage")
            lower.contains("app setting") || lower.contains("apps setting") ->
                return LocalFastAction.OpenSettings("apps")
            lower == "settings" || lower == "open settings" || lower == "settings kholo" ->
                return LocalFastAction.OpenSettings("main")
        }

        // Navigation
        if (lower in setOf("go home", "home jao", "home screen", "home")) return LocalFastAction.GoHome
        if (lower in setOf("go back", "back jao", "peeche jao", "piche jao", "back", "wapas jao")) {
            return LocalFastAction.GoBack
        }

        // Scroll & natural follow-ups ("thoda aur neeche", "a little more")
        if (lower in setOf(
                "scroll down", "neeche scroll karo", "niche scroll karo", "neeche jao", "niche jao",
                "scroll", "page down", "thoda aur neeche", "aur neeche", "thoda neeche", "aur niche", "neeche"
            )
        ) return LocalFastAction.Scroll("DOWN")

        if (lower in setOf(
                "scroll up", "upar scroll karo", "upar jao", "page up",
                "thoda aur upar", "aur upar", "thoda upar", "upar"
            )
        ) return LocalFastAction.Scroll("UP")

        if (lower in setOf("swipe left", "left swipe", "bayein jao")) return LocalFastAction.Scroll("LEFT")
        if (lower in setOf("swipe right", "right swipe", "dayein jao")) return LocalFastAction.Scroll("RIGHT")

        if (lower in setOf("thoda aur", "aur", "a little more", "more", "keep scrolling") &&
            lastAction is LocalFastAction.Scroll
        ) return lastAction

        // Notifications
        if (isNotificationQuery(lower)) {
            return LocalFastAction.ReadNotifications(smsOnly = lower.contains("sms") || lower.contains("otp"))
        }

        // Explicit numbered badge tap (`tap 7`, `number 12`)
        TAP_NUMBER_REGEX.find(lower)?.let { m ->
            val idx = m.groupValues[1].toIntOrNull()
            if (idx != null && idx in 0..250) return LocalFastAction.TapNodeIndex(idx)
        }

        // Ordinal selection from visible screen list items (`pehla wala`, `doosra wala`, `second one`)
        when (lower) {
            "pehla", "pehla wala", "first", "first one", "1st", "pehle wala" ->
                return LocalFastAction.TapOrdinal(0)
            "doosra", "dusra", "doosra wala", "dusra wala", "second", "second one", "2nd" ->
                return LocalFastAction.TapOrdinal(1)
            "teesra", "tisra", "teesra wala", "tisra wala", "third", "third one", "3rd" ->
                return LocalFastAction.TapOrdinal(2)
        }

        // Pure single-app open (`open VidMate`, `YouTube kholo`, NO search/play tail)
        val openCandidate = OPEN_ONLY_PREFIX.find(part)?.groupValues?.getOrNull(1)
            ?: OPEN_ONLY_SUFFIX.find(part)?.groupValues?.getOrNull(1)
        if (openCandidate != null) {
            val cleanApp = openCandidate.trim().removeSuffix("app").trim()
            if (cleanApp.length in 2..32 && !MULTI_STEP_VERB_REGEX.containsMatchIn(cleanApp)) {
                return LocalFastAction.OpenAppByName(cleanApp)
            }
        }

        return null
    }

    /**
     * Resolves an ordinal item (`0`=first, `1`=second, `2`=third) from the screen's main content
     * clickable list rows (skipping tiny top-bar/navigation icons).
     */
    fun pickOrdinalNode(
        nodes: List<PrivacySanitizer.SanitizedUiNode>,
        ordinalIndex: Int,
        screenHeight: Int
    ): PrivacySanitizer.SanitizedUiNode? {
        if (ordinalIndex < 0 || nodes.isEmpty()) return null
        val topMin = (screenHeight * 0.14f).toInt()
        val bottomMax = (screenHeight * 0.90f).toInt()
        val candidates = nodes.filter { n ->
            n.clickable &&
                !n.editable &&
                n.top >= topMin &&
                n.top <= bottomMax &&
                n.width >= 160 &&
                n.height >= 48 &&
                (!n.text.isNullOrBlank() || !n.desc.isNullOrBlank())
        }
        return candidates.getOrNull(ordinalIndex)
    }

    fun isLikelyFollowUp(command: String): Boolean {
        return FOLLOW_UP_CUE_REGEX.containsMatchIn(command)
    }

    fun isNotificationQuery(lower: String): Boolean {
        return lower.contains("kiska message") ||
            lower.contains("message aya") ||
            lower.contains("message aaya") ||
            lower.contains("who messaged") ||
            lower.contains("last sms") ||
            lower.contains("latest sms") ||
            lower.contains("mera sms") ||
            lower.contains("notification") ||
            lower.contains("read messages")
    }

    fun formatRecentContextHint(
        recentTurns: List<TurnMemory>,
        nowMs: Long = System.currentTimeMillis()
    ): String? {
        val fresh = recentTurns.filter { (nowMs - it.timestampMs) <= FOLLOW_UP_WINDOW_MS }.takeLast(2)
        if (fresh.isEmpty()) return null
        return fresh.joinToString(" | ") { t ->
            val pkg = t.packageName?.substringAfterLast('.')?.let { "@$it" }.orEmpty()
            "${t.goal.take(45)} -> ${t.lastAction.take(32)}$pkg"
        }
    }
}
