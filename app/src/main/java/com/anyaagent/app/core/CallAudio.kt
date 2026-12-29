package com.anyaagent.app.core

import android.content.Context
import android.media.AudioManager

/**
 * While a call is ringing or running, switch the audio to the phone-call route
 * (MODE_IN_COMMUNICATION + speakerphone). That is the trick that lets the microphone
 * actually hear the other person's voice, so voice commands work during a call.
 * Restores whatever the user had before.
 *
 * Both switches must be on: Call assistant AND the separate audio-takeover opt-in.
 * Nothing here runs while the call assistant is disabled.
 */
object CallAudio {

    private var savedMode: Int = -1
    private var savedSpeaker: Boolean = false
    private var active: Boolean = false

    /** Saved pre-mute state while a real call is answered during a live-call session. */
    private var savedMicMuted: Boolean? = null

    @Synchronized
    fun isActive(): Boolean = active

    @Synchronized
    fun isMicMutedForCall(): Boolean = savedMicMuted != null

    /**
     * Immediately mutes the phone's call microphone so the person on a real call cannot
     * hear anything while an agent session is active. Restores the user's own mic choice
     * afterwards via [restoreMic].
     */
    @Synchronized
    fun muteMic(context: Context) {
        if (savedMicMuted != null) return
        runCatching {
            val am = context.applicationContext.getSystemService(AudioManager::class.java) ?: return
            savedMicMuted = am.isMicrophoneMute
            if (!am.isMicrophoneMute) am.isMicrophoneMute = true
        }
    }

    @Synchronized
    fun restoreMic(context: Context) {
        val wasMuted = savedMicMuted ?: return
        savedMicMuted = null
        runCatching {
            val am = context.applicationContext.getSystemService(AudioManager::class.java) ?: return
            if (!wasMuted && am.isMicrophoneMute) am.isMicrophoneMute = false
        }
    }

    @Synchronized
    fun on(context: Context) {
        if (active) return
        val prefs = runCatching { Prefs(context.applicationContext) }.getOrNull()
        if (prefs == null || !prefs.callAssistantEnabled || !prefs.callAudioTakeover) return
        runCatching {
            val am = context.applicationContext.getSystemService(AudioManager::class.java) ?: return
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
            val am = context.applicationContext.getSystemService(AudioManager::class.java) ?: return
            am.isSpeakerphoneOn = savedSpeaker
            am.mode = if (savedMode >= 0) savedMode else AudioManager.MODE_NORMAL
        }
        active = false
        savedMode = -1
        savedSpeaker = false
    }
}
