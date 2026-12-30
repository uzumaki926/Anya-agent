package com.anyaagent.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTurnRulesTest {

    @Test
    fun trailingConnectorIsIncomplete() {
        assertTrue(VoiceTurnRules.isIncomplete("Riya ko"))
        assertTrue(VoiceTurnRules.isIncomplete("Riya ko WhatsApp par"))
        assertTrue(VoiceTurnRules.isIncomplete("volume badhao aur"))
        assertFalse(VoiceTurnRules.isIncomplete("Riya ko message bhejo"))
        assertFalse(VoiceTurnRules.isIncomplete("torch on karo"))
        assertFalse(VoiceTurnRules.isIncomplete("WhatsApp kholo"))
    }

    @Test
    fun completeQuestionsEndingInCommonPrepositionsAreNotHeld() {
        assertFalse(VoiceTurnRules.isIncomplete("what is this for"))
        assertFalse(VoiceTurnRules.isIncomplete("what is 2 plus 2 equal to"))
        assertFalse(VoiceTurnRules.isIncomplete("open camera and"))
    }

    @Test
    fun continuationAndNewCommandAreDistinguished() {
        assertTrue(VoiceTurnRules.startsLikeContinuation("par 10 minute late likh do"))
        assertTrue(VoiceTurnRules.startsLikeContinuation("ko call karo"))
        assertFalse(VoiceTurnRules.startsLikeContinuation("10 minute late likh do"))
        assertTrue(VoiceTurnRules.startsLikeNewCommand("torch on karo"))
        assertTrue(VoiceTurnRules.startsLikeNewCommand("WhatsApp kholo"))
        assertFalse(VoiceTurnRules.startsLikeNewCommand("10 minute late likh do"))
    }

    @Test
    fun mergeAvoidsDuplicateWords() {
        assertEquals("Riya ko WhatsApp par message bhejo",
            VoiceTurnRules.merge("Riya ko WhatsApp par", "message bhejo"))
        assertEquals("WhatsApp kholo", VoiceTurnRules.merge("WhatsApp", "WhatsApp kholo"))
        assertEquals("WhatsApp kholo", VoiceTurnRules.merge("WhatsApp kholo", "kholo"))
    }

    @Test
    fun ownTtsEchoIsDetected() {
        assertTrue(VoiceTurnRules.looksLikeEcho("Riya is calling", "Riya is calling. Tap Answer or Decline."))
        assertTrue(VoiceTurnRules.looksLikeEcho("tap answer or decline", "Riya is calling. Tap Answer or Decline."))
        assertFalse(VoiceTurnRules.looksLikeEcho("answer", "Riya is calling. Tap Answer or Decline."))
        assertFalse(VoiceTurnRules.looksLikeEcho("torch on karo", "Riya is calling."))
    }

    @Test
    fun stopCommandsAreRecognised() {
        assertTrue(VoiceTurnRules.isStopCommand("ruko"))
        assertTrue(VoiceTurnRules.isStopCommand("stop please"))
        assertTrue(VoiceTurnRules.isStopCommand("cancel"))
        assertFalse(VoiceTurnRules.isStopCommand("torch on karo"))
    }
}
