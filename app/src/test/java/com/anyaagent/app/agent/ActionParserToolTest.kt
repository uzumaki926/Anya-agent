package com.anyaagent.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tool names the model is told about (same names Rox uses) must parse to an action. */
class ActionParserToolTest {

    private fun action(json: String): AgentAction = ActionParser.parse(json).action

    @Test
    fun roxStyleToolNamesParse() {
        assertEquals(AgentAction.ReadScreen, action("""{"say":"x","actions":[{"op":"read_screen"}]}"""))
        assertEquals(AgentAction.LookAtScreen, action("""{"say":"x","actions":[{"op":"look_at_screen"}]}"""))
        assertEquals(AgentAction.GetContext, action("""{"say":"x","actions":[{"op":"getrox"}]}"""))
        assertEquals(AgentAction.Tap(3), action("""{"say":"x","actions":[{"op":"taptool","id":3}]}"""))
        assertEquals(
            AgentAction.TypeText(2, "hi"),
            action("""{"say":"x","actions":[{"op":"typetexttool","id":2,"text":"hi"}]}""")
        )
        assertEquals(AgentAction.Scroll("up"), action("""{"say":"x","actions":[{"op":"scrolltool","dir":"up"}]}"""))
        assertEquals(AgentAction.Swipe("left"), action("""{"say":"x","actions":[{"op":"swipetool","direction":"left"}]}"""))
    }

    @Test
    fun oldNamesStillWork() {
        assertEquals(AgentAction.Tap(1), action("""{"say":"x","actions":[{"op":"click","id":1}]}"""))
        assertEquals(
            AgentAction.TypeText(1, "a"),
            action("""{"say":"x","actions":[{"op":"type","id":1,"text":"a"}]}""")
        )
        assertTrue(ActionParser.parse("""{"say":"ho gaya","actions":[{"op":"done","text":"ho gaya"}]}""").action is AgentAction.Done)
    }

    @Test
    fun gridSubmitListAndDoneFlagParse() {
        assertEquals(AgentAction.TapGrid("B3"), action("""{"say":"x","actions":[{"op":"tap_grid","cell":"B3"}]}"""))
        assertEquals(
            AgentAction.TypeAndSubmit(4, "lofi"),
            action("""{"say":"x","actions":[{"op":"type_and_submit","id":4,"text":"lofi"}]}""")
        )
        assertEquals(
            AgentAction.TapListItem(2, "video"),
            action("""{"say":"x","actions":[{"op":"tap_list_item","index":2,"kind":"video"}]}""")
        )
        val step = ActionParser.parse("""{"say":"done!","done":true,"actions":[{"op":"click","id":3},{"op":"enter"}]}""")
        assertTrue(step.done)
        assertEquals(AgentAction.Tap(3), step.action)
        assertEquals(listOf(AgentAction.Enter), step.next)
    }
}
