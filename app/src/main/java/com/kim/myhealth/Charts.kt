package com.kim.myhealth

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Composable
fun MetricTile(
    label: String,
    value: String,
    unit: String = "",
    caption: String? = null,
    modifier: Modifier = Modifier,
    spark: List<HealthHistory.Point?>? = null,
    valueColor: Color? = null,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                value,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 19.sp, fontWeight = FontWeight.SemiBold).tnum(),
                color = valueColor ?: MaterialTheme.colorScheme.onSurface,
            )
            if (unit.isNotBlank()) {
                Spacer(Modifier.padding(start = 3.dp))
                Text(unit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (!caption.isNullOrBlank()) {
            Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        if (spark != null && spark.any { it != null }) {
            Spacer(Modifier.height(6.dp))
            Sparkline(spark, label = label)
        }
    }
}

/** 小趋势线：无坐标轴、缺日断开、仅高亮最新点。color / heightDp 可配，供状态卡与指标块复用。 */
@Composable
fun Sparkline(
    points: List<HealthHistory.Point?>,
    modifier: Modifier = Modifier,
    color: Color = Color(0xFFC67940),
    heightDp: Int = 24,
    label: String? = null,
) {
    val line = color
    val vals = points.filterNotNull()
    if (vals.size < 2 || points.size < 2) return
    // 无障碍摘要：指标名 + 最新值 + 有记录天数（TalkBack 读取）
    val latest = points.lastOrNull { it != null }?.value
    val recorded = points.count { it != null }
    val a11yText = buildString {
        if (!label.isNullOrBlank()) append("$label：")
        append("趋势小图，最新 ${latest?.let { HealthHistory.fmt(it) } ?: "—"}，$recorded 天有记录")
    }
    val lo = vals.minOf { it.value }
    val hi = vals.maxOf { it.value }
    val span = max(hi - lo, if (hi == 0.0) 1.0 else abs(hi) * 0.05)
    val yMin = lo - span * 0.2
    val yMax = hi + span * 0.2
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .semantics { contentDescription = a11yText },
    ) {
        val w = size.width
        val h = size.height
        val pad = 3.dp.toPx()
        val denom = (points.size - 1).coerceAtLeast(1)
        fun xOf(i: Int): Float = pad + (i / denom.toFloat()) * (w - 2 * pad)
        fun yOf(v: Double): Float = pad + ((yMax - v) / (yMax - yMin) * (h - 2 * pad)).toFloat()

        val segments = mutableListOf<MutableList<Offset>>()
        var cur = mutableListOf<Offset>()
        points.forEachIndexed { i, p ->
            if (p == null) {
                if (cur.isNotEmpty()) {
                    segments.add(cur)
                    cur = mutableListOf()
                }
            } else {
                cur.add(Offset(xOf(i), yOf(p.value)))
            }
        }
        if (cur.isNotEmpty()) segments.add(cur)

        segments.forEach { seg ->
            if (seg.size == 1) {
                drawCircle(line.copy(alpha = 0.55f), radius = 1.6.dp.toPx(), center = seg.first())
            } else {
                val path = Path()
                seg.forEachIndexed { idx, o -> if (idx == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
                drawPath(path, line, style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        val last = points.indexOfLast { it != null }
        if (last >= 0) {
            val p = points[last]!!
            val c = Offset(xOf(last), yOf(p.value))
            drawCircle(Color.White, radius = 3.4.dp.toPx(), center = c)
            drawCircle(line, radius = 2.2.dp.toPx(), center = c)
        }
    }
}

private fun yAxisDigits(v: Double): Int = if (abs(v) >= 100.0) 0 else 1

/**
 * 趋势折线图：
 * - 每日一个槽位（points 中的 null 表示当日未记录），缺失处断开、不补零、不连线；
 * - 仅画折线与最新点，避免逐点圆点造成的噪声；
 * - 左侧给 min / mid / max 三档刻度，虚线为窗口均值；
 * - 峰值 / 最低点上方有小字锚标；外层带无障碍摘要。
 */
@Composable
fun TrendChart(
    title: String,
    points: List<HealthHistory.Point?>,
    unit: String = "",
    showBaseline: Boolean = true,
    heightDp: Int = 132,
    color: Color = Color(0xFFC67940),
) {
    val line = color
    val grid = Color(0xFFE3D6C6)
    val meanColor = Color(0xFFC9B49C)
    val vals = points.filterNotNull()
    val mean = if (vals.isEmpty()) null else vals.map { it.value }.average()
    val valid = vals.isNotEmpty()
    val lo = if (valid) vals.minOf { it.value } else 0.0
    val hi = if (valid) vals.maxOf { it.value } else 1.0
    val span = max(hi - lo, if (hi == 0.0) 1.0 else abs(hi) * 0.08)
    // 非负指标（步数/时长/心率等）下界不落到负数
    val yMin = if (lo >= 0.0) max(0.0, lo - span * 0.15) else lo - span * 0.15
    val yMax = hi + span * 0.15
    val labelDigits = yAxisDigits(max(abs(yMin), abs(yMax)))
    val lastIdx = points.indexOfLast { it != null }
    // 无障碍摘要：指标名 + 均值 + 最新值 + 有记录天数（TalkBack 读取）
    val unitSuffix = if (unit.isNotBlank()) " $unit" else ""
    val a11yText = if (!valid) "$title：暂无记录"
    else "$title：均值 ${HealthHistory.fmt(mean!!)}$unitSuffix，" +
        "最新 ${HealthHistory.fmt(vals.last().value)}$unitSuffix，${vals.size} 天有记录"
    val textMeasurer = rememberTextMeasurer()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = a11yText }
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(
                if (vals.isEmpty()) "无记录" else "${vals.first().date.takeLast(5)} ~ ${vals.last().date.takeLast(5)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (mean == null) "—" else "均值 ${HealthHistory.fmt(mean)}${if (unit.isNotBlank()) " $unit" else ""}",
                style = MaterialTheme.typography.labelSmall.tnum(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Text(
                "${vals.size} 天有记录",
                style = MaterialTheme.typography.labelSmall.tnum(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth().height(heightDp.dp)) {
            if (valid) {
                Column(
                    modifier = Modifier.width(40.dp).fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End,
                ) {
                    val axisStyle = MaterialTheme.typography.labelSmall.tnum().copy(fontSize = 10.sp)
                    Text(HealthHistory.fmt(yMax, labelDigits), style = axisStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(HealthHistory.fmt((yMax + yMin) / 2, labelDigits), style = axisStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(HealthHistory.fmt(yMin, labelDigits), style = axisStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(8.dp))
            }
            Canvas(modifier = Modifier.weight(1f).fillMaxHeight()) {
                val w = size.width
                val h = size.height
                val padY = 5.dp.toPx()
                val padX = 5.dp.toPx()
                if (!valid || points.size < 2) return@Canvas
                fun yOf(v: Double): Float =
                    padY + ((yMax - min(max(v, yMin), yMax)) / (yMax - yMin) * (h - 2 * padY)).toFloat()
                fun xOf(i: Int): Float = padX + (i / (points.size - 1).toFloat()) * (w - 2 * padX)

                // 三档水平刻度线
                listOf(yMax, (yMax + yMin) / 2, yMin).forEach { v ->
                    val y = yOf(v)
                    drawLine(grid, Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx())
                }
                // 窗口均值虚线
                if (showBaseline && mean != null) {
                    val by = yOf(mean)
                    var x = 0f
                    while (x < w) {
                        drawLine(meanColor, Offset(x, by), Offset(min(x + 7.dp.toPx(), w), by), strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
                        x += 13.dp.toPx()
                    }
                }

                // 连续段：遇到 null 断开
                val segments = mutableListOf<MutableList<Pair<Float, Float>>>()
                var cur = mutableListOf<Pair<Float, Float>>()
                points.forEachIndexed { i, p ->
                    if (p == null) {
                        if (cur.isNotEmpty()) {
                            segments.add(cur)
                            cur = mutableListOf()
                        }
                    } else {
                        cur.add(xOf(i) to yOf(p.value))
                    }
                }
                if (cur.isNotEmpty()) segments.add(cur)

                segments.forEach { seg ->
                    if (seg.size == 1) {
                        // 孤立日：画空心小点，提示该日有记录但前后缺失
                        val (x, y) = seg.first()
                        drawCircle(Color.White, radius = 4.dp.toPx(), center = Offset(x, y))
                        drawCircle(line, radius = 2.4.dp.toPx(), center = Offset(x, y))
                    } else {
                        val path = Path()
                        seg.forEachIndexed { idx, (x, y) ->
                            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        }
                        drawPath(path, line, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round))
                    }
                }

                // 最新记录点高亮
                if (lastIdx >= 0) {
                    val p = points[lastIdx] ?: return@Canvas
                    val c = Offset(xOf(lastIdx), yOf(p.value))
                    drawCircle(Color.White, radius = 5.5.dp.toPx(), center = c)
                    drawCircle(line, radius = 3.5.dp.toPx(), center = c)
                }

                // 极值锚标：峰值 / 最低点上方 10sp 灰色小字，x 位置 clamp 到画布内 12dp 边距
                val anchorStyle = TextStyle(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFF7A7264),
                    textAlign = TextAlign.Center,
                )
                fun drawAnchor(label: String, cx: Float, py: Float) {
                    val layout = textMeasurer.measure(label, anchorStyle, maxLines = 1)
                    val margin = 12.dp.toPx()
                    val maxLeft = (w - margin - layout.size.width).coerceAtLeast(0f)
                    val left = (cx - layout.size.width / 2f).coerceIn(margin.coerceAtMost(maxLeft), maxLeft)
                    val top = (py - layout.size.height - 5.dp.toPx()).coerceAtLeast(0f)
                    drawText(layout, topLeft = Offset(left, top))
                }
                val nonNullIdx = points.indices.filter { points[it] != null }
                if (nonNullIdx.isNotEmpty()) {
                    val maxIdx = nonNullIdx.maxByOrNull { points[it]!!.value }!!
                    val minIdx = nonNullIdx.minByOrNull { points[it]!!.value }!!
                    val u = if (unit.isNotBlank()) " $unit" else ""
                    drawAnchor("峰值 ${HealthHistory.fmt(points[maxIdx]!!.value)}$u", xOf(maxIdx), yOf(points[maxIdx]!!.value))
                    if (minIdx != maxIdx) {
                        drawAnchor("最低 ${HealthHistory.fmt(points[minIdx]!!.value)}$u", xOf(minIdx), yOf(points[minIdx]!!.value))
                    }
                }
            }
        }
    }
}

@Composable
fun GaugeRow(label: String, value: String?, note: String? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!note.isNullOrBlank()) {
                Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(10.dp))
        if (value == null) {
            Text(
                "暂无记录",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                value,
                style = MaterialTheme.typography.titleSmall.tnum().copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
