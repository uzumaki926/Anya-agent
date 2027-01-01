package com.anyaagent.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandRouterTest {

    private fun local(text: String): Intent? {
        val route = CommandRouter.route(text) ?: return null
        return if (route.confidence >= CommandRouter.THRESHOLD) route.intent else null
    }

    @Test
    fun alarmWithTimeIsLocal() {
        assertEquals(Intent.SetAlarm(7, 0), local("7 baje ka alarm lagao"))
        assertEquals(Intent.SetAlarm(6, 30), local("alarm set karo 6:30 am"))
    }

    @Test
    fun timerIsLocal() {
        assertEquals(Intent.SetTimer(300), local("5 minute ka timer lagao"))
    }

    @Test
    fun volumeIsLocal() {
        assertEquals(Intent.Volume(true), local("volume badhao"))
        assertEquals(Intent.Volume(false), local("awaaz kam karo"))
    }

    @Test
    fun smallQueriesAreLocal() {
        assertEquals(Intent.Time, local("kya time hua"))
        assertEquals(Intent.Battery, local("battery kitni hai"))
        assertEquals(Intent.Torch, local("torch on karo"))
        assertEquals(Intent.Scroll("down"), local("neeche scroll karo"))
    }

    @Test
    fun appOpenIsLocal() {
        assertEquals(Intent.OpenApp("vidmate"), local("vidmate kholo"))
        assertEquals(Intent.OpenApp("whatsapp"), local("whatsapp khol do"))
        assertEquals(Intent.OpenApp("instagram"), local("instagram open karo"))
    }

    @Test
    fun shortMediaCommandsAreLocal() {
        assertEquals(Intent.Media("play"), local("gaana chalao"))
        assertEquals(Intent.Media("next"), local("agla gaana"))
    }

    @Test
    fun navIsLocal() {
        assertEquals(Intent.Home, local("home"))
        assertEquals(Intent.Back, local("wapas"))
    }

    @Test
    fun openEndedRequestGoesToTheModel() {
        // Small talk is answered by the chat path, not by the screen agent.
        assertEquals(Intent.Chat("kya haal hai bhai"), local("kya haal hai bhai"))
        assertNull(local("mujhe ek video chalao youtube par"))
    }

    @Test
    fun alarmWithoutTimeIsNotTrusted() {
        val route = CommandRouter.route("alarm lagao")
        assertTrue(route != null && route.confidence < CommandRouter.THRESHOLD)
    }

    @Test
    fun greetingDoesNotSwallowACommand() {
        // "hi" inside a real command must not turn it into small talk.
        assertTrue(!CommandRouter.isChitChat("hi, open whatsapp"))
        assertEquals(Intent.OpenApp("whatsapp"), local("hi, open whatsapp"))
    }

    @Test
    fun devanagariCommandsAreLocalToo() {
        assertEquals(Intent.Time, local("कितने बजे हैं"))
        assertEquals(Intent.Torch, local("टॉर्च जलाओ"))
        assertEquals(Intent.Battery, local("बैटरी कितनी है"))
        assertEquals(Intent.OpenApp("व्हाट्सएप"), local("व्हाट्सएप खोलो"))
    }

    @Test
    fun compoundCommandIsSplitIntoParts() {
        assertEquals(
            listOf("torch on karo", "7 baje ka alarm lagao"),
            CommandRouter.splitCompound("torch on karo aur 7 baje ka alarm lagao")
        )
        assertEquals(
            listOf("open whatsapp"),
            CommandRouter.splitCompound("open whatsapp")
        )
    }

    @Test
    fun twoLetterGreetingIsChatNotATask() {
        // "hi" used to fall through the length guard and start the screen agent.
        assertEquals(Intent.Chat("hi"), local("hi"))
        assertEquals(Intent.Chat("namaste"), local("namaste"))
    }

    @Test
    fun playSongWorksWithTheVerbFirst() {
        // "play parvati song" — the verb first form was missing, so the request went to
        // the slow model loop instead of the one-step YouTube search.
        assertEquals(Intent.YouTubeSearch("parvati"), local("play parvati song"))
        assertEquals(Intent.YouTubeSearch("parvati"), local("parvati song play karo"))
        assertEquals(Intent.YouTubeSearch("kesariya"), local("bajao kesariya"))
    }

    @Test
    fun followUpTapsTheRightResultRow() {
        // "pehla wala lagao" / "iske neeche wala" point at the result list already on screen.
        com.anyaagent.app.core.LastResult.clear()
        assertNull(local("pehla wala video lagao"))   // no list on screen yet

        com.anyaagent.app.core.LastResult.markList("chalrey chalrey")
        assertEquals(Intent.TapResult(0), local("pehla wala video lagao"))
        assertEquals(Intent.TapResult(1), local("doosra video lagao"))
        assertEquals(Intent.TapResult(0), local("iske neeche wala video lagao"))
        com.anyaagent.app.core.LastResult.tapped(0)
        assertEquals(Intent.TapResult(1), local("iske neeche wala video lagao"))
        com.anyaagent.app.core.LastResult.clear()
    }

    @Test
    fun shortGreetingAloneIsChitChat() {
        assertTrue(CommandRouter.isChitChat("hi"))
        assertTrue(CommandRouter.isChitChat("hello"))
        assertTrue(!CommandRouter.isChitChat("which app is this"))
    }

    @Test
    fun compoundSplitterRequiresRoutablePartsAndKeepsMixedChat() {
        // "aur" joining a noun phrase is not two commands.
        assertEquals(listOf("SMS aur WhatsApp"), CommandRouter.splitCompound("SMS aur WhatsApp"))

        // Mixed chat + command stays whole, so the command part is never dropped.
        val mixed = "kaise ho, mummy ko call karo"
        assertEquals(listOf(mixed), CommandRouter.splitCompound(mixed))
        // The command still routes, and the greeting is not part of the contact name.
        assertEquals(Intent.Dial("mummy"), local(mixed))
        assertEquals(Intent.Dial("mummy"), local("hi, mummy ko call karo"))
    }

    @Test
    fun remindersAndContactMessagesRouteCleanly() {
        val rem = local("remind me in 10 minutes to take medicine")
        assertTrue(rem is Intent.SetReminder)
        assertEquals(Intent.ListReminders, local("show my reminders"))

        val msg = local("ratan ko whatsapp par message bhejo ki main 10 min late hoon")
        assertEquals(Intent.Message("ratan", "main 10 min late hoon", whatsapp = true), msg)

        // Do not split "call X aur bolo ki Y" into separate commands.
        assertEquals(
            listOf("satyam ko call karo aur bolo ki main aa raha hoon"),
            CommandRouter.splitCompound("satyam ko call karo aur bolo ki main aa raha hoon")
        )
    }
}
