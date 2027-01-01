package com.anyaagent.app.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebUrlPolicyTest {

    @Test
    fun allowsOrdinaryHttpsPages() {
        assertTrue(WebUrlPolicy.isSafeFetchUrl("https://example.com"))
        assertTrue(WebUrlPolicy.isSafeFetchUrl("https://example.com/a/b?c=d#e"))
        assertTrue(WebUrlPolicy.isSafeFetchUrl("https://sub.example.co.in/page"))
        assertTrue(WebUrlPolicy.isSafeFetchUrl("https://api.github.com/repos/a/b/readme"))
        assertTrue(WebUrlPolicy.isSafeFetchUrl("https://8.8.8.8/"))
        assertTrue(WebUrlPolicy.isSafeFetchUrl("https://[2001:4860:4860::8888]/"))
    }

    @Test
    fun rejectsPlainHttpAndOtherSchemes() {
        assertFalse(WebUrlPolicy.isSafeFetchUrl("http://example.com"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("file:///etc/passwd"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("javascript:alert(1)"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("ftp://example.com"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl(""))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("not a url"))
    }

    @Test
    fun rejectsLoopbackPrivateAndMetadataHosts() {
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://localhost/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://foo.localhost/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://127.0.0.1/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://10.0.0.1/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://172.16.0.1/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://192.168.1.1/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://169.254.169.254/latest/meta-data/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://100.64.0.1/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://metadata.google.internal/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://printer.local/"))
    }

    @Test
    fun rejectsOddNumericHostsAndCredentials() {
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://2130706433/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://127.1/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://0x7f000001/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://user:pass@example.com/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://example.com/\nHeader: evil"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://" + "a".repeat(2100) + ".com"))
    }

    @Test
    fun rejectsPrivateIpv6() {
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://[::1]/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://[fe80::1]/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://[fc00::1]/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://[::ffff:127.0.0.1]/"))
    }

    @Test
    fun rejectsOctalAndHexEncodedIpv4Literals() {
        // Leading-zero octets are ambiguous (some resolvers treat them as octal).
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://0177.0.0.1/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://010.0.0.1/"))
        // Hex-encoded dotted and single-integer forms.
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://0x7f.0.0.1/"))
        assertFalse(WebUrlPolicy.isSafeFetchUrl("https://0x7f000001/"))
        // The host helper itself classifies these as non-public.
        assertTrue(WebUrlPolicy.isPrivateHost("0177.0.0.1"))
        assertTrue(WebUrlPolicy.isPrivateHost("0x7f.0.0.1"))
        assertTrue(WebUrlPolicy.isPrivateHost("0x7f000001"))
        // Canonical public IPv4 stays public.
        assertFalse(WebUrlPolicy.isPrivateHost("8.8.8.8"))
    }
}
