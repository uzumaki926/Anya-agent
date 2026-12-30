package com.anyaagent.app

import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.anyaagent.app.ui.OnboardingScreen
import com.anyaagent.app.ui.PrivacyScreen
import com.anyaagent.app.ui.theme.AnyaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OnboardingPrivacyTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun onboardingKeylessConsentStartsOffAndReportsToggle() {
        var consented = false
        var finished = false
        composeRule.setContent {
            AnyaTheme {
                OnboardingScreen(
                    hasKey = false, accessibilityOn = true, overlayOn = false,
                    micOn = false, notifOn = false,
                    onOpenAccessibility = {}, onOpenOverlay = {}, onAskMic = {},
                    onAskNotif = {}, onOpenKeys = {}, onFinish = { finished = true },
                    keylessConsent = false,
                    onKeylessConsent = { consented = it }
                )
            }
        }
        composeRule.onNodeWithContentDescription("Allow keyless trial (Kilo / GrexLabs)")
            .performScrollTo().assertIsOff().performClick()
        composeRule.waitForIdle()
        assertTrue(consented)
        composeRule.onNodeWithContentDescription("Allow keyless trial (Kilo / GrexLabs)").assertIsOn()
        composeRule.onNodeWithText("Get started").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(finished)
        composeRule.onNodeWithText("Default path: one free API key", substring = true).assertExists()
    }

    @Test
    fun onboardingRequiresScreenControlToFinish() {
        var finished = false
        composeRule.setContent {
            AnyaTheme {
                OnboardingScreen(
                    hasKey = false, accessibilityOn = false, overlayOn = false,
                    micOn = false, notifOn = false,
                    onOpenAccessibility = {}, onOpenOverlay = {}, onAskMic = {},
                    onAskNotif = {}, onOpenKeys = {}, onFinish = { finished = true }
                )
            }
        }
        composeRule.onNodeWithText("Turn on Screen Control first").assertExists()
        assertFalse(finished)
    }

    @Test
    fun privacyScreenStatesCallAndKeylessDefaults() {
        var accepted = false
        composeRule.setContent {
            AnyaTheme { PrivacyScreen(onBack = {}, consent = true, onAccept = { accepted = true }) }
        }
        composeRule.onNodeWithText("Privacy Policy").assertExists()
        composeRule.onNodeWithText("Calls and audio (off by default)").assertExists()
        composeRule.onNodeWithText("Keyless trial providers (off by default — explicit opt-in)").assertExists()
        composeRule.onNodeWithText("Continue").assertExists()
        composeRule.onNodeWithContentDescription("I have read the privacy policy and I agree")
            .performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Continue").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(accepted)
    }
}
