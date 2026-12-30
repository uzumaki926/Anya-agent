package com.anyaagent.app.ai

import android.content.Context
import com.anyaagent.app.agent.AgentAction
import com.anyaagent.app.agent.AssistantBrain
import com.anyaagent.app.agent.ContactResolver
import com.anyaagent.app.agent.DeviceActions
import com.anyaagent.app.agent.DirectOp
import com.anyaagent.app.agent.Intent
import com.anyaagent.app.agent.Redactor
import com.anyaagent.app.service.ScreenAgentService
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/** Signals MainActivity to stop chat and hand a long goal to the full screen agent. */
class ToolHandoff(val goal: String) : Exception("handoff")

/**
 * Runs the Gemini function calls using the same Android actions as the existing
 * agent, so chat and automation share permissions, safety checks and spoken lines.
 */
class PhoneToolExecutor(context: Context) {

    private val appContext = context.applicationContext

    suspend fun execute(name: String, args: JSONObject): String = try {
        when (name) {
            "run_automation_task" -> {
                val goal = text(args, "goal")
                if (goal.isBlank()) "Task ka goal missing tha."
                else throw ToolHandoff(goal.take(800))
            }

            "open_app" -> {
                val app = text(args, "name")
                if (app.isBlank()) "App ka naam nahi mila."
                else DeviceActions.run(appContext, Intent.OpenApp(app))
                    ?: "App open nahi hua. Screen Control (accessibility) on karo."
            }

            "set_alarm" -> {
                val hour = args.optInt("hour", -1)
                val minute = args.optInt("minute", -1)
                if (hour !in 0..23 || minute !in 0..59) {
                    "Alarm ka time sahi nahi tha."
                } else {
                    DeviceActions.run(appContext, Intent.SetAlarm(hour, minute))
                        ?: "Alarm set nahi hua."
                }
            }

            "set_timer" -> {
                val seconds = args.optInt("seconds", 0)
                if (seconds <= 0) "Timer ka time sahi nahi tha."
                else DeviceActions.run(
                    appContext,
                    Intent.SetTimer(seconds.coerceIn(5, 86_400))
                ) ?: "Timer set nahi hua."
            }

            "set_reminder" -> {
                val reminderText = text(args, "text")
                val time = text(args, "time")
                val repeat = text(args, "repeat").ifBlank { "none" }
                if (reminderText.isBlank() || time.isBlank()) {
                    "Reminder ka text ya time missing tha."
                } else {
                    AssistantBrain.scheduleReminder(
                        appContext,
                        DirectOp.SetReminderRaw(reminderText, time, repeat)
                    ) ?: "Reminder ka time samajh nahi aaya. Time clearly bolo."
                }
            }

            "list_reminders" ->
                DeviceActions.run(appContext, Intent.ListReminders) ?: "Reminders nahi mile."

            "cancel_reminder" -> {
                val query = text(args, "query").ifBlank { "all" }
                DeviceActions.run(appContext, Intent.CancelReminder(query))
                    ?: "Reminder cancel nahi hua."
            }

            "torch" -> DeviceActions.run(appContext, Intent.Torch) ?: "Torch control nahi hua."

            "volume" -> {
                val up = text(args, "direction").equals("up", ignoreCase = true)
                DeviceActions.run(appContext, Intent.Volume(up)) ?: "Volume change nahi hua."
            }

            "media" -> {
                val action = text(args, "action").ifBlank { "play" }
                DeviceActions.run(appContext, Intent.Media(action)) ?: "Media control nahi hua."
            }

            "call" -> {
                val to = text(args, "to")
                if (to.isBlank()) "Kisko call karna hai, naam ya number bolo."
                else DeviceActions.answer(appContext, AgentAction.Call(to))
                    ?: "Call nahi lag payi."
            }

            "send_whatsapp" -> sendWhatsApp(text(args, "to"), text(args, "text"))

            "send_sms" -> {
                val to = text(args, "to")
                val body = text(args, "text")
                if (to.isBlank() || body.isBlank()) {
                    "Message ke liye contact aur text dono chahiye."
                } else if (Redactor.containsSensitiveData(body)) {
                    "Main OTP, password ya card jaisi sensitive cheez nahi bhej sakti."
                } else {
                    DeviceActions.answer(appContext, AgentAction.SmsSend(to, body))
                        ?: "SMS app open nahi hua."
                }
            }

            "read_sms" -> {
                val filter = text(args, "filter").ifBlank { "latest" }
                DeviceActions.answer(appContext, AgentAction.SmsRead(filter))
                    ?: "SMS read nahi ho paye."
            }

            "read_whatsapp" -> {
                val filter = text(args, "filter").ifBlank { "latest" }
                DeviceActions.answer(appContext, AgentAction.WaRead(filter))
                    ?: "WhatsApp messages read nahi ho paye."
            }

            "open_settings" -> {
                val section = text(args, "section").ifBlank { "main" }
                DeviceActions.run(appContext, Intent.OpenSettings(section))
                    ?: "Settings open nahi hui."
            }

            "wifi" -> {
                val on = args.optBoolean("on", true)
                DeviceActions.run(appContext, Intent.Wifi(on)) ?: "Wi-Fi panel open nahi hua."
            }

            "bluetooth" -> {
                val on = args.optBoolean("on", true)
                DeviceActions.run(appContext, Intent.Bluetooth(on)) ?: "Bluetooth settings open nahi hui."
            }

            "web_search" -> {
                val query = text(args, "query")
                if (query.isBlank()) "Kya search karna hai?"
                else DeviceActions.run(appContext, Intent.WebSearch(query)) ?: "Search open nahi hua."
            }

            "youtube_search" -> {
                val query = text(args, "query")
                if (query.isBlank()) "YouTube par kya search karna hai?"
                else DeviceActions.run(appContext, Intent.YouTubeSearch(query))
                    ?: "YouTube search open nahi hua."
            }

            "navigate" -> {
                val place = text(args, "place")
                if (place.isBlank()) "Kis jagah ka rasta chahiye?"
                else DeviceActions.run(appContext, Intent.Navigate(place)) ?: "Maps open nahi hua."
            }

            "read_screen" ->
                DeviceActions.answer(appContext, AgentAction.ReadScreen)
                    ?: "Screen read nahi ho payi."

            "screen_action" -> screenAction(text(args, "action"))

            "screenshot" -> {
                val base64 = ScreenAgentService.instance?.screenshotBase64()
                if (base64.isNullOrBlank()) {
                    "Screenshot nahi mila. Screen Control on karo ya phone support nahi karta."
                } else {
                    DeviceActions.saveScreenshot(appContext, base64) ?: "Screenshot save nahi hua."
                }
            }

            else -> "Ye tool available nahi hai: $name"
        }
    } catch (e: ToolHandoff) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        "Tool fail hua: ${e.message ?: "unknown error"}"
    }

    private suspend fun sendWhatsApp(to: String, body: String): String {
        if (to.isBlank() || body.isBlank()) return "WhatsApp message ke liye contact aur text dono chahiye."
        if (Redactor.containsSensitiveData(body)) {
            return "Main OTP, password ya card jaisi sensitive cheez nahi bhej sakti."
        }
        com.anyaagent.app.core.AutoReply.noteUserReply(appContext)
        var digits = to.filter { it.isDigit() }
        if (digits.length < 10) {
            digits = ContactResolver.resolve(appContext, to)
                ?.let { ContactResolver.whatsappDigits(it) }
                .orEmpty()
        }
        if (digits.length >= 10) {
            DeviceActions.answer(appContext, AgentAction.WaSend(digits, body))
            val sent = ScreenAgentService.instance?.sendWhatsApp() == true
            return if (sent) "Message sent to $to." else "WhatsApp chat opened for $to, send verify nahi hua."
        }
        return DeviceActions.answer(appContext, AgentAction.WaSend(to, body))
            ?: "WhatsApp open nahi hua."
    }

    private fun screenAction(action: String): String {
        val result = when (action.lowercase()) {
            "back" -> DeviceActions.run(appContext, Intent.Back)
            "home" -> DeviceActions.run(appContext, Intent.Home)
            "recents" -> DeviceActions.run(appContext, Intent.Recents)
            "scroll_up" -> DeviceActions.run(appContext, Intent.Scroll("up"))
            "scroll_down" -> DeviceActions.run(appContext, Intent.Scroll("down"))
            else -> return "Screen action samajh nahi aaya."
        }
        return result ?: "Screen Control (accessibility) on karo, tabhi screen action ho payega."
    }

    private fun text(args: JSONObject, key: String): String = args.optString(key).trim()
}
