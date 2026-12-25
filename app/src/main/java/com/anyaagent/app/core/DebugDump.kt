package com.anyaagent.app.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.anyaagent.app.agent.Redactor

object DebugDump {

    private const val KEEP = 10

    fun write(context: Context, title: String, detail: String): File? = runCatching {
        val dir = File(context.getExternalFilesDir(null), "debug").apply { mkdirs() }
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
        dir.listFiles()
            ?.sortedByDescending { it.lastModified() }
            ?.drop(KEEP)
            ?.forEach { runCatching { it.delete() } }
        file
    }.getOrNull()

    fun latest(context: Context): File? = runCatching {
        File(context.getExternalFilesDir(null), "debug")
            .listFiles()
            ?.maxByOrNull { it.lastModified() }
    }.getOrNull()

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
            context.startActivity(Intent.createChooser(intent, "Debug file bhejo").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            true
        }.getOrDefault(false)
    }
}
