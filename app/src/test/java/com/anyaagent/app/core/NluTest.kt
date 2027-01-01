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
    fun hinglishCommandFollowUpsAreBackReferences() {
        assertTrue(Nlu.refersBack("unko bhej do"))
        assertTrue(Nlu.refersBack("inko call karo"))
        assertTrue(Nlu.refersBack("woh number par bhejo"))
        assertTrue(Nlu.refersBack("uska number lagao"))
        assertTrue(Nlu.isContinuation("achha aur batao"))
        assertTrue(Nlu.isContinuation("ab kya karna hai"))
    }

    @Test
    fun allNewHinglishBackReferencesAndContinuationOpeners() {
        val refs = listOf(
            "unko bhej do", "unhe batao", "unse poocho",
            "inko call karo", "inhe message karo", "inse baat karo",
            "woh number dial karo", "uska number par bhejo",
            "usi wale par tap karo", "wahi wala lagao",
            "upar wale option pe jao", "neeche wale ko kholo",
            "us wale se karo", "is wale par tap karo"
        )
        refs.forEach { assertTrue(it, Nlu.refersBack(it)) }
        assertFalse(Nlu.refersBack("torch on karo"))

        val openers = listOf(
            "aur volume badhao", "ab kya karna hai", "phir se bolo",
            "uske baad kya hua", "achha aur batao", "theek hai batao",
            "tha kya hua"
        )
        openers.forEach { assertTrue(it, Nlu.isContinuation(it)) }
        assertFalse(Nlu.isContinuation("torch on karo"))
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

    @Test
    fun negationIsNotInvertedBySelfCorrection() {
        // A lone "nahi" between ordinary words is a prohibition, not a correction.
        val negation = Nlu.cleanSpokenFumbles("message nahi bhejo")
        assertFalse(negation == "bhejo" || negation.endsWith(" bhejo"))
        assertTrue(negation.contains("nahi"))
        assertTrue(negation.contains("bhejo"))

        // "aaj nahi karna" keeps its negation intact.
        val anotherNegation = Nlu.cleanSpokenFumbles("aaj nahi karna")
        assertTrue(anotherNegation.contains("nahi"))

        // Numeric/time slips still correct: "7 nahi 8 baje" -> "8 baje".
        val timeFix = Nlu.cleanSpokenFumbles("7 nahi 8 baje")
        assertTrue(timeFix.contains("8 baje"))
        assertFalse(timeFix.contains(" 7 "))

        // Connector form still works: "Riya ko nahi Ratan ko call karo" -> "Ratan ko call karo".
        val connector = Nlu.cleanSpokenFumbles("Riya ko nahi Ratan ko call karo")
        assertEquals("Ratan ko call karo", connector)

        // Explicit correction cues work on ordinary words: "nahi nahi 8 baje" -> "8 baje".
        val cue = Nlu.cleanSpokenFumbles("nahi nahi 8 baje")
        assertTrue(cue.contains("8 baje"))
        assertFalse(cue.startsWith("7"))
    }
}
