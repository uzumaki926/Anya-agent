package com.anyaagent.app.core

/**
 * What a step would do that cannot be taken back, and whether the user's own request asked
 * for it. The rule the desktop agents use (Jiwa's policy.js, Freefall's safety gate):
 * send / pay / delete / upload / grant / run need the user's request to justify them —
 * a step the request never asked for is blocked, not merely questioned.
 *
 * The decision is made from the user's own sentence, never from the model's output: a model
 * cannot grant itself permission with a "confirmed" flag in its JSON.
 */
object Policy {

    enum class Kind { PAY, DELETE, UPLOAD, GRANT, RUN, SEND }

    /** Order matters: "pay" is checked before "send", "delete" before "send". */
    private val ORDER = listOf(Kind.PAY, Kind.DELETE, Kind.UPLOAD, Kind.GRANT, Kind.RUN, Kind.SEND)

    private val WORDS: Map<Kind, List<String>> = mapOf(
        Kind.PAY to listOf(
            "pay", "buy", "purchase", "checkout", "place order", "transfer", "send money",
            "book now", "proceed to pay", "add money"
        ),
        Kind.DELETE to listOf(
            "delete", "remove", "uninstall", "clear data", "logout", "log out",
            "hatao", "hata do", "mita", "saaf karo"
        ),
        Kind.UPLOAD to listOf("upload", "attach"),
        Kind.GRANT to listOf("allow", "grant", "permit", "give access"),
        Kind.RUN to listOf("run command", "execute", "terminal", "shell"),
        Kind.SEND to listOf("send", "share", "post", "forward", "publish", "bhejo", "bhej do")
    )

    /** Words in the user's own sentence that justify that kind of step. */
    private val ASKED: Map<Kind, List<String>> = mapOf(
        Kind.PAY to listOf(
            "pay", "buy", "purchase", "order", "checkout", "transfer", "paisa", "kharid",
            "book", "recharge", "bhar"
        ),
        Kind.DELETE to listOf("delete", "remove", "uninstall", "clear", "hata", "mita", "saaf", "band"),
        Kind.UPLOAD to listOf("upload", "attach", "bhej"),
        Kind.GRANT to listOf("allow", "grant", "permit", "access", "do"),
        Kind.RUN to listOf("run", "execute", "command", "chala", "terminal"),
        Kind.SEND to listOf(
            "send", "bhej", "share", "post", "forward", "publish", "message", "msg",
            "likh", "reply", "jawab"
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

    /** What the step would do, from the label of the element it touches. */
    fun kindOf(label: String): Kind? {
        val l = label.lowercase().trim()
        if (l.isEmpty()) return null
        return ORDER.firstOrNull { k -> WORDS.getValue(k).any { l.contains(it) } }
    }

    /** True when the user's own request asked for this kind of step. */
    fun askedFor(task: String, kind: Kind): Boolean {
        val t = task.lowercase()
        return ASKED.getValue(kind).any { t.contains(it) }
    }

    fun isDestructiveCommand(text: String): Boolean = DESTRUCTIVE.containsMatchIn(text)

    /** The label of the element a step is about to touch, or "" when it has none. */
    fun labelOf(action: com.anyaagent.app.agent.AgentAction, snapshot: com.anyaagent.app.agent.ScreenSnapshot): String =
        when (action) {
            is com.anyaagent.app.agent.AgentAction.Tap -> snapshot.nodes.getOrNull(action.index)?.text
            is com.anyaagent.app.agent.AgentAction.LongPress -> snapshot.nodes.getOrNull(action.index)?.text
            is com.anyaagent.app.agent.AgentAction.TapLabel -> action.label
            is com.anyaagent.app.agent.AgentAction.TypeLabel -> action.label
            else -> null
        }.orEmpty()
}
