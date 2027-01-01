package com.anyaagent.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AimCoachTest {

    @Test
    fun tapKindsAreRecognised() {
        assertTrue(AimCoach.isTap(AgentAction.Tap(1)))
        assertTrue(AimCoach.isTap(AgentAction.TapAt(10, 20)))
        assertTrue(AimCoach.isTap(AgentAction.TapGrid("B2")))
        assertTrue(AimCoach.isTap(AgentAction.LongPress(1)))
        assertTrue(AimCoach.isTap(AgentAction.TapListItem(1)))
        assertFalse(AimCoach.isTap(AgentAction.Scroll("down")))
        assertFalse(AimCoach.isTap(AgentAction.Back))
        assertFalse(AimCoach.isTap(AgentAction.Done("ok")))
        assertFalse(AimCoach.isTap(AgentAction.OpenApp("Settings")))
    }

    @Test
    fun noHintBeforeTwoMisses() {
        assertNull(AimCoach.hint(AgentAction.TapGrid("A1"), 0))
        assertNull(AimCoach.hint(AgentAction.TapGrid("A1"), 1))
        assertNull(AimCoach.hint(AgentAction.Tap(2), 1))
    }

    @Test
    fun hintAppearsAtTwoMissesWithADistinctWayOut() {
        val grid = AimCoach.hint(AgentAction.TapGrid("C3"), 2)
        val id = AimCoach.hint(AgentAction.Tap(4), 2)
        assertNotNull(grid)
        assertNotNull(id)
        assertFalse(grid == id)
        assertTrue(grid!!.contains("label"))
        assertTrue(id!!.contains("label"))
        assertTrue(grid.length <= 220)
        assertTrue(id.length <= 220)
    }

    @Test
    fun coordinateTapsShareTheGridHint() {
        assertEquals(
            AimCoach.hint(AgentAction.TapGrid("A1"), 3),
            AimCoach.hint(AgentAction.TapAt(5, 5), 3)
        )
    }
}
