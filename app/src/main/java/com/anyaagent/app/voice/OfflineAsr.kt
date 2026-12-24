package com.anyaagent.app.voice

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * On-device speech recognition with sherpa-onnx: the model is downloaded once and then
 * runs without internet, with endpoint detection so the mic turns itself off after a
 * sentence instead of restarting the system recogniser over and over.
 */
object OfflineAsr {

    const val MODEL_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-en-2023-06-26-mobile.tar.bz2"

    fun modelDir(context: Context): File = File(context.filesDir, "sherpa-model")

    private fun modelFiles(dir: File): List<File> =
        dir.listFiles()?.filter { it.name.endsWith(".onnx") || it.name == "tokens.txt" }.orEmpty()

    fun isReady(context: Context): Boolean {
        val dir = modelDir(context)
        if (!dir.isDirectory) return false
        val names = modelFiles(dir).map { it.name }
        return names.any { it.startsWith("tokens") } && names.count { it.endsWith(".onnx") } >= 3
    }

    /** Downloads the model archive once and unpacks it into filesDir/sherpa-model. */
    fun download(context: Context, onProgress: (Int) -> Unit): Boolean {
        val dir = modelDir(context)
        if (isReady(context)) return true
        dir.mkdirs()
        val archive = File(context.cacheDir, "sherpa-model.tar.bz2")
        return runCatching {
            val client = OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .build()
            val request = Request.Builder().url(MODEL_URL).build()
            client.newCall(request).execute().use { response ->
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
            // Unpack: the archive holds one folder; keep only the model files.
            TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered())).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val name = entry.name.substringAfterLast('/')
                    if (!name.endsWith(".onnx") && name != "tokens.txt") continue
                    File(dir, name).outputStream().use { out -> tar.copyTo(out) }
                }
            }
            archive.delete()
            isReady(context)
        }.getOrDefault(false)
    }
}

/** Streams the microphone into sherpa-onnx and returns one finished sentence at a time. */
class OfflineSpeech(
    private val context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String, List<String>) -> Unit,
    private val onError: (String) -> Unit
) {
    private var recognizer: OnlineRecognizer? = null
    private var stream: OnlineStream? = null
    private var record: AudioRecord? = null
    private var thread: Thread? = null

    @Volatile
    private var running = false

    private fun buildRecognizer(): OnlineRecognizer? = runCatching {
        val dir = OfflineAsr.modelDir(context)
        fun file(suffix: String): String =
            dir.listFiles()?.firstOrNull { it.name.endsWith(suffix) }?.absolutePath
                ?: File(dir, suffix).absolutePath
        val config = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = file("encoder.onnx"),
                    decoder = file("decoder.onnx"),
                    joiner = file("joiner.onnx")
                ),
                tokens = File(dir, "tokens.txt").absolutePath,
                numThreads = 2,
                debug = false,
                provider = "cpu",
                modelType = "zipformer"
            ),
            endpointConfig = EndpointConfig(),
            enableEndpoint = true,
            decodingMethod = "greedy_search"
        )
        OnlineRecognizer(context.assets, config)
    }.getOrNull()

    fun start() {
        if (running) return
        running = true
        thread = Thread {
            val rec = recognizer ?: buildRecognizer()?.also { recognizer = it }
            if (rec == null) {
                onError("Offline speech model load nahi hua.")
                running = false
                return@Thread
            }
            val sampleRate = 16000
            val minBuffer = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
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
            val st = rec.createStream()
            stream = st
            audio.startRecording()
            val buffer = ShortArray(1600) // 100 ms
            try {
                while (running) {
                    val read = audio.read(buffer, 0, buffer.size)
                    if (read <= 0) continue
                    val samples = FloatArray(read) { buffer[it] / 32768.0f }
                    st.acceptWaveform(samples, sampleRate)
                    while (rec.isReady(st)) rec.decode(st)
                    val text = rec.getResult(st).text.trim()
                    if (text.isNotEmpty()) onPartial(text)
                    if (rec.isEndpoint(st)) {
                        if (text.isNotEmpty()) onFinal(text, emptyList())
                        rec.reset(st)
                    }
                }
            } catch (e: Exception) {
                onError("Offline speech: ${e.message ?: "error"}")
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
        thread?.join(500)
        thread = null
        runCatching { recognizer?.release() }
        recognizer = null
        stream = null
    }
}

