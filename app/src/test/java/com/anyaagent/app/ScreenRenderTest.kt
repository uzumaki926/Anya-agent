package com.anyaagent.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.anyaagent.app.core.Prefs
import com.anyaagent.app.core.SecureStore
import com.anyaagent.app.llm.ModelRouter
import com.anyaagent.app.ui.ActivityScreen
import com.anyaagent.app.ui.HomeScreen
import com.anyaagent.app.ui.LiveCallScreen
import com.anyaagent.app.ui.OnboardingScreen
import com.anyaagent.app.ui.PermissionsScreen
import com.anyaagent.app.ui.PrivacyScreen
import com.anyaagent.app.ui.SettingsScreen
import com.anyaagent.app.ui.TasksScreen
import com.anyaagent.app.ui.theme.AnyaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Har screen compose hoti hai ya nahi — compose crash yahin pakda jaata hai. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScreenRenderTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun homeScreenRenders() {
        composeRule.setContent {
            AnyaTheme {
                HomeScreen(onSend = {}, onListen = {}, onConfirm = {}, onCancelPending = {})
            }
        }
        composeRule.onNodeWithText("Anya").assertExists()
    }

    @Test
    fun liveCallScreenRenders() {
        composeRule.setContent {
            AnyaTheme {
                LiveCallScreen(onEnd = {}, onMute = {})
            }
        }
        composeRule.onNodeWithText("Live call").assertExists()
        composeRule.onNodeWithText("End call").assertExists()
    }

    @Test
    fun settingsScreenRenders() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = Prefs(ctx)
        val secure = SecureStore(ctx)
        composeRule.setContent {
            AnyaTheme {
                SettingsScreen(prefs = prefs, secure = secure, router = ModelRouter(prefs, secure))
            }
        }
        composeRule.onNodeWithText("Settings").assertExists()
    }

    @Test
    fun permissionsScreenRenders() {
        composeRule.setContent { AnyaTheme { PermissionsScreen(onBack = {}) } }
        composeRule.onNodeWithText("Permissions").assertExists()
    }

    @Test
    fun privacyScreenRenders() {
        composeRule.setContent { AnyaTheme { PrivacyScreen(onBack = {}) } }
        composeRule.onNodeWithText("Privacy Policy").assertExists()
    }

    @Test
    fun onboardingScreenRenders() {
        composeRule.setContent {
            AnyaTheme {
                OnboardingScreen(
                    hasKey = false, accessibilityOn = false, overlayOn = false,
                    micOn = false, notifOn = false,
                    onOpenAccessibility = {}, onOpenOverlay = {}, onAskMic = {},
                    onAskNotif = {}, onOpenKeys = {}, onFinish = {}
                )
            }
        }
        composeRule.onNodeWithText("I am Anya").assertExists()
    }

    @Test
    fun tasksAndActivityRender() {
        composeRule.setContent { AnyaTheme { TasksScreen(0) } }
        composeRule.onNodeWithText("Tasks").assertExists()
    }

    @Test
    fun activityScreenRenders() {
        composeRule.setContent { AnyaTheme { ActivityScreen(0) } }
        composeRule.onNodeWithText("Activity").assertExists()
    }
}
