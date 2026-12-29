package com.anyaagent.app.agent

import android.app.AlarmManager
import android.content.Context
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.view.KeyEvent
import com.anyaagent.app.service.ScreenAgentService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Router ke intents ko asli Android API par chalata hai. Yahan koi model nahi
 * hota, isliye ye commands 0 token me poore hote .
 */
object DeviceActions {

    private var torchOn = false

    /** Chalata hai aur jo bolna hai wo wapas deta hai (null = kuch nahi bolna). */
    fun run(context: Context, intent: Intent): String? = when (intent) {
        is Intent.SetAlarm -> setAlarm(context, intent.hour, intent.minute)
        is Intent.SetTimer -> setTimer(context, intent.seconds)
        is Intent.SetReminder -> {
            val item = com.anyaagent.app.core.ReminderStore.add(context, intent.text, intent.whenMillis, intent.repeat)
            "Reminder set: ${item.text} (${com.anyaagent.app.core.ReminderStore.formatTime(item.whenMillis)})."
        }
        Intent.ListReminders -> com.anyaagent.app.core.ReminderStore.formatSummary(context)
        is Intent.CancelReminder -> {
            val count = com.anyaagent.app.core.ReminderStore.cancel(context, intent.query)
            if (count > 0) "$count reminder cancelled." else "Is naam ka koi reminder nahi mila."
        }
        is Intent.Volume -> volume(context, intent.up)
        is Intent.Media -> media(context, intent.key)
        Intent.Torch -> torch(context)
        Intent.Time -> now()
        Intent.Battery -> battery(context)
        is Intent.WebSearch -> webSearch(context, intent.query)
        is Intent.YouTubeSearch -> youtubeSearch(context, intent.query)
        is Intent.TapResult -> {
            val ok = com.anyaagent.app.service.ScreenAgentService.instance?.tapResult(intent.index) == true
            if (ok) com.anyaagent.app.core.LastResult.tapped(intent.index)
            if (ok) "Playing result ${intent.index + 1}." else "Us number ka result screen par nahi mila."
        }
        is Intent.Dial -> call(context, intent.name)
        is Intent.Message -> message(context, intent.target, intent.body, intent.whatsapp)
        is Intent.OpenSettings -> openSettings(context, intent.section)
        is Intent.Wifi -> wifiToggle(context, intent.on)
        is Intent.Bluetooth -> bluetoothToggle(context, intent.on)
        is Intent.ConnectDevice -> connectDevice(context, intent.kind, intent.target)
        Intent.Report -> com.anyaagent.app.service.RecentEvents.report(context)
        // Handled by the controller with a web search, not here.
        is Intent.AskInfo -> null
        // Handled by the controller (screenshot capture is a suspend-friendly path).
        Intent.Screenshot -> null
        Intent.ListTabs -> com.anyaagent.app.core.TaskTabs.summary(context)
        is Intent.Chat -> chatReply(intent.text)
        is Intent.ReadLink -> null
        is Intent.ShareFile -> shareFile(context, intent.kind, intent.text)
        is Intent.Navigate -> navigate(context, intent.place)
        Intent.Camera -> camera(context)
        is Intent.OpenApp -> openApp(intent.name)
        Intent.Back -> if (ScreenAgentService.instance?.pressBack() == true) "Wapas gaya." else null
        Intent.Home -> if (ScreenAgentService.instance?.pressHome() == true) "Home screen par." else null
        Intent.Recents -> if (ScreenAgentService.instance?.pressRecents() == true) "Recent apps khol diye." else null
        is Intent.Scroll ->
            if (ScreenAgentService.instance?.scroll(intent.direction) == true) {
                "Scrolled ${intent.direction}."
            } else {
                null
            }
    }

    private fun setAlarm(context: Context, hour: Int, minute: Int): String {
        val intent = android.content.Intent(AlarmClock.ACTION_SET_ALARM)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        val ok = runCatching { context.startActivity(intent); true }.getOrDefault(false)
        return if (ok) {
            "Alarm ${two(hour)}:${two(minute)}  is set."
        } else {
            "No alarm app found, could not set it."
        }
    }

    private fun setTimer(context: Context, seconds: Int): String {
        val intent = android.content.Intent(AlarmClock.ACTION_SET_TIMER)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        val ok = runCatching { context.startActivity(intent); true }.getOrDefault(false)
        val readable = if (seconds % 60 == 0) "${seconds / 60} minute" else "$seconds second"
        return if (ok) "$readable 's timer is set." else "Timer set nahi ho paya."
    }

    private fun volume(context: Context, up: Boolean): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return runCatching {
            audio.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                AudioManager.FLAG_SHOW_UI
            )
            val level = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            "Volume ${if (up) "badha" else "kam"} diya ($level/$max)."
        }.getOrElse { "Volume change nahi ho paya." }
    }

    private fun media(context: Context, key: String): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val code = when (key) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            else -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        }
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return "Media $key done."
    }

    private fun torch(context: Context): String = runCatching {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = manager.cameraIdList.firstOrNull { camera ->
            manager.getCameraCharacteristics(camera)
                .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return "Is phone me flash nahi hai."
        torchOn = !torchOn
        manager.setTorchMode(id, torchOn)
        if (torchOn) "Torch on." else "Torch off."
    }.getOrElse { "Torch control nahi ho paya." }

    private fun now(): String =
        "Abhi ${SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())} o'clock."

    private fun battery(context: Context): String = runCatching {
        val manager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        "Battery is $level%."
    }.getOrElse { "Battery status  not found." }

    /** Opens YouTube's own search results for the query (the app if installed, else the browser). */
    private fun youtubeSearch(context: Context, query: String): String {
        com.anyaagent.app.core.LastResult.markList(query)
        val url = "https://www.youtube.com/results?search_query=" + Uri.encode(query)
        val app = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url))
            .setPackage("com.google.android.youtube")
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        val any = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(app)
            "Searching YouTube for \"$query\"."
        }.recoverCatching {
            context.startActivity(any)
            "Searching YouTube for \"$query\"."
        }.getOrElse { "Could not open YouTube." }
    }

    /** Copies the newest photo / video / apk (or a contact) into the share cache and
     *  hands it to WhatsApp's share sheet. Payment is never involved here. */
    private fun shareFile(context: Context, kind: String, text: String): String? {
        return try {
            val dir = java.io.File(context.cacheDir, "share").apply { mkdirs() }
            val target: java.io.File = when (kind) {
                "photo" -> latestFrom(context, android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, dir, "photo") ?: return "No photo found on the phone."
                "video" -> latestFrom(context, android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, dir, "video") ?: return "No video found on the phone."
                "apk" -> latestApk(context, dir) ?: return "No APK found in Downloads."
                else -> contactVcard(context, dir, text) ?: return "Contact not found."
            }
            val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", target)
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = when (kind) {
                    "photo" -> "image/*"
                    "video" -> "video/*"
                    "apk" -> "application/vnd.android.package-archive"
                    else -> "text/x-vcard"
                }
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            // Prefer WhatsApp when installed; otherwise let the user pick any app.
            // A hardcoded package used to fail on phones with WhatsApp Business only.
            val waInstalled = runCatching {
                context.packageManager.getApplicationInfo("com.whatsapp", 0)
            }.isSuccess
            val chooser = if (waInstalled) {
                send.setPackage("com.whatsapp")
                send
            } else {
                android.content.Intent.createChooser(send, "Share $kind")
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            "Sharing the $kind — pick the chat."
        } catch (e: Exception) {
            "Could not share the $kind: ${e.message}"
        }
    }

    private fun latestFrom(
        context: Context,
        uri: android.net.Uri,
        dir: java.io.File,
        prefix: String
    ): java.io.File? {
        // On Android 11+ MediaColumns.DATA is deprecated and can be null/blocked by
        // scoped storage. Open the item through its content://Uri instead.
        val projection = arrayOf(android.provider.MediaStore.MediaColumns._ID)
        context.contentResolver.query(uri, projection, null, null, "date_added DESC LIMIT 1")?.use { c ->
            if (c.moveToFirst()) {
                val id = c.getLong(0)
                val itemUri = android.content.ContentUris.withAppendedId(uri, id)
                val ext = if (uri == android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI) ".mp4" else ".jpg"
                val out = java.io.File(dir, "${prefix}_$id$ext")
                context.contentResolver.openInputStream(itemUri)?.use { i ->
                    out.outputStream().use { o -> i.copyTo(o) }
                } ?: return null
                return out
            }
        }
        return null
    }

    private fun latestApk(context: Context, dir: java.io.File): java.io.File? {
        // Direct access to /Download is blocked by scoped storage on Android 11+;
        // MediaStore.Downloads is the supported way to read the newest APK.
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val downloads = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val projection = arrayOf(
                android.provider.MediaStore.MediaColumns._ID,
                android.provider.MediaStore.MediaColumns.DISPLAY_NAME
            )
            context.contentResolver.query(
                downloads, projection, null, null,
                "${android.provider.MediaStore.MediaColumns.DATE_ADDED} DESC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1).orEmpty()
                    if (!name.endsWith(".apk", true)) continue
                    val itemUri = android.content.ContentUris.withAppendedId(downloads, c.getLong(0))
                    val out = java.io.File(dir, name)
                    context.contentResolver.openInputStream(itemUri)?.use { i ->
                        out.outputStream().use { o -> i.copyTo(o) }
                    } ?: continue
                    return out
                }
            }
            return null
        }
        // Android 8-10: READ_EXTERNAL_STORAGE grants direct access to the public folder.
        return runCatching {
            val downloads = android.os.Environment
                .getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            val newest = downloads.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".apk", true) }
                ?.maxByOrNull { it.lastModified() } ?: return null
            val out = java.io.File(dir, newest.name)
            newest.copyTo(out, overwrite = true)
            out
        }.getOrNull()
    }

    private fun contactVcard(context: Context, dir: java.io.File, text: String): java.io.File? {
        val name = text.replace(Regex("(?i)(whatsapp|par|ko|contact|number|bhej[oa]?|send|karo|do)"), " ")
            .replace(Regex("\\s+"), " ").trim()
        val lookup = context.contentResolver.query(
            android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER
            ), null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(0) ?: continue
                val num = c.getString(1) ?: continue
                if (name.isNotBlank() && n.contains(name, true)) return@use n to num
                if (name.any { it.isDigit() } && num.replace(" ", "").contains(name.replace(" ", ""))) return@use n to num
            }
            null
        } ?: return null
        val file = java.io.File(dir, "contact.vcf")
        file.writeText("BEGIN:VCARD\nVERSION:3.0\nFN:${lookup.first}\nTEL;TYPE=CELL:${lookup.second}\nEND:VCARD\n")
        return file
    }

    /** Canned answers for the common friendly lines: no API call at all. */
    private fun chatReply(text: String): String? {
        val t = text.lowercase()
        return when {
            t.contains("thank") || t.contains("shukriya") -> "Anytime."
            t.contains("kaise ho") || t.contains("kaisi ho") || t.contains("kya haal") ||
                t.contains("how are you") -> "I'm fine — what should I do?"
            t.contains("tum kaun") || t.contains("your name") || t.contains("tumhara naam") ->
                "I'm Anya, your phone agent."
            t.contains("good morning") -> "Good morning."
            t.contains("good night") -> "Good night."
            t.contains("good evening") -> "Good evening."
            t.contains("kya kar rahi") -> "Just waiting for your next task."
            t.contains("hello") || t.contains("hi") || t.contains("hey") || t.contains("namaste") ||
                t.contains("नमस्ते") || t.contains("हैलो") || t.contains("हाय") ->
                "Hello! What should I do?"
            else -> null
        }
    }

    /** Screenshot ko Gallery me save karta hai (Pictures/Anya). */
    fun saveScreenshot(context: Context, base64Jpeg: String): String? = runCatching {
        val bytes = android.util.Base64.decode(base64Jpeg, android.util.Base64.DEFAULT)
        val name = "anya_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
            .format(java.util.Date()) + ".jpg"
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Anya")
            }
            val uri = context.contentResolver
                .insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return null
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        } else {
            val dir = java.io.File(
                android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_PICTURES
                ),
                "Anya"
            ).apply { mkdirs() }
            val file = java.io.File(dir, name)
            file.writeBytes(bytes)
            android.media.MediaScannerConnection.scanFile(
                context, arrayOf(file.absolutePath), arrayOf("image/jpeg"), null
            )
        }
        "Screenshot saved — Gallery me Pictures/Anya."
    }.getOrNull()

    private fun webSearch(context: Context, query: String): String {
        // Search: pehle Google app ka WEB_SEARCH intent (search seedha search app me
        // khulta hai); na mile to browser me google search URL.
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return "Kya search karna hai?"
        val searchIntent = android.content.Intent(android.content.Intent.ACTION_WEB_SEARCH)
            .putExtra(android.app.SearchManager.QUERY, trimmed)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        val viaSearchApp = runCatching {
            if (searchIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(searchIntent)
                true
            } else false
        }.getOrDefault(false)
        if (viaSearchApp) return "Searching the web for \"$trimmed\"."
        val intent = android.content.Intent(
            android.content.Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/search?q=" + Uri.encode(trimmed))
        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            "Searching the web for \"$trimmed\" in the browser."
        }.getOrElse { "Could not open the browser." }
    }

    /** Wi-Fi cannot be switched by an app on Android 10+, so open the system panel. */
    private fun wifiToggle(context: Context, on: Boolean): String {
        val intent = if (android.os.Build.VERSION.SDK_INT >= 29) {
            android.content.Intent(android.provider.Settings.Panel.ACTION_WIFI)
        } else {
            android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
        }
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            if (on) "Wi-Fi panel is open — switch it on." else "Wi-Fi panel is open — switch it off."
        }.getOrElse { "Could not open the Wi-Fi panel." }
    }

    private fun bluetoothToggle(context: Context, on: Boolean): String {
        // Android 10+ forbids apps from toggling Bluetooth directly, and a background
        // ACTION_REQUEST_ENABLE dialog is blocked by background-activity-start rules on
        // Android 11–16. Open the Bluetooth settings page instead.
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager)?.adapter
        val enabled = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
        val intent = android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            when {
                on && enabled -> "Bluetooth is on — settings opened."
                on -> "Bluetooth settings are open — switch it on there."
                else -> "Bluetooth settings are open — switch it off there."
            }
        }.getOrElse { "Could not open Bluetooth settings." }
    }

    private fun connectDevice(context: Context, kind: String, target: String): String {
        val action = if (kind == "wifi") android.provider.Settings.ACTION_WIFI_SETTINGS
        else android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
        val intent = android.content.Intent(action)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            "${if (kind == "wifi") "Wi-Fi" else "Bluetooth"} settings are open — tap \"$target\" to connect."
        }.getOrElse { "Could not open the settings page." }
    }

    private fun dial(context: Context, name: String): String {
        val number = com.anyaagent.app.agent.ContactResolver.resolve(context, name)
        val intent = android.content.Intent(android.content.Intent.ACTION_DIAL)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!number.isNullOrBlank()) intent.data = android.net.Uri.parse("tel:" + android.net.Uri.encode(number))
        return runCatching {
            context.startActivity(intent)
            if (number.isNullOrBlank()) "Dialer opened — $name ka number nahi mila."
            else "Dialer opened for $name."
        }.getOrElse { "Dialer nahi khul paya." }
    }

    private fun openApp(name: String): String? {
        val service = ScreenAgentService.instance ?: return null
        return if (service.openApp(name)) "$name  opened." else "$name  not found."
    }

    // ------------------------------------------------------- offline commands

    /**
     * WhatsApp/SMS bina kisi model ke. Number pata ho to seedha chat khulti hai,
     * naam ho to app khulti hai — contact chunna user ka kaam hai, guess karna galat hoga.
     */
    /** "Satyam ko call karo" — contact se number nikaal ke seedha call lagao. */
    private fun call(context: Context, target: String): String {
        var digits = target.filter { it.isDigit() }
        if (digits.length < 10) {
            digits = ContactResolver.resolve(context, target)?.filter { it.isDigit() }.orEmpty()
        }
        if (digits.length < 10) {
            return "\"$target\" contacts me  not found. Poora naam ya number say."
        }
        val canCall = context.checkSelfPermission(android.Manifest.permission.CALL_PHONE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        val uri = Uri.parse("tel:$digits")
        val action = if (canCall) android.content.Intent.ACTION_CALL else android.content.Intent.ACTION_DIAL
        val intent = android.content.Intent(action, uri)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            if (canCall) "Calling $target." else "Dialer me $target ka number opened — call dabao."
        }.getOrElse { "Could not place the call." }
    }

    private fun message(context: Context, target: String, body: String, whatsapp: Boolean): String {
        // Hard outgoing-secret guard: this is also the fallback path for local routes.
        if (Redactor.containsSensitiveData(body)) {
            return "OTP, password ya card jaisa sensitive text main nahi bhejungi. Aap khud bhejiye."
        }
        var digits = target.filter { it.isDigit() }
        if (digits.length < 10) {
            // Naam se number: contacts me dhoondo (OpenDroid isi tarah karta hai).
            digits = ContactResolver.resolve(context, target)?.filter { it.isDigit() }.orEmpty()
        }
        if (whatsapp) {
            if (digits.length >= 10) {
                val url = "https://wa.me/$digits" +
                    if (body.isNotBlank()) "?text=" + Uri.encode(body) else ""
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                return runCatching {
                    context.startActivity(intent)
                    "WhatsApp $digits ke liye khul gaya — bhej do."
                }.getOrElse { "WhatsApp nahi khul paya." }
            }
            val launch = context.packageManager.getLaunchIntentForPackage("com.whatsapp")
            return runCatching {
                if (launch == null) {
                    "WhatsApp is phone me nahi hai."
                } else {
                    launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launch)
                    "WhatsApp opened — $target chun ke bhejo."
                }
            }.getOrElse { "WhatsApp nahi khul paya." }
        }

        val uri = when {
            digits.length >= 6 ->
                Uri.parse("smsto:$digits" + if (body.isNotBlank()) "?body=" + Uri.encode(body) else "")
            body.isNotBlank() -> Uri.parse("smsto:?body=" + Uri.encode(body))
            else -> Uri.parse("smsto:")
        }
        val intent = android.content.Intent(android.content.Intent.ACTION_SENDTO, uri)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            if (digits.length >= 6) "SMS opened $digits ke liye — bhej do."
            else "SMS app opened — $target chun ke bhej do."
        }.getOrElse { "Message app nahi khul paya." }
    }

    private fun openSettings(context: Context, section: String): String {
        val action = when (section) {
            "wifi" -> android.provider.Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
            "display" -> android.provider.Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> android.provider.Settings.ACTION_SOUND_SETTINGS
            "battery" -> android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS
            "storage" -> android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "apps" -> android.provider.Settings.ACTION_APPLICATION_SETTINGS
            else -> android.provider.Settings.ACTION_SETTINGS
        }
        val intent = android.content.Intent(action)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            "Settings khol diye ($section)."
        }.getOrElse { "Settings nahi khul paye." }
    }

    private fun navigate(context: Context, place: String): String {
        val uri = Uri.parse("geo:0,0?q=" + Uri.encode(place))
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            "$place ka rasta  opened."
        }.getOrElse { "Maps nahi khul paya." }
    }

    private fun camera(context: Context): String {
        val intent = android.content.Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            "Camera opened — kheencho."
        }.getOrElse { "Camera nahi khul paya." }
    }

    // ------------------------------------------------------- answer actions

    /**
     * Actions that answer the user instead of tapping: read the screen, read SMS,
     * send a message. They end the task with one spoken line and cost 0 tokens.
     */
    fun answer(context: Context, action: AgentAction): String? = when (action) {
        AgentAction.ReadScreen -> {
            val snapshot = ScreenAgentService.instance?.snapshot()
            if (snapshot == null) {
                "Screen padhne ke liye accessibility on karo."
            } else {
                val text = snapshot.nodes
                    .mapNotNull { it.text.takeIf { t -> t.isNotBlank() } }
                    .distinct()
                    .joinToString(", ")
                if (text.isBlank()) "Screen par koi padhne layak text nahi hai."
                else "Screen par likha hai: ${text.take(400)}"
            }
        }
        is AgentAction.SmsRead -> smsRead(context, action.filter)
        is AgentAction.SmsSend -> message(context, action.to, action.text, whatsapp = false)
        is AgentAction.WaSend -> message(context, action.to, action.text, whatsapp = true)
        is AgentAction.WaReply -> message(context, action.to, action.text, whatsapp = true)
        is AgentAction.Call -> call(context, action.to)
        is AgentAction.WaRead -> waRead(context, action.filter)
        else -> null
    }

    /** Latest SMS straight from the inbox: no model, no screen tapping. */
    private fun smsRead(context: Context, filter: String): String {
        val granted = context.checkSelfPermission(android.Manifest.permission.READ_SMS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) {
            return "SMS padhne ke liye READ_SMS permission chahiye. App settings me de do, phir say."
        }
        return runCatching {
            val cursor = context.contentResolver.query(
                Uri.parse("content://sms/inbox"),
                arrayOf("address", "body"),
                null,
                null,
                "date DESC"
            ) ?: return "SMS inbox  not found."
            cursor.use {
                if (!it.moveToFirst()) return "Inbox khaali hai."
                val wanted = if (filter.equals("unread", true)) 3 else 1
                val sb = StringBuilder()
                var read = 0
                while (read < wanted) {
                    val from = it.getString(0).orEmpty()
                    val body = it.getString(1).orEmpty()
                    sb.append("$from: ${body.take(90)}. ")
                    read++
                    if (!it.moveToNext()) break
                }
                "SMS: $sb"
            }
        }.getOrElse { "SMS padh nahi payi: ${it.message}" }
    }

    /** Reads recent WhatsApp/Telegram/message notifications captured by AnyaNotificationListener. */
    private fun waRead(context: Context, filter: String): String {
        val q = filter.trim().lowercase()
        val live = com.anyaagent.app.service.RecentNotifications.all()
            .filter {
                val p = it.pkg.lowercase()
                p.contains("whatsapp") || p.contains("telegram") || p.contains("messaging")
            }
            .filter { q.isBlank() || q == "latest" || q == "unread" || it.title.lowercase().contains(q) }
        if (live.isNotEmpty()) {
            return live.take(3).joinToString("; ") { "${it.title}: ${it.text.take(80)}" }
        }
        val logged = com.anyaagent.app.service.RecentEvents.all()
            .filter { it.kind == "message" }
            .filter { q.isBlank() || q == "latest" || q == "unread" || it.who.lowercase().contains(q) }
        if (logged.isNotEmpty()) {
            return logged.take(3).joinToString("; ") { "${it.who}: ${it.text.take(80)}" }
        }
        val enabled = androidx.core.app.NotificationManagerCompat
            .getEnabledListenerPackages(context)
            .contains(context.packageName)
        return if (enabled) {
            "Abhi koi naya WhatsApp ya message notification nahi aaya hai."
        } else {
            "WhatsApp messages padhne ke liye Notification Access chahiye — Settings me on karo."
        }
    }

    private fun two(value: Int): String = if (value < 10) "0$value" else "$value"
}
