package com.allen0125.tootspeak.ai

import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed class AIException(message: String) : IOException(message) {
    class NotConfigured : AIException("还没有配置 AI 服务，请在「设置 › AI 解析服务」中填写。")
    class PermissionRequired : AIException("课程文本共享授权已失效。请重新选择 AI 解析。")
    class BadURL(url: String) : AIException("Base URL 无效：$url")
    class Http(val status: Int, val body: String) : AIException("服务返回 $status：$body")
    class EmptyResponse : AIException("AI 没有返回内容")
    class Refused(why: String) : AIException("AI 拒绝了这次请求${if (why.isEmpty()) "" else "（$why）"}")
    class Truncated : AIException("AI 输出被截断")
    class InvalidJSON(why: String) : AIException("AI 返回的不是合法的 JSON：$why")
}

data class HttpResult(val code: Int, val body: String)

/** Sends one request. Lesson analysis goes through a transport that checks the learner's consent. */
fun interface AITransport {
    suspend fun execute(request: Request): HttpResult
}

class OkHttpTransport(private val client: OkHttpClient) : AITransport {
    override suspend fun execute(request: Request): HttpResult = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = response.use { runCatching { HttpResult(it.code, it.body.string()) } }
                if (!cont.isActive) return
                result.fold({ cont.resume(it) }, { cont.resumeWithException(it) })
            }
        })
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(300, TimeUnit.SECONDS) // long analyses with thinking models
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(900, TimeUnit.SECONDS)
            .build()
    }
}

/** A proxy may redirect an upload. Keep lesson text within the endpoint the learner approved. */
class RecipientGuard(private val baseURL: String) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        if (!allows(baseURL, chain.request().url.toString())) throw AIException.PermissionRequired()
        return chain.proceed(chain.request())
    }

    companion object {
        fun allows(baseURL: String, target: String): Boolean {
            val base = baseURL.toHttpUrlOrNull() ?: return false
            val url = target.toHttpUrlOrNull() ?: return false
            val basePath = base.pathSegments.filter { it.isNotEmpty() }
            val targetPath = url.pathSegments.filter { it.isNotEmpty() }
            return url.scheme == base.scheme && url.host.equals(base.host, ignoreCase = true) && url.port == base.port &&
                targetPath.size >= basePath.size && targetPath.subList(0, basePath.size) == basePath
        }
    }
}

/**
 * Minimal HTTP client for the two wire formats: OpenAI-compatible Chat Completions and
 * Anthropic Messages. No SDKs, the same requests as the iOS app.
 */
class AIClient(
    val config: ResolvedAIConfig,
    private val transport: AITransport,
    private val retryDelayMs: Long = 4_000,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // MARK: - Completion

    /**
     * Sends one system + user turn and returns the model's text. `schema` requests JSON output:
     * enforced on Anthropic (structured outputs), `json_object` mode on OpenAI-compatible APIs.
     */
    suspend fun complete(system: String, user: String, schema: JsonObject?): String = when (config.wire) {
        AIWireProtocol.ANTHROPIC -> anthropicComplete(system, user, schema)
        AIWireProtocol.OPENAI_COMPATIBLE -> try {
            openAIComplete(system, user, schema != null && config.jsonMode)
        } catch (e: AIException.Http) {
            // Some compatible servers reject JSON mode; the prompt already asks for JSON only
            if (e.status == 400 && e.body.lowercase().contains("response_format")) openAIComplete(system, user, false) else throw e
        }
    }

    private suspend fun openAIComplete(system: String, user: String, jsonMode: Boolean): String {
        val body = buildJsonObject {
            put("model", config.model)
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", system) })
                add(buildJsonObject { put("role", "user"); put("content", user) })
            })
            if (jsonMode) put("response_format", buildJsonObject { put("type", "json_object") })
        }
        val obj = parseObject(post(endpoint("chat/completions"), body, openAIHeaders()))
        val choice = (obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: throw AIException.EmptyResponse()
        val message = choice["message"] as? JsonObject ?: throw AIException.EmptyResponse()
        if ((choice["finish_reason"] as? JsonPrimitive)?.contentOrNull == "length") throw AIException.Truncated()
        when (val content = message["content"]) {
            is JsonPrimitive -> content.contentOrNull?.takeIf { it.isNotEmpty() }?.let { return it }
            is JsonArray -> {
                val text = content.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }.joinToString("")
                if (text.isNotEmpty()) return text
            }
            else -> Unit
        }
        (message["refusal"] as? JsonPrimitive)?.contentOrNull?.let { throw AIException.Refused(it) }
        throw AIException.EmptyResponse()
    }

    private suspend fun anthropicComplete(system: String, user: String, schema: JsonObject?): String {
        val headers = anthropicHeaders().toMutableMap()
        // On Anthropic's own API, let a declined request continue on a fallback model
        val useFallback = isOfficialAnthropic && config.model in FALLBACK_MODELS
        if (useFallback) headers["anthropic-beta"] = "server-side-fallback-2026-07-01"
        val body = buildJsonObject {
            put("model", config.model)
            put("max_tokens", 32000)
            put("system", system)
            put("messages", buildJsonArray { add(buildJsonObject { put("role", "user"); put("content", user) }) })
            if (schema != null) {
                put("output_config", buildJsonObject {
                    put("format", buildJsonObject { put("type", "json_schema"); put("schema", schema) })
                })
            }
            if (useFallback) put("fallbacks", "default")
        }
        val obj = parseObject(post(anthropicEndpoint("messages"), body, headers))
        when ((obj["stop_reason"] as? JsonPrimitive)?.contentOrNull) {
            "refusal" -> {
                val category = ((obj["stop_details"] as? JsonObject)?.get("category") as? JsonPrimitive)?.contentOrNull ?: ""
                throw AIException.Refused(category)
            }
            "max_tokens" -> throw AIException.Truncated()
        }
        val blocks = obj["content"] as? JsonArray ?: JsonArray(emptyList())
        val text = blocks.mapNotNull { it as? JsonObject }
            .filter { (it["type"] as? JsonPrimitive)?.contentOrNull == "text" }
            .mapNotNull { (it["text"] as? JsonPrimitive)?.contentOrNull }
            .joinToString("")
        if (text.isEmpty()) throw AIException.EmptyResponse()
        return text
    }

    // MARK: - Models & connection test

    suspend fun listModels(): List<String> {
        val url = if (config.wire == AIWireProtocol.ANTHROPIC) anthropicEndpoint("models?limit=100") else endpoint("models")
        val builder = Request.Builder().url(url).get()
        val headers = if (config.wire == AIWireProtocol.ANTHROPIC) anthropicHeaders() else openAIHeaders()
        headers.forEach { (k, v) -> builder.header(k, v) }
        val result = transport.execute(builder.build())
        check(result)
        val obj = parseObject(result.body)
        val items = (obj["data"] as? JsonArray) ?: (obj["models"] as? JsonArray) ?: JsonArray(emptyList())
        return items.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            ((o["id"] as? JsonPrimitive)?.contentOrNull ?: (o["name"] as? JsonPrimitive)?.contentOrNull)
        }.map { it.removePrefix("models/") }.sorted()
    }

    /** A tiny request that proves the key, URL and model work. */
    suspend fun ping(): String {
        val schema = json.parseToJsonElement(
            """{"type":"object","properties":{"ok":{"type":"boolean"}},"required":["ok"],"additionalProperties":false}""",
        ).jsonObject
        return complete("You are a connection test. Reply with a JSON object {\"ok\": true}.", "ping", schema).trim()
    }

    // MARK: - HTTP

    private val isOfficialAnthropic: Boolean
        get() = config.baseURL.toHttpUrlOrNull()?.host?.endsWith("anthropic.com") == true

    private fun openAIHeaders(): Map<String, String> = buildMap {
        put("Content-Type", "application/json")
        if (config.apiKey.isNotEmpty()) put("Authorization", "Bearer ${config.apiKey}")
    }

    private fun anthropicHeaders(): Map<String, String> = mapOf(
        "Content-Type" to "application/json",
        "x-api-key" to config.apiKey,
        "anthropic-version" to ANTHROPIC_VERSION,
    )

    private fun endpoint(path: String): String {
        val base = config.baseURL.trim().trimEnd('/')
        val url = "$base/$path"
        if (url.toHttpUrlOrNull() == null) throw AIException.BadURL(base)
        return url
    }

    /** Accepts "https://api.anthropic.com", ".../v1" or a proxy prefix. */
    private fun anthropicEndpoint(path: String): String {
        var base = config.baseURL.trim().trimEnd('/')
        if (base.endsWith("/v1")) base = base.dropLast(3)
        val url = "$base/v1/$path"
        if (url.toHttpUrlOrNull() == null) throw AIException.BadURL(base)
        return url
    }

    private suspend fun post(url: String, body: JsonObject, headers: Map<String, String>): String {
        val builder = Request.Builder().url(url).post(body.toString().toByteArray().toRequestBody(null))
        headers.forEach { (k, v) -> builder.header(k, v) }
        val request = builder.build()
        var attempt = 0
        while (true) {
            try {
                val result = transport.execute(request)
                check(result)
                return result.body
            } catch (e: AIException.Http) {
                if ((e.status == 429 || e.status >= 500) && attempt < 2) {
                    attempt++
                    delay(attempt * retryDelayMs)
                } else {
                    throw e
                }
            }
        }
    }

    private fun check(result: HttpResult) {
        if (result.code in 200..299) return
        var message = result.body
        runCatching {
            val obj = json.parseToJsonElement(result.body).jsonObject
            val error = obj["error"]
            message = when {
                error is JsonObject && error["message"] is JsonPrimitive -> error["message"]!!.jsonPrimitive.content
                obj["message"] is JsonPrimitive -> obj["message"]!!.jsonPrimitive.content
                error is JsonPrimitive -> error.content
                else -> message
            }
        }
        throw AIException.Http(result.code, message.take(300))
    }

    private fun parseObject(text: String): JsonObject =
        runCatching { json.parseToJsonElement(text).jsonObject }.getOrElse { throw AIException.EmptyResponse() }

    companion object {
        /** Anthropic API version and the models that accept server-side refusal fallbacks. */
        const val ANTHROPIC_VERSION = "2026-10-21"
        private val FALLBACK_MODELS = setOf("claude-fable-5-2", "claude-fable-5-1", "claude-opus-5-5", "claude-opus-5", "claude-sonnet-5-5")
    }
}

/** Models sometimes wrap JSON in prose or ``` fences; take the outermost object. */
object JSONExtraction {
    fun obj(text: String): String? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        return if (start >= 0 && end > start) text.substring(start, end + 1) else null
    }
}
