package com.anyaagent.app.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A model's "done" is accepted only with an observable result. */
class CompletionVerifierTest {

    @Test
    fun doneRequiresDispatchedActionAndVisibleChange() {
        assertTrue(CompletionVerifier.canAcceptDone(AgentAction.Tap(2), ok = true, screenChanged = true))
        assertFalse(CompletionVerifier.canAcceptDone(AgentAction.Tap(2), ok = true, screenChanged = false))
        assertFalse(CompletionVerifier.canAcceptDone(AgentAction.Tap(2), ok = false, screenChanged = true))
        assertFalse(CompletionVerifier.canAcceptDone(AgentAction.Back, ok = false, screenChanged = false))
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
