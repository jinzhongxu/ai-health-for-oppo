package com.kim.myhealth

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 视觉语言：暖米白底、香槟金渐变、深棕黑主色、细字与大留白
private val Espresso = Color(0xFF2E2620)
private val Champagne = Color(0xFFD98A4E)
private val ChampagneSoft = Color(0xFFF7ECE0)
private val Sand = Color(0xFFFAF8F5)
private val SandVariant = Color(0xFFF3EDE5)
private val Line = Color(0xFFE9E0D5)
// 比原 #8C7E70 更深，保证 onSurfaceVariant 在 #FAF8F5 / #F3EDE5 上 ≥ 4.5:1（WCAG AA）
private val Muted = Color(0xFF77685B)

/** 主视觉渐变：两端压深，保证白色文字（含 11sp 小标签）对比度 ≥ 4.5:1。 */
val HeroGradient: List<Color> = listOf(
    Color(0xFF7E3D15),
    Color(0xFF93501F),
    Color(0xFFA8602E),
)

/**
 * 指标语义色：同一指标在趋势图 / 状态卡 / 小趋势线中保持一致的颜色，
 * 帮助用户跨页面识别指标类别（步数=暖橙、睡眠=蓝、恢复/HRV/运动=绿、静息心率=琥珀、步频=紫）。
 */
object MetricColors {
    val steps = Color(0xFFC77B3F)
    val sleep = Color(0xFF5B6DB8)
    val recovery = Color(0xFF4F9D6B)
    val restingHr = Color(0xFFE0A458)
    val cadence = Color(0xFF7A6BA8)
}

/** 数字等宽（tabular figures），列表右对齐时不跳动。 */
fun androidx.compose.ui.text.TextStyle.tnum(): androidx.compose.ui.text.TextStyle =
    copy(fontFeatureSettings = "tnum")

private val LightColors = lightColorScheme(
    primary = Espresso,
    onPrimary = Color.White,
    primaryContainer = ChampagneSoft,
    onPrimaryContainer = Color(0xFF7A4A21),
    secondary = Champagne,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFBEAD8),
    onSecondaryContainer = Color(0xFF8A4F1E),
    background = Sand,
    onBackground = Espresso,
    surface = Color.White,
    onSurface = Espresso,
    surfaceVariant = SandVariant,
    onSurfaceVariant = Muted,
    outline = Line,
    outlineVariant = Color(0xFFF0E9DF),
    error = Color(0xFFB9382E),
    onError = Color.White,
    errorContainer = Color(0xFFFBE3E0),
    onErrorContainer = Color(0xFF8F231B),
    // 补全暖色 surface container 层级，避免 Material3 默认紫色容器漏到弹窗等组件里
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFDFBF8),
    surfaceContainer = Color(0xFFFAF6F0),
    surfaceContainerHigh = Color(0xFFF5EFE7),
    surfaceContainerHighest = Color(0xFFF0E9DF),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF2DD4BF),
    onPrimary = Color(0xFF042F2E),
    primaryContainer = Color(0xFF115E59),
    onPrimaryContainer = Color(0xFFCCFBF1),
    secondary = Color(0xFFA5B4FC),
    onSecondary = Color(0xFF1E1B4B),
    secondaryContainer = Color(0xFF312E81),
    onSecondaryContainer = Color(0xFFE0E7FF),
    background = Color(0xFF0B1120),
    onBackground = Color(0xFFE2E8F0),
    surface = Color(0xFF151F32),
    onSurface = Color(0xFFE2E8F0),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = Color(0xFF334155),
    outlineVariant = Color(0xFF243247),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF7F1D1D),
    onErrorContainer = Color(0xFFFEE2E2),
)

private val AppTypography = Typography(
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 21.sp),
    titleSmall = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, lineHeight = 18.sp),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 13.5.sp, lineHeight = 19.5.sp),
    bodySmall = TextStyle(fontSize = 11.5.sp, lineHeight = 16.5.sp, color = Muted),
    labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

@Composable
fun MyHealthTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColors,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
