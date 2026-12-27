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
            )
        }
        json.put("recipes", arr)
        return json.toString(1)
    }

    /** Applies a backup. Returns a short line to show the user, or throws on a bad file. */
    fun applyJson(context: Context, jsonText: String): String {
        val json = JSONObject(jsonText)
        val prefs = Prefs(context)
        prefs.userNote = json.optString("userNote", prefs.userNote)
        prefs.providerOrder = json.optString("providerOrder", prefs.providerOrder)
        if (json.has("visionEnabled")) prefs.visionEnabled = json.optBoolean("visionEnabled")
        if (json.has("confirmBeforeSend")) prefs.confirmBeforeSend = json.optBoolean("confirmBeforeSend")
        if (json.has("speakReplies")) prefs.speakReplies = json.optBoolean("speakReplies")
        if (json.has("overlayBubble")) prefs.overlayBubble = json.optBoolean("overlayBubble")
        if (json.has("strictPrivacy")) prefs.strictPrivacy = json.optBoolean("strictPrivacy")
        if (json.has("ttsProvider")) prefs.ttsProvider = json.optString("ttsProvider")
        if (json.has("maxSteps")) prefs.maxSteps = json.optInt("maxSteps", prefs.maxSteps)
        if (json.has("taskTokenBudget")) prefs.taskTokenBudget = json.optInt("taskTokenBudget", prefs.taskTokenBudget)
        if (json.has("taskTimeLimitSeconds")) prefs.taskTimeLimitSeconds =
            json.optInt("taskTimeLimitSeconds", prefs.taskTimeLimitSeconds)

        json.optJSONArray("providers")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank()) continue
                prefs.setEnabled(id, o.optBoolean("enabled", prefs.enabled(id)))
                prefs.setModel(id, o.optString("model", prefs.model(id)))
            }
        }

        val recipes = mutableListOf<Recipe>()
        json.optJSONArray("recipes")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val actions = o.optJSONArray("actions") ?: JSONArray()
                val plan = o.optJSONArray("plan") ?: JSONArray()
                recipes += Recipe(
                    goal = o.optString("goal"),
                    actions = (0 until actions.length()).mapNotNull { actions.optString(it).ifBlank { null } },
                    ok = o.optBoolean("ok", false),
                    note = o.optString("note"),
                    at = o.optLong("at"),
                    plan = (0 until plan.length()).mapNotNull { plan.optString(it).ifBlank { null } }
                )
            }
        }
        if (recipes.isNotEmpty()) RecipeStore(context).replaceAll(recipes)
        return "Backup lag gaya — ${recipes.size} recipe."
    }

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
        context.startActivity(Intent.createChooser(intent, "Backup share karo").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Reads a picked backup file and applies it. Null message means a wrong passphrase. */
    fun importFrom(context: Context, uri: Uri, passphrase: String): String {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: return "File nahi padh payi."
        val json = BackupCrypto.decrypt(text, passphrase) ?: return "Passphrase galat hai ya file backup nahi hai."
        return applyJson(context, json)
    }
}

/** The provider ids the backup stores (kept here so the backup does not depend on the UI). */
object ProviderIds {
    val all: List<String> = listOf("kilo", "grexlabs", "gemini", "groq", "deepseek", "cloudflare", "openrouter")
}
