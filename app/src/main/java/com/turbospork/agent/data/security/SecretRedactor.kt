package com.turbospork.agent.data.security

/**
 * Strips API keys, Bearer tokens, Authorization headers, and ?key= query parameters
 * from every error message, snackbar, and local run log before display or storage.
 */
object SecretRedactor {

    private val QUERY_KEY_REGEX = Regex("""(?i)([?&](?:api_?key|key|token|access_token)=)[^&\s"'<>]+""")
    private val BEARER_REGEX = Regex("""(?i)(Bearer\s+)[A-Za-z0-9\-._~+/]+=*""")
    private val HEADER_SECRET_REGEX = Regex("""(?i)((?:x-goog-api-key|authorization)\s*[:=]\s*)(?!Bearer\s)[^\s,;'"<>]+""")
    private val KNOWN_PREFIX_KEY_REGEX = Regex(
        """\b(AIza[0-9A-Za-z\-_]{16,}|gsk_[0-9A-Za-z]{12,}|sk-or-[0-9A-Za-z\-_]{12,}|sk-[0-9A-Za-z\-_]{16,}|csk-[0-9A-Za-z\-_]{12,}|ms-[0-9A-Za-z\-_]{12,})\b"""
    )

    fun redact(raw: String, knownSecrets: Collection<String> = emptyList()): String {
        if (raw.isEmpty()) return raw
        var out = raw

        // Strip exact saved keys first (even if short or non-standard custom provider format)
        for (secret in knownSecrets) {
            val trimmed = secret.trim()
            if (trimmed.length >= 6 && out.contains(trimmed)) {
                out = out.replace(trimmed, "[REDACTED_KEY]")
            }
        }

        out = QUERY_KEY_REGEX.replace(out) { "${it.groupValues[1]}[REDACTED_KEY]" }
        out = BEARER_REGEX.replace(out) { "${it.groupValues[1]}[REDACTED_KEY]" }
        out = HEADER_SECRET_REGEX.replace(out) { "${it.groupValues[1]}[REDACTED_KEY]" }
        out = KNOWN_PREFIX_KEY_REGEX.replace(out, "[REDACTED_KEY]")
        return out
    }
}
