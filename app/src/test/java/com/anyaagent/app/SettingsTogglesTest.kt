package com.anyaagent.app

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.test.core.app.ApplicationProvider
import com.anyaagent.app.core.AutoReply
import com.anyaagent.app.core.Prefs
import com.anyaagent.app.core.SecureStore
import com.anyaagent.app.llm.ModelRouter
import com.anyaagent.app.ui.SettingsScreen
import com.anyaagent.app.ui.theme.AnyaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Taps every section and every switch in Settings and checks the stored value. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsTogglesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var ctx: Context
    private lateinit var prefs: Prefs

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences("anya_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("anya_autoreply", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = Prefs(ctx)
    }

    private fun showSettings() {
        val secure = SecureStore(ctx)
        composeRule.setContent {
            AnyaTheme {
                SettingsScreen(prefs = prefs, secure = secure, router = ModelRouter(prefs, secure))
            }
        }
    }

    private fun openSection(label: String) {
        composeRule.onNodeWithText(label).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun modelsKeylessConsentAndProviderSwitch() {
        showSettings()
        composeRule.onNodeWithContentDescription("Allow keyless free-model trial (Kilo / GrexLabs)")
            .performScrollTo().assertIsOff()
        composeRule.onNodeWithContentDescription("Kilo AI Gateway (keyless trial)")
            .performScrollTo().assertIsOff()
        composeRule.onNodeWithContentDescription("GrexLabs (India, keyless trial)")
            .performScrollTo().assertIsOff()
        composeRule.onNodeWithContentDescription("Google Gemini")
            .performScrollTo().assertIsOn()

        composeRule.onNodeWithContentDescription("Allow keyless free-model trial (Kilo / GrexLabs)")
            .performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(prefs.keylessConsent)
        assertTrue(prefs.enabled("kilo"))
        assertFalse(prefs.enabled("grexlabs"))

        composeRule.onNodeWithContentDescription("Allow keyless free-model trial (Kilo / GrexLabs)")
            .performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(prefs.keylessConsent)
        assertFalse(prefs.enabled("kilo"))
        assertFalse(prefs.enabled("grexlabs"))

        // Flipping one keyless provider on is itself explicit consent.
        composeRule.onNodeWithContentDescription("GrexLabs (India, keyless trial)")
            .performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(prefs.keylessConsent)
        assertTrue(prefs.enabled("grexlabs"))
        assertTrue(prefs.enabled("kilo"))
    }

    @Test
    fun callAssistantGatesAudioTakeover() {
        showSettings()
        openSection("Call assistant")
        composeRule.onNodeWithContentDescription("Call assistant").assertIsOff()
        composeRule.onNodeWithContentDescription("Call audio takeover (speaker + mic)")
            .assertIsOff().assertIsNotEnabled()

        composeRule.onNodeWithContentDescription("Call assistant").performClick()
        composeRule.waitForIdle()
        assertTrue(prefs.callAssistantEnabled)
        assertFalse(prefs.callAudioTakeover)
        composeRule.onNodeWithContentDescription("Call audio takeover (speaker + mic)")
            .assertIsEnabled().assertIsOff()

        composeRule.onNodeWithContentDescription("Call audio takeover (speaker + mic)").performClick()
        composeRule.waitForIdle()
        assertTrue(prefs.callAudioTakeover)
        composeRule.onNodeWithContentDescription("Call audio takeover (speaker + mic)").assertIsOn()

        // Turning Call assistant off also turns the dependent takeover off.
        composeRule.onNodeWithContentDescription("Call assistant").performClick()
        composeRule.waitForIdle()
        assertFalse(prefs.callAssistantEnabled)
        assertFalse(prefs.callAudioTakeover)
        composeRule.onNodeWithContentDescription("Call audio takeover (speaker + mic)")
            .assertIsOff().assertIsNotEnabled()
    }

    @Test
    fun behaviourTogglesPersist() {
        showSettings()
        openSection("Behaviour")
        composeRule.onNodeWithContentDescription("Send a screenshot too").performScrollTo().assertIsOff()
        composeRule.onNodeWithContentDescription("Send a screenshot too").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(prefs.visionEnabled)

        composeRule.onNodeWithContentDescription("Ask me when Anya is unsure").performScrollTo().assertIsOff()
        composeRule.onNodeWithContentDescription("Ask me when Anya is unsure").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(prefs.confirmBeforeSend)

        composeRule.onNodeWithContentDescription("Speak replies aloud").performScrollTo().assertIsOn()
        composeRule.onNodeWithContentDescription("Speak replies aloud").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(prefs.speakReplies)

        composeRule.onNodeWithContentDescription("Floating Anya").performScrollTo().assertIsOn()
        composeRule.onNodeWithContentDescription("Floating Anya").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(prefs.overlayBubble)

        composeRule.onNodeWithContentDescription("Block screenshots on secret screens").performScrollTo().assertIsOn()
        composeRule.onNodeWithContentDescription("Block screenshots on secret screens").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(prefs.strictPrivacy)
    }

    @Test
    fun voiceSearchSessionAutoReplyAndAboutSectionsOpen() {
        showSettings()

        openSection("Voice")
        composeRule.onNodeWithText("VoiceRSS (free 350/day)", substring = true).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("voicerss", prefs.ttsProvider)
        composeRule.onNodeWithText("Phone voice", substring = true).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("system", prefs.ttsProvider)

        openSection("Auto reply")
        composeRule.onNodeWithContentDescription("Auto reply when I am busy").performScrollTo().assertIsOff()
        composeRule.onNodeWithContentDescription("Auto reply when I am busy").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(AutoReply.isEnabled(ctx))

        composeRule.onAllNodes(hasSetTextAction())[0].performTextInput("Riya")
        composeRule.onNodeWithText("Add contact").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(AutoReply.contacts(ctx).contains("Riya"))
        composeRule.onNodeWithText("Remove").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(AutoReply.contacts(ctx).contains("Riya"))

        openSection("Search (Tavily)")
        composeRule.onNodeWithText("Save Tavily key").assertExists()

        openSection("Permissions")
        composeRule.onNodeWithText("Open permissions (accessibility, notification access, autostart)").assertExists()
        composeRule.onNodeWithText("Privacy policy and permissions").assertExists()

        openSection("Doctor")
        composeRule.onNodeWithText("A model provider is available (enabled with key, or keyless trial allowed)")
            .performScrollTo().assertExists()

        openSection("About and GitHub")
        composeRule.onNodeWithText("AnyaAgent ${BuildConfig.VERSION_NAME}").assertExists()
        composeRule.onNodeWithText("Open on GitHub").assertExists()
    }
}
