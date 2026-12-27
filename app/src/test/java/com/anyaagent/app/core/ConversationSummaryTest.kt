package com.anyaagent.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationSummaryTest {

    private fun user(t: String) = ChatMessage(fromUser = true, text = t)
    private fun anya(t: String) = ChatMessage(fromUser = false, text = t)

    @Test
    fun shortChatIsNotSplit() {
        val msgs = (1..ConversationSummary.MAX_VERBATIM).map { user("m$it") }
        val (old, keep) = ConversationSummary.split(msgs)
        assertTrue(old.isEmpty())
        assertEquals(msgs.size, keep.size)
    }

    @Test
    fun longChatKeepsNewestVerbatim() {
        val msgs = (1..ConversationSummary.MAX_VERBATIM + 1).map { user("m$it") }
        val (old, keep) = ConversationSummary.split(msgs)
        assertEquals(ConversationSummary.KEEP_VERBATIM, keep.size)
        assertEquals(msgs.size, old.size + keep.size)
        assertEquals("m${msgs.size}", keep.last().text)
    }

    @Test
    fun foldMarksSpeakerAndSquashesWhitespace() {
        val s = ConversationSummary.fold("", listOf(user("WhatsApp   kholo\nzara"), anya("Khol diya")))
        assertEquals("U: WhatsApp kholo zara\nA: Khol diya", s)
    }

    @Test
    fun foldSkipsErrorsAndBlanks() {
        val s = ConversationSummary.fold("", listOf(ChatMessage(false, "boom", error = true), user("  ")))
        assertEquals("", s)
    }

    @Test
    fun summaryIsCappedAndKeepsNewest() {
        var s = ""
        for (i in 1..400) s = ConversationSummary.fold(s, listOf(user("baat number $i ka lamba text")))
        assertTrue(s.length <= ConversationSummary.MAX_CHARS)
        assertTrue(s.contains("number 400 "))
        assertFalse(s.contains("number 1 "))
    }

    @Test
    fun contactDetailsAreMaskedBeforeStorage() {
        val s = ConversationSummary.fold("", listOf(user("mail karo abc.test@example.com pe")))
        assertFalse(s.contains("abc.test@example.com"))
    }

    @Test
    fun modelInputHasPreviousNoteAndNewLines() {
        val input = ConversationSummary.buildInput("U: naam Ravi hai", listOf(user("kal meeting hai"), anya("ok")))
        assertTrue(input.startsWith("PREVIOUS NOTE:\nU: naam Ravi hai"))
        assertTrue(input.contains("U: kal meeting hai\nA: ok"))
    }

    @Test
    fun emptyPreviousNoteIsMarkedNone() {
        val input = ConversationSummary.buildInput("", listOf(user("hi")))
        assertTrue(input.startsWith("PREVIOUS NOTE:\nnone"))
    }

    @Test
    fun cleanRejectsBlankAndTrims() {
        assertEquals(null, ConversationSummary.clean("   "))
        assertEquals("Ravi ko kal meeting hai", ConversationSummary.clean("  Ravi ko kal meeting hai \n"))
        assertTrue(ConversationSummary.clean("x".repeat(5000))!!.length <= ConversationSummary.MAX_CHARS)
    }

    @Test
    fun cleanMasksEmailFromModelOutput() {
        val out = ConversationSummary.clean("Mail abc.test@example.com pe bhejni hai")!!
        assertFalse(out.contains("abc.test@example.com"))
    }
}
