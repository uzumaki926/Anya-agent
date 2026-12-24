package com.anyaagent.app.voice

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Online voices, for when the phone's own TTS sounds flat. Every provider here has a free
 * tier; the user pastes their own key in Settings and the key stays in the Keystore.
 *
 *  - VoiceRSS      free 350 requests/day   https://www.voicerss.org/pricing/
 *  - Google Cloud  free 1M chars/month     https://cloud.google.com/text-to-speech/pricing
 *  - ElevenLabs    free 10k chars/month    https://elevenlabs.io/pricing
 */
object OnlineTts {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    /** MP3 bytes for [text], or null when the provider refuses (then the phone voice is used). */
    fun fetch(provider: String, key: String, text: String): ByteArray? = runCatching {
        when (provider) {
            "voicerss" -> voiceRss(key, text)
            "google" -> google(key, text)
            "elevenlabs" -> elevenLabs(key, text)
            else -> null
        }
    }.getOrNull()

    private fun voiceRss(key: String, text: String): ByteArray? {
        val url = "https://api.voicerss.org/?key=$key&hl=hi-in&c=MP3&f=44khz_16bit_mono&src=" +
            java.net.URLEncoder.encode(text, "UTF-8")
        val request = Request.Builder().url(url).get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val bytes = response.body?.bytes() ?: return null
            // VoiceRSS answers errors as text starting with "ERROR"
            if (bytes.size < 2000 && String(bytes).startsWith("ERROR")) return null
            return bytes
        }
    }

    private fun google(key: String, text: String): ByteArray? {
        val body = JSONObject()
            .put("input", JSONObject().put("text", text))
            .put("voice", JSONObject().put("languageCode", "hi-IN"))
            .put("audioConfig", JSONObject().put("encoding", "MP3"))
            .toString()
        val request = Request.Builder()
            .url("https://texttospeech.googleapis.com/v1/text:synthesize?key=$key")
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val json = JSONObject(response.body?.string().orEmpty())
            val audio = json.optString("audioContent")
            if (audio.isBlank()) return null
            return android.util.Base64.decode(audio, android.util.Base64.DEFAULT)
        }
    }

    private fun elevenLabs(key: String, text: String): ByteArray? {
        val body = JSONObject()
            .put("text", text)
            .put("model_id", "eleven_multilingual_v2")
            .toString()
        val request = Request.Builder()
            .url("https://api.elevenlabs.io/v1/text-to-speech/21m00Tcm4TlvDq8ikWAM")
            .header("xi-api-key", key)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            return response.body?.bytes()
        }
    }
}

