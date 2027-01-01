package com.anyaagent.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AsrLanguagesTest {

    @Test
    fun indianEnglishComesFirstOnNonHindiDevices() {
        assertEquals(listOf("en-IN", "hi-IN", "en-US"), AsrLanguages.candidates("en-US"))
        assertEquals(listOf("en-IN", "hi-IN"), AsrLanguages.candidates("en-IN"))
    }

    @Test
    fun hindiDeviceStartsWithHindi() {
        assertEquals(listOf("hi-IN", "en-IN"), AsrLanguages.candidates("hi-IN"))
        assertEquals(listOf("hi-IN", "en-IN", "en-GB"), AsrLanguages.candidates("en-GB", "hi-IN"))
    }

    @Test
    fun lastSuccessfulLanguageMovesToTheFront() {
        assertEquals(listOf("hi-IN", "en-IN", "en-US"), AsrLanguages.candidates("en-US", "hi-IN"))
        // Unknown tags are never injected.
        assertEquals(listOf("en-IN", "hi-IN", "en-US"), AsrLanguages.candidates("en-US", "fr-FR"))
        assertEquals(listOf("en-IN", "hi-IN"), AsrLanguages.candidates(null))
    }

    @Test
    fun silenceAndTransientErrorsAreClassified() {
        // ERROR_SPEECH_TIMEOUT = 6, ERROR_NO_MATCH = 7
        assertTrue(AsrLanguages.isSilenceOrNoMatch(6))
        assertTrue(AsrLanguages.isSilenceOrNoMatch(7))
        assertFalse(AsrLanguages.isSilenceOrNoMatch(5))
    }

    @Test
    fun onlyRealRecogniserFailuresDisableOnDevice() {
        // ERROR_SERVER=4, ERROR_CLIENT=5, LANGUAGE_NOT_SUPPORTED=12, LANGUAGE_UNAVAILABLE=13
        listOf(4, 5, 12, 13).forEach { assertTrue("code $it", AsrLanguages.isRecognizerUnavailable(it)) }
        // Busy (8), permissions (9), network (1,2,11), silence (6,7) are not unavailability.
        listOf(1, 2, 6, 7, 8, 9, 11).forEach { assertFalse("code $it", AsrLanguages.isRecognizerUnavailable(it)) }
    }
}
