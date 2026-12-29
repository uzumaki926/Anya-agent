package com.anyaagent.app.core

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ListenTriggerTest {

    @Test
    fun bareExtraFromAnotherAppIsRejected() {
        val forged = Intent().putExtra(ListenTrigger.EXTRA_START_LISTENING, true)
        assertFalse(ListenTrigger.isValid(forged))
        assertFalse(ListenTrigger.isValid(null))
        assertFalse(ListenTrigger.isValid(Intent()))
    }

    @Test
    fun tileIntentWithProcessTokenIsAccepted() {
        val base = Intent().putExtra(ListenTrigger.EXTRA_START_LISTENING, true)
        assertTrue(ListenTrigger.isValid(ListenTrigger.attach(base)))
    }

    @Test
    fun wrongOrMissingTokenIsRejected() {
        val wrong = Intent()
            .putExtra(ListenTrigger.EXTRA_START_LISTENING, true)
            .putExtra(ListenTrigger.EXTRA_TOKEN, "0".repeat(ListenTrigger.token.length))
        assertFalse(ListenTrigger.isValid(wrong))

        val shortToken = Intent()
            .putExtra(ListenTrigger.EXTRA_START_LISTENING, true)
            .putExtra(ListenTrigger.EXTRA_TOKEN, "abc")
        assertFalse(ListenTrigger.isValid(shortToken))

        val tokenWithoutFlag = Intent().putExtra(ListenTrigger.EXTRA_TOKEN, ListenTrigger.token)
        assertFalse(ListenTrigger.isValid(tokenWithoutFlag))
    }
}
