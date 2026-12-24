package com.anyaagent.app.service

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * On-device OCR. When the accessibility tree cannot describe a screen (canvas, game,
 * image-only UI) this reads the text straight off the pixels, so the model gets words
 * instead of a screenshot — 0 vision tokens, and nothing leaves the phone.
 */
object OcrReader {

    suspend fun read(bitmap: Bitmap): String? = suspendCancellableCoroutine { cont ->
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { result ->
                val text = result.textBlocks.joinToString("\n") { it.text }.trim()
                runCatching { recognizer.close() }
                if (cont.isActive) cont.resume(text.ifBlank { null })
            }
            .addOnFailureListener {
                runCatching { recognizer.close() }
                if (cont.isActive) cont.resume(null)
            }
    }
}

