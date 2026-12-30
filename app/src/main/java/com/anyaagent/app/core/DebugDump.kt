package com.anyaagent.app.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.anyaagent.app.agent.Redactor
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * When Anya cannot understand a command, this writes one small text file with everything
 * needed to fix it: the exact error, the file and line from the stack trace, the raw model
 * reply, the prompt that was sent, and the screen text. The user shares that file instead
 * of hunting through logcat.
 */
object DebugDump {

    private const val KEEP = 10

    fun write(context: Context, title: String, detail: String): File? = runCatching {
        // Internal app storage only: prompt/screen dumps are sensitive and must not be
        // readable by other apps or over USB without an explicit share.
        val dir = File(context.filesDir, "debug").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val file = File(dir, "anya-$stamp.txt")
        file.writeText(
            buildString {
                appendLine("AnyaAgent debug dump")
                appendLine("time: ${SimpleDateFormat("dd-MM-yyyy HH:mm:ss", Locale.US).format(Date())}")
                appendLine("android: ${Build.VERSION.RELEASE} (sdk ${Build.VERSION.SDK_INT})")
                appendLine("device: ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("title: $title")
                appendLine("---")
                appendLine(Redactor.mask(detail))
            }
        )
        // Keep the folder small: only the last few dumps matter.
        dir.listFiles()
            ?.sortedByDescending { it.lastModified() }
            ?.drop(KEEP)
            ?.forEach { runCatching { it.delete() } }
        file
    }.getOrNull()

    fun latest(context: Context): File? = runCatching {
        File(context.filesDir, "debug")
            .listFiles()
            ?.maxByOrNull { it.lastModified() }
    }.getOrNull()

    /** Share sheet for the newest dump, so the file reaches the developer in one tap. */
    fun shareLatest(context: Context): Boolean {
        val file = latest(context) ?: return false
        return runCatching {
            val uri: Uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.files",
                file
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "AnyaAgent debug ${file.name}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Share debug file").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            true
        }.getOrDefault(false)
    }
}
