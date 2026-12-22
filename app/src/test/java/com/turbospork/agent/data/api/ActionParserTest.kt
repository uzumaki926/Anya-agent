package com.turbospork.agent.data.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionParserTest {

    @Test
    fun parsesValidTapAndClampsCoordinates() {
        val raw = """{"thought":"Tap search","action":"TAP","x":9999,"y":-5}"""
        val res = ActionParser.parse(raw, screenWidth = 1080, screenHeight = 2400)
        assertTrue(res.isSuccess)
        val action = res.getOrThrow()
        assertEquals(AgentActionType.TAP, action.action)
        assertEquals(1080, action.x)
        assertEquals(0, action.y)
    }

    @Test
    fun parsesSubmitFlagForSmartTyping() {
        val raw = """{"thought":"Search songs","action":"TYPE","text":"Arijit Singh new songs","submit":true}"""
        val res = ActionParser.parse(raw, 1080, 2400)
        assertTrue(res.isSuccess)
        val action = res.getOrThrow()
        assertEquals(AgentActionType.TYPE, action.action)
        assertEquals("Arijit Singh new songs", action.text)
        assertEquals(true, action.submit)
    }

    @Test
    fun stripsThinkTagsAndMarkdownFences() {
        val raw = """
            <think>I should open YouTube now.</think>
            ```json
            {"thought":"Opening YouTube","action":"OPEN_APP","packageName":"com.google.android.youtube"}
            ```
        """.trimIndent()
        val res = ActionParser.parse(raw, 1080, 2400)
        assertTrue(res.isSuccess)
        assertEquals(AgentActionType.OPEN_APP, res.getOrThrow().action)
        assertEquals("com.google.android.youtube", res.getOrThrow().packageName)
    }

    @Test
    fun rejectsUnknownActionAndMissingCoords() {
        assertTrue(ActionParser.parse("""{"action":"SELF_DESTRUCT"}""", 1080, 2400).isFailure)
        assertTrue(ActionParser.parse("""{"action":"TAP","x":100}""", 1080, 2400).isFailure)
        assertTrue(ActionParser.parse("""{"action":"SWIPE","x":10,"y":20}""", 1080, 2400).isFailure)
    }

    @Test
    fun enforcesHttpsEndpointValidation() {
        assertTrue(LlmClient.validateHttpsBaseUrl("https://generativelanguage.googleapis.com") == null)
        assertTrue(LlmClient.validateHttpsBaseUrl("http://insecure.example.com") != null)
        assertTrue(LlmClient.validateHttpsBaseUrl("") != null)
    }

    @Test
    fun normalizesOpenAiUrls() {
        assertEquals(
            "https://api.groq.com/openai/v1/chat/completions",
            LlmClient.normalizeCompletionsUrl("https://api.groq.com/openai/v1/")
        )
        assertEquals(
            "https://openrouter.ai/api/v1/models",
            LlmClient.normalizeModelsUrl("https://openrouter.ai/api/v1/chat/completions")
        )
        assertEquals(
            "https://api.mistral.ai/v1/models",
            LlmClient.normalizeModelsUrl("https://api.mistral.ai/v1")
        )
    }

    @Test
    fun parsesWaitImeSearchAndCompoundStepsSequence() {
        val raw = """
            {
              "thought": "Open VidMate and wait",
              "subgoals": ["Open VidMate", "Search video", "Play first result"],
              "steps": [
                {"action": "OPEN_APP", "text": "VidMate"},
                {"action": "WAIT", "waitMs": 1800},
                {"action": "IME_SEARCH"}
              ]
            }
        """.trimIndent()
        val res = ActionParser.parse(raw, 1080, 2400)
        assertTrue(res.isSuccess)
        val first = res.getOrThrow()
        assertEquals(AgentActionType.OPEN_APP, first.action)
        assertEquals(3, first.subgoals.size)
        assertEquals(2, first.nextSteps.size)
        assertEquals(AgentActionType.WAIT, first.nextSteps[0].action)
        assertEquals(1800L, first.nextSteps[0].waitMs)
        assertEquals(AgentActionType.IME_SEARCH, first.nextSteps[1].action)
    }

    @Test
    fun parsesNodeActionsScrollAndOpenSettings() {
        val tapNode = ActionParser.parse("""{"thought":"Open search","action":"TAP_NODE","nodeIndex":12}""", 1080, 2400)
        assertTrue(tapNode.isSuccess)
        assertEquals(AgentActionType.TAP_NODE, tapNode.getOrThrow().action)
        assertEquals(12, tapNode.getOrThrow().nodeIndex)

        val longNode = ActionParser.parse("""{"thought":"Menu","action":"LONG_PRESS_NODE","idx":4}""", 1080, 2400)
        assertTrue(longNode.isSuccess)
        assertEquals(4, longNode.getOrThrow().nodeIndex)

        val scroll = ActionParser.parse("""{"thought":"More results","action":"SCROLL","direction":"down"}""", 1080, 2400)
        assertTrue(scroll.isSuccess)
        assertEquals(AgentActionType.SCROLL, scroll.getOrThrow().action)
        assertEquals("DOWN", scroll.getOrThrow().direction)

        val settings = ActionParser.parse("""{"thought":"Display","action":"OPEN_SETTINGS","text":"display"}""", 1080, 2400)
        assertTrue(settings.isSuccess)
        assertEquals(AgentActionType.OPEN_SETTINGS, settings.getOrThrow().action)
        assertEquals("display", settings.getOrThrow().text)

        assertTrue(ActionParser.parse("""{"action":"TAP_NODE"}""", 1080, 2400).isFailure)
    }
}
