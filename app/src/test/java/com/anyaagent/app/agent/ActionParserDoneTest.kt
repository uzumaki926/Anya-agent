package com.anyaagent.app.agent

import org.junit.Assert.assertTrue
import org.junit.Test

class ActionParserDoneTest {

    @Test
    fun doneFlagAfterBatchEndsTheTask() {
        val step = ActionParser.parse(
            """{"say":"Ho gaya","done":true,"actions":[{"op":"click","id":3}]}"""
        )
        assertTrue(step.action !is AgentAction.Done)
        assertTrue(step.next.last() is AgentAction.Done)
    }

    @Test
    fun batchWithoutDoneFlagIsUntouched() {
        val step = ActionParser.parse(
            """{"say":"Khol rahi hoon","done":false,"actions":[{"op":"click","id":3}]}"""
        )
        assertTrue(step.next.none { it is AgentAction.Done })
    }
}
