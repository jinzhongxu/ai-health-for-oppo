package com.kim.myhealth

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.round
import kotlin.reflect.KClass

/**
 * 本地历史数据仓库：assets/health_history.json（由 build_app_data.py 从两份 CSV 派生）作为 OPPO 主表基线，
 * 叠加 Health Connect 自聚合缓存（新日期追加、空字段补齐）与米家实时体成分。
 * 口径：空白 = 未记录，绝不按 0 补值；消费级指标一律按趋势与个人基线解读。
 */
object HealthHistory {

    data class Daily(val map: Map<String, String>) {
        val date: String get() = map["日期"] ?: ""
        fun num(key: String): Double? = map[key]?.toDoubleOrNull()
        fun str(key: String): String = map[key] ?: ""
        fun has(key: String): Boolean = map.containsKey(key) && map[key]!!.isNotBlank()
    }

    data class Body(val map: Map<String, String>) {
        val time: String get() = map["测量时间"] ?: ""
        val date: String get() = time.take(10)
        fun num(key: String): Double? = map[key]?.toDoubleOrNull()
        fun str(key: String): String = map[key] ?: ""
    }

    data class Point(val date: String, val value: Double, val label: String = "")

    private var dailyList by mutableStateOf<List<Daily>>(emptyList())
    private var bodyList by mutableStateOf<List<Body>>(emptyList())
    private var metaJson: JSONObject = JSONObject()
    /** 云端历史已归档天数（昨天及更早，存 files/history/cloud/YYYY-MM.json）与今日热缓存天数。 */
    private var cloudArchivedDays by mutableIntStateOf(0)
    private var cloudHotDays by mutableIntStateOf(0)

    /** OPPO 主表基线（assets + 电脑端 adb 推送的 import 文件）；HC 只在其上叠加，不覆盖已有值。 */
    private var baseDaily: List<Daily> = emptyList()
    private var baseBody: List<Body> = emptyList()
    /** Health Connect 按日聚合缓存：日期 -> 中文列名 -> 值。 */
    private var hcDays: Map<String, Map<String, String>> = emptyMap()
    /** OPPO 健康云端同步缓存：日期 -> 中文列名 -> 值（优先于 HC 自聚合、只补主表空字段）。 */
    private var cloudDays: Map<String, Map<String, String>> = emptyMap()
    /** 各指标已同步到的云端 modifiedTimestamp 游标（下次只拉比它更新的版本，实现真增量）。 */
    private var cloudCursors: Map<String, Long> = emptyMap()
    /** Health Connect 兜底开关：关闭后不再把 HC 聚合叠加到日表（云端/主表/本地体成分仍可用）。 */
    var hcFallbackEnabled by mutableStateOf(true)
        private set
    /** 串行化「合并 → 重建 dailyList」，避免云端同步与 HC 同步并发时互相覆盖内存状态。 */
    private val mergeLock = Any()

    val daily: List<Daily> get() = dailyList
    val body: List<Body> get() = bodyList
    val meta: JSONObject get() = metaJson
    val loaded: Boolean get() = dailyList.isNotEmpty()
    /** HC 自动累积的天数（用于设置页展示数据来源）。 */
    val hcDayCount: Int get() = hcDays.size
    /** 云端数据总天数（历史归档 + 今日热缓存）。 */
    val cloudDayCount: Int get() = cloudDays.size
    /** 云端历史已归档天数（昨天及更早，按月存文件）。 */
    val cloudArchivedDayCount: Int get() = cloudArchivedDays
    /** 今日热缓存里的天数（0 或 1）。 */
    val cloudHotDayCount: Int get() = cloudHotDays
    /** 云端数据覆盖到的最早日期（补齐历史的进度指标）。 */
    val cloudOldestDate: String? get() = cloudDays.keys.minOrNull()
    /** 已建立增量游标的指标数。 */
    val cloudCursorCount: Int get() = cloudCursors.size

    fun load(context: Context) {
        if (loaded) return
        runCatching {
            val text = context.assets.open("health_history.json").bufferedReader().use { it.readText() }
            val root = JSONObject(text)
            metaJson = root.optJSONObject("meta") ?: JSONObject()
            val tmpD = parseDailyArray(root)
            val tmpB = parseBodyArray(root)
            // 1) 电脑端 build_app_data.py 自动 adb push 到 files/import/ 的主表更新（免重装，幂等合并）
            val imported = readImportFile(context)
            baseDaily = if (imported == null) tmpD else mergeOppoRows(tmpD, imported.first)
            baseBody = if (imported == null) tmpB else mergeOppoBody(tmpB, imported.second)
            // 2) OPPO 健康云端数据（历史按月归档 + 今日热缓存）+ Health Connect 自聚合缓存
            val cloudState = readCloudState(context)
            cloudDays = cloudState.days
            cloudCursors = cloudState.cursors
            cloudArchivedDays = cloudState.archivedDays
            cloudHotDays = cloudState.hotDays
            hcDays = readHcCache(context)
            hcFallbackEnabled = LocalStore.hcFallbackEnabled(context)
            dailyList = rebuildDaily()
            bodyList = baseBody
            mergeLiveBody(context)
        }
    }

    private fun parseDailyArray(root: JSONObject): List<Daily> {
        val da = root.optJSONArray("daily") ?: return emptyList()
        val out = mutableListOf<Daily>()
        for (i in 0 until da.length()) {
            val o = da.getJSONObject(i)
            out.add(Daily(o.keys().asSequence().associateWith { k -> o.optString(k) }))
        }
        return out
    }

    private fun parseBodyArray(root: JSONObject): List<Body> {
        val ba = root.optJSONArray("body") ?: return emptyList()
        val out = mutableListOf<Body>()
        for (i in 0 until ba.length()) {
            val o = ba.getJSONObject(i)
            out.add(Body(o.keys().asSequence().associateWith { k -> o.optString(k) }))
        }
        return out
    }

    private fun importFile(context: Context) =
        java.io.File(context.getExternalFilesDir(null), "import/health_history.json")

    private fun readImportFile(context: Context): Pair<List<Daily>, List<Body>>? {
        val file = importFile(context)
        if (!file.exists()) return null
        return runCatching {
            val root = JSONObject(file.readText())
            parseDailyArray(root) to parseBodyArray(root)
        }.getOrNull()?.takeIf { it.first.isNotEmpty() }?.also {
            android.util.Log.d("MyHealthHistory", "import merged daily=${it.first.size} body=${it.second.size}")
        }
    }

    private fun mergeOppoRows(base: List<Daily>, extra: List<Daily>): List<Daily> {
        if (extra.isEmpty()) return base
        val byDate = LinkedHashMap<String, Daily>()
        base.forEach { byDate[it.date] = it }
        extra.forEach { byDate[it.date] = it }
        return byDate.values.sortedBy { it.date }
    }

    private fun mergeOppoBody(base: List<Body>, extra: List<Body>): List<Body> {
        if (extra.isEmpty()) return base
        val byTime = LinkedHashMap<String, Body>()
        base.forEach { byTime[it.time] = it }
        extra.forEach { byTime[it.time] = it }
        return byTime.values.sortedBy { it.time }
    }

    /** HC 聚合叠加到 OPPO 主表：主表没有的日期直接成行；已有日期只补空字段，不覆盖 OPPO 口径。 */
    private fun applyHcDays(oppoDaily: List<Daily>, hc: Map<String, Map<String, String>>): List<Daily> {
        if (hc.isEmpty()) return oppoDaily
        val byDate = LinkedHashMap<String, MutableMap<String, String>>()
        oppoDaily.forEach { byDate[it.date] = LinkedHashMap(it.map) }
        hc.forEach { (date, vals) ->
            val existing = byDate[date]
            if (existing == null) {
                byDate[date] = linkedMapOf<String, String>("日期" to date).apply { putAll(vals) }
            } else {
                vals.forEach { (k, v) -> if (existing[k].isNullOrBlank()) existing[k] = v }
            }
        }
        return byDate.values.map { Daily(it) }.sortedBy { it.date }
    }

    /**
     * 云端缓存叠加到 OPPO 主表：云端为主，云端有值的字段覆盖主表旧值；云端缺失的字段保留主表原值
     * （运动项目名、睡眠分期/评价类等云端没有的列）；云端新增日期直接成行。
     */
    private fun applyCloudDays(oppoDaily: List<Daily>, cloud: Map<String, Map<String, String>>): List<Daily> {
        if (cloud.isEmpty()) return oppoDaily
        val byDate = LinkedHashMap<String, MutableMap<String, String>>()
        oppoDaily.forEach { byDate[it.date] = LinkedHashMap(it.map) }
        cloud.forEach { (date, vals) ->
            val existing = byDate[date]
            if (existing == null) {
                byDate[date] = linkedMapOf<String, String>("日期" to date).apply { putAll(vals) }
            } else {
                vals.forEach { (k, v) -> if (v.isNotBlank()) existing[k] = v }
            }
        }
        return byDate.values.map { Daily(it) }.sortedBy { it.date }
    }

    /** 优先级：OPPO 云端同步缓存 > OPPO 主表基线 > Health Connect 自聚合缓存（HC 只补空，且可整体关闭）。 */
    private fun rebuildDaily(): List<Daily> {
        val base = applyCloudDays(baseDaily, cloudDays)
        return if (hcFallbackEnabled) applyHcDays(base, hcDays) else base
    }

    /** 切换 Health Connect 兜底开关并立即重建日表（Compose 状态随之刷新）。 */
    fun setHcFallback(context: Context, enabled: Boolean) {
        LocalStore.setHcFallbackEnabled(context, enabled)
        synchronized(mergeLock) {
            hcFallbackEnabled = enabled
            dailyList = rebuildDaily()
        }
    }

    data class CloudState(
        val days: Map<String, Map<String, String>>,
        val cursors: Map<String, Long>,
        val archivedDays: Int = 0,
        val hotDays: Int = 0,
    )

    /** 云端数据读取：历史归档（files/history/cloud/YYYY-MM.json）+ 今日热缓存（files/cache/cloud_today.json）。 */
    fun readCloudState(context: Context): CloudState {
        val stored = HistoryArchive.read(context)
        return CloudState(stored.days, stored.cursors, stored.archivedDays, stored.hotDays)
    }

    fun cloudCacheUpdatedAt(context: Context): Long = HistoryArchive.updatedAt(context)

    /** 云端同步过程中调用：按日期分流写入归档/热缓存并重建内存日表（Compose 状态随之刷新）。 */
    fun updateCloudState(context: Context, days: Map<String, Map<String, String>>, cursors: Map<String, Long>) {
        synchronized(mergeLock) {
            val stored = HistoryArchive.write(context, days, cursors)
            cloudDays = stored.days
            cloudCursors = stored.cursors
            cloudArchivedDays = stored.archivedDays
            cloudHotDays = stored.hotDays
            dailyList = rebuildDaily()
        }
    }

    private fun hcCacheFile(context: Context) = java.io.File(context.filesDir, "hc_history_cache.json")

    private fun readHcCache(context: Context): Map<String, Map<String, String>> {
        val file = hcCacheFile(context)
        if (!file.exists()) return emptyMap()
        return runCatching {
            val days = JSONObject(file.readText()).optJSONObject("hcDays") ?: return emptyMap()
            val out = LinkedHashMap<String, Map<String, String>>()
            days.keys().forEach { date ->
                val o = days.optJSONObject(date) ?: return@forEach
                out[date] = o.keys().asSequence().associateWith { k -> o.optString(k) }
            }
            out
        }.getOrDefault(emptyMap())
    }

    private fun writeHcCache(context: Context, days: Map<String, Map<String, String>>) {
        runCatching {
            val root = JSONObject()
            root.put("updatedAt", System.currentTimeMillis())
            val obj = JSONObject()
            days.toSortedMap().forEach { (date, vals) ->
                obj.put(date, JSONObject().apply { vals.forEach { (k, v) -> put(k, v) } })
            }
            root.put("hcDays", obj)
            hcCacheFile(context).writeText(root.toString())
        }
    }

    data class HcSyncResult(val days: Int, val added: Int)

    /**
     * 从 Health Connect 按日聚合最近 [days] 天，作为历史主表的补充：
     * 新日期直接追加（趋势图 / 个人基线 / 事实包自动向前滚动，不必等电脑采集与重装），
     * OPPO 主表已有的日期只补空字段，不覆盖 OPPO 口径。
     */
    suspend fun syncFromHealthConnect(
        context: Context,
        client: HealthConnectClient,
        granted: Set<String>,
        days: Int = 90,
    ): HcSyncResult {
        val zone = ZoneId.systemDefault()
        val end = Instant.now()
        val today = LocalDate.now(zone)
        val startDay = today.minusDays((days - 1).coerceAtLeast(0).toLong())
        val start = startDay.atStartOfDay(zone).toInstant()

        fun allowed(type: KClass<out Record>): Boolean =
            HealthPermission.getReadPermission(type) in granted

        val agg = LinkedHashMap<String, MutableMap<String, String>>()
        fun row(day: LocalDate): MutableMap<String, String> =
            agg.getOrPut(day.toString()) { linkedMapOf("日期" to day.toString()) }

        // 步数：OPPO 健康写入 HC 的 StepsRecord 是手机 + 手表未融合的双份原始记录（与 OPPO 首页融合值
        // 比例在 0.55~1.0 之间波动），无法可靠还原主表口径，因此不参与历史聚合，步数只由 OPPO 主表提供。

        // 睡眠：口径与今日页一致（浅睡 + 深睡 + REM + 未分期，排除清醒/离床），按醒来日归属；
        // 醒来时间取最后一段真正睡着的阶段结束（排除醒后躺床的 awake 段），与 OPPO 主表一致
        if (allowed(SleepSessionRecord::class)) {
            class SleepDay(
                var minutes: Double = 0.0,
                var start: Instant? = null,
                var end: Instant? = null,
                val stages: MutableMap<Int, Double> = mutableMapOf(),
            )
            val byDay = mutableMapOf<LocalDate, SleepDay>()
            HealthConnectRepository.readAll(
                client, SleepSessionRecord::class, start.minusSeconds(86400L), end,
            ).forEach { r ->
                val stages = mutableMapOf<Int, Double>()
                var lastAsleepEnd: Instant? = null
                r.stages.forEach { st ->
                    val m = Duration.between(st.startTime, st.endTime).toMinutes().toDouble()
                    if (m > 0) stages[st.stage] = (stages[st.stage] ?: 0.0) + m
                    if (st.stage != SleepSessionRecord.STAGE_TYPE_AWAKE &&
                        st.stage != SleepSessionRecord.STAGE_TYPE_OUT_OF_BED
                    ) {
                        val cur = lastAsleepEnd
                        if (cur == null || st.endTime > cur) lastAsleepEnd = st.endTime
                    }
                }
                val fromStages = listOf(
                    SleepSessionRecord.STAGE_TYPE_LIGHT,
                    SleepSessionRecord.STAGE_TYPE_DEEP,
                    SleepSessionRecord.STAGE_TYPE_REM,
                    SleepSessionRecord.STAGE_TYPE_SLEEPING,
                ).sumOf { stages[it] ?: 0.0 }
                val mins = if (stages.isNotEmpty()) fromStages
                else Duration.between(r.startTime, r.endTime).toMinutes().toDouble()
                if (mins <= 0) return@forEach
                val sleepEnd = lastAsleepEnd ?: r.endTime
                val d = LocalDate.ofInstant(sleepEnd, zone)
                if (d < startDay) return@forEach
                val s = byDay.getOrPut(d) { SleepDay() }
                s.minutes += mins
                stages.forEach { (k, v) -> s.stages[k] = (s.stages[k] ?: 0.0) + v }
                val st = s.start
                if (st == null || r.startTime < st) s.start = r.startTime
                val en = s.end
                if (en == null || sleepEnd > en) s.end = sleepEnd
            }
            val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
            byDay.forEach { (d, s) ->
                val total = round(s.minutes).toInt()
                val r = row(d)
                r["睡眠时长(分钟)"] = total.toString()
                r["睡眠时长"] = if (total >= 60) {
                    val h = total / 60
                    val m = total % 60
                    if (m > 0) "${h}小时${m}分钟" else "${h}小时"
                } else "${total}分钟"
                s.start?.let { r["入睡时间"] = it.atZone(zone).format(timeFmt) }
                s.end?.let { r["醒来时间"] = it.atZone(zone).format(timeFmt) }
                // 睡眠分期：按夜归属写入分钟数，供日报 / 基线 / 缺口判断复用（无分期记录时不写，不补 0）
                s.stages[SleepSessionRecord.STAGE_TYPE_DEEP]?.takeIf { it > 0 }?.let { r["深睡(分钟)"] = round(it).toInt().toString() }
                s.stages[SleepSessionRecord.STAGE_TYPE_REM]?.takeIf { it > 0 }?.let { r["REM(分钟)"] = round(it).toInt().toString() }
                s.stages[SleepSessionRecord.STAGE_TYPE_LIGHT]?.takeIf { it > 0 }?.let { r["浅睡(分钟)"] = round(it).toInt().toString() }
            }
        }

        // 静息心率（日平均）
        if (allowed(RestingHeartRateRecord::class)) {
            val byDay = mutableMapOf<LocalDate, MutableList<Double>>()
            HealthConnectRepository.readAll(client, RestingHeartRateRecord::class, start, end).forEach { r ->
                byDay.getOrPut(LocalDate.ofInstant(r.time, zone)) { mutableListOf() }.add(r.beatsPerMinute.toDouble())
            }
            byDay.forEach { (d, v) -> row(d)["静息心率(次/分)"] = fmtNum(v.average()) }
        }

        // 血氧日下限 / 上限
        if (allowed(OxygenSaturationRecord::class)) {
            val byDay = mutableMapOf<LocalDate, MutableList<Double>>()
            HealthConnectRepository.readAll(client, OxygenSaturationRecord::class, start, end).forEach { r ->
                byDay.getOrPut(LocalDate.ofInstant(r.time, zone)) { mutableListOf() }.add(r.percentage.value.toDouble())
            }
            byDay.forEach { (d, v) ->
                val r = row(d)
                r["血氧下限(%)"] = fmtNum(v.min())
                r["血氧上限(%)"] = fmtNum(v.max())
            }
        }

        // 运动：次数 / 时长 / 项目（HC 运动记录不含热量，运动消耗留空由主表提供）
        if (allowed(ExerciseSessionRecord::class)) {
            class ExDay(var count: Int = 0, var minutes: Double = 0.0, val titles: LinkedHashSet<String> = LinkedHashSet())
            val byDay = mutableMapOf<LocalDate, ExDay>()
            HealthConnectRepository.readAll(client, ExerciseSessionRecord::class, start, end).forEach { r ->
                val d = LocalDate.ofInstant(r.startTime, zone)
                val e = byDay.getOrPut(d) { ExDay() }
                e.count++
                e.minutes += Duration.between(r.startTime, r.endTime).toMinutes().toDouble()
                r.title?.takeIf { it.isNotBlank() }?.let { e.titles.add(it) }
            }
            byDay.forEach { (d, e) ->
                val r = row(d)
                r["运动次数"] = e.count.toString()
                r["运动时长(分钟)"] = round(e.minutes).toInt().toString()
                if (e.titles.isNotEmpty()) r["运动项目"] = e.titles.joinToString("、")
            }
        }

        val newDays = agg.mapValues { (_, v) -> v.toMap() }
        val merged: Map<String, Map<String, String>> = run {
            val all = (hcDays + newDays).toSortedMap()
            val kept = if (all.size <= 400) all else LinkedHashMap<String, Map<String, String>>().apply {
                all.entries.toList().takeLast(400).forEach { put(it.key, it.value) }
            }
            // 清理旧版本缓存里可能写入的步数（口径不可靠，见上方说明）
            kept.mapValues { (_, v) -> v.filterKeys { it != "步数" } }
        }
        return synchronized(mergeLock) {
            hcDays = merged
            writeHcCache(context, merged)
            val before = dailyList.size
            val next = rebuildDaily()
            dailyList = next
            HcSyncResult(days = newDays.size, added = next.size - before)
        }
    }

    /** 导出 JSONL 字段 → 资产中文列名（与 merge_body_composition.py 的 FIELD_MAP 一致）。 */
    private val bodyFieldMap = mapOf(
        "体重(kg)" to "weightKg",
        "身体得分" to "bodyScore",
        "BMI" to "bmi",
        "体脂率(%)" to "bodyFatPct",
        "体水分量(kg)" to "bodyWaterKg",
        "脂肪量(kg)" to "fatMassKg",
        "骨盐量(kg)" to "boneMassKg",
        "蛋白质量(kg)" to "proteinMassKg",
        "肌肉量(kg)" to "muscleMassKg",
        "肌肉率(%)" to "musclePct",
        "身体水分(%)" to "bodyWaterPct",
        "蛋白质率(%)" to "proteinPct",
        "骨盐率(%)" to "boneMassPct",
        "骨骼肌量(kg)" to "skeletalMuscleKg",
        "内脏脂肪等级" to "visceralFat",
        "基础代谢率(kcal)" to "bmrKcal",
        "身体年龄(岁)" to "metabolicAge",
        "去脂体重(kg)" to "fatFreeMassKg",
        "即时心率(次/分)" to "heartRateBpm",
    )

    /**
     * 把米家同步落盘的 body_composition.jsonl 合并进内存体成分列表：
     * 同一分钟测量覆盖资产快照，更新的测量追加，让「体成分」页跟着今日页刷新。
     */
    fun mergeLiveBody(context: Context) {
        val file = java.io.File(context.getExternalFilesDir(null), "exports/mi_scale/body_composition.jsonl")
        if (!file.exists()) return
        val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        val zone = java.time.ZoneId.systemDefault()
        val live = runCatching {
            file.readLines().mapNotNull { line ->
                if (line.isBlank()) return@mapNotNull null
                val o = JSONObject(line)
                val ts = o.optLong("timestampMs", 0L)
                if (ts <= 0L) return@mapNotNull null
                val map = linkedMapOf<String, String>()
                map["测量时间"] = java.time.Instant.ofEpochMilli(ts).atZone(zone).format(fmt)
                val devName = o.optString("deviceName").takeIf { it.isNotBlank() && it != "null" }
                val devModel = o.optString("device").takeIf { it.isNotBlank() && it != "null" }
                map["设备"] = devName ?: devModel ?: "米家秤"
                bodyFieldMap.forEach { (col, key) ->
                    val v = o.opt(key)
                    if (v != null && v != JSONObject.NULL) {
                        val d = v.toString().toDoubleOrNull()
                        if (d != null && d != 0.0) map[col] = fmtNum(d)
                    }
                }
                Body(map)
            }
        }.getOrNull() ?: return
        if (live.isEmpty()) return
        bodyList = (bodyList.associateBy { it.time } + live.associateBy { it.time }).values.sortedBy { it.time }
    }

    private fun fmtNum(v: Double): String {
        val r = round(v * 10) / 10
        return if (r % 1.0 == 0.0) r.toLong().toString() else r.toString()
    }

    fun latestDaily(): Daily? = dailyList.lastOrNull()
    fun latestBody(): Body? = bodyList.lastOrNull()
    fun latestWeightKg(): Double? = bodySeries("体重(kg)", 1).lastOrNull()?.value

    fun dailySeries(key: String, days: Int = 30): List<Point> =
        dailyList.takeLast(days).mapNotNull { d -> d.num(key)?.let { Point(d.date, it) } }

    /** 按日对齐的序列，缺失日为 null（用于折线图如实断开，而不是跨缺失日连线）。 */
    fun dailySeriesSlots(key: String, days: Int = 30): List<Point?> =
        dailyList.takeLast(days).map { d -> d.num(key)?.let { Point(d.date, it) } }

    /** 体成分最近 n 条（按时间升序），同日多次取最后一条。 */
    fun bodySeries(key: String, limit: Int = 60): List<Point> {
        val byDay = linkedMapOf<String, Point>()
        bodyList.forEach { b ->
            b.num(key)?.let { byDay[b.date] = Point(b.date, it, b.time) }
        }
        return byDay.values.toList().takeLast(limit)
    }

    fun avg(series: List<Point>): Double? =
        if (series.isEmpty()) null else round(series.map { it.value }.average() * 10) / 10

    fun avgLast(key: String, days: Int): Double? = avg(dailySeries(key, days))

    fun sumLast(key: String, days: Int): Double? {
        val s = dailySeries(key, days)
        return if (s.isEmpty()) null else round(s.sumOf { it.value } * 10) / 10
    }

    fun deviation(key: String, baselineDays: Int = 30): Pair<Double, Double>? {
        val s = dailySeries(key, baselineDays)
        if (s.size < 5) return null
        val base = avg(s.dropLast(1)) ?: return null
        val cur = s.last().value
        if (base == 0.0) return null
        return cur to round((cur - base) / base * 1000) / 10
    }

    // ---------- 恢复分（本地透明评分：按个人 30 天基线相对偏离打分） ----------

    data class RecoveryPart(
        val key: String,
        val label: String,
        val valueText: String,
        val baselineText: String,
        val score: Int?,
        val weight: Int,
        val note: String,
    )

    data class RecoveryScore(
        val score: Int?,
        val level: String,
        /** good / fair / low / none */
        val tone: String,
        val reason: String,
        val parts: List<RecoveryPart>,
    )

    private data class BaseStats(val mean: Double, val sd: Double, val days: Int)

    /** 取 date 之前（不含当天）最近 window 天的有效值，计算均值与总体标准差；有效天数不足 5 天返回 null。 */
    private fun baselineBefore(date: String, key: String, window: Int = 30): BaseStats? {
        val vals = dailyList.asSequence()
            .filter { it.date < date }
            .mapNotNull { it.num(key) }
            .toList()
            .takeLast(window)
        if (vals.size < 5) return null
        val mean = vals.average()
        val variance = vals.sumOf { (it - mean) * (it - mean) } / vals.size
        return BaseStats(mean, kotlin.math.sqrt(variance), vals.size)
    }

    private fun clampScore(v: Double): Double = v.coerceIn(0.0, 100.0)

    private fun signedText(v: Double, digits: Int): String = (if (v >= 0) "+" else "") + fmt(v, digits)

    /**
     * 恢复分（0–100）：HRV 35% / 静息心率 25% / 睡眠时长 30% / 腕温偏差 10%。
     * 每项先换算成 0–100 的相对基线分，缺失项剔除后其余项权重按比例重分配。
     * 本地透明模型，不是医疗评估或经临床验证的算法，仅用于个人趋势参考，不构成医疗诊断。
     */
    fun recoveryScore(date: String = LocalDate.now().toString()): RecoveryScore {
        val row = dailyList.lastOrNull { it.date == date }
        val hrvVal = row?.num("睡眠HRV均值(ms)")
        val rhrVal = row?.num("静息心率(次/分)")
        val sleepVal = row?.num("睡眠时长(分钟)")
        val wristVal = row?.num("手腕温度(℃)")

        val hrvBase = baselineBefore(date, "睡眠HRV均值(ms)")
        val rhrBase = baselineBefore(date, "静息心率(次/分)")

        val hrvPart = run {
            val raw = if (hrvVal != null && hrvBase != null)
                clampScore(50.0 + 25.0 * (hrvVal - hrvBase.mean) / maxOf(hrvBase.sd, 3.0)) else null
            val note = when {
                raw == null -> "基线或当日值不足"
                hrvBase != null && hrvVal != null && hrvVal >= hrvBase.mean + 3 -> "高于基线"
                hrvBase != null && hrvVal != null && hrvVal <= hrvBase.mean - 3 -> "低于基线"
                else -> "接近基线"
            }
            RecoveryPart(
                key = "hrv",
                label = "HRV",
                valueText = hrvVal?.let { "${fmt(it, 0)} ms" } ?: "—",
                baselineText = hrvBase?.let { "30 天基线 ${fmt(it.mean, 1)} ms" } ?: "基线数据不足",
                score = raw?.let { round(it).toInt() },
                weight = 35,
                note = note,
            )
        }

        val rhrPart = run {
            val raw = if (rhrVal != null && rhrBase != null)
                clampScore(50.0 - 25.0 * (rhrVal - rhrBase.mean) / maxOf(rhrBase.sd, 2.0)) else null
            val note = when {
                raw == null -> "基线或当日值不足"
                rhrBase != null && rhrVal != null && rhrVal >= rhrBase.mean + 3 -> "高于基线"
                rhrBase != null && rhrVal != null && rhrVal <= rhrBase.mean - 3 -> "低于基线"
                else -> "平稳"
            }
            RecoveryPart(
                key = "rhr",
                label = "静息心率",
                valueText = rhrVal?.let { "${fmt(it, 0)} bpm" } ?: "—",
                baselineText = rhrBase?.let { "30 天基线 ${fmt(it.mean, 1)} bpm" } ?: "基线数据不足",
                score = raw?.let { round(it).toInt() },
                weight = 25,
                note = note,
            )
        }

        val sleepPart = run {
            val target = 450.0
            val raw = sleepVal?.let { clampScore(100.0 * it / target) }
            val note = when {
                raw == null -> "当日值未同步"
                raw >= 100.0 -> "达到目标"
                raw >= 85.0 -> "接近目标"
                raw >= 70.0 -> "略短于目标"
                else -> "明显短于目标"
            }
            RecoveryPart(
                key = "sleep",
                label = "睡眠",
                valueText = durationText(sleepVal),
                baselineText = "目标 7.5 小时",
                score = raw?.let { round(it).toInt() },
                weight = 30,
                note = note,
            )
        }

        val wristPart = run {
            val raw = wristVal?.let { w ->
                val a = kotlin.math.abs(w)
                if (a <= 0.3) 100.0 else clampScore(100.0 - (a - 0.3) / 0.1 * 10.0)
            }
            val note = when {
                raw == null -> "当日值未同步"
                wristVal != null && wristVal > 0.3 -> "高于基线"
                wristVal != null && wristVal < -0.3 -> "低于基线"
                else -> "基线范围内"
            }
            RecoveryPart(
                key = "wrist",
                label = "腕温",
                valueText = wristVal?.let { "${signedText(it, 2)}℃" } ?: "—",
                baselineText = "正常范围 ±0.3℃",
                score = raw?.let { round(it).toInt() },
                weight = 10,
                note = note,
            )
        }

        val parts = listOf(hrvPart, rhrPart, sleepPart, wristPart)
        val present = parts.filter { it.score != null }
        val totalW = present.sumOf { it.weight.toDouble() }
        val score = if (totalW <= 0.0) null
        else round(present.sumOf { it.weight * it.score!! / totalW }).toInt()
        val level = when {
            score == null -> "未记录"
            score >= 85 -> "充沛"
            score >= 70 -> "良好"
            score >= 55 -> "一般"
            else -> "偏低"
        }
        val tone = when {
            score == null -> "none"
            score >= 70 -> "good"
            score >= 55 -> "fair"
            else -> "low"
        }
        val lowest = present.minByOrNull { it.score ?: 100 }
        val reason = when {
            score == null -> "恢复指标尚未同步"
            lowest == null || (lowest.score ?: 100) >= 85 -> "各项恢复指标接近或优于个人基线"
            lowest.key == "hrv" -> "HRV 低于平时水平"
            lowest.key == "rhr" -> "静息心率高于基线"
            lowest.key == "sleep" -> "睡眠时长偏短"
            else -> "腕温偏离基线"
        }
        return RecoveryScore(score, level, tone, reason, parts)
    }

    /** 近 N 天恢复分序列（缺失日为 null），用于卡片右侧小趋势线。 */
    fun recoverySeries(days: Int = 7): List<Point?> =
        dailyList.takeLast(days).map { d ->
            recoveryScore(d.date).score?.let { Point(d.date, it.toDouble()) }
        }

    fun fmt(value: Double?, digits: Int = 1): String =
        if (value == null) "—" else {
            val p = java.lang.Math.pow(10.0, digits.toDouble())
            val v = round(value * p) / p
            if (digits == 0) v.toLong().toString() else v.toString()
        }

    /** 去掉无意义的小数尾巴：2.0 → 2，1.5 → 1.5。 */
    fun trimNum(value: Double, digits: Int = 1): String {
        val p = java.lang.Math.pow(10.0, digits.toDouble())
        val v = round(value * p) / p
        return if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()
    }

    /**
     * 时长统一口径：不足 60 分钟按分钟显示（45 分）；满 60 分钟换算成十进制小时（90 分 → 1.5 小时）。
     * 返回「数值 to 单位」，供卡片类数值/单位分离的组件使用。
     */
    fun durationParts(minutes: Double?): Pair<String, String> {
        if (minutes == null) return "—" to ""
        return if (round(minutes) >= 60.0) trimNum(minutes / 60.0) to "小时"
        else round(minutes).toLong().toString() to "分"
    }

    /** 时长文本：45 分 / 1.5 小时 / 2 小时。 */
    fun durationText(minutes: Double?): String {
        val (v, u) = durationParts(minutes)
        return if (u.isBlank()) v else "$v $u"
    }

    // ---------- 每日活动目标（来自 OPPO 云端 steps_stat 全天汇总行的目标字段） ----------

    data class GoalSpec(val valueKey: String, val goalKey: String, val label: String, val unit: String)

    /** 手表端设置的 4 个每日目标维度：步数 / 活动消耗 / 锻炼时长 / 活动次数。 */
    val GOAL_SPECS: List<GoalSpec> = listOf(
        GoalSpec("步数", "步数目标", "步数", "步"),
        GoalSpec("活动消耗(千卡)", "消耗目标(千卡)", "活动消耗", "kcal"),
        GoalSpec("锻炼时长(分钟)", "锻炼目标(分钟)", "锻炼时长", "分钟"),
        GoalSpec("活动次数", "活动次数目标", "活动次数", "次"),
    )

    data class GoalProgress(
        val spec: GoalSpec,
        val value: Double?,
        val goal: Double?,
        val hitDays: Int,
        val trackedDays: Int,
    ) {
        val hasGoal: Boolean get() = goal != null && goal > 0.0
        val reached: Boolean get() = hasGoal && value != null && value >= goal!!
        val percent: Int?
            get() {
                val g = goal ?: return null
                val v = value ?: return null
                if (g <= 0.0) return null
                return round(v / g * 100).toInt()
            }
        val ratio: Float
            get() {
                val g = goal ?: return 0f
                val v = value ?: return 0f
                if (g <= 0.0) return 0f
                return (v / g).toFloat().coerceIn(0f, 1f)
            }
    }

    /**
     * 当日目标进度：
     *  - 今日实际值取 [today] 所在行（缺行/缺值 = null，不拿昨天充今天）；
     *  - 今日目标优先取今日行；新一天云端当天汇总行尚未生成（或只有 HC 兜底行不带目标列）时，
     *    回退到 [today] 之前最近一条带该目标字段的日行，保证跨零点时目标卡不消失；
     *  - 近 [window] 天达标天数按自然日历窗口 [today-window+1, today] 计算，每天用当天生效的目标判定
     *    （不拿今天的目标倒推历史）；今日值缺失不计入分母。
     */
    fun goalProgress(today: String = LocalDate.now().toString(), window: Int = 7): List<GoalProgress> {
        val todayRow = dailyList.lastOrNull { it.date == today }
        val start = runCatching { LocalDate.parse(today).minusDays((window - 1).toLong()).toString() }.getOrNull()
        val rows = dailyList.filter { it.date <= today && (start == null || it.date >= start) }
        return GOAL_SPECS.map { spec ->
            var hit = 0
            var tracked = 0
            rows.forEach { r ->
                val g = r.num(spec.goalKey)
                val v = r.num(spec.valueKey)
                if (g != null && g > 0.0 && v != null) {
                    tracked++
                    if (v >= g) hit++
                }
            }
            val todayGoal = todayRow?.num(spec.goalKey)?.takeIf { it > 0.0 }
                ?: dailyList.asReversed()
                    .firstOrNull { it.date <= today && (it.num(spec.goalKey) ?: 0.0) > 0.0 }
                    ?.num(spec.goalKey)
            GoalProgress(spec, todayRow?.num(spec.valueKey), todayGoal, hit, tracked)
        }
    }

    /** 计算指定天数窗口内，有记录的天数 / 总天数（用于展示数据完整度，空白不等于 0）。 */
    fun coverage(key: String, days: Int = 30): Pair<Int, Int> {
        val win = dailyList.takeLast(days)
        return win.count { it.has(key) } to win.size
    }

    /** 个人基线报告：最近 30 天各核心指标的均值、波动与有效天数。 */
    data class BaselineItem(
        val key: String,
        val label: String,
        val mean: Double?,
        val min: Double?,
        val max: Double?,
        val covered: Int,
        val total: Int,
        val unit: String,
    )

    fun baselineItems(days: Int = 30): List<BaselineItem> = listOf(
        "步数" to "步数",
        "睡眠时长(分钟)" to "睡眠时长",
        "静息心率(次/分)" to "静息心率",
        "血氧下限(%)" to "血氧下限",
        "睡眠HRV均值(ms)" to "睡眠 HRV",
        "手腕温度(℃)" to "手腕温度偏差",
        "运动时长(分钟)" to "运动时长",
        "活动消耗(千卡)" to "活动消耗",
        "手机使用时长(分钟)" to "手机使用时长",
    ).map { (key, label) ->
        val s = dailySeries(key, days)
        val isDuration = key == "睡眠时长(分钟)" || key == "运动时长(分钟)" || key == "手机使用时长(分钟)"
        val meanRaw = avg(s)
        val useHours = isDuration && meanRaw != null && meanRaw >= 60.0
        val div = if (useHours) 60.0 else 1.0
        BaselineItem(
            key = key,
            label = label,
            mean = meanRaw?.div(div),
            min = s.minByOrNull { it.value }?.value?.div(div),
            max = s.maxByOrNull { it.value }?.value?.div(div),
            covered = s.size,
            total = dailyList.takeLast(days).size,
            unit = when {
                isDuration -> if (useHours) "小时" else "分钟"
                label.contains("心率") -> "bpm"
                label.contains("HRV") -> "ms"
                label.contains("温度") -> "℃"
                label.contains("血氧") || label.contains("百分") -> "%"
                else -> ""
            },
        )
    }

    /** 卡片化日报 / 周报：纯本地、按循证口径生成。 */
    data class ReportCard(
        val title: String,
        val period: String,
        val headline: String,
        val bullets: List<String>,
        val gaps: List<String>,
    )

    fun report(days: Int): ReportCard {
        val win = dailyList.takeLast(days)
        val label = if (days <= 1) "今日" else "近 $days 天"
        val steps = avgLast("步数", days)
        val sleepMin = avgLast("睡眠时长(分钟)", days)
        val rhr = avgLast("静息心率(次/分)", days)
        val spo2 = avgLast("血氧下限(%)", days)
        val hrv = avgLast("睡眠HRV均值(ms)", days)
        val temp = avgLast("手腕温度(℃)", days)
        val workout = sumLast("运动时长(分钟)", days)
        val deepAvg = avgLast("深睡(分钟)", days)
        val lightAvg = avgLast("浅睡(分钟)", days)
        val remAvg = avgLast("REM(分钟)", days)
        val latest = win.lastOrNull()

        val bullets = mutableListOf<String>()
        steps?.let { bullets.add("步数日均 ${fmt(it, 0)} 步（30 天基线 ${fmt(avgLast("步数", 30), 0)} 步）") }
        sleepMin?.let { bullets.add("睡眠日均 ${fmt(it / 60.0, 1)} 小时${latest?.str("入睡时间")?.takeIf { x -> x.isNotBlank() }?.let { "，最近入睡 $it" } ?: ""}") }
        if (deepAvg != null || remAvg != null) {
            bullets.add(
                listOfNotNull(
                    deepAvg?.let { "深睡 ${durationText(it)}" },
                    lightAvg?.let { "浅睡 ${durationText(it)}" },
                    remAvg?.let { "REM ${durationText(it)}" },
                ).joinToString(" · ", prefix = "睡眠分期日均："),
            )
        }
        rhr?.let { bullets.add("静息心率日均 ${fmt(it, 1)} bpm（30 天基线 ${fmt(avgLast("静息心率(次/分)", 30), 1)}）") }
        spo2?.let { bullets.add("血氧下限日均 ${fmt(it, 1)}%") }
        hrv?.let { bullets.add("睡眠 HRV 均值 ${fmt(it, 1)} ms（仅作个人趋势）") }
        temp?.let { bullets.add("腕温偏差均值 ${fmt(it, 2)} ℃（非临床体温）") }
        workout?.let { bullets.add("运动时长累计 ${durationText(it)}") }
        latestBody()?.let { b ->
            bullets.add("最近体成分（${b.date}）：体重 ${fmt(b.num("体重(kg)"))} kg · 体脂 ${fmt(b.num("体脂率(%)"))}% · 肌肉 ${fmt(b.num("肌肉量(kg)"))} kg")
        }
        if (bullets.isEmpty()) bullets.add("当前窗口没有足够记录，不做推断")

        val gaps = mutableListOf<String>()
        if (hrv == null) gaps.add("HRV（Health Connect 未回补）")
        if (deepAvg == null && remAvg == null) gaps.add("睡眠分期逐夜分钟数（本窗口无分期数据）")
        gaps.add("饮食摄入与腰围实测（需手动记录）")
        return ReportCard(
            title = "${label}健康摘要",
            period = if (win.isEmpty()) "无数据" else "${win.first().date} ~ ${win.last().date} · ${win.size} 天有记录",
            headline = buildHeadline(steps, sleepMin, rhr),
            bullets = bullets,
            gaps = gaps,
        )
    }

    fun buildHeadline(steps: Double?, sleepMin: Double?, rhr: Double?): String {
        val parts = mutableListOf<String>()
        steps?.let { s ->
            val base = avgLast("步数", 30)
            parts.add(if (base != null && s > base * 1.1) "活动量高于个人基线" else if (base != null && s < base * 0.9) "活动量低于个人基线" else "活动量接近个人基线")
        }
        sleepMin?.let { m ->
            parts.add(if (m >= 420) "睡眠时长充足" else if (m >= 360) "睡眠略偏短" else "睡眠明显不足")
        }
        rhr?.let { r ->
            val base = avgLast("静息心率(次/分)", 30)
            parts.add(if (base != null && r > base + 3) "静息心率略高于基线" else "静息心率平稳")
        }
        return if (parts.isEmpty()) "数据不足，暂不解读" else parts.joinToString(" · ")
    }
}
