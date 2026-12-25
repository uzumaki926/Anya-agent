package com.anyaagent.app.voice

import android.content.Context
import java.io.File

/**
 * Wake word (sherpa-onnx 350 MB) completely removed from the app.
 * These stubs keep SettingsScreen and any old references compiling without the model.
 */
object WakeWord {

    const val MODEL_URL = ""

    fun modelDir(context: Context): File = File(context.filesDir, "wake-word")

    fun isReady(context: Context): Boolean = false

    fun download(context: Context, onProgress: (Int) -> Unit): Boolean = false
}

/** Streams the microphone into the keyword spotter — not used since wake word was removed. */
class WakeWordListener(
    context: Context,
    onWake: () -> Unit,
    onError: (String) -> Unit
) {
    fun start() = Unit
    fun stop() = Unit
    fun destroy() = Unit
}
