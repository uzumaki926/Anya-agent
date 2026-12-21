package com.turbospork.agent.service.accessibility

import org.junit.Assert.assertEquals
import org.junit.Test

class TypingEngineTest {

    @Test
    fun distillsHinglishYouTubeSearchCommand() {
        assertEquals(
            "Arijit Singh ke naye gaane",
            TypingEngine.extractSmartQuery("YouTube par jaake Arijit Singh ke naye gaane search karo")
        )
    }

    @Test
    fun distillsGoogleAndAmazonCommands() {
        assertEquals(
            "aaj Lucknow ka mausam",
            TypingEngine.extractSmartQuery("Google par mere liye aaj Lucknow ka mausam dhoondh kar batao")
        )
        assertEquals(
            "black running shoes",
            TypingEngine.extractSmartQuery("Amazon par black running shoes dhoondho")
        )
        assertEquals(
            "Virat Kohli",
            TypingEngine.extractSmartQuery("Search box mein Virat Kohli likh do")
        )
    }

    @Test
    fun distillsDevanagariHindiSearchCommand() {
        assertEquals(
            "अरिजीत सिंह के नए गाने",
            TypingEngine.extractSmartQuery("यूट्यूब पर अरिजीत सिंह के नए गाने सर्च करो")
        )
        assertEquals(
            "लखनऊ का मौसम",
            TypingEngine.extractSmartQuery("गूगल पर लखनऊ का मौसम खोजो")
        )
    }

    @Test
    fun preservesCleanQueriesAndNormalMessages() {
        assertEquals("Virat Kohli biography", TypingEngine.extractSmartQuery("Virat Kohli biography"))
        assertEquals("Hello Rahul, kaise ho", TypingEngine.extractSmartQuery("Hello Rahul, kaise ho"))
    }
}
