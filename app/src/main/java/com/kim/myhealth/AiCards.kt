package com.kim.myhealth

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/** AI 回复卡片协议：evidence / clarification / proposal。 */
sealed class AiCard {
    data class Text(val text: String) : AiCard()
    data class Evidence(
        val title: String, val claim: String, val source: String, val level: String, val limit: String,
    ) : AiCard()
    data class Clarification(val question: String, val options: List<String>) : AiCard()
    data class Proposal(
        val action: String, val frequency: String, val durationDays: String, val confirmRequired: Boolean,
    ) : AiCard()
}

/**
 * 容错解析模型输出：
 * 1) 去掉 markdown 代码围栏与孤立标点；
 * 2) 用括号配对（支持嵌套、字符串转义）提取 JSON，而不是正则 [^{}]*；
 * 3) JSON 不合法时做常见修复（中文引号、尾逗号、单引号、字符串内裸换行），仍失败则按字段兜底；
 * 4) 空模板/占位字段（如 "A|B|C"、空字符串）不渲染。
 */
object AiCardParser {

    private val codeFence = Regex("```[a-zA-Z0-9_-]*")
    private val trailingComma = Regex(",\\s*([}\\]])")
    private val keySingleQuote = Regex("'([A-Za-z_][A-Za-z0-9_]*)'\\s*:")
    private val valueSingleQuote = Regex(":\\s*'([^']*)'")
    private val looseField = Regex("\"?([A-Za-z_][A-Za-z0-9_]*)\"?\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")

    fun parse(raw: String, streaming: Boolean = false): List<AiCard> {
        val cleaned = raw.replace(codeFence, "").replace("\r\n", "\n")
        val out = mutableListOf<AiCard>()
        val text = StringBuilder()
        var i = 0
        while (i < cleaned.length) {
            if (cleaned[i] == '{') {
                val end = matchBrace(cleaned, i)
                if (end > i) {
                    val block = cleaned.substring(i, end + 1)
                    val card = toCard(block)
                    if (card != null) {
                        flushText(text, out)
                        out.add(card)
                        i = end + 1
                        continue
                    }
                } else if (streaming && looksLikeJsonObject(cleaned, i)) {
                    // 流式输出中，尾部 JSON 卡片还没闭合：先不展示半截 JSON，等闭合后整卡出现
                    break
                }
            }
            text.append(cleaned[i])
            i++
        }
        flushText(text, out)
        if (out.isEmpty()) return if (streaming) emptyList() else listOf(AiCard.Text(cleanPlain(raw)))
        return out
    }

    /** 判断 start 处的 '{' 后面（跳过空白）是否像 JSON 对象的开头（以引号起始）。 */
    private fun looksLikeJsonObject(s: String, start: Int): Boolean {
        var i = start + 1
        while (i < s.length && s[i].isWhitespace()) i++
        return i < s.length && s[i] == '"'
    }

    /** 去掉尾部尚未闭合的 JSON 卡片片段，用于流式中断时保留已经生成的内容。 */
    fun trimIncomplete(raw: String): String {
        val cleaned = raw.replace(codeFence, "").replace("\r\n", "\n")
        var cut = cleaned.length
        var i = cleaned.indexOf('{')
        while (i >= 0) {
            val end = matchBrace(cleaned, i)
            if (end < 0) {
                if (looksLikeJsonObject(cleaned, i)) cut = i
                break
            }
            i = cleaned.indexOf('{', end + 1)
        }
        return cleanPlain(cleaned.substring(0, cut))
    }

    /** 流式输出尾部是否正在生成一张尚未闭合的卡片（用于显示“正在整理成卡片”提示）。 */
    fun hasUnclosedJson(raw: String): Boolean {
        val cleaned = raw.replace(codeFence, "").replace("\r\n", "\n")
        var i = cleaned.indexOf('{')
        while (i >= 0) {
            val end = matchBrace(cleaned, i)
            if (end < 0) return looksLikeJsonObject(cleaned, i)
            i = cleaned.indexOf('{', end + 1)
        }
        return false
    }

    /**
     * 逐块扫描 JSON 卡并改写 evidence 卡：rewrite 返回 null 表示删除该卡（未通过证据库校验）。
     * 返回 (改写后的文本, 删除条数)。只处理括号闭合的块，未闭合的保持原样。
     */
    fun rewriteEvidence(raw: String, rewrite: (JSONObject) -> JSONObject?): Pair<String, Int> {
        val cleaned = raw.replace(codeFence, "").replace("\r\n", "\n")
        val sb = StringBuilder(cleaned.length)
        var dropped = 0
        var i = 0
        while (i < cleaned.length) {
            if (cleaned[i] == '{') {
                val end = matchBrace(cleaned, i)
                if (end > i) {
                    val block = cleaned.substring(i, end + 1)
                    val obj = parseObject(block)
                    if (obj != null && obj.optString("type").trim().equals("evidence", true)) {
                        val next = rewrite(obj)
                        if (next == null) {
                            dropped++
                            i = end + 1
                            continue
                        }
                        sb.append(next.toString())
                        i = end + 1
                        continue
                    }
                }
            }
            sb.append(cleaned[i])
            i++
        }
        return sb.toString().trim() to dropped
    }

    /** 从 start 处的 '{' 开始找配对的 '}'，跳过字符串字面量与转义。 */
    private fun matchBrace(s: String, start: Int): Int {
        var depth = 0
        var inStr = false
        var escape = false
        var i = start
        while (i < s.length) {
            val c = s[i]
            if (inStr) {
                when {
                    escape -> escape = false
                    c == '\\' -> escape = true
                    c == '"' -> inStr = false
                }
            } else {
                when (c) {
                    '"' -> inStr = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
            i++
        }
        return -1
    }

    private fun flushText(buf: StringBuilder, out: MutableList<AiCard>) {
        val t = cleanPlain(buf.toString())
        if (t.isNotBlank()) out.add(AiCard.Text(t))
        buf.setLength(0)
    }

    /** 清理正文：去围栏/反引号，丢弃只剩标点的行，压缩空行。 */
    private fun cleanPlain(s: String): String {
        return s
            .replace(codeFence, "")
            .replace(Regex("`+"), "")
            .replace("\r\n", "\n")
            .lines()
            .map { it.trimEnd() }
            .filterNot { line ->
                val t = line.trim()
                t.isNotEmpty() && t.all { it in "{}[],:;\"'`|" }
            }
            .joinToString("\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    private fun toCard(block: String): AiCard? {
        val obj = parseObject(block) ?: return null
        val type = obj.optString("type").trim().lowercase()
        return when (type) {
            "evidence" -> {
                val title = field(obj, "title")
                val claim = field(obj, "claim")
                val source = field(obj, "source")
                val level = field(obj, "level").let { if (it.uppercase() in setOf("A", "B", "C")) it.uppercase() else "" }
                val limit = field(obj, "limit")
                if (title.isBlank() && claim.isBlank() && source.isBlank() && limit.isBlank()) null
                else AiCard.Evidence(title, claim, source, level, limit)
            }
            "clarification" -> {
                val question = field(obj, "question")
                val options = obj.optJSONArray("options")?.let { arr ->
                    (0 until arr.length()).mapNotNull { idx ->
                        val o = arr.opt(idx)
                        val s = when (o) {
                            is JSONObject -> field(o, "text").ifBlank { field(o, "label") }
                            JSONObject.NULL -> ""
                            else -> o?.toString().orEmpty()
                        }
                        cleanField(s).takeIf { it.isNotBlank() }
                    }
                } ?: emptyList()
                if (question.isBlank() && options.isEmpty()) null
                else AiCard.Clarification(question, options)
            }
            "proposal" -> {
                val action = field(obj, "action")
                if (action.isBlank()) null
                else AiCard.Proposal(
                    action = action,
                    frequency = field(obj, "frequency"),
                    durationDays = field(obj, "duration_days").ifBlank { field(obj, "duration") },
                    confirmRequired = obj.optBoolean("confirm_required", true),
                )
            }
            else -> null
        }
    }

    private fun parseObject(block: String): JSONObject? {
        runCatching { return JSONObject(block) }
        runCatching { return JSONObject(repair(block)) }
        // 兜底：把 \"key\":\"value\" 对抓出来重组，仍要求有 type 才算卡片
        return runCatching {
            val pairs = looseField.findAll(block).associate { it.groupValues[1] to it.groupValues[2] }
            val type = pairs["type"] ?: return null
            val o = JSONObject()
            pairs.forEach { (k, v) -> if (k != "options") o.put(k, v) }
            // options 若是字符串数组，单独抓
            Regex("\"options\"\\s*:\\s*\\[([^\\]]*)]").find(block)?.groupValues?.get(1)?.let { inner ->
                val arr = JSONArray()
                Regex("\"([^\"]+)\"").findAll(inner).forEach { arr.put(it.groupValues[1]) }
                o.put("options", arr)
            }
            o.put("type", type)
            o
        }.getOrNull()
    }

    private fun repair(s: String): String {
        var t = s
            .replace('“', '"').replace('”', '"')
            .replace('‘', '\'').replace('’', '\'')
        t = escapeNewlinesInStrings(t)
        t = keySingleQuote.replace(t) { "\"${it.groupValues[1]}\":" }
        t = valueSingleQuote.replace(t) { ": \"${it.groupValues[1]}\"" }
        t = trailingComma.replace(t, "$1")
        return t
    }

    private fun escapeNewlinesInStrings(s: String): String {
        val sb = StringBuilder(s.length)
        var inStr = false
        var escape = false
        for (c in s) {
            if (inStr) {
                when {
                    escape -> { sb.append(c); escape = false }
                    c == '\\' -> { sb.append(c); escape = true }
                    c == '"' -> { sb.append(c); inStr = false }
                    c == '\n' -> sb.append("\\n")
                    c == '\r' -> Unit
                    else -> sb.append(c)
                }
            } else {
                if (c == '"') inStr = true
                sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun field(o: JSONObject, key: String): String {
        val v = o.opt(key) ?: return ""
        val s = when (v) {
            is JSONArray -> (0 until v.length()).joinToString("、") { v.optString(it) }
            JSONObject.NULL -> ""
            else -> v.toString()
        }
        return cleanField(s)
    }

    private fun cleanField(s: String): String = s
        .replace("**", "")
        .replace(Regex("`+"), "")
        .trim()
        .trim('"')
        .trim()
        .let { v ->
            // 过滤模型照抄模板留下的占位符
            if (v.equals("A|B|C", true) || v.equals("A/B/C", true) || v in setOf("...", "…", "标题", "内容", "字段")) "" else v
        }
}

@Composable
fun AiMessageView(
    isUser: Boolean,
    raw: String,
    onOptionClick: (String) -> Unit,
    onProposalDecision: (String, String) -> Unit,
    onEvidenceClick: (AiCard.Evidence) -> Unit = {},
    streaming: Boolean = false,
    tools: List<String> = emptyList(),
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        if (isUser) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.85f)
                    .clip(RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp))
                    .background(Color(0xFFF2E3D3))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(raw, style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.secondary),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "AI 顾问",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (tools.isNotEmpty()) {
                    Text(
                        "数据依据：" + tools.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                AiCardParser.parse(raw, streaming = streaming).forEach { card ->
                    when (card) {
                        is AiCard.Text -> if (card.text.isNotBlank()) MarkdownText(card.text)
                        is AiCard.Evidence -> EvidenceCard(card, onEvidenceClick)
                        is AiCard.Clarification -> ClarificationCard(card, onOptionClick)
                        is AiCard.Proposal -> ProposalCard(card, onProposalDecision)
                    }
                }
                if (streaming) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TypingDots()
                        if (AiCardParser.hasUnclosedJson(raw)) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "正在整理成卡片…",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

private val numberedPrefix = Regex("^\\d+[.、)]\\s+")

/** 流式输出时的三颗呼吸圆点，表示模型仍在生成 */
@Composable
private fun TypingDots() {
    val transition = rememberInfiniteTransition(label = "typingDots")
    Row(
        modifier = Modifier.padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { i ->
            val alpha by transition.animateFloat(
                initialValue = 0.22f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 520, delayMillis = i * 140, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "dot$i",
            )
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = alpha)),
            )
        }
    }
}

/** 轻量 Markdown：标题、列表、**加粗**；不引入第三方库。 */
@Composable
private fun MarkdownText(text: String) {
    val color = MaterialTheme.colorScheme.onSurface
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        text.split("\n").forEach { rawLine ->
            val line = rawLine.trim()
            when {
                line.isEmpty() -> Spacer(Modifier.height(2.dp))
                line.startsWith("### ") || line.startsWith("## ") -> {
                    val t = line.removePrefix("### ").removePrefix("## ")
                    Text(inlineMd(t), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = color)
                }
                line.startsWith("# ") -> {
                    Text(inlineMd(line.removePrefix("# ")), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = color)
                }
                line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ") -> {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text("•", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(inlineMd(line.drop(2).trim()), style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.weight(1f))
                    }
                }
                numberedPrefix.containsMatchIn(line) -> {
                    val prefix = numberedPrefix.find(line)!!.value.trim()
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(prefix, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.width(6.dp))
                        Text(inlineMd(line.removePrefix(prefix).trim()), style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.weight(1f))
                    }
                }
                else -> Text(inlineMd(line), style = MaterialTheme.typography.bodyMedium, color = color)
            }
        }
    }
}

private fun inlineMd(s: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    var bold = false
    while (i < s.length) {
        if (i + 1 < s.length && s[i] == '*' && s[i + 1] == '*') {
            bold = !bold
            i += 2
            continue
        }
        val start = i
        while (i < s.length && !(i + 1 < s.length && s[i] == '*' && s[i + 1] == '*')) i++
        val chunk = s.substring(start, i)
        if (bold) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(chunk) } else append(chunk)
    }
}

@Composable
private fun EvidenceCard(card: AiCard.Evidence, onClick: (AiCard.Evidence) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .clickable { onClick(card) }
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("证据卡", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            if (card.level.isNotBlank()) StatusPill("等级 ${card.level}", StatusTone.INFO)
        }
        if (card.title.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(card.title, style = MaterialTheme.typography.titleSmall)
        }
        if (card.claim.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(card.claim, style = MaterialTheme.typography.bodySmall)
        }
        if (card.source.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text("来源：${card.source}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (card.limit.isNotBlank()) {
            Text("局限：${card.limit}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ClarificationCard(card: AiCard.Clarification, onOptionClick: (String) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
            .padding(12.dp),
    ) {
        Text("需要你确认", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
        if (card.question.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(card.question, style = MaterialTheme.typography.bodyMedium)
        }
        if (card.options.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            card.options.forEach { opt ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { onOptionClick(opt) }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    Text(opt, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun ProposalCard(card: AiCard.Proposal, onDecision: (String, String) -> Unit) {
    // 确认执行闭环：确认后按钮变「已纳入 ✓」禁用态；同文案建议重启 App 后仍保持已纳入
    // （初始态读 LocalStore 最近一条已确认 AI action）
    val context = LocalContext.current
    var decided by remember(card.action) { mutableStateOf(LocalStore.loadAiAction(context)?.first == card.action) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(12.dp),
    ) {
        Text("行动建议", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
        Spacer(Modifier.height(4.dp))
        Text(card.action, style = MaterialTheme.typography.bodyMedium)
        val meta = listOfNotNull(
            card.frequency.takeIf { it.isNotBlank() },
            card.durationDays.takeIf { it.isNotBlank() }?.let { if (it.endsWith("天")) it else "$it 天" },
        ).joinToString(" · ")
        if (meta.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFFF1DDC4))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF7A4A21),
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (decided) {
            SoftButton("已纳入 ✓", primary = true, enabled = false, onClick = {})
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SoftButton("确认执行", primary = true, onClick = {
                    decided = true
                    onDecision(card.action, "confirmed")
                })
                SoftButton("暂不采纳", onClick = {
                    decided = true
                    onDecision(card.action, "rejected")
                })
            }
        }
    }
}
