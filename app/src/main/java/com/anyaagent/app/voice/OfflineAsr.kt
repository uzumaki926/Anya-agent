package com.anyaagent.app.voice

import android.content.Context
import java.io.File

/**
 * Offline ASR (sherpa-onnx 305 MB) removed — no local voice model bundled.
 * Android's own system SpeechRecognizer is used instead (online, system-managed).
 */
object OfflineAsr {

    fun modelDir(context: Context): File = File(context.filesDir, "offline-asr")

    fun isReady(context: Context): Boolean = false

    fun download(context: Context, onProgress: (Int) -> Unit): Boolean = false
}
