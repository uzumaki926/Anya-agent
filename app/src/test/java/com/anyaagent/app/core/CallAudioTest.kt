package com.anyaagent.app.core

import android.content.Context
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
class CallAudioTest {

    private lateinit var ctx: Context
    private lateinit var prefs: Prefs

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences("anya_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = Prefs(ctx)
        CallAudio.off(ctx)
    }

    @Test
    fun doesNothingUnlessBothSwitchesAreOn() {
        CallAudio.on(ctx)
        assertFalse(CallAudio.isActive())

        prefs.callAssistantEnabled = true
        CallAudio.on(ctx)
        assertFalse(CallAudio.isActive())

        prefs.callAssistantEnabled = false
        prefs.callAudioTakeover = true
        CallAudio.on(ctx)
        assertFalse(CallAudio.isActive())
    }

    @Test
    fun activatesAndRestoresWhenBothSwitchesAreOn() {
        prefs.callAssistantEnabled = true
        prefs.callAudioTakeover = true
        CallAudio.on(ctx)
        assertTrue(CallAudio.isActive())
        CallAudio.off(ctx)
        assertFalse(CallAudio.isActive())
    }
}
