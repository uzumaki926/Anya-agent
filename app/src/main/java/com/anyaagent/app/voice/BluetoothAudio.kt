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
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sends the microphone and the speaker to a Bluetooth headset while Anya is
 * listening or talking, so a headset works like it does on a phone call.
 * Falls back to the phone's own mic when nothing is connected.
 */
class BluetoothAudio(private val context: Context) {

    private val audioManager: AudioManager =
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var scoReceiver: BroadcastReceiver? = null
    private var active = false
    private var previousMode: Int = AudioManager.MODE_NORMAL
    private var previousSpeakerphone: Boolean = false
    private val scoConnected = AtomicBoolean(false)

    fun beginSession() {
        if (active) return
        active = true
        scoConnected.set(false)
        runCatching {
            // Remember what the phone was doing (music, call, silent) and put it back after.
            previousMode = audioManager.mode
            previousSpeakerphone = audioManager.isSpeakerphoneOn

            if (!hasBluetoothHeadset()) {
                // No headset connected: use the PHONE speaker and the PHONE mic. Staying in
                // communication mode here sends everything to the earpiece, which is why
                // she sounded faint and the recogniser heard almost nothing.
                audioManager.mode = AudioManager.MODE_NORMAL
                audioManager.isSpeakerphoneOn = true
                return@runCatching
            }

            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            audioManager.isSpeakerphoneOn = false

            if (hasBluetoothHeadset()) {
                var leAudioSelected = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    // LE Audio buds expose BLE_HEADSET only; classic headsets expose SCO.
                    val devices = audioManager.availableCommunicationDevices
                    val target = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
                        ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                    if (target != null) {
                        audioManager.setCommunicationDevice(target)
                        leAudioSelected = target.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                    }
                }
                // Starting SCO for LE Audio buds can push the phone back to classic SCO
                // or drop the connection; use the communication device for those instead.
                if (!leAudioSelected && audioManager.isBluetoothScoAvailableOffCall) {
                    listenForSco()
                    audioManager.startBluetoothSco()
                    audioManager.isBluetoothScoOn = true
                }
            }
        }
    }

    fun endSession() {
        if (!active) return
        active = false
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            }
            if (audioManager.isBluetoothScoOn) {
                audioManager.isBluetoothScoOn = false
                audioManager.stopBluetoothSco()
            }
            audioManager.isSpeakerphoneOn = previousSpeakerphone
            audioManager.mode = previousMode
        }
        scoReceiver?.let { receiver ->
            runCatching { context.unregisterReceiver(receiver) }
        }
        scoReceiver = null
    }

    fun isBluetoothConnected(): Boolean = hasBluetoothHeadset()

    /**
     * Waits until the headset actually owns the microphone. Speech recognition has
     * to start after this, otherwise it opens the phone mic instead of the headset.
     */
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
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.BLUETOOTH_CONNECT
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return false
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE)
            as? android.bluetooth.BluetoothManager)?.adapter ?: return false
        if (!adapter.isEnabled) return false
        val classic = adapter.getProfileConnectionState(BluetoothProfile.HEADSET) ==
            android.bluetooth.BluetoothAdapter.STATE_CONNECTED
        if (classic) return true
        // LE Audio buds don't use the HEADSET profile; the audio framework sees them.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.availableCommunicationDevices.any {
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
        } else false
    }.getOrDefault(false)

    /** Android connects the headset a moment after the request, so wait for it. */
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
            // System broadcast: exported receiver is required on API 33+.
            androidx.core.content.ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED),
                androidx.core.content.ContextCompat.RECEIVER_EXPORTED
            )
        }
    }
}
