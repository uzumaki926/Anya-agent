package com.anyaagent.app.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConversationTest {

    @Before
    fun setUp() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        AppState.clearMessages()
        AppState.addUser("Riya ko message bhejo")
        AppState.addAnya("Bhej diya.")
    }

    @Test
    fun longSelfContainedCommandCarriesOnlyTheRecentFloor() {
        AppState.addUser("pehla message")
        AppState.addAnya("pehla jawab")
        AppState.addUser("doosra message")
        AppState.addAnya("doosra jawab")
        val all = Conversation.turns()
        assertTrue(all.size >= 4)

        // Token saver: a long, self-contained command carries only the last two turns.
        val long = "set an alarm for six in the morning tomorrow please"
        assertEquals(2, Conversation.turnsFor(long).size)

        // Short follow-ups still get the full window ("yeh kya hai", "kyun").
        assertEquals(all.size, Conversation.turnsFor("torch on karo").size)
        assertEquals(all.size, Conversation.turnsFor("yeh kya hai").size)
    }

    @Test
    fun backReferenceContinuationAndOneWordGetHistory() {
        assertEquals(2, Conversation.turnsFor("iska matlab kya hai").size)
        assertEquals(2, Conversation.turnsFor("usi number par bhejo").size)
        assertEquals(2, Conversation.turnsFor("aur volume badhao").size)
        assertEquals(2, Conversation.turnsFor("haan").size)
        assertFalse(Conversation.turnsFor("phir se bolo").isEmpty())
    }

    @Test
    fun olderTurnsAreStubbedWhileNewestStayFull() {
        AppState.clearMessages()
        val longOld = "purani baat " + "x".repeat(500)
        AppState.addUser(longOld)
        AppState.addAnya("theek hai")
        AppState.addUser("aur batao")
        AppState.addAnya("bas mast")
        AppState.addUser("current message")
        val turns = Conversation.turns()
        assertEquals(4, turns.size)
        assertEquals(Conversation.OLD_TURN_CHARS, turns[0].text.length)
        assertEquals("theek hai", turns[1].text)
        assertEquals("aur batao", turns[2].text)
        assertEquals("bas mast", turns[3].text)
    }

    @Test
    fun newestTwoKeepSixHundredAndOlderStubsAreOneLine() {
        AppState.clearMessages()
        val noisy = "pehli line\n  doosri\tline " + "z".repeat(700)
        repeat(4) {
            AppState.addUser("old user $it $noisy")
            AppState.addAnya("old anya $it $noisy")
        }
        AppState.addUser("newest user $noisy")
        AppState.addAnya("newest anya $noisy")

        val turns = Conversation.turns()
        assertEquals(Conversation.KEEP, turns.size)
        turns.takeLast(2).forEach {
            assertEquals(Conversation.MAX_TURN_CHARS, it.text.length)
        }
        turns.dropLast(2).forEach { turn ->
            assertTrue(turn.text.length <= Conversation.OLD_TURN_CHARS)
            assertFalse(turn.text.contains('\n'))
            assertFalse(turn.text.contains("  "))
        }
        assertTrue(turns.last().text.startsWith("newest anya"))
    }

    @Test
    fun questionsAboutEarlierTurnsGetHistory() {
        assertFalse(Conversation.turnsFor("maine kya kaha tha").isEmpty())
        assertFalse(Conversation.turnsFor("what did I say").isEmpty())
        assertFalse(Conversation.turnsFor("pichhli baat kya thi").isEmpty())
    }
}
