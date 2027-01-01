package com.anyaagent.app.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A model's "done" is accepted when the action dispatched; external/idempotent actions need no delta. */
class CompletionVerifierTest {

    @Test
    fun screenMutatingActionsRequireADelta() {
        // A tap that changes the screen is fine...
        assertTrue(CompletionVerifier.canAcceptDone(AgentAction.Tap(2), ok = true, screenChanged = true))
        // ...but a no-op tap must NOT be accepted as success (this used to reset failures).
        assertFalse(CompletionVerifier.canAcceptDone(AgentAction.Tap(2), ok = true, screenChanged = false))
        assertFalse(CompletionVerifier.canAcceptDone(AgentAction.Tap(2), ok = false, screenChanged = true))
        assertFalse(CompletionVerifier.canAcceptDone(AgentAction.Back, ok = false, screenChanged = false))
        // Typing into a field is screen-mutating too.
        assertFalse(
            CompletionVerifier.canSucceedWithoutVisibleChange(AgentAction.TypeAndSubmit(1, "hello"))
        )
        // Other targeted screen mutations also require a delta.
        assertFalse(CompletionVerifier.canSucceedWithoutVisibleChange(AgentAction.TapLabel("Delete")))
        assertFalse(CompletionVerifier.canSucceedWithoutVisibleChange(AgentAction.TapGrid("A1")))
        assertFalse(CompletionVerifier.canSucceedWithoutVisibleChange(AgentAction.TapListItem(2)))
        assertFalse(CompletionVerifier.canSucceedWithoutVisibleChange(AgentAction.LongPress(1)))
        assertFalse(CompletionVerifier.canSucceedWithoutVisibleChange(AgentAction.TypeText(1, "hi")))
        assertFalse(CompletionVerifier.canSucceedWithoutVisibleChange(AgentAction.TypeLabel("Label", "hi")))
        assertFalse(
            CompletionVerifier.canSucceedWithoutVisibleChange(AgentAction.TypeAndSubmitLabel("Label", "hi"))
        )
        assertFalse(CompletionVerifier.canSucceedWithoutVisibleChange(AgentAction.Enter))
        assertFalse(CompletionVerifier.canSucceedWithoutVisibleChange(AgentAction.Back))
    }

    @Test
    fun externalAndIdempotentActionsAcceptNoDelta() {
        val actions = listOf(
            AgentAction.OpenApp("WhatsApp"),
            AgentAction.OpenUrl("https://example.com"),
            AgentAction.SmsSend("9876543210", "hi"),
            AgentAction.WaSend("Ratan", "hi"),
            AgentAction.Call("Ratan"),
            AgentAction.WebSearch("kya hua"),
            AgentAction.SmsRead("Ratan"),
            AgentAction.WaRead("Ratan"),
            AgentAction.Scroll("down"),
            AgentAction.Swipe("left"),
            AgentAction.Wait(500),
            AgentAction.WaitForText("done"),
            AgentAction.ScrollToText("done", 3),
            AgentAction.GetContext,
            AgentAction.LookAtScreen,
            AgentAction.ReadScreen,
            AgentAction.Home,
            AgentAction.Recents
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
        assertFalse(CompletionVerifier.canAcceptDone(AgentAction.Invalid("x"), ok = true, screenChanged = true))
    }

    @Test
    fun rejectionNoteMentionsAction() {
        val note = CompletionVerifier.rejectionNote(AgentAction.Tap(4))
        assertTrue(note.contains("tap #4"))
        assertTrue(note.contains("no visible change"))
    }
}
