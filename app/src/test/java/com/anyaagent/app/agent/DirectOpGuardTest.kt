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
    fun openUrlRequiresHostMatch() {
        val evil = DirectOp.OpenUrl("https://evil.example")
        assertNotNull(DirectOpGuard.violation("open WhatsApp", listOf(evil)))
        assertNull(DirectOpGuard.violation("open example.com", listOf(DirectOp.OpenUrl("https://www.example.com/x"))))
        assertNotNull(DirectOpGuard.violation("open example.com", listOf(evil)))
    }

    @Test
    fun trustedUserAuthoredSceneAllowsLinkButModelGoalDoesNot() {
        val link = DirectOp.OpenUrl("https://example.com/gn")
        assertNotNull(DirectOpGuard.violation("gn", listOf(link)))
        assertNull(
            DirectOpGuard.violation(
                "gn",
                listOf(link),
                trustedAuthority = listOf("Good night page", "open https://example.com/gn")
            )
        )
    }
}
