package com.kim.myhealth

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * DeepSeek / OpenAI Chat Completions 兼容客户端。
 * 仅在用户主动发起提问时向所配置的端点发送事实包与对话内容；密钥不落日志。
 */
object DeepSeekClient {

    /** 一条对话消息；tools 非空表示这条助手回复由工具调用得出（仅用于本地展示，不发给模型）。 */
    data class ChatMessage(
        val role: String,
        val content: String,
        val tools: List<String> = emptyList(),
    )
    data class ModelInfo(
        val id: String,
        val name: String = "",
        val contextWindow: Int? = null,
        val maxOutputTokens: Int? = null,
        val inputModalities: List<String> = emptyList(),
        val effortLevels: List<String> = emptyList(),
    ) {
        val displayLabel: String get() = if (name.isBlank() || name == id) id else "$id · $name"
        val contextLabel: String get() = contextWindow?.let { "${it / 1024}K 上下文" }.orEmpty()
    }
    data class Reply(
        val content: String,
        val reasoning: String? = null,
        val model: String = "",
        val promptTokens: Int? = null,
        val completionTokens: Int? = null,
    )

    /** 一次工具调用：id 用于回传 tool 消息，arguments 是模型生成的 JSON 文本。 */
    data class ToolCall(val id: String, val name: String, val arguments: String)

    /** 带 tools 的一轮流式回复：可能只有正文（最终回答），也可能带一个或多个 tool_calls。 */
    data class ToolReply(
        val content: String,
        val reasoning: String? = null,
        val toolCalls: List<ToolCall> = emptyList(),
        val finishReason: String? = null,
        val model: String = "",
        val promptTokens: Int? = null,
        val completionTokens: Int? = null,
    )

    private class ToolAcc {
        val id = StringBuilder()
        val name = StringBuilder()
        val args = StringBuilder()
    }

    class ApiException(message: String, val code: Int = 0) : Exception(message)

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    /** 流式专用：单次读取超时更短，避免连接静默挂死时界面一直停在“生成中” */
    private val streamClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    fun chat(
        config: ModelConfig,
        systemPrompt: String,
        history: List<ChatMessage>,
    ): Reply {
        if (!config.hasKey) throw ApiException("请先填写 API Key")
        val request = Request.Builder()
            .url(ModelSettings.completionsUrl(config.baseUrl))
            .header("Authorization", "Bearer ${config.apiKey.trim()}")
            .header("Content-Type", "application/json")
            .post(buildPayload(config, systemPrompt, history, stream = false).toRequestBody(jsonMedia))
            .build()

        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw ApiException(errorText(response.code, raw), response.code)
            return parseCompletion(raw, config.model)
        }
    }

    /**
     * 流式对话（SSE）：每收到一段增量内容就回调 [onDelta]（在调用线程，通常是 IO 线程），
     * 全部结束后返回完整回复。若端点不支持流式而返回普通 JSON，会自动回退为一次性解析。
     */
    fun chatStream(
        config: ModelConfig,
        systemPrompt: String,
        history: List<ChatMessage>,
        onCall: (okhttp3.Call) -> Unit = {},
        onDelta: (String) -> Unit,
    ): Reply {
        if (!config.hasKey) throw ApiException("请先填写 API Key")
        val request = Request.Builder()
            .url(ModelSettings.completionsUrl(config.baseUrl))
            .header("Authorization", "Bearer ${config.apiKey.trim()}")
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .post(buildPayload(config, systemPrompt, history, stream = true).toRequestBody(jsonMedia))
            .build()

        val call = streamClient.newCall(request)
        onCall(call)
        call.execute().use { response ->
            if (!response.isSuccessful) {
                throw ApiException(errorText(response.code, response.body?.string().orEmpty()), response.code)
            }
            val body = response.body ?: throw ApiException("模型返回空内容，请重试")
            val source = body.source()

            val content = StringBuilder()
            val reasoning = StringBuilder()
            var modelName = config.model
            var promptTokens: Int? = null
            var completionTokens: Int? = null

            fun processDataLine(line: String): Boolean {
                val data = line.trim().removePrefix("data:").trim()
                if (data == "[DONE]") return true
                val chunk = runCatching { JSONObject(data) }.getOrNull() ?: return false
                chunk.optJSONObject("error")?.let { err ->
                    throw ApiException(err.optString("message").takeIf { it.isNotBlank() } ?: "流式响应错误")
                }
                chunk.optString("model", "").takeIf { it.isNotBlank() }?.let { modelName = it }
                chunk.optJSONObject("usage")?.let { u ->
                    if (u.has("prompt_tokens")) promptTokens = u.optInt("prompt_tokens")
                    if (u.has("completion_tokens")) completionTokens = u.optInt("completion_tokens")
                }
                val choice = chunk.optJSONArray("choices")?.optJSONObject(0) ?: return false
                val delta = choice.optJSONObject("delta")
                if (delta != null) {
                    val piece = (delta.opt("content") as? String).orEmpty()
                    if (piece.isNotEmpty()) {
                        content.append(piece)
                        onDelta(piece)
                    }
                    val r = (delta.opt("reasoning_content") as? String).orEmpty()
                    if (r.isNotEmpty()) reasoning.append(r)
                }
                // finish_reason 非空说明模型已生成完毕：直接结束，不依赖 [DONE]/连接关闭
                // （部分网关或网络会延迟送达结束帧，导致界面一直停在“生成中”）
                val finish = choice.opt("finish_reason") as? String
                return !finish.isNullOrBlank()
            }

            // 读第一条有效行：不是 data: 开头则视为不支持 SSE 的普通 JSON 响应
            var firstDataLine: String? = null
            while (true) {
                val line = source.readUtf8Line() ?: break
                val t = line.trim()
                if (t.isEmpty() || t.startsWith(":")) continue
                if (!t.startsWith("data:")) {
                    val reply = parseCompletion(line + "\n" + source.readUtf8(), config.model)
                    onDelta(reply.content)
                    return reply
                }
                firstDataLine = line
                break
            }

            var done = false
            if (firstDataLine != null && processDataLine(firstDataLine)) done = true
            while (!done) {
                val line = source.readUtf8Line() ?: break
                if (!line.trim().startsWith("data:")) continue
                if (processDataLine(line)) break
            }

            val text = content.toString().trim()
            if (text.isEmpty()) throw ApiException("模型返回空内容，请换用 ${ModelConfig.DEEPSEEK_FLASH} 或重试")
            return Reply(
                content = text,
                reasoning = reasoning.toString().trim().takeIf { it.isNotEmpty() },
                model = modelName,
                promptTokens = promptTokens,
                completionTokens = completionTokens,
            )
        }
    }

    /**
     * 带工具（OpenAI function calling）的一轮流式调用：正文增量走 [onDelta]，tool_calls 在流结束后聚合返回。
     * [messages] 是完整 wire 消息（user / assistant（可含 tool_calls）/ tool），由调用方构造；system 提示词单独传。
     * [tools] 为 null 时不带工具（用于最后一轮强制模型直接作答）。
     */
    fun chatStreamTools(
        config: ModelConfig,
        systemPrompt: String,
        messages: List<JSONObject>,
        tools: JSONArray?,
        toolChoice: String = "auto",
        onCall: (okhttp3.Call) -> Unit = {},
        onDelta: (String) -> Unit,
    ): ToolReply {
        if (!config.hasKey) throw ApiException("请先填写 API Key")
        val all = JSONArray()
        all.put(JSONObject().put("role", "system").put("content", systemPrompt))
        messages.forEach { all.put(it) }
        val payload = JSONObject()
            .put("model", config.model)
            .put("messages", all)
            .put("temperature", config.temperature)
            .put("stream", true)
        if (tools != null) {
            payload.put("tools", tools)
            payload.put("tool_choice", toolChoice)
        }
        val request = Request.Builder()
            .url(ModelSettings.completionsUrl(config.baseUrl))
            .header("Authorization", "Bearer ${config.apiKey.trim()}")
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()

        val call = streamClient.newCall(request)
        onCall(call)
        call.execute().use { response ->
            if (!response.isSuccessful) {
                throw ApiException(errorText(response.code, response.body?.string().orEmpty()), response.code)
            }
            val body = response.body ?: throw ApiException("模型返回空内容，请重试")
            val source = body.source()
            val content = StringBuilder()
            val reasoning = StringBuilder()
            var modelName = config.model
            var promptTokens: Int? = null
            var completionTokens: Int? = null
            var finishReason: String? = null
            val toolAcc = sortedMapOf<Int, ToolAcc>()

            fun process(chunk: JSONObject): Boolean {
                chunk.optJSONObject("error")?.let { err ->
                    throw ApiException(err.optString("message").takeIf { it.isNotBlank() } ?: "流式响应错误")
                }
                chunk.optString("model", "").takeIf { it.isNotBlank() }?.let { modelName = it }
                chunk.optJSONObject("usage")?.let { u ->
                    if (u.has("prompt_tokens")) promptTokens = u.optInt("prompt_tokens")
                    if (u.has("completion_tokens")) completionTokens = u.optInt("completion_tokens")
                }
                val choice = chunk.optJSONArray("choices")?.optJSONObject(0) ?: return false
                val delta = choice.optJSONObject("delta") ?: choice.optJSONObject("message")
                if (delta != null) {
                    val piece = (delta.opt("content") as? String).orEmpty()
                    if (piece.isNotEmpty()) {
                        content.append(piece)
                        onDelta(piece)
                    }
                    val r = (delta.opt("reasoning_content") as? String).orEmpty()
                    if (r.isNotEmpty()) reasoning.append(r)
                    delta.optJSONArray("tool_calls")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val tc = arr.optJSONObject(i) ?: continue
                            val idx = if (tc.has("index")) tc.optInt("index") else i
                            val acc = toolAcc.getOrPut(idx) { ToolAcc() }
                            tc.optString("id", "").takeIf { it.isNotBlank() }?.let { if (acc.id.isEmpty()) acc.id.append(it) }
                            val f = tc.optJSONObject("function") ?: continue
                            f.optString("name", "").takeIf { it.isNotBlank() }?.let { if (acc.name.isEmpty()) acc.name.append(it) }
                            val pieceArgs = when (val a = f.opt("arguments")) {
                                null, JSONObject.NULL -> ""
                                is String -> a
                                else -> a.toString()
                            }
                            if (pieceArgs.isNotEmpty()) acc.args.append(pieceArgs)
                        }
                    }
                }
                val fin = choice.opt("finish_reason") as? String
                if (!fin.isNullOrBlank()) finishReason = fin
                return !fin.isNullOrBlank()
            }

            // 第一条有效行：不是 data: 开头 → 普通 JSON 响应（非 SSE）
            var firstDataLine: String? = null
            while (true) {
                val line = source.readUtf8Line() ?: break
                val t = line.trim()
                if (t.isEmpty() || t.startsWith(":")) continue
                if (!t.startsWith("data:")) {
                    return parseToolCompletion(t + "\n" + source.readUtf8(), config.model, onDelta)
                }
                firstDataLine = line
                break
            }

            var done = false
            fun handleDataLine(line: String) {
                val data = line.trim().removePrefix("data:").trim()
                if (data == "[DONE]") {
                    done = true
                    return
                }
                val chunk = runCatching { JSONObject(data) }.getOrNull() ?: return
                if (process(chunk)) done = true
            }
            if (firstDataLine != null) handleDataLine(firstDataLine)
            while (!done) {
                val line = source.readUtf8Line() ?: break
                if (line.trim().startsWith("data:")) handleDataLine(line)
            }

            val text = content.toString().trim()
            val calls = toolAcc.values.mapIndexed { i, a ->
                ToolCall(
                    id = a.id.toString().ifBlank { "call_$i" },
                    name = a.name.toString(),
                    arguments = a.args.toString().ifBlank { "{}" },
                )
            }.filter { it.name.isNotBlank() }
            if (text.isEmpty() && calls.isEmpty() && finishReason == null) {
                throw ApiException("模型返回空内容，请换用 ${ModelConfig.DEEPSEEK_FLASH} 或重试")
            }
            return ToolReply(
                content = text,
                reasoning = reasoning.toString().trim().takeIf { it.isNotEmpty() },
                toolCalls = calls,
                finishReason = finishReason,
                model = modelName,
                promptTokens = promptTokens,
                completionTokens = completionTokens,
            )
        }
    }

    private fun parseToolCompletion(raw: String, fallbackModel: String, onDelta: (String) -> Unit): ToolReply {
        val root = try {
            JSONObject(raw)
        } catch (e: org.json.JSONException) {
            throw ApiException("返回数据解析失败：${e.message}")
        }
        val choice = root.optJSONArray("choices")?.optJSONObject(0)
        val msg = choice?.optJSONObject("message")
        val content = msg?.optString("content", "")?.trim().orEmpty()
        if (content.isNotEmpty()) onDelta(content)
        val calls = mutableListOf<ToolCall>()
        msg?.optJSONArray("tool_calls")?.let { arr ->
            for (i in 0 until arr.length()) {
                val tc = arr.optJSONObject(i) ?: continue
                val f = tc.optJSONObject("function")
                val args = when (val a = f?.opt("arguments")) {
                    null, JSONObject.NULL -> ""
                    is String -> a
                    else -> a.toString()
                }
                val name = f?.optString("name", "").orEmpty()
                if (name.isNotBlank()) {
                    calls.add(ToolCall(tc.optString("id", "call_$i").ifBlank { "call_$i" }, name, args.ifBlank { "{}" }))
                }
            }
        }
        if (content.isEmpty() && calls.isEmpty()) throw ApiException("模型返回空内容，请重试")
        val usage = root.optJSONObject("usage")
        return ToolReply(
            content = content,
            reasoning = msg?.optString("reasoning_content", "")?.trim()?.takeIf { it.isNotEmpty() },
            toolCalls = calls,
            finishReason = choice?.optString("finish_reason"),
            model = root.optString("model", fallbackModel),
            promptTokens = usage?.optInt("prompt_tokens"),
            completionTokens = usage?.optInt("completion_tokens"),
        )
    }

    private fun buildPayload(
        config: ModelConfig,
        systemPrompt: String,
        history: List<ChatMessage>,
        stream: Boolean,
    ): String {
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
        history.forEach { m ->
            messages.put(JSONObject().put("role", m.role).put("content", m.content))
        }
        return JSONObject()
            .put("model", config.model)
            .put("messages", messages)
            .put("temperature", config.temperature)
            .put("stream", stream)
            .toString()
    }

    private fun errorText(code: Int, raw: String): String {
        val serverMsg = runCatching {
            JSONObject(raw).optJSONObject("error")?.optString("message")
        }.getOrNull()?.take(240)
        val hint = when (code) {
            401 -> "API Key 无效或已过期"
            402 -> "账户余额不足，请充值后重试"
            403 -> "无权限访问该模型或地区受限"
            404 -> "接口地址或模型名不正确（检查 Base URL 与模型）"
            429 -> "请求过于频繁或额度受限，请稍后再试"
            in 500..599 -> "服务端暂时不可用"
            else -> "请求失败（HTTP $code）"
        }
        return listOf(hint, serverMsg).filterNotNull().joinToString("：")
    }

    private fun parseCompletion(raw: String, fallbackModel: String): Reply {
        return try {
            val root = JSONObject(raw)
            val choice = root.optJSONArray("choices")?.optJSONObject(0)
            val msg = choice?.optJSONObject("message")
            val content = msg?.optString("content", "")?.trim().orEmpty()
            if (content.isEmpty()) throw ApiException("模型返回空内容，请换用 ${ModelConfig.DEEPSEEK_FLASH} 或重试")
            val usage = root.optJSONObject("usage")
            Reply(
                content = content,
                reasoning = msg?.optString("reasoning_content", "")?.trim()?.takeIf { it.isNotEmpty() },
                model = root.optString("model", fallbackModel),
                promptTokens = usage?.optInt("prompt_tokens"),
                completionTokens = usage?.optInt("completion_tokens"),
            )
        } catch (e: org.json.JSONException) {
            throw ApiException("返回数据解析失败：${e.message}")
        }
    }

    /** 用已录入的 Key 从服务端拉取可用模型列表（GET /models） */
    fun listModels(config: ModelConfig): List<ModelInfo> {
        if (!config.hasKey) throw ApiException("请先填写 API Key")

        val primary = ModelSettings.modelsUrl(config.baseUrl)
        val rootFallback = primary.removeSuffix("/v1/models") + "/models"
        val candidates = listOf(primary, rootFallback).distinct()
        var lastError: ApiException? = null

        for (url in candidates) {
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${config.apiKey.trim()}")
                .header("Accept", "application/json")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val serverMsg = runCatching {
                        JSONObject(raw).optJSONObject("error")?.optString("message")
                    }.getOrNull()?.take(240)
                    val hint = when (response.code) {
                        401 -> "API Key 无效或已过期"
                        402 -> "账户余额不足，请充值后重试"
                        403 -> "无权限访问模型列表或地区受限"
                        404 -> "该端点不支持 /models 列表接口"
                        in 500..599 -> "服务端暂时不可用"
                        else -> "拉取模型列表失败（HTTP ${response.code}）"
                    }
                    lastError = ApiException(listOf(hint, serverMsg).filterNotNull().joinToString("："))
                    return@use
                }
                val arr = runCatching { JSONObject(raw).optJSONArray("data") }.getOrNull()
                    ?: throw ApiException("模型列表格式无法解析（缺少 data 字段）")
                val models = mutableListOf<ModelInfo>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").trim()
                    if (id.isEmpty()) continue
                    fun stringList(key: String): List<String> {
                        val a = obj.optJSONArray(key) ?: return emptyList()
                        return (0 until a.length()).mapNotNull { a.optString(it) }
                    }
                    models += ModelInfo(
                        id = id,
                        name = obj.optString("name", ""),
                        contextWindow = obj.optInt("context_window", -1).takeIf { it > 0 },
                        maxOutputTokens = obj.optInt("max_output_tokens", -1).takeIf { it > 0 },
                        inputModalities = stringList("input_modalities"),
                        effortLevels = obj.optJSONObject("effort")?.let { e ->
                            val levels = e.optJSONArray("supported_levels") ?: return@let emptyList()
                            (0 until levels.length()).mapNotNull { levels.optString(it) }
                        } ?: emptyList(),
                    )
                }
                if (models.isEmpty()) throw ApiException("服务端返回了空的模型列表")
                return models
            }
        }
        throw lastError ?: ApiException("拉取模型列表失败")
    }

    fun testConnection(config: ModelConfig): Reply = chat(
        config = config,
        systemPrompt = "你是连接测试助手，只回复两个字：正常",
        history = listOf(ChatMessage("user", "测试连接")),
    )
}
