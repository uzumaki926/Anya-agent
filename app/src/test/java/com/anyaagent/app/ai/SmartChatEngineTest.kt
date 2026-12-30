package com.anyaagent.app.ai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartChatEngineTest {

    @Test
    fun blankKeyReturnsSpokenErrorWithoutCallingNetwork() = runBlocking {
        val engine = SmartChatEngine("")
        val reply = engine.ask("hello")
        assertTrue(reply.contains("API key", ignoreCase = true))
    }
}
