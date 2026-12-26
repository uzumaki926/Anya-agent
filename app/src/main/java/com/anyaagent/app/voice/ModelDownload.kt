package com.anyaagent.app.voice

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * One place for the two big voice-model downloads (offline speech recognition and the
 * "Hey Anya" wake word). The download lives here, not in a screen: changing tab, tapping
 * another button or leaving Settings cannot cancel it or lose its progress.
 */
object ModelDownload {

    const val WAKE = "wake"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _progress = MutableStateFlow<Map<String, Int>>(emptyMap())
    /** Percent per model id while it is downloading; the id is absent when it is not. */
    val progress: StateFlow<Map<String, Int>> = _progress

    private val _finished = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    /** Result of the last finished download per model id (true = installed). */
    val finished: StateFlow<Map<String, Boolean>> = _finished

    private val jobs = mutableMapOf<String, Job>()

    fun isRunning(id: String): Boolean = jobs[id]?.isActive == true

    /** Starts a download. Calling it again while the same model downloads does nothing. */
    fun start(context: Context, id: String) {
        if (isRunning(id)) return
        val app = context.applicationContext
        _finished.value = _finished.value - id
        jobs[id] = scope.launch {
            _progress.value = _progress.value + (id to 0)
            val ok = runCatching {
                WakeWord.download(app) { p -> _progress.value = _progress.value + (id to p) }
            }.getOrDefault(false)
            _progress.value = _progress.value - id
            _finished.value = _finished.value + (id to ok)
        }
    }

    /** The screen calls this once it has shown the result, so the message appears once. */
    fun clearFinished(id: String) {
        _finished.value = _finished.value - id
    }
}
