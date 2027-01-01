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
    fun questionsAboutEarlierTurnsGetHistory() {
        assertFalse(Conversation.turnsFor("maine kya kaha tha").isEmpty())
        assertFalse(Conversation.turnsFor("what did I say").isEmpty())
        assertFalse(Conversation.turnsFor("pichhli baat kya thi").isEmpty())
    }
}
