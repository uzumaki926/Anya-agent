package com.turbospork.agent.data.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacySanitizerTest {

    @Test
    fun masksIndianOtpEnglishAndHindi() {
        val en = PrivacySanitizer.sanitizeText("Your OTP is 482910. Do not share.")
        assertFalse(en.contains("482910"))
        assertTrue(en.contains("[REDACTED_OTP]"))

        val reverse = PrivacySanitizer.sanitizeText("739204 is your verification code for login.")
        assertFalse(reverse.contains("739204"))
        assertTrue(reverse.contains("[REDACTED_OTP]"))

        val hi = PrivacySanitizer.sanitizeText("आपका ओटीपी 561290 है।")
        assertFalse(hi.contains("561290"))
        assertTrue(hi.contains("[REDACTED_OTP]"))
    }

    @Test
    fun masksUpiIdsPanIfscAndAadhaar() {
        val sample = "Pay rahul.sharma@okaxis or 9876543210@ybl. PAN ABCDE1234F IFSC SBIN0001234 Aadhaar 2345 6789 0123"
        val out = PrivacySanitizer.sanitizeText(sample)
        assertFalse(out.contains("rahul.sharma@okaxis"))
        assertFalse(out.contains("9876543210@ybl"))
        assertFalse(out.contains("ABCDE1234F"))
        assertFalse(out.contains("SBIN0001234"))
        assertFalse(out.contains("2345 6789 0123"))
        assertTrue(out.contains("[REDACTED_UPI]"))
        assertTrue(out.contains("[REDACTED_PAN]"))
        assertTrue(out.contains("[REDACTED_IFSC]"))
        assertTrue(out.contains("[REDACTED_AADHAAR]"))
    }

    @Test
    fun masksPhoneNumbersBalancesAndApiKeys() {
        val sample = "Call +91 98765 43210. A/c XX1234 debited with Rs. 2,500.50 Avl Bal ₹14,200. Key AIzaSyD1234567890abcdefghij"
        val out = PrivacySanitizer.sanitizeText(sample)
        assertFalse(out.contains("98765"))
        assertFalse(out.contains("2,500.50"))
        assertFalse(out.contains("14,200"))
        assertFalse(out.contains("AIzaSyD1234567890abcdefghij"))
        assertTrue(out.contains("[REDACTED_PHONE]"))
        assertTrue(out.contains("[REDACTED_ACCOUNT]"))
        assertTrue(out.contains("[REDACTED_SECRET]"))
    }

    @Test
    fun masksValidLuhnCardAndCvv() {
        val out = PrivacySanitizer.sanitizeText("Card 4532 0151 1283 0366 CVV 742")
        assertFalse(out.contains("4532"))
        assertFalse(out.contains("742"))
        assertTrue(out.contains("[REDACTED_CARD]"))
        assertTrue(out.contains("[REDACTED_PIN]"))
    }

    @Test
    fun redactsPasswordNodeAndTracksBounds() {
        val nodes = listOf(
            PrivacySanitizer.RawUiNode(
                className = "android.widget.EditText",
                viewId = "com.example:id/et_password",
                text = "SuperSecret123",
                contentDescription = null,
                hintText = "Enter password",
                isPassword = true,
                inputType = 129,
                isClickable = true,
                isEditable = true,
                isFocused = true,
                left = 40,
                top = 200,
                right = 680,
                bottom = 300
            )
        )
        val (sanitized, bounds) = PrivacySanitizer.sanitizeNodes(nodes)
        assertTrue(sanitized.first().text == "[REDACTED_FIELD]")
        assertTrue(sanitized.first().wasRedacted)
        assertTrue(bounds.size == 1)
    }

    @Test
    fun compactJsonEscapesSpecialChars() {
        val nodes = listOf(
            PrivacySanitizer.SanitizedUiNode(
                index = 0,
                shortClass = "Button",
                text = "Say \"Hi\"\nNext",
                desc = null,
                left = 10,
                top = 20,
                width = 100,
                height = 48,
                clickable = true,
                editable = false,
                focused = false,
                wasRedacted = false
            )
        )
        val json = PrivacySanitizer.toCompactJson(nodes)
        assertTrue(json.contains("""Say \"Hi\"\nNext"""))
    }
}
