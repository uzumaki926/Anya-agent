package com.anyaagent.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeReplayTest {

    @Test
    fun codesRoundTripThroughDecode() {
        assertEquals(AgentAction.Tap(3), RecipeReplay.decode(AgentAction.Tap(3).code()))
        assertEquals(AgentAction.TapGrid("B2"), RecipeReplay.decode(AgentAction.TapGrid("B2").code()))
        assertEquals(AgentAction.TapListItem(2), RecipeReplay.decode(AgentAction.TapListItem(2).code()))
        assertEquals(
            AgentAction.TypeText(4, "namaste: duniya"),
            RecipeReplay.decode(AgentAction.TypeText(4, "namaste: duniya").code())
        )
        assertEquals(
            AgentAction.TypeAndSubmit(1, "hello"),
            RecipeReplay.decode(AgentAction.TypeAndSubmit(1, "hello").code())
        )
        assertEquals(
            AgentAction.TypeAndSubmitLabel("Search", "hello"),
            RecipeReplay.decode(AgentAction.TypeAndSubmitLabel("Search", "hello").code())
        )
        assertEquals(AgentAction.Scroll("down"), RecipeReplay.decode(AgentAction.Scroll("down").code()))
        assertEquals(AgentAction.Swipe("up"), RecipeReplay.decode(AgentAction.Swipe("up").code()))
        assertEquals(AgentAction.Back, RecipeReplay.decode(AgentAction.Back.code()))
        assertEquals(AgentAction.Home, RecipeReplay.decode(AgentAction.Home.code()))
        assertEquals(AgentAction.Recents, RecipeReplay.decode(AgentAction.Recents.code()))
        assertEquals(AgentAction.Enter, RecipeReplay.decode(AgentAction.Enter.code()))
        assertEquals(AgentAction.Wait(800), RecipeReplay.decode(AgentAction.Wait(800).code()))
        assertEquals(AgentAction.OpenApp("WhatsApp"), RecipeReplay.decode(AgentAction.OpenApp("WhatsApp").code()))
    }

    @Test
    fun unknownOrUnsafeCodesAreRejected() {
        assertNull(RecipeReplay.decode(""))
        assertNull(RecipeReplay.decode("bogus"))
        assertNull(RecipeReplay.decode("click:notanumber"))
        assertNull(RecipeReplay.decode("click:-1"))
        assertNull(RecipeReplay.decode("item:0"))
        assertNull(RecipeReplay.decode("type:2"))
        assertNull(RecipeReplay.decode("wait:999999"))
        assertNull(RecipeReplay.decode("open_url:javascript:alert(1)"))
        assertNull(RecipeReplay.decode("open_url:file:///etc/passwd"))
        assertNotNull(RecipeReplay.decode("open_url:https://example.com/page"))
    }

    @Test
    fun screenSignatureIsStableAndScreenSpecific() {
        val a = RecipeReplay.screenSig("com.example.chat", "APP:Chat (com.example.chat)\n[0]>btn\"Send\"")
        val b = RecipeReplay.screenSig("com.example.chat", "APP:Chat (com.example.chat)\n[0]>btn\"Send\"")
        val c = RecipeReplay.screenSig("com.example.chat", "APP:Chat (com.example.chat)\n[0]>btn\"Call\"")
        val d = RecipeReplay.screenSig("com.example.other", "APP:Chat (com.example.chat)\n[0]>btn\"Send\"")
        assertEquals(a, b)
        assertFalse(a == c)
        assertFalse(a == d)
        assertTrue(a.startsWith("r1:"))
    }
}
