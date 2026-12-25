package com.anyaagent.app.voice

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * "Hey Anya" wake word, on the phone. A small keyword-spotting model (17 MB) listens for
 * one phrase; nothing is recorded or uploaded. Off by default — it keeps the microphone open
 * and costs battery, so the user turns it on in Settings → Voice.
 */
object WakeWord {

    const val MODEL_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2"

    /** sherpa-onnx keyword syntax: the phrase spelled out, then the name after @. */
    const val KEYWORD_LINE = "h e y a n y a @HEY_ANYA"

    fun modelDir(context: Context): File = File(context.filesDir, "wake-word")

    fun isReady(context: Context): Boolean {
        val dir = modelDir(context)
        if (!dir.isDirectory) return false
        val names = dir.listFiles()?.map { it.name }.orEmpty()
        return names.count { it.endsWith(".onnx") } >= 3 &&
            names.any { it.startsWith("tokens") } &&
            File(dir, "keywords.txt").exists()
    }

    /** Downloads the 17 MB model once and writes our keyword line next to it. */
    fun download(context: Context, onProgress: (Int) -> Unit): Boolean {
        val dir = modelDir(context)
        if (isReady(context)) return true
        dir.mkdirs()
        val archive = File(context.cacheDir, "wake-word.tar.bz2")
        return runCatching {
            val client = OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .build()
            client.newCall(Request.Builder().url(MODEL_URL).build()).execute().use { response ->
                if (!response.isSuccessful) return false
                val body = response.body ?: return false
                val total = body.contentLength()
                body.byteStream().use { input ->
                    archive.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            done += read
                            if (total > 0) onProgress(((done * 100) / total).toInt())
                        }
                    }
                }
            }
            TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered())).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val name = entry.name.substringAfterLast('/')
                    if (!name.endsWith(".onnx") && !name.startsWith("tokens")) continue
                    File(dir, name).outputStream().use { out -> tar.copyTo(out) }
                }
            }
            archive.delete()
            File(dir, "keywords.txt").writeText(KEYWORD_LINE + "\n")
            isReady(context)
        }.getOrDefault(false)
    }
}

/** Streams the microphone into the keyword spotter and calls [onWake] on "Hey Anya". */
class WakeWordListener(
    private val context: Context,
    private val onWake: () -> Unit,
    private val onError: (String) -> Unit
) {
    private var spotter: KeywordSpotter? = null
    private var record: AudioRecord? = null
    private var thread: Thread? = null

    @Volatile
    private var running = false

    private fun build(): KeywordSpotter? = runCatching {
        val dir = WakeWord.modelDir(context)
        fun file(suffix: String): String =
            dir.listFiles()?.firstOrNull { it.name.endsWith(suffix) }?.absolutePath
                ?: File(dir, suffix).absolutePath
        val config = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = file("encoder.onnx"),
                    decoder = file("decoder.onnx"),
                    joiner = file("joiner.onnx")
                ),
                tokens = File(dir, "tokens.txt").absolutePath,
                numThreads = 1,
                debug = false,
                provider = "cpu",
                modelType = "zipformer2"
            ),
            keywordsFile = File(dir, "keywords.txt").absolutePath
        )
        KeywordSpotter(context.assets, config)
    }.getOrNull()

    fun start() {
        if (running) return
        if (!WakeWord.isReady(context)) return
        running = true
        thread = Thread {
            val sp = spotter ?: build()?.also { spotter = it }
            if (sp == null) {
                onError("Wake word model load nahi hua.")
                running = false
                return@Thread
            }
            val sampleRate = 16000
            if (androidx.core.content.ContextCompat.checkSelfPermission(
                    context, android.Manifest.permission.RECORD_AUDIO
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                onError("Wake word ke liye mic permission chahiye.")
                running = false
                return@Thread
            }
            val minBuffer = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) {
                onError("Mic start nahi hua.")
                running = false
                return@Thread
            }
            val audio = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuffer, sampleRate * 2)
                )
            }.getOrNull()
            if (audio == null) {
                onError("Mic start nahi hua.")
                running = false
                return@Thread
            }
            record = audio
            val stream = sp.createStream()
            if (!runCatching { audio.startRecording() }.isSuccess) {
                onError("Mic start nahi hua.")
                runCatching { audio.release() }
                record = null
                running = false
                return@Thread
            }
            val buffer = ShortArray(1600)
            try {
                while (running) {
                    val read = audio.read(buffer, 0, buffer.size)
                    if (read <= 0) continue
                    val samples = FloatArray(read) { buffer[it] / 32768.0f }
                    stream.acceptWaveform(samples, sampleRate)
                    while (sp.isReady(stream)) sp.decode(stream)
                    val result = sp.getResult(stream)
                    if (result.keyword.isNotBlank()) {
                        sp.reset(stream)
                        onWake()
                    }
                }
            } catch (e: Exception) {
                onError("Wake word: ${e.message ?: "error"}")
            } finally {
                runCatching { audio.stop() }
                runCatching { audio.release() }
                record = null
            }
        }.also { it.start() }
    }

    fun stop() {
        running = false
        runCatching { record?.stop() }
    }

    fun destroy() {
        running = false
        runCatching { record?.stop() }
        val t = thread
        if (t != null && t !== Thread.currentThread()) {
            runCatching { t.join(500) }
            if (!t.isAlive) thread = null
        } else {
            // onWake() is called from this very thread; don't join ourselves or release
            // the native spotter while it is still decoding.
            thread = null
        }
        if (thread == null) {
            runCatching { spotter?.release() }
            spotter = null
        }
    }
}
