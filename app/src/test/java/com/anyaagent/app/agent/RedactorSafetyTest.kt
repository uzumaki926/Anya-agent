package com.anyaagent.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactorSafetyTest {

    @Test
    fun blocksOnlyPaymentBankSecretAndSystemDialogPackages() {
        assertTrue(Redactor.isBlockedPackage("com.phonepe.app"))
        assertTrue(Redactor.isBlockedPackage("com.sbi.yono"))
        assertTrue(Redactor.isBlockedPackage("com.x8bit.bitwarden"))
        assertTrue(Redactor.isBlockedPackage("com.google.android.permissioncontroller"))
        assertTrue(Redactor.isBlockedPackage("com.android.systemui"))
        assertFalse(Redactor.isBlockedPackage("com.android.settings"))
        assertFalse(Redactor.isBlockedPackage("com.whatsapp"))
        assertFalse(Redactor.isBlockedPackage("com.google.android.youtube"))
    }

    @Test
    fun sensitiveOutgoingTextIsDetected() {
        assertTrue(Redactor.containsSensitiveData("aapka OTP 482913 hai"))
        assertTrue(Redactor.containsSensitiveData("password: hunter2hunter2"))
        assertTrue(Redactor.containsSensitiveData("card 4111 1111 1111 1111"))
        assertTrue(Redactor.containsSensitiveData("Aadhaar 1234 5678 9012"))
        assertFalse(Redactor.containsSensitiveData("main 10 minute late hoon"))
        assertFalse(Redactor.containsSensitiveData("Shopping bag ready hai"))
        assertFalse(Redactor.containsSensitiveData("PIN code 411001"))
    }

    @Test
    fun masksApiKeyShapesAndKeyFields() {
        assertEquals("•••• key", Redactor.mask("AIza" + "a".repeat(35)))
        assertEquals("•••• key", Redactor.mask("gsk_" + "b".repeat(30)))
        assertEquals("•••• key", Redactor.mask("api_key=abcdef1234567890"))
        assertEquals("•••• key", Redactor.mask("password: hunter2hunter2"))
        assertEquals("•••• key", Redactor.mask("Bearer abcdefghijklmnop1234"))
        assertEquals("•••• key", Redactor.mask("eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abcdefghij"))
    }

    @Test
    fun aadhaarOnlyMaskedWhenSecretContextPresent() {
        val aadhaar = "1234 5678 9012"
        assertEquals("id $aadhaar", Redactor.mask("id $aadhaar", "Order status"))
        assertEquals("id •••• id", Redactor.mask("id $aadhaar", "Your Aadhaar number"))
        assertEquals("•••• id", Redactor.mask(aadhaar, "Aadhaar"))
        assertEquals(aadhaar, Redactor.mask(aadhaar, "Order status"))
    }

    @Test
    fun otpMaskedWithHindiSecretContext() {
        assertEquals("ओटीपी ••••", Redactor.mask("ओटीपी 482913", "ओटीपी"))
        assertEquals("PIN ••••", Redactor.mask("PIN 482913", "enter pin"))
    }

    @Test
    fun secretPhrasesUseWordBoundaries() {
        assertTrue(Redactor.looksSecret("Enter CVV", ""))
        assertTrue(Redactor.looksSecret("आधार नंबर", ""))
        assertFalse(Redactor.looksSecret("Shopping bag", ""))
        assertFalse(Redactor.looksSecret("pineapple", ""))
        assertFalse(Redactor.looksSecret("spinner", ""))
    }

    @Test
    fun cardAndEmailAndUpiStillMasked() {
        assertEquals("•••• card", Redactor.mask("4111 1111 1111 1111"))
        assertEquals("•••• email", Redactor.mask("riya@example.com"))
        assertEquals("•••• upi", Redactor.mask("riya@okhdfc"))
    }
}
