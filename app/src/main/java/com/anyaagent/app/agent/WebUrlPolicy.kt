package com.anyaagent.app.agent

import java.net.InetAddress
import java.net.URI
import java.util.Locale

/**
 * URL policy for content Anya fetches herself (not for links the user opens in
 * their browser). Fetching must be HTTPS-only and must never reach loopback,
 * private, link-local (including cloud metadata), CGNAT or multicast addresses —
 * a screen-injected "link" must not turn into an SSRF probe of the local network.
 */
object WebUrlPolicy {

    private val HOST_LABEL = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$")
    private val DOTTED_IPV4 = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")
    private val NUMERIC_HOST = Regex("^[0-9.]+$")

    fun isSafeFetchUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 2048) return false
        if (trimmed.any { it.isWhitespace() || it.code < 32 || it.code == 127 }) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.userInfo != null) return false
        val rawHost = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
        val host = rawHost.removePrefix("[").removeSuffix("]")
        if (host.isEmpty()) return false
        if (host.contains(':')) {
            // IPv6 literal: must be a public address.
            return !isPrivateHost(host)
        }
        if (NUMERIC_HOST.matches(host)) {
            // Reject odd numeric forms like "127.1" or "2130706433" that resolvers
            // may map to loopback/private addresses.
            if (!DOTTED_IPV4.matches(host)) return false
            if (!isPrivateHost(host)) return true
            return false
        }
        if (!HOST_LABEL.matches(host)) return false
        return !isPrivateHost(host)
    }

    fun isPrivateHost(rawHost: String): Boolean {
        val host = rawHost.lowercase(Locale.ROOT).trim('[', ']').trimEnd('.')
        if (host.isEmpty()) return true
        if (host == "localhost" || host.endsWith(".localhost") ||
            host.endsWith(".local") || host.endsWith(".internal") ||
            host.endsWith(".lan") || host == "metadata.google.internal" ||
            host == "metadata"
        ) return true

        if (host.contains(':')) {
            // IPv6 literal (or IPv4-mapped IPv6).
            val addr = runCatching { InetAddress.getByName("[$host]") }.getOrNull() ?: return true
            return isPrivateAddress(addr)
        }

        if (DOTTED_IPV4.matches(host)) {
            val addr = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return true
            return isPrivateAddress(addr)
        }
        // All-numeric short forms ("127.1", "10.1") are ambiguous: treat as private.
        if (NUMERIC_HOST.matches(host)) return true
        return false
    }

    /** True for any address that is not a normal public unicast address. */
    fun isPrivateAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isLinkLocalAddress || address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) return true
        val bytes = address.address
        if (bytes.size == 4) {
            val a = bytes[0].toInt() and 0xFF
            val b = bytes[1].toInt() and 0xFF
            if (a == 0 || a == 10 || a == 127) return true
            if (a == 169 && b == 254) return true
            if (a == 172 && b in 16..31) return true
            if (a == 192 && b == 168) return true
            if (a == 100 && b in 64..127) return true
            if (a >= 224) return true
            return false
        }
        if (bytes.size == 16) {
            val first = bytes[0].toInt() and 0xFF
            // fc00::/7 unique local, fe80::/10 link local, ff00::/8 multicast.
            if ((first and 0xFE) == 0xFC) return true
            if (first == 0xFE && (bytes[1].toInt() and 0xC0) == 0x80) return true
            if (first == 0xFF) return true
            // IPv4-mapped ::ffff:a.b.c.d or IPv4-compatible ::a.b.c.d.
            val prefixZeros = (0 until 10).all { bytes[it].toInt() == 0 }
            val mapped = prefixZeros && (bytes[10].toInt() == 0xFF && bytes[11].toInt() == 0xFF)
            val compatible = (0 until 12).all { bytes[it].toInt() == 0 }
            if (mapped || compatible) {
                val ipv4 = byteArrayOf(bytes[12], bytes[13], bytes[14], bytes[15])
                return isPrivateAddress(InetAddress.getByAddress(ipv4))
            }
            // ::1 and :: are already caught by isLoopbackAddress/isAnyLocalAddress.
        }
        return false
    }
}
