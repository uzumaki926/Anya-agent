package com.anyaagent.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactorTest {

    @Test
    fun masksPlainIndianMobile() {
        assertEquals("call •••• phone now", Redactor.mask("call 9876543210 now"))
    }

    @Test
    fun masksNumberWithCountryCode() {
        assertEquals("•••• phone", Redactor.mask("+919876543210"))
    }

    @Test
    fun masksNumberWrittenWithSpaces() {
        assertEquals("•••• phone", Redactor.mask("98765 43210"))
    }

    @Test
    fun masksNumberWithZeroPrefix() {
        assertEquals("•••• phone", Redactor.mask("09987654321"))
    }

    @Test
    fun leavesShortNumbersAloneWhenTheContextIsNotSecret() {
        assertEquals("Order 1234 shipped", Redactor.mask("Order 1234 shipped", "Order"))
    }

    @Test
    fun sensitiveDataDetectorKeepsOrdinaryChatOpen() {
        assertFalse(Redactor.containsSensitiveData("kal milte hain"))
        assertTrue(Redactor.containsSensitiveData("mera OTP 482913 hai"))
    }

    @Test
    fun masksOtpWhenTheContextSaysSecret() {
        assertEquals("OTP ••••", Redactor.mask("OTP 482913", "enter otp"))
    }

    @Test
    fun shoppingIsNotASecretWord() {
        assertFalse(Redactor.looksSecret("Shopping bag", ""))
        assertFalse(Redactor.looksSecret("Shipping to", ""))
        assertTrue(Redactor.looksSecret("Enter your UPI PIN", ""))
    }

    @Test
    fun masksEmailAndUpi() {
        assertEquals("•••• email", Redactor.mask("riya@example.com"))
        assertEquals("•••• upi", Redactor.mask("riya@okhdfc"))
    }
}
