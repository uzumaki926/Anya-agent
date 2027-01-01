package com.anyaagent.app.agent

/**
 * Research on autonomous agents is consistent on one point: a model saying "done"
 * is not evidence that the goal was reached. Before accepting a model's `done` flag
 * we require the action to have been dispatched. A visible screen-text delta is a
 * bonus, not a requirement, for actions whose effect is external or not reflected in
 * the accessibility tree (messages/calls/links, idempotent toggles, scroll boundaries,
 * waits). Targeted screen mutations (tap/type/back/enter) DO require a delta, otherwise
 * a no-op tap used to reset the failure counter and the loop spun until the step cap,
 * burning one model request per round.
 */
object CompletionVerifier {

    /**
     * Actions whose success is not reliably visible as a screen-text delta. This is an
     * explicit allow-list on purpose: the old `else -> true` also covered typing and
     * taps, which silently disabled failure escalation.
     */
    fun canSucceedWithoutVisibleChange(action: AgentAction): Boolean = when (action) {
        is AgentAction.Done, is AgentAction.Stop, is AgentAction.Ask, is AgentAction.Invalid -> false

        // External effects: the result lives outside the screen text tree.
        is AgentAction.OpenApp,
        is AgentAction.OpenUrl,
        is AgentAction.WaSend,
        is AgentAction.SmsSend,
        is AgentAction.WaReply,
        is AgentAction.Call,
        is AgentAction.WebSearch,
        is AgentAction.SmsRead,
        is AgentAction.WaRead -> true

        // Idempotent / bounded / read-only navigation.
        is AgentAction.Wait,
        is AgentAction.WaitForText,
        is AgentAction.ScrollToText,
        is AgentAction.Scroll,
        is AgentAction.Swipe,
        AgentAction.ReadScreen,
        AgentAction.LookAtScreen,
        AgentAction.GetContext,
        AgentAction.Home,
        AgentAction.Recents -> true

        // Screen-mutating targeted actions and system navigation should change the tree.
        is AgentAction.Tap,
        is AgentAction.TapAt,
        is AgentAction.TapGrid,
        is AgentAction.TapListItem,
        is AgentAction.LongPress,
        is AgentAction.TapLabel,
        is AgentAction.TypeText,
        is AgentAction.TypeAndSubmit,
        is AgentAction.TypeLabel,
        is AgentAction.TypeAndSubmitLabel,
        AgentAction.Back,
        AgentAction.Enter -> false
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
