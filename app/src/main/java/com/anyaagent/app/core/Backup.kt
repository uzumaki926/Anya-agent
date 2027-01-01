package com.anyaagent.app.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Backup of the settings and the learned recipes — one small file, encrypted with a
 * passphrase the user picks. The passphrase never leaves the phone: the file can only be
 * opened by someone who knows it, so it is safe to keep in Downloads or send to yourself.
 */
object BackupCrypto {

    private const val HEADER = "ANYABAK1"
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128

    private fun key(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ITERATIONS, KEY_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    /** Returns one line: header, then base64(salt:iv:ciphertext). */
    fun encrypt(plain: String, passphrase: String): String {
        val random = SecureRandom()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(passphrase, salt), GCMParameterSpec(TAG_BITS, iv))
        val out = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val b64 = Base64.getEncoder()
        return HEADER + "\n" + b64.encodeToString(salt) + ":" + b64.encodeToString(iv) + ":" + b64.encodeToString(out)
    }

    /** Null when the passphrase is wrong or the file is not a backup. */
    fun decrypt(text: String, passphrase: String): String? = runCatching {
        val lines = text.trim().lines()
        if (lines.size < 2 || lines[0].trim() != HEADER) return null
        val parts = lines[1].trim().split(":")
        if (parts.size != 3) return null
        val dec = Base64.getDecoder()
        val salt = dec.decode(parts[0])
        val iv = dec.decode(parts[1])
        val data = dec.decode(parts[2])
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(passphrase, salt), GCMParameterSpec(TAG_BITS, iv))
        String(cipher.doFinal(data), Charsets.UTF_8)
    }.getOrNull()
}

object Backup {

    /** Settings + recipes as one JSON string. API keys are never included. */
    fun buildJson(prefs: Prefs, context: Context): String {
        val recipes = RecipeStore(context).list()
        val json = JSONObject()
            .put("version", 1)
            .put("userNote", prefs.userNote)
            .put("providerOrder", prefs.providerOrder)
            .put("visionEnabled", prefs.visionEnabled)
            .put("confirmBeforeSend", prefs.confirmBeforeSend)
            .put("speakReplies", prefs.speakReplies)
            .put("overlayBubble", prefs.overlayBubble)
            .put("strictPrivacy", prefs.strictPrivacy)
            .put("ttsProvider", prefs.ttsProvider)
            .put("maxSteps", prefs.maxSteps)
            .put("taskTokenBudget", prefs.taskTokenBudget)
            .put("taskTimeLimitSeconds", prefs.taskTimeLimitSeconds)
        val providers = JSONArray()
        ProviderIds.all.forEach { id ->
            providers.put(
                JSONObject()
                    .put("id", id)
                    .put("enabled", prefs.enabled(id))
                    .put("model", prefs.model(id))
            )
        }
        json.put("providers", providers)
        val arr = JSONArray()
        recipes.forEach { r ->
            arr.put(
                JSONObject()
                    .put("goal", r.goal)
                    .put("ok", r.ok)
                    .put("note", r.note)
                    .put("at", r.at)
                    .put("actions", JSONArray(r.actions))
                    .put("plan", JSONArray(r.plan))
                    .put("sig", r.sig)
            )
        }
        json.put("recipes", arr)
        return json.toString(1)
    }

    /** Applies a backup. Returns a short line to show the user, or throws on a bad file. */
    fun applyJson(context: Context, jsonText: String): String {
        val json = JSONObject(jsonText)
        val prefs = Prefs(context)
        // Imported data is still untrusted input: validate ids and sanitize every
        // string that will later be injected into prompts or used as a prefs key.
        // A partial/older backup without "userNote" must never rewrite the existing note.
        if (json.has("userNote") && !json.isNull("userNote")) {
            prefs.userNote = MemoryGuard.sanitizeNote(json.optString("userNote"))
        }
        val allowedProviders = ProviderIds.all.toSet()
        val order = json.optString("providerOrder", prefs.providerOrder)
            .split(',').map { it.trim() }.filter { it in allowedProviders }.distinct()
        if (order.isNotEmpty()) prefs.providerOrder = order.joinToString(",")
        if (json.has("visionEnabled")) prefs.visionEnabled = json.optBoolean("visionEnabled")
        if (json.has("confirmBeforeSend")) prefs.confirmBeforeSend = json.optBoolean("confirmBeforeSend")
        if (json.has("speakReplies")) prefs.speakReplies = json.optBoolean("speakReplies")
        if (json.has("overlayBubble")) prefs.overlayBubble = json.optBoolean("overlayBubble")
        if (json.has("strictPrivacy")) prefs.strictPrivacy = json.optBoolean("strictPrivacy")
        if (json.has("ttsProvider")) {
            val tts = json.optString("ttsProvider").trim().lowercase()
            if (tts in setOf("system", "voicerss", "google", "elevenlabs")) prefs.ttsProvider = tts
        }
        if (json.has("maxSteps")) prefs.maxSteps = json.optInt("maxSteps", prefs.maxSteps)
        if (json.has("taskTokenBudget")) prefs.taskTokenBudget = json.optInt("taskTokenBudget", prefs.taskTokenBudget)
        if (json.has("taskTimeLimitSeconds")) prefs.taskTimeLimitSeconds =
            json.optInt("taskTimeLimitSeconds", prefs.taskTimeLimitSeconds)

        json.optJSONArray("providers")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                if (id !in allowedProviders) continue
                prefs.setEnabled(id, o.optBoolean("enabled", prefs.enabled(id)))
                prefs.setModel(id, o.optString("model", prefs.model(id)).trim().take(120))
            }
        }

        val recipes = mutableListOf<Recipe>()
        json.optJSONArray("recipes")?.let { arr ->
            for (i in 0 until minOf(arr.length(), 100)) {
                val o = arr.optJSONObject(i) ?: continue
                val goal = cleanText(o.optString("goal"), 300)
                if (goal.isBlank()) continue
                val actions = o.optJSONArray("actions") ?: JSONArray()
                val plan = o.optJSONArray("plan") ?: JSONArray()
                recipes += Recipe(
                    goal = goal,
                    actions = (0 until minOf(actions.length(), 12)).mapNotNull {
                        cleanText(actions.optString(it), 200).ifBlank { null }
                    },
                    ok = o.optBoolean("ok", false),
                    note = cleanText(o.optString("note"), 160),
                    at = o.optLong("at").takeIf { it > 0 } ?: System.currentTimeMillis(),
                    plan = (0 until minOf(plan.length(), 8)).mapNotNull {
                        cleanText(plan.optString(it), 300).ifBlank { null }
                    },
                    sig = cleanText(o.optString("sig"), 80)
                )
            }
        }
        if (recipes.isNotEmpty()) RecipeStore(context).replaceAll(recipes.take(50))
        return "Backup restored — ${recipes.size} recipes."
    }

    /** Strips control chars and clamps imported text to a safe length. */
    private fun cleanText(raw: String, max: Int): String = raw
        .replace(Regex("[\\u0000-\\u001F\\u007F]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(max)

    /** Writes the encrypted backup into the share cache and returns the file. */
    fun exportFile(context: Context, passphrase: String): File {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        val file = File(dir, "anya-backup-$stamp.anyabak")
        file.writeText(BackupCrypto.encrypt(buildJson(Prefs(context), context), passphrase))
        return file
    }

    fun share(context: Context, file: File) {
        val uri: Uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val intent = Intent(Intent.ACTION_SEND)
            .setType("application/octet-stream")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, "Share backup").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Reads a picked backup file and applies it. Null message means a wrong passphrase. */
    fun importFrom(context: Context, uri: Uri, passphrase: String): String {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: return "Could not read the file."
        val json = BackupCrypto.decrypt(text, passphrase) ?: return "The passphrase is wrong or the file is not a backup."
        return applyJson(context, json)
    }
}

/** The provider ids the backup stores (kept here so the backup does not depend on the UI). */
object ProviderIds {
    val all: List<String> = listOf("kilo", "grexlabs", "gemini", "groq", "deepseek", "cloudflare", "openrouter")
}
