package com.anyaagent.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NluTest {

    @Test
    fun fillersAndPunctuationAreRemoved() {
        assertEquals("whatsapp kholo", Nlu.normalize("Please, WhatsApp kholo!"))
        assertEquals("7 baje ka alarm lagao", Nlu.normalize("zara 7 baje ka alarm lagao"))
    }

    @Test
    fun commonSpellingsAreRewritten() {
        // "khol do" / "kar do" style spellings reach the router in the shape it knows.
        assertEquals("whatsapp kholo", Nlu.normalize("whatsapp khol do"))
        assertEquals("torch chalu karo", Nlu.normalize("torch chalu karo"))
    }

    @Test
    fun backReferenceIsDetected() {
        assertTrue(Nlu.refersBack("iska matlab kya hai"))
        assertTrue(Nlu.refersBack("wahi wala lagao"))
        assertTrue(Nlu.refersBack("phir se bolo"))
        assertTrue(Nlu.refersBack("usi number par bhejo"))
        assertTrue(Nlu.refersBack("wo wala kholo"))
        assertFalse(Nlu.refersBack("torch on karo"))
    }

    @Test
    fun commonAsrSplitsAreRewritten() {
        assertEquals("whatsapp kholo", Nlu.normalize("what's app kholo"))
        assertEquals("youtube chalao", Nlu.normalize("you tube chalao"))
        assertEquals("wifi chalu karo", Nlu.normalize("wi fi chalu karo"))
    }

    @Test
    fun continuationIsDetected() {
        assertTrue(Nlu.isContinuation("aur volume badhao"))
        assertTrue(Nlu.isContinuation("also play the next one"))
        assertFalse(Nlu.isContinuation("torch on karo"))
    }

    @Test
    fun fumblesAndSelfCorrectionsAreCleaned() {
        val cleaned = Nlu.cleanSpokenFumbles("uhh matlab satyam ko nahi ratan ko call call karo")
        assertEquals("ratan ko call karo", cleaned)

        val timeFix = Nlu.cleanSpokenFumbles("umm 7 nahi 8 baje ka alarm lagao")
        assertEquals("8 baje ka alarm lagao", timeFix)
    }
}
