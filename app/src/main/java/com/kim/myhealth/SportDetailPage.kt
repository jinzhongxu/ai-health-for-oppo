package com.kim.myhealth

import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val DETAIL_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
private val DETAIL_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")
private val DETAIL_COLOR_PACE = Color(0xFF3F9153)
private val DETAIL_COLOR_HR = Color(0xFFD15A45)
private val DETAIL_COLOR_CAD = Color(0xFF2F8F83)
private val DETAIL_COLOR_ELEV = Color(0xFFC0873B)
private val DETAIL_COLOR_TRACK = Color(0xFFD98A4E)

/**
 * 单次运动详情页（第一期：核心数据，不做 OPPO 专有评分/算法）。
 *
 * 数据来源：本地缓存的原始详情文件；没有缓存时由 [SportDetails.loadUi] 按需下载解密。
 * 展示：核心指标、GPS 轨迹示意、每公里分段、心率/配速/步频/海拔曲线、跑步姿势均值。
 */
@Composable
fun SportDetailScreen(
    record: SportRecords.SportRecord,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var reloadKey by remember(record.version) { mutableIntStateOf(0) }
    var loading by remember(record.version) { mutableStateOf(true) }
    var data by remember(record.version) { mutableStateOf<SportDetails.DetailUi?>(null) }
    var error by remember(record.version) { mutableStateOf<String?>(null) }
    var step by remember(record.version) { mutableStateOf<SportDetails.LoadStep?>(null) }

    LaunchedEffect(record.version, reloadKey) {
        loading = true
        data = null
        error = null
        step = null
        val result = runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                SportDetails.loadUi(context, record) { s -> step = s }
            }
        }.getOrNull()
        if (result?.ok == true && result.data != null) {
            data = result.data
        } else {
            error = result?.message ?: "无法读取逐点详情"
        }
        loading = false
    }

    BackHandler(onBack = onBack)

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            loading -> Column(modifier = Modifier.fillMaxSize()) {
                DetailTopBar(record, onBack)
                DetailLoading(step)
            }
            data != null -> DetailContent(record, data!!, onBack)
            else -> Column(modifier = Modifier.fillMaxSize()) {
                DetailTopBar(record, onBack)
                DetailError(error ?: "加载失败", onRetry = { reloadKey++ })
            }
        }
    }
}

@Composable
private fun DetailTopBar(record: SportRecords.SportRecord, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "返回",
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                record.sportName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                detailSubtitle(record),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DetailLoading(step: SportDetails.LoadStep?) {
    Box(modifier = Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(14.dp))
            Text(
                when (step) {
                    SportDetails.LoadStep.DOWNLOADING -> "正在从 OPPO 健康云端下载…"
                    SportDetails.LoadStep.DECRYPTING -> "正在解密…"
                    SportDetails.LoadStep.PARSING -> "正在解析数据…"
                    // 缓存命中或阶段未上报：不显示具体阶段文案
                    else -> "正在准备逐点详情…"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(0.62f),
                strokeCap = StrokeCap.Round,
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
            if (step == null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "首次查看会从 OPPO 健康云端下载并解密\n之后直接读取本机缓存",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun DetailError(message: String, onRetry: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp)),
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text(
                    "无法获取逐点详情",
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                val configHint = message.contains("未配置") || message.contains("凭证")
                Text(
                    if (configHint) "逐点详情需要 App 自行配置 OPPO 云端直连并导入凭证；当前可返回列表查看运动概要。"
                    else "该记录可能不包含逐点详情文件，或云端暂不可用；返回列表仍可查看运动概要。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                Button(onClick = onRetry, shape = RoundedCornerShape(12.dp)) { Text("重试") }
            }
        }
    }
}

@Composable
private fun DetailContent(
    record: SportRecords.SportRecord,
    ui: SportDetails.DetailUi,
    onBack: () -> Unit,
) {
    val route = ui.route?.takeIf { it.points.isNotEmpty() }
    val headerHeight = (LocalConfiguration.current.screenHeightDp * 0.50f).coerceIn(340f, 520f).dp
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val mapFadeThresholdPx = with(density) { headerHeight.toPx() * 0.82f }
    val showTopBarFade by remember(route, mapFadeThresholdPx) {
        derivedStateOf {
            route != null &&
                (listState.firstVisibleItemIndex > 0 ||
                    listState.firstVisibleItemScrollOffset > mapFadeThresholdPx)
        }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(modifier = Modifier.fillMaxSize(), state = listState) {
            item(key = "detail") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (route != null) {
                        DetailMapHeader(route, headerHeight, onBack)
                    } else {
                        DetailTopBar(record, onBack)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (route != null) {
                                    Modifier
                                        .offset(y = (-28).dp)
                                        .background(
                                            MaterialTheme.colorScheme.surface,
                                            RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                                        )
                                } else {
                                    Modifier
                                },
                            )
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp)
                            .padding(top = if (route != null) 18.dp else 4.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (route != null) {
                            Column(modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
                                Text(
                                    record.sportName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    detailSubtitle(record),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        DetailHeroCard(ui)
                        if (ui.splits.isNotEmpty()) {
                            DetailSplitsCard(ui.splits, ui.avgPaceSecPerKm)
                        }
                        ui.curves.hr?.let { hr ->
                            SportChartCard(
                                title = "心率",
                                color = DETAIL_COLOR_HR,
                                values = hr,
                                bucketSec = ui.curves.resolutionSec,
                                spanSec = ui.curves.spanSec,
                                stat1Label = "平均心率",
                                stat1Value = ui.avgHr?.let { "${it.roundToInt()} 次/分" } ?: "—",
                                stat2Label = "最高心率",
                                stat2Value = ui.maxHr?.let { "$it 次/分" } ?: "—",
                            )
                        }
                        ui.curves.pace?.let { pace ->
                            SportChartCard(
                                title = "配速",
                                color = DETAIL_COLOR_PACE,
                                values = pace,
                                bucketSec = ui.curves.resolutionSec,
                                spanSec = ui.curves.spanSec,
                                stat1Label = "平均配速",
                                stat1Value = ui.avgPaceSecPerKm?.let { paceText(it) + "/公里" } ?: "—",
                                stat2Label = "最快配速",
                                stat2Value = ui.bestPaceSecPerKm?.let { paceText(it) + "/公里" } ?: "—",
                                invertY = true,
                            )
                        }
                        ui.curves.cadence?.let { cad ->
                            SportChartCard(
                                title = "步频",
                                color = DETAIL_COLOR_CAD,
                                values = cad,
                                bucketSec = ui.curves.resolutionSec,
                                spanSec = ui.curves.spanSec,
                                stat1Label = "平均步频",
                                stat1Value = ui.avgCadence?.let { "${it.roundToInt()} 步/分" } ?: "—",
                                stat2Label = "最高步频",
                                stat2Value = ui.maxCadence?.let { "$it 步/分" } ?: "—",
                            )
                        }
                        ui.curves.elevation?.let { elev ->
                            SportChartCard(
                                title = "海拔",
                                color = DETAIL_COLOR_ELEV,
                                values = elev,
                                bucketSec = ui.curves.resolutionSec,
                                spanSec = ui.curves.spanSec,
                                stat1Label = "累计爬升",
                                stat1Value = ui.climbM?.let { "${it.roundToInt()} 米" } ?: "—",
                                stat2Label = "最高海拔",
                                stat2Value = ui.maxElevationM?.let { "${it.roundToInt()} 米" } ?: "—",
                            )
                        }
                        if (ui.hasRunningForm) DetailRunningFormCard(ui)
                        Text(
                            (if (ui.cached) "数据来源：本机缓存的运动详情文件。" else "数据来源：本次从 OPPO 健康云端下载并已缓存本机。") +
                                "分段按逐秒累计距离每 1 公里切分，与 OPPO 健康可能相差数秒；海拔与跑姿来自设备算法，仅供参考。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }
        // 滚动离开地图后：常驻精简顶栏（返回 + 标题），背景用 surface 渐变盖住状态栏与地图残留，
        // 避免内容文字与系统图标重叠；随 showTopBarFade 出现/消失
        if (showTopBarFade) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0f to MaterialTheme.colorScheme.surface,
                            0.78f to MaterialTheme.colorScheme.surface,
                            1f to MaterialTheme.colorScheme.surface.copy(alpha = 0f),
                        ),
                    ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Text(
                        record.sportName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

/**
 * 仿 OPPO 健康详情页：地图铺满顶部做背景，状态栏/标题浮在图上，下方内容以圆角面板压住地图底部。
 */
@Composable
private fun DetailMapHeader(
    route: SportDetails.DetailRoute,
    height: Dp,
    onBack: () -> Unit,
) {
    val useMap = AmapSupport.configured
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (useMap) {
            AmapRouteMap(route = route, modifier = Modifier.fillMaxSize())
        } else {
            val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            val kmPaint = remember {
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textAlign = Paint.Align.CENTER
                    color = android.graphics.Color.parseColor("#2E2620")
                    isFakeBoldText = true
                }
            }
            RouteCanvas(route, gridColor, kmPaint, Modifier.fillMaxSize().padding(26.dp))
        }

        // 顶部浅色渐变，保证状态栏图标与返回箭头在底图上清晰
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(132.dp)
                .background(
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = 0.52f),
                        0.45f to Color.White.copy(alpha = 0.12f),
                        1f to Color.Transparent,
                    ),
                ),
        )

        // 返回箭头：半透明圆底，保证在任意浅/深底图上可读
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                onClick = onBack,
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.6f)),
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = Color(0xFF2E2620),
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        // 图例胶囊：靠右避开左下角的高德 logo，并上移避免被下方圆角面板遮住
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 44.dp)
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.88f))
                .border(1.dp, Color.Black.copy(alpha = 0.08f), RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LegendDot(Color(0xFF3E9B63))
            Spacer(Modifier.width(4.dp))
            Text("起点", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.width(10.dp))
            LegendDot(Color(0xFFC84B3A))
            Spacer(Modifier.width(4.dp))
            Text("终点", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
            if (route.kmMarkers.isNotEmpty()) {
                Spacer(Modifier.width(10.dp))
                LegendDot(Color.White, border = DETAIL_COLOR_TRACK)
                Spacer(Modifier.width(4.dp))
                Text("每公里", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.width(10.dp))
            Text(
                if (useMap) "底图 © 高德地图" else "示意轨迹",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------- 顶部核心指标 ----------

@Composable
private fun DetailHeroCard(ui: SportDetails.DetailUi) {
    // 大字号（fontScale > 1.3）时核心数字缩小 20%，避免 34sp 数字换行/截断；单位与标签字号不变
    val fs = LocalDensity.current.fontScale
    val heroNumberSp = (34f / max(fs, 1f) * (if (fs > 1.3f) 0.8f * fs else fs)).sp
    val heroNumberLineSp = (38f / max(fs, 1f) * (if (fs > 1.3f) 0.8f * fs else fs)).sp
    Card(
        modifier = Modifier
            .fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            if (ui.distanceM > 0) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        String.format(Locale.US, "%.2f", ui.distanceM / 1000.0),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = heroNumberSp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = heroNumberLineSp,
                        ).tnum(),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "公里",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
            } else {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        detailClock(ui.durationSec),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = heroNumberSp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = heroNumberLineSp,
                        ).tnum(),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "时长",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
            }

            val topStats: List<Pair<String, String>> = if (ui.distanceM > 0) {
                listOfNotNull(
                    "时长" to detailClock(ui.durationSec),
                    ui.avgPaceSecPerKm?.let { "平均配速" to paceText(it) + "/公里" },
                )
            } else {
                listOfNotNull(
                    ui.caloriesKcal?.let { "动态消耗" to "${it.roundToInt()} 千卡" },
                    ui.avgHr?.let { "平均心率" to "${it.roundToInt()} 次/分" },
                )
            }
            val topLabels = topStats.map { it.first }.toSet()
            val cells = buildList {
                ui.avgHr?.let { add("平均心率" to "${it.roundToInt()} 次/分") }
                ui.maxHr?.let { add("最高心率" to "$it 次/分") }
                ui.avgCadence?.takeIf { it > 0 }?.let { add("平均步频" to "${it.roundToInt()} 步/分") }
                ui.steps?.let { add("步数" to "$it 步") }
                ui.caloriesKcal?.let { add("动态消耗" to "${it.roundToInt()} 千卡") }
                ui.climbM?.takeIf { it > 0 }?.let { add("累计爬升" to "${it.roundToInt()} 米") }
                if (ui.hasRunningForm) {
                    ui.avgStrideCm?.takeIf { it > 0 }?.let { add("平均步幅" to String.format(Locale.US, "%.2f 米", it / 100.0)) }
                }
            }.filter { it.first !in topLabels }

            if (topStats.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    topStats.forEach { (label, value) ->
                        HeroStat(label, value, Modifier.weight(1f))
                    }
                }
            }

            if (cells.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(12.dp))
                cells.chunked(2).forEach { row ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        HeroCell(row[0].first, row[0].second, Modifier.weight(1f))
                        if (row.size > 1) HeroCell(row[1].first, row[1].second, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            value,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold).tnum(),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        Spacer(Modifier.height(1.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun HeroCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold).tnum(),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}

// ---------- 轨迹 ----------

@Composable
private fun RouteCanvas(
    route: SportDetails.DetailRoute,
    gridColor: Color,
    kmPaint: Paint,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.padding(14.dp)) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val pts = route.points
        val minLat = pts.minOf { it.lat }
        val maxLat = pts.maxOf { it.lat }
        val minLon = pts.minOf { it.lon }
        val maxLon = pts.maxOf { it.lon }
        val cosLat = cos(Math.toRadians((minLat + maxLat) / 2.0)).coerceAtLeast(0.2)
        val spanX = max((maxLon - minLon) * cosLat, 1e-6)
        val spanY = max(maxLat - minLat, 1e-6)
        val scale = min(w / spanX.toFloat(), h / spanY.toFloat())
        val offsetX = (w - spanX.toFloat() * scale) / 2f
        val offsetY = (h - spanY.toFloat() * scale) / 2f
        fun xOf(lon: Double): Float = offsetX + ((lon - minLon) * cosLat).toFloat() * scale
        fun yOf(lat: Double): Float = offsetY + ((maxLat - lat)).toFloat() * scale

        // 背景参考线，避免纯空白
        for (k in 1..2) {
            val gx = w * k / 3f
            drawLine(gridColor, Offset(gx, 0f), Offset(gx, h), 1.dp.toPx())
        }
        for (k in 1..2) {
            val gy = h * k / 3f
            drawLine(gridColor, Offset(0f, gy), Offset(w, gy), 1.dp.toPx())
        }

        val path = Path()
        pts.forEachIndexed { i, p ->
            val x = xOf(p.lon)
            val y = yOf(p.lat)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path,
            Color.White.copy(alpha = 0.85f),
            style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            path,
            DETAIL_COLOR_TRACK,
            style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // 每公里标记
        val showNumbers = route.kmMarkers.size <= 20
        kmPaint.textSize = 8.5.sp.toPx()
        route.kmMarkers.forEachIndexed { i, p ->
            val c = Offset(xOf(p.lon), yOf(p.lat))
            drawCircle(Color.White, radius = 7.5.dp.toPx(), center = c)
            drawCircle(DETAIL_COLOR_TRACK, radius = 7.5.dp.toPx(), center = c, style = Stroke(width = 1.3.dp.toPx()))
            if (showNumbers) {
                val label = (i + 1).toString()
                val baseline = c.y - (kmPaint.descent() + kmPaint.ascent()) / 2f
                drawContext.canvas.nativeCanvas.drawText(label, c.x, baseline, kmPaint)
            }
        }

        // 终点（红点）+ 起点（绿色圆环：与终点重合时仍能分辨）
        val start = Offset(xOf(route.start.lon), yOf(route.start.lat))
        val end = Offset(xOf(route.end.lon), yOf(route.end.lat))
        val apart = (start - end).getDistance() > 9.dp.toPx()
        if (apart) {
            drawCircle(Color.White, radius = 6.5.dp.toPx(), center = start)
            drawCircle(Color(0xFF3E9B63), radius = 4.2.dp.toPx(), center = start)
        } else {
            drawCircle(Color.White, radius = 7.5.dp.toPx(), center = start)
        }
        drawCircle(Color.White, radius = 6.5.dp.toPx(), center = end)
        drawCircle(Color(0xFFC84B3A), radius = 4.2.dp.toPx(), center = end)
        if (!apart) {
            drawCircle(
                Color(0xFF3E9B63),
                radius = 7.0.dp.toPx(),
                center = start,
                style = Stroke(width = 2.2.dp.toPx()),
            )
        }
    }
}

@Composable
private fun LegendDot(fill: Color, border: Color? = null) {
    Box(
        modifier = Modifier
            .size(8.dp)
            .clip(RoundedCornerShape(50))
            .background(fill)
            .then(if (border != null) Modifier.border(1.dp, border, RoundedCornerShape(50)) else Modifier),
    )
}

// ---------- 每公里分段 ----------

@Composable
private fun DetailSplitsCard(splits: List<SportDetails.DetailSplit>, avgPace: Double?) {
    Card(
        modifier = Modifier
            .fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 2.dp)) {
                Text(
                    "分段",
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "每公里 · 由逐秒距离切分",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                Text("分段", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(30.dp))
                Text("距离", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(64.dp))
                Text("用时", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(56.dp))
                Text("平均配速", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(66.dp))
                Text("平均心率", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            splits.forEachIndexed { i, s ->
                val pace = s.paceSecPerKm
                val faster = pace != null && avgPace != null && pace <= avgPace
                val paceColor = if (faster) DETAIL_COLOR_PACE else DETAIL_COLOR_ELEV
                // 慢段底色用暖中性色，避免橙色文字叠橙色底在浅色模式下发灰
                val paceBg = if (faster) paceColor.copy(alpha = 0.12f) else Color(0xFFF5E9DB)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
                ) {
                    Text(
                        s.index.toString(),
                        style = MaterialTheme.typography.labelMedium.tnum(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(30.dp),
                    )
                    Text(
                        String.format(Locale.US, "%.2f 公里", s.distanceM / 1000.0),
                        style = MaterialTheme.typography.labelSmall.tnum(),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        modifier = Modifier.width(64.dp),
                    )
                    Text(
                        detailClock(s.durationSec),
                        style = MaterialTheme.typography.labelSmall.tnum(),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        modifier = Modifier.width(56.dp),
                    )
                    Box(modifier = Modifier.width(66.dp)) {
                        Text(
                            pace?.let { paceText(it) } ?: "—",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold).tnum(),
                            color = paceColor,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(paceBg)
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                    Text(
                        s.avgHr?.let { "${it.roundToInt()} 次/分" } ?: "—",
                        style = MaterialTheme.typography.labelSmall.tnum(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (i != splits.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                }
            }
        }
    }
}

// ---------- 曲线图 ----------

@Composable
private fun SportChartCard(
    title: String,
    color: Color,
    values: List<Double?>,
    bucketSec: Int,
    spanSec: Double,
    stat1Label: String,
    stat1Value: String,
    stat2Label: String,
    stat2Value: String,
    invertY: Boolean = false,
) {
    val valid = values.filterNotNull()
    if (valid.size < 2) return
    Card(
        modifier = Modifier
            .fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "每 ${bucketSec} 秒均值",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stat1Label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stat1Value,
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold).tnum(),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(stat2Label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stat2Value,
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold).tnum(),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            SportLineChart(
                values = values,
                color = color,
                invertY = invertY,
                description = "${title}曲线：${stat1Label} ${stat1Value}，${stat2Label} ${stat2Value}，共 ${valid.size} 个采样点",
            )
            Spacer(Modifier.height(5.dp))
            val axisStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp).tnum()
            val axisColor = MaterialTheme.colorScheme.onSurfaceVariant
            if (spanSec >= 120) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text("0 分", style = axisStyle, color = axisColor)
                    Spacer(Modifier.weight(1f))
                    Text("${(spanSec / 120.0).roundToInt()} 分", style = axisStyle, color = axisColor)
                    Spacer(Modifier.weight(1f))
                    Text("${(spanSec / 60.0).roundToInt()} 分", style = axisStyle, color = axisColor)
                }
            } else {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text("0 秒", style = axisStyle, color = axisColor)
                    Spacer(Modifier.weight(1f))
                    Text("${(spanSec / 2).roundToInt()} 秒", style = axisStyle, color = axisColor)
                    Spacer(Modifier.weight(1f))
                    Text("${spanSec.roundToInt()} 秒", style = axisStyle, color = axisColor)
                }
            }
        }
    }
}

@Composable
private fun SportLineChart(values: List<Double?>, color: Color, invertY: Boolean, description: String = "") {
    val valid = values.filterNotNull()
    if (valid.size < 2) return
    val rawLo = valid.min()
    val rawHi = valid.max()
    val span = max(rawHi - rawLo, if (rawHi == 0.0) 1.0 else abs(rawHi) * 0.06)
    val yMin = rawLo - span * 0.12
    val yMax = rawHi + span * 0.12
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val meanColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    val mean = valid.average()

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(104.dp)
            .then(
                if (description.isNotBlank()) {
                    Modifier.semantics { contentDescription = description }
                } else {
                    Modifier
                },
            ),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val padTop = 5.dp.toPx()
        val padBottom = 4.dp.toPx()
        val chartH = (h - padTop - padBottom).coerceAtLeast(1f)
        fun xOf(i: Int): Float = if (values.size <= 1) 0f else i / (values.size - 1).toFloat() * w
        fun yOf(v: Double): Float {
            val f = ((v - yMin) / (yMax - yMin)).coerceIn(0.0, 1.0).toFloat()
            val fromTop = if (invertY) f else 1f - f
            return padTop + fromTop * chartH
        }

        // 横向网格线
        for (k in 0..3) {
            val y = padTop + chartH * k / 3f
            drawLine(gridColor.copy(alpha = 0.7f), Offset(0f, y), Offset(w, y), 1.dp.toPx())
        }
        // 均值虚线
        val my = yOf(mean)
        var x = 0f
        val dash = 5.dp.toPx()
        val gap = 6.dp.toPx()
        while (x < w) {
            drawLine(meanColor, Offset(x, my), Offset(min(x + dash, w), my), 1.3.dp.toPx(), cap = StrokeCap.Round)
            x += dash + gap
        }

        // 连续段（null 断开）
        val segments = ArrayList<ArrayList<Pair<Int, Double>>>()
        var cur = ArrayList<Pair<Int, Double>>()
        values.forEachIndexed { i, v ->
            if (v == null) {
                if (cur.isNotEmpty()) { segments.add(cur); cur = ArrayList() }
            } else {
                cur.add(i to v)
            }
        }
        if (cur.isNotEmpty()) segments.add(cur)

        val fillBrush = Brush.verticalGradient(
            colors = listOf(color.copy(alpha = 0.22f), color.copy(alpha = 0.02f)),
            startY = padTop,
            endY = padTop + chartH,
        )
        segments.forEach { seg ->
            if (seg.size == 1) {
                val (i, v) = seg.first()
                drawCircle(color, radius = 2.dp.toPx(), center = Offset(xOf(i), yOf(v)))
            } else {
                val line = Path()
                val fill = Path()
                seg.forEachIndexed { idx, (i, v) ->
                    val px = xOf(i)
                    val py = yOf(v)
                    if (idx == 0) {
                        line.moveTo(px, py)
                        fill.moveTo(px, padTop + chartH)
                        fill.lineTo(px, py)
                    } else {
                        line.lineTo(px, py)
                        fill.lineTo(px, py)
                    }
                }
                val lastX = xOf(seg.last().first)
                fill.lineTo(lastX, padTop + chartH)
                fill.close()
                drawPath(fill, brush = fillBrush)
                drawPath(
                    line,
                    color,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }

        // 最后一个有效点高亮
        val lastIdx = values.indexOfLast { it != null }
        if (lastIdx >= 0) {
            val c = Offset(xOf(lastIdx), yOf(values[lastIdx]!!))
            drawCircle(Color.White, radius = 4.2.dp.toPx(), center = c)
            drawCircle(color, radius = 2.8.dp.toPx(), center = c)
        }
    }
}

// ---------- 跑步姿势 ----------

@Composable
private fun DetailRunningFormCard(ui: SportDetails.DetailUi) {
    Card(
        modifier = Modifier
            .fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                "跑步姿势",
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "设备记录的本次均值",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ui.avgLeftBalancePct?.let { left ->
                Spacer(Modifier.height(12.dp))
                val l = left.coerceIn(0.0, 100.0)
                val r = (100.0 - l).coerceIn(0.0, 100.0)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("左右触地平衡", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Text(
                        "左 ${String.format(Locale.US, "%.1f", l)}% · 右 ${String.format(Locale.US, "%.1f", r)}%",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold).tnum(),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(l.toFloat().coerceAtLeast(0.01f))
                            .fillMaxHeight()
                            .background(DETAIL_COLOR_TRACK),
                    )
                    Box(
                        modifier = Modifier
                            .weight(r.toFloat().coerceAtLeast(0.01f))
                            .fillMaxHeight()
                            .background(Color(0xFF4E8F84)),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            val cells = buildList {
                ui.avgStanceMs?.takeIf { it > 0 }?.let { add("平均触地时间" to "${it.roundToInt()} 毫秒") }
                ui.avgVerticalOscCm?.takeIf { it > 0 }?.let { add("平均垂直振幅" to String.format(Locale.US, "%.1f 厘米", it)) }
                ui.avgVerticalRatioPct?.takeIf { it > 0 }?.let { add("平均垂直步幅比" to String.format(Locale.US, "%.1f%%", it)) }
                ui.avgPowerW?.takeIf { it > 0 }?.let { add("平均跑步功率" to "${it.roundToInt()} 瓦") }
                ui.avgStrideCm?.takeIf { it > 0 }?.let { add("平均步幅" to String.format(Locale.US, "%.2f 米", it / 100.0)) }
            }
            cells.chunked(2).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    HeroCell(row[0].first, row[0].second, Modifier.weight(1f))
                    if (row.size > 1) HeroCell(row[1].first, row[1].second, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

// ---------- 格式化 ----------

private fun detailSubtitle(r: SportRecords.SportRecord): String {
    if (r.startTs <= 0L) return r.deviceType
    val time = DETAIL_TIME.format(Instant.ofEpochMilli(r.startTs).atZone(DETAIL_ZONE))
    val device = WatchModels.label(r.deviceType)
    return if (device != null) "$time · $device" else time
}

/** 时长：超过 1 小时显示 H:MM:SS，否则 MM:SS（如 53:52）。 */
private fun detailClock(sec: Double): String {
    val total = sec.roundToInt().coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%02d:%02d", m, s)
}

/** 配速："12'35\""（秒/公里）。 */
private fun paceText(secPerKm: Double): String {
    val total = secPerKm.roundToInt().coerceAtLeast(0)
    return String.format(Locale.US, "%d'%02d\"", total / 60, total % 60)
}
