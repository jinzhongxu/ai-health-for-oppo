package com.kim.myhealth

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 本地工具驱动的多轮 Agent 循环（只读工具，全部在手机上执行）。
 *
 * 流程：用户问题 → 模型（带 tools 流式）→ 返回 tool_calls → 本机执行 → 结果作为 role=tool 回传 → …
 * 最多 [MAX_TOOL_ROUNDS] 轮工具调用，最后一轮不带 tools 强制模型直接作答；随后做证据卡校验（库内 id + 规范化）。
 *
 * 护栏：
 *  - 轮数上限 5；每轮最多执行 8 个调用；单工具超时 6s；累计 prompt token 预算 90k；
 *  - 相同（工具+参数）重复调用直接复用上次结果，连续两轮全是重复则停止取数强制作答；
 *  - 工具返回超过 14000 字符截断；工具异常返回结构化错误而不是抛出；
 *  - 每次工具调用/每轮/结束写入 files/ai_trace.jsonl（不记录 API Key，问题只记前 120 字）。
 *  - 首轮收到 HTTP 400/404/422 或与 tools 相关的错误时抛 [FallbackException]，由调用方回退事实包模式。
 */
object AiAgent {

    const val MAX_TOOL_ROUNDS = 5
    private const val MAX_CALLS_PER_ROUND = 8
    private const val TOOL_TIMEOUT_MS = 6_000L
    /** 运动逐点详情首次需要从 OPPO 云端下载并解密，允许更长的单次等待。 */
    private const val DETAIL_TOOL_TIMEOUT_MS = 30_000L
    private const val PROMPT_TOKEN_BUDGET = 90_000
    private const val RESULT_CHAR_CAP = 14_000
    private const val TRACE_FILE = "ai_trace.jsonl"
    private const val TRACE_MAX_BYTES = 512 * 1024
    private const val TAG = "MyHealthAgent"

    data class Result(
        val content: String,
        val toolsUsed: List<String>,
        val rounds: Int,
        val toolCalls: Int,
        val droppedEvidence: Int,
        val promptTokens: Int,
        val completionTokens: Int,
        val elapsedMs: Long,
    )

    /** 端点不支持 tools 等可回退错误。 */
    class FallbackException(message: String, val code: Int = 0) : Exception(message)

    sealed class Event {
        /** 新一轮开始：丢弃上一轮的流式文本。 */
        object Reset : Event()
        data class Delta(val text: String) : Event()
        data class Status(val text: String) : Event()
        data class Tool(val name: String) : Event()
    }

    fun buildSystemPrompt(context: Context): String {
        val now = LocalDateTime.now()
        val weekday = now.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.CHINA)
        val time = now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        return buildString {
            append(AiSystemPrompt.TEXT)
            append("\n【当前时间】$time（$weekday，本机时区）。涉及「今天/昨天/上周/最近」时以此为准；具体数据一律以工具返回的日期为准。")
        }
    }

    private fun wireHistory(history: List<DeepSeekClient.ChatMessage>): MutableList<JSONObject> {
        val out = mutableListOf<JSONObject>()
        history.takeLast(8).forEach { m ->
            if (m.role != "user" && m.role != "assistant") return@forEach
            val raw = m.content.trim()
            if (raw.isEmpty()) return@forEach
            val text = if (m.role == "assistant" && raw.length > 1800) raw.take(1800) + "…（历史回复已截断）" else raw
            out.add(JSONObject().put("role", m.role).put("content", text))
        }
        return out
    }

    private fun truncateResult(result: String): String =
        if (result.length <= RESULT_CHAR_CAP) result
        else result.take(RESULT_CHAR_CAP) + "\n…[工具结果过长，已截断；请缩小查询范围后重新调用]"

    private fun toolError(code: String, message: String): String =
        JSONObject().put("ok", false)
            .put("error", JSONObject().put("code", code).put("message", message))
            .toString()

    suspend fun run(
        context: Context,
        config: ModelConfig,
        history: List<DeepSeekClient.ChatMessage>,
        question: String,
        onEvent: (Event) -> Unit = {},
        onCall: (okhttp3.Call) -> Unit = {},
    ): Result {
        val startedAt = SystemClock.elapsedRealtime()
        val runId = System.currentTimeMillis().toString(36)
        // 调试钩子：Debug 包在 files/force_legacy 存在时模拟「端点不支持 tools」，用于验证回退到事实包单轮模式
        val debuggable = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (debuggable && File(context.filesDir, "force_legacy").exists()) {
            throw FallbackException("调试开关：模拟端点不支持工具调用", 400)
        }
        val systemPrompt = buildSystemPrompt(context)
        val toolsJson = AiTools.toolsJson()
        val wire = wireHistory(history)
        wire.add(JSONObject().put("role", "user").put("content", question))

        val toolsUsed = LinkedHashSet<String>()
        val executed = HashMap<String, String>()
        var toolCalls = 0
        var promptTokens = 0
        var completionTokens = 0
        var duplicateOnlyRounds = 0
        var round = 0
        var finalContent = ""
        var forceFinal = false
        var traceError = ""

        trace(context, JSONObject()
            .put("ts", System.currentTimeMillis()).put("run", runId).put("type", "start")
            .put("model", config.model).put("q", question.take(120)).put("history", wire.size - 1))

        try {
            while (true) {
                val isFinalRound = round >= MAX_TOOL_ROUNDS || forceFinal || promptTokens >= PROMPT_TOKEN_BUDGET
                if (round > 0) onEvent(Event.Reset)
                onEvent(Event.Status(if (round == 0) "模型正在分析…" else "模型正在整理结果…"))

                val reply = try {
                    DeepSeekClient.chatStreamTools(
                        config = config,
                        systemPrompt = systemPrompt,
                        messages = wire,
                        tools = if (isFinalRound) null else toolsJson,
                        onCall = onCall,
                    ) { piece -> onEvent(Event.Delta(piece)) }
                } catch (e: DeepSeekClient.ApiException) {
                    val msg = e.message.orEmpty()
                    if (round == 0 && (e.code in listOf(400, 404, 422) || msg.contains("tool", true) || msg.contains("function", true))) {
                        throw FallbackException(msg.ifBlank { "该端点不支持工具调用（HTTP ${e.code}）" }, e.code)
                    }
                    throw e
                }
                promptTokens += reply.promptTokens ?: 0
                completionTokens += reply.completionTokens ?: 0

                if (reply.toolCalls.isEmpty()) {
                    finalContent = reply.content.trim()
                    if (finalContent.isEmpty()) throw DeepSeekClient.ApiException("模型未返回内容，请重试")
                    trace(context, JSONObject()
                        .put("ts", System.currentTimeMillis()).put("run", runId).put("type", "final")
                        .put("round", round).put("len", finalContent.length)
                        .put("prompt_tokens", promptTokens).put("completion_tokens", completionTokens))
                    break
                }
                if (isFinalRound) {
                    // 已明确不带 tools 仍只给工具调用（极少见）：中止并报错，不让循环空转
                    throw DeepSeekClient.ApiException("模型在收尾轮仍只返回工具调用，请重试或更换模型")
                }

                // 记录 assistant 的 tool_calls 消息
                val tcArr = JSONArray()
                reply.toolCalls.forEach { tc ->
                    tcArr.put(JSONObject()
                        .put("id", tc.id)
                        .put("type", "function")
                        .put("function", JSONObject().put("name", tc.name).put("arguments", tc.arguments)))
                }
                wire.add(JSONObject()
                    .put("role", "assistant")
                    .put("content", reply.content)
                    .put("tool_calls", tcArr))

                val calls = reply.toolCalls.take(MAX_CALLS_PER_ROUND)
                val overflow = reply.toolCalls.drop(MAX_CALLS_PER_ROUND)
                var dupInRound = 0
                val roundTools = LinkedHashSet<String>()

                calls.forEach { tc ->
                    toolCalls++
                    val label = AiTools.displayName(tc.name)
                    val signature = tc.name + "|" + tc.arguments.trim()
                    val cached = executed[signature]
                    val result: String
                    if (cached != null) {
                        dupInRound++
                        result = cached
                        trace(context, JSONObject()
                            .put("ts", System.currentTimeMillis()).put("run", runId).put("type", "duplicate")
                            .put("round", round).put("tool", tc.name))
                    } else {
                        onEvent(Event.Tool(label))
                        toolsUsed.add(label)
                        roundTools.add(label)
                        val t0 = SystemClock.elapsedRealtime()
                        val timeoutMs = if (tc.name == "get_workout_detail") DETAIL_TOOL_TIMEOUT_MS else TOOL_TIMEOUT_MS
                        val executedResult = withTimeoutOrNull(timeoutMs) {
                            runInterruptible(Dispatchers.IO) {
                                AiTools.executeRaw(context, tc.name, tc.arguments)
                            }
                        }
                        val ms = SystemClock.elapsedRealtime() - t0
                        result = executedResult ?: toolError("TIMEOUT", "工具 ${tc.name} 执行超过 ${timeoutMs / 1000} 秒，已中止；可缩小查询范围后重试")
                        val ok = result.startsWith("{\"ok\":true")
                        executed[signature] = result
                        trace(context, JSONObject()
                            .put("ts", System.currentTimeMillis()).put("run", runId).put("type", "tool")
                            .put("round", round).put("tool", tc.name)
                            .put("args", tc.arguments.take(240)).put("ok", ok).put("ms", ms).put("bytes", result.length))
                    }
                    wire.add(JSONObject()
                        .put("role", "tool")
                        .put("tool_call_id", tc.id)
                        .put("content", truncateResult(result)))
                }
                overflow.forEach { tc ->
                    wire.add(JSONObject()
                        .put("role", "tool")
                        .put("tool_call_id", tc.id)
                        .put("content", toolError("TOO_MANY_CALLS", "单轮最多执行 $MAX_CALLS_PER_ROUND 个工具调用，此调用被跳过；请合并查询后重试")))
                }
                trace(context, JSONObject()
                    .put("ts", System.currentTimeMillis()).put("run", runId).put("type", "round")
                    .put("round", round).put("calls", calls.size)
                    .put("tools", JSONArray(roundTools.toList()))
                    .put("dup", dupInRound)
                    .put("prompt_tokens", promptTokens).put("completion_tokens", completionTokens))

                // 整轮都是重复调用 → 第一次警告，连续第二次就停止取数强制作答
                if (dupInRound >= calls.size && calls.isNotEmpty() && roundTools.isEmpty()) {
                    duplicateOnlyRounds++
                    if (duplicateOnlyRounds >= 2) forceFinal = true
                } else {
                    duplicateOnlyRounds = 0
                }
                round++
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            trace(context, JSONObject()
                .put("ts", System.currentTimeMillis()).put("run", runId).put("type", "cancelled")
                .put("round", round).put("tools", JSONArray(toolsUsed.toList())))
            throw e
        } catch (e: Throwable) {
            traceError = e.message?.take(200) ?: e.javaClass.simpleName
            trace(context, JSONObject()
                .put("ts", System.currentTimeMillis()).put("run", runId).put("type", "error")
                .put("round", round).put("error", traceError))
            throw e
        }

        val (clean, dropped) = EvidenceLibrary.sanitize(context, finalContent)
        val content = clean.trim().ifEmpty { finalContent.trim() }
        val elapsed = SystemClock.elapsedRealtime() - startedAt
        Log.d(TAG, "done rounds=$round tools=$toolCalls used=${toolsUsed.joinToString(",")} droppedEv=$dropped tokens=$promptTokens/$completionTokens ${elapsed}ms")
        trace(context, JSONObject()
            .put("ts", System.currentTimeMillis()).put("run", runId).put("type", "done")
            .put("rounds", round).put("tool_calls", toolCalls).put("tools", JSONArray(toolsUsed.toList()))
            .put("dropped_evidence", dropped).put("elapsed_ms", elapsed)
            .put("prompt_tokens", promptTokens).put("completion_tokens", completionTokens))
        return Result(
            content = content,
            toolsUsed = toolsUsed.toList(),
            rounds = round,
            toolCalls = toolCalls,
            droppedEvidence = dropped,
            promptTokens = promptTokens,
            completionTokens = completionTokens,
            elapsedMs = elapsed,
        )
    }

    /** 追加一行 trace 到应用私有目录；超过上限时保留后半段，写入失败不影响对话。 */
    private fun trace(context: Context, obj: JSONObject) {
        runCatching {
            val f = File(context.filesDir, TRACE_FILE)
            if (f.exists() && f.length() > TRACE_MAX_BYTES) {
                val lines = f.readLines()
                f.writeText(lines.takeLast((lines.size / 2).coerceAtLeast(50)).joinToString("\n") + "\n")
            }
            f.appendText(obj.toString() + "\n")
        }
    }
}
