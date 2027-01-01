package com.anyaagent.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Model output is untrusted: parser must reject unsafe URLs and coordinate taps. */
class AgentActionSafetyTest {

    private fun action(json: String): AgentAction = ActionParser.parse(json).action

    @Test
    fun coordinateTapsAreRejected() {
        assertTrue(action("""{"say":"x","actions":[{"op":"tap_xy","x":10,"y":20}]}""") is AgentAction.Stop)
        assertTrue(action("""{"say":"x","actions":[{"op":"tap_at","x":10,"y":20}]}""") is AgentAction.Stop)
    }

    @Test
    fun unknownActionStopsInsteadOfGuessing() {
        val a = action("""{"say":"x","actions":[{"op":"teleport_home"}]}""")
        assertTrue(a is AgentAction.Stop)
        assertTrue((a as AgentAction.Stop).reason.contains("teleport_home"))
    }

    @Test
    fun unsafeUrlsAreRejected() {
        listOf(
            "javascript:alert(1)",
            "file:///sdcard/secret",
            "intent://scan/#Intent;scheme=zxing;end",
            "data:text/html,hi",
            "https://user:pass@example.com/",
            "https://example.com/\nsecond-line",
            "ftp://example.com/file",
            "https://",
            "https://localhost",
            // SSRF/private-address targets must be rejected by the parser too.
            "https://127.0.0.1/",
            "https://10.0.0.5/",
            "https://192.168.0.1/",
            "https://169.254.169.254/latest/meta-data/",
            "https://[::1]/",
            "https://2130706433/"
        ).forEach { url ->
            val a = action("""{"say":"x","actions":[{"op":"open_url","url":${org.json.JSONObject.quote(url)}}]}""")
            assertTrue("expected Stop for $url", a is AgentAction.Stop)
        }
    }

    @Test
    fun safeHttpUrlsParse() {
        assertEquals(
            AgentAction.OpenUrl("https://example.com/path?q=1"),
            action("""{"say":"x","actions":[{"op":"open_url","url":"https://example.com/path?q=1"}]}""")
        )
        assertEquals(
            AgentAction.OpenUrl("http://example.com"),
            action("""{"say":"x","actions":[{"op":"open_url","url":"http://example.com"}]}""")
        )
    }

    @Test
    fun planningIsCappedAtSixSteps() {
        val actions = (1..10).joinToString(",") { """{"op":"click","id":$it}""" }
        val step = ActionParser.parse("""{"say":"x","actions":[$actions]}""")
        assertEquals(AgentAction.Tap(1), step.action)
        assertEquals(5, step.next.size)
    }

    @Test
    fun missingRecipientOrTextStops() {
        listOf(
            """{"say":"x","actions":[{"op":"sms_send","to":"","text":"hi"}]}""",
            """{"say":"x","actions":[{"op":"sms_send","to":"Riya","text":""}]}""",
            """{"say":"x","actions":[{"op":"wa_send","to":"Riya","text":""}]}""",
            """{"say":"x","actions":[{"op":"wa_reply","to":"","text":"hi"}]}""",
            """{"say":"x","actions":[{"op":"call","to":""}]}""",
            """{"say":"x","actions":[{"op":"type","id":1,"text":""}]}""",
            """{"say":"x","actions":[{"op":"click"}]}""",
            """{"say":"x","actions":[{"op":"scroll","dir":"diagonal"}]}"""
        ).forEach { json ->
            assertTrue("expected Stop for $json", action(json) is AgentAction.Stop)
        }
    }

    @Test
    fun plainTextBecomesDone() {
        val step = ActionParser.parse("Ho gaya, WhatsApp khul gaya.")
        assertTrue(step.action is AgentAction.Done)
    }

    companion object {
        @JvmStatic
        fun runs() = Unit
    }
}
