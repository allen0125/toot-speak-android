package com.allen0125.tootspeak.ai

import com.allen0125.tootspeak.model.Lesson
import com.allen0125.tootspeak.model.LessonSentence
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AIClientTest {
    /** Records requests and answers from a script. */
    private class FakeTransport(private val replies: MutableList<HttpResult>) : AITransport {
        val requests = mutableListOf<Request>()
        val bodies = mutableListOf<String>()
        override suspend fun execute(request: Request): HttpResult {
            requests += request
            bodies += request.body?.let { Buffer().also(it::writeTo).readUtf8() } ?: ""
            return replies.removeAt(0)
        }
    }

    private fun config(wire: AIWireProtocol, base: String = "https://api.example.com/v1") =
        ResolvedAIConfig("custom", "Test", wire, base, "test-model", "sk-test", jsonMode = true)

    private fun openAIReply(content: String) =
        HttpResult(200, """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":${JsonPrimitive(content)}}}]}""")

    private fun anthropicReply(text: String) =
        HttpResult(200, """{"stop_reason":"end_turn","content":[{"type":"text","text":${JsonPrimitive(text)}}]}""")

    @Test
    fun openAIRequestUsesJsonModeAndBearerKey() = runTest {
        val transport = FakeTransport(mutableListOf(openAIReply("{\"ok\": true}")))
        val reply = AIClient(config(AIWireProtocol.OPENAI_COMPATIBLE), transport, retryDelayMs = 0).ping()
        assertEquals("{\"ok\": true}", reply)
        val request = transport.requests.single()
        assertEquals("https://api.example.com/v1/chat/completions", request.url.toString())
        assertEquals("Bearer sk-test", request.header("Authorization"))
        val body = Json.parseToJsonElement(transport.bodies.single()).jsonObject
        assertEquals("json_object", body["response_format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertFalse(body.containsKey("temperature"))
    }

    @Test
    fun retriesWithoutJsonModeWhenRejected() = runTest {
        val transport = FakeTransport(mutableListOf(
            HttpResult(400, """{"error":{"message":"Unsupported parameter: response_format"}}"""),
            openAIReply("{}"),
        ))
        AIClient(config(AIWireProtocol.OPENAI_COMPATIBLE), transport, retryDelayMs = 0).complete("s", "u", Json.parseToJsonElement("{}").jsonObject)
        assertEquals(2, transport.requests.size)
        assertFalse(Json.parseToJsonElement(transport.bodies[1]).jsonObject.containsKey("response_format"))
    }

    @Test
    fun retriesRateLimitsThenSucceeds() = runTest {
        val transport = FakeTransport(mutableListOf(HttpResult(429, "{}"), HttpResult(503, "{}"), openAIReply("done")))
        val text = AIClient(config(AIWireProtocol.OPENAI_COMPATIBLE), transport, retryDelayMs = 0).complete("s", "u", null)
        assertEquals("done", text)
        assertEquals(3, transport.requests.size)
    }

    @Test
    fun anthropicRequestShape() = runTest {
        val transport = FakeTransport(mutableListOf(anthropicReply("{\"ok\":true}")))
        AIClient(config(AIWireProtocol.ANTHROPIC, "https://proxy.example.com/v1"), transport).ping()
        val request = transport.requests.single()
        assertEquals("https://proxy.example.com/v1/messages", request.url.toString())
        assertEquals("sk-test", request.header("x-api-key"))
        assertEquals(AIClient.ANTHROPIC_VERSION, request.header("anthropic-version"))
        assertNull(request.header("anthropic-beta")) // fallbacks only on api.anthropic.com
        val body = Json.parseToJsonElement(transport.bodies.single()).jsonObject
        assertEquals("json_schema", body["output_config"]!!.jsonObject["format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertFalse(body.containsKey("temperature"))
    }

    @Test
    fun refusalAndTruncationAreErrors() = runTest {
        val refusal = FakeTransport(mutableListOf(HttpResult(200, """{"stop_reason":"refusal","stop_details":{"category":"policy"},"content":[]}""")))
        try {
            AIClient(config(AIWireProtocol.ANTHROPIC), refusal).complete("s", "u", null)
            fail("expected a refusal")
        } catch (e: AIException.Refused) {
            assertTrue(e.message!!.contains("policy"))
        }
        val truncated = FakeTransport(mutableListOf(HttpResult(200, """{"choices":[{"finish_reason":"length","message":{"content":"{"}}]}""")))
        try {
            AIClient(config(AIWireProtocol.OPENAI_COMPATIBLE), truncated).complete("s", "u", null)
            fail("expected truncation")
        } catch (_: AIException.Truncated) {
        }
    }

    @Test
    fun recipientGuardKeepsRequestsUnderTheApprovedBase() {
        assertTrue(RecipientGuard.allows("https://api.example.com/v1", "https://api.example.com/v1/chat/completions"))
        assertFalse(RecipientGuard.allows("https://api.example.com/v1", "https://evil.example.com/v1/chat/completions"))
        assertFalse(RecipientGuard.allows("https://api.example.com/v1", "https://api.example.com/v2/chat"))
        assertFalse(RecipientGuard.allows("https://api.example.com/v1", "http://api.example.com/v1/chat"))
    }

    @Test
    fun listModelsStripsGeminiPrefix() = runTest {
        val transport = FakeTransport(mutableListOf(HttpResult(200, """{"data":[{"id":"models/gemini-x"},{"id":"a-model"}]}""")))
        val models = AIClient(config(AIWireProtocol.OPENAI_COMPATIBLE), transport).listModels()
        assertEquals(listOf("a-model", "gemini-x"), models)
    }

    @Test
    fun analyzerFoldsOverviewAndNotesIntoTheLesson() = runTest {
        val sentences = listOf(
            LessonSentence("l-s0", 0, 0.0, 2.0, "Lesson 1"),
            LessonSentence("l-s1", 1, 2.0, 5.0, "Last week I went to the theatre."),
            LessonSentence("l-s2", 2, 5.0, 8.0, "I had a very good seat."),
        )
        val lesson = Lesson(id = "l", collectionID = "c", order = 1, title = "A Private Conversation", audioFilename = "audio.mp3", sentences = sentences)
        val overview = """
            Here you go:
            {"title_translation":"私人谈话","level":2,"preamble_ids":["l-s0"],"guiding_question":"Why did the writer complain?",
             "text_fixes":[{"id":"l-s2","text":"I had a very good seat!"},{"id":"l-s1","text":"Completely rewritten sentence here."}],
             "collocations":[{"phrase":"go to the theatre","ipa":"ɡəʊ tə ðə ˈθɪətə","category":"短语动词","meaning":"去看戏","usage":"","sentence_id":"l-s1"},
                             {"phrase":"bogus","ipa":"","category":"x","meaning":"","usage":"","sentence_id":"nope"}],
             "retelling_anchors":["开篇背景 (Setting)：theatre / seat"]}
        """.trimIndent()
        val notes = """{"sentences":[
            {"id":"l-s1","translation":"上周我去看戏了。","structure":"主谓","points":["go to the theatre：去看戏"],"speech":["连读：went‿to","胡说：x"]},
            {"id":"l-s2","translation":"我的座位很好。","structure":"主谓宾","points":[],"speech":[]}]}"""
        val transport = FakeTransport(mutableListOf(openAIReply(overview), openAIReply(notes)))
        val client = AIClient(config(AIWireProtocol.OPENAI_COMPATIBLE), transport, retryDelayMs = 0)
        val analyzed = LessonAnalyzer.analyze(lesson, client, null, 2) { _, _ -> }

        assertEquals("私人谈话", analyzed.subtitle)
        assertEquals("Why did the writer complain?", analyzed.guidingQuestion)
        assertTrue(analyzed.sentences[0].isPreamble)
        assertEquals("I had a very good seat!", analyzed.sentences[2].text)          // small fix accepted
        assertEquals("Last week I went to the theatre.", analyzed.sentences[1].text) // rewrite rejected
        assertEquals(listOf("go to the theatre"), analyzed.collocations.map { it.phrase })
        assertEquals("/ɡəʊ tə ðə ˈθɪətə/", analyzed.collocations.single().ipa)
        assertEquals(listOf("连读：went‿to"), analyzed.sentences[1].notes!!.speech)
        assertEquals(1, analyzed.analysis!!.textFixes)
        assertEquals(2, analyzed.analysis!!.level)
    }
}
