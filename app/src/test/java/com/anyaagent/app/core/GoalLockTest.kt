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
    fun ordinaryChatAllowsNoIrreversibleStep() {
        val lock = GoalLock.freeze("hello kaisi ho")
        assertFalse(lock.allowsSend())
        assertFalse(lock.allowsCall())
        assertFalse(lock.allowsUpload())
        assertFalse(lock.allowsOpen())
        assertFalse(lock.allows(Policy.Kind.DELETE))
    }

    @Test
    fun userRequestAllowsOnlyWhatItActuallyAsks() {
        val send = GoalLock.freeze("Ratan ko message bhejo hi")
        assertTrue(send.allowsSend())
        assertFalse(send.allowsCall())
        assertFalse(send.allowsOpen())

        val call = GoalLock.freeze("Ratan ko call karo")
        assertTrue(call.allowsCall())
        assertFalse(call.allowsSend())

        val open = GoalLock.freeze("ye website kholo https://example.com")
        assertTrue(open.allowsOpen())
        assertTrue(open.allowsOpenUrl("https://example.com/page"))
        assertFalse(open.allowsOpenUrl("https://evil.example/page"))
        assertFalse(open.allowsSend())
    }

    @Test
    fun savedSceneSkillOrRecipeTextIsTrustedAuthority() {
        val lock = GoalLock.freeze(
            "gn",
            listOf("Good night message", "WhatsApp kholo", "Ratan ko message bhejo")
        )
        assertTrue(lock.allowsSend())
        assertFalse(lock.allowsOpenUrl("https://evil.example"))
        assertFalse(lock.allowsCall())
    }

    @Test
    fun modelRewrittenGoalIsNeverAuthorityOnResume() {
        // Original user request is "hello"; the persisted model plan tried to add a send.
        val resumed = GoalLock.freeze("hello kaisi ho", emptyList())
        assertFalse(resumed.allowsSend())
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
