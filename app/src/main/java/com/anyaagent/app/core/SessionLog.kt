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

/**
 * Keeps the conversation on the device so it is still there after a restart.
 *
 * Three pieces are stored:
 *  - the chat itself (last 200 messages),
 *  - the rolling summary of older chat (written by ConversationSummarizer),
 *  - the pending messages: old chat that has left the screen but is not summarised yet.
 *    They stay here until a summary has been written, so a crash or no network does not lose them.
 */
class SessionLog(context: Context) {

    private val sp = context.getSharedPreferences("anya_session", Context.MODE_PRIVATE)

    fun load(): List<ChatMessage> = decode(sp.getString(KEY, null))

    fun save(messages: List<ChatMessage>) {
        sp.edit().putString(KEY, encode(messages.takeLast(200))).apply()
    }

    fun loadSummary(): String = sp.getString(SUMMARY_KEY, null).orEmpty()

    /** Old messages that are waiting to be folded into the summary (oldest first). */
    @Synchronized
    fun loadPending(): List<ChatMessage> = decode(sp.getString(PENDING_KEY, null))

    @Synchronized
    fun appendPending(messages: List<ChatMessage>) {
        if (messages.isEmpty()) return
        val all = loadPending() + messages
        sp.edit().putString(PENDING_KEY, encode(all)).apply()
    }

    /** Writes the new summary and drops the [processed] oldest pending messages, in one step. */
    @Synchronized
    fun commitSummary(processed: Int, summary: String) {
        val rest = loadPending().drop(processed)
        sp.edit()
            .putString(SUMMARY_KEY, summary)
            .putString(PENDING_KEY, encode(rest))
            .apply()
    }

    fun clear() = sp.edit().remove(KEY).remove(SUMMARY_KEY).remove(PENDING_KEY).apply()

    private fun encode(messages: List<ChatMessage>): String {
        val array = JSONArray()
        messages.forEach { m ->
            array.put(
                JSONObject()
                    .put("u", m.fromUser)
                    .put("t", m.text)
                    .put("ts", m.time)
                    .put("e", m.error)
            )
        }
        return array.toString()
    }

    private fun decode(raw: String?): List<ChatMessage> {
        if (raw == null) return emptyList()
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

    companion object {
        private const val KEY = "messages"
        private const val SUMMARY_KEY = "summary"
        private const val PENDING_KEY = "pending"
    }
}
