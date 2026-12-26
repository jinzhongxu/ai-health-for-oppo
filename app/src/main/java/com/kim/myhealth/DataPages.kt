package com.kim.myhealth

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
fun SoftButton(text: String, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    if (primary) {
        Button(
            onClick = onClick,
            enabled = enabled,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.height(40.dp),
        ) { Text(text, style = MaterialTheme.typography.labelLarge) }
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.height(40.dp),
        ) { Text(text, style = MaterialTheme.typography.labelLarge) }
    }
}

@Composable
fun TodayPage(
    context: android.content.Context,
    live: HealthFactBuilder.TodaySnapshot? = null,
    liveError: String = "",
    onOpenReport: () -> Unit,
    onOpenPlan: () -> Unit,
    onOpenAdvisor: () -> Unit,
    onOpenTrends: () -> Unit = {},
    onOpenSleep: () -> Unit = {},
    onOpenBody: () -> Unit = {},
    today: String = LocalDate.now().toString(),
    onOpenSport: () -> Unit = {},
) {
    val body = HealthHistory.latestBody()
    // 数据源优先级：OPPO 云端当日数据 > Health Connect 实时快照（仅云端缺当天数据时兜底）；
    // 严格取 today 当天的行，不拿昨天行冒充今天（跨零点未同步时如实显示「—」）
    val todayStr = today
    val cloudToday = HealthHistory.daily.lastOrNull { it.date == todayStr }
    val hcLive = live?.takeIf { HealthHistory.hcFallbackEnabled }
    val steps = cloudToday?.num("步数") ?: hcLive?.steps
    val sleepMin = cloudToday?.num("睡眠时长(分钟)") ?: hcLive?.sleepMin
    val rhr = cloudToday?.num("静息心率(次/分)") ?: hcLive?.rhr
    val spo2Min = cloudToday?.num("血氧下限(%)") ?: hcLive?.spo2Min
    val exerciseMin = cloudToday?.num("运动时长(分钟)") ?: hcLive?.exerciseMin
    val hrv = cloudToday?.num("睡眠HRV均值(ms)")
    val wrist = cloudToday?.num("手腕温度(℃)")
    // 体重 / 体脂来自米家本地直存（不再经过 Health Connect），HC 仅作兜底
    val weightKg = body?.num("体重(kg)") ?: hcLive?.weightKg
    val bodyFat = body?.num("体脂率(%)") ?: hcLive?.bodyFatPct
    val headline = HealthHistory.buildHeadline(steps, sleepMin, rhr)
    val todayLabel = runCatching {
        LocalDate.parse(todayStr).format(DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA))
    }.getOrDefault(todayStr)
    // 结论拆成「主状态 + 次要说明」两级，避免一整行同等字号
    val headlineParts = headline.split(" · ", limit = 2)
    val lead = headlineParts.firstOrNull().orEmpty().ifBlank { headline }
    val rest = headlineParts.getOrNull(1).orEmpty()

    // ---------- 1. 今日状态 + 今日活动目标：左右滑动轮播 ----------
    val goals = HealthHistory.goalProgress(todayStr)
    val hasGoals = goals.any { it.hasGoal }
    val pageCount = if (hasGoals) 2 else 1
    val pagerState = rememberPagerState(pageCount = { pageCount })
    val scope = rememberCoroutineScope()
    // 跨零点 / 换日：轮播回到第 1 页「今日状态」，避免停留在旧目标页
    LaunchedEffect(todayStr) { runCatching { pagerState.scrollToPage(0) } }
    Box(modifier = Modifier.fillMaxWidth().height(212.dp)) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            // 左右留出窗口内边距，让相邻页露出 12dp 边缘预览，提示可横滑
            contentPadding = PaddingValues(horizontal = 24.dp),
            pageSpacing = 12.dp,
            beyondViewportPageCount = 1,
        ) { page ->
            if (page == 0) {
                TodayHeroCard(todayLabel, live, lead, rest, steps, sleepMin, rhr)
            } else {
                TodayGoalsCard(goals)
            }
        }
        // 指示器叠在卡片内部底部居中：深色卡用白点，浅色卡用香槟金点
        if (pageCount > 1) {
            val onDark = pagerState.currentPage == 0
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
            ) {
                repeat(pageCount) { i ->
                    val selected = pagerState.currentPage == i
                    val dotColor = when {
                        selected -> if (onDark) Color.White else Color(0xFFC67940)
                        else -> if (onDark) Color.White.copy(alpha = 0.35f) else Color(0xFFD8C3A8)
                    }
                    Box(
                        modifier = Modifier
                            .size(width = 28.dp, height = 28.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable { scope.launch { pagerState.animateScrollToPage(i) } },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .height(5.dp)
                                .width(if (selected) 18.dp else 5.dp)
                                .clip(RoundedCornerShape(50))
                                .background(dotColor),
                        )
                    }
                }
            }
        }
    }
    if (liveError.isNotBlank()) {
        Spacer(Modifier.height(10.dp))
        InfoBanner(liveError, StatusTone.DANGER)
    }

    // ---------- 3. 三张状态卡：睡眠 / 恢复 / 身体 ----------
    val sleepParts = HealthHistory.durationParts(sleepMin)
    val sleepBase = HealthHistory.avgLast("睡眠时长(分钟)", 30)
    val (sleepStatus, sleepTone) = when {
        sleepMin == null -> "未记录" to MaterialTheme.colorScheme.onSurfaceVariant
        sleepMin >= 420 -> "充足" to Color(0xFF4F6B4A)
        sleepMin >= 360 -> "略偏短" to Color(0xFF8A4B10)
        else -> "明显不足" to Color(0xFF8F231B)
    }
    val sleepInsight = buildList {
        cloudToday?.str("入睡时间")?.takeIf { it.isNotBlank() }?.let { add("$it 入睡") }
        if (sleepMin != null && sleepBase != null) {
            val d = sleepMin - sleepBase
            add(
                if (kotlin.math.abs(d) < 1.0) "与 30 天均值持平"
                else "较 30 天均值${if (d > 0) "多" else "少"} ${HealthHistory.fmt(kotlin.math.abs(d) / 60.0)} 小时",
            )
        }
    }.joinToString(" · ").ifBlank { "昨夜睡眠数据尚未同步" }
    val sleepStage = if (hcLive?.deepMin != null || hcLive?.remMin != null) {
        listOfNotNull(
            hcLive.deepMin?.let { "深睡 ${HealthHistory.durationText(it)}" },
            hcLive.remMin?.let { "REM ${HealthHistory.durationText(it)}" },
        ).joinToString(" · ")
    } else ""
    val sleepSpark = HealthHistory.dailySeriesSlots("睡眠时长(分钟)", 7).map { p -> p?.copy(value = p.value / 60.0) }

    val recovery = HealthHistory.recoveryScore(todayStr)
    val recoveryInsight = buildList {
        add(recovery.reason)
        spo2Min?.let { add("血氧 ${HealthHistory.fmt(it, 1)}%") }
    }.joinToString(" · ")
    val recoverySpark = HealthHistory.recoverySeries(7)

    val weightSeries = HealthHistory.bodySeries("体重(kg)", 10)
    val prevWeight = if (weightSeries.size >= 2) weightSeries[weightSeries.size - 2].value else null
    val weightDelta = if (weightKg != null && prevWeight != null) weightKg - prevWeight else null
    val bodyInsight = buildList {
        weightDelta?.let {
            add(if (kotlin.math.abs(it) < 0.05) "较上次持平" else "较上次 ${if (it > 0) "+" else "-"}${HealthHistory.fmt(kotlin.math.abs(it), 1)} kg")
        }
        body?.num("肌肉量(kg)")?.let { add("肌肉 ${HealthHistory.fmt(it, 1)} kg") }
    }.joinToString(" · ").ifBlank { "暂无体成分数据" }
    val bodyCaption = body?.let { b ->
        if (b.date.isNotBlank()) "${b.date.takeLast(5)} ${b.str("设备").ifBlank { "米家秤" }} 测量" else ""
    }.orEmpty()

    Spacer(Modifier.height(14.dp))
    StatusCard(
        StatusCardData(
            eyebrow = "睡眠",
            value = sleepParts.first,
            unit = sleepParts.second,
            status = sleepStatus,
            statusColor = sleepTone,
            insight = sleepInsight,
            caption = sleepStage,
            spark = sleepSpark,
            accent = MetricColors.sleep,
            tintTop = Color(0xFFEDF1F8),
            tintBottom = Color(0xFFF8FAFD),
            onClick = onOpenSleep,
        ),
    )
    Spacer(Modifier.height(12.dp))
    RecoveryCard(
        recovery = recovery,
        insight = recoveryInsight,
        spark = recoverySpark,
        onOpenTrends = onOpenTrends,
    )
    if (weightKg != null || bodyFat != null) {
        Spacer(Modifier.height(12.dp))
        StatusCard(
            StatusCardData(
                eyebrow = "身体",
                value = HealthHistory.fmt(weightKg, 1),
                unit = "kg",
                status = if (bodyFat != null) "体脂 ${HealthHistory.fmt(bodyFat, 1)}%" else "—",
                statusColor = Color(0xFFA8602E),
                insight = bodyInsight,
                caption = bodyCaption,
                spark = weightSeries,
                accent = Color(0xFFA8602E),
                tintTop = Color(0xFFFBF0E3),
                tintBottom = Color(0xFFFDF9F3),
                onClick = onOpenBody,
            ),
        )
    }

    // ---------- 3.5 最近运动（OPPO 云端运动记录概要，点击进运动列表） ----------
    Spacer(Modifier.height(14.dp))
    SportRecentCard(onOpenAll = onOpenSport)

    // ---------- 4. 今日建议：主建议 + 可展开其余 ----------
    Spacer(Modifier.height(14.dp))
    SectionCard("今日建议", "基于近 7 天与 30 天个人基线的本地规则") {
        val (tips, gaps) = buildTodayTips()
        var showAllTips by remember { mutableStateOf(false) }
        tips.firstOrNull()?.let { mainTip ->
            Row(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .width(3.dp)
                        .height(18.dp)
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.secondary),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    mainTip,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (tips.size > 1) {
            if (showAllTips) {
                Spacer(Modifier.height(8.dp))
                tips.drop(1).forEach { t ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                        Box(
                            modifier = Modifier
                                .padding(top = 7.dp)
                                .size(4.dp)
                                .clip(RoundedCornerShape(50))
                                .background(MaterialTheme.colorScheme.secondary),
                        )
                        Spacer(Modifier.width(9.dp))
                        Text(
                            t,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (gaps.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Hairline()
                    Spacer(Modifier.height(4.dp))
                    gaps.forEach { g ->
                        Text(
                            "数据缺口 · $g",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (showAllTips) "收起建议" else "展开其余 ${tips.size - 1} 条建议",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { showAllTips = !showAllTips }.padding(vertical = 4.dp, horizontal = 2.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SoftButton("看今日 / 周报", onClick = onOpenReport)
            SoftButton("问 AI 顾问", primary = true, onClick = onOpenAdvisor)
        }
    }

    // ---------- 5. 全部指标：默认折叠，点开看 12 项明细 ----------
    Spacer(Modifier.height(14.dp))
    val compactMetrics: List<Pair<String, String>> = buildList {
        if (hcLive?.deepMin != null || hcLive?.remMin != null) {
            add("昨夜深睡" to HealthHistory.durationText(hcLive?.deepMin))
            add("昨夜 REM" to HealthHistory.durationText(hcLive?.remMin))
        }
        add("睡眠 HRV" to fmtUnit(hrv, "ms", 0))
        add("血氧下限" to fmtUnit(spo2Min, "%", 1))
        add("运动时长" to HealthHistory.durationText(exerciseMin))
        add("腕温偏差" to fmtUnit(wrist, "℃", 2))
        val respCloud = cloudToday?.str("睡眠呼吸率(次/分)")?.takeIf { it.isNotBlank() }
        if (respCloud != null) {
            add("呼吸率(次/分)" to respCloud.removeSuffix("次/分").replace("-", "–"))
        } else {
            add("呼吸率" to fmtUnit(hcLive?.respRate, "次/分", 1))
        }
        add("总消耗" to fmtUnit(hcLive?.totalKcal, "kcal", 0))
        add("活动消耗" to fmtUnit(cloudToday?.num("活动消耗(千卡)"), "kcal", 0))
        add("手机使用" to HealthHistory.durationText(cloudToday?.num("手机使用时长(分钟)")))
        if (weightKg != null || bodyFat != null) {
            add("体重" to fmtUnit(weightKg, "kg", 1))
            add("体脂率" to fmtUnit(bodyFat, "%", 1))
        }
    }
    var showAllMetrics by remember { mutableStateOf(false) }
    SectionCard(
        title = "全部指标",
        subtitle = if (showAllMetrics) "点击收起" else "睡眠分期 · 血氧 · 腕温 · 体重等 ${compactMetrics.size} 项",
        modifier = Modifier.clip(RoundedCornerShape(20.dp)).clickable { showAllMetrics = !showAllMetrics },
    ) {
        if (showAllMetrics) {
            val rows = compactMetrics.chunked(2)
            rows.forEachIndexed { rowIdx, pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth()) {
                    pair.forEach { (label, value) ->
                        val alert = label == "腕温偏差" && wrist != null && kotlin.math.abs(wrist) >= 0.6
                        CompactMetric(label, value, Modifier.weight(1f), alert = alert)
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
                if (rowIdx < rows.lastIndex) Hairline()
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("展开查看全部指标", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.weight(1f))
                Text("›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    // ---------- 6. 7 天计划 ----------
    Spacer(Modifier.height(14.dp))
    val plan = LocalStore.loadPlan(context)
    SectionCard(
        "7 天个人化计划",
        if (plan == null) "按你的器械与最近趋势生成" else "进行中 · 起始 ${plan.start} · 已完成 ${plan.days.count { it.done }} / ${plan.days.size}",
    ) {
        SoftButton(
            if (plan == null) "生成计划并开始打卡" else "打开计划与打卡",
            primary = true,
            onClick = {
                if (plan == null) LocalStore.generatePlan(context)
                onOpenPlan()
            },
        )
    }
    Spacer(Modifier.height(14.dp))
    Text(
        "消费级趋势信号，仅供参考，不替代医疗诊断；睡眠分期 / HRV / 腕温 / BIA 除体重外均为算法估计。",
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, lineHeight = 15.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
    )
}

private fun fmtUnit(v: Double?, unit: String, digits: Int = 1): String =
    if (v == null) "—" else "${HealthHistory.fmt(v, digits)} $unit"

/** 轮播第 1 页：今日状态主卡（TODAY + 结论 + 步数/睡眠/静息心率）。 */
@Composable
private fun TodayHeroCard(
    todayLabel: String,
    live: HealthFactBuilder.TodaySnapshot?,
    lead: String,
    rest: String,
    steps: Double?,
    sleepMin: Double?,
    rhr: Double?,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(26.dp))
            .background(Brush.linearGradient(HeroGradient))
            .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 30.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                "TODAY · $todayLabel",
                style = MaterialTheme.typography.labelSmall.tnum().copy(letterSpacing = 0.6.sp),
                color = Color(0xFFFFEFE0),
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.18f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    if (live != null) "更新 · ${live.updatedAt}" else "本地快照",
                    style = MaterialTheme.typography.labelSmall.tnum(),
                    color = Color.White,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        Text(
            lead,
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 24.sp, fontWeight = FontWeight.SemiBold, lineHeight = 33.sp),
            color = Color.White,
        )
        if (rest.isNotBlank()) {
            Spacer(Modifier.height(5.dp))
            Text(
                rest,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 19.sp),
                color = Color(0xFFFFE7D2),
            )
        }
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            HeroStat("步数", HealthHistory.fmt(steps, 0), "步", Modifier.weight(1f))
            HeroDivider()
            val sleepParts = HealthHistory.durationParts(sleepMin)
            HeroStat("睡眠", sleepParts.first, sleepParts.second, Modifier.weight(1f))
            HeroDivider()
            HeroStat("静息心率", HealthHistory.fmt(rhr, 0), "bpm", Modifier.weight(1f))
        }
    }
}

/** 轮播第 2 页：今日活动目标（4 环一行）。 */
@Composable
private fun TodayGoalsCard(goals: List<HealthHistory.GoalProgress>) {
    val pendingSync = goals.any { it.value == null }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFFFBF2E7), Color(0xFFF6E7D5))))
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                "今日活动目标",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (pendingSync) "今日待同步 · 目标沿用设置" else "OPPO 健康每日目标",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                goals.forEach { g -> GoalRing(g, Modifier.weight(1f)) }
            }
        }
    }
}

/** 今日状态主卡里的大数字指标（无底框，用细竖线分隔）。 */
@Composable
private fun HeroStat(label: String, value: String, unit: String, modifier: Modifier = Modifier) {
    // 系统字号放大时按比例回缩大数字，避免一行三个指标互相挤压截断
    val fontScale = LocalDensity.current.fontScale
    val shrink = if (fontScale > 1.3f) 1.3f / fontScale else 1f
    Column(modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp), color = Color(0xFFFFE6D0))
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                value,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = (24 * shrink).sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = (26 * shrink).sp,
                ).tnum(),
                color = Color.White,
                maxLines = 1,
            )
            if (unit.isNotBlank()) {
                Spacer(Modifier.width(4.dp))
                Text(unit, style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFE6D0), modifier = Modifier.padding(bottom = 2.dp))
            }
        }
    }
}

@Composable
private fun HeroDivider() {
    Box(
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .width(1.dp)
            .height(30.dp)
            .background(Color.White.copy(alpha = 0.16f)),
    )
}

/** 目标环：圆环显示今日完成度，环内百分比，环下标签 / 当前/目标 / 近 7 天达标天数。 */
@Composable
private fun GoalRing(g: HealthHistory.GoalProgress, modifier: Modifier = Modifier) {
    val reached = g.reached
    val pct = g.percent
    val ringColor = if (reached) Color(0xFF4F6B4A) else Color(0xFFC67940)
    val trackColor = Color(0xFFEFE0CE)
    val frac = if (reached) 1f else g.ratio
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(64.dp)) {
            Canvas(modifier = Modifier.size(64.dp)) {
                val stroke = 7.dp.toPx()
                val inset = stroke / 2f
                val arcSize = Size(size.width - stroke, size.height - stroke)
                drawArc(
                    color = trackColor,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                if (frac > 0f) {
                    drawArc(
                        color = ringColor,
                        startAngle = -90f,
                        sweepAngle = 360f * frac,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                }
            }
            Text(
                when {
                    pct == null -> "—"
                    pct > 999 -> "999+%"
                    else -> "${pct}%"
                },
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold).tnum(),
                color = if (reached) Color(0xFF4F6B4A) else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(7.dp))
        Text(
            g.spec.label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        Spacer(Modifier.height(1.dp))
        Text(
            "${HealthHistory.fmt(g.value, 0)}/${HealthHistory.fmt(g.goal, 0)} ${g.spec.unit}",
            style = MaterialTheme.typography.labelSmall.tnum(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Spacer(Modifier.height(1.dp))
        Text(
            if (g.trackedDays > 0) "7天 ${g.hitDays}/${g.trackedDays}" else "7天 —",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp).tnum(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** 恢复卡：0–100 本地恢复分 + 分档状态词，点击卡片展开 4 项分项明细；右上「趋势 ›」跳数据页。 */
@Composable
private fun RecoveryCard(
    recovery: HealthHistory.RecoveryScore,
    insight: String,
    spark: List<HealthHistory.Point?>?,
    onOpenTrends: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val accent = Color(0xFF55704F)
    val toneColor = when (recovery.tone) {
        "good" -> Color(0xFF4F6B4A)
        "fair" -> Color(0xFF8A4B10)
        "low" -> Color(0xFF8F231B)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val presentCount = recovery.parts.count { it.score != null }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Color(0xFFECF2EA), Color(0xFFF8FBF6))))
            .clickable { expanded = !expanded }
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                "恢复",
                style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.8.sp),
                color = accent,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (expanded) "收起明细 ▴" else "查看分项明细 ▾",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(6.dp))
            // 独立热区：clip + clickable + padding 保证 ≥ 44dp 触达，且不依赖整卡点击
            Text(
                "趋势 ›",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onOpenTrends() }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                // 系统字号放大时按比例回缩 38sp 大数字，避免与状态词同行截断
                val fontScale = LocalDensity.current.fontScale
                val shrink = if (fontScale > 1.3f) 1.3f / fontScale else 1f
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        recovery.score?.toString() ?: "—",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = (38 * shrink).sp,
                            fontWeight = FontWeight.Medium,
                            lineHeight = (40 * shrink).sp,
                        ).tnum(),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                    if (recovery.score != null) {
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "分",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        recovery.level,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = toneColor,
                        maxLines = 1,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    insight,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 17.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    if (presentCount == 4) "本地评分 · 基于 4 项指标"
                    else "本地评分 · 有效 $presentCount/4 项",
                    style = MaterialTheme.typography.labelSmall.tnum(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                )
            }
            val sparkNonNull = spark?.count { it != null } ?: 0
            if (spark != null && sparkNonNull >= 2) {
                Spacer(Modifier.width(12.dp))
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.width(72.dp)) {
                    Sparkline(spark, color = accent, heightDp = 38, label = "恢复分")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "近 7 天恢复分",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (expanded) {
            Spacer(Modifier.height(12.dp))
            Hairline()
            Spacer(Modifier.height(6.dp))
            recovery.parts.forEach { part ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "${part.label} · 权重 ${part.weight}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "${part.valueText} · ${part.baselineText} · ${part.note}",
                            style = MaterialTheme.typography.labelSmall.tnum(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    val partScore = part.score
                    Text(
                        partScore?.let { "$it 分" } ?: "缺",
                        style = MaterialTheme.typography.bodyMedium.tnum().copy(fontWeight = FontWeight.Medium),
                        color = when {
                            partScore == null -> MaterialTheme.colorScheme.onSurfaceVariant
                            partScore >= 85 -> Color(0xFF4F6B4A)
                            partScore >= 60 -> MaterialTheme.colorScheme.onSurface
                            else -> Color(0xFF8A4B10)
                        },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "本地透明模型：按个人 30 天基线相对偏离打分，睡眠按 7.5 小时目标；仅供个人趋势参考，不替代医疗诊断。",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 14.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            )
        }
    }
}

/** 状态卡数据：大数字 + 状态词 + 一句解读 + 右侧 7 天小趋势（单指标状态卡）。 */
private data class StatusCardData(
    val eyebrow: String,
    val value: String,
    val unit: String,
    val status: String,
    val statusColor: Color,
    val insight: String,
    val caption: String = "",
    val spark: List<HealthHistory.Point?>? = null,
    val accent: Color,
    val tintTop: Color,
    val tintBottom: Color,
    val onClick: (() -> Unit)? = null,
)

@Composable
private fun StatusCard(d: StatusCardData) {
    val cardModifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(24.dp))
        .background(Brush.linearGradient(listOf(d.tintTop, d.tintBottom)))
        .then(if (d.onClick != null) Modifier.clickable { d.onClick() } else Modifier)
        .padding(horizontal = 20.dp, vertical = 16.dp)
    Column(modifier = cardModifier) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                d.eyebrow,
                style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.8.sp),
                color = d.accent,
                modifier = Modifier.weight(1f),
            )
            if (d.onClick != null) {
                Text("详情 ›", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                // 与恢复卡同款：系统字号放大时回缩 38sp 大数字，防止整行截断
                val fontScale = LocalDensity.current.fontScale
                val shrink = if (fontScale > 1.3f) 1.3f / fontScale else 1f
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        d.value,
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = (38 * shrink).sp,
                            fontWeight = FontWeight.Medium,
                            lineHeight = (40 * shrink).sp,
                        ).tnum(),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                    if (d.unit.isNotBlank()) {
                        Spacer(Modifier.width(5.dp))
                        Text(
                            d.unit,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        d.status,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = d.statusColor,
                        maxLines = 1,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    d.insight,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 17.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (d.caption.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        d.caption,
                        style = MaterialTheme.typography.labelSmall.tnum(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    )
                }
            }
            val spark = d.spark
            if (spark != null && spark.count { it != null } >= 2) {
                Spacer(Modifier.width(12.dp))
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.width(72.dp)) {
                    Sparkline(spark, color = d.accent, heightDp = 38, label = d.eyebrow)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "近 7 天",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun buildTodayTips(): Pair<List<String>, List<String>> {
    val out = mutableListOf<String>()
    val steps = HealthHistory.avgLast("步数", 7)
    val baseSteps = HealthHistory.avgLast("步数", 30)
    if (steps != null && baseSteps != null) {
        out.add(if (steps < baseSteps * 0.9) "近 7 天步数（${HealthHistory.fmt(steps, 0)}）低于 30 天基线，建议晚饭后步行增加 10–15 分钟" else "近 7 天步数接近或高于个人基线，保持晚饭后步行习惯")
    }
    val sleep = HealthHistory.avgLast("睡眠时长(分钟)", 7)
    if (sleep != null) {
        out.add(if (sleep < 420) "近 7 天睡眠日均 ${HealthHistory.fmt(sleep / 60.0)} h，优先稳定入睡时间而非加练" else "睡眠时长处于 7 小时以上，可按计划安排力量与步行")
    }
    val rhr = HealthHistory.avgLast("静息心率(次/分)", 7)
    val rhrBase = HealthHistory.avgLast("静息心率(次/分)", 30)
    if (rhr != null && rhrBase != null && rhr > rhrBase + 3) {
        out.add("静息心率高于个人基线 ${HealthHistory.fmt(rhr - rhrBase)} bpm，今日降低强度并观察后续趋势")
    }
    val body = HealthHistory.bodySeries("体脂率(%)", 5)
    if (body.size >= 2) {
        val delta = body.last().value - body.first().value
        out.add("体脂率最近 ${body.size} 次测量变化 ${if (delta > 0) "+" else ""}${HealthHistory.fmt(delta)} 个百分点（BIA 估算，看 2–4 周趋势）")
    }
    val gaps = listOf("饮食摄入、腰围实测与主观疲劳尚未记录，限制热量缺口与恢复判断精度")
    return out.take(4) to gaps
}

@Composable
fun TrendsPage(days: Int = 45, onAskAi: (() -> Unit)? = null) {
    // 数据 → AI 交叉跳转：轻入口，把当前趋势页直接交给 AI 顾问解读
    if (onAskAi != null) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("近 $days 天趋势", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(
                "问 AI ›",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onAskAi() }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
    }
    val charts = listOf(
        "步数" to "步", "睡眠时长(分钟)" to "分钟", "静息心率(次/分)" to "bpm",
        "手腕温度(℃)" to "℃", "睡眠HRV均值(ms)" to "ms", "运动时长(分钟)" to "分钟",
        "血氧下限(%)" to "%", "活动消耗(千卡)" to "kcal",
    )
    // 指标语义色：睡眠=蓝、恢复/HRV/运动=绿、静息心率=琥珀，其余维持默认橙
    val chartColors = mapOf(
        "睡眠时长(分钟)" to MetricColors.sleep,
        "静息心率(次/分)" to MetricColors.restingHr,
        "睡眠HRV均值(ms)" to MetricColors.recovery,
        "运动时长(分钟)" to MetricColors.recovery,
    )
    charts.forEach { (key, unit) ->
        if (key == "睡眠时长(分钟)" || key == "运动时长(分钟)") {
            // 时长类趋势图统一按小时展示（90 分 → 1.5 h）
            val title = if (key == "睡眠时长(分钟)") "睡眠时长（小时）" else "运动时长（小时）"
            val pts = HealthHistory.dailySeriesSlots(key, days).map { p -> p?.copy(value = p.value / 60.0) }
            TrendChart(title, pts, "h", color = chartColors[key] ?: MetricColors.steps)
        } else {
            TrendChart(key, HealthHistory.dailySeriesSlots(key, days), unit, color = chartColors[key] ?: MetricColors.steps)
        }
        Spacer(Modifier.height(12.dp))
    }
    InfoBanner("虚线为窗口均值，实线断开处表示当日未记录（不补零）；全部为消费级趋势信号。")
}

@Composable
fun SleepPage(onAskAi: (() -> Unit)? = null) {
    if (onAskAi != null) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("近 45 天睡眠趋势", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(
                "问 AI ›",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onAskAi() }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
    }
    SectionCard("睡眠概览", "近 30 天个人基线") {
        val rows: List<Pair<String, String?>> = listOf(
            "睡眠时长日均" to HealthHistory.avgLast("睡眠时长(分钟)", 30)?.let { "${HealthHistory.fmt(it / 60.0)} h" },
            "睡眠质量百分位" to HealthHistory.avgLast("睡眠质量百分位(%)", 30)?.let { "${HealthHistory.fmt(it)}%" },
            "睡眠 HRV 均值" to HealthHistory.avgLast("睡眠HRV均值(ms)", 30)?.let { "${HealthHistory.fmt(it, 1)} ms" },
            "平均睡眠血氧" to HealthHistory.avgLast("平均睡眠血氧(%)", 30)?.let { "${HealthHistory.fmt(it)}%" },
            "睡眠呼吸率" to HealthHistory.avgLast("睡眠呼吸率(次/分)", 30)?.let { "${HealthHistory.fmt(it)} 次/分" },
            "睡眠基准心率" to HealthHistory.avgLast("睡眠基准心率(次/分)", 30)?.let { "${HealthHistory.fmt(it, 0)} bpm" },
        )
        rows.forEachIndexed { i, (k, v) ->
            GaugeRow(k, v)
            if (i < rows.lastIndex) Hairline()
        }
    }
    Spacer(Modifier.height(14.dp))
    TrendChart(
        "睡眠时长（小时）",
        HealthHistory.dailySeriesSlots("睡眠时长(分钟)", 45).map { p -> p?.copy(value = p.value / 60.0) },
        "h",
        color = MetricColors.sleep,
    )
    // 虚线图例：窗口均值虚线没有独立刻度，补一行小字说明
    Text(
        "虚线为窗口均值",
        style = MaterialTheme.typography.labelSmall,
        color = Color(0xFF7A7264),
        modifier = Modifier.padding(start = 4.dp),
    )
    Spacer(Modifier.height(12.dp))
    TrendChart("睡眠质量百分位", HealthHistory.dailySeriesSlots("睡眠质量百分位(%)", 45), "%", color = MetricColors.sleep)
    Spacer(Modifier.height(12.dp))
    TrendChart("睡眠 HRV（ms）", HealthHistory.dailySeriesSlots("睡眠HRV均值(ms)", 45), "ms", color = MetricColors.recovery)
    Spacer(Modifier.height(12.dp))
    TrendChart("手腕温度偏差（℃）", HealthHistory.dailySeriesSlots("手腕温度(℃)", 45), "℃")
    Spacer(Modifier.height(14.dp))

    SectionCard("最近 7 晚作息", "入睡 / 醒来与评估") {
        HealthHistory.daily.takeLast(7).reversed().forEach { d ->
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Text(d.date.takeLast(5), style = MaterialTheme.typography.labelSmall.tnum(), modifier = Modifier.weight(0.75f))
                Text("${d.str("入睡时间").ifBlank { "—" }} → ${d.str("醒来时间").ifBlank { "—" }}", style = MaterialTheme.typography.bodySmall.tnum(), modifier = Modifier.weight(1.5f))
                Text(d.str("睡眠时长").ifBlank { "—" }, style = MaterialTheme.typography.bodySmall.tnum(), modifier = Modifier.weight(1f), textAlign = TextAlign.End)
            }
        }
        val apnea = HealthHistory.latestDaily()?.str("睡眠呼吸暂停评估")
        if (!apnea.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            InfoBanner("最近睡眠呼吸暂停评估：$apnea（消费级筛查，异常请就医做 PSG）")
        }
    }
    Spacer(Modifier.height(14.dp))
    InfoBanner("睡眠分期来自 Health Connect（浅睡/深睡/REM/清醒），与 OPPO 主表口径一致；睡眠分期不等于 PSG 多导睡眠监测。")
}

@Composable
fun BodyPage() {
    val latest = HealthHistory.latestBody()
    val first = HealthHistory.body.firstOrNull()
    if (latest == null) {
        InfoBanner("暂无体重/体成分数据，请在「设置 → 数据源与授权 → 米家体重/体脂秤」授权并选择设备后同步。")
        return
    }
    val deviceName = latest.str("设备").ifBlank { "米家秤" }
    val hasBia = latest.num("体脂率(%)") != null
    LightHeroCard(
        eyebrow = if (hasBia) "BIA BODY COMPOSITION" else "WEIGHT TREND",
        title = deviceName,
        meta = "最近测量 ${latest.time}",
    ) {
        LightStat("体重", HealthHistory.fmt(latest.num("体重(kg)")), "kg", modifier = Modifier.weight(1f))
        LightStat("体脂率", HealthHistory.fmt(latest.num("体脂率(%)")), "%", modifier = Modifier.weight(1f))
        LightStat("肌肉量", HealthHistory.fmt(latest.num("肌肉量(kg)")), "kg", modifier = Modifier.weight(1f))
    }
    Spacer(Modifier.height(14.dp))

    if (hasBia) {
        SectionCard("体成分明细", "实测与算法估算分组展示，看趋势不看单点") {
            Text("设备直读", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            GaugeRow("即时心率", HealthHistory.fmt(latest.num("即时心率(次/分)"), 0) + " bpm")
            Spacer(Modifier.height(6.dp))
            Hairline()
            Spacer(Modifier.height(8.dp))
            Text("BIA 算法估算", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val items = listOf(
                "BMI" to HealthHistory.fmt(latest.num("BMI")),
                "内脏脂肪等级" to HealthHistory.fmt(latest.num("内脏脂肪等级"), 0),
                "基础代谢率" to HealthHistory.fmt(latest.num("基础代谢率(kcal)"), 0) + " kcal",
                "骨骼肌量" to HealthHistory.fmt(latest.num("骨骼肌量(kg)")) + " kg",
                "体水分量" to HealthHistory.fmt(latest.num("体水分量(kg)")) + " kg",
                "蛋白质量" to HealthHistory.fmt(latest.num("蛋白质量(kg)")) + " kg",
                "骨盐量" to HealthHistory.fmt(latest.num("骨盐量(kg)")) + " kg",
                "去脂体重" to HealthHistory.fmt(latest.num("去脂体重(kg)")) + " kg",
                "推测腰臀比" to HealthHistory.fmt(latest.num("推测腰臀比"), 2),
            )
            items.forEach { (k, v) -> GaugeRow(k, v) }
        }
        Spacer(Modifier.height(14.dp))
    } else {
        InfoBanner("当前接入的设备只上报体重，未提供体脂率、肌肉量等 BIA 体成分；可在「设置 → 数据源与授权 → 米家体重/体脂秤」更换为米家体脂秤。")
        Spacer(Modifier.height(14.dp))
    }

    val keys = if (hasBia) {
        listOf("体重(kg)" to "kg", "体脂率(%)" to "%", "肌肉量(kg)" to "kg", "内脏脂肪等级" to "级")
    } else {
        listOf("体重(kg)" to "kg")
    }
    keys.forEach { (k, unit) ->
        TrendChart(k, HealthHistory.bodySeries(k, 60), unit)
        Spacer(Modifier.height(12.dp))
    }
    if (first != null) {
        SectionCard("长期变化", "${first.time.take(10)} → ${latest.time.take(10)} · 共 ${HealthHistory.body.size} 次测量") {
            val changeKeys = if (hasBia) {
                listOf("体重(kg)" to "kg", "体脂率(%)" to "个百分点", "肌肉量(kg)" to "kg", "基础代谢率(kcal)" to "kcal")
            } else {
                listOf("体重(kg)" to "kg")
            }
            changeKeys.forEach { (k, u) ->
                val a = first.num(k); val b = latest.num(k)
                if (a != null && b != null) GaugeRow(k, "${HealthHistory.fmt(a)} → ${HealthHistory.fmt(b)}（${if (b - a > 0) "+" else ""}${HealthHistory.fmt(b - a)} $u）")
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    InfoBanner("未展示厂商「身体得分 / 身体年龄」等不可解释综合分；腰围请用卷尺实测交叉验证内脏脂肪趋势。")
}

@Composable
private fun BaselineRow(item: HealthHistory.BaselineItem) {
    val meanText = if (item.mean == null) "—" else {
        "${HealthHistory.fmt(item.mean)}${if (item.unit.isNotBlank()) " ${item.unit}" else ""}"
    }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(item.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            val full = item.covered >= item.total
            Text(
                "有效 ${item.covered}/${item.total} 天",
                style = MaterialTheme.typography.labelSmall.tnum(),
                color = if (full) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF8A4B10),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                meanText,
                style = MaterialTheme.typography.titleSmall.tnum().copy(fontWeight = FontWeight.SemiBold),
                textAlign = TextAlign.End,
            )
        }
        if (item.min != null && item.max != null && item.mean != null) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    HealthHistory.fmt(item.min),
                    style = MaterialTheme.typography.labelSmall.tnum().copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                val frac = if (item.max > item.min) ((item.mean - item.min) / (item.max - item.min)).toFloat().coerceIn(0f, 1f) else 0.5f
                Canvas(modifier = Modifier.weight(1f).height(10.dp)) {
                    val w = size.width
                    val h = size.height
                    val r = h / 2
                    drawRoundRect(color = Color(0xFFEDE4D9), cornerRadius = CornerRadius(r, r))
                    // 均值一侧的浅着色，指示均值在区间内的位置
                    drawRoundRect(
                        color = Color(0xFFE3C6A6),
                        size = Size(w * frac, h),
                        cornerRadius = CornerRadius(r, r),
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 4.5.dp.toPx(),
                        center = Offset(w * frac, h / 2),
                    )
                    drawCircle(
                        color = Color(0xFFC67940),
                        radius = 3.dp.toPx(),
                        center = Offset(w * frac, h / 2),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    HealthHistory.fmt(item.max),
                    style = MaterialTheme.typography.labelSmall.tnum().copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CoverageBarRow(name: String, covered: Int, total: Int) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Box(
            modifier = Modifier
                .width(92.dp)
                .height(6.dp)
                .clip(RoundedCornerShape(50))
                .background(Color(0xFFEDE4D9)),
        ) {
            val fraction = if (total <= 0) 0f else (covered.toFloat() / total).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(50))
                    .background(if (covered >= total) MaterialTheme.colorScheme.secondary else Color(0xFFD9A46E)),
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            "$covered / $total 天",
            style = MaterialTheme.typography.labelSmall.tnum(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            modifier = Modifier.width(64.dp),
        )
    }
}

@Composable
fun BaselinePage() {
    SectionCard("近 30 天个人基线", "仅作趋势提示线，不作疾病筛查") {
        Text(
            "区间条 = 最小值 – 最大值（各行独立刻度），圆点为均值位置",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        val items = HealthHistory.baselineItems(30)
        items.forEachIndexed { i, item ->
            BaselineRow(item)
            if (i < items.lastIndex) Hairline()
        }
    }
    Spacer(Modifier.height(14.dp))
    SectionCard(
        "数据完整度",
        "历史主表 ${HealthHistory.meta.optInt("daily_days")} 天 · 云端归档 ${HealthHistory.cloudArchivedDayCount} 天 + 今日热缓存 ${HealthHistory.cloudHotDayCount} 天" +
            (HealthHistory.cloudOldestDate?.let { "（$it 起）" } ?: "") +
            " · 体成分 ${HealthHistory.meta.optInt("body_count")} 次",
    ) {
        val keys = listOf(
            "步数" to "步数",
            "睡眠时长(分钟)" to "睡眠时长",
            "静息心率(次/分)" to "静息心率",
            "睡眠HRV均值(ms)" to "睡眠 HRV",
            "手腕温度(℃)" to "手腕温度偏差",
            "血氧下限(%)" to "血氧下限",
        )
        keys.forEachIndexed { i, (k, label) ->
            val (c, t) = HealthHistory.coverage(k, 30)
            CoverageBarRow(label, c, t)
            if (i < keys.lastIndex) Hairline()
        }
    }
    Spacer(Modifier.height(14.dp))
    InfoBanner("基线窗口 30 天，有效天数不足时不做均值推断。HRV、腕温、睡眠评分、BIA 体脂均为算法估计，相关≠因果。")
}

/**
 * 概览页内嵌的「日报 / 周报」卡片（不再是隐藏页）：
 * 周期切换（今日 / 近 7 天 / 近 14 天）+ 结论 + 要点 + 数据缺口 + 保存/分享。
 * 今日页「看今日 / 周报」也直接落到概览这里。
 */
@Composable
fun ReportPanel(
    days: Int,
    onDaysChange: (Int) -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val report = HealthHistory.report(days)
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionCard(
            title = "日报 · 周报",
            subtitle = report.period,
            pill = "本地生成",
            pillTone = StatusTone.SUCCESS,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(1, 7, 14).forEach { d ->
                    val selected = days == d
                    val shape = RoundedCornerShape(10.dp)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(shape)
                            .background(
                                if (selected) MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surface,
                            )
                            .border(
                                1.dp,
                                if (selected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant,
                                shape,
                            )
                            .clickable { onDaysChange(d) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (d == 1) "今日" else "近 $d 天",
                            color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(report.headline, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            report.bullets.forEachIndexed { i, b ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.secondaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${i + 1}",
                            style = MaterialTheme.typography.labelSmall.tnum(),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(b, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("数据缺口", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(2.dp))
            report.gaps.forEach { g ->
                Text("· $g", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SoftButton("保存为图片", onClick = onSave)
            SoftButton("分享摘要", primary = true, onClick = onShare)
        }
        InfoBanner("口径与 health_report.py 一致：消费级趋势信号，相关≠因果，估算≠测量，空白≠0，不替代医疗诊断。")
    }
}
