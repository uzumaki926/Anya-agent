package com.anyaagent.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LoopGuardTest {

    @Test
    fun sameActionOnSameScreenWarnsThenStops() {
        val guard = LoopGuard()
        assertEquals(LoopGuard.Verdict.OK, guard.observe("screenA", "tap #1").verdict)
        assertEquals(LoopGuard.Verdict.WARN, guard.observe("screenA", "tap #1").verdict)
        val stop = guard.observe("screenA", "tap #1")
        assertEquals(LoopGuard.Verdict.STOP, stop.verdict)
        assertEquals(3, stop.repeats)
    }

    @Test
    fun sameActionOnDifferentScreensIsNotALoop() {
        val guard = LoopGuard()
        assertEquals(LoopGuard.Verdict.OK, guard.observe("screenA", "tap #1").verdict)
        assertEquals(LoopGuard.Verdict.OK, guard.observe("screenB", "tap #1").verdict)
        assertEquals(LoopGuard.Verdict.OK, guard.observe("screenC", "tap #1").verdict)
    }

    @Test
    fun differentActionsOnSameScreenAreNotALoop() {
        val guard = LoopGuard()
        assertEquals(LoopGuard.Verdict.OK, guard.observe("screenA", "tap #1").verdict)
        assertEquals(LoopGuard.Verdict.OK, guard.observe("screenA", "scroll down").verdict)
        assertEquals(LoopGuard.Verdict.OK, guard.observe("screenA", "tap #2").verdict)
    }

    @Test
    fun resetClearsHistory() {
        val guard = LoopGuard()
        guard.observe("screenA", "tap #1")
        guard.observe("screenA", "tap #1")
        guard.reset()
        assertEquals(LoopGuard.Verdict.OK, guard.observe("screenA", "tap #1").verdict)
    }

    @Test
    fun oldRepeatsFallOutOfWindow() {
        val guard = LoopGuard(window = 2)
        guard.observe("screenA", "tap #1")
        guard.observe("screenB", "scroll down")
        guard.observe("screenC", "tap #2")
        // The first screenA/tap #1 has been evicted, so this is fresh again.
        assertEquals(LoopGuard.Verdict.OK, guard.observe("screenA", "tap #1").verdict)
    }

    @Test
    fun typingDifferentTextIsNotTheSameLoopKey() {
        // Same field, different text is a legitimate correction, not a repeat.
        val first = loopActionKey(AgentAction.TypeText(2, "hello"))
        val second = loopActionKey(AgentAction.TypeText(2, "world"))
        assertEquals(first, loopActionKey(AgentAction.TypeText(2, "hello")))
        assertNotEquals(first, second)
        assertNotEquals(
            loopActionKey(AgentAction.TypeAndSubmit(2, "a")),
            loopActionKey(AgentAction.TypeAndSubmit(2, "b"))
        )
        // Other actions keep the human-facing describe() key.
        assertEquals("tap #1", loopActionKey(AgentAction.Tap(1)))
    }
}
