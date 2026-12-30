package com.anyaagent.app.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CallAnnounceCoordinatorTest {

    @Before
    fun setUp() = CallAnnounceCoordinator.reset()

    @After
    fun tearDown() = CallAnnounceCoordinator.reset()

    @Test
    fun preRingThenTelephonyThenNotificationAnnouncesOnce() {
        val now = 1_000_000L
        assertTrue(CallAnnounceCoordinator.onPreRing("+919812345678", now))
        assertEquals(CallAnnounceCoordinator.State.PRE_RINGING, CallAnnounceCoordinator.currentState())

        assertTrue(CallAnnounceCoordinator.onRinging("Riya", now + 500))
        // Notification for the same call must not announce again.
        assertFalse(CallAnnounceCoordinator.onRinging("Riya", now + 700))
        assertFalse(CallAnnounceCoordinator.onRinging("+919812345678", now + 800))
        assertEquals("Riya", CallAnnounceCoordinator.currentCaller())
        assertTrue(CallAnnounceCoordinator.isRinging(now + 800))
    }

    @Test
    fun notificationFirstThenTelephonyStillAnnouncesOnceAndUpgradesLabel() {
        val now = 2_000_000L
        assertTrue(CallAnnounceCoordinator.onRinging("+919812345678", now))
        assertFalse(CallAnnounceCoordinator.onRinging("Riya", now + 300))
        assertEquals("Riya", CallAnnounceCoordinator.currentCaller())
        // No further ringing signal for this call may speak again.
        assertEquals(0, countAcceptedOnRinging(now))
    }

    @Test
    fun staleOffhookDoesNotSwallowNextCall() {
        val now = 6_000_000L
        assertTrue(CallAnnounceCoordinator.onRinging("Riya", now))
        CallAnnounceCoordinator.onOffhook(now = now + 1_000L)
        // 16 minutes later (missed IDLE): next call must be announced normally.
        assertTrue(CallAnnounceCoordinator.onRinging("Riya", now + 16 * 60_000L))
    }

    @Test
    fun silentModeDoesNotBlockCoordinator() {
        val now = 3_000_000L
        assertTrue(CallAnnounceCoordinator.onRinging("Unknown", now))
        assertTrue(CallAnnounceCoordinator.isRinging(now + 50))
        assertFalse(CallAnnounceCoordinator.onRinging("Unknown", now + 100))
    }

    @Test
    fun stalePreRingExpires() {
        val now = 4_000_000L
        assertTrue(CallAnnounceCoordinator.onPreRing("+919812345678", now))
        // 25 seconds later a new call must start fresh instead of being swallowed.
        assertTrue(CallAnnounceCoordinator.onPreRing("+919800000000", now + 25_000))
        assertEquals("+919800000000", CallAnnounceCoordinator.currentCaller())
    }

    @Test
    fun offhookAndIdleResetState() {
        val now = 5_000_000L
        assertTrue(CallAnnounceCoordinator.onRinging("Riya", now))
        assertEquals("Riya", CallAnnounceCoordinator.onOffhook())
        assertEquals(CallAnnounceCoordinator.State.OFFHOOK, CallAnnounceCoordinator.currentState())
        assertFalse(CallAnnounceCoordinator.onPreRing("+919812345678", now + 100))
        assertFalse(CallAnnounceCoordinator.onRinging("Riya", now + 100))
        CallAnnounceCoordinator.onIdle()
        assertEquals(CallAnnounceCoordinator.State.IDLE, CallAnnounceCoordinator.currentState())
        assertEquals("", CallAnnounceCoordinator.currentCaller())
        assertTrue(CallAnnounceCoordinator.onRinging("Riya", now + 200))
    }

    private fun countAcceptedOnRinging(now: Long): Int {
        var n = 0
        repeat(3) {
            if (CallAnnounceCoordinator.onRinging("Riya", now + it * 10L)) n++
        }
        return n
    }
}
