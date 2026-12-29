package com.anyaagent.app.agent

/**
 * Research on autonomous agents is consistent on one point: a model saying "done"
 * is not evidence that the goal was reached. Before accepting a model's `done` flag
 * we require an observable result — the action was dispatched AND the screen
 * changed, or the action was a wait that intentionally produces no new screen.
 */
object CompletionVerifier {

    fun canAcceptDone(action: AgentAction, ok: Boolean, screenChanged: Boolean): Boolean {
        if (!ok) return false
        return when (action) {
            is AgentAction.Wait -> true
            is AgentAction.Done, is AgentAction.Stop, is AgentAction.Ask -> false
            else -> screenChanged
        }
    }

    fun rejectionNote(action: AgentAction): String =
        "done claim rejected: \"${action.describe()}\" produced no visible change on the screen; " +
            "verify the result before replying done"
}
