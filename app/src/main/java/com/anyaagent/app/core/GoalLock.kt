package com.anyaagent.app.core

import java.security.MessageDigest

/**
 * Frozen user goal ("Goal-Lock"): the user's own request is captured once, before any
 * screen text, web page or model output is seen. It fingerprints the request for
 * audit/debug output and keeps link-opening authority for the user's own words.
 *
 * Ordinary actions (messages, calls, sharing, deletion, media, app control) run
 * naturally from the current conversation. Payment is always refused elsewhere.
 * Only opening a model-proposed URL still needs the user's own link intent and a
 * matching host, so a screen injection cannot make Anya open a phishing link.
 *
 * Two kinds of text are trusted as authority:
 *  - the user's original utterance (captured once and persisted with checkpoints), and
 *  - explicitly user-authored scene/skill/recipe goals and steps.
 *
 * `brain.goal`, model corrections and screen-derived plan rewrites are never added here.
 */
class GoalLock private constructor(
    val request: String,
    val fingerprint: String,
    val trustedAuthority: List<String>
) {
    private fun sources(): List<String> =
        if (trustedAuthority.isEmpty()) listOf(request) else listOf(request) + trustedAuthority

    /**
     * Payment is never allowed for the agent. Ordinary actions are allowed for natural
     * conversation; OPEN stays limited to explicit link intent in a trusted source.
     */
    fun allows(kind: Policy.Kind): Boolean = when (kind) {
        Policy.Kind.PAY -> false
        Policy.Kind.OPEN -> allowsOpen()
        else -> true
    }

    /** Opening a URL is opt-in: a screen injection cannot make Anya open a phishing link. */
    fun allowsOpen(): Boolean = sources().any { Policy.askedFor(it, Policy.Kind.OPEN) }

    /** Opening a URL also has to match any host the user mentioned. */
    fun allowsOpenUrl(url: String): Boolean = sources().any { Policy.askedForOpenUrl(it, url) }

    fun allowsSend(): Boolean = allows(Policy.Kind.SEND)
    fun allowsCall(): Boolean = allows(Policy.Kind.CALL)
    fun allowsUpload(): Boolean = allows(Policy.Kind.UPLOAD)

    companion object {
        private const val MAX_CHARS = 2000
        private const val MAX_TRUSTED = 8

        private fun clean(raw: String): String = raw
            .replace(Regex("[\\u0000-\\u001F\\u007F]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_CHARS)

        fun freeze(userRequest: String, trustedAuthority: List<String> = emptyList()): GoalLock {
            val cleanRequest = clean(userRequest)
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(cleanRequest.lowercase().toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
                .take(16)
            val trusted = trustedAuthority
                .map(::clean)
                .filter { it.isNotBlank() }
                .distinctBy { it.lowercase() }
                .take(MAX_TRUSTED)
            return GoalLock(cleanRequest, digest, trusted)
        }
    }
}
