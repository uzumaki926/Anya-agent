package com.anyaagent.app.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrefsTest {

    private lateinit var ctx: Context
    private lateinit var prefs: Prefs

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences("anya_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = Prefs(ctx)
    }

    @Test
    fun safeDefaultsAreOff() {
        assertFalse(prefs.privacyAccepted)
        assertFalse(prefs.onboardingDone)
        assertFalse(prefs.keylessConsent)
        assertFalse(prefs.enabled("kilo"))
        assertFalse(prefs.enabled("grexlabs"))
        assertFalse(prefs.callAssistantEnabled)
        assertFalse(prefs.callAudioTakeover)
        assertFalse(prefs.visionEnabled)
        assertFalse(prefs.confirmBeforeSend)
        assertTrue(prefs.speakReplies)
        assertTrue(prefs.overlayBubble)
        assertTrue(prefs.strictPrivacy)
        assertEquals("system", prefs.ttsProvider)
        assertEquals(Prefs.DEFAULT_MAX_STEPS, prefs.maxSteps)
        assertEquals(Prefs.DEFAULT_TOKEN_BUDGET, prefs.taskTokenBudget)
        assertEquals(Prefs.DEFAULT_TIME_LIMIT_SECONDS, prefs.taskTimeLimitSeconds)
    }

    @Test
    fun keyedProvidersDefaultOnButNeedTheirOwnKey() {
        listOf("gemini", "groq", "openrouter", "deepseek", "cloudflare").forEach {
            assertTrue(it, prefs.enabled(it))
        }
    }

    @Test
    fun consentEnablesKiloButNotGrexLabs() {
        prefs.keylessConsent = true
        assertTrue(prefs.enabled("kilo"))
        assertFalse(prefs.enabled("grexlabs"))

        prefs.setEnabled("grexlabs", true)
        assertTrue(prefs.enabled("grexlabs"))

        prefs.keylessConsent = false
        assertFalse(prefs.enabled("kilo"))
        assertFalse(prefs.enabled("grexlabs"))
    }

    @Test
    fun enablingAKeylessProviderIsItselfConsent() {
        prefs.setEnabled("grexlabs", true)
        assertTrue(prefs.keylessConsent)
        assertTrue(prefs.enabled("grexlabs"))
        assertTrue(prefs.enabled("kilo")) // consent enables Kilo by default
    }

    @Test
    fun legacyExplicitKeylessProviderBecomesConsentWithoutEnablingTheOther() {
        val raw = ctx.getSharedPreferences("anya_prefs", Context.MODE_PRIVATE)
        raw.edit().putBoolean("enabled_grexlabs", true).commit()
        val migrated = Prefs(ctx)
        assertTrue(migrated.keylessConsent)
        assertTrue(migrated.enabled("grexlabs"))
        assertFalse(migrated.enabled("kilo"))

        ctx.getSharedPreferences("anya_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        raw.edit().putBoolean("enabled_kilo", true).commit()
        val migratedKilo = Prefs(ctx)
        assertTrue(migratedKilo.keylessConsent)
        assertTrue(migratedKilo.enabled("kilo"))
        assertFalse(migratedKilo.enabled("grexlabs"))
    }

    @Test
    fun legacyOffKeylessSwitchesDoNotCreateConsent() {
        val raw = ctx.getSharedPreferences("anya_prefs", Context.MODE_PRIVATE)
        raw.edit().putBoolean("enabled_kilo", false).putBoolean("enabled_grexlabs", false).commit()
        val migrated = Prefs(ctx)
        assertFalse(migrated.keylessConsent)
        assertFalse(migrated.enabled("kilo"))
        assertFalse(migrated.enabled("grexlabs"))
    }

    @Test
    fun callFlagsStayOffUntilExplicitlySet() {
        prefs.callAssistantEnabled = true
        assertTrue(prefs.callAssistantEnabled)
        assertFalse(prefs.callAudioTakeover)
        prefs.callAudioTakeover = true
        assertTrue(prefs.callAudioTakeover)
    }

    @Test
    fun limitsAreClamped() {
        prefs.maxSteps = 1
        assertEquals(6, prefs.maxSteps)
        prefs.maxSteps = 999
        assertEquals(300, prefs.maxSteps)
        prefs.taskTokenBudget = -5
        assertEquals(0, prefs.taskTokenBudget)
        prefs.taskTokenBudget = 999_999
        assertEquals(500_000, prefs.taskTokenBudget)
        prefs.taskTimeLimitSeconds = -1
        assertEquals(0, prefs.taskTimeLimitSeconds)
        prefs.taskTimeLimitSeconds = 99999
        assertEquals(3600, prefs.taskTimeLimitSeconds)
    }

    @Test
    fun tokenLedgerIgnoresNonPositiveTokens() {
        prefs.addTokenUsage("gemini", "2026-12-28", 100)
        prefs.addTokenUsage("gemini", "2026-12-28", 0)
        prefs.addTokenUsage("gemini", "2026-12-28", -50)
        assertEquals(100, prefs.tokenCount("gemini", "2026-12-28"))
        assertEquals(0, prefs.tokenCount("groq", "2026-12-28"))
    }
}
