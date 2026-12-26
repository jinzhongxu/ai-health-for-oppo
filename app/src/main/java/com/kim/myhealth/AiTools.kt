package com.kim.myhealth

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.round
import kotlin.math.sqrt

/**
 * AI 本地只读工具层（13 个可用 + 1 个运动详情占位）。
 * 设计原则（参考 Anthropic《Writing effective tools for agents》）：
 *  - 少而精：一个 query_metrics 覆盖逐日取数，compare_periods 做区间对比，避免每个字段一个工具；
 *  - 数值与统计全部在端上确定性计算，LLM 只选工具、阅读与解释；
 *  - 返回高信号 JSON（单位、有效样本、缺失日、口径 notes），不返回原始行；
 *  - 所有工具只读、无副作用；统一契约 ok/data/meta/notes 或 ok=false/error{code,message}。
 */
object AiTools {

    private const val TAG = "MyHealthTools"
    private const val MAX_RANGE_DAYS = 120
    private const val MAX_METRICS = 6

    // ---------------- 指标注册表 ----------------

    private enum class MKind { NUM, TIME, TEXT, BODY_NUM }

    private data class MetricDef(
        val key: String,
        val label: String,
        val unit: String,
        val kind: MKind,
        val note: String = "",
    )

    private const val NOTE_DEVICE = "睡眠分期、HRV、血氧、腕温、活动消耗等为设备算法估计或自建趋势指标，非临床测量，也不等于多导睡眠图(PSG)。"
    private const val NOTE_MISSING = "缺失日表示未采集或未同步，不等于 0；不要据此判断当天没有活动或没有睡觉。"
    private const val NOTE_CORR = "同时变化或统计相关不等于因果，不用于疾病预测或诊断。"

    private val metrics: List<MetricDef> = listOf(
        MetricDef("steps", "步数", "步", MKind.NUM, "步数为 OPPO 主表按日汇总；空白日不等于没走路。"),
        MetricDef("sleep_min", "睡眠时长(分钟)", "分钟", MKind.NUM, "睡眠时长为夜间睡眠估计（浅睡+深睡+REM+未分期），不含清醒。"),
        MetricDef("deep_min", "深睡(分钟)", "分钟", MKind.NUM, "深睡/REM/浅睡为设备算法分期估计，非 PSG，只看趋势不看单夜比例。"),
        MetricDef("rem_min", "REM(分钟)", "分钟", MKind.NUM, "深睡/REM/浅睡为设备算法分期估计，非 PSG，只看趋势不看单夜比例。"),
        MetricDef("light_min", "浅睡(分钟)", "分钟", MKind.NUM, "深睡/REM/浅睡为设备算法分期估计，非 PSG，只看趋势不看单夜比例。"),
        MetricDef("sleep_start", "入睡时间", "HH:mm", MKind.TIME, "入睡/醒来时间来自设备睡眠检测，跨零点按睡前日期归属。"),
        MetricDef("sleep_end", "醒来时间", "HH:mm", MKind.TIME, "入睡/醒来时间来自设备睡眠检测。"),
        MetricDef("rhr", "静息心率(次/分)", "bpm", MKind.NUM, "静息心率为设备全天估算，单日受活动、酒精、睡眠、负荷等影响，只看多日趋势。"),
        MetricDef("sleep_hrv", "睡眠HRV均值(ms)", "ms", MKind.NUM, "HRV 只与本人基线比；不同 HRV 指标（RMSSD/SDNN）测量时长不同不可互换，也不套用人群常模。"),
        MetricDef("day_hrv", "全天HRV均值(ms)", "ms", MKind.NUM, "HRV 只与本人基线比；不同 HRV 指标不可互换，单日波动常见。"),
        MetricDef("spo2_min", "血氧下限(%)", "%", MKind.NUM, "血氧为腕式光学估算，受佩戴与灌注影响，不作低氧血症诊断。"),
        MetricDef("wrist_temp", "手腕温度(℃)", "℃", MKind.NUM, "手腕温度是相对个人基线的偏差（℃），不是临床体温；>+0.6℃ 且伴不适需建议就医。"),
        MetricDef("sleep_resp_rate", "睡眠呼吸率(次/分)", "次/分", MKind.TEXT, "睡眠呼吸率为设备估计区间文本，无独立临床意义。"),
        MetricDef("sleep_baseline_hr", "睡眠基准心率(次/分)", "bpm", MKind.NUM, "睡眠基准心率为设备估计，仅作个人趋势。"),
        MetricDef("sleep_score", "睡眠质量评分", "分", MKind.NUM, "睡眠评分为 OPPO 设备算法自建评分，不是临床量表。"),
        MetricDef("sleep_quality_pct", "睡眠质量百分位(%)", "%", MKind.NUM, "百分位为设备人群参考，不是健康诊断。"),
        MetricDef("mental_pct", "身心状态百分位(%)", "%", MKind.NUM, "身心状态为 OPPO 算法估计，仅作趋势线索。"),
        MetricDef("exercise_min", "运动时长(分钟)", "分钟", MKind.NUM, "运动时长来自 OPPO 主表或 Health Connect 运动汇总；空白=未记录。"),
        MetricDef("exercise_count", "运动次数", "次", MKind.NUM, "运动次数来自 OPPO 主表或 Health Connect 运动汇总；空白=未记录。"),
        MetricDef("active_kcal", "活动消耗(千卡)", "kcal", MKind.NUM, "活动消耗为设备估算，不用于精确进食换算。"),
        MetricDef("phone_min", "手机使用时长(分钟)", "分钟", MKind.NUM, "手机使用时长为 OPPO 设备记录，仅作行为线索。"),
        MetricDef("weight_kg", "体重(kg)", "kg", MKind.BODY_NUM, "体成分来自米家体脂秤 BIA，为算法估算，受水合/进食/运动影响；看 7 日趋势不看单日。"),
        MetricDef("body_fat_pct", "体脂率(%)", "%", MKind.BODY_NUM, "体脂率为 BIA 估算，不用于诊断肥胖；看多周趋势。"),
        MetricDef("muscle_kg", "肌肉量(kg)", "kg", MKind.BODY_NUM, "肌肉量为 BIA 估算，受水合与测量条件影响，看趋势。"),
        MetricDef("visceral_fat", "内脏脂肪等级", "级", MKind.BODY_NUM, "内脏脂肪等级为 BIA 估算，不是影像学测量。"),
    )

    private fun metric(key: String): MetricDef? = metrics.firstOrNull { it.key == key.trim().lowercase() }

    private fun metricHelp(): String = metrics.joinToString("、") { "${it.key}=${it.label.replace(Regex("\\(.*\\)"), "")}" }

    // ---------------- 工具规格（OpenAI tools 格式） ----------------

    private fun strProp(desc: String, enum: List<String>? = null): JSONObject = JSONObject().apply {
        put("type", "string")
        put("description", desc)
        if (enum != null) put("enum", JSONArray(enum))
    }

    private fun intProp(desc: String, min: Int? = null, max: Int? = null): JSONObject = JSONObject().apply {
        put("type", "integer")
        put("description", desc)
        if (min != null) put("minimum", min)
        if (max != null) put("maximum", max)
    }

    private fun arrProp(desc: String, items: JSONObject): JSONObject = JSONObject().apply {
        put("type", "array")
        put("description", desc)
        put("items", items)
    }

    private fun schema(vararg props: Pair<String, JSONObject>, required: List<String> = emptyList()): JSONObject {
        val p = JSONObject()
        props.forEach { (k, v) -> p.put(k, v) }
        return JSONObject().put("type", "object").put("properties", p).put("required", JSONArray(required))
    }

    private fun fn(name: String, desc: String, parameters: JSONObject, strict: Boolean = false): JSONObject =
        JSONObject().apply {
            put("type", "function")
            put(
                "function",
                JSONObject().put("name", name).put("description", desc).put("parameters", parameters),
            )
        }

    private fun specs(): List<Pair<String, JSONObject>> = listOf(
        "get_profile" to fn(
            "get_profile",
            "读取用户个人档案：性别、年龄、身高、目标体重、运动目的（保持健康/减脂塑形/改善睡眠/增强体能），以及最新体重、BMI 估算、Mifflin-St Jeor 基础代谢估算、距目标体重差值。用户询问减脂/增肌/计划/目标相关内容前应先调用，用于调整建议侧重点。无参数；未填写的字段返回 null，不得推断。档案与估算值仅用于个性化解释，不是诊断或能量处方。",
            schema(),
        ),
        "get_data_inventory" to fn(
            "get_data_inventory",
            "列出本地当前有哪些健康数据以及覆盖情况：主表日期范围、近 30 天各指标的有效天数与最后日期、运动记录条数与最新日期、体成分记录数与最新测量、以及明确不可用的数据（VO2max、血压、血糖、饮食、腰围）。运动逐点详情不在此列：需要时用 get_workout_detail 按需下载。用户问题含糊（如「最近状态怎么样」）或不确定某项数据有没有时，先调用本工具，再决定取哪些数据。空白/缺失表示未采集或未同步，不等于 0。",
            schema(),
        ),
        "get_red_flags" to fn(
            "get_red_flags",
            "检查确定性红线与数据缺口：近 7 天血氧下限 <90%、静息心率 ≥100 bpm、手腕温度偏差 >+0.6℃、睡眠呼吸暂停评估提示异常等，并返回档案/数据缺口列表。当用户描述不适、询问是否需要就医、或你准备给运动/恢复建议前调用。返回 flags 为空只表示本地数据未触发阈值，不等于排除疾病；命中时须建议及时就医，不得做诊断。",
            schema(),
        ),
        "query_metrics" to fn(
            "query_metrics",
            "按日期范围返回 1–6 个指标（及可选全部）的逐日值，用于回答「某几天/某段时间的具体数字」类问题。" +
                "参数 metrics 用英文键：" + metricHelp() + "。" +
                "start/end 为 yyyy-MM-dd（缺省为最近 14 天，单次最多 ${MAX_RANGE_DAYS} 天）。" +
                "返回每个指标有值的日期→数值映射、缺失日列表；缺失日未采集不等于 0。数值来自本地主表/Health Connect 汇总，不要自行补 0 或换算。",
            schema(
                "metrics" to arrProp("指标英文键列表，最多 $MAX_METRICS 个，如 [\"sleep_min\",\"rhr\"]", strProp("指标键")),
                "start" to strProp("开始日期 yyyy-MM-dd（含）"),
                "end" to strProp("结束日期 yyyy-MM-dd（含），缺省今天"),
                required = listOf("metrics"),
            ),
        ),
        "compare_periods" to fn(
            "compare_periods",
            "比较两个时间窗口的数值指标均值：可传 days（最近 N 天 vs 之前 N 天，N 1–60，默认 7），或显式 current_start/current_end/previous_start/previous_end。" +
                "返回每个指标的当前均值、对比均值、差值、变化百分比及两个窗口各自的有效天数 n。用于「比上周怎么样」「最近 7 天 vs 前 7 天」「这个月变化」类问题。" +
                "只均值对比、不做显著性检验；相关不等于因果；有效天数少于 2 时不要下结论。",
            schema(
                "metrics" to arrProp("数值指标英文键列表（仅数值型，最多 $MAX_METRICS 个）", strProp("指标键")),
                "days" to intProp("窗口天数 N：最近 N 天 vs 之前 N 天", 1, 60),
                "current_start" to strProp("当前窗口开始 yyyy-MM-dd"),
                "current_end" to strProp("当前窗口结束 yyyy-MM-dd"),
                "previous_start" to strProp("对比窗口开始 yyyy-MM-dd"),
                "previous_end" to strProp("对比窗口结束 yyyy-MM-dd"),
                required = listOf("metrics"),
            ),
        ),
        "get_sleep" to fn(
            "get_sleep",
            "读取睡眠：最近一夜（或指定 date 那一夜，按醒来日归属）的入睡/醒来时间、总时长、深睡/REM/浅睡分钟、睡眠 HRV、呼吸暂停评估、睡眠评分/百分位等；以及最近 days 夜（默认 7，1–30）的时长与作息规律性（入睡/醒来均值与标准差、平均分期、有分期夜数）。" +
                "睡眠分期与评分是设备算法估计、非 PSG；看多夜趋势与规律性，不要解读单夜分期比例或诊断睡眠障碍。缺失字段返回 null 而不是 0。",
            schema(
                "days" to intProp("趋势回看夜数 1–30，默认 7", 1, 30),
                "date" to strProp("指定某一夜 yyyy-MM-dd（缺省取最近有睡眠数据的夜晚）"),
            ),
        ),
        "get_recovery" to fn(
            "get_recovery",
            "返回本地自建恢复分（0–100）及其透明因子：HRV、静息心率、睡眠时长、手腕温度各自相对个人 30 天基线的分值、权重与文字说明，以及综合等级与主要原因（如「HRV 低于平时水平」）。可传 date（yyyy-MM-dd，缺省取最近有数据的日期）。" +
                "这是个人趋势指标，不是医疗评估或经临床验证的算法；单日波动常见，须结合 3–5 日趋势与其他工具。",
            schema("date" to strProp("日期 yyyy-MM-dd（缺省取最近有数据的日期）")),
        ),
        "get_vitals" to fn(
            "get_vitals",
            "汇总近期生命征象与状态：睡眠 HRV、全天 HRV、静息心率、血氧下限、手腕温度偏差、睡眠基准心率、睡眠质量百分位、身心状态百分位的最近值、近期均值、30 天基线、相对 30 天偏离百分比与范围；以及最新运动准备度/身心状态文字/呼吸暂停评估。" +
                "参数 days 为近期窗口（默认 14，7–30）。HRV 只与本人基线比，不可与 SDNN/rMSSD 人群常模互换；腕温不是临床体温；单日波动常见，看多日趋势。",
            schema("days" to intProp("近期窗口天数 7–30，默认 14", 7, 30)),
        ),
        "list_workouts" to fn(
            "list_workouts",
            "列出 OPPO 健康同步到本地的运动概要（不含逐点曲线/GPS）：日期与开始时间、项目名、sportMode、时长、距离、消耗、平均/最高心率、平均/最佳配速（分/km）、平均步频、步数、爬升。" +
                "可按 days（默认 30）、sport 关键词（如 跑/骑/走/游泳/力量）、最短时长筛选，按时间倒序最多返回 limit 条（默认 20，最大 50）。" +
                "用于「最近练了什么」「最近几次跑步」或定位某次运动（拿到 version 后再调 get_workout）。空白日不等于没运动，可能未同步。",
            schema(
                "days" to intProp("回看天数 1–365，默认 30", 1, 365),
                "sport" to strProp("项目关键词过滤，如 跑、骑、走、游泳、力量"),
                "limit" to intProp("最多返回条数 1–50，默认 20", 1, 50),
                "min_duration_min" to intProp("最短时长（分钟）过滤"),
            ),
        ),
        "get_workout" to fn(
            "get_workout",
            "读取单次运动的概要详情并做确定性派生：时长/距离/配速/心率/步频/消耗/爬升，按年龄估算最大心率与平均心率百分比（估算）、同项目历史对比（同项目配速分位、最近 5 次同项目平均配速差）。" +
                "用 version（从 list_workouts 获得）或 date（yyyy-MM-dd，可加 sport 关键词）定位；都不传则取最新一次。只含概要，无逐点心率曲线/分段/跑姿/GPS——需要这些时调 get_workout_detail。心率强度只是估算，不能当精确阈值。",
            schema(
                "version" to strProp("运动记录版本号（来自 list_workouts）"),
                "date" to strProp("运动开始日期 yyyy-MM-dd"),
                "sport" to strProp("项目关键词（与 date 合用可缩小范围）"),
            ),
        ),
        "get_workout_detail" to fn(
            "get_workout_detail",
            "读取单次运动的逐点详情：按需从 OPPO 健康云端下载并解密该次运动的详情文件（已缓存则直接读取），返回 summary（均值/极值等）、curves（按时间聚合的心率/配速/步频/海拔/距离，跑步还含触地时间/垂直振幅/左右平衡/垂直步幅比/跑力）、splits（默认每公里分段：时长/距离/配速/平均与最高心率/步频/步幅/爬升）和 gps 轨迹摘要。" +
                "首次请求需要此构建已配置 OPPO 云端并导入凭证，可能需要几秒；之后走本地缓存。" +
                "用 version（来自 list_workouts）或 date（yyyy-MM-dd，可加 sport 关键词）定位；都不传则取最新一次。" +
                "若返回 ok=false（NOT_AVAILABLE/FAILED 等），只能基于 get_workout 的概要分析，并如实说明缺少逐点详情，严禁编造曲线、分段配速或跑姿数值。",
            schema(
                "version" to strProp("运动记录版本号（可选）"),
                "date" to strProp("运动开始日期 yyyy-MM-dd（可选）"),
                "sport" to strProp("项目关键词（与 date 合用可缩小范围，可选）"),
            ),
        ),
        "get_body_composition" to fn(
            "get_body_composition",
            "读取米家体重秤/体脂秤的测量：最新体重及（体脂秤提供的）体脂率、脂肪量、肌肉量、骨骼肌、体水分、内脏脂肪、基础代谢、身体年龄、身体评分、身体类型，以及窗口内体重/体脂变化与 7 日 EMA 体重、目标体重差值。体重秤缺失的 BIA 字段为 null。" +
                "参数 days（默认 30，1–365）决定趋势窗口。BIA 为估算，受水合/进食/运动影响；只看多日趋势、不解读单日波动，不用于诊断肥胖。",
            schema("days" to intProp("趋势窗口天数 1–365，默认 30", 1, 365)),
        ),
        "search_evidence" to fn(
            "search_evidence",
            "检索本地循证证据库（30 篇 P0 精简文献）：按 id 精确取一条（传 id），或按关键词/主题检索（传 query 与/或 topic，返回最多 8 条），都不传则返回完整目录。" +
                "每条含 id、source（作者·期刊年份）、year、level（A/B/C）、claim（一句主张）、limit（不可外推的边界）、topics、doi。" +
                "回答中要解释机制、指标含义或引用研究时，必须先调用本工具；只有这里返回过的 id 才能写进证据卡，找不到就直说没有对应文献，禁止自拟文献名、作者、年份、DOI。",
            schema(
                "id" to strProp("文献 id，精确读取一条（如 sletten2023）"),
                "query" to strProp("检索词（中文或英文），如 睡眠规律 步数 HRV"),
                "topic" to strProp("主题标签之一：sleep/hrv/load/activity/body/intensity/biomechanics/device/energy/prescription/recovery"),
            ),
        ),
        "get_playbook" to fn(
            "get_playbook",
            "读取一个可选的本地分析框架（playbook）：topic 取 recovery（恢复与睡眠复盘）、load（训练负荷与周计划）、workout（单次运动复盘），或省略 topic 查看全部主题与适用场景。" +
                "框架包含建议查看的数据、必须检查的边界、输出结构与禁止项以及相关证据 id。它只是可选提示，不是固定流程：可以只取需要的步骤，也可按问题自由组合工具；所有数值仍必须来自工具返回。",
            schema("topic" to strProp("recovery | load | workout；省略则返回主题列表")),
        ),
    )

    /** OpenAI tools 数组。 */
    fun toolsJson(): JSONArray = JSONArray().also { arr -> specs().forEach { arr.put(it.second) } }

    private val displayNames: Map<String, String> = mapOf(
        "get_profile" to "档案",
        "get_data_inventory" to "数据清单",
        "get_red_flags" to "红线检查",
        "query_metrics" to "逐日指标",
        "compare_periods" to "区间对比",
        "get_sleep" to "睡眠",
        "get_recovery" to "恢复",
        "get_vitals" to "生命征象",
        "list_workouts" to "运动列表",
        "get_workout" to "单次运动",
        "get_workout_detail" to "运动逐点详情",
        "get_body_composition" to "体成分",
        "search_evidence" to "证据库",
        "get_playbook" to "分析框架",
    )

    fun displayName(tool: String): String = displayNames[tool] ?: tool

    // ---------------- 执行入口 ----------------

    /** 解析模型给的参数串并执行；永不抛异常，失败也返回结构化 JSON 让模型自行改错或如实说明。 */
    fun executeRaw(context: Context, name: String, argsJson: String): String {
        val args = if (argsJson.isBlank()) JSONObject() else runCatching { JSONObject(argsJson) }.getOrElse {
            return fail("BAD_ARG", "参数不是合法 JSON 对象：${it.message?.take(160)}", softNotes())
        }
        return execute(context, name, args)
    }

    fun execute(context: Context, name: String, args: JSONObject): String {
        return try {
            runCatching { HealthHistory.load(context) }
            runCatching { SportRecords.load(context) }
            when (name) {
                "get_profile" -> getProfile(context)
                "get_data_inventory" -> getDataInventory(context)
                "get_red_flags" -> getRedFlags(context)
                "query_metrics" -> queryMetrics(context, args)
                "compare_periods" -> comparePeriods(context, args)
                "get_sleep" -> getSleep(context, args)
                "get_recovery" -> getRecovery(context, args)
                "get_vitals" -> getVitals(context, args)
                "list_workouts" -> listWorkouts(args)
                "get_workout" -> getWorkout(context, args)
                "get_workout_detail" -> getWorkoutDetail(context, args)
                "get_body_composition" -> getBodyComposition(context, args)
                "search_evidence" -> searchEvidence(context, args)
                "get_playbook" -> getPlaybook(context, args)
                else -> fail("BAD_ARG", "未知工具：$name。可用工具：${specs().joinToString("、") { it.first }}", softNotes())
            }
        } catch (e: Exception) {
            Log.w(TAG, "tool $name failed: ${e.message}")
            fail("INTERNAL", "工具 $name 执行失败：${e.message?.take(160) ?: e.javaClass.simpleName}", softNotes())
        }
    }

    private fun softNotes(): List<String> = listOf(NOTE_DEVICE, NOTE_MISSING)

    // ---------------- 结果封装 ----------------

    private fun ok(data: Any?, notes: List<String> = emptyList(), meta: JSONObject? = null): String {
        val o = JSONObject().put("ok", true)
        o.put("data", data ?: JSONObject())
        if (meta != null) o.put("meta", meta)
        if (notes.isNotEmpty()) o.put("notes", JSONArray(notes.distinct()))
        return o.toString()
    }

    private fun fail(
        code: String,
        message: String,
        notes: List<String> = emptyList(),
        data: JSONObject? = null,
    ): String {
        val o = JSONObject().put("ok", false)
        o.put("error", JSONObject().put("code", code).put("message", message))
        if (data != null) o.put("data", data)
        if (notes.isNotEmpty()) o.put("notes", JSONArray(notes.distinct()))
        return o.toString()
    }

    private fun meta(context: Context, source: String, n: Int? = null, unit: String? = null): JSONObject =
        JSONObject().apply {
            put("as_of", today().toString())
            put("source", source)
            if (n != null) put("n", n)
            if (unit != null) put("unit", unit)
            put("profile", ProfileStore.load(context).summary)
        }

    private fun round1(v: Double): Double = round(v * 10.0) / 10.0

    private fun numOut(v: Double?): Any {
        if (v == null || v.isNaN() || v.isInfinite()) return JSONObject.NULL
        val r = round1(v)
        return if (r == kotlin.math.floor(r) && kotlin.math.abs(r) < 1e15) r.toLong() else r
    }

    private fun JSONObject.putN(key: String, v: Double?): JSONObject = put(key, numOut(v))

    private fun JSONObject.putStrOrNull(key: String, v: String?): JSONObject =
        put(key, v?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)

    private fun today(): LocalDate = LocalDate.now(ZoneId.systemDefault())

    private fun dateOf(epochMs: Long): LocalDate =
        java.time.Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate()

    private fun clockOf(epochMs: Long): String =
        java.time.Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

    private fun parseDate(raw: String?): LocalDate? = runCatching { LocalDate.parse(raw!!.trim()) }.getOrNull()

    private fun JSONObject.strArg(key: String): String? {
        val v = opt(key) ?: return null
        if (v == JSONObject.NULL) return null
        val s = v.toString().trim()
        return s.takeIf { it.isNotEmpty() && !it.equals("null", true) }
    }

    private fun JSONObject.listArg(key: String): List<String> {
        val v = opt(key) ?: return emptyList()
        return when (v) {
            is JSONArray -> (0 until v.length()).mapNotNull { i ->
                v.opt(i)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            }
            is String -> v.split(',', '，', '、', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }
            else -> emptyList()
        }
    }

    private fun JSONObject.doubleArg(key: String): Double? {
        val v = opt(key) ?: return null
        if (v == JSONObject.NULL) return null
        return v.toString().toDoubleOrNull()
    }

    private fun JSONObject.intArg(key: String): Int? {
        val d = doubleArg(key) ?: return null
        return d.toInt()
    }

    private fun dailyByDate(): Map<String, HealthHistory.Daily> = HealthHistory.daily.associateBy { it.date }

    /** 体成分按日取最后一次测量（体重/体脂/肌肉等）。 */
    private fun bodyByDate(): Map<String, HealthHistory.Body> {
        val out = LinkedHashMap<String, HealthHistory.Body>()
        HealthHistory.body.forEach { if (it.date.isNotBlank()) out[it.date] = it }
        return out
    }

    private fun MetricDef.kindIsNumeric(): Boolean = kind == MKind.NUM || kind == MKind.BODY_NUM

    private fun valueOf(
        def: MetricDef,
        date: String,
        daily: Map<String, HealthHistory.Daily>,
        body: Map<String, HealthHistory.Body>,
    ): Any? {
        return when (def.kind) {
            MKind.NUM -> daily[date]?.num(def.label)
            MKind.BODY_NUM -> body[date]?.num(def.label)
            MKind.TIME, MKind.TEXT -> daily[date]?.str(def.label)?.takeIf { it.isNotBlank() }
        }
    }

    // ---------------- 工具实现 ----------------

    private fun getProfile(context: Context): String {
        val p = ProfileStore.load(context)
        val latestBody = HealthHistory.body.lastOrNull()
        val weight = latestBody?.num("体重(kg)") ?: HealthHistory.latestWeightKg()
        val data = JSONObject()
            .putStrOrNull("gender", p.gender)
            .put("age", p.age ?: JSONObject.NULL)
            .putN("height_cm", p.heightCm)
            .putN("target_weight_kg", p.targetWeightKg)
            .putStrOrNull("activity_goal", p.activityGoal)
            .put("profile_complete", p.isComplete)
            .putStrOrNull("latest_weight_date", latestBody?.date)
            .putN("latest_weight_kg", weight)
            .putN("weight_to_target_kg", p.weightToTargetKg(weight))
            .putN("bmi_estimate", p.bmi(weight))
            .putN("bmr_estimate_kcal", p.bmrKcal(weight))
        val notes = listOf(
            "年龄/性别/身高/目标体重/运动目的来自用户档案；未填写字段为 null，不得猜测或推断。",
            "BMI 由身高与最近体重估算，BMR 按 Mifflin-St Jeor 公式估算，均为估算而非实测，不用于精确热量处方或诊断。",
            "运动目的只决定建议侧重点（保持健康/减脂塑形/改善睡眠/增强体能）；目标未设置时不要假设用户想减重。",
        )
        return ok(data, notes, meta(context, "ProfileStore + 最新体成分"))
    }

    private fun getDataInventory(context: Context): String {
        val t = today()
        val daily = HealthHistory.daily
        val dMap = daily.associateBy { it.date }
        val bMap = bodyByDate()
        val from30 = t.minusDays(29).toString()
        val coverage = JSONObject()
        val missing30 = JSONArray()
        val keys = listOf(
            "steps", "sleep_min", "deep_min", "rem_min", "light_min", "sleep_start", "sleep_end",
            "rhr", "sleep_hrv", "day_hrv", "spo2_min", "wrist_temp", "sleep_resp_rate",
            "sleep_score", "sleep_quality_pct", "mental_pct", "exercise_min", "exercise_count",
            "active_kcal", "phone_min", "weight_kg", "body_fat_pct",
        )
        keys.forEach { key ->
            val def = metric(key) ?: return@forEach
            var count = 0
            var last: String? = null
            daily.forEach { row -> if (valueOf(def, row.date, dMap, bMap) != null) last = row.date }
            var d = t.minusDays(29)
            while (!d.isAfter(t)) {
                if (valueOf(def, d.toString(), dMap, bMap) != null) count++
                d = d.plusDays(1)
            }
            if (count > 0) {
                coverage.put(key, JSONObject().put("days_30d", count).put("last_date", last ?: JSONObject.NULL))
            } else {
                missing30.put(key)
            }
        }
        // 补：30 天窗外的更早历史是否存在（例如更早的体成分/睡眠）
        val sport = SportRecords.all
        val data = JSONObject()
            .put("today", t.toString())
            .put("daily", JSONObject()
                .put("days", daily.size)
                .put("start", daily.firstOrNull()?.date ?: JSONObject.NULL)
                .put("end", daily.lastOrNull()?.date ?: JSONObject.NULL))
            .put("sports", JSONObject()
                .put("count", sport.size)
                .put("earliest_date", sport.lastOrNull()?.let { dateOf(it.startTs).toString() } ?: JSONObject.NULL)
                .put("latest_date", sport.firstOrNull()?.let { dateOf(it.startTs).toString() } ?: JSONObject.NULL))
            .put("body", JSONObject()
                .put("count", HealthHistory.body.size)
                .put("latest_measurement", HealthHistory.body.lastOrNull()?.time ?: JSONObject.NULL))
            .put("hc_fallback_enabled", HealthHistory.hcFallbackEnabled)
            .put("coverage_last_30d", coverage)
            .put("missing_last_30d", missing30)
            .put("not_available", JSONArray(listOf(
                "VO2max、血压、血糖（本工具层未提供）",
                "饮食摄入与腰围实测（本地无记录）",
            )))
        val notes = listOf(
            NOTE_MISSING,
            "coverage_last_30d 只统计最近 30 天内至少有一条记录的指标；缺失项在 missing_last_30d。数据来自 OPPO 主表/云端缓存、米家体脂秤与 Health Connect 兜底。",
        )
        return ok(data, notes, meta(context, "HealthHistory + SportRecords"))
    }

    private fun getRedFlags(context: Context): String {
        val t = today()
        val from = t.minusDays(6).toString()
        val flags = JSONArray()
        val dMap = dailyByDate()
        HealthHistory.daily.filter { it.date >= from && it.date <= t.toString() }.forEach { r ->
            r.num("血氧下限(%)")?.let { if (it < 90) flags.put("${r.date} 血氧下限 ${round1(it)}%（<90%）") }
            r.num("静息心率(次/分)")?.let { if (it >= 100) flags.put("${r.date} 静息心率 ${round1(it)} bpm（≥100）") }
            r.num("手腕温度(℃)")?.let { if (it > 0.6) flags.put("${r.date} 手腕温度偏差 +${round1(it)}℃（>+0.6℃）") }
            val apnea = r.str("睡眠呼吸暂停评估")
            if (apnea.contains("重度") || apnea.contains("中重度") || apnea.contains("中度")) {
                flags.put("${r.date} 睡眠呼吸暂停评估：$apnea")
            }
        }
        val p = ProfileStore.load(context)
        val gaps = JSONArray()
        if (!p.isComplete) gaps.put("个人档案（性别/出生日期/身高）未完整填写")
        if (p.targetWeightKg == null) gaps.put("目标体重未设置")
        if (p.activityGoal.isBlank()) gaps.put("运动目的未设置")
        val recent = HealthHistory.daily.filter { it.date >= from && it.date <= t.toString() }
        if (recent.none { it.num("深睡(分钟)") != null || it.num("REM(分钟)") != null }) gaps.put("最近 7 天无睡眠分期数据（深睡/REM/浅睡）")
        if (recent.none { it.num("步数") != null }) gaps.put("最近 7 天无步数记录")
        if (recent.none { it.num("睡眠HRV均值(ms)") != null }) gaps.put("最近 7 天无睡眠 HRV")
        if (recent.none { it.num("手腕温度(℃)") != null }) gaps.put("最近 7 天无手腕温度")
        gaps.put("饮食摄入与腰围实测（本地无记录）")
        val data = JSONObject()
            .put("window", "$from ~ $t")
            .put("flags", flags)
            .put("data_gaps", gaps)
        val notes = listOf(
            "红线为确定性阈值检查（血氧 <90%、静息心率 ≥100 bpm、腕温偏差 >+0.6℃、呼吸暂停评估提示中重度）；命中只作就医提示，不是诊断。",
            "flags 为空只表示最近 7 天本地数据未触发阈值，无提示 ≠ 已排除疾病。",
            "出现胸痛、晕厥、持续气促、血氧持续 <90% 或症状持续/加重时，应直接建议及时就医或联系急救（紧急情况不要等待 AI 回复）。",
        )
        return ok(data, notes, meta(context, "HealthHistory 近 7 天"))
    }

    private fun queryMetrics(context: Context, args: JSONObject): String {
        val rawKeys = args.listArg("metrics").map { it.trim().lowercase() }.distinct()
        if (rawKeys.isEmpty()) return fail("BAD_ARG", "缺少 metrics 参数；可用键：${metricHelp()}", softNotes())
        if (rawKeys.size > MAX_METRICS) return fail("BAD_ARG", "一次最多查询 $MAX_METRICS 个指标，请分次调用", softNotes())
        val defs = rawKeys.map { key -> metric(key) ?: return fail("BAD_ARG", "未知指标键：$key。可用键：${metricHelp()}", softNotes()) }
        val rawStart = args.strArg("start")
        val rawEnd = args.strArg("end")
        val parsedStart = rawStart?.let { parseDate(it) }
        val parsedEnd = rawEnd?.let { parseDate(it) }
        if (rawStart != null && parsedStart == null) return fail("BAD_ARG", "start 不是合法日期（需 yyyy-MM-dd）：$rawStart", softNotes())
        if (rawEnd != null && parsedEnd == null) return fail("BAD_ARG", "end 不是合法日期（需 yyyy-MM-dd）：$rawEnd", softNotes())
        val end = parsedEnd ?: today()
        val start = parsedStart ?: end.minusDays(13)
        if (start.isAfter(end)) return fail("BAD_ARG", "start（$start）晚于 end（$end）", softNotes())
        val days = ChronoUnit.DAYS.between(start, end) + 1
        if (days > MAX_RANGE_DAYS) return fail("RANGE_TOO_LARGE", "查询范围 $days 天超过上限 $MAX_RANGE_DAYS 天，请缩小日期范围或分段查询", softNotes())

        val dMap = dailyByDate()
        val bMap = bodyByDate()
        val outMetrics = JSONObject()
        val noteSet = LinkedHashSet<String>()
        defs.forEach { def ->
            val values = JSONObject()
            val missing = mutableListOf<String>()
            var d = start
            while (!d.isAfter(end)) {
                val ds = d.toString()
                val v = valueOf(def, ds, dMap, bMap)
                if (v == null) {
                    missing.add(ds)
                } else {
                    when (v) {
                        is Double -> values.put(ds, numOut(v))
                        else -> values.put(ds, v.toString())
                    }
                }
                d = d.plusDays(1)
            }
            val m = JSONObject()
                .put("label", def.label)
                .put("unit", def.unit)
                .put("values", values)
            if (missing.size <= 31) {
                m.put("missing_days", JSONArray(missing))
            } else {
                m.put("missing_count", missing.size)
                m.put("missing_sample", JSONArray(missing.take(10) + missing.takeLast(10)))
            }
            outMetrics.put(def.key, m)
            if (def.note.isNotBlank()) noteSet.add(def.note)
        }
        val data = JSONObject()
            .put("start", start.toString())
            .put("end", end.toString())
            .put("days", days)
            .put("metrics", outMetrics)
        val notes = listOf(NOTE_MISSING) + noteSet + NOTE_DEVICE
        return ok(data, notes, meta(context, "HealthHistory 逐日", n = days.toInt()))
    }

    private fun windowAvg(
        def: MetricDef,
        start: LocalDate,
        end: LocalDate,
        dMap: Map<String, HealthHistory.Daily>,
        bMap: Map<String, HealthHistory.Body>,
    ): Pair<Double?, Int> {
        var sum = 0.0
        var n = 0
        var d = start
        while (!d.isAfter(end)) {
            val v = valueOf(def, d.toString(), dMap, bMap)
            if (v is Double) {
                sum += v
                n++
            }
            d = d.plusDays(1)
        }
        return (if (n > 0) round1(sum / n) else null) to n
    }

    private fun comparePeriods(context: Context, args: JSONObject): String {
        val rawKeys = args.listArg("metrics").map { it.trim().lowercase() }.distinct()
        if (rawKeys.isEmpty()) return fail("BAD_ARG", "缺少 metrics 参数；可用数值键：${metrics.filter { it.kindIsNumeric() }.joinToString("、") { it.key }}", softNotes())
        if (rawKeys.size > MAX_METRICS) return fail("BAD_ARG", "一次最多对比 $MAX_METRICS 个指标", softNotes())
        val defs = rawKeys.map { key ->
            val def = metric(key) ?: return fail("BAD_ARG", "未知指标键：$key", softNotes())
            if (!def.kindIsNumeric()) return fail("BAD_ARG", "指标 $key 不是数值型，无法做均值对比（可改用 query_metrics 或 get_sleep）", softNotes())
            def
        }
        val t = today()
        val curStart: LocalDate
        val curEnd: LocalDate
        val prevStart: LocalDate
        val prevEnd: LocalDate
        val explicit = listOf("current_start", "current_end", "previous_start", "previous_end").any { args.strArg(it) != null }
        if (explicit) {
            curStart = parseDate(args.strArg("current_start")) ?: return fail("BAD_ARG", "current_start 缺失或不是合法日期（yyyy-MM-dd）", softNotes())
            curEnd = parseDate(args.strArg("current_end")) ?: return fail("BAD_ARG", "current_end 缺失或不是合法日期（yyyy-MM-dd）", softNotes())
            prevStart = parseDate(args.strArg("previous_start")) ?: return fail("BAD_ARG", "previous_start 缺失或不是合法日期（yyyy-MM-dd）", softNotes())
            prevEnd = parseDate(args.strArg("previous_end")) ?: return fail("BAD_ARG", "previous_end 缺失或不是合法日期（yyyy-MM-dd）", softNotes())
            if (curStart.isAfter(curEnd) || prevStart.isAfter(prevEnd)) return fail("BAD_ARG", "窗口开始日期晚于结束日期", softNotes())
            val span = maxOf(ChronoUnit.DAYS.between(curStart, curEnd), ChronoUnit.DAYS.between(prevStart, prevEnd)) + 1
            if (span > MAX_RANGE_DAYS) return fail("RANGE_TOO_LARGE", "单个窗口超过 $MAX_RANGE_DAYS 天，请缩小范围", softNotes())
        } else {
            val days = (args.intArg("days") ?: 7).coerceIn(1, 60)
            curEnd = t
            curStart = t.minusDays((days - 1).toLong())
            prevEnd = curStart.minusDays(1)
            prevStart = prevEnd.minusDays((days - 1).toLong())
        }
        val dMap = dailyByDate()
        val bMap = bodyByDate()
        val out = JSONObject()
        val noteSet = LinkedHashSet<String>()
        defs.forEach { def ->
            val (curAvg, curN) = windowAvg(def, curStart, curEnd, dMap, bMap)
            val (prevAvg, prevN) = windowAvg(def, prevStart, prevEnd, dMap, bMap)
            val diff = if (curAvg != null && prevAvg != null) round1(curAvg - prevAvg) else null
            val pct = if (diff != null && prevAvg != null && prevAvg != 0.0) round1(diff / prevAvg * 100.0) else null
            val m = JSONObject()
                .put("label", def.label)
                .put("unit", def.unit)
                .putN("current_avg", curAvg)
                .put("current_n", curN)
                .putN("previous_avg", prevAvg)
                .put("previous_n", prevN)
                .putN("diff", diff)
                .putN("pct", pct)
            out.put(def.key, m)
            if (def.note.isNotBlank()) noteSet.add(def.note)
        }
        val data = JSONObject()
            .put("current", JSONObject().put("start", curStart.toString()).put("end", curEnd.toString()))
            .put("previous", JSONObject().put("start", prevStart.toString()).put("end", prevEnd.toString()))
            .put("metrics", out)
        val notes = listOf(
            "各指标只在有记录的日子上求均值，n 为窗口内有效天数；n 很小（如 <2）时不要下趋势结论。",
            "这是描述性对比，不是显著性检验，也不控制其他变量；相关≠因果。",
        ) + noteSet + NOTE_DEVICE
        return ok(data, notes, meta(context, "HealthHistory 两窗口对比"))
    }

    private fun getSleep(context: Context, args: JSONObject): String {
        val days = (args.intArg("days") ?: 7).coerceIn(1, 30)
        val t = today()
        val dMap = dailyByDate()
        val sleepKeys = listOf("睡眠时长(分钟)", "入睡时间", "醒来时间", "深睡(分钟)", "REM(分钟)", "浅睡(分钟)")
        fun hasSleep(row: HealthHistory.Daily?): Boolean = row != null && sleepKeys.any { row.has(it) }
        val wanted = args.strArg("date")?.let {
            parseDate(it) ?: return fail("BAD_ARG", "date 不是合法日期（yyyy-MM-dd）：$it", softNotes())
        }
        val nightsWithData = HealthHistory.daily.filter { it.date <= t.toString() && hasSleep(it) }
        val latestRow: HealthHistory.Daily
        if (wanted != null) {
            val row = dMap[wanted.toString()]
            if (row == null || !hasSleep(row)) {
                return fail(
                    "NO_DATA",
                    "本地没有 $wanted 的睡眠记录；最近有睡眠数据的日期：${nightsWithData.lastOrNull()?.date ?: "无"}",
                    listOf("可用 get_data_inventory 或 get_sleep(days=14) 查看有数据的夜晚。"),
                )
            }
            latestRow = row
        } else {
            latestRow = nightsWithData.lastOrNull()
                ?: return fail("NO_DATA", "本地没有任何睡眠记录（可能尚未同步）。", softNotes())
        }
        fun nightJson(r: HealthHistory.Daily): JSONObject = JSONObject().apply {
            put("date", r.date)
            put("total_min", if (r.num("睡眠时长(分钟)") != null) numOut(r.num("睡眠时长(分钟)")) else JSONObject.NULL)
            put("total_h", if (r.num("睡眠时长(分钟)") != null) numOut(r.num("睡眠时长(分钟)")!! / 60.0) else JSONObject.NULL)
            putStrOrNull("sleep_start", r.str("入睡时间"))
            putStrOrNull("sleep_end", r.str("醒来时间"))
            put("deep_min", if (r.num("深睡(分钟)") != null) numOut(r.num("深睡(分钟)")) else JSONObject.NULL)
            put("rem_min", if (r.num("REM(分钟)") != null) numOut(r.num("REM(分钟)")) else JSONObject.NULL)
            put("light_min", if (r.num("浅睡(分钟)") != null) numOut(r.num("浅睡(分钟)")) else JSONObject.NULL)
            putStrOrNull("sleep_hrv_ms", r.str("睡眠HRV均值(ms)"))
            putStrOrNull("sleep_baseline_hr", r.str("睡眠基准心率(次/分)"))
            putStrOrNull("sleep_hr_range", r.str("睡眠心率范围(次/分)"))
            putStrOrNull("sleep_resp_rate", r.str("睡眠呼吸率(次/分)"))
            putStrOrNull("spo2_min_pct", r.str("血氧下限(%)"))
            putStrOrNull("avg_sleep_spo2_pct", r.str("平均睡眠血氧(%)"))
            putStrOrNull("apnea_assessment", r.str("睡眠呼吸暂停评估"))
            putStrOrNull("sleep_score", r.str("睡眠质量评分"))
            putStrOrNull("sleep_quality_percentile", r.str("睡眠质量百分位(%)"))
            putStrOrNull("wrist_temp_c", r.str("手腕温度(℃)"))
        }

        val recent = nightsWithData.takeLast(days)
        val nights = JSONArray()
        val totals = mutableListOf<Double>()
        val deeps = mutableListOf<Double>()
        val rems = mutableListOf<Double>()
        val bedMins = mutableListOf<Double>()
        val wakeMins = mutableListOf<Double>()
        val hrvs = mutableListOf<Double>()
        fun clockMin(s: String): Int? {
            val m = Regex("^(\\d{1,2}):(\\d{2})").find(s.trim()) ?: return null
            return m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()
        }
        recent.forEach { r ->
            nights.put(JSONObject().apply {
                put("date", r.date)
                r.num("睡眠时长(分钟)")?.let { put("total_min", numOut(it)); totals.add(it) }
                r.str("入睡时间").takeIf { it.isNotBlank() }?.let {
                    put("sleep_start", it)
                    clockMin(it)?.let { m -> bedMins.add(if (m < 12 * 60) (m + 1440).toDouble() else m.toDouble()) }
                }
                r.str("醒来时间").takeIf { it.isNotBlank() }?.let {
                    put("sleep_end", it)
                    clockMin(it)?.let { m -> wakeMins.add(m.toDouble()) }
                }
                r.num("深睡(分钟)")?.let { put("deep_min", numOut(it)); deeps.add(it) }
                r.num("REM(分钟)")?.let { put("rem_min", numOut(it)); rems.add(it) }
                r.str("睡眠HRV均值(ms)").takeIf { it.isNotBlank() }?.let { put("sleep_hrv_ms", it) }
                r.num("睡眠HRV均值(ms)")?.let { hrvs.add(it) }
            })
        }
        fun mean(v: List<Double>): Double? = if (v.isEmpty()) null else round1(v.average())
        fun sd(v: List<Double>): Double? {
            if (v.size < 2) return null
            val m = v.average()
            return round1(sqrt(v.sumOf { (it - m) * (it - m) } / v.size))
        }
        fun fmtClock(min: Double?): Any {
            if (min == null) return JSONObject.NULL
            val t = ((round(min).toInt() % 1440) + 1440) % 1440
            return "%02d:%02d".format(t / 60, t % 60)
        }
        val summary = JSONObject()
            .put("nights", recent.size)
            .putN("avg_total_min", mean(totals))
            .putN("avg_total_h", mean(totals)?.let { round1(it / 60.0) })
            .put("avg_sleep_start", fmtClock(mean(bedMins)))
            .put("avg_sleep_end", fmtClock(mean(wakeMins)))
            .putN("sleep_start_sd_min", sd(bedMins))
            .putN("sleep_end_sd_min", sd(wakeMins))
            .putN("avg_deep_min", mean(deeps))
            .putN("avg_rem_min", mean(rems))
            .put("nights_with_stages", recent.count { it.num("深睡(分钟)") != null || it.num("REM(分钟)") != null })
            .putN("avg_sleep_hrv_ms", mean(hrvs))
        val data = JSONObject()
            .put("latest_night", nightJson(latestRow))
            .put("recent", summary)
            .put("night_list", nights)
        val notes = listOf(
            "睡眠总时长为夜间睡眠估计（浅睡+深睡+REM+未分期，不含清醒）；深睡/REM/浅睡为设备算法分期，非 PSG，只看趋势不看单夜比例。",
            "sleep_start_sd_min / sleep_end_sd_min 是窗口内入睡/醒来时刻的标准差（分钟），越小越规律；样本 <2 夜时为 null。",
            "成人建议每晚 ≥7 小时（共识建议），但睡眠需求个体有差异；不要推算精确「欠睡时长」或诊断失眠/睡眠呼吸暂停。",
            "若呼吸暂停评估提示中重度或用户有打鼾憋醒/晨起头痛/白天嗜睡，应建议就医评估（可用 get_red_flags 核对红线）。",
            NOTE_CORR,
        )
        return ok(data, notes, meta(context, "HealthHistory 睡眠字段", n = recent.size))
    }

    private fun getRecovery(context: Context, args: JSONObject): String {
        val wanted = args.strArg("date")
        val t = today()
        val rows = HealthHistory.daily.filter { it.date <= t.toString() }
        val row = if (wanted != null) {
            val d = parseDate(wanted) ?: return fail("BAD_ARG", "date 不是合法日期（yyyy-MM-dd）：$wanted", softNotes())
            val r = rows.firstOrNull { it.date == d.toString() }
            if (r == null) return fail("NO_DATA", "本地没有 $d 的记录；最近有数据的日期：${rows.lastOrNull()?.date ?: "无"}", softNotes())
            r
        } else {
            rows.lastOrNull { r ->
                listOf("睡眠HRV均值(ms)", "静息心率(次/分)", "睡眠时长(分钟)", "手腕温度(℃)").any { r.num(it) != null }
            } ?: return fail("NO_DATA", "本地没有可用于恢复评估的记录（可能尚未同步）。", softNotes())
        }
        val score = HealthHistory.recoveryScore(row.date)
        val parts = JSONArray()
        score.parts.forEach { p ->
            parts.put(JSONObject()
                .put("key", p.key)
                .put("label", p.label)
                .put("value", p.valueText)
                .put("baseline", p.baselineText)
                .put("score", p.score ?: JSONObject.NULL)
                .put("weight", p.weight)
                .put("note", p.note))
        }
        val data = JSONObject()
            .put("date", row.date)
            .put("score", score.score ?: JSONObject.NULL)
            .put("level", score.level)
            .put("reason", score.reason)
            .put("parts", parts)
        val notes = listOf(
            "恢复分是本地自建透明模型（HRV 35% / 静息心率 25% / 睡眠时长 30% / 腕温 10%，按个人 30 天基线相对偏离打分，缺失项权重按比例重分配），不是医疗评估或经临床验证的算法。",
            "睡眠目标按 7.5 小时计；腕温 ±0.3℃ 内视为基线范围。单日波动常见，应结合近 3–5 日趋势与 get_sleep/get_vitals 一起解读。",
            "恢复分偏低不等于生病或过度训练；若持续偏低并伴不适（如静息心率持续偏高、腕温 >+0.6℃、睡眠差），建议减量并视情况就医。",
            NOTE_CORR,
        )
        return ok(data, notes, meta(context, "HealthHistory.recoveryScore"))
    }

    private fun getVitals(context: Context, args: JSONObject): String {
        val days = (args.intArg("days") ?: 14).coerceIn(7, 30)
        val t = today()
        val keys = listOf("sleep_hrv", "day_hrv", "rhr", "spo2_min", "wrist_temp", "sleep_baseline_hr", "sleep_quality_pct", "mental_pct")
        val dMap = dailyByDate()
        val bMap = bodyByDate()
        val out = JSONObject()
        val noteSet = LinkedHashSet<String>()
        val recentStart = t.minusDays((days - 1).toLong())
        val baseStart = t.minusDays(29)
        keys.forEach { key ->
            val def = metric(key) ?: return@forEach
            val recent = JSONObject()
            val vals = mutableListOf<Double>()
            var latestDate: String? = null
            var latestVal: Double? = null
            var minV: Double? = null
            var maxV: Double? = null
            var d = recentStart
            while (!d.isAfter(t)) {
                val v = valueOf(def, d.toString(), dMap, bMap)
                if (v is Double) {
                    recent.put(d.toString(), numOut(v))
                    vals.add(v)
                    latestDate = d.toString()
                    latestVal = v
                    minV = if (minV == null || v < minV) v else minV
                    maxV = if (maxV == null || v > maxV) v else maxV
                }
                d = d.plusDays(1)
            }
            val (baseAvg, baseN) = windowAvg(def, baseStart, t, dMap, bMap)
            val recentAvg = if (vals.isEmpty()) null else round1(vals.average())
            val pct = if (recentAvg != null && baseAvg != null && baseAvg != 0.0) round1((recentAvg - baseAvg) / baseAvg * 100.0) else null
            val m = JSONObject()
                .put("label", def.label)
                .put("unit", def.unit)
                .put("latest", if (latestDate != null) JSONObject().put("date", latestDate).put("value", numOut(latestVal)) else JSONObject.NULL)
                .putN("recent_avg", recentAvg)
                .put("recent_n", vals.size)
                .putN("baseline_30d_avg", baseAvg)
                .put("baseline_30d_n", baseN)
                .putN("pct_vs_baseline", pct)
                .putN("recent_min", minV)
                .putN("recent_max", maxV)
                .put("recent_values", recent)
            out.put(key, m)
            if (def.note.isNotBlank()) noteSet.add(def.note)
        }
        val latestRow = HealthHistory.daily.lastOrNull { r ->
            r.str("运动准备度").isNotBlank() || r.str("状态概括").isNotBlank() || r.str("睡眠呼吸暂停评估").isNotBlank()
        }
        val data = JSONObject()
            .put("window_days", days)
            .put("metrics", out)
            .put("readiness", latestRow?.str("运动准备度")?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("readiness_date", latestRow?.takeIf { it.str("运动准备度").isNotBlank() }?.date ?: JSONObject.NULL)
            .put("mental_state", latestRow?.str("状态概括")?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("apnea_assessment", HealthHistory.daily.lastOrNull { it.str("睡眠呼吸暂停评估").isNotBlank() }?.let {
                JSONObject().put("date", it.date).put("value", it.str("睡眠呼吸暂停评估"))
            } ?: JSONObject.NULL)
        val notes = listOf(
            "baseline_30d_avg 为最近 30 天所有有记录日的均值；pct_vs_baseline 为近期均值相对 30 天均值的偏离百分比（正值=高于基线）。",
            "HRV 只与本人基线比，不能与 SDNN/rMSSD 人群常模互换；腕温是相对偏差不是临床体温；静息心率/HRV 单日受酒精、睡眠、负荷等影响大。",
            "运动准备度、身心状态、呼吸暂停评估为 OPPO 算法估计，仅作趋势线索，不是医疗评估。",
            NOTE_DEVICE,
        ) + noteSet
        return ok(data, notes, meta(context, "HealthHistory 生命征象", n = days))
    }

    private fun paceText(sec: Double?): Any {
        if (sec == null || sec <= 0 || sec > 3600) return JSONObject.NULL
        val total = round(sec).toInt()
        return "%d'%02d\"".format(total / 60, total % 60)
    }

    private fun workoutJson(r: SportRecords.SportRecord): JSONObject = JSONObject().apply {
        put("version", r.version)
        put("date", dateOf(r.startTs).toString())
        put("start_time", clockOf(r.startTs))
        put("sport", r.sportName)
        put("sport_mode", r.sportMode)
        put("duration_min", numOut(r.durationMs / 60000.0))
        put("distance_km", if (r.distanceM != null) numOut(round1(r.distanceM!! / 1000.0)) else JSONObject.NULL)
        put("calories_kcal", if (r.caloriesKcal != null) numOut(r.caloriesKcal) else JSONObject.NULL)
        put("avg_hr_bpm", if (r.avgHr != null) numOut(r.avgHr) else JSONObject.NULL)
        put("max_hr_bpm", if (r.maxHr != null) numOut(r.maxHr) else JSONObject.NULL)
        put("avg_pace", paceText(r.avgPaceSec))
        put("best_pace", paceText(r.bestPaceSec))
        put("avg_cadence_spm", if (r.avgStepRate != null) numOut(r.avgStepRate) else JSONObject.NULL)
        put("steps", if (r.steps != null) numOut(r.steps) else JSONObject.NULL)
        put("climb_m", if (r.climbM != null) numOut(r.climbM) else JSONObject.NULL)
    }

    private fun listWorkouts(args: JSONObject): String {
        val days = (args.intArg("days") ?: 30).coerceIn(1, 365)
        val keyword = args.strArg("sport")
        val limit = (args.intArg("limit") ?: 20).coerceIn(1, 50)
        val minDurMin = args.doubleArg("min_duration_min")
        val t = today()
        val fromMs = t.minusDays((days - 1).toLong()).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val filtered = SportRecords.all.filter { r ->
            r.startTs >= fromMs &&
                (keyword == null || r.sportName.contains(keyword)) &&
                (minDurMin == null || r.durationMs >= minDurMin * 60000.0)
        }
        val items = JSONArray()
        filtered.take(limit).forEach { items.put(workoutJson(it)) }
        val data = JSONObject()
            .put("range_days", days)
            .put("filter_sport", keyword ?: JSONObject.NULL)
            .put("total_matched", filtered.size)
            .put("returned", items.length())
            .put("has_more", filtered.size > items.length())
            .put("items", items)
        val notes = listOf(
            "这里只含 OPPO 健康同步的运动概要（无逐点心率曲线、分段配速、步频详情或 GPS）；需要逐点详情请再调 get_workout_detail（按需下载，可能不可用）。配速为分'秒\"/km，步频为步/分钟。",
            "空白日不等于没有运动，可能是记录尚未同步；如本地 0 条记录请如实说明「运动记录未同步」。",
            "不同项目（跑/骑/游/力量）的配速与心率不可直接横向比较。",
        )
        return ok(data, notes, JSONObject().put("as_of", t.toString()).put("source", "SportRecords").put("sport_total", SportRecords.count))
    }

    private fun findWorkouts(args: JSONObject): Pair<List<SportRecords.SportRecord>, String?> {
        val version = args.strArg("version")?.toLongOrNull() ?: args.optLong("version", 0L)
        val dateStr = args.strArg("date")
        val keyword = args.strArg("sport")
        val base = when {
            version > 0L -> SportRecords.all.filter { it.version == version }
            dateStr != null -> {
                val d = parseDate(dateStr) ?: return emptyList<SportRecords.SportRecord>() to "date 不是合法日期（yyyy-MM-dd）：$dateStr"
                SportRecords.all.filter { dateOf(it.startTs) == d }
            }
            else -> listOfNotNull(SportRecords.latest)
        }
        return base.filter { keyword == null || it.sportName.contains(keyword) } to null
    }

    private fun getWorkout(context: Context, args: JSONObject): String {
        if (SportRecords.count == 0) {
            return fail("NO_DATA", "本地没有运动记录（可能尚未同步）。", listOf("如实说明运动记录未同步；可基于每日活动/步数等数据分析，但不要编造某次运动。"))
        }
        val (matches, argErr) = findWorkouts(args)
        if (argErr != null) return fail("BAD_ARG", argErr, softNotes())
        val r = matches.firstOrNull()
            ?: return fail(
                "NOT_FOUND",
                "未找到匹配的运动记录。可先用 list_workouts 查看可用日期与项目。",
                listOf("最近的运动日期：${SportRecords.all.take(5).joinToString("、") { dateOf(it.startTs).toString() }}"),
            )
        val profile = ProfileStore.load(context)
        val age = profile.age
        val hrMax = age?.let { 208.0 - 0.7 * it }
        val avgHr = r.avgHr
        val avgPctMax = if (hrMax != null && avgHr != null && hrMax > 0) round1(avgHr / hrMax * 100.0) else null
        val latestRhr = HealthHistory.daily.lastOrNull { it.num("静息心率(次/分)") != null }?.num("静息心率(次/分)")
        val avgPctHrr = if (hrMax != null && avgHr != null && latestRhr != null && hrMax > latestRhr) {
            round1((avgHr - latestRhr) / (hrMax - latestRhr) * 100.0)
        } else null
        val derived = JSONObject()
            .put("hr_max_estimate", if (hrMax != null) numOut(hrMax) else JSONObject.NULL)
            .put("avg_pct_hrmax_estimate", if (avgPctMax != null) numOut(avgPctMax) else JSONObject.NULL)
            .put("avg_pct_hrr_estimate", if (avgPctHrr != null) numOut(avgPctHrr) else JSONObject.NULL)
            .put("resting_hr_used", if (latestRhr != null) numOut(latestRhr) else JSONObject.NULL)

        // 同项目历史对比（只用本人历史，避免跨项目）
        val same = SportRecords.all.filter { it.sportMode == r.sportMode }
        val history = JSONObject().put("same_sport_count", same.size)
        val pacePeers = same.filter { it.version != r.version && it.avgPaceSec != null && it.avgPaceSec!! > 0 && (it.distanceM ?: 0.0) > 0 }
        if (r.avgPaceSec != null && r.avgPaceSec!! > 0 && pacePeers.isNotEmpty()) {
            val slower = pacePeers.count { it.avgPaceSec!! > r.avgPaceSec!! }
            val faster = pacePeers.count { it.avgPaceSec!! < r.avgPaceSec!! }
            history.put("pace_compare", JSONObject()
                .put("n_other_sessions", pacePeers.size)
                .put("faster_sessions", faster)
                .put("slower_sessions", slower)
                .put("faster_than_pct", round1(slower.toDouble() / pacePeers.size * 100.0))
                .put("note", "faster_than_pct = 本次平均配速快于多少比例的本人同项目历史记录（100=最快）"))
        }
        val recentSame = same.filter { it.version != r.version && it.startTs < r.startTs }.take(5)
            .filter { it.avgPaceSec != null && it.avgPaceSec!! > 0 }
        if (r.avgPaceSec != null && r.avgPaceSec!! > 0 && recentSame.isNotEmpty()) {
            val avg = recentSame.map { it.avgPaceSec!! }.average()
            history.put("recent5_avg_pace_sec_per_km", numOut(avg))
            history.put("vs_recent5_pace_pct", numOut(round1((r.avgPaceSec!! - avg) / avg * 100.0)))
        }
        val data = JSONObject()
            .put("workout", workoutJson(r))
            .put("derived", derived)
            .put("same_sport_history", history)
        if (matches.size > 1) {
            data.put("other_versions", JSONArray(matches.drop(1).take(5).map { it.version }))
        }
        val notes = listOf(
            "这里只有运动概要（时长/距离/配速/心率/步频/消耗/爬升）；逐点曲线、每公里分段、跑姿与 GPS 请调 get_workout_detail（按需下载，若不可用会返回 NOT_AVAILABLE）。",
            "hr_max_estimate 用 Tanaka 公式（208−0.7×年龄）估算，avg_pct_hrmax/hrr 仅为粗强度参考：个体误差大、心率相对配速有滞后且受环境/咖啡因/疲劳影响，不是精确代谢阈值。",
            "同项目历史对比只用本人记录，小样本（n 很小）时仅作参考；不同项目不可直接横比。",
            NOTE_CORR,
        )
        return ok(data, notes, meta(context, "SportRecords 概要"))
    }

    private fun getWorkoutDetail(context: Context, args: JSONObject): String {
        if (SportRecords.count == 0) {
            return fail("NO_DATA", "本地没有运动记录（可能尚未同步）。", listOf("如实说明运动记录未同步；可基于每日活动/步数等数据分析，但不要编造某次运动。"))
        }
        val (matches, argErr) = findWorkouts(args)
        if (argErr != null) return fail("BAD_ARG", argErr, softNotes())
        val r = matches.firstOrNull()
            ?: return fail(
                "NOT_FOUND",
                "未找到匹配的运动记录。可先用 list_workouts 查看可用日期与项目。",
                listOf("最近的运动日期：${SportRecords.all.take(5).joinToString("、") { dateOf(it.startTs).toString() }}"),
            )
        val outcome = SportDetails.loadOrFetch(context, r)
        val payload = outcome.payload
        if (!outcome.ok || payload == null) {
            val data = JSONObject()
                .put("version", r.version)
                .put("status", "NOT_AVAILABLE")
                .put("workout_date", dateOf(r.startTs).toString())
                .put("sport", r.sportName)
                .put("planned_fields", JSONArray(listOf(
                    "heartRate", "pace", "cadence", "stanceTime", "verticalOscillation",
                    "stanceBalance", "verticalRatio", "runningPower", "elevation", "gps",
                )))
            return fail(
                "NOT_AVAILABLE",
                outcome.message ?: "本次运动的逐点详情当前无法获取。",
                listOf(
                    "只能基于 get_workout 的概要字段分析，并如实说明缺少逐点详情；严禁编造曲线、分段配速或跑姿数值。",
                    "若原因是未配置/未授权，可提示用户在「设置 → 数据源与授权 → OPPO 健康云端」完成配置后重试。",
                ),
                data,
            )
        }
        if (matches.size > 1) {
            payload.put("other_versions", JSONArray(matches.drop(1).take(5).map { it.version }))
        }
        val source = if (outcome.cached) "本地缓存" else "OPPO 健康云端（已缓存）"
        val notes = listOf(
            "逐点详情来源：$source；1Hz 采样。curves 已按 resolution_sec 聚合（points 中每列对应 fields 数组的顺序），用于趋势判断，不代表逐秒原始值；配速单位为秒/公里。",
            "海拔 elev_m 与爬升来自设备高程算法，存在误差；距离 dist_m 为该时间点累计距离。",
            "跑姿字段（触地 stance_ms、垂直振幅 vertical_osc_cm、左右平衡 balance_pct、垂直步幅比 vertical_ratio_pct、跑力 power_w）只有设备与运动类型支持时才有；null 表示该段/该点未记录，不要当作 0。",
            "splits 由逐秒累计距离切分（split_scheme=km_derived，每段 1 公里，index 为顺序；最后一段可能不足 1 公里；总距离不足 1 公里时为空、split_scheme=none）。分段统计取自该时间段内逐点样本。",
            "单次运动表现仅作健身参考，不构成医疗建议或训练处方；心率受环境、咖啡因、疲劳等影响。",
            NOTE_CORR,
        )
        return ok(payload, notes, meta(context, "SportDetails v${r.version}").put("version", r.version))
    }

    private fun getBodyComposition(context: Context, args: JSONObject): String {
        val days = (args.intArg("days") ?: 30).coerceIn(1, 365)
        val body = HealthHistory.body.sortedBy { it.time }
        val latest = body.lastOrNull()
            ?: return fail("NO_DATA", "本地没有体重/体成分测量记录（米家秤尚未同步）。", softNotes())
        val t = today()
        val from = t.minusDays((days - 1).toLong()).toString()
        val window = body.filter { it.date >= from && it.date <= t.toString() }
        val latestJson = JSONObject()
            .put("time", latest.time)
            .putStrOrNull("device", latest.str("设备").ifBlank { null })
            .put("weight_kg", if (latest.num("体重(kg)") != null) numOut(latest.num("体重(kg)")) else JSONObject.NULL)
            .put("body_fat_pct", if (latest.num("体脂率(%)") != null) numOut(latest.num("体脂率(%)")) else JSONObject.NULL)
            .put("bmi", if (latest.num("BMI") != null) numOut(latest.num("BMI")) else JSONObject.NULL)
            .put("fat_mass_kg", if (latest.num("脂肪量(kg)") != null) numOut(latest.num("脂肪量(kg)")) else JSONObject.NULL)
            .put("muscle_mass_kg", if (latest.num("肌肉量(kg)") != null) numOut(latest.num("肌肉量(kg)")) else JSONObject.NULL)
            .put("skeletal_muscle_kg", if (latest.num("骨骼肌量(kg)") != null) numOut(latest.num("骨骼肌量(kg)")) else JSONObject.NULL)
            .put("body_water_pct", if (latest.num("身体水分(%)") != null) numOut(latest.num("身体水分(%)")) else JSONObject.NULL)
            .put("visceral_fat_level", if (latest.num("内脏脂肪等级") != null) numOut(latest.num("内脏脂肪等级")) else JSONObject.NULL)
            .put("bmr_kcal", if (latest.num("基础代谢率(kcal)") != null) numOut(latest.num("基础代谢率(kcal)")) else JSONObject.NULL)
            .put("body_age", if (latest.num("身体年龄(岁)") != null) numOut(latest.num("身体年龄(岁)")) else JSONObject.NULL)
            .put("body_score", if (latest.num("身体得分") != null) numOut(latest.num("身体得分")) else JSONObject.NULL)
            .putStrOrNull("body_type", latest.str("身体类型"))
        // 每日最后一次测量序列（体重/体脂），趋势窗口最多输出最近 31 个点
        val byDay = LinkedHashMap<String, HealthHistory.Body>()
        window.forEach { byDay[it.date] = it }
        val daySeries = byDay.entries.toList()
        val weightVals = daySeries.mapNotNull { it.value.num("体重(kg)") }
        val fatVals = daySeries.mapNotNull { it.value.num("体脂率(%)") }
        val weightFirst = weightVals.firstOrNull()
        val weightLast = weightVals.lastOrNull()
        val fatFirst = fatVals.firstOrNull()
        val fatLast = fatVals.lastOrNull()
        // EMA(7)：对窗口内每日体重按 α=0.4 平滑，展示最近值
        var ema: Double? = null
        daySeries.forEach { e ->
            val w = e.value.num("体重(kg)") ?: return@forEach
            ema = if (ema == null) w else 0.4 * w + 0.6 * ema!!
        }
        val series = JSONArray()
        daySeries.takeLast(31).forEach { e ->
            val o = JSONObject().put("date", e.key)
            e.value.num("体重(kg)")?.let { o.put("weight_kg", numOut(it)) }
            e.value.num("体脂率(%)")?.let { o.put("body_fat_pct", numOut(it)) }
            series.put(o)
        }
        val trend = JSONObject()
            .put("start", if (window.isEmpty()) JSONObject.NULL else window.first().date)
            .put("end", if (window.isEmpty()) JSONObject.NULL else window.last().date)
            .put("measurements", window.size)
            .put("weight_first_kg", if (weightFirst != null) numOut(weightFirst) else JSONObject.NULL)
            .put("weight_last_kg", if (weightLast != null) numOut(weightLast) else JSONObject.NULL)
            .put("weight_change_kg", if (weightFirst != null && weightLast != null) numOut(round1(weightLast - weightFirst)) else JSONObject.NULL)
            .put("body_fat_change_pct", if (fatFirst != null && fatLast != null) numOut(round1(fatLast - fatFirst)) else JSONObject.NULL)
            .put("ema_weight_kg", if (ema != null) numOut(round1(ema!!)) else JSONObject.NULL)
            .put("series", series)
        val p = ProfileStore.load(context)
        val w = latest.num("体重(kg)")
        val goal = JSONObject()
            .put("target_weight_kg", p.targetWeightKg ?: JSONObject.NULL)
            .put("delta_kg", if (p.weightToTargetKg(w) != null) numOut(p.weightToTargetKg(w)) else JSONObject.NULL)
            .put("activity_goal", p.activityGoal.ifBlank { JSONObject.NULL })
        val data = JSONObject()
            .put("window_days", days)
            .put("latest", latestJson)
            .put("trend", trend)
            .put("goal", goal)
        val hasBia = latest.num("体脂率(%)") != null
        val notes = buildList {
            add(
                if (hasBia) "体成分为米家体脂秤的生物电阻抗（BIA）估算，受水合、进食、运动、测量时间影响；除体重外均为算法估计，不用于诊断肥胖或肌肉疾病。"
                else "当前接入的米家秤仅上报体重（体重秤），体脂率/肌肉量等 BIA 字段为 null，不要推断或编造缺失指标。",
            )
            add("看多日/多周趋势与 7 日 EMA，不解读单日波动；体重、体脂与肌肉量应一起看。")
            add("delta_kg 为正=当前体重高于目标（需减），为负=低于目标（需增）；目标未设置时为 null，不要假设用户想减重。")
        }
        return ok(data, notes, meta(context, "HealthHistory.body（米家秤）"))
    }

    private fun searchEvidence(context: Context, args: JSONObject): String {
        val id = args.strArg("id")
        if (id != null) {
            val item = EvidenceLibrary.byId(context, id)
                ?: return fail("NOT_FOUND", "证据库中没有 id=$id。可先不带参数调用 search_evidence 查看目录；不得自拟文献。", listOf("只能引用证据库中存在的条目；找不到就直说没有对应文献。"))
            return ok(EvidenceLibrary.toJson(item), listOf(
                "证据卡的 id 必须写 \"${item.id}\"，source 用 \"${item.source}\"，level 用 ${item.level}；claim 与 limit 已列在上方，引用时须保留边界。",
                "研究或机构不代表背书；证据只用于解释指标/原则，不能替代医疗诊断。",
            ))
        }
        val query = args.strArg("query") ?: ""
        val topic = args.strArg("topic") ?: ""
        val items = EvidenceLibrary.search(context, query, topic, limit = 8)
        val data = JSONObject()
        if (query.isBlank() && topic.isBlank()) {
            data.put("catalog", EvidenceLibrary.catalogJson(context))
        } else {
            val arr = JSONArray()
            items.forEach { arr.put(EvidenceLibrary.toJson(it, includeDoi = false)) }
            data.put("query", query).put("topic", topic).put("count", items.size).put("items", arr)
            if (items.isEmpty()) {
                data.put("hint", "未检索到对应文献：不要输出证据卡，可如实说明「本地证据库没有直接对应的文献」。")
            }
        }
        val notes = listOf(
            "证据卡只能引用这里返回过的 id（App 会校验，库外 id 会被丢弃）；source 用作者·期刊年份，level 只能是 A/B/C。",
            "claim 是文献主张，limit 是不可外推的边界，引用时须保留边界含义；研究或机构不代表背书。",
        )
        return ok(data, notes, meta(context, "assets/evidence_library.json（${EvidenceLibrary.items(context).size} 篇）"))
    }

    @Volatile private var playbooksCache: Map<String, JSONObject>? = null

    private fun loadPlaybooks(context: Context): Map<String, JSONObject> {
        playbooksCache?.let { return it }
        synchronized(this) {
            playbooksCache?.let { return it }
            val map = runCatching {
                val raw = context.assets.open("playbooks.json").bufferedReader().use { it.readText() }
                val arr = JSONObject(raw).optJSONArray("items") ?: JSONArray()
                val out = LinkedHashMap<String, JSONObject>()
                (0 until arr.length()).forEach { i ->
                    arr.optJSONObject(i)?.let { o ->
                        val topic = o.optString("topic").trim().lowercase()
                        if (topic.isNotEmpty()) out[topic] = o
                    }
                }
                out
            }.onFailure { Log.w(TAG, "load playbooks failed: ${it.message}") }.getOrDefault(emptyMap())
            playbooksCache = map
            return map
        }
    }

    private fun getPlaybook(context: Context, args: JSONObject): String {
        val books = loadPlaybooks(context)
        val topic = args.strArg("topic")?.trim()?.lowercase()
        if (topic == null) {
            val arr = JSONArray()
            books.forEach { (k, v) ->
                arr.put(JSONObject().put("topic", k).put("title", v.optString("title")).put("when", v.optString("when")))
            }
            return ok(JSONObject().put("topics", arr), listOf("框架只是可选提示：按问题取需要的步骤或自由组合工具，所有数值仍须来自工具返回。"))
        }
        val book = books[topic]
            ?: return fail("BAD_ARG", "未知 topic：$topic。可用：${books.keys.joinToString(" / ")}", softNotes())
        return ok(book, listOf(
            "框架是可选提示，不是固定流程；只取与问题相关的步骤，也可自由组合工具。",
            "框架里的 evidence_ids 可再用 search_evidence(id=...) 取完整主张与边界；未取的不要凭印象引用。",
            "所有数值仍须来自工具返回，框架不提供任何数据。",
        ))
    }
}
