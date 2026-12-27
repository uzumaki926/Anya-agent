package com.anyaagent.app

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.anyaagent.app.core.Prefs
import com.anyaagent.app.core.SecureStore
import com.anyaagent.app.llm.ModelRouter
import com.anyaagent.app.ui.HomeScreen
import com.anyaagent.app.ui.SettingsScreen
import com.anyaagent.app.ui.theme.AnyaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Asli tap tests: button dabao, text type karo, dekho kya hota hai. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppFlowTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun typingAndSendCallsOnSend() {
        var sent: String? = null
        composeRule.setContent {
            AnyaTheme { HomeScreen(onSend = { sent = it }, onListen = {}, onConfirm = {}, onCancelPending = {}) }
        }
        composeRule.onNodeWithText("Ask Anya…").performTextInput("torch on karo")
        composeRule.onNodeWithContentDescription("Send").performClick()
        composeRule.waitForIdle()
        assertEquals("torch on karo", sent)
    }

    @Test
    fun emptySendDoesNothing() {
        var sent: String? = null
        composeRule.setContent {
            AnyaTheme { HomeScreen(onSend = { sent = it }, onListen = {}, onConfirm = {}, onCancelPending = {}) }
        }
        composeRule.onNodeWithContentDescription("Send").performClick()
        composeRule.waitForIdle()
        assertEquals(null, sent)
    }

    @Test
    fun micButtonCallsOnListen() {
        var listened = false
        composeRule.setContent {
            AnyaTheme { HomeScreen(onSend = {}, onListen = { listened = true }, onConfirm = {}, onCancelPending = {}) }
        }
        composeRule.onNodeWithContentDescription("Speak").performClick()
        composeRule.waitForIdle()
        assertEquals(true, listened)
    }

    @Test
    fun presetChipSendsItsCommand() {
        var sent: String? = null
        composeRule.setContent {
            AnyaTheme { HomeScreen(onSend = { sent = it }, onListen = {}, onConfirm = {}, onCancelPending = {}) }
        }
        composeRule.onNodeWithText("Torch").performClick()
        composeRule.waitForIdle()
        assertEquals("torch on karo", sent)
    }

    @Test
    fun settingsTabsSwitch() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = Prefs(ctx)
        val secure = SecureStore(ctx)
        composeRule.setContent {
            AnyaTheme { SettingsScreen(prefs = prefs, secure = secure, router = ModelRouter(prefs, secure)) }
        }
        composeRule.onNodeWithText("Voice").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Doctor").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("About and GitHub").performClick()
        composeRule.waitForIdle()
    }
}
