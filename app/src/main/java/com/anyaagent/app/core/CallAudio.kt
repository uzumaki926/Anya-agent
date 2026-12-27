package com.anyaagent.app.core

import android.content.Context
import android.media.AudioManager

/**
 * While a call is ringing or running, switch the audio to the phone-call route
 * (MODE_IN_COMMUNICATION + speakerphone). That is the trick that lets the microphone
 * actually hear the other person's voice, so voice commands work during a call.
 * Restores whatever the user had before.
 */
object CallAudio {

    private var savedMode: Int = -1
    private var savedSpeaker: Boolean = false
    private var active: Boolean = false

    @Synchronized
    fun on(context: Context) {
        if (active) return
        runCatching {
            val am = context.getSystemService(AudioManager::class.java) ?: return
            savedMode = am.mode
            savedSpeaker = am.isSpeakerphoneOn
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            am.isSpeakerphoneOn = true
            active = true
        }
    }

    // The saved mode is an Int read back from AudioManager, so lint cannot see the constant.
    @android.annotation.SuppressLint("WrongConstant")
    @Synchronized
    fun off(context: Context) {
        if (!active) return
        runCatching {
            val am = context.getSystemService(AudioManager::class.java) ?: return
            am.isSpeakerphoneOn = savedSpeaker
            am.mode = if (savedMode >= 0) savedMode else AudioManager.MODE_NORMAL
        }
        active = false
    }
}
