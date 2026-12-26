package com.kim.myhealth

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** 本地轻量账本：7 天计划、每日打卡、标签与行动回执。全部存设备 SharedPreferences，不上传。 */
object LocalStore {

    private const val PREFS = "myhealth_local"
    private const val KEY_PLAN = "plan_v1"
    private const val KEY_TAGS = "tags_v1"
    private const val KEY_ACTIONS = "actions_v1"
    private const val KEY_CHAT = "chat_v1"
    private const val KEY_MI_PROFILE = "mi_profile_v1"
    private const val KEY_MI_LAST_TS = "mi_last_ts_v1"
    private const val KEY_HC_FALLBACK = "hc_fallback_v1"
    private const val KEY_ARCHIVE_CHECK = "archive_check_ms_v1"
    private const val KEY_AI_ACTION = "ai_action_v1"
    private const val CHAT_LIMIT = 120
    private val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    data class PlanDay(
        val day: Int,
        val date: String,
        val focus: String,
        val actions: List<String>,
        val done: Boolean = false,
    )

    data class Plan(
        val start: String,
        val days: List<PlanDay>,
        val review: String = "",
    ) {
        fun toJson(): String = JSONObject().apply {
            put("start", start)
            put("review", review)
            put("days", JSONArray().apply {
                days.forEach { d ->
                    put(JSONObject().apply {
                        put("day", d.day)
                        put("date", d.date)
                        put("focus", d.focus)
                        put("actions", JSONArray(d.actions))
                        put("done", d.done)
                    })
                }
            })
        }.toString()

        companion object {
            fun fromJson(s: String): Plan? = runCatching {
                val o = JSONObject(s)
                val arr = o.getJSONArray("days")
                val list = (0 until arr.length()).map { i ->
                    val d = arr.getJSONObject(i)
                    val acts = d.getJSONArray("actions")
                    PlanDay(
                        day = d.getInt("day"),
                        date = d.getString("date"),
                        focus = d.getString("focus"),
                        actions = (0 until acts.length()).map { j -> acts.getString(j) },
                        done = d.optBoolean("done", false),
                    )
                }
                Plan(o.getString("start"), list, o.optString("review"))
            }.getOrNull()
        }
    }

    data class Entry(val date: String, val value: String, val note: String = "")

    /** 内置 15 个与日常生活/训练相关的轻量标签，用于每日打卡。 */
    val TAGS: List<Pair<String, String>> = listOf(
        "tag_sleep_late_coffee" to "晚咖啡因",
        "tag_sleep_alcohol" to "饮酒",
        "tag_generic_late_workout" to "晚间训练",
        "tag_sleep_late_meal" to "晚进食",
        "tag_sleep_late_work" to "晚工作",
        "tag_sleep_late_screen" to "晚屏幕",
        "tag_stress_high" to "压力大",
        "tag_illness_cold" to "感冒不适",
        "tag_sleep_nap" to "午睡",
        "tag_activity_long_walk" to "长距离步行",
        "tag_activity_strength" to "力量训练",
        "tag_wellness_meditation" to "冥想放松",
        "tag_travel" to "出差旅行",
        "tag_sleep_early_bed" to "早睡",
        "tag_weather_hot" to "闷热",
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadPlan(ctx: Context): Plan? =
        prefs(ctx).getString(KEY_PLAN, null)?.let { Plan.fromJson(it) }

    fun savePlan(ctx: Context, plan: Plan) {
        prefs(ctx).edit().putString(KEY_PLAN, plan.toJson()).apply()
    }

    /** 基于近 7 天真实趋势生成 7 天计划；门槛触发时降级为恢复日，不硬凑强度。 */
    fun generatePlan(ctx: Context): Plan {
        if (!HealthHistory.loaded) HealthHistory.load(ctx)
        val steps = HealthHistory.avgLast("步数", 7)
        val sleep = HealthHistory.avgLast("睡眠时长(分钟)", 7)
        val rhr = HealthHistory.avgLast("静息心率(次/分)", 7)
        val rhrBase = HealthHistory.avgLast("静息心率(次/分)", 30)
        val fatigued = (sleep != null && sleep < 390) || (rhr != null && rhrBase != null && rhr > rhrBase + 3)
        val walkMinutes = when {
            steps == null -> 35
            steps < 5000 -> 45
            steps < 8000 -> 40
            else -> 30
        }
        val start = LocalDate.now()
        val focusCycle = listOf(
            "推 + 核心", "下肢后链 + 步行", "拉 + 核心", "主动恢复", "全身力量", "长走 + 核心", "恢复与拉伸",
        )
        val days = focusCycle.mapIndexed { i, focus ->
            val date = start.plusDays(i.toLong()).format(dateFmt)
            val actions = when (i) {
                0 -> listOf("俯卧撑 15 次 × 3 组（标准）", "卷腹 20 次 × 3 组", "晚饭后步行 $walkMinutes 分钟")
                1 -> listOf("8.8kg 哑铃罗马尼亚硬拉 12 次 × 3 组", "臀桥 15 次 × 3 组", "晚饭后步行 $walkMinutes 分钟")
                2 -> listOf("8.8kg 哑铃单臂划船 12 次 × 3 组/侧", "卷腹机 15 次 × 3 组", "晚饭后步行 $walkMinutes 分钟")
                3 -> listOf("轻松步行 30 分钟", "睡前拉伸 8 分钟（髂腰肌/腘绳肌）")
                4 -> listOf("俯卧撑 15 次 × 3 组", "健腹轮跪姿 8 次 × 3 组", "哑铃深蹲 12 次 × 3 组")
                5 -> listOf("晚饭后快走 ${walkMinutes + 15} 分钟", "卷腹 20 次 × 3 组")
                else -> listOf("轻松步行 25 分钟", "放松拉伸 10 分钟", "整理本周体成分与睡眠记录")
            }
            val adjusted = if (fatigued && i in listOf(0, 4)) {
                listOf("【恢复优先】今日睡眠或静息心率偏离基线，力量降为轻量", "轻松步行 25 分钟", "拉伸 10 分钟")
            } else actions
            PlanDay(i + 1, date, focus, adjusted)
        }
        return Plan(start.format(dateFmt), days).also { savePlan(ctx, it) }
    }

    fun toggleDone(ctx: Context, dayIndex: Int) {
        val p = loadPlan(ctx) ?: return
        val updated = p.days.mapIndexed { i, d -> if (i == dayIndex) d.copy(done = !d.done) else d }
        savePlan(ctx, p.copy(days = updated))
    }

    fun saveReview(ctx: Context, text: String) {
        val p = loadPlan(ctx) ?: return
        savePlan(ctx, p.copy(review = text))
    }

    private fun loadList(ctx: Context, key: String): List<Entry> = runCatching {
        val arr = JSONArray(prefs(ctx).getString(key, "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Entry(o.getString("date"), o.getString("value"), o.optString("note"))
        }
    }.getOrDefault(emptyList())

    private fun append(ctx: Context, key: String, entry: Entry) {
        val all = loadList(ctx, key) + entry
        prefs(ctx).edit().putString(key, JSONArray().apply {
            all.takeLast(400).forEach { e ->
                put(JSONObject().apply { put("date", e.date); put("value", e.value); put("note", e.note) })
            }
        }.toString()).apply()
    }

    fun tags(ctx: Context): List<Entry> = loadList(ctx, KEY_TAGS)
    fun addTag(ctx: Context, code: String) {
        val name = TAGS.firstOrNull { it.first == code }?.second ?: code
        append(ctx, KEY_TAGS, Entry(LocalDate.now().format(dateFmt), code, name))
    }
    fun clearTags(ctx: Context) = prefs(ctx).edit().remove(KEY_TAGS).apply()

    fun actions(ctx: Context): List<Entry> = loadList(ctx, KEY_ACTIONS)
    fun addAction(ctx: Context, action: String, status: String) {
        append(ctx, KEY_ACTIONS, Entry(LocalDate.now().format(dateFmt), action, status))
    }

    /**
     * AI 行动建议「确认执行」闭环：只保留最近一条已确认 action，供概览「7 天个人化计划」卡展示。
     * 轻量单键存储（不走 savePlan 结构，Plan 的 days/review 语义不适合承载 AI 建议）。
     */
    fun saveAiAction(ctx: Context, action: String, ts: Long = System.currentTimeMillis()) {
        runCatching {
            prefs(ctx).edit()
                .putString(KEY_AI_ACTION, JSONObject().put("action", action).put("ts", ts).toString())
                .apply()
        }
    }

    fun loadAiAction(ctx: Context): Pair<String, Long>? = runCatching {
        prefs(ctx).getString(KEY_AI_ACTION, null)?.let { raw ->
            val o = JSONObject(raw)
            val action = o.optString("action").takeIf { it.isNotBlank() } ?: return null
            action to o.optLong("ts", 0L)
        }
    }.getOrNull()

    /** AI 顾问对话记录：本地持久化，最多保留最近 120 条消息，重开 App 仍可见。 */
    fun chatMessages(ctx: Context): List<DeepSeekClient.ChatMessage> = runCatching {
        val raw = prefs(ctx).getString(KEY_CHAT, null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val role = o.optString("role")
            val content = o.optString("content")
            if (role.isBlank() || content.isBlank()) null else {
                val tools = o.optJSONArray("tools")?.let { arr ->
                    (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotBlank() } }
                } ?: emptyList()
                DeepSeekClient.ChatMessage(role, content, tools)
            }
        }
    }.getOrDefault(emptyList())

    fun saveChat(ctx: Context, messages: List<DeepSeekClient.ChatMessage>) {
        runCatching {
            val arr = JSONArray()
            messages.takeLast(CHAT_LIMIT).forEach { m ->
                val o = JSONObject().put("role", m.role).put("content", m.content)
                if (m.tools.isNotEmpty()) o.put("tools", JSONArray(m.tools))
                arr.put(o)
            }
            prefs(ctx).edit().putString(KEY_CHAT, arr.toString()).apply()
        }
    }

    fun clearChat(ctx: Context) = prefs(ctx).edit().remove(KEY_CHAT).apply()

    /** 米家体成分增量同步游标：已选档案 + 已写入 Health Connect 的最新测量时间（毫秒）。 */
    fun miSyncState(ctx: Context): Pair<String, Long> =
        prefs(ctx).getString(KEY_MI_PROFILE, "").orEmpty() to prefs(ctx).getLong(KEY_MI_LAST_TS, 0L)

    fun saveMiSyncState(ctx: Context, profileId: String, lastTs: Long) {
        prefs(ctx).edit().putString(KEY_MI_PROFILE, profileId).putLong(KEY_MI_LAST_TS, lastTs).apply()
    }

    fun clearMiSyncState(ctx: Context) {
        prefs(ctx).edit().remove(KEY_MI_PROFILE).remove(KEY_MI_LAST_TS).apply()
    }

    /** Health Connect 兜底开关：默认开启（优先级最低，仅补云端/主表缺失的数据）；关闭后完全不用 HC。 */
    fun hcFallbackEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_HC_FALLBACK, true)

    fun setHcFallbackEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_HC_FALLBACK, enabled).apply()
    }

    /** 上次「启动检查昨日归档」的时间（毫秒），避免每次回到前台都强制补拉云端。 */
    fun archiveCheckAt(ctx: Context): Long = prefs(ctx).getLong(KEY_ARCHIVE_CHECK, 0L)

    fun setArchiveCheckAt(ctx: Context, ms: Long) {
        prefs(ctx).edit().putLong(KEY_ARCHIVE_CHECK, ms).apply()
    }

    /** 标签 × 指标个人线索：累计 ≥30 天才输出，避免小样本过度解读。 */
    fun tagInsights(ctx: Context): List<String> {
        val es = tags(ctx)
        if (es.size < 30) return listOf("已记录 ${es.size} / 30 天标签，累计满 30 天后生成本人相关线索（相关 ≠ 因果）")
        val byTag = es.groupBy { it.value }
        val out = mutableListOf<String>()
        byTag.forEach { (code, list) ->
            if (list.size < 5) return@forEach
            val dates = list.map { it.date }.toSet()
            val rhr = dates.mapNotNull { d -> HealthHistory.daily.firstOrNull { it.date == d }?.num("静息心率(次/分)") }
            val sleep = dates.mapNotNull { d -> HealthHistory.daily.firstOrNull { it.date == d }?.num("睡眠时长(分钟)") }
            val baseRhr = HealthHistory.avgLast("静息心率(次/分)", 30)
            val baseSleep = HealthHistory.avgLast("睡眠时长(分钟)", 30)
            val name = TAGS.firstOrNull { it.first == code }?.second ?: code
            if (rhr.size >= 3 && baseRhr != null && rhr.average() > baseRhr + 2) {
                out.add("$name 日（${dates.size} 天）静息心率均值 ${HealthHistory.fmt(rhr.average())} bpm，高于 30 天基线 ${HealthHistory.fmt(baseRhr)}，仅作线索")
            }
            if (sleep.size >= 3 && baseSleep != null && sleep.average() < baseSleep - 20) {
                out.add("$name 日（${dates.size} 天）睡眠均值 ${HealthHistory.fmt(sleep.average() / 60.0)} h，短于基线 ${HealthHistory.fmt(baseSleep / 60.0)} h，仅作线索")
            }
        }
        return if (out.isEmpty()) listOf("累计 ${es.size} 天标签，暂未达到显著个人偏离；继续记录即可") else out.take(6)
    }
}
