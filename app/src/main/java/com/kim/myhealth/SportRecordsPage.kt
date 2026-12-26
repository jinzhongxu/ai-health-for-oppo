package com.kim.myhealth

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val SPORT_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
private val SPORT_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d")
private val SPORT_YM: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy年M月")

/** 与 OPPO 健康列表一致的徽章配色：健走橙金、跑步橙红、力量绿、骑行蓝、游泳青、瑜伽紫、其他棕金。 */
private val WALK_GRADIENT = listOf(Color(0xFFF0A052), Color(0xFFDD7528))
private val RUN_GRADIENT = listOf(Color(0xFFF07B4F), Color(0xFFCE4C25))
private val STRENGTH_GRADIENT = listOf(Color(0xFF55CC7F), Color(0xFF1F9F58))
private val BIKE_GRADIENT = listOf(Color(0xFF5CB0EC), Color(0xFF2A78CC))
private val SWIM_GRADIENT = listOf(Color(0xFF46C6D8), Color(0xFF178FAA))
private val YOGA_GRADIENT = listOf(Color(0xFFA98CF0), Color(0xFF7A5BD0))
private val OTHER_GRADIENT = listOf(Color(0xFFCFA070), Color(0xFF9C6A3C))

private enum class MiniGlyph { CLOCK, FLAME, HEART }

/**
 * 今日页「最近运动」卡：展示最新一条运动记录概要 + 总数，点击进入完整运动记录列表。
 * 数据来自 [SportRecords]（OPPO 云端 metaData，仅列表概要，不含详情轨迹）。
 */
@Composable
fun SportRecentCard(onOpenAll: () -> Unit) {
    val records = SportRecords.all
    val syncing = SportRecordSync.syncing
    val progress = SportRecordSync.progress
    val latest = records.firstOrNull()
    SectionCard(
        title = "最近运动",
        subtitle = when {
            records.isNotEmpty() -> "共 ${records.size} 条 · OPPO 健康云端"
            syncing -> "正在同步运动记录"
            else -> "OPPO 健康云端运动记录"
        },
    ) {
        if (latest == null) {
            if (syncing) {
                InlineProgress(progress.ifBlank { "正在同步运动记录…" })
            } else {
                Text(
                    "暂无运动记录",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "OPPO 健康云端有运动后会自动增量同步到这里（只同步概要，不下载逐点详情文件）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "打开运动记录 ›",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenAll)
                    .padding(vertical = 4.dp, horizontal = 2.dp),
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SportBadge(latest, 40.dp)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            latest.sportName,
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            primaryMetric(latest),
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            clockText(latest.durationMs) +
                                latest.caloriesKcal?.let { " · ${kcalText(it)}" }.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    dateShort(latest),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                if (syncing) {
                    CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        progress.ifBlank { "正在同步运动记录…" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                Text(
                    "查看全部 ${records.size} 条 ›",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onOpenAll)
                        .padding(vertical = 4.dp, horizontal = 2.dp),
                )
            }
        }
    }
}

/**
 * 运动记录列表页（数据页 → 运动，dataSubTab = 7）。
 *
 * 布局对齐 OPPO 健康「全部运动记录」，配色/字体沿用本 App 的暖米白 + 香槟金主题：
 *  - 顶部总览：大号总时长 + 次数胶囊 + 累计距离/消耗；
 *  - 按月分组（倒序）：月份标题 + 当月时长小字；
 *  - 白底圆角卡片：左侧运动类型渐变圆形徽章，中间「项目 + 主指标（距离/时长）」与
 *    「时长 · 消耗 · 均心率」小字行，右侧日期。不进入单次详情。
 */
@Composable
fun SportRecordsPage(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues,
    onOpenDetail: (SportRecords.SportRecord) -> Unit = {},
) {
    val records = SportRecords.all
    val syncing = SportRecordSync.syncing
    val progress = SportRecordSync.progress
    // 运动类型筛选：全部 + 按 sportName 归类去重，选中态跨进程重建保留
    var selectedType by rememberSaveable { mutableStateOf("全部") }
    val sportTypes = remember(records) { records.map { it.sportName }.distinct() }
    val filtered = remember(records, selectedType) {
        when {
            selectedType == "全部" -> records
            else -> records.filter { it.sportName == selectedType }.ifEmpty { records }
        }
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (records.isEmpty()) {
            if (syncing) {
                item(key = "sync-progress") {
                    InlineProgress(progress.ifBlank { "正在同步运动记录…" })
                }
            }
            item(key = "empty") {
                SectionCard(
                    title = "暂无运动记录",
                    subtitle = "OPPO 健康云端运动记录（仅概要，不含详情文件）",
                ) {
                    Text(
                        "运动结束后手表会把记录上传到 OPPO 健康云端，App 打开或下拉刷新时会按官方增量方式自动同步；" +
                            "也可到「设置 → 数据源与授权 → 立即同步」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            return@LazyColumn
        }
        item(key = "summary") { SportSummaryHeader(records) }
        item(key = "type-filter") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = selectedType == "全部",
                    onClick = { selectedType = "全部" },
                    label = { Text("全部") },
                )
                sportTypes.forEach { t ->
                    FilterChip(
                        selected = selectedType == t,
                        onClick = { selectedType = t },
                        label = { Text(t, maxLines = 1) },
                    )
                }
            }
        }
        if (syncing) {
            item(key = "sync-progress") {
                InlineProgress(progress.ifBlank { "正在同步运动记录…" })
            }
        }
        val byMonth = filtered.groupBy {
            YearMonth.from(Instant.ofEpochMilli(it.startTs).atZone(SPORT_ZONE))
        }
        byMonth.forEach { (ym, list) ->
            item(key = "m-$ym") { SportMonthHeader(ym, list) }
            items(list, key = { it.version }) { r ->
                SportCard(r, onClick = { onOpenDetail(r) })
            }
        }
    }
}

/** 顶部总览：总时长大数字（数字大、单位小，基线对齐）+ 次数胶囊 + 累计距离/消耗。 */
@Composable
private fun SportSummaryHeader(records: List<SportRecords.SportRecord>) {
    val totalMs = records.sumOf { it.durationMs }
    val totalKm = records.sumOf { it.distanceM ?: 0.0 } / 1000.0
    val totalKcal = records.sumOf { it.caloriesKcal ?: 0.0 }
    Column(modifier = Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "总时长",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(2.dp))
                TotalDurationText(totalMs)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 13.dp, vertical = 7.dp),
            ) {
                Text(
                    "${records.size} 次",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        val extras = buildList {
            if (totalKm > 0.0) add("累计 ${HealthHistory.fmt(totalKm, 1)} 公里")
            if (totalKcal > 0.0) add("消耗 ${wholeNumber(totalKcal)} 千卡")
        }
        if (extras.isNotEmpty()) {
            Text(
                extras.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "点击任意记录查看逐点详情（心率 / 配速 / 分段 / 轨迹，首次按需下载）",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun TotalDurationText(ms: Long) {
    val totalMin = (ms / 60_000.0).roundToInt().coerceAtLeast(0)
    val hours = totalMin / 60
    val mins = totalMin % 60
    val big = MaterialTheme.typography.titleLarge.copy(
        fontSize = 30.sp,
        lineHeight = 34.sp,
        fontWeight = FontWeight.SemiBold,
    ).tnum()
    Row {
        if (hours > 0) {
            Text(
                "$hours",
                style = big,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.alignByBaseline(),
            )
            Spacer(Modifier.width(3.dp))
            Text(
                "小时",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.alignByBaseline(),
            )
            if (mins > 0) Spacer(Modifier.width(7.dp))
        }
        if (mins > 0 || hours == 0) {
            Text(
                "$mins",
                style = big,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.alignByBaseline(),
            )
            Spacer(Modifier.width(3.dp))
            Text(
                "分钟",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.alignByBaseline(),
            )
        }
    }
}

/** 月份分组头：左侧「2026年12月」，右侧当月总时长。 */
@Composable
private fun SportMonthHeader(ym: YearMonth, list: List<SportRecords.SportRecord>) {
    val ms = list.sumOf { it.durationMs }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            SPORT_YM.format(ym),
            style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Text(
            monthDurationText(ms),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 运动卡片：左彩色圆形徽章 → 名称 + 距离/时长 → 时长·消耗·心率小字行 → 右侧日期。 */
@Composable
private fun SportCard(r: SportRecords.SportRecord, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SportBadge(r, 46.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        r.sportName,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        primaryMetric(r),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MiniGlyph(MiniGlyph.CLOCK, Modifier.size(11.dp))
                    Spacer(Modifier.width(3.dp))
                    Text(
                        clockText(r.durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    r.caloriesKcal?.let { kcal ->
                        Spacer(Modifier.width(10.dp))
                        MiniGlyph(MiniGlyph.FLAME, Modifier.size(11.dp))
                        Spacer(Modifier.width(3.dp))
                        Text(
                            kcalText(kcal),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    r.avgHr?.let { hr ->
                        Spacer(Modifier.width(10.dp))
                        MiniGlyph(MiniGlyph.HEART, Modifier.size(10.dp))
                        Spacer(Modifier.width(3.dp))
                        Text(
                            "${wholeNumber(hr)} bpm",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                dateShort(r),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

/**
 * 左侧圆形渐变徽章 + 白色运动图标。
 *
 * 图标为本项目自绘的原创矢量图（ic_sport_*），按运动类型归类选择，白色着色叠在类型渐变圆底上。
 */
@Composable
private fun SportBadge(r: SportRecords.SportRecord, size: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.linearGradient(sportGradient(r.sportMode))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(sportIconRes(r.sportMode)),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(size * 0.94f),
        )
    }
}

/** sportMode → 本项目图标（按运动类型归类，仅覆盖常见类型）。 */
private fun sportIconRes(mode: Int): Int = when (mode) {
    1, 41 -> R.drawable.ic_sport_walk
    2, 13, 40 -> R.drawable.ic_sport_run_outdoor
    10, 14, 21 -> R.drawable.ic_sport_run
    3 -> R.drawable.ic_sport_bike
    7 -> R.drawable.ic_sport_swim
    809 -> R.drawable.ic_sport_open_water_swim
    5 -> R.drawable.ic_sport_climb
    211 -> R.drawable.ic_sport_strength
    231 -> R.drawable.ic_sport_pro_strength
    209 -> R.drawable.ic_sport_aerobics
    229 -> R.drawable.ic_sport_chest
    9 -> R.drawable.ic_sport_fitness
    12, 107 -> R.drawable.ic_sport_yoga
    else -> R.drawable.ic_sport_default
}

/** sportMode → 圆底渐变（走/爬橙金、跑橙红、力量/操课绿、骑行蓝、游泳青、瑜伽紫）。 */
private fun sportGradient(mode: Int): List<Color> = when (mode) {
    1, 41, 5 -> WALK_GRADIENT
    2, 10, 13, 14, 21, 40 -> RUN_GRADIENT
    3 -> BIKE_GRADIENT
    7, 809 -> SWIM_GRADIENT
    211, 231, 209, 229, 9 -> STRENGTH_GRADIENT
    12, 107 -> YOGA_GRADIENT
    else -> OTHER_GRADIENT
}

/** 小字前的线性/剪影小图标（时钟 / 火焰 / 心形），随 onSurfaceVariant 着色。 */
@Composable
private fun MiniGlyph(kind: MiniGlyph, modifier: Modifier = Modifier) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
    Canvas(modifier = modifier) {
        val s = size.minDimension
        val sw = s * 0.13f
        when (kind) {
            MiniGlyph.CLOCK -> {
                drawCircle(tint, radius = s * 0.4f, center = Offset(s * 0.5f, s * 0.5f), style = Stroke(width = sw))
                drawLine(tint, Offset(s * 0.5f, s * 0.5f), Offset(s * 0.5f, s * 0.27f), sw, StrokeCap.Round)
                drawLine(tint, Offset(s * 0.5f, s * 0.5f), Offset(s * 0.67f, s * 0.6f), sw, StrokeCap.Round)
            }
            MiniGlyph.FLAME -> {
                val p = Path().apply {
                    moveTo(s * 0.56f, s * 0.06f)
                    cubicTo(s * 0.66f, s * 0.26f, s * 0.86f, s * 0.4f, s * 0.83f, s * 0.6f)
                    cubicTo(s * 0.8f, s * 0.8f, s * 0.64f, s * 0.94f, s * 0.47f, s * 0.93f)
                    cubicTo(s * 0.28f, s * 0.92f, s * 0.13f, s * 0.76f, s * 0.15f, s * 0.56f)
                    cubicTo(s * 0.18f, s * 0.64f, s * 0.27f, s * 0.66f, s * 0.31f, s * 0.55f)
                    cubicTo(s * 0.34f, s * 0.38f, s * 0.47f, s * 0.26f, s * 0.56f, s * 0.06f)
                    close()
                }
                drawPath(p, tint)
            }
            MiniGlyph.HEART -> {
                val p = Path().apply {
                    moveTo(s * 0.5f, s * 0.86f)
                    cubicTo(s * 0.12f, s * 0.6f, s * 0.1f, s * 0.26f, s * 0.32f, s * 0.21f)
                    cubicTo(s * 0.42f, s * 0.18f, s * 0.5f, s * 0.26f, s * 0.5f, s * 0.34f)
                    cubicTo(s * 0.5f, s * 0.26f, s * 0.58f, s * 0.18f, s * 0.68f, s * 0.21f)
                    cubicTo(s * 0.9f, s * 0.26f, s * 0.88f, s * 0.6f, s * 0.5f, s * 0.86f)
                    close()
                }
                drawPath(p, tint)
            }
        }
    }
}

// ---------- 文案/格式 ----------

/** 首行主指标：有距离显示「4.13 公里」，否则显示时长（如「17 分钟」）。 */
private fun primaryMetric(r: SportRecords.SportRecord): String {
    val dist = r.distanceM
    if (dist != null && dist > 0.0) return "${HealthHistory.fmt(dist / 1000.0, 2)} 公里"
    return durationInline(r.durationMs)
}

private fun durationInline(ms: Long): String {
    val totalMin = (ms / 60_000.0).roundToInt()
    if (totalMin < 1) return "<1 分钟"
    if (totalMin < 60) return "$totalMin 分钟"
    val h = totalMin / 60
    val m = totalMin % 60
    return if (m == 0) "$h 小时" else "$h 小时 $m 分"
}

/** 月分组 / 总览用："20 小时 34 分" / "34 分钟"。 */
private fun monthDurationText(ms: Long): String {
    val totalMin = (ms / 60_000.0).roundToInt().coerceAtLeast(0)
    val h = totalMin / 60
    val m = totalMin % 60
    return when {
        h <= 0 -> "$m 分钟"
        m == 0 -> "$h 小时"
        else -> "$h 小时 $m 分"
    }
}

/** 秒表样式：mm:ss（超过 1 小时仍以总分钟计，如 65:00）。 */
private fun clockText(ms: Long): String {
    val totalSec = (ms / 1000.0).roundToInt().coerceAtLeast(0)
    return String.format(Locale.US, "%d:%02d", totalSec / 60, totalSec % 60)
}

private fun kcalText(kcal: Double): String = "${wholeNumber(kcal)} 千卡"

private fun wholeNumber(v: Double): String = String.format(Locale.CHINA, "%,d", v.roundToInt())

private fun dateShort(r: SportRecords.SportRecord): String {
    if (r.startTs <= 0L) return "—"
    return SPORT_DAY.format(Instant.ofEpochMilli(r.startTs).atZone(SPORT_ZONE))
}
