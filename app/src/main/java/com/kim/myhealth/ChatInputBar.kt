package com.kim.myhealth

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * AI 顾问输入栏：与底部浮岛同语言的磨砂玻璃胶囊。
 * 输入框无独立边框，发送按钮内嵌为圆形主题色按钮，聚焦时描边透出暖金色；
 * 传入 backdrop 时与浮岛一样把下方内容实时模糊透出。
 */
@Composable
fun ChatInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    enabled: Boolean,
    busy: Boolean = false,
    modifier: Modifier = Modifier,
    backdrop: (DrawScope.() -> Unit)? = null,
) {
    val accent = Color(0xFFC0763C)
    val muted = Color(0xFF9C8F82)
    var focused by remember { mutableStateOf(false) }
    val canSend = enabled && value.isNotBlank() && !busy

    val borderBrush = if (focused) {
        Brush.verticalGradient(listOf(Color(0x99C0763C), Color(0x40C0763C)))
    } else {
        Brush.verticalGradient(listOf(Color(0xF2FFFFFF), Color(0x59FFFFFF)))
    }

    val shape = RoundedCornerShape(50)
    val sendScale by animateFloatAsState(
        targetValue = if (canSend) 1f else 0.94f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow),
        label = "sendScale",
    )
    val sendBrush = if (canSend) {
        Brush.linearGradient(listOf(Color(0xFFC67940), Color(0xFFDFA36A)))
    } else {
        Brush.linearGradient(listOf(Color(0xFFF0E8DE), Color(0xFFF0E8DE)))
    }
    val iconTint by animateColorAsState(
        targetValue = if (canSend) Color.White else Color(0xFFB9AC9E),
        animationSpec = tween(180),
        label = "sendTint",
    )

    val blurPx = with(LocalDensity.current) { 20.dp.toPx() }
    val glassColors = if (backdrop != null) {
        listOf(Color(0xC4FFFFFF), Color(0xA6FFFDFA))
    } else {
        listOf(Color(0xF5FFFFFF), Color(0xE6FFFDFA))
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = 14.dp,
                shape = shape,
                ambientColor = Color(0x248A5A2B),
                spotColor = Color(0x2E8A5A2B),
            )
            .clip(shape),
    ) {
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
        Box(
            modifier = Modifier
                .matchParentSize()
                .border(width = 1.dp, brush = borderBrush, shape = shape),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(
                    "问一句关于自己健康数据的问题…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                    maxLines = 2,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused },
                textStyle = TextStyle(
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = Color(0xFF2E2620),
                ),
                cursorBrush = SolidColor(accent),
                maxLines = 4,
            )
        }

        Box(
            modifier = Modifier
                .padding(start = 8.dp)
                .size(42.dp)
                .graphicsLayer {
                    scaleX = sendScale
                    scaleY = sendScale
                }
                .clip(CircleShape)
                .background(sendBrush)
                .clickable(
                    enabled = canSend,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { onSend() },
            contentAlignment = Alignment.Center,
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = Color.White,
                    strokeWidth = 2.dp,
                )
            } else {
                Icon(
                    Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "发送",
                    tint = iconTint,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
        }
    }
}
