package com.kim.myhealth

import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** 底栏标签：未选中用线框图标，选中用实心图标。 */
data class GlassNavItem(
    val label: String,
    val iconOutline: ImageVector,
    val iconFilled: ImageVector,
)

/**
 * ColorOS 17 流体设计风格底部浮岛导航：
 * - 浮岛胶囊 + 半透明磨砂玻璃（高光描边 + 柔和投影）
 * - 选中态不做背景圈：未选中线框图标，选中切换为实心图标 + 主题色
 * - 凝光视效：按下/拖动时暖光跟随手指位置弥散
 * - 柔性反馈：按住轻缩、拖动时图标跟随手指高亮并轻微放大、松手弹性回位
 */
@Composable
fun GlassNavBar(
    items: List<GlassNavItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    backdrop: (DrawScope.() -> Unit)? = null,
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var barWidthPx by remember { mutableIntStateOf(0) }
    val itemWidthPx = if (items.isEmpty() || barWidthPx == 0) 0f else barWidthPx.toFloat() / items.size

    val glowAlpha = remember { Animatable(0f) }
    val pressScale = remember { Animatable(1f) }

    var dragging by remember { mutableStateOf(false) }
    var glowX by remember { mutableFloatStateOf(0f) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var hoverIndex by remember { mutableIntStateOf(selected) }
    val activeIndex = if (dragging) hoverIndex else selected

    fun settle(targetIndex: Int, commit: Boolean) {
        dragging = false
        val idx = targetIndex.coerceIn(0, items.lastIndex)
        scope.launch { pressScale.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMediumLow)) }
        scope.launch { glowAlpha.animateTo(0f, tween(260)) }
        if (commit && idx != selected) onSelect(idx)
    }

    val shape = RoundedCornerShape(50)
    val accent = Color(0xFFB96D36)
    val idle = Color(0xFF9C8F82)
    val blurPx = with(LocalDensity.current) { 22.dp.toPx() }
    // 有真实模糊透出时玻璃可以更通透；无模糊（低版本）时保留高不透明度保证可读
    val glassColors = if (backdrop != null) {
        listOf(Color(0xB8FFFFFF), Color(0x90FFFDFA))
    } else {
        listOf(Color(0xF5FFFFFF), Color(0xE3FFFDFA))
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(66.dp)
            .onSizeChanged { barWidthPx = it.width }
            .shadow(
                elevation = 16.dp,
                shape = shape,
                ambientColor = Color(0x248A5A2B),
                spotColor = Color(0x2E8A5A2B),
            )
            .clip(shape)
            .pointerInput(items.size, itemWidthPx, selected) {
                detectDragGestures(
                    onDragStart = { offset ->
                        if (itemWidthPx <= 0f) return@detectDragGestures
                        dragging = true
                        dragX = offset.x
                        glowX = offset.x
                        hoverIndex = (offset.x / itemWidthPx).toInt().coerceIn(0, items.lastIndex)
                        scope.launch { glowAlpha.animateTo(1f, tween(90)) }
                        scope.launch { pressScale.animateTo(0.94f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium)) }
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        if (itemWidthPx <= 0f) return@detectDragGestures
                        dragX = (dragX + dragAmount.x).coerceIn(0f, barWidthPx.toFloat())
                        glowX = dragX
                        val idx = (dragX / itemWidthPx).toInt().coerceIn(0, items.lastIndex)
                        if (idx != hoverIndex) {
                            hoverIndex = idx
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    },
                    onDragEnd = { settle(hoverIndex, commit = true) },
                    onDragCancel = { settle(selected, commit = false) },
                )
            }
            .pointerInput(items.size, itemWidthPx, selected) {
                detectTapGestures(
                    onPress = { down ->
                        if (itemWidthPx <= 0f) return@detectTapGestures
                        glowX = down.x
                        scope.launch { glowAlpha.animateTo(1f, tween(100)) }
                        scope.launch { pressScale.animateTo(0.94f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)) }
                        try {
                            awaitRelease()
                        } finally {
                            scope.launch { glowAlpha.animateTo(0f, tween(280)) }
                            scope.launch {
                                pressScale.animateTo(
                                    1f,
                                    spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                        }
                    },
                    onTap = { pos ->
                        if (itemWidthPx <= 0f) return@detectTapGestures
                        val idx = (pos.x / itemWidthPx).toInt().coerceIn(0, items.lastIndex)
                        if (idx != selected) onSelect(idx)
                    },
                )
            },
    ) {
        // 亚克力磨砂背板：把底下的页面内容实时模糊透出（API 31+），再叠半透明白提亮
        if (backdrop != null) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            renderEffect = BlurEffect(blurPx, blurPx, TileMode.Clamp)
                        }
                    }
                    .drawBehind { backdrop() },
            )
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(Brush.verticalGradient(glassColors)),
        )
        // 凝光视效：手指位置附近的暖光弥散
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawBehind {
                    val a = glowAlpha.value
                    if (a > 0.01f) {
                        val cx = glowX.coerceIn(0f, size.width)
                        drawRect(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color(0x59FFDFB8),
                                    Color(0x26FFD39A),
                                    Color(0x00FFD39A),
                                ),
                                center = Offset(cx, size.height / 2f),
                                radius = size.width * 0.22f,
                            ),
                            alpha = a,
                        )
                    }
                },
        )
        // 顶部高光描边
        Box(
            modifier = Modifier
                .matchParentSize()
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(listOf(Color(0xF2FFFFFF), Color(0x59FFFFFF))),
                    shape = shape,
                ),
        )
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { index, item ->
                val active = index == activeIndex
                val tint by animateColorAsState(
                    targetValue = if (active) accent else idle,
                    animationSpec = tween(180),
                    label = "navTint",
                )
                val iconScale by animateFloatAsState(
                    targetValue = if (active) 1.08f else 1f,
                    animationSpec = spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow),
                    label = "navIconScale",
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .graphicsLayer {
                            val s = pressScale.value
                            scaleX = if (active) s else 1f
                            scaleY = if (active) s else 1f
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Crossfade(targetState = active, animationSpec = tween(160), label = "navIconSwap") { isActive ->
                        Icon(
                            if (isActive) item.iconFilled else item.iconOutline,
                            contentDescription = item.label,
                            tint = tint,
                            modifier = Modifier
                                .size(22.dp)
                                .graphicsLayer {
                                    scaleX = iconScale
                                    scaleY = iconScale
                                },
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        item.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.5.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = tint,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
