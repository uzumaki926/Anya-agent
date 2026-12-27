package com.anyaagent.app.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class ChatMessage(
    val fromUser: Boolean,
    val text: String,
    val time: Long = System.currentTimeMillis(),
    val error: Boolean = false
)

/** Keeps the conversation on the device so it is still there after a restart. */
class SessionLog(context: Context) {

    private val sp = context.getSharedPreferences("anya_session", Context.MODE_PRIVATE)

    fun load(): List<ChatMessage> {
        val raw = sp.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                ChatMessage(
                    fromUser = o.optBoolean("u"),
                    text = o.optString("t"),
                    time = o.optLong("ts"),
                    error = o.optBoolean("e")
                )
            }
        }.getOrDefault(emptyList())
    }

    fun save(messages: List<ChatMessage>) {
        val array = JSONArray()
        messages.takeLast(200).forEach { m ->
            array.put(
                JSONObject()
                    .put("u", m.fromUser)
                    .put("t", m.text)
                    .put("ts", m.time)
                    .put("e", m.error)
            )
        }
        sp.edit().putString(KEY, array.toString()).apply()
    }

    /** Rolling summary of the messages that were folded out of the chat (see ConversationSummary). */
    fun loadSummary(): String = sp.getString(SUMMARY_KEY, null).orEmpty()

    fun saveSummary(summary: String) {
        sp.edit().putString(SUMMARY_KEY, summary).apply()
    }

    fun clear() = sp.edit().remove(KEY).remove(SUMMARY_KEY).apply()

    companion object {
        private const val KEY = "messages"
        private const val SUMMARY_KEY = "summary"
    }
}
