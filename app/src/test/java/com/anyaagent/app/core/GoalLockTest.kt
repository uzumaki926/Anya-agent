package com.anyaagent.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The frozen user request is the only authority for irreversible steps. */
class GoalLockTest {

    @Test
    fun freezeNormalizesWhitespaceAndControlChars() {
        val lock = GoalLock.freeze("  Ratan  ko\n\tmessage   bhejo  ")
        assertEquals("Ratan ko message bhejo", lock.request)
        assertEquals(16, lock.fingerprint.length)
    }

    @Test
    fun ordinaryActionsRunNaturallyButPaymentStaysBlocked() {
        val lock = GoalLock.freeze("hello kaisi ho")
        assertTrue(lock.allowsSend())
        assertTrue(lock.allowsCall())
        assertTrue(lock.allowsUpload())
        assertTrue(lock.allows(Policy.Kind.DELETE))
        assertFalse(lock.allows(Policy.Kind.PAY))
        // OPEN is no longer vocabulary-gated. With no host named, authority allows any
        // public target; dangerous/private targets are stopped by the URL safety layer.
        assertTrue(lock.allowsOpen())
        assertTrue(lock.allowsOpenUrl("https://evil.example"))
    }

    @Test
    fun userRequestAllowsOrdinaryActionsAndLinkMatchesHost() {
        val send = GoalLock.freeze("Ratan ko message bhejo hi")
        assertTrue(send.allowsSend())
        assertTrue(send.allowsCall())

        val open = GoalLock.freeze("ye website kholo https://example.com")
        assertTrue(open.allowsOpen())
        assertTrue(open.allowsOpenUrl("https://example.com/page"))
        assertTrue(open.allowsOpenUrl("https://www.example.com/page"))
        assertTrue(open.allowsOpenUrl("https://sub.example.com/page"))
        assertFalse(open.allowsOpenUrl("https://evil.example/page"))
        assertFalse(open.allowsOpenUrl("https://example.com.evil.com/page"))
    }

    @Test
    fun savedSceneSkillOrRecipeTextIsTrustedAuthorityForLinks() {
        // The trusted scene text names a host, so union pinning has something to pin.
        val lock = GoalLock.freeze(
            "gn",
            listOf(
                "Good night message",
                "open https://scene.example.org/start",
                "Ratan ko message bhejo"
            )
        )
        assertTrue(lock.allowsSend())
        assertTrue(lock.allowsOpenUrl("https://scene.example.org/page"))
        assertTrue(lock.allowsOpenUrl("https://www.scene.example.org/page"))
        assertFalse(lock.allowsOpenUrl("https://evil.example"))
        assertTrue(lock.allowsCall())
    }

    @Test
    fun resumedLockKeepsOnlyOriginalRequestAndTrustedAuthority() {
        // A resumed lock is rebuilt from the frozen user request + trusted user text;
        // the model-rewritten goal/plan is never part of either source.
        val named = GoalLock.freeze("open example.com", emptyList())
        assertEquals("open example.com", named.request)
        assertTrue(named.trustedAuthority.isEmpty())
        assertTrue(named.allowsOpen())
        assertTrue(named.allowsOpenUrl("https://example.com/a"))
        assertTrue(named.allowsOpenUrl("https://www.example.com/a"))
        assertTrue(named.allowsOpenUrl("https://sub.example.com/a"))
        assertFalse(named.allowsOpenUrl("https://evil.example/a"))
        assertFalse(named.allowsOpenUrl("https://example.com.evil.com/a"))
        assertFalse(named.allowsOpenUrl("https://evil-example.com/a"))

        // Host-less request: no host pin, but still no model goal in the authority sources.
        val hostless = GoalLock.freeze("hello kaisi ho", emptyList())
        assertEquals("hello kaisi ho", hostless.request)
        assertTrue(hostless.trustedAuthority.isEmpty())
        assertTrue(hostless.allowsOpenUrl("https://example.org"))
        assertFalse(hostless.request.contains("http", ignoreCase = true))
    }

    @Test
    fun fingerprintStableAndDistinct() {
        val a = GoalLock.freeze("open example.com")
        val b = GoalLock.freeze("open   example.com")
        val c = GoalLock.freeze("delete everything")
        assertEquals(a.fingerprint, b.fingerprint)
        assertNotEquals(a.fingerprint, c.fingerprint)
    }
}
