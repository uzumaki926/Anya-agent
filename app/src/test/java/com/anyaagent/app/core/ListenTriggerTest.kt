package com.anyaagent.app.core

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ListenTriggerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("anya_listen_trigger", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun bareExtraFromAnotherAppIsRejected() {
        val forged = Intent().putExtra(ListenTrigger.EXTRA_START_LISTENING, true)
        assertFalse(ListenTrigger.isValid(context, forged))
        assertFalse(ListenTrigger.isValid(context, null))
        assertFalse(ListenTrigger.isValid(context, Intent()))
    }

    @Test
    fun tileIntentWithPersistedNonceIsAccepted() {
        val base = Intent().putExtra(ListenTrigger.EXTRA_START_LISTENING, true)
        assertTrue(ListenTrigger.isValid(context, ListenTrigger.attach(context, base)))
    }

    @Test
    fun nonceIsSingleUse() {
        val base = Intent().putExtra(ListenTrigger.EXTRA_START_LISTENING, true)
        val intent = ListenTrigger.attach(context, base)
        assertTrue(ListenTrigger.isValid(context, intent))
        assertFalse(ListenTrigger.isValid(context, intent))
    }

    @Test
    fun expiredNonceIsRejected() {
        val base = Intent().putExtra(ListenTrigger.EXTRA_START_LISTENING, true)
        val intent = ListenTrigger.attach(context, base)
        context.getSharedPreferences("anya_listen_trigger", Context.MODE_PRIVATE)
            .edit().putLong("expires_at", System.currentTimeMillis() - 1000).commit()
        assertFalse(ListenTrigger.isValid(context, intent))
    }

    @Test
    fun wrongOrMissingTokenIsRejected() {
        val base = Intent().putExtra(ListenTrigger.EXTRA_START_LISTENING, true)
        ListenTrigger.attach(context, Intent(base))

        val wrong = Intent()
            .putExtra(ListenTrigger.EXTRA_START_LISTENING, true)
            .putExtra(ListenTrigger.EXTRA_TOKEN, "0".repeat(48))
        assertFalse(ListenTrigger.isValid(context, wrong))

        val shortToken = Intent()
            .putExtra(ListenTrigger.EXTRA_START_LISTENING, true)
            .putExtra(ListenTrigger.EXTRA_TOKEN, "abc")
        assertFalse(ListenTrigger.isValid(context, shortToken))

        val tokenWithoutFlag = Intent().putExtra(
            ListenTrigger.EXTRA_TOKEN,
            context.getSharedPreferences("anya_listen_trigger", Context.MODE_PRIVATE)
                .getString("nonce", "")
        )
        assertFalse(ListenTrigger.isValid(context, tokenWithoutFlag))
    }
}
