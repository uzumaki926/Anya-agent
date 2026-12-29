package com.anyaagent.app.core

import java.util.Locale

/**
 * What a step would do that cannot be taken back, and whether the user's own request asked
 * for it. The rule the desktop agents use (Jiwa's policy.js, Freefall's safety gate):
 * send / pay / delete / upload / grant / run need the user's request to justify them —
 * a step the request never asked for is blocked, not merely questioned.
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
     * button inside an app is not an irreversible action, while model-proposed
     * open_url steps are gated explicitly with [Kind.OPEN] against the user request.
     */
    private val ORDER = listOf(Kind.PAY, Kind.DELETE, Kind.UPLOAD, Kind.GRANT, Kind.RUN, Kind.SEND, Kind.CALL)

    private val WORDS: Map<Kind, List<String>> = mapOf(
        Kind.PAY to listOf(
            "pay", "pay now", "payment", "make payment", "buy", "buy now", "purchase",
            "checkout", "place order", "order now", "transfer", "send money", "add money",
            "book now", "proceed to pay", "confirm payment", "complete payment", "recharge",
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
            "paisa", "paise", "kharid", "book", "recharge", "bhar", "bhugtan",
            "bill", "upi", "भुगतान", "पैसा", "पैसे", "खरीद", "रीचार्ज", "बिल"
        ),
        Kind.DELETE to listOf(
            "delete", "remove", "uninstall", "clear", "wipe", "erase", "hata", "hatao",
            "mita", "mitao", "saaf", "band", "reset", "हटा", "मिटा", "साफ", "बंद", "डिलीट"
        ),
        Kind.UPLOAD to listOf(
            "upload", "attach", "bhej", "share", "अपलोड", "भेज", "शेयर"
        ),
        Kind.GRANT to listOf(
            "allow", "grant", "permit", "access", "do", "इजाजत", "अनुमति"
        ),
        Kind.RUN to listOf(
            "run", "execute", "command", "chala", "terminal", "script", "shell",
            "चला", "कमांड", "स्क्रिप्ट"
        ),
        Kind.SEND to listOf(
            "send", "bhej", "bhejo", "share", "post", "forward", "publish", "message",
            "msg", "likh", "reply", "jawab", "भेज", "शेयर", "संदेश", "जवाब"
        ),
        Kind.CALL to listOf(
            "call", "dial", "फोन", "कॉल", "call karo", "phone karo"
        ),
        Kind.OPEN to listOf(
            "open", "visit", "browse", "go to", "goto", "load", "link", "url",
            "website", "web site", "site", "page", "khol", "kholo", "khol do",
            "link kholo", "website kholo", "browser", "chrome",
            "खोलो", "खोल", "लिंक", "वेबसाइट"
        )
    )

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
        return ORDER.firstOrNull { k -> WORDS[k].orEmpty().any { containsPhrase(l, it) } }
    }

    /** True when the user's own request asked for this kind of step. */
    fun askedFor(task: String, kind: Kind): Boolean {
        val t = normalize(task)
        if (t.isEmpty()) return false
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
