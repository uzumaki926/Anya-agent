package com.anyaagent.app.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CallActionsTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun ordinarySpeechDoesNotMatchCallCommands() {
        listOf("wait", "nahi, baad me", "hello", "calligraphy", "what is the answer", "").forEach {
            assertNull("unexpected match for '$it'", CallActions.handle(ctx, it))
        }
    }

    @Test
    fun exactPhrasesWithFillersMatchButReportNoRingingCall() {
        assertEquals("No call is ringing to answer.", CallActions.handle(ctx, "Hey Anya, answer please"))
        assertEquals("No call is ringing to answer.", CallActions.handle(ctx, "uthao isko"))
        assertEquals("No call is ringing right now.", CallActions.handle(ctx, "anya reject call"))
        assertEquals("No call is ringing right now.", CallActions.handle(ctx, "nahi"))
        assertEquals("No call is ringing right now.", CallActions.handle(ctx, "kaat do please"))
    }
}
