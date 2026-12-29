package com.anyaagent.app.agent

/**
 * Research on autonomous agents is consistent on one point: a model saying "done"
 * is not evidence that the goal was reached. Before accepting a model's `done` flag
 * we require the action to have been dispatched. A visible screen-text delta is a
 * bonus, not a requirement: app launches, links, messages/calls, scroll boundaries,
 * already-on toggles and toast-only confirmations often leave the accessibility text
 * unchanged. Forcing a retry on those produced false rejections and wasted API calls.
 */
object CompletionVerifier {

    /**
     * Actions whose success is not reliably reflected in a screen-text delta. This
     * covers external effects (messages/calls/links), idempotent actions (already-open
     * app, scroll at boundary, already-on toggle) and text entry that the field may not
     * expose in its accessibility text.
     */
    fun canSucceedWithoutVisibleChange(action: AgentAction): Boolean = when (action) {
        is AgentAction.Done, is AgentAction.Stop, is AgentAction.Ask -> false
        else -> true
    }

    fun canAcceptDone(action: AgentAction, ok: Boolean, screenChanged: Boolean): Boolean {
        if (!ok) return false
        if (action.isTerminal()) return false
        if (canSucceedWithoutVisibleChange(action)) return true
        return screenChanged
    }

    fun rejectionNote(action: AgentAction): String =
        "done claim rejected: \"${action.describe()}\" produced no visible change on the screen; " +
            "verify the result before replying done"
}
