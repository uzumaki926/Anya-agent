package com.anyaagent.app.voice

import android.speech.SpeechRecognizer
import java.util.Locale

/**
 * Shared ASR language strategy for [VoiceListener] and the lightweight
 * `com.anyaagent.app.ai.VoiceChatController`.
 *
 * Why this exists: on an en-US phone the old code ordered languages as
 * `[en-US, en-IN, hi-IN]` and treated a confident-but-wrong English decoding of a
 * Hinglish utterance as success, so hi-IN was never tried. Indian English
 * (`en-IN`) acoustic models handle Hinglish code-mixing best, so it is always the
 * first candidate; Hindi is the deliberate fallback for clearly Hindi speech.
 *
 * Every function is pure (given the device tag / error code) so the ordering and
 * error classification stay easy to reason about and test.
 */
object AsrLanguages {

    const val EN_IN: String = "en-IN"
    const val HI_IN: String = "hi-IN"

    /**
     * Ordered recognition-language tags to try for one listening session.
     *
     * - [EN_IN] and [HI_IN] are always present.
     * - A Hindi device/locale (`hi*`) puts [HI_IN] first; anything else puts [EN_IN] first.
     * - The exact device tag is appended when it is a distinct tag (e.g. `en-US`).
     * - Duplicate tags are removed case-insensitively while keeping canonical casing.
     * - When [lastSuccessful] is one of the candidates it is moved to the front, so a
     *   language that decoded the last real utterance is preferred on the next start.
     *   A [lastSuccessful] tag that is not in the list is intentionally NOT inserted.
     */
    fun candidates(deviceTag: String?, lastSuccessful: String? = null): List<String> {
        val device = deviceTag?.trim()?.takeIf { it.isNotEmpty() }
        val deviceIsHindi = device?.lowercase(Locale.ROOT)?.startsWith("hi") == true

        val orderedCore: List<String> =
            if (deviceIsHindi) listOf(HI_IN, EN_IN) else listOf(EN_IN, HI_IN)

        // key = lower-case tag, value = canonical tag (first occurrence wins).
        val merged = LinkedHashMap<String, String>()
        fun add(tag: String) {
            val key = tag.lowercase(Locale.ROOT)
            if (!merged.containsKey(key)) merged[key] = tag
        }

        orderedCore.forEach(::add)
        if (device != null) add(device)

        val result = merged.values.toMutableList()

        val last = lastSuccessful?.trim()?.takeIf { it.isNotEmpty() }
        if (last != null) {
            val index = result.indexOfFirst { it.equals(last, ignoreCase = true) }
            if (index > 0) {
                val tag = result.removeAt(index)
                result.add(0, tag)
            }
        }
        return result
    }

    /**
     * Silence / no-match are normal in a hands-free session and must never be treated as
     * a recogniser failure (they used to permanently disable the on-device recogniser).
     *
     * Android constants: [SpeechRecognizer.ERROR_NO_MATCH] = 7,
     * [SpeechRecognizer.ERROR_SPEECH_TIMEOUT] = 6.
     */
    fun isSilenceOrNoMatch(errorCode: Int): Boolean =
        errorCode == SpeechRecognizer.ERROR_NO_MATCH ||
            errorCode == SpeechRecognizer.ERROR_SPEECH_TIMEOUT

    /**
     * True only for errors that genuinely mean the current recogniser/language cannot be
     * used and a different recogniser (system vs on-device) or a backoff is warranted.
     *
     * Conservative on purpose:
     *  - [SpeechRecognizer.ERROR_CLIENT] = 5: client-side recogniser failure.
     *  - [SpeechRecognizer.ERROR_SERVER] = 4: speech service error.
     *  - [SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED] = 12 (API 31).
     *  - [SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE] = 13 (API 31; model not downloaded).
     *
     * Deliberately excluded:
     *  - [SpeechRecognizer.ERROR_RECOGNIZER_BUSY] = 8 is transient — do NOT disable the
     *    on-device recogniser for a busy engine; a short retry is enough.
     *  - [SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS] = 9 cannot be fixed by swapping
     *    recognisers, so it is reported to the user rather than forcing the system engine.
     *  - Silence/no-match (6/7) are handled by [isSilenceOrNoMatch].
     *  - Network errors (1/2) and server disconnect (11) are connectivity, not proof that
     *    the on-device recogniser itself is broken.
     */
    fun isRecognizerUnavailable(errorCode: Int): Boolean = when (errorCode) {
        SpeechRecognizer.ERROR_CLIENT,
        SpeechRecognizer.ERROR_SERVER,
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> true
        else -> false
    }
}
