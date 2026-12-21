package com.turbospork.agent.data.security

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppBlocklistTest {

    @Test
    fun blocksUpiAndBankingByDefault() {
        assertNotNull(
            AppBlocklist.getBlockReason(
                packageName = "com.google.android.apps.nbu.paisa.user",
                windowClassName = null,
                windowTitle = null,
                strictPrivacyMode = true,
                allowMessages = false
            )
        )
        assertNotNull(
            AppBlocklist.getBlockReason(
                packageName = "com.phonepe.app",
                windowClassName = null,
                windowTitle = null,
                strictPrivacyMode = false,
                allowMessages = true
            )
        )
        assertNotNull(
            AppBlocklist.getBlockReason(
                packageName = "net.one97.paytm",
                windowClassName = null,
                windowTitle = null,
                strictPrivacyMode = true,
                allowMessages = false
            )
        )
    }

    @Test
    fun blocksChatsWhenStrictPrivacyOnAndAllowsWhenOptedIn() {
        val blocked = AppBlocklist.getBlockReason(
            packageName = "com.whatsapp",
            windowClassName = null,
            windowTitle = null,
            strictPrivacyMode = true,
            allowMessages = false
        )
        assertNotNull(blocked)

        val allowed = AppBlocklist.getBlockReason(
            packageName = "com.whatsapp",
            windowClassName = null,
            windowTitle = null,
            strictPrivacyMode = true,
            allowMessages = true
        )
        assertNull(allowed)
    }

    @Test
    fun blocksSystemSecurityScreensOnly() {
        assertNotNull(
            AppBlocklist.getBlockReason(
                packageName = "com.android.settings",
                windowClassName = "com.android.settings.biometrics.FingerprintSettings",
                windowTitle = "Security & privacy",
                strictPrivacyMode = true,
                allowMessages = false
            )
        )
        assertNull(
            AppBlocklist.getBlockReason(
                packageName = "com.android.settings",
                windowClassName = "com.android.settings.wifi.WifiSettings",
                windowTitle = "Wi-Fi",
                strictPrivacyMode = true,
                allowMessages = false
            )
        )
    }

    @Test
    fun detectsDestructiveKeywords() {
        assertTrue(AppBlocklist.findDestructiveKeyword("Pay ₹500 Now") != null)
        assertTrue(AppBlocklist.findDestructiveKeyword("Send Money") != null)
        assertTrue(AppBlocklist.findDestructiveKeyword("Delete Account") != null)
        assertTrue(AppBlocklist.findDestructiveKeyword("Uninstall app") != null)
        assertTrue(AppBlocklist.findDestructiveKeyword("Factory Reset") != null)
        assertNull(AppBlocklist.findDestructiveKeyword("Search videos"))
    }
}
