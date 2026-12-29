package com.anyaagent.app.service

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * On-device OCR. Uses the bundled standalone ML Kit model (not Play Services), so
 * non-GMS/Chinese ROMs still get OCR. If OCR cannot start for any reason this degrades
 * gracefully to null: the caller simply continues with the accessibility tree.
 */
object OcrReader {

    suspend fun read(bitmap: Bitmap): String? = suspendCancellableCoroutine { cont ->
        val recognizer = runCatching {
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        }.getOrNull()
        if (recognizer == null) {
            if (cont.isActive) cont.resume(null)
            return@suspendCancellableCoroutine
        }
        val task = runCatching {
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
        }.getOrNull()
        if (task == null) {
            runCatching { recognizer.close() }
            if (cont.isActive) cont.resume(null)
            return@suspendCancellableCoroutine
        }
        task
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
