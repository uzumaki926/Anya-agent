package com.anyaagent.app.core

import java.util.Locale

/**
 * What a step would do that cannot be taken back. Only payment stays a hard block:
 * ordinary requests — messaging, calling, opening apps/links, sharing, deleting,
 * media and device controls — run naturally without extra confirmation. Payment,
 * UPI/banking, OTP/password/card secrets and unsafe links keep their dedicated guards.
 *
 * The decision is made from the user's own sentence, never from the model's output: a model
 * cannot grant itself permission with a "confirmed" flag in its JSON.
 *
 * Matching is word/phrase based across English, Hinglish and Devanagari so "send" does not
 * match "sender", "hata" does not match an unrelated word, and Hindi requests are covered.
 */
object Policy {

    enum class Kind { PAY, DELETE, UPLOAD, GRANT, RUN, SEND, CALL, OPEN }

    /**
     * Label classification order. OPEN is deliberately not here: a generic "Open"
     * button inside an app is not an irreversible action, and model-proposed open_url
     * steps are governed by URL safety plus named-host pinning ([openUrlAllowed]), not
     * by an OPEN vocabulary match.
     */
    private val ORDER = listOf(Kind.PAY, Kind.DELETE, Kind.UPLOAD, Kind.GRANT, Kind.RUN, Kind.SEND, Kind.CALL)

    private val WORDS: Map<Kind, List<String>> = mapOf(
        Kind.PAY to listOf(
            "pay", "pay now", "payment", "make payment", "buy", "buy now", "purchase",
            "checkout", "place order", "place your order", "order now", "order karo",
            "order kar do", "submit order", "transfer", "send money", "add money",
            "book now", "proceed to pay", "proceed to payment", "continue to payment",
            "confirm payment", "complete payment", "recharge",
            "pay bill", "bill payment", "bhejo paisa", "paisa bhejo", "paise bhejo", "paisa bhej do",
            "upi", "gpay", "google pay", "phonepe", "paytm", "kharid", "khareedo",
            "भुगतान", "पैसा भेजो", "पैसे भेजो", "पैसे भेज दो", "खरीदो", "खरीद", "रीचार्ज", "बिल भरो"
        ),
        Kind.DELETE to listOf(
            "delete", "delete now", "remove", "uninstall", "clear data", "clear chat",
            "erase", "wipe", "logout", "log out", "reset", "factory reset",
            "hatao", "hata do", "hata de", "mita", "mita do", "mitao", "saaf karo",
            "delete karo", "uninstall karo", "हटाओ", "हटा दो", "मिटाओ", "मिटा दो", "साफ करो", "डिलीट"
        ),
        Kind.UPLOAD to listOf(
            "upload", "attach", "share file", "send file", "अपलोड", "अपलोड करो", "फाइल भेजो"
        ),
        Kind.GRANT to listOf(
            "allow", "grant", "permit", "give access", "grant access", "allow access",
            "अनुमति", "इजाजत", "अनुमति दो", "इजाजत दो"
        ),
        Kind.RUN to listOf(
            "run command", "run script", "execute", "terminal", "shell", "command",
            "कमांड चलाओ", "स्क्रिप्ट चलाओ", "टर्मिनल"
        ),
        Kind.SEND to listOf(
            "send", "send now", "share", "post", "forward", "publish", "reply",
            "bhejo", "bhej do", "bhej de", "bhej", "message bhejo", "msg bhejo",
            "reply karo", "jawab do", "भेजो", "भेज दो", "भेज", "शेयर", "पोस्ट", "जवाब दो"
        ),
        Kind.CALL to listOf(
            "call", "dial", "phone call", "make call", "call karo", "phone karo",
            "कॉल", "फोन करो", "कॉल करो"
        )
    )

    /** Words in the user's own sentence that justify that kind of step. */
    private val ASKED: Map<Kind, List<String>> = mapOf(
        Kind.PAY to listOf(
            "pay", "payment", "buy", "purchase", "order", "checkout", "transfer",
            "paisa", "paise", "kharid", "book", "recharge", "bhugtan",
            "bill bharo", "bill bhar do", "bill", "upi",
            "भुगतान", "पैसा", "पैसे", "खरीद", "रीचार्ज", "बिल"
        ),
        Kind.DELETE to listOf(
            "delete", "remove", "uninstall", "clear", "wipe", "erase", "hata", "hatao",
            "mita", "mitao", "saaf", "reset", "हटा", "मिटा", "साफ", "डिलीट"
        ),
        Kind.UPLOAD to listOf(
            "upload", "attach", "bhej", "share", "अपलोड", "भेज", "शेयर"
        ),
        // Never bare "do"/"karo"/"access": "bhej do" / "khol do" / "settings access"
        // must not authorize tapping an Allow/Grant permission control.
        Kind.GRANT to listOf(
            "allow", "grant", "permit", "allow access", "grant access", "give access",
            "इजाजत", "अनुमति", "अनुमति दो", "इजाजत दो"
        ),
        Kind.RUN to listOf(
            "run command", "run script", "command chalao", "script chalao",
            "execute", "command", "terminal", "script", "shell",
            "कमांड चलाओ", "स्क्रिप्ट चलाओ", "कमांड", "स्क्रिप्ट", "टर्मिनल"
        ),
        Kind.SEND to listOf(
            "send", "bhej", "bhejo", "share", "post", "forward", "publish",
            "message bhejo", "msg bhejo", "message karo", "msg karo",
            "reply", "jawab", "भेज", "शेयर", "संदेश भेजो", "जवाब"
        ),
        Kind.CALL to listOf(
            "call", "dial", "फोन", "कॉल", "call karo", "phone karo"
        )
        // OPEN intentionally has no ASKED vocabulary: opening links/apps is an ordinary
        // action that runs without an "open verb" gate. Link authority is instead the
        // named-host pinning in [openUrlAllowed], plus the URL safety layer.
    )

    private val FILE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "pdf", "txt", "mp4", "mov",
        "mp3", "wav", "apk", "zip", "rar", "doc", "docx", "xls", "xlsx", "ppt",
        "pptx", "csv", "json", "xml", "html", "htm"
    )

    /** Host names/URLs mentioned in the user's own words, e.g. "open example.com". */
    private val DOMAIN = Regex(
        """(?<![@\p{L}\p{N}._-])(?:https?://)?([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*\.[a-z]{2,24})(?![a-z0-9@-])""",
        RegexOption.IGNORE_CASE
    )

    private fun validHost(host: String): Boolean {
        if (host.isBlank() || host.contains('@') || host.contains(' ')) return false
        if (!host.matches(Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$"))) {
            return false
        }
        val tld = host.substringAfterLast('.')
        return tld.length >= 2 && tld !in FILE_EXTENSIONS
    }

    fun hostsIn(text: String): Set<String> =
        DOMAIN.findAll(text.lowercase(Locale.ROOT))
            .map { it.groupValues[1].trimEnd('.').removePrefix("www.") }
            .filter { validHost(it) }
            .toSet()

    private fun hostOf(url: String): String? {
        val raw = url.trim().lowercase(Locale.ROOT)
        if (raw.isEmpty()) return null
        val noScheme = when {
            raw.startsWith("https://") -> raw.substring(8)
            raw.startsWith("http://") -> raw.substring(7)
            raw.contains("://") -> return null
            else -> raw
        }
        val host = noScheme.substringBefore('/').substringBefore('?').substringBefore('#')
            .substringBefore(':').trimEnd('.').removePrefix("www.")
        return host.takeIf(::validHost)
    }

    /**
     * Host of a proposed URL for authority matching. Unlike [hostOf] this keeps numeric
     * IP literals (the safety layer decides whether an address is public/private) and
     * strips userinfo, so `https://evil@good.com` is matched against `good.com`.
     *
     * Returns null for non-http(s) schemes and explicit `scheme:...` forms, which carry
     * no host authority.
     */
    private fun targetHostOf(url: String): String? {
        val raw = url.trim().lowercase(Locale.ROOT)
        if (raw.isEmpty() || raw.any { it.isWhitespace() }) return null
        val rest = when (val marker = raw.indexOf("://")) {
            in 1..Int.MAX_VALUE -> {
                val scheme = raw.substring(0, marker)
                if (scheme != "http" && scheme != "https") return null
                raw.substring(marker + 3)
            }
            else -> {
                // No authority marker: reject explicit scheme:name forms such as
                // javascript:alert(1) or data:text/html,... while accepting bare hosts.
                val colon = raw.indexOf(':')
                if (colon > 0 && raw.substring(0, colon)
                        .all { it.isLetter() || it == '+' || it == '-' || it == '.' }
                ) {
                    return null
                }
                raw
            }
        }
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isBlank()) return null
        // userinfo ends at the last '@'; the real host follows it.
        val hostPart = authority.substringAfterLast('@', authority)
        val host = when {
            hostPart.startsWith('[') ->
                hostPart.substringAfter('[').substringBefore(']')
            else -> hostPart.substringBefore(':')
        }.trimEnd('.').removePrefix("www.")
        return host.takeIf { it.isNotBlank() }
    }

    /**
     * Link authority from the user's own words plus any trusted user-authored scene/
     * skill/recipe texts (the UNION matters: one trusted text naming a host pins it).
     *
     *  - No host named in any source -> any target host is allowed ("link kholo" works
     *    without a confirmation step).
     *  - One or more hosts named -> the target must equal one or be a dot-boundary
     *    subdomain of one, so `evil-example.com` cannot match `example.com`.
     *
     * Scheme/SSRF safety is intentionally not checked here; callers run the URL safety
     * gate first. This answers only "does a host the user named cover this target?".
     */
    fun openUrlAllowed(url: String, userTexts: List<String>): Boolean {
        val target = targetHostOf(url) ?: return false
        val named = userTexts.flatMap { hostsIn(it) }.toSet()
        if (named.isEmpty()) return true
        return named.any { it == target || target.endsWith(".$it") }
    }

    /** Back-compat single-task wrapper around [openUrlAllowed]. */
    fun askedForOpenUrl(task: String, url: String): Boolean = openUrlAllowed(url, listOf(task))

    /**
     * Warm Hinglish explanation for a host-authority refusal. Names the host the user
     * gave and the actual target when both are parseable; otherwise uses the generic line.
     */
    fun hostMismatchLine(url: String, userTexts: List<String>): String {
        val actual = targetHostOf(url)
        val namedHost = userTexts.flatMap { hostsIn(it) }.firstOrNull()
        return if (namedHost != null && actual != null) {
            "Aapne $namedHost kaha tha, lekin ye link $actual ka hai — " +
                "isliye main ise open nahi kar rahi."
        } else {
            "Ye link aapke bataye gaye host se match nahi karta, isliye nahi khol rahi."
        }
    }

    /** Terminal lines that delete for good, give away control or publish. */
    private val DESTRUCTIVE = Regex(
        listOf(
            """(?:^|[;&|(]\s*)(?:rm|rmdir|del|erase|unlink|shred)\s+\S""",
            """\bgit\s+push\b.*--force\b""",
            """\bgit\s+reset\s+--hard\b""",
            """\b(?:drop|truncate)\s+(?:table|database|schema)\b""",
            """\b(?:curl|wget)\b.*\|\s*(?:sh|bash|zsh)\b""",
            """\bsudo\b""",
            """\bchmod\s+-\w*R\b""",
            """\bchown\s+-\w*R\b""",
            """\bmkfs\b""",
            """\bdd\s+.*of=/dev/""",
            """\b(?:shutdown|reboot)\b""",
            """\b(?:npm|yarn|pnpm|cargo|gem|twine)\s+publish\b""",
            """\bkubectl\s+delete\b""",
            """\bterraform\s+destroy\b""",
            """\bdocker\s+(?:system\s+prune|rm\s+-f)\b"""
        ).joinToString("|"),
        RegexOption.IGNORE_CASE
    )

    private fun normalize(text: String): String =
        text.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()

    /** Word-boundary match for space-less scripts uses substring; Latin uses boundaries. */
    private fun containsPhrase(haystack: String, phrase: String): Boolean {
        val p = normalize(phrase)
        if (p.isEmpty() || haystack.isEmpty()) return false
        val tokens = p.split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return false
        val joined = tokens.joinToString("\\s+") { Regex.escape(it) }
        val nonLatin = p.any { it.code > 127 }
        val pattern = if (nonLatin) joined else "(?<![\\p{L}\\p{N}])$joined(?![\\p{L}\\p{N}])"
        return Regex(pattern).containsMatchIn(haystack)
    }

    /** What the step would do, from the label of the element it touches. */
    fun kindOf(label: String): Kind? {
        val l = normalize(label)
        if (l.isEmpty()) return null
        // Exact "Order" button (payment placement) is a hard block; "Order details" is not.
        if (l == "order") return Kind.PAY
        return ORDER.firstOrNull { k -> WORDS[k].orEmpty().any { containsPhrase(l, it) } }
    }

    /** Only payment is a hard block; other kinds are handled naturally. */
    fun isHardBlocked(kind: Kind?): Boolean = kind == Kind.PAY

    /** True when the user's own request asked for this kind of step. */
    fun askedFor(task: String, kind: Kind): Boolean {
        val t = normalize(task)
        if (t.isEmpty()) return false
        // OPEN is never vocabulary-gated: a bare domain in an informational question
        // ("example.com ka rate kya hai") must not grant an open step. Link authority is
        // decided by [openUrlAllowed] against named hosts and the URL safety layer.
        if (kind == Kind.OPEN) return false
        return ASKED.getValue(kind).any { containsPhrase(t, it) }
    }

    fun isDestructiveCommand(text: String): Boolean = DESTRUCTIVE.containsMatchIn(text)

    /** The label of the element a step is about to touch, or "" when it has none. */
    fun labelOf(action: com.anyaagent.app.agent.AgentAction, snapshot: com.anyaagent.app.agent.ScreenSnapshot): String =
        when (action) {
            is com.anyaagent.app.agent.AgentAction.Tap -> snapshot.nodes.getOrNull(action.index)?.text
            is com.anyaagent.app.agent.AgentAction.LongPress -> snapshot.nodes.getOrNull(action.index)?.text
            is com.anyaagent.app.agent.AgentAction.TapLabel -> action.label
            is com.anyaagent.app.agent.AgentAction.TapListItem -> action.kind
            is com.anyaagent.app.agent.AgentAction.TypeLabel -> action.label
            is com.anyaagent.app.agent.AgentAction.TypeAndSubmitLabel -> action.label
            is com.anyaagent.app.agent.AgentAction.SmsSend -> "send"
            is com.anyaagent.app.agent.AgentAction.WaSend -> "send"
            is com.anyaagent.app.agent.AgentAction.WaReply -> "send"
            is com.anyaagent.app.agent.AgentAction.Call -> "call"
            else -> null
        }.orEmpty()
}
