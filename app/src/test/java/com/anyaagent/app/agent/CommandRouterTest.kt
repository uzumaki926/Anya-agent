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
        assertNull(local("kya haal hai bhai"))
        assertNull(local("mujhe ek video chalao youtube par"))
    }

    @Test
    fun alarmWithoutTimeIsNotTrusted() {
        val route = CommandRouter.route("alarm lagao")
        assertTrue(route != null && route.confidence < CommandRouter.THRESHOLD)
    }
}

