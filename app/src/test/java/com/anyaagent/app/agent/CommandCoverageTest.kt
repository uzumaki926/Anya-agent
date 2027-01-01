package com.anyaagent.app.agent

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Naye routeon ki coverage: har route ko saaf hukm (verb + cheez) chahiye.
 * Jo sawal ya gol baat in patterns me nahi phansti, wo yahan null / AskInfo
 * reh jaati hai taaki wo LLM ke paas jaaye.
 */
class CommandCoverageTest {

    @Before
    fun setUp() {
        com.anyaagent.app.core.LastResult.clear()
    }

    @After
    fun tearDown() {
        com.anyaagent.app.core.LastResult.clear()
    }

    private fun local(text: String): Intent? {
        val route = CommandRouter.route(text) ?: return null
        return if (route.confidence >= CommandRouter.THRESHOLD) route.intent else null
    }

    @Test
    fun alarmWithDevanagariNumberWords() {
        assertEquals(Intent.SetAlarm(7, 0), local("सुबह सात बजे अलार्म लगाओ"))
        assertEquals(Intent.SetAlarm(7, 30), local("अलार्म लगाओ सात बजकर 30"))
        assertEquals(Intent.SetAlarm(7, 0), local("अलार्म लगाओ ७ बजे"))
    }

    @Test
    fun timerInHoursAndDevanagari() {
        assertEquals(Intent.SetTimer(7200), local("2 ghante ka timer lagao"))
        assertEquals(Intent.SetTimer(3600), local("ek ghante ka timer set karo"))
        assertEquals(Intent.SetTimer(420), local("सात मिनट का टाइमर लगाओ"))
        assertEquals(Intent.SetTimer(7200), local("दो घंटे का टाइमर लगाओ"))
        assertEquals(Intent.SetTimer(300), local("५ मिनट का टाइमर लगाओ"))
    }

    @Test
    fun reminderDevanagariTriggerAndList() {
        val rem = local("मुझे कल 9 बजे याद दिलाना कि दवाई लेनी है")
        assertTrue(rem is Intent.SetReminder)
        assertTrue((rem as Intent.SetReminder).text.contains("दवाई"))

        val remWords = local("मुझे कल नौ बजे याद दिलाना कि पानी पीना है")
        assertTrue(remWords is Intent.SetReminder)
        assertTrue((remWords as Intent.SetReminder).text.contains("पानी"))

        assertEquals(Intent.ListReminders, local("मेरे रिमाइंडर बताओ"))
    }

    @Test
    fun volumeFullAndMuteStaysWithModel() {
        assertEquals(Intent.Volume(true), local("volume full karo"))
        assertEquals(Intent.Volume(true), local("आवाज़ पूरी बढ़ाओ"))
        // Mute karne ka koi op nahi hai (Volume(false) sirf ek step kam karta hai),
        // isliye "volume mute karo" model ko hi jaayega.
        assertNull(local("volume mute karo"))
    }

    @Test
    fun mediaLagaoAndNamedSongLagao() {
        assertEquals(Intent.Media("play"), local("gaana lagao"))
        assertEquals(Intent.Media("next"), local("agla song chalao"))
        assertEquals(Intent.YouTubeSearch("arijit singh"), local("arijit singh wala gaana lagao"))
        // Bina gaana/song shabd ke "lagao" play nahi banta.
        assertNull(local("naukri lagao"))
    }

    @Test
    fun webSearchDevanagariVerb() {
        assertEquals(Intent.WebSearch("क्रिकेट स्कोर"), local("क्रिकेट स्कोर खोजो"))
        // Phone dhoondna web search nahi hota — ye baat model ko jaayegi.
        assertNull(local("मेरा फोन खोजो"))
    }

    @Test
    fun dialDevanagariAndEkCall() {
        assertEquals(Intent.Dial("मम्मी"), local("मम्मी को कॉल करो"))
        assertEquals(Intent.Dial("मम्मी"), local("कॉल करो मम्मी को"))
        assertEquals(Intent.Dial("mummy"), local("mummy ko ek call lagao"))
    }

    @Test
    fun messageDevanagariAndVerbFirstSms() {
        assertEquals(
            Intent.Message("मम्मी", "मैं आ रहा हूँ", whatsapp = true),
            local("मम्मी को व्हाट्सएप पर संदेश भेजो कि मैं आ रहा हूँ")
        )
        assertEquals(
            Intent.Message("mummy", "hello", whatsapp = false),
            local("sms bhejo mummy ko ki hello")
        )
    }

    @Test
    fun wifiBluetoothDevanagariToggles() {
        assertEquals(Intent.Wifi(true), local("वाईफाई चालू करो"))
        assertEquals(Intent.Bluetooth(false), local("ब्लूटूथ बंद करो"))
        assertEquals(Intent.Bluetooth(true), local("bt on karo"))
    }

    @Test
    fun connectDeviceWithSeJodoAndDeviceOnly() {
        assertEquals(
            Intent.ConnectDevice("bluetooth", "headphone"),
            local("headphone bluetooth se jodo")
        )
        assertEquals(
            Intent.ConnectDevice("bluetooth", "headphone"),
            local("headphone connect karo")
        )
        assertEquals(
            Intent.ConnectDevice("bluetooth", "हेडफोन"),
            local("मेरे हेडफोन को जोड़ो")
        )
        // Sirf zikr, hukm nahi — connect route nahi banega.
        assertNull(local("headphone kaisa hai"))
    }

    @Test
    fun settingsDisplayAndStorageByOpenVerb() {
        assertEquals(Intent.OpenSettings("display"), local("डिस्प्ले सेटिंग खोलो"))
        assertEquals(Intent.OpenSettings("display"), local("brightness kholo"))
        assertEquals(Intent.OpenSettings("storage"), local("storage kholo"))
        // Brightness badhane ka koi op nahi hai; "badhao" hukm settings nahi kholega.
        assertNull(local("brightness badhao"))
    }

    @Test
    fun navigateVerbFirstAndDevanagari() {
        assertEquals(Intent.Navigate("station"), local("navigate karo station"))
        assertEquals(Intent.Navigate("station"), local("station tak le jao"))
        assertEquals(Intent.Navigate("station"), local("maps par station dikhao"))
        assertEquals(Intent.Navigate("स्टेशन"), local("स्टेशन का रास्ता बताओ"))
    }

    @Test
    fun cameraDevanagariVerbAndSpellingVariants() {
        assertEquals(Intent.Camera, local("फोटो खींचो"))
        assertEquals(Intent.Camera, local("photo kheecho"))
        assertEquals(Intent.Camera, local("camera on karo"))
        // Sawal me photo ka zikr camera nahi kholega.
        assertNull(local("ye photo kaisi hai"))
    }

    @Test
    fun screenshotLongImperativeButNotQuestion() {
        assertEquals(Intent.Screenshot, local("zara screen ka screenshot kheech do"))
        assertTrue(local("screenshot kaise lete hain batao") !is Intent.Screenshot)
    }

    @Test
    fun timeQuestionVariants() {
        assertEquals(Intent.Time, local("what is the time"))
        assertEquals(Intent.Time, local("time kya hai"))
        assertEquals(Intent.Battery, local("charge kitna hai"))
        // "time management" sawal hai, ghadi ka waqt nahi.
        assertTrue(local("time management kya hai") !is Intent.Time)
    }
}
