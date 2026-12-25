package com.anyaagent.app.voice

import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sends the microphone and the speaker to a Bluetooth headset while Anya is
 * listening or talking, so a headset works like it does on a phone call.
 * Falls back to the phone's own mic when nothing is connected.
 */
class BluetoothAudio private constructor(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val scoConnected = AtomicBoolean(false)
    private var scoReceiver: BroadcastReceiver? = null

    companion object {
        @Volatile private var instance: BluetoothAudio? = null

        fun get(context: Context): BluetoothAudio {
            return instance ?: synchronized(this) {
                instance ?: BluetoothAudio(context).also { instance = it }
            }
        }
    }

    /** Starts a Bluetooth audio session: routes SCO to the headset if available. */
    fun beginSession() {
        if (hasBluetoothHeadset()) {
            runCatching { audioManager.startBluetoothSco() }
            runCatching { audioManager.isBluetoothScoOn = true }
            listenForSco()
        }
    }

    /** Ends the Bluetooth audio session and releases resources. */
    fun endSession() {
        runCatching { audioManager.stopBluetoothSco() }
        scoConnected.set(false)
        scoReceiver?.let {
            runCatching { context.unregisterReceiver(it) }
            scoReceiver = null
        }
    }

    /** Android connects the headset a moment after the request, so wait for it. */
    suspend fun awaitSco(timeoutMs: Long = 3200): Boolean {
        if (!hasBluetoothHeadset()) return false
        val started = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - started < timeoutMs) {
            if (scoConnected.get()) return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val device = audioManager.communicationDevice
                if (device?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    device?.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                ) return true
            }
            // Many OEM builds never fire the SCO broadcast: the flag is the only signal left.
            if (audioManager.isBluetoothScoOn) return true
            delay(100)
        }
        return scoConnected.get()
    }

    private fun hasBluetoothHeadset(): Boolean = runCatching {
        // API 31+ requires BLUETOOTH_CONNECT to inspect Bluetooth profiles.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.BLUETOOTH_CONNECT
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return false
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE)
            as? android.bluetooth.BluetoothManager)?.adapter ?: return false
        if (!adapter.isEnabled) return false
        val classic = adapter.getProfileConnectionState(BluetoothProfile.HEADSET) ==
            BluetoothProfile.STATE_CONNECTED
        if (classic) return true
        // LE Audio buds don't use the HEADSET profile; the audio framework sees them.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.availableCommunicationDevices.any {
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
        } else false
    }.getOrDefault(false)

    /** Listens for SCO audio state changes — receiver registered with RECEIVER_NOT_EXPORTED. */
    private fun listenForSco() {
        if (scoReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED) return
                val state = intent.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, -1)
                if (state == AudioManager.SCO_AUDIO_STATE_CONNECTED) {
                    scoConnected.set(true)
                    runCatching { audioManager.isBluetoothScoOn = true }
                }
                if (state == AudioManager.SCO_AUDIO_STATE_DISCONNECTED) {
                    scoConnected.set(false)
                }
            }
        }
        scoReceiver = receiver
        runCatching {
            // RECEIVER_NOT_EXPORTED so other apps cannot send SCO state broadcasts to us.
            ContextCompat.registerReceiver(
                context, receiver,
                IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
    }
}
