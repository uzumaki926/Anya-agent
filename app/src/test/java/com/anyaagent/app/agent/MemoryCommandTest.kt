package com.anyaagent.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryCommandTest {

    @Test
    fun hinglishRememberIsRecognised() {
        val c = MemoryCommand.parse("yaad rakho ki mera naam Rohan hai")
        assertTrue(c is MemoryCommand.Command.Remember)
        assertEquals("mera naam Rohan hai", (c as MemoryCommand.Command.Remember).fact)

        val c2 = MemoryCommand.parse("Mujhe yaad rakho ki mujhe chai pasand hai")
        assertTrue(c2 is MemoryCommand.Command.Remember)
        assertEquals("mujhe chai pasand hai", (c2 as MemoryCommand.Command.Remember).fact)
    }

    @Test
    fun englishRememberIsRecognised() {
        val c = MemoryCommand.parse("Remember that my name is Rohan")
        assertTrue(c is MemoryCommand.Command.Remember)
        assertEquals("my name is Rohan", (c as MemoryCommand.Command.Remember).fact)
    }

    @Test
    fun recallAndForgetAreRecognised() {
        assertEquals(MemoryCommand.Command.Recall, MemoryCommand.parse("mujhe kya yaad hai?"))
        assertEquals(MemoryCommand.Command.Recall, MemoryCommand.parse("what do you remember"))
        assertEquals(MemoryCommand.Command.Forget, MemoryCommand.parse("sab bhool jao"))
        assertEquals(MemoryCommand.Command.Forget, MemoryCommand.parse("forget everything"))
        assertEquals(MemoryCommand.Command.Forget, MemoryCommand.parse("memory clear karo"))
    }

    @Test
    fun normalTasksAreNeverSwallowed() {
        assertNull(MemoryCommand.parse("whatsapp kholo"))
        assertNull(MemoryCommand.parse("mujhe yaad dilao 7 baje meeting hai"))
        assertNull(MemoryCommand.parse("remember to call mom at 7"))
        assertNull(MemoryCommand.parse(""))
        // "yaad dilao" is a reminder task, not a memory instruction.
        assertNull(MemoryCommand.parse("yaad dilao dawai leni hai"))
    }

    @Test
    fun mergeKeepsNewestFactsWithinBudget() {
        val merged = MemoryCommand.merge("mera naam Rohan hai", "mujhe chai pasand hai")
        assertEquals("mera naam Rohan hai; mujhe chai pasand hai", merged)
        // Duplicate facts are not stored twice.
        assertEquals(merged, MemoryCommand.merge(merged, "mujhe chai pasand hai"))
        // Over the budget, the oldest fact is dropped instead of the newest.
        val tight = MemoryCommand.merge("old fact one; old fact two", "new fact", limit = 30)
        assertTrue(tight.length <= 30)
        assertTrue(tight.endsWith("new fact"))
        assertTrue(!tight.contains("old fact one"))
    }

    @Test
    fun emptyFactIsRejected() {
        val c = MemoryCommand.parse("yaad rakho")
        assertNull(c)
    }
}
