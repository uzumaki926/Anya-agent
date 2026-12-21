package com.turbospork.agent.data.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretRedactorTest {

    @Test
    fun stripsQueryKeysBearerAndKnownSecrets() {
        val raw = "GET https://example.com/v1?key=MY_SECRET_123&foo=bar Authorization: Bearer tok_abcdef123456 failed with custom_key_9988"
        val clean = SecretRedactor.redact(raw, listOf("custom_key_9988"))
        assertFalse(clean.contains("MY_SECRET_123"))
        assertFalse(clean.contains("tok_abcdef123456"))
        assertFalse(clean.contains("custom_key_9988"))
        assertTrue(clean.contains("?key=[REDACTED_KEY]"))
        assertTrue(clean.contains("Bearer [REDACTED_KEY]"))
        assertTrue(clean.contains("foo=bar"))
    }

    @Test
    fun stripsProviderPrefixedApiKeys() {
        val raw = "Bad keys: AIzaSyD1234567890abcdef gsk_1234567890abcdef sk-or-v1-1234567890abcdef csk-1234567890abcdef"
        val clean = SecretRedactor.redact(raw)
        assertFalse(clean.contains("AIzaSyD1234567890abcdef"))
        assertFalse(clean.contains("gsk_1234567890abcdef"))
        assertFalse(clean.contains("sk-or-v1-1234567890abcdef"))
        assertFalse(clean.contains("csk-1234567890abcdef"))
    }
}
