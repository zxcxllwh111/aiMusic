package com.aimusic.player.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextTertiary

/**
 * 「正在播放」的三柱波形。
 *
 * 正在播放时三根柱子以不同周期上下平滑跳动；暂停时定格成低位灰条，
 * 这样列表里一眼能区分「正在播」和「选中但没播」。
 *
 * 动画只改 `graphicsLayer.scaleY`（从底边缩放），不触发测量/布局；
 * 而且值是在绘制阶段（lambda 里）才读的，连重组都不会发生，
 * 列表里同时存在十个八个也不会掉帧。
 */
@Composable
fun NowPlayingIndicator(
    modifier: Modifier = Modifier,
    active: Boolean = true,
    color: Color = NcmRed,
    barWidth: Dp = 2.5.dp,
    height: Dp = 14.dp,
) {
    if (!active) {
        // 暂停：定格成低位灰条，不启动无限动画
        Row(
            modifier = modifier,
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(barWidth),
        ) {
            StaticBar(barWidth = barWidth, height = height, scale = 0.42f, color = TextTertiary)
            StaticBar(barWidth = barWidth, height = height, scale = 0.66f, color = TextTertiary)
            StaticBar(barWidth = barWidth, height = height, scale = 0.5f, color = TextTertiary)
        }
        return
    }

    val transition = rememberInfiniteTransition(label = "playing-wave")
    val first = transition.animateFloat(
        initialValue = 0.28f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 420, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "bar-0",
    )
    val second = transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.34f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 520, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "bar-1",
    )
    val third = transition.animateFloat(
        initialValue = 0.44f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 360, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "bar-2",
    )

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(barWidth),
    ) {
        // 传 State 本身而不是 .value：值到绘制阶段才解包，每帧不碰组合
        AnimatedBar(barWidth, height, first, color)
        AnimatedBar(barWidth, height, second, color)
        AnimatedBar(barWidth, height, third, color)
    }
}

@Composable
private fun AnimatedBar(barWidth: Dp, height: Dp, scale: State<Float>, color: Color) {
    Box(
        modifier = Modifier
            .width(barWidth)
            .height(height)
            .graphicsLayer {
                // 在绘制阶段读，动画每帧只重绘、不重组
                scaleY = scale.value.coerceIn(0.15f, 1f)
                // 从底边往上长，看起来像音量柱
                transformOrigin = TransformOrigin(0.5f, 1f)
            }
            .clip(RoundedCornerShape(barWidth))
            .background(color),
    )
}

@Composable
private fun StaticBar(barWidth: Dp, height: Dp, scale: Float, color: Color) {
    Box(
        modifier = Modifier
            .width(barWidth)
            .height(height)
            .graphicsLayer {
                scaleY = scale
                transformOrigin = TransformOrigin(0.5f, 1f)
            }
            .clip(RoundedCornerShape(barWidth))
            .background(color),
    )
}
