package com.anyaagent.app.core

import java.security.MessageDigest

/**
 * Frozen user goal ("Goal-Lock"): the user's own request is captured once, before any
 * screen text, web page or model output is seen. It fingerprints the request for
 * audit/debug output and keeps named-host link authority for the user's own words.
 *
 * Ordinary actions (messages, calls, opening apps/links, sharing, deletion, media,
 * app control) run naturally from the current conversation. Payment is always refused
 * elsewhere. Opening a model-proposed URL is no longer vocabulary-gated: any target host
 * is allowed when the user named no host ("link kholo" just works), while a host the
 * user explicitly named pins the target to that host or its subdomains. Dangerous
 * schemes and private/loopback addresses are blocked by the URL safety layer
 * (ActionParser/WebUrlPolicy) before this authority is even consulted.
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
     * Payment is never allowed for the agent. Every other kind — including OPEN — runs
     * naturally; link safety and named-host pinning are enforced separately.
     */
    fun allows(kind: Policy.Kind): Boolean = kind != Policy.Kind.PAY

    /** Links are no longer vocabulary-gated; kept as an API for callers/tests. */
    fun allowsOpen(): Boolean = true

    /**
     * Link authority over the UNION of the frozen request and trusted scene/skill/recipe
     * texts: a host named in any trusted source pins the target for the whole union.
     */
    fun allowsOpenUrl(url: String): Boolean = Policy.openUrlAllowed(url, sources())

    /** Warm Hinglish host-mismatch line built from the same union sources. */
    fun openUrlMismatchLine(url: String): String = Policy.hostMismatchLine(url, sources())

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
