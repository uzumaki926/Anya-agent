package com.anyaagent.app.core

import java.security.MessageDigest

/**
 * Frozen user goal ("Goal-Lock"): the user's own request is captured once, before any
 * screen text, web page or model output is seen, and it is the only authority that can
 * justify an irreversible step. Model-proposed goals, plan rewrites and screen-injected
 * instructions can change WHAT Anya tries to do, but never WHAT she is allowed to do.
 *
 * Keeping the contract immutable also lets us fingerprint it for audit/debug output.
 */
class GoalLock private constructor(
    val request: String,
    val fingerprint: String
) {
    /** True when the frozen user request itself asked for this kind of irreversible step. */
    fun allows(kind: Policy.Kind): Boolean = Policy.askedFor(request, kind)

    /** Opening a URL is opt-in: a screen injection cannot make Anya open a phishing link. */
    fun allowsOpen(): Boolean = allows(Policy.Kind.OPEN)

    fun allowsSend(): Boolean = allows(Policy.Kind.SEND)
    fun allowsCall(): Boolean = allows(Policy.Kind.CALL)
    fun allowsUpload(): Boolean = allows(Policy.Kind.UPLOAD)

    companion object {
        private const val MAX_CHARS = 2000

        fun freeze(userRequest: String): GoalLock {
            val clean = userRequest
                .replace(Regex("[\\u0000-\\u001F\\u007F]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(MAX_CHARS)
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(clean.lowercase().toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
                .take(16)
            return GoalLock(clean, digest)
        }
    }
}
