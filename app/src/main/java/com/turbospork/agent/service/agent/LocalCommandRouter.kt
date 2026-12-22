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
    data object ReadScreen : LocalFastAction()
    data class Scroll(val direction: String, val amountLabel: String = "normal") : LocalFastAction()
    data class AdjustVolume(val direction: Int) : LocalFastAction()
    data class OpenSettings(val section: String) : LocalFastAction()
    data class OpenAppByName(val appName: String) : LocalFastAction()
    data class OpenAppAndSearch(
        val appName: String,
        val query: String,
        val wantsPlayAfter: Boolean = false
    ) : LocalFastAction()
    data class SendMessage(
        val appHint: String,
        val recipient: String,
        val body: String
    ) : LocalFastAction()
    data class TapNodeIndex(val nodeIndex: Int) : LocalFastAction()
    data class TapOrdinal(val ordinalIndex: Int) : LocalFastAction()
    data class ReadNotifications(val smsOnly: Boolean) : LocalFastAction()
}

/**
 * Pure local zero-token, zero-RPM fast-path parser for common single, chained (`then` / `aur phir`),
 * app+search (`YouTube par Arijit search karo`), screen reading (`screen padho`),
 * message reading, confirmation-gated message sending, numbered (`tap 7`), and ordinal commands.
 */
object LocalCommandRouter {

    const val FOLLOW_UP_WINDOW_MS = 60_000L

    private val CHAIN_SPLIT_REGEX = Regex("""(?iu)\s+(?:and\s+then|then|aur\s+phir|uske\s+baad|ke\s+baad|phir)\s+""")
    private val TAP_NUMBER_REGEX = Regex("""(?iu)^(?:tap|click|press|select|open|kholo|number|no\.?)\s*#?\s*(\d{1,3})(?:\s*(?:par|pe|ko|tap|click|karo|kholo))*$""")
    private val OPEN_ONLY_PREFIX = Regex("""(?iu)^(?:open|launch|start|khol|kholo|chalu\s*karo)\s+(.+)$""")
    private val OPEN_ONLY_SUFFIX = Regex("""(?iu)^(.+?)\s+(?:kholo|khol\s*do|khol\s*de|open\s*karo|open\s*kar\s*do|launch\s*karo)$""")

    // Hinglish / Hindi / English zero-token App + Search patterns:
    // e.g. "YouTube par Arijit Singh search karo", "VidMate pe differential equation dhoondho",
    //      "search shoes under 500 on Amazon", "YouTube par Kesariya play karo"
    private val APP_SEARCH_HINGLISH = Regex(
        """(?iu)^([a-z0-9][a-z0-9 .]{1,22}?)\s+(?:par|pe|mein|me)\s+(?:jaake|jake|ja\s+kar|jakar\s+)?(.+?)\s+(search\s*karo|search\s*kar\s*do|search|dhoondho|dhundho|dhoondh\s*do|dikhao|find\s*karo|play\s*karo|chala\s*do|chalao|baja\s*do|sunao)$"""
    )
    private val APP_SEARCH_ENGLISH = Regex(
        """(?iu)^(?:search|find|look\s*up|play)\s+(?:for\s+)?(.+?)\s+(?:on|in)\s+([a-z0-9][a-z0-9 .]{1,22})$"""
    )

    // Safe message sending patterns (ALWAYS gated by explicit user confirmation before tapping Send):
    private val MSG_APP_FIRST_HI = Regex(
        """(?iu)^(whatsapp|telegram|sms|message|messages|signal)\s+(?:par|pe|se|mein|me)\s+([a-z0-9+][a-z0-9+ ]{1,26}?)\s+ko\s+(?:message|msg|text|sms)?\s*(?:bhejo|bhej\s*do|send\s*karo)\s+(.+)$"""
    )
    private val MSG_PERSON_FIRST_HI = Regex(
        """(?iu)^([a-z0-9+][a-z0-9+ ]{1,26}?)\s+ko\s+(whatsapp|telegram|sms|signal)?\s*(?:par|pe)?\s*(?:message|msg|text|sms)?\s*(.+?)\s+(?:bhejo|bhej\s*do|send\s*karo|send\s*kar\s*do)$"""
    )
    private val MSG_ENGLISH_SEND = Regex(
        """(?iu)^(?:send\s+)?(?:a\s+)?(?:whatsapp|telegram|sms|text|message)?\s*(?:message|msg|sms|text)?\s*(?:to\s+)([a-z0-9+][a-z0-9+ ]{1,26}?)\s+(?:on\s+(whatsapp|telegram|sms|signal)\s+)?(?:saying|text|:)\s*(.+)$"""
    )

    private val FOLLOW_UP_CUE_REGEX = Regex(
        """(?iu)\b(?:aur|thoda|more|again|dubara|phir\s+se|next|agla|pichhla|previous|same|wahi|that|this|isko|use|it|pehla|pehle|doosra|dusra|teesra|second|third|first|better|another|wala|wali)\b|और|थोड़ा|दूसरा|तीसरा|पहला|अगला|वही|फिर"""
    )

    private val MULTI_STEP_VERB_REGEX = Regex(
        """(?iu)\b(search|find|play|watch|type|write|likh|dhoondh|dhundh|khoj|send|message|msg|call|order|buy|download|check|read|batao|dikhao|chala|baja|sunao|and|aur)\b|सर्च|खोज|ढूंढ|चलाओ|दिखाओ|लिख"""
    )

    fun parseChained(normalizedCommand: String, lastAction: LocalFastAction? = null): List<LocalFastAction> {
        val trimmed = normalizedCommand.trim().trimEnd('.', '?', '!', '।')
        if (trimmed.isEmpty()) return emptyList()

        // Don't split message bodies that naturally contain "then" / "aur phir"
        parseSendMessage(trimmed)?.let { return listOf(it) }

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
        val trimmed = part.trim().trimEnd('.', '?', '!', '।')
        val lower = trimmed.lowercase(Locale.ROOT)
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

        // Scroll & natural follow-ups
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

        // Notifications / Messages read
        if (isNotificationQuery(lower)) {
            return LocalFastAction.ReadNotifications(smsOnly = lower.contains("sms") || lower.contains("otp"))
        }

        // Zero-token Screen Reading ("read screen", "screen padho", "screen par kya likha hai")
        if (isReadScreenQuery(lower)) {
            return LocalFastAction.ReadScreen
        }

        // Safe confirmation-gated message sending
        parseSendMessage(trimmed)?.let { return it }

        // Explicit numbered badge tap (`tap 7`, `number 12`)
        TAP_NUMBER_REGEX.find(lower)?.let { m ->
            val idx = m.groupValues[1].toIntOrNull()
            if (idx != null && idx in 0..250) return LocalFastAction.TapNodeIndex(idx)
        }

        // Ordinal selection (`pehla wala`, `doosra wala`, `second one`)
        when (lower) {
            "pehla", "pehla wala", "first", "first one", "1st", "pehle wala" ->
                return LocalFastAction.TapOrdinal(0)
            "doosra", "dusra", "doosra wala", "dusra wala", "second", "second one", "2nd" ->
                return LocalFastAction.TapOrdinal(1)
            "teesra", "tisra", "teesra wala", "tisra wala", "third", "third one", "3rd" ->
                return LocalFastAction.TapOrdinal(2)
        }

        // Zero-token App + Search fast path (huge token savings!)
        APP_SEARCH_HINGLISH.find(trimmed)?.let { m ->
            val app = m.groupValues[1].trim()
            val query = m.groupValues[2].trim()
            val verb = m.groupValues[3].lowercase(Locale.ROOT)
            val wantsPlay = verb.contains("play") || verb.contains("chala") ||
                verb.contains("baja") || verb.contains("sunao")
            if (app.length in 2..22 && query.length in 2..80 && !isMessagingAppName(app)) {
                return LocalFastAction.OpenAppAndSearch(app, query, wantsPlayAfter = wantsPlay)
            }
        }
        APP_SEARCH_ENGLISH.find(trimmed)?.let { m ->
            val query = m.groupValues[1].trim()
            val app = m.groupValues[2].trim()
            val wantsPlay = lower.startsWith("play ")
            if (app.length in 2..22 && query.length in 2..80 && !isMessagingAppName(app)) {
                return LocalFastAction.OpenAppAndSearch(app, query, wantsPlayAfter = wantsPlay)
            }
        }

        // Pure single-app open (`open VidMate`, `YouTube kholo`, NO search/play tail)
        val openCandidate = OPEN_ONLY_PREFIX.find(trimmed)?.groupValues?.getOrNull(1)
            ?: OPEN_ONLY_SUFFIX.find(trimmed)?.groupValues?.getOrNull(1)
        if (openCandidate != null) {
            val cleanApp = openCandidate.trim().removeSuffix("app").trim()
            if (cleanApp.length in 2..32 && !MULTI_STEP_VERB_REGEX.containsMatchIn(cleanApp)) {
                return LocalFastAction.OpenAppByName(cleanApp)
            }
        }

        return null
    }

    fun parseSendMessage(text: String): LocalFastAction.SendMessage? {
        val trimmed = text.trim().trimEnd('.', '?', '!', '।')
        val lower = trimmed.lowercase(Locale.ROOT)
        // Never hijack UPI/money transfer commands into SendMessage!
        if (lower.contains("paise") || lower.contains("rupee") || lower.contains("rupaye") ||
            lower.contains("upi") || lower.contains("money") || lower.contains("pay") ||
            lower.contains("₹")
        ) return null

        MSG_APP_FIRST_HI.find(trimmed)?.let { m ->
            val app = normalizeMsgApp(m.groupValues[1])
            val recipient = m.groupValues[2].trim()
            val body = m.groupValues[3].trim()
            if (recipient.isNotBlank() && body.isNotBlank()) {
                return LocalFastAction.SendMessage(app, recipient, body)
            }
        }

        MSG_PERSON_FIRST_HI.find(trimmed)?.let { m ->
            val recipient = m.groupValues[1].trim()
            val appRaw = m.groupValues[2].trim()
            val rawBody = m.groupValues[3]
                .replace(Regex("(?iu)^(?:message|msg|text|sms|ki|ye|yeh)\\s+"), "")
                .trim()
            val app = normalizeMsgApp(appRaw.ifBlank { if (isPhoneLike(recipient)) "sms" else "whatsapp" })
            if (recipient.length in 2..28 && rawBody.isNotBlank() &&
                (appRaw.isNotBlank() || lower.contains("message") || lower.contains("msg") || lower.contains("sms"))
            ) {
                return LocalFastAction.SendMessage(app, recipient, rawBody)
            }
        }

        MSG_ENGLISH_SEND.find(trimmed)?.let { m ->
            val recipient = m.groupValues[1].trim()
            val appRaw = m.groupValues[2].trim()
            val body = m.groupValues[3].trim()
            val inferredApp = when {
                appRaw.isNotBlank() -> appRaw
                lower.contains("whatsapp") -> "whatsapp"
                lower.contains("telegram") -> "telegram"
                lower.contains("sms") || isPhoneLike(recipient) -> "sms"
                else -> "whatsapp"
            }
            if (recipient.isNotBlank() && body.isNotBlank()) {
                return LocalFastAction.SendMessage(normalizeMsgApp(inferredApp), recipient, body)
            }
        }
        return null
    }

    private fun normalizeMsgApp(raw: String): String {
        return when (raw.lowercase(Locale.ROOT).trim()) {
            "sms", "message", "messages", "text" -> "sms"
            "telegram" -> "telegram"
            "signal" -> "signal"
            else -> "whatsapp"
        }
    }

    private fun isPhoneLike(raw: String): Boolean {
        val digits = raw.filter { it.isDigit() }
        return digits.length >= 7 && raw.all { it.isDigit() || it == '+' || it == '-' || it == ' ' }
    }

    private fun isMessagingAppName(raw: String): Boolean {
        val l = raw.lowercase(Locale.ROOT)
        return l in setOf("whatsapp", "telegram", "sms", "messages", "message", "signal")
    }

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

    fun isReadScreenQuery(lower: String): Boolean {
        return lower.contains("read screen") ||
            lower.contains("read this screen") ||
            lower.contains("read this page") ||
            lower.contains("read chat") ||
            lower.contains("screen padho") ||
            lower.contains("screen padh") ||
            lower.contains("kya likha hai") ||
            lower.contains("screen par kya likha") ||
            lower.contains("screen pe kya likha") ||
            lower.contains("is screen ko padho") ||
            lower.contains("padh kar batao")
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
            lower.contains("read messages") ||
            lower.contains("message padho") ||
            lower.contains("whatsapp message")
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
