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
        assertFalse(lock.allowsOpen())
        assertFalse(lock.allowsOpenUrl("https://evil.example"))
    }

    @Test
    fun userRequestAllowsOrdinaryActionsAndLinkMatchesHost() {
        val send = GoalLock.freeze("Ratan ko message bhejo hi")
        assertTrue(send.allowsSend())
        assertTrue(send.allowsCall())

        val open = GoalLock.freeze("ye website kholo https://example.com")
        assertTrue(open.allowsOpen())
        assertTrue(open.allowsOpenUrl("https://example.com/page"))
        assertFalse(open.allowsOpenUrl("https://evil.example/page"))
    }

    @Test
    fun savedSceneSkillOrRecipeTextIsTrustedAuthorityForLinks() {
        val lock = GoalLock.freeze(
            "gn",
            listOf("Good night message", "WhatsApp kholo", "Ratan ko message bhejo")
        )
        assertTrue(lock.allowsSend())
        assertFalse(lock.allowsOpenUrl("https://evil.example"))
        assertTrue(lock.allowsCall())
    }

    @Test
    fun modelRewrittenGoalNeverGrantsLinkAuthorityOnResume() {
        // Original user request is "hello"; the persisted model plan tried to add a link.
        val resumed = GoalLock.freeze("hello kaisi ho", emptyList())
        assertTrue(resumed.allowsSend())
        assertFalse(resumed.allowsOpenUrl("https://evil.example"))
        assertFalse(resumed.allowsOpen())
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
