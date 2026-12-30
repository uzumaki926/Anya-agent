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
    fun freshSelfContainedCommandSendsNoHistory() {
        // Token saver: a standalone command does not need the last turns.
        assertTrue(Conversation.turnsFor("torch on karo").isEmpty())
        assertTrue(Conversation.turnsFor("WhatsApp kholo").isEmpty())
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
