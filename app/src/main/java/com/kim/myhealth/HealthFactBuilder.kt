package com.kim.myhealth

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.round
import kotlin.reflect.KClass

/**
 * 本地事实包生成器：先由确定性代码从 Health Connect 计算基线、偏离、红线与数据缺口，
 * 再把结构化事实注入模型，避免模型自行估算或杜撰数值。
 * OPPO 私有字段（腕温、呼吸暂停评估、身心状态等）不在 Health Connect 中，从本地主表 assets 补充并标注来源。
 */
object HealthFactBuilder {

    data class FactPackage(
        val json: String,
        val summary: String,
        val redFlags: List<String>,
        val dataGaps: List<String>,
    )

    /** 今日页下拉刷新用的 Health Connect 实时快照。 */
    data class TodaySnapshot(
        val updatedAt: String,
        val date: String,
        val steps: Double?,
        val sleepMin: Double?,
        val deepMin: Double?,
        val remMin: Double?,
        val lightMin: Double?,
        val rhr: Double?,
        val spo2Min: Double?,
        val respRate: Double?,
        val exerciseMin: Double?,
        val totalKcal: Double?,
        val weightKg: Double?,
        val bodyFatPct: Double?,
    )

    private fun avg(values: List<Double>): Double? =
        if (values.isEmpty()) null else round(values.average() * 10) / 10

    private fun pct(current: Double?, baseline: Double?): Double? =
        if (current == null || baseline == null || baseline == 0.0) null
        else round((current - baseline) / baseline * 1000) / 10

    private fun stageMinutes(session: SleepSessionRecord): Map<Int, Double> {
        val out = mutableMapOf<Int, Double>()
        session.stages.forEach { st ->
            val mins = Duration.between(st.startTime, st.endTime).toMinutes().toDouble()
            if (mins > 0) out[st.stage] = (out[st.stage] ?: 0.0) + mins
        }
        return out
    }

    /**
     * 实际睡眠时长 = 浅睡 + 深睡 + REM + 未分期睡眠，排除清醒/离床。
     * 之前直接用 session 起止时间（含清醒），导致 8.8h 而实际睡眠只有 6.7h。
     */
    private fun sleepFromStages(stages: Map<Int, Double>): Double =
        listOf(
            SleepSessionRecord.STAGE_TYPE_LIGHT,
            SleepSessionRecord.STAGE_TYPE_DEEP,
            SleepSessionRecord.STAGE_TYPE_REM,
            SleepSessionRecord.STAGE_TYPE_SLEEPING,
        ).sumOf { stages[it] ?: 0.0 }

    /** 读取今日 / 昨夜 / 最近一次测量的实时数据，供今日页下拉刷新兜底使用。缺失返回 null，不补 0。 */
    suspend fun loadToday(client: HealthConnectClient?, granted: Set<String>): TodaySnapshot {
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val today = LocalDate.now(zone)
        val dayStart = today.atStartOfDay(zone).toInstant()
        val body = HealthHistory.latestBody()
        val updatedAt = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        // HC 关闭或不可用时返回空快照（体重/体脂仍来自米家本地直存）
        if (client == null || !HealthHistory.hcFallbackEnabled) {
            return TodaySnapshot(
                updatedAt = updatedAt, date = today.toString(),
                steps = null, sleepMin = null, deepMin = null, remMin = null, lightMin = null,
                rhr = null, spo2Min = null, respRate = null, exerciseMin = null, totalKcal = null,
                weightKg = body?.num("体重(kg)"), bodyFatPct = body?.num("体脂率(%)"),
            )
        }
        fun allowed(type: KClass<out Record>): Boolean =
            HealthPermission.getReadPermission(type) in granted

        var steps: Double? = null
        if (allowed(StepsRecord::class)) {
            val recs = HealthConnectRepository.readAll(client, StepsRecord::class, dayStart, now)
            if (recs.isNotEmpty()) steps = recs.sumOf { it.count.toDouble() }
        }

        var sleepMin: Double? = null
        var deepMin: Double? = null
        var remMin: Double? = null
        var lightMin: Double? = null
        if (allowed(SleepSessionRecord::class)) {
            val recs = HealthConnectRepository.readAll(
                client, SleepSessionRecord::class, today.minusDays(1).atStartOfDay(zone).toInstant(), now,
            ).filter { it.endTime >= dayStart }
            if (recs.isNotEmpty()) {
                val agg = mutableMapOf<Int, Double>()
                recs.forEach { r -> stageMinutes(r).forEach { (k, v) -> agg[k] = (agg[k] ?: 0.0) + v } }
                sleepMin = if (agg.isNotEmpty()) round(sleepFromStages(agg))
                else recs.sumOf { Duration.between(it.startTime, it.endTime).toMinutes().toDouble() }
                deepMin = agg[SleepSessionRecord.STAGE_TYPE_DEEP]?.let { round(it) }
                remMin = agg[SleepSessionRecord.STAGE_TYPE_REM]?.let { round(it) }
                lightMin = agg[SleepSessionRecord.STAGE_TYPE_LIGHT]?.let { round(it) }
            }
        }

        var rhr: Double? = null
        if (allowed(RestingHeartRateRecord::class)) {
            rhr = HealthConnectRepository.readAll(
                client, RestingHeartRateRecord::class, now.minusSeconds(3 * 86400L), now,
            ).lastOrNull()?.beatsPerMinute?.toDouble()
        }

        var spo2Min: Double? = null
        if (allowed(OxygenSaturationRecord::class)) {
            val recs = HealthConnectRepository.readAll(client, OxygenSaturationRecord::class, dayStart, now)
            if (recs.isNotEmpty()) spo2Min = recs.minOf { it.percentage.value.toDouble() }
        }

        var respRate: Double? = null
        if (allowed(RespiratoryRateRecord::class)) {
            val recs = HealthConnectRepository.readAll(client, RespiratoryRateRecord::class, dayStart, now)
            if (recs.isNotEmpty()) respRate = round(recs.map { it.rate }.average() * 10) / 10
        }

        var exerciseMin: Double? = null
        if (allowed(ExerciseSessionRecord::class)) {
            val recs = HealthConnectRepository.readAll(client, ExerciseSessionRecord::class, dayStart, now)
            if (recs.isNotEmpty()) exerciseMin = recs.sumOf { Duration.between(it.startTime, it.endTime).toMinutes().toDouble() }
        }

        var totalKcal: Double? = null
        if (allowed(TotalCaloriesBurnedRecord::class)) {
            val recs = HealthConnectRepository.readAll(client, TotalCaloriesBurnedRecord::class, dayStart, now)
            if (recs.isNotEmpty()) totalKcal = round(recs.sumOf { it.energy.inKilocalories } * 10) / 10
        }

        // 体重 / 体脂来自米家体脂秤本地直存（不再写入 Health Connect），HC 仅作兜底
        val weightKg: Double? = body?.num("体重(kg)") ?: if (allowed(WeightRecord::class)) {
            HealthConnectRepository.readAll(
                client, WeightRecord::class, now.minusSeconds(14 * 86400L), now,
            ).lastOrNull()?.weight?.inKilograms
        } else null
        val bodyFatPct: Double? = body?.num("体脂率(%)") ?: if (allowed(BodyFatRecord::class)) {
            HealthConnectRepository.readAll(
                client, BodyFatRecord::class, now.minusSeconds(14 * 86400L), now,
            ).lastOrNull()?.percentage?.value?.toDouble()
        } else null

        return TodaySnapshot(
            updatedAt = updatedAt,
            date = today.toString(),
            steps = steps,
            sleepMin = sleepMin,
            deepMin = deepMin,
            remMin = remMin,
            lightMin = lightMin,
            rhr = rhr,
            spo2Min = spo2Min,
            respRate = respRate,
            exerciseMin = exerciseMin,
            totalKcal = totalKcal,
            weightKg = weightKg,
            bodyFatPct = bodyFatPct,
        )
    }

    suspend fun build(
        context: Context,
        client: HealthConnectClient?,
        granted: Set<String>,
        days: Int = 30,
    ): FactPackage {
        HealthHistory.load(context)
        val useHc = client != null && HealthHistory.hcFallbackEnabled
        val profile = ProfileStore.load(context)
        val zone = ZoneId.systemDefault()
        val end = Instant.now()
        val start = end.minusSeconds(days * 86400L)
        val today = LocalDate.now(zone)
        val d7 = today.minusDays(7)
        val d30 = today.minusDays(days.toLong())

        fun allowed(type: KClass<out Record>): Boolean =
            useHc && HealthPermission.getReadPermission(type) in granted

        suspend fun <T : Record> readAll(type: KClass<out T>, from: Instant, to: Instant): List<T> =
            if (client != null && allowed(type)) HealthConnectRepository.readAll(client, type, from, to) else emptyList()

        val daily = mutableMapOf<LocalDate, MutableMap<String, MutableList<Double>>>()
        fun add(day: LocalDate, key: String, value: Double) {
            daily.getOrPut(day) { mutableMapOf() }.getOrPut(key) { mutableListOf() }.add(value)
        }

        // 米家体成分本地直存（不再写入 Health Connect）：体重 / 体脂直接进 daily
        HealthHistory.body.forEach { b ->
            val day = runCatching { LocalDate.parse(b.date) }.getOrNull() ?: return@forEach
            if (day < d30 || day > today) return@forEach
            b.num("体重(kg)")?.let { add(day, "weight_kg", it) }
            b.num("体脂率(%)")?.let { add(day, "body_fat_pct", it) }
        }

        if (allowed(StepsRecord::class)) {
            // 步数是按分钟切片的多条记录，必须按日求和，不能对记录条数取平均
            val stepsDaily = mutableMapOf<LocalDate, Double>()
            readAll(StepsRecord::class, start, end).forEach { r ->
                val day = LocalDate.ofInstant(r.startTime, zone)
                stepsDaily[day] = (stepsDaily[day] ?: 0.0) + r.count.toDouble()
            }
            stepsDaily.forEach { (day, total) ->
                daily.getOrPut(day) { mutableMapOf() }["steps"] = mutableListOf(total)
            }
        }

        // 睡眠时长 + 分期（Health Connect stages 字段）
        val stageDaily = mutableMapOf<LocalDate, MutableMap<Int, Double>>()
        val sleepDaily = mutableMapOf<LocalDate, Double>()
        if (allowed(SleepSessionRecord::class)) {
            readAll(SleepSessionRecord::class, start, end).forEach { r ->
                val sessionMinutes = Duration.between(r.startTime, r.endTime).toMinutes().toDouble()
                if (sessionMinutes > 0) {
                    val day = LocalDate.ofInstant(r.endTime, zone)
                    val stages = stageMinutes(r)
                    // 有分期时用「浅睡+深睡+REM」，排除清醒/离床；无分期才退回 session 时长
                    val sleepMinutes = if (stages.isNotEmpty()) sleepFromStages(stages) else sessionMinutes
                    if (sleepMinutes > 0) sleepDaily[day] = (sleepDaily[day] ?: 0.0) + sleepMinutes
                    if (stages.isNotEmpty()) {
                        val m = stageDaily.getOrPut(day) { mutableMapOf() }
                        stages.forEach { (k, v) -> m[k] = (m[k] ?: 0.0) + v }
                    }
                }
            }
            // 同一天可能有多段睡眠（夜间 + 午睡），按日求和后只存一个值
            sleepDaily.forEach { (day, total) ->
                daily.getOrPut(day) { mutableMapOf() }["sleep_min"] = mutableListOf(total)
            }
        }
        if (allowed(RestingHeartRateRecord::class)) {
            readAll(RestingHeartRateRecord::class, start, end).forEach { r ->
                add(LocalDate.ofInstant(r.time, zone), "rhr", r.beatsPerMinute.toDouble())
            }
        }
        if (allowed(HeartRateVariabilityRmssdRecord::class)) {
            readAll(HeartRateVariabilityRmssdRecord::class, start, end).forEach { r ->
                add(LocalDate.ofInstant(r.time, zone), "hrv_rmssd", r.heartRateVariabilityMillis)
            }
        }
        if (allowed(OxygenSaturationRecord::class)) {
            readAll(OxygenSaturationRecord::class, start, end).forEach { r ->
                add(LocalDate.ofInstant(r.time, zone), "spo2", r.percentage.value.toDouble())
            }
        }
        if (allowed(RespiratoryRateRecord::class)) {
            readAll(RespiratoryRateRecord::class, start, end).forEach { r ->
                add(LocalDate.ofInstant(r.time, zone), "resp_rate", r.rate)
            }
        }

        // 运动：7 天次数、时长、类型
        var exercise7 = 0
        var exerciseMin7 = 0.0
        val exerciseTypes = linkedSetOf<String>()
        if (allowed(ExerciseSessionRecord::class)) {
            readAll(ExerciseSessionRecord::class, start, end).forEach { r ->
                val day = LocalDate.ofInstant(r.startTime, zone)
                if (day >= d7) {
                    exercise7++
                    exerciseMin7 += Duration.between(r.startTime, r.endTime).toMinutes().toDouble()
                    exerciseTypes.add(r.title?.takeIf { it.isNotBlank() } ?: "type_${r.exerciseType}")
                }
            }
        }
        // HC 关闭 / 无运动记录时，用 OPPO 云端/主表的运动汇总兜底
        if (exercise7 == 0 && exerciseMin7 == 0.0) {
            val d7s = d7.toString()
            val todayS = today.toString()
            HealthHistory.daily.filter { it.date >= d7s && it.date <= todayS }.forEach { row ->
                row.num("运动次数")?.let { exercise7 += it.toInt() }
                row.num("运动时长(分钟)")?.let { exerciseMin7 += it }
                row.str("运动项目").takeIf { it.isNotBlank() }?.split("、", "·", ",")?.forEach { t ->
                    t.trim().takeIf { it.isNotEmpty() }?.let { exerciseTypes.add(it) }
                }
            }
        }

        // OPPO 云端优先（云端缓存 > 主表 > HC）：步数 / 睡眠 / 静息心率按日覆盖 HC 值，HC 仅补云端缺失的日期
        HealthHistory.daily.forEach { row ->
            val day = runCatching { LocalDate.parse(row.date) }.getOrNull() ?: return@forEach
            if (day < d30 || day > today) return@forEach
            val m = daily.getOrPut(day) { mutableMapOf() }
            row.num("步数")?.let { m["steps"] = mutableListOf(it) }
            row.num("睡眠时长(分钟)")?.let { m["sleep_min"] = mutableListOf(it) }
            row.num("静息心率(次/分)")?.let { m["rhr"] = mutableListOf(it) }
        }

        // 全天心率、总消耗、距离、爬楼：走系统聚合，避免逐条读取上万条记录（之前每次 5~10 秒）
        val metrics7 = mutableSetOf<AggregateMetric<*>>()
        val metrics30 = mutableSetOf<AggregateMetric<*>>()
        if (allowed(HeartRateRecord::class)) {
            metrics7.addAll(listOf(HeartRateRecord.BPM_AVG, HeartRateRecord.BPM_MIN, HeartRateRecord.BPM_MAX))
            metrics30.add(HeartRateRecord.BPM_AVG)
        }
        if (allowed(TotalCaloriesBurnedRecord::class)) {
            metrics7.add(TotalCaloriesBurnedRecord.ENERGY_TOTAL)
            metrics30.add(TotalCaloriesBurnedRecord.ENERGY_TOTAL)
        }
        if (allowed(DistanceRecord::class)) {
            metrics7.add(DistanceRecord.DISTANCE_TOTAL)
            metrics30.add(DistanceRecord.DISTANCE_TOTAL)
        }
        if (allowed(FloorsClimbedRecord::class)) {
            metrics7.add(FloorsClimbedRecord.FLOORS_CLIMBED_TOTAL)
            metrics30.add(FloorsClimbedRecord.FLOORS_CLIMBED_TOTAL)
        }
        val d7Start = d7.atStartOfDay(zone).toInstant()
        val d30Start = d30.atStartOfDay(zone).toInstant()
        val agg7 = if (!useHc || client == null || metrics7.isEmpty()) null else runCatching {
            client.aggregate(AggregateRequest(metrics = metrics7, timeRangeFilter = TimeRangeFilter.between(d7Start, end)))
        }.getOrNull()
        val agg30 = if (!useHc || client == null || metrics30.isEmpty()) null else runCatching {
            client.aggregate(AggregateRequest(metrics = metrics30, timeRangeFilter = TimeRangeFilter.between(d30Start, end)))
        }.getOrNull()

        val heartRateObj = JSONObject()
            .put("avg_7d_bpm", if (allowed(HeartRateRecord::class)) agg7?.get(HeartRateRecord.BPM_AVG)?.toDouble() ?: JSONObject.NULL else JSONObject.NULL)
            .put("min_7d_bpm", if (allowed(HeartRateRecord::class)) agg7?.get(HeartRateRecord.BPM_MIN)?.toDouble() ?: JSONObject.NULL else JSONObject.NULL)
            .put("max_7d_bpm", if (allowed(HeartRateRecord::class)) agg7?.get(HeartRateRecord.BPM_MAX)?.toDouble() ?: JSONObject.NULL else JSONObject.NULL)
            .put("avg_30d_bpm", if (allowed(HeartRateRecord::class)) agg30?.get(HeartRateRecord.BPM_AVG)?.toDouble() ?: JSONObject.NULL else JSONObject.NULL)

        val activityObj = JSONObject()
            .put("exercise_sessions_7d", exercise7)
            .put("exercise_minutes_7d", round(exerciseMin7))
            .put("exercise_types_7d", JSONArray(exerciseTypes.toList()))
            .put(
                "total_calories_kcal_7d_total",
                if (allowed(TotalCaloriesBurnedRecord::class)) agg7?.get(TotalCaloriesBurnedRecord.ENERGY_TOTAL)?.inKilocalories?.let { round(it) } ?: JSONObject.NULL else JSONObject.NULL,
            )
            .put(
                "total_calories_kcal_30d_total",
                if (allowed(TotalCaloriesBurnedRecord::class)) agg30?.get(TotalCaloriesBurnedRecord.ENERGY_TOTAL)?.inKilocalories?.let { round(it) } ?: JSONObject.NULL else JSONObject.NULL,
            )
            .put(
                "distance_km_7d_total",
                if (allowed(DistanceRecord::class)) agg7?.get(DistanceRecord.DISTANCE_TOTAL)?.inKilometers?.let { round(it * 10) / 10 } ?: JSONObject.NULL else JSONObject.NULL,
            )
            .put(
                "distance_km_30d_total",
                if (allowed(DistanceRecord::class)) agg30?.get(DistanceRecord.DISTANCE_TOTAL)?.inKilometers?.let { round(it * 10) / 10 } ?: JSONObject.NULL else JSONObject.NULL,
            )
            .put(
                "floors_7d_total",
                if (allowed(FloorsClimbedRecord::class)) agg7?.get(FloorsClimbedRecord.FLOORS_CLIMBED_TOTAL)?.let { round(it) } ?: JSONObject.NULL else JSONObject.NULL,
            )
            .put(
                "floors_30d_total",
                if (allowed(FloorsClimbedRecord::class)) agg30?.get(FloorsClimbedRecord.FLOORS_CLIMBED_TOTAL)?.let { round(it) } ?: JSONObject.NULL else JSONObject.NULL,
            )

        // 缺失类型检查（授权了但确实 0 条）
        val hasVo2 = readAll(Vo2MaxRecord::class, start, end).isNotEmpty()
        val hasBp = readAll(BloodPressureRecord::class, start, end).isNotEmpty()
        val hasGlucose = readAll(BloodGlucoseRecord::class, start, end).isNotEmpty()

        fun metric7(key: String): Double? = avg(
            daily.filter { it.key >= d7 }.values.mapNotNull { it[key]?.average() }
        )
        fun metric30(key: String): Double? = avg(
            daily.filter { it.key >= d30 }.values.mapNotNull { it[key]?.average() }
        )

        val keys = listOf("steps", "sleep_min", "rhr", "hrv_rmssd", "spo2", "resp_rate", "weight_kg", "body_fat_pct")
        val baseline = JSONObject()
        val current = JSONObject()
        val deviations = JSONArray()
        keys.forEach { k ->
            val b = metric30(k)
            val c = metric7(k)
            if (b != null) baseline.put(k, b)
            if (c != null) current.put(k, c)
            val p = pct(c, b)
            if (b != null && c != null && p != null) {
                deviations.put(JSONObject().put("metric", k).put("baseline_30d", b).put("recent_7d", c).put("pct", p))
            }
        }

        // 睡眠分期：最近一夜 + 7 天均值
        val stageDays = stageDaily.filter { it.key >= d7 }.toSortedMap()
        val lastStageDay = stageDays.keys.lastOrNull()
        fun stageOf(day: LocalDate?, type: Int): Double? =
            day?.let { stageDaily[it]?.get(type) }?.let { round(it) }
        fun stageAvg7(type: Int): Double? =
            avg(stageDays.values.mapNotNull { it[type] })
        val sleepStagesObj = JSONObject()
        if (lastStageDay != null) {
            sleepStagesObj
                .put("last_night_date", lastStageDay.toString())
                .put("last_night", JSONObject()
                    .put("light_min", stageOf(lastStageDay, SleepSessionRecord.STAGE_TYPE_LIGHT) ?: JSONObject.NULL)
                    .put("deep_min", stageOf(lastStageDay, SleepSessionRecord.STAGE_TYPE_DEEP) ?: JSONObject.NULL)
                    .put("rem_min", stageOf(lastStageDay, SleepSessionRecord.STAGE_TYPE_REM) ?: JSONObject.NULL)
                    .put("awake_min", stageOf(lastStageDay, SleepSessionRecord.STAGE_TYPE_AWAKE) ?: JSONObject.NULL)
                )
                .put("avg_7d", JSONObject()
                    .put("light_min", stageAvg7(SleepSessionRecord.STAGE_TYPE_LIGHT) ?: JSONObject.NULL)
                    .put("deep_min", stageAvg7(SleepSessionRecord.STAGE_TYPE_DEEP) ?: JSONObject.NULL)
                    .put("rem_min", stageAvg7(SleepSessionRecord.STAGE_TYPE_REM) ?: JSONObject.NULL)
                    .put("awake_min", stageAvg7(SleepSessionRecord.STAGE_TYPE_AWAKE) ?: JSONObject.NULL)
                )
                .put("note", "来自 Health Connect SleepSessionRecord.stages；设备算法估计，非 PSG")
        }

        // OPPO 云端/主表私有字段（部分不在 Health Connect 中）
        val oppo = HealthHistory.latestDaily()
        fun oppoNum(key: String): Double? = oppo?.num(key)
        fun oppoStr(key: String): String? = oppo?.str(key)?.takeIf { it.isNotBlank() }
        val oppoObj = JSONObject()
            .put("source", "OPPO云端/主表(HealthHistory)")
            .put("date", oppo?.date ?: JSONObject.NULL)
            .put("wrist_temp_c", oppoNum("手腕温度(℃)") ?: JSONObject.NULL)
            .put("wrist_temp_7d_avg_c", HealthHistory.avgLast("手腕温度(℃)", 7) ?: JSONObject.NULL)
            .put("sleep_hrv_ms", oppoNum("睡眠HRV均值(ms)") ?: JSONObject.NULL)
            .put("sleep_hrv_7d_avg_ms", HealthHistory.avgLast("睡眠HRV均值(ms)", 7) ?: JSONObject.NULL)
            .put("sleep_apnea_assessment", oppoStr("睡眠呼吸暂停评估") ?: JSONObject.NULL)
            .put("readiness", oppoStr("运动准备度") ?: JSONObject.NULL)
            .put("mental_state_percentile", oppoNum("身心状态百分位(%)") ?: JSONObject.NULL)
            .put("sleep_quality_percentile_7d_avg", HealthHistory.avgLast("睡眠质量百分位(%)", 7) ?: JSONObject.NULL)
            .put("spo2_min_7d_avg", HealthHistory.avgLast("血氧下限(%)", 7) ?: JSONObject.NULL)
            .put("sleep_resp_rate_7d_avg", HealthHistory.avgLast("睡眠呼吸率(次/分)", 7) ?: JSONObject.NULL)
            .put("sleep_baseline_hr_7d_avg", HealthHistory.avgLast("睡眠基准心率(次/分)", 7) ?: JSONObject.NULL)
            .put("phone_use_min_7d_avg", HealthHistory.avgLast("手机使用时长(分钟)", 7) ?: JSONObject.NULL)
            .put("note", "OPPO 私有字段不在 Health Connect 中，仅作个人趋势；均为设备算法估计")

        val redFlags = mutableListOf<String>()
        daily.filter { it.key >= d7 }.forEach { (day, m) ->
            m["spo2"]?.min()?.let { if (it < 90) redFlags.add("$day 血氧日下限 $it% (<90%)") }
            m["rhr"]?.max()?.let { if (it >= 100) redFlags.add("$day 静息心率偏高 ${it} bpm") }
        }
        oppoNum("手腕温度(℃)")?.let { if (it > 0.6) redFlags.add("${oppo?.date} 腕温偏差 +${round(it * 100) / 100}℃ (>+0.6℃)") }

        val dataGaps = buildList {
            if (!profile.isComplete) add("个人档案（性别/出生日期/身高）未完整填写")
            if (profile.targetWeightKg == null) add("目标体重未设置（设置 → 个人档案）")
            if (profile.activityGoal.isBlank()) add("运动目的未设置（设置 → 个人档案）")
            if (metric30("hrv_rmssd") == null) add("HRV rMSSD 原始记录（Health Connect 无；已用 OPPO 主表睡眠 HRV 均值补充，口径不同）")
            if (!hasVo2) add("VO2max 心肺适能")
            if (!hasBp) add("血压")
            if (!hasGlucose) add("血糖")
            if (lastStageDay == null) add("睡眠分期逐夜分钟数")
            add("饮食摄入与腰围实测")
        }

        val latestWeight = metric7("weight_kg") ?: metric30("weight_kg")
        val profileObj = JSONObject()
            .put("gender", profile.gender.ifBlank { JSONObject.NULL })
            .put("age", profile.age ?: JSONObject.NULL)
            .put("height_cm", profile.heightCm ?: JSONObject.NULL)
            .put("target_weight_kg", profile.targetWeightKg ?: JSONObject.NULL)
            .put("weight_to_target_kg", profile.weightToTargetKg(latestWeight) ?: JSONObject.NULL)
            .put("activity_goal", profile.activityGoal.ifBlank { JSONObject.NULL })
            .put("bmr_estimate_kcal", profile.bmrKcal(latestWeight) ?: JSONObject.NULL)
            .put("bmi_estimate", profile.bmi(latestWeight) ?: JSONObject.NULL)
            .put(
                "note",
                "年龄/性别/身高/目标体重/运动目的来自用户档案；weight_to_target_kg 为最近体重减目标体重（正=需减，负=需增）；" +
                    "BMR 按 Mifflin-St Jeor 估算，BMI 由身高与最近体重估算，均非实测；运动目的仅决定建议侧重点，不代表诊断或能量处方",
            )

        val root = JSONObject()
            .put("profile", profileObj)
            .put("as_of", today.toString())
            .put("window", "7d vs 30d")
            .put("days_with_data", daily.size)
            .put("baseline", baseline)
            .put("recent_7d", current)
            .put("deviations", deviations)
            .put("exercise_sessions_7d", exercise7)
            .put("activity", activityObj)
            .put("heart_rate", heartRateObj)
            .put("sleep_stages", sleepStagesObj)
            .put("oppo_private", oppoObj)
            .put("red_flags", JSONArray(redFlags))
            .put("action_log", JSONArray())
            .put("tags", JSONArray())
            .put("data_gaps", JSONArray(dataGaps))

        val summary = buildString {
            append("近 7 天 / 30 天基线：")
            metric7("steps")?.let { append("步数 $it/日 · ") }
            metric7("sleep_min")?.let { append("睡眠 ${round(it / 6) / 10} h · ") }
            metric7("rhr")?.let { append("静息心率 $it bpm · ") }
            metric7("spo2")?.let { append("血氧均值 $it%") }
            if (lastStageDay != null) {
                val deep = stageOf(lastStageDay, SleepSessionRecord.STAGE_TYPE_DEEP)
                val rem = stageOf(lastStageDay, SleepSessionRecord.STAGE_TYPE_REM)
                append("\n睡眠分期($lastStageDay)：深睡 ${deep?.let { HealthHistory.durationText(it) } ?: "-"}")
                append(" · REM ${rem?.let { HealthHistory.durationText(it) } ?: "-"}")
            }
            oppoNum("手腕温度(℃)")?.let { append("\n腕温偏差 ${round(it * 100) / 100} ℃（OPPO 云端）") }
            val profileParts = buildList {
                if (profile.isComplete) add("${profile.gender} · ${profile.age} 岁 · ${profile.heightCm?.toInt()} cm")
                profile.bmrKcal(latestWeight)?.let { add("BMR 估算 ${round(it)} kcal") }
                profile.targetWeightKg?.let { tw ->
                    val delta = profile.weightToTargetKg(latestWeight)?.let { d ->
                        when {
                            d > 0 -> "，最近体重还需减 ${HealthHistory.fmt(d, 1)} kg"
                            d < 0 -> "，最近体重还需增 ${HealthHistory.fmt(-d, 1)} kg"
                            else -> "，已达标"
                        }
                    } ?: ""
                    add("目标体重 ${HealthHistory.fmt(tw, 1)} kg$delta")
                }
                if (profile.activityGoal.isNotBlank()) add("运动目的：${profile.activityGoal}")
            }
            if (profileParts.isNotEmpty()) append("\n档案：" + profileParts.joinToString(" · "))
            if (redFlags.isNotEmpty()) append("\n红线：${redFlags.joinToString("；")}")
            append("\n缺口：${dataGaps.take(4).joinToString("、")}")
        }

        return FactPackage(root.toString(2), summary, redFlags, dataGaps)
    }
}
