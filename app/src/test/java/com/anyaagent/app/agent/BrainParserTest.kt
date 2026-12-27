package com.anyaagent.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrainParserTest {

    @Test
    fun parsesChatModeWithMemoryFact() {
        val raw = """
            {
              "mode": "chat",
              "reply": "Haan Rohan, main sun rahi hoon. Kal 9 baje office ke liye ready rehna.",
              "remember": "Office starts at 9 am"
            }
        """.trimIndent()
        val d = BrainParser.parse(raw)
        assertEquals(BrainMode.CHAT, d.mode)
        assertTrue(d.reply.contains("Rohan"))
        assertEquals("Office starts at 9 am", d.remember)
        assertTrue(d.directActions.isEmpty())
    }

    @Test
    fun parsesDirectActionsFromFumbledCommand() {
        val raw = """
            {
              "mode": "direct",
              "reply": "Theek hai, Ratan ko WhatsApp bhej rahi hoon aur 8 baje ka alarm laga diya.",
              "remember": "",
              "direct_actions": [
                {"op": "wa_send", "to": "Ratan", "text": "main 10 min late hoon"},
                {"op": "set_alarm", "hour": 8, "minute": 0},
                {"op": "set_reminder", "text": "check oven", "time": "in 15 minutes"}
              ]
            }
        """.trimIndent()
        val d = BrainParser.parse(raw)
        assertEquals(BrainMode.DIRECT, d.mode)
        assertEquals(3, d.directActions.size)
        assertEquals(DirectOp.SendWhatsApp("Ratan", "main 10 min late hoon"), d.directActions[0])
        assertEquals(DirectOp.RunIntent(Intent.SetAlarm(8, 0)), d.directActions[1])
        assertEquals(DirectOp.SetReminderRaw("check oven", "in 15 minutes", "none"), d.directActions[2])
    }

    @Test
    fun parsesScreenModeWithCleanGoalAndSteps() {
        val raw = """
            {
              "mode": "screen",
              "reply": "YouTube par Arijit Singh ka gaana chala rahi hoon.",
              "goal": "YouTube par Arijit Singh ka naya gaana chalao",
              "steps": ["YouTube kholo", "Search dabao", "Arijit Singh search karo", "Pehla video play karo"]
            }
        """.trimIndent()
        val d = BrainParser.parse(raw)
        assertEquals(BrainMode.SCREEN, d.mode)
        assertEquals("YouTube par Arijit Singh ka naya gaana chalao", d.goal)
        assertEquals(4, d.steps.size)
    }

    @Test
    fun plainTextFallsBackToChatMode() {
        val d = BrainParser.parse("Main bilkul theek hoon, batao kya help chahiye?")
        assertEquals(BrainMode.CHAT, d.mode)
        assertTrue(d.reply.contains("theek hoon"))
    }
}
