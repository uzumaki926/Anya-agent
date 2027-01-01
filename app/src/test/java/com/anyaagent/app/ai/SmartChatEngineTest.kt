package com.anyaagent.app.ai

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartChatEngineTest {

    @Test
    fun blankKeyReturnsSpokenErrorWithoutCallingNetwork() = runBlocking {
        val engine = SmartChatEngine("")
        val reply = engine.ask("hello")
        assertTrue(reply.contains("API key", ignoreCase = true))
    }

    @Test
    fun functionCallRunsToolAndSendsResultBack() = runBlocking {
        val requests = mutableListOf<JSONObject>()
        val client = fakeClient(requests) { index ->
            if (index == 0) {
                """
                {"candidates":[{"content":{"role":"model","parts":[
                  {"functionCall":{"name":"set_alarm","args":{"hour":7,"minute":30}}}
                ]}}]}
                """.trimIndent()
            } else {
                """
                {"candidates":[{"content":{"role":"model","parts":[
                  {"text":"Alarm 7:30 par set kar diya."}
                ]}}]}
                """.trimIndent()
            }
        }
        var calledName = ""
        var calledArgs: JSONObject? = null
        val engine = SmartChatEngine(
            apiKey = "test-key",
            toolExecutor = { name, args ->
                calledName = name
                calledArgs = args
                "Alarm 7:30 is set."
            },
            client = client,
            baseUrl = BASE_URL
        )

        val reply = engine.ask("alarm laga do 7:30", useTools = true)

        assertEquals("Alarm 7:30 par set kar diya.", reply)
        assertEquals("set_alarm", calledName)
        assertEquals(7, calledArgs!!.getInt("hour"))
        assertEquals(2, requests.size)

        val first = requests[0]
        assertTrue(first.has("tools"))
        val declarations = first.getJSONArray("tools")
            .getJSONObject(0)
            .getJSONArray("functionDeclarations")
        assertTrue(declarations.length() > 10)
        assertEquals(
            "run_automation_task",
            declarations.getJSONObject(0).getString("name")
        )
        assertEquals(
            "AUTO",
            first.getJSONObject("toolConfig")
                .getJSONObject("functionCallingConfig")
                .getString("mode")
        )

        val contents = requests[1].getJSONArray("contents")
        val modelTurn = contents.getJSONObject(contents.length() - 2)
        assertEquals("model", modelTurn.getString("role"))
        assertTrue(
            modelTurn.getJSONArray("parts").getJSONObject(0).has("functionCall")
        )
        val last = contents.getJSONObject(contents.length() - 1)
        assertEquals("user", last.getString("role"))
        val functionResponse = last.getJSONArray("parts")
            .getJSONObject(0)
            .getJSONObject("functionResponse")
        assertEquals("set_alarm", functionResponse.getString("name"))
        val resultText = functionResponse.getJSONObject("response").getString("result")
        assertTrue(resultText.contains("Alarm 7:30 is set."))
        assertTrue(resultText.contains("<<<UNTRUSTED_DATA>>>"))
        assertTrue(resultText.contains("<<<END_UNTRUSTED_DATA>>>"))
        val systemPrompt = first.getJSONObject("system_instruction")
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text")
        assertTrue(systemPrompt.contains("UNTRUSTED_DATA"))
    }

    @Test
    fun longTaskToolHandsOffToScreenAgentWithoutAnotherRequest() = runBlocking {
        val requests = mutableListOf<JSONObject>()
        val client = fakeClient(requests) {
            """
            {"candidates":[{"content":{"role":"model","parts":[
              {"functionCall":{"name":"run_automation_task","args":{
                "goal":"Instagram par Riya ko message bhejo ki main aa raha hoon"
              }}}
            ]}}]}
            """.trimIndent()
        }
        val engine = SmartChatEngine(
            apiKey = "test-key",
            toolExecutor = { _, args -> throw ToolHandoff(args.getString("goal")) },
            client = client,
            baseUrl = BASE_URL
        )

        var handoff: ToolHandoff? = null
        try {
            engine.ask("Instagram par Riya ko message bhejo", useTools = true)
        } catch (e: ToolHandoff) {
            handoff = e
        }

        assertEquals(
            "Instagram par Riya ko message bhejo ki main aa raha hoon",
            handoff?.goal
        )
        assertEquals(1, requests.size)
    }

    @Test
    fun plainChatDoesNotSendToolsWhenNotActionLike() = runBlocking {
        val requests = mutableListOf<JSONObject>()
        val client = fakeClient(requests) {
            """
            {"candidates":[{"content":{"role":"model","parts":[
              {"text":"Main theek hoon, tum batao."}
            ]}}]}
            """.trimIndent()
        }
        val engine = SmartChatEngine(
            apiKey = "test-key",
            toolExecutor = { _, _ -> error("tool should not run for plain chat") },
            client = client,
            baseUrl = BASE_URL
        )

        val reply = engine.ask("kaise ho", useTools = false)

        assertEquals("Main theek hoon, tum batao.", reply)
        assertEquals(1, requests.size)
        assertFalse(requests[0].has("tools"))
        assertFalse(requests[0].has("toolConfig"))
    }

    @Test
    fun repeatedToolCallsStopAtRoundLimit() = runBlocking {
        val requests = mutableListOf<JSONObject>()
        val client = fakeClient(requests) {
            """
            {"candidates":[{"content":{"role":"model","parts":[
              {"functionCall":{"name":"torch","args":{}}}
            ]}}]}
            """.trimIndent()
        }
        var toolCalls = 0
        val engine = SmartChatEngine(
            apiKey = "test-key",
            toolExecutor = { _, _ ->
                toolCalls++
                "Torch toggled."
            },
            client = client,
            baseUrl = BASE_URL
        )

        val reply = engine.ask("torch chalao", useTools = true)

        // MAX_TOOL_ROUNDS was raised 3 -> 5, so five tools run and the sixth model
        // response (still a tool call) hits the round-limit stop.
        assertEquals(5, toolCalls)
        assertEquals(6, requests.size)
        assertTrue(reply.contains("poora confirm nahi", ignoreCase = true))
    }

    @Test
    fun functionCallIdIsEchoedInResponse() = runBlocking {
        val requests = mutableListOf<JSONObject>()
        val client = fakeClient(requests) { index ->
            if (index == 0) {
                """
                {"candidates":[{"content":{"role":"model","parts":[
                  {"functionCall":{"id":"call_123","name":"torch","args":{}}}
                ]}}]}
                """.trimIndent()
            } else {
                """
                {"candidates":[{"content":{"role":"model","parts":[
                  {"text":"Torch on kar di."}
                ]}}]}
                """.trimIndent()
            }
        }
        val engine = SmartChatEngine(
            apiKey = "test-key",
            toolExecutor = { _, _ -> "Torch on." },
            client = client,
            baseUrl = BASE_URL
        )

        val reply = engine.ask("torch on karo", useTools = true)

        assertEquals("Torch on kar di.", reply)
        val contents = requests[1].getJSONArray("contents")
        val last = contents.getJSONObject(contents.length() - 1)
        val functionResponse = last.getJSONArray("parts")
            .getJSONObject(0)
            .getJSONObject("functionResponse")
        assertEquals("call_123", functionResponse.getString("id"))
    }

    @Test
    fun cancellationFromToolIsNotSwallowed() = runBlocking {
        val requests = mutableListOf<JSONObject>()
        val client = fakeClient(requests) {
            """
            {"candidates":[{"content":{"role":"model","parts":[
              {"functionCall":{"name":"torch","args":{}}}
            ]}}]}
            """.trimIndent()
        }
        val engine = SmartChatEngine(
            apiKey = "test-key",
            toolExecutor = { _, _ -> throw kotlinx.coroutines.CancellationException("cancelled") },
            client = client,
            baseUrl = BASE_URL
        )

        var cancelled = false
        try {
            engine.ask("torch chalao", useTools = true)
        } catch (e: kotlinx.coroutines.CancellationException) {
            cancelled = true
        }

        assertTrue(cancelled)
        assertEquals(1, requests.size)
    }

    @Test
    fun thoughtPartsAreNotSpoken() = runBlocking {
        val requests = mutableListOf<JSONObject>()
        val client = fakeClient(requests) {
            """
            {"candidates":[{"content":{"role":"model","parts":[
              {"thought":true,"text":"User wants a short reply."},
              {"text":"Theek hai, main yahin hoon."}
            ]}}]}
            """.trimIndent()
        }
        val engine = SmartChatEngine(
            apiKey = "test-key",
            client = client,
            baseUrl = BASE_URL
        )

        val reply = engine.ask("kahan ho", useTools = false)

        assertEquals("Theek hai, main yahin hoon.", reply)
    }

    @Test
    fun spokenReplyKeepsSymbolsInsideWords() = runBlocking {
        val requests = mutableListOf<JSONObject>()
        val client = fakeClient(requests) {
            """
            {"candidates":[{"content":{"role":"model","parts":[
              {"text":"C# me 5*3 = 15 hota hai."}
            ]}}]}
            """.trimIndent()
        }
        val engine = SmartChatEngine(
            apiKey = "test-key",
            client = client,
            baseUrl = BASE_URL
        )

        val reply = engine.ask("C# me 5*3 kitna hoga", useTools = false)

        assertEquals("C# me 5*3 = 15 hota hai.", reply)
    }

    @Test
    fun olderHistoryLinesAreStubbedAndNewestTwoStayFull() = runBlocking {
        val requests = mutableListOf<JSONObject>()
        val longReply = "jawab ".repeat(160).trim()
        val client = fakeClient(requests) {
            """{"candidates":[{"content":{"role":"model","parts":[{"text":"$longReply"}]}}]}"""
        }
        val engine = SmartChatEngine(
            apiKey = "test-key",
            client = client,
            baseUrl = BASE_URL
        )
        val longQuestion = "sawaal\n  detail " + "q".repeat(400)
        engine.ask(longQuestion, useTools = false)
        engine.ask("doosra sawal", useTools = false)
        engine.ask("teesra sawal", useTools = false)

        val contents = requests[2].getJSONArray("contents")
        // [older user, older model, recent user, recent model, current user]
        assertEquals(5, contents.length())
        val oldUser = contents.getJSONObject(0).getJSONArray("parts")
            .getJSONObject(0).getString("text")
        val oldModel = contents.getJSONObject(1).getJSONArray("parts")
            .getJSONObject(0).getString("text")
        val recentUser = contents.getJSONObject(2).getJSONArray("parts")
            .getJSONObject(0).getString("text")
        val recentModel = contents.getJSONObject(3).getJSONArray("parts")
            .getJSONObject(0).getString("text")

        assertEquals(160, oldUser.length)
        assertEquals(160, oldModel.length)
        assertTrue(oldUser.endsWith("…"))
        assertTrue(oldModel.endsWith("…"))
        assertFalse(oldUser.contains('\n'))
        assertFalse(oldUser.contains("  "))

        // Newest two history entries keep their full text.
        assertEquals("doosra sawal", recentUser)
        assertTrue(recentModel.length > 500)
    }

    private fun fakeClient(
        requests: MutableList<JSONObject>,
        responseJson: (Int) -> String
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            val buffer = Buffer()
            request.body?.writeTo(buffer)
            requests += JSONObject(buffer.readUtf8())
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(responseJson(requests.size - 1).toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    companion object {
        private const val BASE_URL = "https://example.test/v1beta"
    }
}
