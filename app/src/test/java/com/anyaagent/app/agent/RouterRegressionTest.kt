package com.anyaagent.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bug hunt me mile router bugs ke regression tests. */
class RouterRegressionTest {

    private fun local(text: String): Intent? {
        val route = CommandRouter.route(text) ?: return null
        return if (route.confidence >= CommandRouter.THRESHOLD) route.intent else null
    }

    @Test
    fun englishAndLateAlarmsParseTheTime() {
        assertEquals(Intent.SetAlarm(6, 0), local("set an alarm for 6 am"))
        assertEquals(Intent.SetAlarm(19, 0), local("set alarm for 7 pm"))
        assertEquals(Intent.SetAlarm(5, 0), local("wake me at 5 am"))
        assertEquals(Intent.SetAlarm(8, 0), local("alarm lagao 8 baje"))
        assertEquals(Intent.SetAlarm(6, 0), local("alarm 6 baje"))
        assertEquals(Intent.SetAlarm(6, 30), local("alarm 6:30 am"))
    }

    @Test
    fun gaanaBandKaroIsPause() {
        assertEquals(Intent.Media("pause"), local("gaana band karo"))
        assertEquals(Intent.Media("pause"), local("music band karo"))
        assertEquals(Intent.Media("play"), local("gaana chalu karo"))
    }

    @Test
    fun askQueryDropsCommandWords() {
        assertEquals(Intent.AskInfo("cricket score"), local("google karo cricket score"))
        assertEquals(Intent.AskInfo("cricket score"), local("cricket score search karo"))
    }

    @Test
    fun youtubeSearchDropsTheWordFor() {
        assertEquals(Intent.YouTubeSearch("lofi"), local("search youtube for lofi"))
    }

    @Test
    fun callKaroNameKoAlsoDials() {
        assertEquals(Intent.Dial("riya"), local("call karo riya ko"))
        assertEquals(Intent.Dial("satyam"), local("satyam ko call karo"))
    }

    @Test
    fun ordinalPointerIsNotASongSearch() {
        assertEquals(null, local("first video chalao"))
        assertEquals(null, local("pehla wala chalao"))
    }

    @Test
    fun screenshotIsLocal() {
        assertEquals(Intent.Screenshot, local("screenshot lo"))
        assertEquals(Intent.Screenshot, local("screenshot bhejo"))
        assertTrue(local("screenshot lo yaad rakhna kyunki bahut lamba sentence hai") !is Intent.Screenshot)
    }
}
