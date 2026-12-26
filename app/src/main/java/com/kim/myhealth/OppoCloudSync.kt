package com.kim.myhealth

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.pow
import kotlin.math.round

/**
 * OPPO 健康云端 → 本地历史日行的「游标增量」同步。
 *
 * 机制：
 *  - 每个版本化指标持久化一个 modifiedTimestamp 游标（[HealthHistory.CloudState.cursors]）；
 *    云端版本接口的 modifiedTimestamp 是严格大于下界，因此每次只拉「上次之后被修改过」的版本，
 *    历史稳定数据不再重复请求；OPPO 若修订旧记录（modifiedTimestamp 变新）也会被重新拉到。
 *  - 首次（游标为 0）从 0 开始自动补齐该指标的全部历史（实测步数到 2025-01、睡眠/呼吸率到 2025-02）；
 *    补齐完成后日常同步只拉当天/最近被修改的数据（通常几秒）。
 *  - 每完成一个指标就落盘一次（缓存 + 游标），中断后下次从游标继续，不会从头重来。
 *  - 手机使用接口服务端固定返回近 30 天（忽略 date 参数），每次只请求 2 次，不做游标。
 *  - 睡眠 HRV 明细（30 分钟采样）只作 baseHrv 缺失时的兜底，历史补齐时只拉最近 3 天，避免近千次请求。
 *
 * 合并规则：只写云端自己的字段；最终日表优先级 OPPO 云端 > OPPO 主表基线 > Health Connect 自聚合（只补空）。
 * 存储：历史日期（< 今天）按月归档到 files/history/cloud/YYYY-MM.json，当天数据放热缓存
 * files/cache/cloud_today.json（见 [HistoryArchive]）。
 */
object OppoCloudSync {
    private const val TAG = "MyHealthOppo"
    private val BEIJING: ZoneId = ZoneId.of("Asia/Shanghai")
    private const val MAX_KEEP_DAYS = 2000
    private const val PARALLELISM = 4

    /** 版本化指标（顺序即进度展示顺序）。 */
    val VERSIONED_METRICS = listOf(
        "sleep", "steps_stat", "sleep_stat", "sleep_index", "sleep_hr_stat",
        "heart_rate_stat", "blood_oxygen_stat", "physical_mental_stat",
        "wrist_temperature", "breath_rate", "snore_stat", "sport_stat",
        "physical_mental_detail",
    )

    private val LABELS = mapOf(
        "sleep" to "睡眠", "steps_stat" to "步数与活动", "sleep_stat" to "睡眠评分",
        "sleep_index" to "睡眠心率血氧", "sleep_hr_stat" to "睡眠心率",
        "heart_rate_stat" to "心率", "blood_oxygen_stat" to "血氧",
        "physical_mental_stat" to "HRV 与身心状态", "wrist_temperature" to "手腕温度",
        "breath_rate" to "睡眠呼吸率", "snore_stat" to "呼吸暂停评估",
        "sport_stat" to "运动记录", "physical_mental_detail" to "睡眠 HRV 明细",
        "app_usage" to "手机使用",
    )

    data class SyncResult(
        val metrics: Int,
        val failed: List<String>,
        val totalDays: Int,
        val oldestDate: String?,
        val fetched: Int,
        val updatedDays: Int,
        val backfilled: Boolean,
    )

    fun lastSyncAt(context: Context): Long = HealthHistory.cloudCacheUpdatedAt(context)

    fun sync(
        context: Context,
        cred: OppoCloudClient.Credential,
        onProgress: (String) -> Unit = {},
    ): SyncResult {
        val state = HealthHistory.readCloudState(context)
        val merged = LinkedHashMap<String, MutableMap<String, String>>()
        state.days.forEach { (d, m) -> merged[d] = LinkedHashMap(m) }
        val cursors = state.cursors.toMutableMap()
        val failed: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val sleepWindows = ConcurrentHashMap<String, Pair<Long, Long>>()
        val lock = Any()
        val okCount = AtomicInteger(0)
        val fetchedCount = AtomicInteger(0)
        val updatedDates: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
        val total = VERSIONED_METRICS.size + 1
        val done = AtomicInteger(0)
        val now = System.currentTimeMillis()

        fun persistLocked() {
            val dates = merged.keys.sorted().takeLast(MAX_KEEP_DAYS)
            val snap = LinkedHashMap<String, Map<String, String>>(dates.size)
            dates.forEach { d -> snap[d] = LinkedHashMap(merged[d]!!) }
            HealthHistory.updateCloudState(context, snap, LinkedHashMap(cursors))
        }

        fun report(label: String) {
            onProgress("同步 ${done.get()}/$total · $label")
        }

        fun sleepDayOf(ts: Long): String? =
            sleepWindows.entries.firstOrNull { (_, w) -> ts in w.first..w.second }?.key

        /**
         * 单个指标：按游标拉取 → 映射到本地日行 → 合并 + 推进游标 + 落盘。
         * [apply] 只写入本指标负责的字段；物理明细（physical_mental_detail）只补空字段。
         */
        fun runMetric(
            name: String,
            fetch: (Long) -> OppoCloudClient.Fetched,
            apply: (List<JSONObject>, (String) -> MutableMap<String, String>) -> Unit,
        ) {
            val local = LinkedHashMap<String, MutableMap<String, String>>()
            fun day(d: String): MutableMap<String, String> =
                local.getOrPut(d) { linkedMapOf("日期" to d) }.also { it["日期"] = d }

            val since = synchronized(lock) { cursors[name] ?: 0L }
            val res = fetch(since)
            apply(res.items) { d -> day(d) }

            synchronized(lock) {
                if (local.isNotEmpty()) {
                    local.forEach { (d, m) ->
                        val target = merged.getOrPut(d) { linkedMapOf("日期" to d) }
                        if (name == "physical_mental_detail") {
                            // 兜底指标：不覆盖 baseHrv 等已有值
                            m.forEach { (k, v) -> if (target[k].isNullOrBlank()) target[k] = v }
                        } else {
                            target.putAll(m)
                        }
                        updatedDates.add(d)
                    }
                }
                if (res.cursor != null && res.cursor > 0) {
                    val old = cursors[name] ?: 0L
                    if (res.cursor > old) cursors[name] = res.cursor
                    fetchedCount.addAndGet(res.items.size)
                }
                okCount.incrementAndGet()
                done.incrementAndGet()
                persistLocked()
            }
            report(LABELS[name] ?: name)
        }

        fun markFailed(name: String, e: Throwable) {
            failed.add(name)
            done.incrementAndGet()
            Log.w(TAG, "$name failed: ${e.javaClass.simpleName}: ${e.message}")
        }

        val runners: Map<String, () -> Unit> = mapOf(
            // ---------- 睡眠（时长 / 入睡 / 醒来），同时建立睡眠窗口供呼吸率与 HRV 明细归属日期 ----------
            "sleep" to {
                runMetric("sleep", { s -> OppoCloudClient.fetchSleep(cred, s) }) { items, day ->
                    items.forEach { o ->
                        val d = OppoCloudClient.payloadDate(o) ?: return@forEach
                        val m = day(d)
                        o.num("totalSleepTime")?.let { total ->
                            if (total > 0) {
                                val mins = round(total).toInt()
                                m["睡眠时长(分钟)"] = mins.toString()
                                m["睡眠时长"] = sleepText(mins)
                            }
                        }
                        val inTs = o.num("sleepInTime")
                        val outTs = o.num("sleepOutTime")
                        inTs?.let { ts -> OppoCloudClient.formatClock(ts)?.let { m["入睡时间"] = it } }
                        outTs?.let { ts -> OppoCloudClient.formatClock(ts)?.let { m["醒来时间"] = it } }
                        if (inTs != null && outTs != null && outTs > inTs) {
                            val old = sleepWindows[d]
                            sleepWindows[d] = if (old == null) inTs.toLong() to outTs.toLong()
                            else minOf(old.first, inTs.toLong()) to maxOf(old.second, outTs.toLong())
                        }
                    }
                }
            },
            // ---------- 步数 / 目标 / 活动消耗 / 活动次数（sportMode = -2 为全天汇总行） ----------
            "steps_stat" to {
                runMetric("steps_stat", { s -> OppoCloudClient.fetchStepsStat(cred, s) }) { items, day ->
                    items.forEach { o ->
                        if (o.optInt("sportMode", 0) != -2) return@forEach
                        val d = OppoCloudClient.payloadDate(o) ?: return@forEach
                        val m = day(d)
                        o.num("totalSteps")?.let { if (it > 0) m["步数"] = fmt(it) }
                        o.num("currentDayStepsGoal")?.let { if (it > 0) m["步数目标"] = fmt(it) }
                        o.num("totalWorkoutMinutes")?.let { if (it >= 0) m["锻炼时长(分钟)"] = fmt(it) }
                        o.num("exerciseGoal")?.let { if (it > 0) m["锻炼目标(分钟)"] = fmt(it) }
                        o.num("totalCalories")?.let { if (it > 0) m["活动消耗(千卡)"] = kcal(it) }
                        o.num("currentDayCaloriesGoal")?.let { if (it > 0) m["消耗目标(千卡)"] = kcal(it) }
                        o.num("totalMoveAboutTimes")?.let { if (it > 0) m["活动次数"] = fmt(it) }
                        o.num("activitiesGoal")?.let { if (it > 0) m["活动次数目标"] = fmt(it) }
                    }
                }
            },
            // ---------- 睡眠质量评分 ----------
            "sleep_stat" to {
                runMetric("sleep_stat", { s -> OppoCloudClient.fetchSleepStat(cred, s) }) { items, day ->
                    items.forEach { o ->
                        val d = OppoCloudClient.payloadDate(o) ?: return@forEach
                        o.num("sleepScore")?.let { if (it > 0) day(d)["睡眠质量评分"] = fmt(it) }
                    }
                }
            },
            // ---------- 睡眠基准心率 / 平均睡眠血氧 / 睡眠心率范围 ----------
            "sleep_index" to {
                runMetric("sleep_index", { s -> OppoCloudClient.fetchSleepIndex(cred, s) }) { items, day ->
                    items.forEach { o ->
                        val d = OppoCloudClient.payloadDate(o) ?: return@forEach
                        val m = day(d)
                        o.num("avgSleepSpo2")?.let { if (it > 0) m["平均睡眠血氧(%)"] = fmt(it) }
                        o.num("basalSleepHeartRate")?.let { if (it > 0) m["睡眠基准心率(次/分)"] = fmt(it) }
                        val lo = o.num("sleepHeartRateRangeLow")
                        val hi = o.num("sleepHeartRateRangeHigh")
                        if (lo != null && hi != null && hi > 0) m["睡眠心率范围(次/分)"] = "${fmt(lo)}-${fmt(hi)}次/分"
                    }
                }
            },
            "sleep_hr_stat" to {
                runMetric("sleep_hr_stat", { s -> OppoCloudClient.fetchSleepHrStat(cred, s) }) { items, day ->
                    items.forEach { o ->
                        val d = OppoCloudClient.payloadDate(o) ?: return@forEach
                        val lo = o.num("minHeartRate")
                        val hi = o.num("maxHeartRate")
                        if (lo != null && hi != null && hi > 0) {
                            day(d)["睡眠心率范围(次/分)"] = "${fmt(lo)}-${fmt(hi)}次/分"
                        }
                    }
                }
            },
            // ---------- 全天心率 / 静息心率 ----------
            "heart_rate_stat" to {
                runMetric("heart_rate_stat", { s -> OppoCloudClient.fetchHeartRateStat(cred, s) }) { items, day ->
                    items.forEach { o ->
                        val d = OppoCloudClient.payloadDate(o) ?: return@forEach
                        val m = day(d)
                        o.num("minHeartRate")?.let { if (it > 0) m["全天心率下限(次/分)"] = fmt(it) }
                        o.num("maxHeartRate")?.let { if (it > 0) m["全天心率上限(次/分)"] = fmt(it) }
                        o.num("restHeartRate")?.let { if (it > 0) m["静息心率(次/分)"] = fmt(it) }
                        o.num("walkingAvgHeartRate")?.let { if (it > 0) m["步行平均心率(次/分)"] = fmt(it) }
                    }
                }
            },
            // ---------- 血氧上下限 ----------
            "blood_oxygen_stat" to {
                runMetric("blood_oxygen_stat", { s -> OppoCloudClient.fetchBloodOxygenStat(cred, s) }) { items, day ->
                    items.forEach { o ->
                        val d = OppoCloudClient.payloadDate(o) ?: return@forEach
                        val m = day(d)
                        o.num("minBloodOxygenSaturation")?.let { if (it > 0) m["血氧下限(%)"] = fmt(it) }
                        o.num("maxBloodOxygenSaturation")?.let { if (it > 0) m["血氧上限(%)"] = fmt(it) }
                    }
                }
            },
            // ---------- 全天 HRV / 睡眠 HRV（baseHrv）/ 平均静息心率 ----------
            "physical_mental_stat" to {
                runMetric("physical_mental_stat", { s -> OppoCloudClient.fetchPhysicalMentalStat(cred, s) }) { items, day ->
                    items.forEach { o ->
                        val d = OppoCloudClient.payloadDate(o) ?: return@forEach
                        val m = day(d)
                        o.num("avgHrv")?.let { if (it > 0) m["全天HRV均值(ms)"] = fmt(it) }
                        // 主表「睡眠HRV均值」即 baseHrv（27/27 与 OPPO 主表一致）
                        o.num("baseHrv")?.let { if (it > 0) m["睡眠HRV均值(ms)"] = fmt(it) }
                        o.num("avgRestingHeartRate")?.let { if (it > 0) m["平均静息心率(次/分)"] = fmt(it) }
                    }
                }
            },
            // ---------- 手腕温度（相对个人基线偏差，单位 0.01℃） ----------
            "wrist_temperature" to {
                runMetric("wrist_temperature", { s -> OppoCloudClient.fetchWristTemperature(cred, s) }) { items, day ->
                    items.forEach { o ->
                        val d = OppoCloudClient.payloadDate(o) ?: return@forEach
                        val cur = o.num("wristTemperature") ?: return@forEach
                        val base = o.num("dateBaseLineWristTemperature") ?: return@forEach
                        val diff = oneDecimal((cur - base) / 100.0)
                        val m = day(d)
                        m["手腕温度(℃)"] = diff
                        m["手腕温度官方值(℃)"] = diff
                    }
                }
            },
            // ---------- 睡眠呼吸率（夜间采样取 min-max） ----------
            "breath_rate" to {
                runMetric("breath_rate", { s -> OppoCloudClient.fetchBreathRate(cred, s) }) { items, day ->
                    val perDay = mutableMapOf<String, MutableList<Double>>()
                    items.forEach { outer ->
                        val start = outer.num("startTimestamp")?.toLong() ?: return@forEach
                        val arr = outer.optJSONArray("dataList") ?: return@forEach
                        for (i in 0 until arr.length()) {
                            val p = arr.optJSONObject(i) ?: continue
                            val v = p.num("respiratoryRate") ?: continue
                            if (v <= 0) continue
                            val ts = start + (p.num("startTimeOffset")?.toLong() ?: 0L)
                            val d = sleepDayOf(ts)
                                ?: Instant.ofEpochMilli(ts).atZone(BEIJING).toLocalDate().toString()
                            perDay.getOrPut(d) { mutableListOf() }.add(v / 10.0)
                        }
                    }
                    perDay.forEach { (d, vals) ->
                        if (vals.isNotEmpty()) {
                            day(d)["睡眠呼吸率(次/分)"] =
                                "${oneDecimal(vals.min())}-${oneDecimal(vals.max())}次/分"
                        }
                    }
                }
            },
            // ---------- 睡眠呼吸暂停评估 ----------
            "snore_stat" to {
                runMetric("snore_stat", { s -> OppoCloudClient.fetchSnoreStat(cred, s) }) { items, day ->
                    items.forEach { o ->
                        val d = OppoCloudClient.payloadDate(o) ?: return@forEach
                        val level = o.num("osaLevel")?.toInt() ?: return@forEach
                        day(d)["睡眠呼吸暂停评估"] = when (level) {
                            0 -> "正常"
                            1 -> "疑似轻度"
                            else -> "疑似重度"
                        }
                    }
                }
            },
            // ---------- 运动次数 / 时长 / 消耗 / 距离（sportMode = -2 汇总行） ----------
            "sport_stat" to {
                runMetric("sport_stat", { s -> OppoCloudClient.fetchSportStat(cred, s) }) { items, day ->
                    items.forEach { o ->
                        if (o.optInt("sportMode", 0) != -2) return@forEach
                        val d = OppoCloudClient.payloadDate(o) ?: return@forEach
                        val counts = o.num("totalCounts") ?: 0.0
                        if (counts <= 0) return@forEach
                        val m = day(d)
                        m["运动次数"] = fmt(counts)
                        o.num("totalDuration")?.let { if (it > 0) m["运动时长(分钟)"] = oneDecimal(it / 60000.0) }
                        o.num("totalCalories")?.let { if (it > 0) m["运动消耗(千卡)"] = kcal(it) }
                        o.num("totalDistance")?.let { if (it > 0) m["运动距离(公里)"] = fmt(it / 1000.0, 2) }
                    }
                }
            },
            // ---------- 睡眠 HRV 均值兜底（baseHrv 缺失时才用 30 分钟采样睡眠窗口均值） ----------
            "physical_mental_detail" to {
                runMetric(
                    "physical_mental_detail",
                    { s ->
                        // 首次补齐历史时只取最近 3 天的明细（更早的日期由 baseHrv 提供，游标仍推进到最新）
                        OppoCloudClient.fetchPhysicalMentalDetail(
                            cred, s,
                            recentSinceTs = if (s == 0L) now - 3 * 24 * 3600 * 1000L else null,
                        )
                    },
                ) { items, day ->
                    val samples = mutableListOf<Pair<Long, Double>>()
                    items.forEach { outer ->
                        val start = outer.num("startTimestamp")?.toLong() ?: return@forEach
                        val arr = outer.optJSONArray("dataList") ?: return@forEach
                        for (i in 0 until arr.length()) {
                            val p = arr.optJSONObject(i) ?: continue
                            val hrv = p.num("hrv") ?: continue
                            if (hrv <= 0) continue
                            val ts = start + (p.num("startTimeOffset")?.toLong() ?: 0L)
                            samples.add(ts to hrv)
                        }
                    }
                    val byDay = mutableMapOf<String, MutableList<Double>>()
                    for ((ts, hrv) in samples) {
                        val d = sleepDayOf(ts) ?: continue
                        byDay.getOrPut(d) { mutableListOf() }.add(hrv)
                    }
                    byDay.forEach { (d, vals) ->
                        val m = day(d)
                        if (m["睡眠HRV均值(ms)"].isNullOrBlank() && vals.isNotEmpty()) {
                            m["睡眠HRV均值(ms)"] = fmt(vals.average())
                        }
                    }
                }
            },
        )

        // 1) 睡眠先同步（呼吸率 / HRV 明细依赖睡眠窗口）
        runCatching { runners.getValue("sleep").invoke() }.onFailure { markFailed("sleep", it) }

        // 2) 其余版本化指标并发（每项独立游标 + 落盘，失败不影响其他指标）
        val parallelNames = VERSIONED_METRICS.filter { it != "sleep" && it != "physical_mental_detail" }
        val pool = Executors.newFixedThreadPool(PARALLELISM)
        try {
            val futures = parallelNames.map { name ->
                pool.submit {
                    runCatching { runners.getValue(name).invoke() }.onFailure { markFailed(name, it) }
                }
            }
            futures.forEach { f -> runCatching { f.get() } }
        } finally {
            pool.shutdown()
            runCatching { pool.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS) }
        }

        // 3) 手机使用：服务端固定返回近 30 天，每次 2 个请求，无游标
        runCatching {
            val items = OppoCloudClient.fetchAppUsage(cred)
            val cutoff = LocalDate.now(BEIJING).minusDays(31).toString()
            val local = LinkedHashMap<String, MutableMap<String, String>>()
            items.forEach { o ->
                val d = OppoCloudClient.payloadDate(o) ?: return@forEach
                if (d < cutoff) return@forEach
                val stats = o.optJSONArray("stats") ?: return@forEach
                var sec = 0.0
                for (i in 0 until stats.length()) {
                    val st = stats.optJSONObject(i) ?: continue
                    sec += st.num("useTotalTime") ?: 0.0
                }
                if (sec > 0) {
                    local.getOrPut(d) { linkedMapOf("日期" to d) }["手机使用时长(分钟)"] = fmt(sec / 60.0)
                }
            }
            synchronized(lock) {
                var changed = 0
                local.forEach { (d, m) ->
                    val target = merged.getOrPut(d) { linkedMapOf("日期" to d) }
                    var diff = false
                    m.forEach { (k, v) -> if (target[k] != v) { target[k] = v; diff = true } }
                    if (diff) {
                        updatedDates.add(d)
                        changed++
                    }
                }
                fetchedCount.addAndGet(changed)
                okCount.incrementAndGet()
                done.incrementAndGet()
                persistLocked()
            }
            report(LABELS["app_usage"] ?: "手机使用")
        }.onFailure { markFailed("app_usage", it) }

        // 4) 睡眠 HRV 明细最后跑：兜底字段只补空，不覆盖 baseHrv
        runCatching { runners.getValue("physical_mental_detail").invoke() }
            .onFailure { markFailed("physical_mental_detail", it) }

        synchronized(lock) { persistLocked() }
        val backfilled = VERSIONED_METRICS.all { (cursors[it] ?: 0L) > 0L }
        return SyncResult(
            metrics = okCount.get(),
            failed = failed.toList(),
            totalDays = merged.size,
            oldestDate = merged.keys.minOrNull(),
            fetched = fetchedCount.get(),
            updatedDays = updatedDates.size,
            backfilled = backfilled,
        )
    }

    // ---------- 格式化辅助 ----------

    private fun JSONObject.num(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        return when (val v = opt(key)) {
            is Number -> v.toDouble()
            is String -> v.trim().toDoubleOrNull()
            else -> null
        }
    }

    private fun fmt(v: Double, digits: Int = 0): String {
        if (digits <= 0) return round(v).toLong().toString()
        val p = 10.0.pow(digits)
        val r = round(v * p) / p
        return if (r % 1.0 == 0.0) r.toLong().toString() else r.toString()
    }

    /** OPPO 主表的千卡是截断取整（691677 → 691），不是四舍五入。 */
    private fun kcal(v: Double): String = (v / 1000.0).toLong().toString()

    /** 一位小数，四舍五入（.5 远离零进位），与 OPPO 主表腕温的取整一致。 */
    private fun oneDecimal(v: Double): String {
        val scaled = v * 10
        val r = if (scaled >= 0) kotlin.math.floor(scaled + 0.5) else kotlin.math.ceil(scaled - 0.5)
        val out = r / 10.0
        return String.format(Locale.US, "%.1f", if (out == 0.0) 0.0 else out)
    }

    private fun sleepText(total: Int): String =
        if (total >= 60) {
            val h = total / 60
            val m = total % 60
            if (m > 0) "${h}小时${m}分钟" else "${h}小时"
        } else "${total}分钟"
}
