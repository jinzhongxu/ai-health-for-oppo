package com.kim.myhealth

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap

/**
 * OPPO 云端数据的「两级存储」：
 *
 * 1. 热缓存 files/cache/cloud_today.json —— 只放「今天」的云端日行 + 各指标游标 + 最近同步时间。
 *    当天数据一天内会被云端反复修订（步数、活动消耗、心率、HRV…），每次同步只重写这个几 KB 的小文件。
 * 2. 历史归档 files/history/cloud/YYYY-MM.json —— 按月分片保存所有「今天之前」的日期，一天一条记录。
 *    历史日期基本不再变化；只有云端修订旧记录（游标捕获到新版本）时才改写对应月份文件。
 *
 * 归档时机（全自动，无需手动操作）：
 *  - 每次同步写回时按日期分流：date < 今天 → 归档文件；date == 今天 → 热缓存。跨零点自然封存。
 *  - App 启动读取时，若热缓存里残留了昨天及更早的日期（App 跨零点没重启），立即挪进归档。
 *  - [pendingDays] 列出最近几天里归档缺失/无核心字段的日期，供启动时判断要不要补拉云端。
 *  - 旧版单文件缓存 files/oppo_cloud_cache.json 首次读取时自动拆分迁移，迁移后删除旧文件。
 */
object HistoryArchive {
    private const val TAG = "MyHealthArchive"
    private val BEIJING: ZoneId = ZoneId.of("Asia/Shanghai")
    private const val MAX_DAYS = 2000
    private const val VERSION = 1
    /** 判断某天是否算「已归档且有数据」的核心字段（任一有值即可）。 */
    private val KEY_FIELDS = listOf("步数", "睡眠时长(分钟)", "静息心率(次/分)")

    private val lock = Any()
    /** 上次写入/读取到的各月文件原文，内容没变就跳过落盘。 */
    private val monthCache = ConcurrentHashMap<String, String>()
    @Volatile private var hotCache: String? = null

    data class Stored(
        val days: Map<String, Map<String, String>>,
        val cursors: Map<String, Long>,
        val updatedAt: Long,
        val archivedDays: Int,
        val hotDays: Int,
        val archivedMonths: Int,
    ) {
        val oldestDate: String? get() = days.keys.minOrNull()
    }

    fun today(): String = LocalDate.now(BEIJING).toString()

    private fun archiveDir(ctx: Context) = File(ctx.filesDir, "history/cloud")
    private fun hotFile(ctx: Context) = File(ctx.filesDir, "cache/cloud_today.json")
    private fun legacyFile(ctx: Context) = File(ctx.filesDir, "oppo_cloud_cache.json")

    /** 读取全部云端数据（归档 + 热缓存）；顺带完成旧缓存迁移与跨零点封存。 */
    fun read(ctx: Context): Stored = synchronized(lock) {
        val archive = LinkedHashMap<String, Map<String, String>>()
        val dir = archiveDir(ctx)
        var months = 0
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedBy { it.name }
            ?.forEach { f ->
                val text = runCatching { f.readText() }.getOrNull() ?: return@forEach
                val month = f.name.removeSuffix(".json")
                monthCache[month] = text
                runCatching {
                    val days = parseDays(JSONObject(text).optJSONObject("days"))
                    archive.putAll(days)
                    if (days.isNotEmpty()) months++
                }.onFailure { Log.w(TAG, "parse $month failed: ${it.message}") }
            }

        var cursors: Map<String, Long> = emptyMap()
        var updatedAt = 0L
        val hot = LinkedHashMap<String, Map<String, String>>()
        val hf = hotFile(ctx)
        if (hf.exists()) {
            runCatching {
                val text = hf.readText()
                hotCache = text
                val root = JSONObject(text)
                updatedAt = root.optLong("updatedAt", 0L)
                cursors = parseCursors(root.optJSONObject("cursors"))
                hot.putAll(parseDays(root.optJSONObject("days")))
            }.onFailure { Log.w(TAG, "parse hot cache failed: ${it.message}") }
        }

        // 旧版单文件缓存迁移：拆成归档 + 热缓存后删除旧文件
        val legacy = legacyFile(ctx)
        if (legacy.exists()) {
            runCatching {
                val root = JSONObject(legacy.readText())
                updatedAt = maxOf(updatedAt, root.optLong("updatedAt", 0L))
                if (cursors.isEmpty()) cursors = parseCursors(root.optJSONObject("cursors"))
                parseDays(root.optJSONObject("cloudDays")).forEach { (d, m) ->
                    if (d !in archive && d !in hot) hot[d] = m
                }
                val merged = LinkedHashMap<String, Map<String, String>>().apply {
                    putAll(archive); putAll(hot)
                }
                val stored = writeLocked(ctx, merged, cursors, updatedAt)
                legacy.delete()
                Log.d(
                    TAG,
                    "migrated legacy cache days=${merged.size} archived=${stored.archivedDays} hot=${stored.hotDays} months=${stored.archivedMonths}",
                )
                return stored
            }.onFailure { Log.w(TAG, "legacy migrate failed: ${it.message}") }
        }

        // 跨零点：热缓存里残留了昨天及更早的日期 → 立刻归档
        val stale = hot.keys.filter { it < today() }
        if (stale.isNotEmpty()) {
            val merged = LinkedHashMap<String, Map<String, String>>().apply {
                putAll(archive); putAll(hot)
            }
            Log.d(TAG, "seal stale hot days=$stale")
            return writeLocked(ctx, merged, cursors, updatedAt)
        }

        val all = LinkedHashMap<String, Map<String, String>>().apply {
            putAll(archive); putAll(hot)
        }
        Stored(all, cursors, updatedAt, archive.size, hot.size, months)
    }

    /** 写入云端数据：按日期自动分流到归档月文件 / 今日热缓存，未变化的月文件不重写。 */
    fun write(
        ctx: Context,
        days: Map<String, Map<String, String>>,
        cursors: Map<String, Long>,
        updatedAt: Long = System.currentTimeMillis(),
    ): Stored = synchronized(lock) { writeLocked(ctx, days, cursors, updatedAt) }

    private fun writeLocked(
        ctx: Context,
        days: Map<String, Map<String, String>>,
        cursors: Map<String, Long>,
        updatedAt: Long,
    ): Stored {
        val today = today()
        val sorted = days.keys.sorted()
        val keep = if (sorted.size > MAX_DAYS) sorted.takeLast(MAX_DAYS) else sorted

        val byMonth = TreeMap<String, MutableMap<String, Map<String, String>>>()
        val hot = LinkedHashMap<String, Map<String, String>>()
        keep.forEach { d ->
            val m = days[d] ?: return@forEach
            if (d < today) byMonth.getOrPut(d.substring(0, 7)) { LinkedHashMap() }[d] = m
            else hot[d] = m
        }

        val dir = archiveDir(ctx)
        dir.mkdirs()
        var archivedDays = 0
        byMonth.forEach { (month, m) ->
            val obj = JSONObject()
            m.toSortedMap().forEach { (d, vals) ->
                obj.put(d, JSONObject().apply { vals.forEach { (k, v) -> put(k, v) } })
            }
            // 月份文件不写 updatedAt：内容只随数据变化，未改动的月份可稳定跳过落盘
            val root = JSONObject()
                .put("version", VERSION)
                .put("month", month)
                .put("days", obj)
            val text = root.toString()
            if (monthCache[month] != text) {
                writeAtomic(File(dir, "$month.json"), text)
                monthCache[month] = text
            }
            archivedDays += m.size
        }
        // 清掉超出保留窗口 / 已无数据的月份文件
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.forEach { f ->
            val month = f.name.removeSuffix(".json")
            if (!byMonth.containsKey(month)) {
                f.delete()
                monthCache.remove(month)
            }
        }

        val hotRoot = JSONObject().put("version", VERSION).put("updatedAt", updatedAt)
        hotRoot.put("cursors", JSONObject().apply { cursors.forEach { (k, v) -> put(k, v) } })
        hotRoot.put("days", JSONObject().apply {
            hot.toSortedMap().forEach { (d, vals) ->
                put(d, JSONObject().apply { vals.forEach { (k, v) -> put(k, v) } })
            }
        })
        val hotText = hotRoot.toString()
        if (hotCache != hotText) {
            writeAtomic(hotFile(ctx), hotText)
            hotCache = hotText
        }

        val all = LinkedHashMap<String, Map<String, String>>()
        byMonth.values.forEach { all.putAll(it) }
        all.putAll(hot)
        return Stored(all, cursors, updatedAt, archivedDays, hot.size, byMonth.size)
    }

    fun updatedAt(ctx: Context): Long = runCatching {
        val f = hotFile(ctx)
        if (f.exists()) JSONObject(f.readText()).optLong("updatedAt", 0L) else 0L
    }.getOrDefault(0L)

    /**
     * 最近 [lookback] 天（不含今天）里，归档缺失或没有任何核心指标的日期。
     * 启动时若非空说明「昨天的数据还没存下来」，需要补拉一次云端。
     */
    fun pendingDays(ctx: Context, lookback: Int = 3): List<String> {
        val stored = read(ctx)
        val today = LocalDate.now(BEIJING)
        val out = mutableListOf<String>()
        for (i in 1..lookback) {
            val d = today.minusDays(i.toLong()).toString()
            val m = stored.days[d]
            if (m == null || KEY_FIELDS.none { !m[it].isNullOrBlank() }) out.add(d)
        }
        return out
    }

    private fun parseDays(obj: JSONObject?): LinkedHashMap<String, Map<String, String>> {
        val out = LinkedHashMap<String, Map<String, String>>()
        obj ?: return out
        obj.keys().forEach { d ->
            val o = obj.optJSONObject(d) ?: return@forEach
            out[d] = o.keys().asSequence().associateWith { k -> o.optString(k) }
        }
        return out
    }

    private fun parseCursors(obj: JSONObject?): Map<String, Long> {
        if (obj == null) return emptyMap()
        val out = LinkedHashMap<String, Long>()
        obj.keys().forEach { k ->
            val v = obj.optLong(k, 0L)
            if (v > 0L) out[k] = v
        }
        return out
    }

    private fun writeAtomic(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }
}
