package com.anyaagent.app.agent

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Direct OS actions from the Brain are gated by the user's own words, not the model. */
class DirectOpGuardTest {

    @Test
    fun sendAndCallRequireUserRequest() {
        val send = DirectOp.SendWhatsApp("Ratan", "hi")
        val sms = DirectOp.SendSms("9876543210", "hi")
        val call = DirectOp.CallContact("Ratan")

        assertNotNull(DirectOpGuard.violation("hello kaisi ho", listOf(send)))
        assertNotNull(DirectOpGuard.violation("hello kaisi ho", listOf(sms)))
        assertNotNull(DirectOpGuard.violation("hello kaisi ho", listOf(call)))

        assertNull(DirectOpGuard.violation("Ratan ko message bhejo hi", listOf(send)))
        assertNull(DirectOpGuard.violation("9876543210 ko sms bhejo", listOf(sms)))
        assertNull(DirectOpGuard.violation("Ratan ko call karo", listOf(call)))
    }

    @Test
    fun routedIntentsAreGatedToo() {
        val message = DirectOp.RunIntent(Intent.Message("Ratan", "hi", whatsapp = false))
        val dial = DirectOp.RunIntent(Intent.Dial("Ratan"))
        val share = DirectOp.RunIntent(Intent.ShareFile("photo", "latest"))

        assertNotNull(DirectOpGuard.violation("kya haal hai", listOf(message)))
        assertNotNull(DirectOpGuard.violation("kya haal hai", listOf(dial)))
        assertNotNull(DirectOpGuard.violation("kya haal hai", listOf(share)))

        assertNull(DirectOpGuard.violation("Ratan ko message bhejo", listOf(message)))
        assertNull(DirectOpGuard.violation("Ratan ko phone karo", listOf(dial)))
        assertNull(DirectOpGuard.violation("latest photo share karo", listOf(share)))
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
    fun trustedUserAuthoredSceneAuthorizesButModelGoalDoesNot() {
        val send = DirectOp.SendWhatsApp("Ratan", "Good night")
        assertNotNull(DirectOpGuard.violation("gn", listOf(send)))
        assertNull(
            DirectOpGuard.violation(
                "gn",
                listOf(send),
                trustedAuthority = listOf("Good night message", "Ratan ko message bhejo")
            )
        )
    }
}
