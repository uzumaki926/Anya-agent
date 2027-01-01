package com.anyaagent.app.agent

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Direct OS actions run naturally; only unsafe links and sensitive outgoing text are blocked. */
class DirectOpGuardTest {

    @Test
    fun ordinarySendAndCallRunWithoutExtraAuthority() {
        val send = DirectOp.SendWhatsApp("Ratan", "hi")
        val sms = DirectOp.SendSms("9876543210", "hi")
        val call = DirectOp.CallContact("Ratan")

        assertNull(DirectOpGuard.violation("hello kaisi ho", listOf(send)))
        assertNull(DirectOpGuard.violation("hello kaisi ho", listOf(sms)))
        assertNull(DirectOpGuard.violation("hello kaisi ho", listOf(call)))
    }

    @Test
    fun sensitiveOutgoingTextIsBlocked() {
        val otp = DirectOp.SendWhatsApp("Ratan", "OTP 482913")
        val password = DirectOp.SendSms("9876543210", "password: hunter2hunter2")
        val msg = DirectOp.RunIntent(Intent.Message("Ratan", "CVV 123", whatsapp = false))

        assertNotNull(DirectOpGuard.violation("bhejo", listOf(otp)))
        assertNotNull(DirectOpGuard.violation("bhejo", listOf(password)))
        assertNotNull(DirectOpGuard.violation("bhejo", listOf(msg)))
        assertNull(DirectOpGuard.violation("bhejo", listOf(DirectOp.SendWhatsApp("Ratan", "main aa raha hoon"))))
    }

    @Test
    fun routedIntentsRunWithoutExtraAuthority() {
        val message = DirectOp.RunIntent(Intent.Message("Ratan", "hi", whatsapp = false))
        val dial = DirectOp.RunIntent(Intent.Dial("Ratan"))
        val share = DirectOp.RunIntent(Intent.ShareFile("photo", "latest"))

        assertNull(DirectOpGuard.violation("kya haal hai", listOf(message)))
        assertNull(DirectOpGuard.violation("kya haal hai", listOf(dial)))
        assertNull(DirectOpGuard.violation("kya haal hai", listOf(share)))
    }

    @Test
    fun unsafeOpenUrlIsRejected() {
        listOf(
            "javascript:alert(1)",
            "file:///sdcard/secret",
            "intent://scan/#Intent;scheme=zxing;end",
            "data:text/html,hi",
            "https://user:pass@example.com/"
        ).forEach { url ->
            assertNotNull("expected block for $url", DirectOpGuard.violation("open link", listOf(DirectOp.OpenUrl(url))))
        }
        assertNull(DirectOpGuard.violation("open https://example.com", listOf(DirectOp.OpenUrl("https://example.com"))))
    }

    @Test
    fun privateAndLoopbackUrlsAreRejectedEvenWithOpenLinkIntent() {
        listOf(
            "https://127.0.0.1/",
            "https://10.0.0.1/",
            "https://192.168.1.1/",
            "https://169.254.169.254/latest/meta-data/",
            "https://[::1]/",
            "https://2130706433/"
        ).forEach { url ->
            assertNotNull("expected private/unsafe block for $url",
                DirectOpGuard.violation("open link", listOf(DirectOp.OpenUrl(url))))
        }
    }

    @Test
    fun hostlessRequestAllowsAnyPublicHostButNamedHostPins() {
        val evil = DirectOp.OpenUrl("https://evil.example")
        // "open WhatsApp" names no host (an app name is not a domain), so authority allows.
        assertNull(DirectOpGuard.violation("open WhatsApp", listOf(evil)))
        // A host the user explicitly named still pins exact host + subdomains.
        assertNull(DirectOpGuard.violation("open example.com", listOf(DirectOp.OpenUrl("https://www.example.com/x"))))
        assertNull(DirectOpGuard.violation("open example.com", listOf(DirectOp.OpenUrl("https://sub.example.com/x"))))
        assertNotNull(DirectOpGuard.violation("open example.com", listOf(evil)))
        // Suffix/typosquat attacks do not match the dot boundary.
        assertNotNull(
            DirectOpGuard.violation(
                "open example.com",
                listOf(DirectOp.OpenUrl("https://evil-example.com/"))
            )
        )
    }

    @Test
    fun trustedUserAuthoredScenePinsHostAndCannotWidenToAnotherHost() {
        val link = DirectOp.OpenUrl("https://example.com/gn")
        // The current plan text "gn" names no host, so the public link is authority-allowed
        // on its own now; the trusted scene text still participates in union pinning.
        assertNull(DirectOpGuard.violation("gn", listOf(link)))
        assertNull(
            DirectOpGuard.violation(
                "gn",
                listOf(link),
                trustedAuthority = listOf("Good night page", "open https://example.com/gn")
            )
        )
        // A host named only in trusted text blocks a different host via the union.
        assertNotNull(
            DirectOpGuard.violation(
                "gn",
                listOf(DirectOp.OpenUrl("https://evil.example/")),
                trustedAuthority = listOf("open https://example.com/gn")
            )
        )
    }
}
