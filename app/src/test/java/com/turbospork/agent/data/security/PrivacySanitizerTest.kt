package com.turbospork.agent.data.security

import org.junit.Assert.assertEquals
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

    @Test
    fun diffUiNodesReturnsUnchangedDeltaAndFullPayload() {
        fun node(idx: Int, text: String, top: Int) = PrivacySanitizer.SanitizedUiNode(
            index = idx,
            shortClass = "Button",
            text = text,
            desc = null,
            left = 10,
            top = top,
            width = 100,
            height = 48,
            clickable = true,
            editable = false,
            focused = false,
            wasRedacted = false
        )

        val base = listOf(
            node(0, "Home", 10),
            node(1, "Search", 80),
            node(2, "Library", 150),
            node(3, "Profile", 220)
        )

        // Identical screen -> zero redundant dump
        assertTrue(PrivacySanitizer.diffUiNodesJson(base, base) == "UI_UNCHANGED")

        // 1 of 4 changed (< 70%) -> compact delta
        val oneChanged = base.dropLast(1) + node(3, "Settings", 220)
        val delta = PrivacySanitizer.diffUiNodesJson(base, oneChanged)
        assertTrue(delta.startsWith("DIFF(-1):"))
        assertTrue(delta.contains("Settings"))
        assertFalse(delta.contains("Home"))

        // Majority changed -> full compact JSON
        val replaced = listOf(
            node(0, "A", 10),
            node(1, "B", 80),
            node(2, "C", 150),
            node(3, "D", 220)
        )
        val full = PrivacySanitizer.diffUiNodesJson(base, replaced)
        assertTrue(full.startsWith("["))
        assertTrue(full.contains("\"A\""))
    }

    @Test
    fun compactScreenLinesKeepViewIdHintAndTolerateSmallScroll() {
        val raw = listOf(
            PrivacySanitizer.RawUiNode(
                className = "android.widget.ImageButton",
                viewId = "com.nemo.vidmate:id/search_btn",
                text = null,
                contentDescription = "Search",
                hintText = null,
                isPassword = false,
                inputType = 0,
                isClickable = true,
                isEditable = false,
                isFocused = false,
                left = 900,
                top = 100,
                right = 996,
                bottom = 196
            ),
            PrivacySanitizer.RawUiNode(
                className = "android.widget.EditText",
                viewId = "com.nemo.vidmate:id/search_input",
                text = null,
                contentDescription = null,
                hintText = "Search videos",
                isPassword = false,
                inputType = 1,
                isClickable = true,
                isEditable = true,
                isFocused = true,
                left = 40,
                top = 100,
                right = 880,
                bottom = 196
            )
        )
        val (sanitized, _) = PrivacySanitizer.sanitizeNodes(raw)
        val lines = PrivacySanitizer.toCompactScreenLines(sanitized, includeBounds = false)
        assertTrue(lines.contains("0|ibtn|id:search_btn|d:\"Search\""))
        assertTrue(lines.contains("1|inp|id:search_input|h:\"Search videos\"|foc"))
        assertFalse(lines.contains("@"))

        // 20px vertical shift within same 80px row bucket -> UI_UNCHANGED!
        val shifted = sanitized.map { it.copy(top = it.top + 20) }
        assertTrue(PrivacySanitizer.diffUiNodesLines(sanitized, shifted) == "UI_UNCHANGED")

        // Unlabeled icon ratio detects custom icon-only bars
        val blankClickables = (0..3).map { idx ->
            PrivacySanitizer.SanitizedUiNode(
                index = idx,
                shortClass = "ImageView",
                viewId = null,
                text = null,
                desc = null,
                hint = null,
                left = idx * 100,
                top = 200,
                width = 80,
                height = 80,
                clickable = true,
                editable = false,
                focused = false,
                wasRedacted = false
            )
        }
        assertTrue(PrivacySanitizer.unlabeledClickableRatio(blankClickables) >= 0.99f)
    }

    @Test
    fun extractReadableScreenTextSkipsRedactedSecretsAndDeduplicates() {
        val nodes = listOf(
            PrivacySanitizer.SanitizedUiNode(0, "TextView", null, "Welcome Rahul", null, null, 0, 100, 400, 60, false, false, false, false),
            PrivacySanitizer.SanitizedUiNode(1, "TextView", null, "Welcome Rahul", null, null, 0, 160, 400, 60, false, false, false, false),
            PrivacySanitizer.SanitizedUiNode(2, "EditText", null, "[REDACTED_FIELD]", null, null, 0, 220, 400, 60, true, true, false, true),
            PrivacySanitizer.SanitizedUiNode(3, "TextView", null, "OTP [REDACTED_OTP]", null, null, 0, 280, 400, 60, false, false, false, true),
            PrivacySanitizer.SanitizedUiNode(4, "TextView", null, "Meeting at 5 PM", null, null, 0, 340, 400, 60, false, false, false, false)
        )
        val spoken = PrivacySanitizer.extractReadableScreenText(nodes)
        assertEquals("Welcome Rahul. Meeting at 5 PM", spoken)
        assertFalse(spoken.contains("REDACTED"))
    }
}
