package com.kim.myhealth

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/**
 * 本地循证证据库（assets/evidence_library.json，P0 精简 30 篇）。
 * - 只作为「模型可引用文献」的唯一来源：证据卡必须带库内 id，App 侧校验并规范化（防编造题录/结论）。
 * - 无向量检索：30 篇规模按主题标签 + 关键词评分即可，避免过度设计。
 */
object EvidenceLibrary {

    private const val TAG = "MyHealthEvidence"
    private const val ASSET = "evidence_library.json"

    data class Item(
        val id: String,
        val title: String,
        val authors: String,
        val journal: String,
        val year: Int,
        val doi: String,
        val type: String,
        val level: String,
        val claim: String,
        val limit: String,
        val topics: List<String>,
        val tools: List<String>,
    ) {
        /** 证据卡 source 的规范写法：「作者 · 期刊 年份」 */
        val source: String get() = "$authors · $journal $year"
    }

    @Volatile private var cache: List<Item>? = null
    @Volatile private var byId: Map<String, Item> = emptyMap()

    /** 中文主题词 → 库内 topic 标签，用于把中文提问映射到英文标签检索。 */
    private val topicSynonyms: List<Pair<List<String>, List<String>>> = listOf(
        listOf("睡眠", "睡", "熬夜", "入睡", "失眠", "作息") to listOf("sleep", "regularity", "duration"),
        listOf("hrv", "心率变异性") to listOf("hrv"),
        listOf("心率", "静息心率", "心率区间") to listOf("heart_rate", "intensity", "rhr"),
        listOf("负荷", "训练量", "练多", "加量", "训练安排", "计划") to listOf("load", "acwr", "fatigue", "prescription"),
        listOf("恢复", "累", "疲劳", "状态") to listOf("recovery", "fatigue"),
        listOf("步数", "走路", "久坐", "日常活动") to listOf("activity", "steps", "sedentary"),
        listOf("体脂", "体重", "肌肉", "减脂", "体成分", "增肌") to listOf("body", "bia", "strength", "energy"),
        listOf("强度", "配速", "有氧", "耐力") to listOf("intensity", "prescription"),
        listOf("跑步", "跑姿", "步频", "跑鞋") to listOf("biomechanics", "running"),
        listOf("手表", "设备", "准确", "误差", "穿戴") to listOf("device", "accuracy"),
        listOf("能量", "热量", "代谢", "基础代谢") to listOf("energy"),
        listOf("过度训练", "伤病", "受伤") to listOf("overtraining", "injury", "load"),
    )

    fun items(context: Context): List<Item> {
        cache?.let { return it }
        synchronized(this) {
            cache?.let { return it }
            val loaded = runCatching {
                val raw = context.assets.open(ASSET).bufferedReader().use { it.readText() }
                val arr = JSONObject(raw).optJSONArray("items") ?: JSONArray()
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val id = o.optString("id").trim()
                    if (id.isEmpty()) return@mapNotNull null
                    Item(
                        id = id,
                        title = o.optString("title"),
                        authors = o.optString("authors"),
                        journal = o.optString("journal"),
                        year = o.optInt("year"),
                        doi = o.optString("doi"),
                        type = o.optString("type"),
                        level = o.optString("level", "C").uppercase().takeIf { it in setOf("A", "B", "C") } ?: "C",
                        claim = o.optString("claim"),
                        limit = o.optString("limit"),
                        topics = o.optJSONArray("topics").stringList(),
                        tools = o.optJSONArray("tools").stringList(),
                    )
                }
            }.onFailure { Log.w(TAG, "load evidence failed: ${it.message}") }.getOrDefault(emptyList())
            cache = loaded
            byId = loaded.associateBy { it.id }
            return loaded
        }
    }

    private fun JSONArray?.stringList(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotBlank() } }
    }

    fun byId(context: Context, id: String): Item? {
        items(context)
        return byId[id.trim().lowercase()] ?: byId[id.trim()]
    }

    /** 主题标签（playbook / 工具 notes 用）→ 该主题全部条目。 */
    fun byTopic(context: Context, topic: String): List<Item> {
        val t = topic.trim().lowercase()
        val topicTags = topicSynonyms.firstOrNull { (cn, _) -> cn.any { t == it.lowercase() } }?.second
        return items(context).filter { item ->
            item.topics.any { tag -> tag.equals(t, true) } ||
                topicTags?.any { syn -> item.topics.any { it.equals(syn, true) } } == true
        }
    }

    /** 关键词 / 主题检索；query 与 topic 为空时返回目录（id + 年份 + 主题 + 主张）。 */
    fun search(context: Context, query: String, topic: String, limit: Int = 8): List<Item> {
        val all = items(context)
        val q = query.trim().lowercase()
        val t = topic.trim().lowercase()
        if (q.isEmpty() && t.isEmpty()) return all
        val tokens = q.split(Regex("[\\s,，、;；]+")).filter { it.length >= 2 }
        val mappedTopics = mutableSetOf<String>()
        if (t.isNotEmpty()) mappedTopics.add(t)
        topicSynonyms.forEach { (cn, tags) ->
            if (t.isNotEmpty() && cn.any { it.contains(t) || t.contains(it) }) mappedTopics.addAll(tags)
            if (q.isNotEmpty() && cn.any { q.contains(it.lowercase()) }) mappedTopics.addAll(tags)
        }
        return all.map { item ->
            var score = 0.0
            mappedTopics.forEach { tag ->
                if (item.topics.any { it.equals(tag, true) }) score += 3.0
            }
            tokens.forEach { tok ->
                if (item.id.lowercase().contains(tok)) score += 4.0
                if (item.title.lowercase().contains(tok)) score += 2.0
                if (item.topics.any { it.lowercase().contains(tok) }) score += 2.5
                if (item.claim.lowercase().contains(tok)) score += 1.2
                if (item.authors.lowercase().contains(tok)) score += 1.0
            }
            if (q.isNotEmpty() && item.id.lowercase() == q) score += 10.0
            item to score
        }.filter { it.second > 0.0 }
            .sortedWith(compareByDescending<Pair<Item, Double>> { it.second }.thenBy { it.first.id })
            .take(limit.coerceIn(1, 12))
            .map { it.first }
    }

    /** 传给模型的紧凑条目（带库内 id 与规范 source）。 */
    fun toJson(item: Item, includeDoi: Boolean = true): JSONObject = JSONObject().apply {
        put("id", item.id)
        put("title", item.title)
        put("source", item.source)
        put("year", item.year)
        put("level", item.level)
        put("type", item.type)
        put("claim", item.claim)
        put("limit", item.limit)
        put("topics", JSONArray(item.topics))
        if (includeDoi) put("doi", item.doi)
    }

    fun catalogJson(context: Context): JSONObject {
        val all = items(context)
        val topics = all.flatMap { it.topics }.distinct().sorted()
        val arr = JSONArray()
        all.forEach { item ->
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("year", item.year)
                    .put("level", item.level)
                    .put("topics", JSONArray(item.topics))
                    .put("claim", item.claim),
            )
        }
        return JSONObject().put("count", all.size).put("topics", JSONArray(topics)).put("items", arr)
    }

    /** 证据卡规范化：仅接受库内 id；题录/结论/边界一律用库内文本，忽略模型填写的字段。 */
    fun canonicalize(rawCard: JSONObject): JSONObject? {
        val id = rawCard.optString("id").trim().lowercase()
        if (id.isEmpty()) return null
        val item = byIdCache[id] ?: return null
        return JSONObject()
            .put("type", "evidence")
            .put("id", item.id)
            .put("title", item.title)
            .put("claim", item.claim)
            .put("source", item.source)
            .put("level", item.level)
            .put("limit", item.limit)
    }

    @Volatile private var byIdCache: Map<String, Item> = emptyMap()

    fun ensureLoaded(context: Context) {
        val list = items(context)
        if (byIdCache.size != list.size) byIdCache = list.associateBy { it.id }
    }

    /**
     * 扫描模型输出中的 evidence 卡片并校验：库内 id 的卡用库内文本重建；无 id 或 id 不在库中的卡直接删除。
     * 返回 (清洗后文本, 删除条数)。
     */
    fun sanitize(context: Context, raw: String): Pair<String, Int> {
        ensureLoaded(context)
        if (raw.isBlank()) return raw to 0
        return AiCardParser.rewriteEvidence(raw) { obj -> canonicalize(obj) }
    }
}
