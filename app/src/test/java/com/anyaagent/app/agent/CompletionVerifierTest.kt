package com.anyaagent.app.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A model's "done" is accepted when the action dispatched; a screen delta is not required. */
class CompletionVerifierTest {

    @Test
    fun dispatchedActionIsAcceptedEvenWithoutScreenTextDelta() {
        assertTrue(CompletionVerifier.canAcceptDone(AgentAction.Tap(2), ok = true, screenChanged = true))
        assertTrue(CompletionVerifier.canAcceptDone(AgentAction.Tap(2), ok = true, screenChanged = false))
        assertFalse(CompletionVerifier.canAcceptDone(AgentAction.Tap(2), ok = false, screenChanged = true))
        assertFalse(CompletionVerifier.canAcceptDone(AgentAction.Back, ok = false, screenChanged = false))
    }

    @Test
    fun idempotentAndExternalActionsAcceptNoDelta() {
        val actions = listOf(
            AgentAction.OpenApp("WhatsApp"),
            AgentAction.OpenUrl("https://example.com"),
            AgentAction.SmsSend("9876543210", "hi"),
            AgentAction.WaSend("Ratan", "hi"),
            AgentAction.Call("Ratan"),
            AgentAction.Scroll("down"),
            AgentAction.TypeAndSubmit(1, "hello"),
            AgentAction.Wait(500)
        )
        actions.forEach { action ->
            assertTrue(
                "expected no-delta success for ${action.describe()}",
                CompletionVerifier.canSucceedWithoutVisibleChange(action)
            )
            assertTrue(
                "expected done accepted for ${action.describe()}",
                CompletionVerifier.canAcceptDone(action, ok = true, screenChanged = false)
            )
        }
    }

    @Test
    fun waitCanCompleteWithoutScreenChange() {
        assertTrue(CompletionVerifier.canAcceptDone(AgentAction.Wait(500), ok = true, screenChanged = false))
        assertFalse(CompletionVerifier.canAcceptDone(AgentAction.Wait(500), ok = false, screenChanged = false))
    }

    @Test
    fun terminalMetaActionsAreNeverAcceptedAsDone() {
        assertFalse(CompletionVerifier.canAcceptDone(AgentAction.Done("ok"), ok = true, screenChanged = true))
        assertFalse(CompletionVerifier.canAcceptDone(AgentAction.Stop("no"), ok = true, screenChanged = true))
        assertFalse(CompletionVerifier.canAcceptDone(AgentAction.Ask("what?"), ok = true, screenChanged = true))
    }

    @Test
    fun rejectionNoteMentionsAction() {
        val note = CompletionVerifier.rejectionNote(AgentAction.Tap(4))
        assertTrue(note.contains("tap #4"))
        assertTrue(note.contains("no visible change"))
    }
}
