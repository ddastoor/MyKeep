package com.example.ai

import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Bring-your-own-key AI: one small client for each provider the user can pick (Gemini, OpenAI,
 * Claude), called straight from the phone with the user's own key. Kept in step with
 * web/src/ai/providers.ts: same models, request shapes and error messages.
 *
 * Conversations are kept in a provider-neutral shape ([AiMessage]). A model turn keeps its raw
 * reply, because Gemini (thought signatures) and Claude (thinking blocks) need it sent back
 * unchanged on the next request.
 */
enum class AiProvider(
    val id: String,
    val label: String,
    val defaultModel: String,
    val models: List<String>,
    val keyUrl: String,
    val keyHint: String,
) {
    GEMINI(
        "gemini", "Google Gemini", "gemini-flash-latest",
        listOf("gemini-flash-latest", "gemini-flash-lite-latest", "gemini-pro-latest", "gemini-3.6-flash", "gemini-3.5-flash-lite"),
        "https://aistudio.google.com/apikey", "Starts with AIza",
    ),
    OPENAI(
        "openai", "OpenAI", "gpt-5.4-mini",
        listOf("gpt-5.4-mini", "gpt-6-luna", "gpt-6.2-sol", "gpt-6.3-astra"),
        "https://platform.openai.com/api-keys", "Starts with sk-",
    ),
    ANTHROPIC(
        "anthropic", "Anthropic Claude", "claude-opus-5-5",
        listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5"),
        "https://console.anthropic.com/settings/keys", "Starts with sk-ant-",
    );

    companion object {
        fun fromId(id: String?): AiProvider = entries.firstOrNull { it.id == id } ?: GEMINI
    }
}

/** [effort] is the thinking effort picked in AI settings (see [AiEffort]); null means the model's default there. */
/** [backupKey] is a second key for the same service (say a free one), used when [apiKey] runs out of credits or quota. */
data class AiConfig(val provider: AiProvider, val model: String, val apiKey: String, val effort: String? = null, val backupKey: String? = null)
data class ToolCall(val id: String, val name: String, val args: JSONObject)
data class ToolResult(val id: String, val name: String, val result: JSONObject)
data class AiImage(val mimeType: String, val base64: String)

sealed interface AiMessage {
    data class User(val text: String, val images: List<AiImage> = emptyList()) : AiMessage
    /** [model] is the model that wrote it, when known. */
    data class Model(val text: String, val toolCalls: List<ToolCall>, val raw: Any? = null, val provider: AiProvider? = null, val model: String? = null) : AiMessage
    data class Tool(val results: List<ToolResult>) : AiMessage
}

/** A tool the model may call; [parameters] is a JSON Schema object (object/string/integer/boolean/array). */
data class ToolSpec(val name: String, val description: String, val parameters: JSONObject)

/** [model] is the model that answered: the chosen one, or a fallback when that one was busy. */
/** [usedBackupKey] is true when the backup key answered because the main key had run out of credits or quota. */
data class ModelReply(val text: String, val toolCalls: List<ToolCall>, val raw: Any?, val model: String? = null, val usedBackupKey: Boolean = false)

class AiException(message: String, val status: Int = 0, val outOfCredits: Boolean = false) : Exception(message)

/**
 * True when an error means the key itself has run out (billing off, credits or prepaid balance
 * used up, quota exhausted), rather than the service being briefly busy.
 */
fun isOutOfCredits(status: Int, body: String): Boolean {
    if (status == 402) return true
    val words = Regex("billing|credit|prepa(id|yment)|payment|insufficient_quota|quota|resource_exhausted|exhausted", RegexOption.IGNORE_CASE)
    return (status == 429 || status == 403 || status == 400) && words.containsMatchIn(body)
}

/** The HTTP call, swappable in tests. Returns status, body and the Retry-After seconds (if any). */
fun interface AiHttp {
    suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): HttpReply
}

data class HttpReply(val status: Int, val body: String, val retryAfterSeconds: Double? = null)

object OkHttpAi : AiHttp {
    private val client by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(170, TimeUnit.SECONDS).build()
    }

    // Asynchronous, so cancelling the coroutine (Stop, or the request deadline) cancels the call
    // at once instead of waiting for a blocked read to finish.
    override suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): HttpReply {
        val builder = Request.Builder().url(url)
        headers.forEach { (k, v) -> builder.header(k, v) }
        if (method == "POST") builder.post((body ?: "").toRequestBody("application/json".toMediaType()))
        val call = client.newCall(builder.build())
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWith(Result.failure(AiException("Couldn't reach the AI service. Check your connection.")))
                }
                override fun onResponse(call: Call, response: Response) {
                    val reply = try {
                        response.use { HttpReply(it.code, it.body?.string().orEmpty(), it.header("retry-after")?.toDoubleOrNull()) }
                    } catch (e: IOException) {
                        if (cont.isActive) cont.resumeWith(Result.failure(AiException("Couldn't reach the AI service. Check your connection.")))
                        return
                    }
                    if (cont.isActive) cont.resumeWith(Result.success(reply))
                }
            })
        }
    }
}

object AiProviders {
    private const val MAX_TOKENS = 16000
    var http: AiHttp = OkHttpAi

    // ---------------- Gemini ----------------
    private fun geminiSchema(s: JSONObject): JSONObject {
        val out = JSONObject().put("type", s.getString("type").uppercase())
        s.optString("description").takeIf { it.isNotEmpty() }?.let { out.put("description", it) }
        s.optJSONArray("enum")?.let { out.put("enum", it) }
        s.optJSONObject("items")?.let { out.put("items", geminiSchema(it)) }
        s.optJSONObject("properties")?.let { props ->
            val p = JSONObject()
            props.keys().forEach { k -> p.put(k, geminiSchema(props.getJSONObject(k))) }
            out.put("properties", p)
        }
        s.optJSONArray("required")?.takeIf { it.length() > 0 }?.let { out.put("required", it) }
        return out
    }

    /** Gemini thinking: [kind] "level" (thinkingLevel, Gemini 3 and later) or "budget" (thinkingBudget tokens, Gemini 2.5). */
    /**
     * Gemini thought signatures belong to the model that wrote them. When a turn moves to a fallback
     * model, another model's signatures are dropped; Gemini 3 and later still want one on each
     * function call, so those get the placeholder Google documents for history from elsewhere.
     */
    private const val FOREIGN_SIGNATURE = "skip_thought_signature_validator"

    private fun foreignParts(parts: JSONArray, target: String): JSONArray {
        val wantsSignature = AiEffort.staticEffort(AiProvider.GEMINI, target)?.kind == "level"
        val out = JSONArray()
        for (i in 0 until parts.length()) {
            val p = JSONObject(parts.getJSONObject(i).toString())
            p.remove("thoughtSignature")
            if (wantsSignature && p.has("functionCall")) p.put("thoughtSignature", FOREIGN_SIGNATURE)
            out.put(p)
        }
        return out
    }

    fun geminiRequest(system: String, messages: List<AiMessage>, tools: List<ToolSpec>, json: Boolean, thinkingKind: String? = null, thinking: String? = null, targetModel: String? = null, allowTools: Boolean = true): JSONObject {
        val contents = JSONArray()
        for (m in messages) when (m) {
            is AiMessage.User -> {
                val parts = JSONArray()
                m.images.forEach { parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", it.mimeType).put("data", it.base64))) }
                parts.put(JSONObject().put("text", m.text))
                contents.put(JSONObject().put("role", "user").put("parts", parts))
            }
            is AiMessage.Model -> {
                val raw = if (m.provider == AiProvider.GEMINI) m.raw as? JSONArray else null
                val parts = if (raw != null && raw.length() > 0) {
                    if (targetModel != null && m.model != null && m.model != targetModel) foreignParts(raw, targetModel) else raw
                } else JSONArray().apply {
                    if (m.text.isNotEmpty()) put(JSONObject().put("text", m.text))
                    m.toolCalls.forEach { put(JSONObject().put("functionCall", JSONObject().put("name", it.name).put("args", it.args))) }
                }
                contents.put(JSONObject().put("role", "model").put("parts", parts))
            }
            is AiMessage.Tool -> {
                val parts = JSONArray()
                m.results.forEach {
                    parts.put(JSONObject().put("functionResponse", JSONObject().put("name", it.name).put("response", JSONObject().put("result", it.result))))
                }
                contents.put(JSONObject().put("role", "user").put("parts", parts))
            }
        }
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
        if (tools.isNotEmpty()) {
            val decls = JSONArray()
            tools.forEach { decls.put(JSONObject().put("name", it.name).put("description", it.description).put("parameters", geminiSchema(it.parameters))) }
            body.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))
            if (!allowTools) {
                body.put("toolConfig", JSONObject().put("functionCallingConfig", JSONObject().put("mode", "NONE")))
            }
        }
        val gen = JSONObject()
        if (json) gen.put("responseMimeType", "application/json")
        if (thinking != null) gen.put("thinkingConfig",
            if (thinkingKind == "budget") JSONObject().put("thinkingBudget", thinking.toInt()) else JSONObject().put("thinkingLevel", thinking))
        if (gen.length() > 0) body.put("generationConfig", gen)
        return body
    }

    fun geminiReply(data: JSONObject): ModelReply {
        val cand = data.optJSONArray("candidates")?.optJSONObject(0)
        if (cand == null) {
            val block = data.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
            throw AiException(if (block.isNotEmpty()) "Gemini declined this request (${block.lowercase()})." else "Gemini sent back an empty answer.")
        }
        val parts = cand.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        val text = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            if (p.has("text") && !p.optBoolean("thought")) text.append(p.getString("text"))
            p.optJSONObject("functionCall")?.let { fc ->
                calls += ToolCall(fc.optString("id").ifEmpty { "call_$i" }, fc.getString("name"), fc.optJSONObject("args") ?: JSONObject())
            }
        }
        val finish = cand.optString("finishReason")
        if (text.isEmpty() && calls.isEmpty() && finish.isNotEmpty() && finish != "STOP") {
            throw AiException("Gemini stopped without an answer (${finish.lowercase()}).")
        }
        return ModelReply(text.toString(), calls, parts)
    }

    // ---------------- OpenAI ----------------
    fun openaiRequest(model: String, system: String, messages: List<AiMessage>, tools: List<ToolSpec>, json: Boolean, effort: String? = null, allowTools: Boolean = true): JSONObject {
        val out = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        for (m in messages) when (m) {
            is AiMessage.User -> if (m.images.isEmpty()) {
                out.put(JSONObject().put("role", "user").put("content", m.text))
            } else {
                val content = JSONArray()
                m.images.forEach {
                    content.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:${it.mimeType};base64,${it.base64}")))
                }
                content.put(JSONObject().put("type", "text").put("text", m.text))
                out.put(JSONObject().put("role", "user").put("content", content))
            }
            is AiMessage.Model -> {
                val msg = JSONObject().put("role", "assistant").put("content", if (m.text.isEmpty()) JSONObject.NULL else m.text)
                if (m.toolCalls.isNotEmpty()) {
                    val calls = JSONArray()
                    m.toolCalls.forEach {
                        calls.put(JSONObject().put("id", it.id).put("type", "function")
                            .put("function", JSONObject().put("name", it.name).put("arguments", it.args.toString())))
                    }
                    msg.put("tool_calls", calls)
                }
                out.put(msg)
            }
            is AiMessage.Tool -> m.results.forEach {
                out.put(JSONObject().put("role", "tool").put("tool_call_id", it.id).put("content", it.result.toString()))
            }
        }
        val body = JSONObject().put("model", model).put("messages", out)
        if (tools.isNotEmpty()) {
            val list = JSONArray()
            tools.forEach {
                list.put(JSONObject().put("type", "function")
                    .put("function", JSONObject().put("name", it.name).put("description", it.description).put("parameters", it.parameters)))
            }
            body.put("tools", list)
            if (!allowTools) body.put("tool_choice", "none")
        }
        if (json) body.put("response_format", JSONObject().put("type", "json_object"))
        if (effort != null) body.put("reasoning_effort", effort)
        return body
    }

    fun openaiReply(data: JSONObject): ModelReply {
        val msg = data.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            ?: throw AiException("OpenAI sent back an empty answer.")
        if (!msg.isNull("refusal") && msg.optString("refusal").isNotEmpty()) throw AiException(msg.getString("refusal"))
        val calls = mutableListOf<ToolCall>()
        msg.optJSONArray("tool_calls")?.let { arr ->
            for (i in 0 until arr.length()) {
                val c = arr.getJSONObject(i)
                val fn = c.optJSONObject("function") ?: continue
                val args = runCatching { JSONObject(fn.optString("arguments").ifEmpty { "{}" }) }.getOrDefault(JSONObject())
                calls += ToolCall(c.optString("id"), fn.optString("name"), args)
            }
        }
        val text = if (msg.isNull("content")) "" else msg.optString("content")
        return ModelReply(text, calls, msg)
    }

    // ---------------- Anthropic ----------------
    fun anthropicRequest(model: String, system: String, messages: List<AiMessage>, tools: List<ToolSpec>, json: Boolean, effort: String? = null, allowTools: Boolean = true): JSONObject {
        val out = JSONArray()
        fun push(role: String, blocks: JSONArray) {
            val last = if (out.length() > 0) out.getJSONObject(out.length() - 1) else null
            if (last != null && last.getString("role") == role) {
                val content = last.getJSONArray("content")
                for (i in 0 until blocks.length()) content.put(blocks.get(i))
            } else out.put(JSONObject().put("role", role).put("content", blocks))
        }
        for (m in messages) when (m) {
            is AiMessage.User -> push("user", JSONArray().apply {
                m.images.forEach {
                    put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", it.mimeType).put("data", it.base64)))
                }
                put(JSONObject().put("type", "text").put("text", m.text))
            })
            is AiMessage.Model -> {
                val raw = if (m.provider == AiProvider.ANTHROPIC) m.raw as? JSONArray else null
                // Copy, so merging later blocks never changes the stored reply.
                push("assistant", if (raw != null && raw.length() > 0) JSONArray(raw.toString()) else JSONArray().apply {
                    if (m.text.isNotEmpty()) put(JSONObject().put("type", "text").put("text", m.text))
                    m.toolCalls.forEach { put(JSONObject().put("type", "tool_use").put("id", it.id).put("name", it.name).put("input", it.args)) }
                })
            }
            is AiMessage.Tool -> push("user", JSONArray().apply {
                m.results.forEach { put(JSONObject().put("type", "tool_result").put("tool_use_id", it.id).put("content", it.result.toString())) }
            })
        }
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", MAX_TOKENS)
            .put("system", if (json) "$system\n\nAnswer with one JSON object only, no other text." else system)
            .put("messages", out)
        if (effort != null) body.put("output_config", JSONObject().put("effort", effort))
        if (tools.isNotEmpty()) {
            val list = JSONArray()
            tools.forEach { list.put(JSONObject().put("name", it.name).put("description", it.description).put("input_schema", it.parameters)) }
            body.put("tools", list)
            if (!allowTools) body.put("tool_choice", JSONObject().put("type", "none"))
        }
        return body
    }

    fun anthropicReply(data: JSONObject): ModelReply {
        if (data.optString("stop_reason") == "refusal") throw AiException("Claude declined this request.")
        val content = data.optJSONArray("content") ?: JSONArray()
        val text = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        for (i in 0 until content.length()) {
            val b = content.getJSONObject(i)
            when (b.optString("type")) {
                "text" -> text.append(b.optString("text"))
                "tool_use" -> calls += ToolCall(b.optString("id"), b.optString("name"), b.optJSONObject("input") ?: JSONObject())
            }
        }
        if (text.isEmpty() && calls.isEmpty() && data.optString("stop_reason") == "max_tokens") {
            throw AiException("The answer was too long and got cut off. Try a smaller request.")
        }
        return ModelReply(text.toString(), calls, content)
    }

    // ---------------- Calls ----------------
    private fun endpoint(cfg: AiConfig, model: String): Pair<String, Map<String, String>> = when (cfg.provider) {
        AiProvider.GEMINI -> "https://generativelanguage.googleapis.com/v1beta/models/${URLEncoder.encode(model, "UTF-8")}:generateContent" to
            mapOf("x-goog-api-key" to cfg.apiKey)
        AiProvider.OPENAI -> "https://api.openai.com/v1/chat/completions" to mapOf("Authorization" to "Bearer ${cfg.apiKey}")
        AiProvider.ANTHROPIC -> "https://api.anthropic.com/v1/messages" to mapOf("x-api-key" to cfg.apiKey, "anthropic-version" to "2023-06-01")
    }

    /** Turns an error response into a sentence a person can act on. */
    fun explainError(provider: AiProvider, status: Int, body: String): String {
        val detail = runCatching {
            val j = JSONObject(body)
            j.optJSONObject("error")?.optString("message")?.takeIf { it.isNotEmpty() } ?: j.optString("message")
        }.getOrNull() ?: body.take(200)
        val name = provider.label
        return when {
            status == 400 && Regex("api key not valid|invalid api key|API_KEY_INVALID", RegexOption.IGNORE_CASE).containsMatchIn(detail) ->
                "$name says this key isn't valid. Check it and save it again."
            status == 401 || status == 403 -> "$name refused the key ($status). Check that it's right and still active."
            status == 404 -> "$name doesn't know the model you picked. Choose another model in AI settings."
            status == 429 -> "$name says you've hit your rate limit or quota. Wait a minute and try again" +
                (if (provider == AiProvider.GEMINI) ", or use a paid key for more" else "") + "."
            status >= 500 -> "$name is having trouble right now ($status). Try again shortly."
            else -> "$name error $status" + (if (detail.isNotEmpty()) ": $detail" else "")
        }
    }

    /** How long one request may take before we give up on it (and retry once). */
    var requestTimeoutMs = 60_000L

    fun timeoutMessage(provider: AiProvider, model: String): String {
        val faster = if (provider == AiProvider.GEMINI) " such as gemini-flash-lite-latest" else ""
        return "${provider.label} didn't answer within ${requestTimeoutMs / 1000} seconds (model $model). It may be busy: try again, or pick a faster model$faster in AI settings."
    }

    /** Errors that mean "busy right now", worth a retry and then another model. */
    val BUSY_STATUSES = setOf(408, 429, 500, 503, 529)

    /** Waits between retries of a busy model: about 2, 4 and 8 seconds, a little randomised. */
    var retryBaseMs = 2000L

    private suspend fun post(cfg: AiConfig, model: String, body: JSONObject, maxRetries: Int = 3, urlOverride: String? = null, timeoutMs: Long? = null): JSONObject {
        val (defaultUrl, headers) = endpoint(cfg, model)
        val url = urlOverride ?: defaultUrl
        var attempt = 0
        var timeouts = 0
        // Retries on rate limits, server hiccups and one timeout, waiting as long as the provider asks.
        while (true) {
            AiUsage.capReached()?.let { throw AiException(it, 429) }
            AiUsage.record()
            // Each request gets its own deadline, so a provider that never answers can't leave the
            // assistant on "Thinking…" forever.
            val res = withTimeoutOrNull(timeoutMs ?: requestTimeoutMs) { http.send("POST", url, headers + ("content-type" to "application/json"), body.toString()) }
            if (res == null) {
                if (timeouts++ < 1) continue
                throw AiException(timeoutMessage(cfg.provider, model), 408)
            }
            if (res.status in 200..299) {
                return runCatching { JSONObject(res.body) }.getOrElse { throw AiException("The AI service sent back something unreadable.") }
            }
            val retryable = res.status == 429 || res.status == 500 || res.status == 503 || res.status == 529
            // With a backup key, a key that has run out goes straight to the backup instead of waiting.
            val switchKey = cfg.backupKey != null && isOutOfCredits(res.status, res.body)
            if (retryable && !switchKey && attempt < maxRetries) {
                val after = res.retryAfterSeconds
                val backoff = (retryBaseMs * (1L shl attempt) * (0.8 + Math.random() * 0.4)).toLong()
                delay(if (after != null && after > 0) (minOf(after, 20.0) * 1000).toLong() else backoff)
                attempt++
                continue
            }
            throw AiException(explainError(cfg.provider, res.status, res.body), res.status, isOutOfCredits(res.status, res.body))
        }
    }

    /** Models that turned out to refuse the thinking effort we sent; asked again without it. */
    private val noEffort = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val EFFORT_ERROR = Regex("thinking|effort|reasoning", RegexOption.IGNORE_CASE)

    /**
     * Sends with the chosen thinking effort. If the provider refuses it for this model (400 naming
     * thinking, effort or reasoning), sends again without, and remembers not to send it again.
     */
    private suspend fun <T> withEffort(cfg: AiConfig, model: String, send: suspend (String?) -> T): T {
        val key = "${cfg.provider.id}:$model"
        if (key in noEffort) return send(null)
        // A saved choice came from the live list in AI settings, which can know more levels than the table.
        val effort = cfg.effort?.takeIf { it.isNotEmpty() } ?: AiEffort.staticEffort(cfg.provider, model)?.default ?: return send(null)
        return try {
            send(effort)
        } catch (e: AiException) {
            if (!(e.status == 400 && EFFORT_ERROR.containsMatchIn(e.message ?: ""))) throw e
            noEffort += key
            send(null)
        }
    }

    /**
     * Models to try, in order, when the chosen one stays busy (overloaded, rate-limited or not
     * answering). Each provider's list goes from the steadiest to the lightest; Claude only falls back
     * to cheaper models, never a pricier one.
     */
    private val FALLBACKS = mapOf(
        AiProvider.GEMINI to listOf("gemini-2.5-flash", "gemini-flash-lite-latest", "gemini-2.5-flash-lite"),
        AiProvider.OPENAI to listOf("gpt-5.4-mini"),
        AiProvider.ANTHROPIC to listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5"),
    )

    fun fallbackModels(provider: AiProvider, model: String): List<String> {
        val list = FALLBACKS.getValue(provider)
        val at = list.indexOf(model)
        val rest = if (provider == AiProvider.ANTHROPIC) (if (at >= 0) list.drop(at + 1) else list.drop(1)) else list
        return rest.filter { it != model }
    }

    /** Models that were busy a moment ago, and until when to go straight to the next one. */
    private val busyUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val BUSY_FOR_MS = 2 * 60_000L
    fun resetBusyForTests() = busyUntil.clear()
    private fun isBusy(provider: AiProvider, model: String) = (busyUntil["${provider.id}:$model"] ?: 0L) > System.currentTimeMillis()

    private suspend fun callOne(cfg: AiConfig, model: String, system: String, messages: List<AiMessage>, tools: List<ToolSpec>, json: Boolean, retries: Int, allowTools: Boolean = true): ModelReply =
        when (cfg.provider) {
            AiProvider.GEMINI -> {
                val kind = AiEffort.staticEffort(AiProvider.GEMINI, model)?.kind
                    ?: if (cfg.effort?.matches(Regex("-?\\d+")) == true) "budget" else "level"
                withEffort(cfg, model) { e -> geminiReply(post(cfg, model, geminiRequest(system, messages, tools, json, kind, e, model, allowTools), retries)) }
            }
            AiProvider.OPENAI -> withEffort(cfg, model) { e -> openaiReply(post(cfg, model, openaiRequest(model, system, messages, tools, json, e, allowTools), retries)) }
            AiProvider.ANTHROPIC -> withEffort(cfg, model) { e -> anthropicReply(post(cfg, model, anthropicRequest(model, system, messages, tools, json, e, allowTools), retries)) }
        }

    /**
     * One model turn: sends the conversation and returns the reply's text and tool calls. When the
     * chosen model stays busy after its retries, tries the fallback models in turn (one retry each)
     * and says in the reply which model answered. A model that was busy is skipped for two minutes.
     */
    private suspend fun callChain(cfg: AiConfig, system: String, messages: List<AiMessage>, tools: List<ToolSpec>, json: Boolean, allowTools: Boolean = true): ModelReply {
        val chosen = cfg.model.ifBlank { cfg.provider.defaultModel }
        val all = listOf(chosen) + fallbackModels(cfg.provider, chosen)
        val order = all.filter { !isBusy(cfg.provider, it) }.ifEmpty { all }
        var firstError: AiException? = null
        val tried = mutableListOf<String>()
        for (model in order) {
            // The effort picked in settings is for the chosen model; a fallback uses its own default.
            val c = if (model == chosen) cfg else cfg.copy(model = model, effort = null)
            try {
                return callOne(c, model, system, messages, tools, json, if (model == order.first()) 3 else 1, allowTools).copy(model = model)
            } catch (e: AiException) {
                if (e.status !in BUSY_STATUSES || (e.outOfCredits && cfg.backupKey != null)) throw e
                busyUntil["${cfg.provider.id}:$model"] = System.currentTimeMillis() + BUSY_FOR_MS
                if (firstError == null) firstError = e
                tried += model
            }
        }
        val others = tried.filter { it != chosen }
        val also = if (others.isEmpty()) "" else " Also tried ${others.joinToString(", ")}, which ${if (others.size > 1) "were" else "was"} busy too."
        throw AiException((firstError!!.message ?: "") + also, firstError!!.status)
    }

    /** When the main key last ran out: for a while after, requests go straight to the backup key. */
    @Volatile private var mainKeyOutUntil = 0L
    private const val MAIN_KEY_OUT_FOR_MS = 10 * 60_000L
    fun resetBackupKeyForTests() { mainKeyOutUntil = 0L }

    /**
     * One model turn: sends the conversation and returns the reply's text and tool calls. Busy
     * models are retried and then swapped for fallback models (see callChain). If the key has run out
     * of credits or quota and a backup key is saved, the backup key answers instead
     * ([ModelReply.usedBackupKey]), and keeps answering for ten minutes before the main key is tried again.
     */
    suspend fun callModel(cfg: AiConfig, system: String, messages: List<AiMessage>, tools: List<ToolSpec> = emptyList(), json: Boolean = false, allowTools: Boolean = true): ModelReply {
        val backup = cfg.backupKey?.takeIf { it.isNotEmpty() && it != cfg.apiKey }?.let { cfg.copy(apiKey = it, backupKey = null) }
        if (backup != null && mainKeyOutUntil > System.currentTimeMillis()) return callChain(backup, system, messages, tools, json, allowTools).copy(usedBackupKey = true)
        return try {
            callChain(cfg, system, messages, tools, json, allowTools)
        } catch (e: AiException) {
            if (backup == null || !e.outOfCredits) throw e
            mainKeyOutUntil = System.currentTimeMillis() + MAIN_KEY_OUT_FOR_MS
            callChain(backup, system, messages, tools, json, allowTools).copy(usedBackupKey = true)
        }
    }

    // ---------------- Web research ----------------
    // One request in which the model searches the web itself (Gemini: Google Search grounding;
    // OpenAI: the Responses API web_search tool; Claude: the web_search server tool) and answers in
    // text. Same on the web (providers.ts research).

    data class WebSource(val title: String, val url: String)
    data class ResearchReply(
        val text: String,
        /** Pages the provider says it used, most cited first. */
        val sources: List<WebSource>,
        /** What it searched for. */
        val queries: List<String>,
        /** Gemini only: the Google Search suggestions widget, which has to be shown with grounded answers. */
        val searchWidget: String?,
        val model: String = "",
        /** True when the backup key answered because the main key ran out of credits or quota. */
        val usedBackupKey: Boolean = false,
    )

    /** Research can take a few searches, so it gets longer than a normal turn. */
    var researchTimeoutMs = 150_000L

    fun hostOf(url: String): String = runCatching { java.net.URI(url).host?.removePrefix("www.") }.getOrNull() ?: url

    private fun MutableList<WebSource>.addSource(url: String?, title: String?) {
        if (url == null || !Regex("^https?://").containsMatchIn(url) || any { it.url == url }) return
        add(WebSource(title?.trim()?.takeIf { it.isNotEmpty() } ?: hostOf(url), url))
    }

    fun geminiResearchRequest(system: String, text: String): JSONObject = JSONObject()
        .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
        .put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
        .put("generationConfig", JSONObject().put("maxOutputTokens", MAX_TOKENS))

    fun geminiResearchReply(data: JSONObject): ResearchReply {
        val r = geminiReply(data)
        val meta = data.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("groundingMetadata") ?: JSONObject()
        val sources = mutableListOf<WebSource>()
        meta.optJSONArray("groundingChunks")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.optJSONObject("web")?.let { sources.addSource(it.optString("uri").ifEmpty { null }, it.optString("title")) } }
        val queries = meta.optJSONArray("webSearchQueries")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        val widget = meta.optJSONObject("searchEntryPoint")?.optString("renderedContent")?.takeIf { it.isNotEmpty() }
        return ResearchReply(r.text, sources, queries, widget)
    }

    fun openaiResearchRequest(model: String, system: String, text: String): JSONObject = JSONObject()
        .put("model", model).put("instructions", system).put("input", text)
        .put("tools", JSONArray().put(JSONObject().put("type", "web_search")))

    fun openaiResearchReply(data: JSONObject): ResearchReply {
        val sources = mutableListOf<WebSource>()
        val queries = mutableListOf<String>()
        val text = StringBuilder()
        val out = data.optJSONArray("output") ?: JSONArray()
        for (i in 0 until out.length()) {
            val item = out.optJSONObject(i) ?: continue
            if (item.optString("type") == "web_search_call") item.optJSONObject("action")?.optString("query")?.takeIf { it.isNotEmpty() }?.let { queries += it }
            if (item.optString("type") != "message") continue
            val content = item.optJSONArray("content") ?: continue
            for (k in 0 until content.length()) {
                val c = content.optJSONObject(k) ?: continue
                if (c.optString("type") == "refusal") throw AiException(c.optString("refusal"))
                if (c.optString("type") != "output_text") continue
                text.append(c.optString("text"))
                val ann = c.optJSONArray("annotations") ?: continue
                for (n in 0 until ann.length()) ann.optJSONObject(n)?.takeIf { it.optString("type") == "url_citation" }?.let { sources.addSource(it.optString("url"), it.optString("title")) }
            }
        }
        if (text.isEmpty()) throw AiException("OpenAI sent back an empty answer.")
        return ResearchReply(text.toString(), sources, queries, null)
    }

    /** Claude 4.6 and later get the web search with dynamic filtering; older ones the basic tool. */
    fun anthropicSearchTool(model: String): JSONObject {
        val modern = Regex("^claude-(fable|mythos|opus-5|sonnet-5|haiku-5|opus-4-[6-9]|sonnet-4-6)").containsMatchIn(model)
        return JSONObject().put("type", if (modern) "web_search_20260318" else "web_search_20250305").put("name", "web_search").put("max_uses", 6)
    }

    fun anthropicResearchRequest(model: String, system: String, messages: JSONArray): JSONObject {
        val body = JSONObject().put("model", model).put("max_tokens", MAX_TOKENS).put("system", system).put("messages", messages)
            .put("tools", JSONArray().put(anthropicSearchTool(model)))
        if (Regex("^claude-(opus|sonnet|haiku|fable)-5").containsMatchIn(model)) body.put("output_config", JSONObject().put("effort", "medium"))
        return body
    }

    fun anthropicResearchReply(content: List<JSONObject>): ResearchReply {
        val cited = mutableListOf<WebSource>()
        val seen = mutableListOf<WebSource>()
        val queries = mutableListOf<String>()
        val text = StringBuilder()
        for (b in content) {
            when (b.optString("type")) {
                "server_tool_use" -> b.optJSONObject("input")?.optString("query")?.takeIf { it.isNotEmpty() }?.let { queries += it }
                "web_search_tool_result" -> b.optJSONArray("content")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { seen.addSource(it.optString("url"), it.optString("title")) } }
                "text" -> {
                    text.append(b.optString("text"))
                    b.optJSONArray("citations")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { cited.addSource(it.optString("url"), it.optString("title")) } }
                }
            }
        }
        val sources = cited.toMutableList()
        seen.forEach { sources.addSource(it.url, it.title) }
        return ResearchReply(text.toString(), sources, queries, null)
    }

    private suspend fun researchOne(cfg: AiConfig, model: String, system: String, text: String, retries: Int): ResearchReply = when (cfg.provider) {
        AiProvider.GEMINI -> geminiResearchReply(post(cfg, model, geminiResearchRequest(system, text), retries, timeoutMs = researchTimeoutMs))
        AiProvider.OPENAI -> openaiResearchReply(post(cfg, model, openaiResearchRequest(model, system, text), retries, urlOverride = "https://api.openai.com/v1/responses", timeoutMs = researchTimeoutMs))
        AiProvider.ANTHROPIC -> {
            // A long research turn can pause; send it back to let Claude carry on (a few times at most).
            val messages = JSONArray().put(JSONObject().put("role", "user").put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text))))
            val all = mutableListOf<JSONObject>()
            for (i in 0 until 4) {
                val data = post(cfg, model, anthropicResearchRequest(model, system, messages), retries, timeoutMs = researchTimeoutMs)
                if (data.optString("stop_reason") == "refusal") throw AiException("Claude declined this request.")
                val content = data.optJSONArray("content") ?: JSONArray()
                for (k in 0 until content.length()) content.optJSONObject(k)?.let { all += it }
                if (data.optString("stop_reason") != "pause_turn") break
                messages.put(JSONObject().put("role", "assistant").put("content", content))
            }
            anthropicResearchReply(all)
        }
    }

    private suspend fun researchChain(cfg: AiConfig, system: String, text: String): ResearchReply {
        val chosen = cfg.model.ifBlank { cfg.provider.defaultModel }
        val all = listOf(chosen) + fallbackModels(cfg.provider, chosen)
        val order = all.filterIndexed { i, m -> i == 0 || !isBusy(cfg.provider, m) }.ifEmpty { all }
        var first: AiException? = null
        for (model in order) {
            val c = if (model == chosen) cfg else cfg.copy(model = model, effort = null)
            try {
                return researchOne(c, model, system, text, if (model == chosen) 2 else 1).copy(model = model)
            } catch (e: AiException) {
                if (e.status !in BUSY_STATUSES || (e.outOfCredits && cfg.backupKey != null)) throw e
                busyUntil["${cfg.provider.id}:$model"] = System.currentTimeMillis() + BUSY_FOR_MS
                if (first == null) first = e
            }
        }
        throw first!!
    }

    /**
     * Asks the model to research [text] on the web; falls back to the next model when one is busy,
     * and switches to [AiConfig.backupKey] when the main key runs out of credits or quota (matching
     * [callModel]).
     */
    suspend fun research(cfg: AiConfig, system: String, text: String): ResearchReply {
        val backup = cfg.backupKey?.takeIf { it.isNotEmpty() && it != cfg.apiKey }?.let { cfg.copy(apiKey = it, backupKey = null) }
        if (backup != null && mainKeyOutUntil > System.currentTimeMillis()) return researchChain(backup, system, text).copy(usedBackupKey = true)
        return try {
            researchChain(cfg, system, text)
        } catch (e: AiException) {
            if (backup == null || !e.outOfCredits) throw e
            mainKeyOutUntil = System.currentTimeMillis() + MAIN_KEY_OUT_FOR_MS
            researchChain(backup, system, text).copy(usedBackupKey = true)
        }
    }

    sealed interface KeyTest {
        data class Ok(val models: List<String>) : KeyTest
        data class Failed(val reason: String) : KeyTest
    }

    /** Checks a key without spending any quota: lists the provider's models. */
    /** Keeps only the chat models from a models.list reply: newest first, "-latest" aliases on top. */
    fun chatModels(provider: AiProvider, raw: List<JSONObject>): List<String> {
        val ids = when (provider) {
            AiProvider.GEMINI -> raw.filter { m -> m.optJSONArray("supportedGenerationMethods")?.let { a -> (0 until a.length()).any { a.optString(it) == "generateContent" } } == true }
                .map { it.optString("name").removePrefix("models/") }
                .filter { it.startsWith("gemini-") && !Regex("embedding|tts|image|audio|live|aqa|robotics|computer-use").containsMatchIn(it) }
            AiProvider.OPENAI -> raw.map { it.optString("id") }
                .filter { Regex("^(gpt-|o\\d|chatgpt)").containsMatchIn(it) && !Regex("audio|realtime|tts|transcribe|image|search|embedding|instruct").containsMatchIn(it) }
            AiProvider.ANTHROPIC -> raw.map { it.optString("id") }.filter { it.startsWith("claude-") }
        }
        return ids.distinct().sortedWith(compareBy<String> { if (it.endsWith("-latest")) 0 else 1 }.thenComparator { a, b -> naturalCompare(b, a) })
    }

    private fun naturalCompare(a: String, b: String): Int {
        val ra = Regex("\\d+|\\D+").findAll(a).map { it.value }.toList()
        val rb = Regex("\\d+|\\D+").findAll(b).map { it.value }.toList()
        for (i in 0 until minOf(ra.size, rb.size)) {
            val x = ra[i]; val y = rb[i]
            val c = if (x[0].isDigit() && y[0].isDigit()) (x.toBigInteger().compareTo(y.toBigInteger())) else x.compareTo(y)
            if (c != 0) return c
        }
        return ra.size - rb.size
    }

    /** Checks a key without spending any quota: lists every model the key can use (all pages). */
    suspend fun testKey(provider: AiProvider, apiKey: String): KeyTest {
        val headers = when (provider) {
            AiProvider.GEMINI -> mapOf("x-goog-api-key" to apiKey)
            AiProvider.OPENAI -> mapOf("Authorization" to "Bearer $apiKey")
            AiProvider.ANTHROPIC -> mapOf("x-api-key" to apiKey, "anthropic-version" to "2023-06-01")
        }
        val raw = mutableListOf<JSONObject>()
        var page = ""
        for (i in 0 until 10) {
            val q = java.net.URLEncoder.encode(page, "UTF-8")
            val url = when (provider) {
                AiProvider.GEMINI -> "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000" + (if (page.isNotEmpty()) "&pageToken=$q" else "")
                AiProvider.OPENAI -> "https://api.openai.com/v1/models"
                AiProvider.ANTHROPIC -> "https://api.anthropic.com/v1/models?limit=1000" + (if (page.isNotEmpty()) "&after_id=$q" else "")
            }
            val res = try { http.send("GET", url, headers, null) } catch (e: AiException) { return KeyTest.Failed(e.message.orEmpty()) }
            if (res.status !in 200..299) return KeyTest.Failed(explainError(provider, res.status, res.body))
            val j = runCatching { JSONObject(res.body) }.getOrNull() ?: break
            val arr = j.optJSONArray(if (provider == AiProvider.GEMINI) "models" else "data") ?: JSONArray()
            for (k in 0 until arr.length()) arr.optJSONObject(k)?.let { raw += it }
            page = when (provider) {
                AiProvider.GEMINI -> j.optString("nextPageToken")
                AiProvider.ANTHROPIC -> if (j.optBoolean("has_more")) j.optString("last_id") else ""
                AiProvider.OPENAI -> ""
            }
            if (page.isEmpty()) break
        }
        return KeyTest.Ok(chatModels(provider, raw))
    }
}
