package com.aimusic.player.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aimusic.player.playback.PlaybackViewModel
import com.aimusic.player.ui.components.AlbumArt
import com.aimusic.player.ui.components.rememberAlbumArt
import com.aimusic.player.ui.components.rememberAmbientColor
import com.aimusic.player.ui.theme.AppBorder
import com.aimusic.player.ui.theme.AppSurfaceTranslucent
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.isDarkTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 迷你条自身高度（不含系统导航栏 inset）。
 *
 * 迷你条现在挂在 AppNavHost 公共层，页面列表不知道它多高，
 * 所以这里给一个显式常量，配合 [LocalMiniPlayerInset] 统一避让。
 */
val MiniPlayerBarHeight: Dp = 78.dp

/** 迷你条与列表最后一项之间的呼吸间距 */
val MiniPlayerBottomGap: Dp = 10.dp

/**
 * 底部安全区：迷你条可见时 = 迷你条高度 + 间距 + 系统导航栏，隐藏时只剩导航栏。
 * 由 AppNavHost 下发，页面直接 `contentPadding = PaddingValues(bottom = LocalMiniPlayerInset.current + ...)`。
 *
 * 注意：如果页面自己已经用了 Scaffold 的 innerPadding 或 navigationBarsPadding，
 * 系统导航栏那一段已经占过了，这时应该用 [LocalMiniPlayerHeight] 只补迷你条那一段，
 * 否则会底部多空出一份系统导航栏高度。
 */
val LocalMiniPlayerInset = staticCompositionLocalOf { 0.dp }

/**
 * 纯迷你条占位：迷你条可见时 = 高度 + 间距，隐藏时 = 0。
 * 不含系统导航栏 inset，专给「已经吃到过导航栏 inset」的 Scaffold 内页面用。
 */
val LocalMiniPlayerHeight = staticCompositionLocalOf { 0.dp }

/** 手势主轴尚未判定 */
private const val AXIS_NONE = 0

/** 本次拖动判定为水平主轴（左右切歌） */
private const val AXIS_HORIZONTAL = 1

/** 本次拖动判定为垂直主轴（上滑展开） */
private const val AXIS_VERTICAL = 2

/**
 * 迷你播放条：悬浮圆角卡片，显示封面、歌曲、进度与播放控制。
 *
 * 按钮只保留三个（播放/暂停 + 下一曲 + 队列），把宽度让给歌名；
 * 上一曲改由向右拖动触发，与向下展开播放页、向左切下一曲并列。
 */
@Composable
fun MiniPlayer(
    viewModel: PlaybackViewModel,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenQueue: (() -> Unit)? = null,
    // 迷你条正在淡入/淡出时不接手势：否则会点到一条正在消失的卡片，
    // 或者拖着它把播放页叠成两层
    enabled: Boolean = true,
) {
    // 只订阅「哪首歌 / 是否在播 / 进度」三条独立的流：
    // 整份 PlaybackState 里 positionMs 每半秒变一次，直接 collect 会把整条迷你条跟着重组，
    // 切 Tab / 滑动时白白丢帧。进度用 deferred read（只在 draw 阶段读），连重组都省了。
    val currentSong by remember(viewModel) {
        viewModel.state.map { it.currentSong }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)
    val isPlaying by remember(viewModel) {
        viewModel.state.map { it.isPlaying }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    val progress by remember(viewModel) {
        viewModel.state
            .map { state ->
                if (state.durationMs > 0) {
                    (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
                } else {
                    0f
                }
            }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = 0f)
    val song = currentSong ?: return

    // 卡片底色微染当前封面主色：与下面 AlbumArt(44.dp) 共用同一份解码结果，不额外解一张图
    val art = rememberAlbumArt(song, 44.dp)
    val ambient = rememberAmbientColor(art)
    val dark = isDarkTheme
    val cardColor = if (ambient != null) {
        lerp(AppSurfaceTranslucent, ambient, if (dark) 0.20f else 0.14f)
    } else {
        AppSurfaceTranslucent
    }

    // 手势：右滑上一曲、左滑下一曲、上滑展开播放页。
    // 拖动时用普通 float 累加（跟着手指走），松手后把位移交给 Animatable 弹簧回弹到 0。
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    // 主轴判定：一次拖动只认一个方向，斜着划不会既切歌又展开
    var axis by remember { mutableIntStateOf(AXIS_NONE) }
    var rawX by remember { mutableFloatStateOf(0f) }
    var rawY by remember { mutableFloatStateOf(0f) }
    val springX = remember { Animatable(0f) }
    val springY = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    // 回弹协程：新手势落下时先取消它，避免动画和手指抢同一个位移
    val settleJob = remember { mutableStateOf<Job?>(null) }
    val density = LocalDensity.current
    val threshold = with(density) { 48.dp.toPx() }
    val axisSlop = with(density) { 10.dp.toPx() }
    val settle = spring<Float>(
        dampingRatio = 0.42f,
        stiffness = Spring.StiffnessMediumLow,
    )

    fun bounceBack() {
        val totalX = dragX
        val totalY = dragY
        dragX = 0f
        dragY = 0f
        rawX = 0f
        rawY = 0f
        settleJob.value?.cancel()
        settleJob.value = scope.launch {
            launch {
                springX.snapTo(totalX)
                springX.animateTo(0f, settle)
            }
            launch {
                springY.snapTo(totalY)
                springY.animateTo(0f, settle)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            // 轻微跟手位移，让"能滑"这件事可见；松手后弹回原位
            .graphicsLayer {
                translationX = (dragX + springX.value) * 0.3f
                translationY = (dragY + springY.value) * 0.12f
            }
            .clip(RoundedCornerShape(18.dp))
            .background(cardColor)
            .border(1.dp, AppBorder, RoundedCornerShape(18.dp))
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectDragGestures(
                    onDragStart = {
                        // 把上一次回弹中途的残留位移并进拖动量，再把 Animatable 归零：
                        // 此后位移只有一个来源，不会出现「动画值 + 手指值」双算。
                        settleJob.value?.cancel()
                        settleJob.value = scope.launch {
                            dragX += springX.value
                            dragY += springY.value
                            springX.snapTo(0f)
                            springY.snapTo(0f)
                        }
                        axis = AXIS_NONE
                        rawX = 0f
                        rawY = 0f
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        rawX += amount.x
                        rawY += amount.y
                        if (axis == AXIS_NONE) {
                            val ax = abs(rawX)
                            val ay = abs(rawY)
                            if (ax > axisSlop || ay > axisSlop) {
                                axis = if (ax >= ay) AXIS_HORIZONTAL else AXIS_VERTICAL
                            }
                        }
                        when (axis) {
                            AXIS_HORIZONTAL -> {
                                dragX = rawX
                                dragY = 0f
                            }
                            AXIS_VERTICAL -> {
                                dragX = 0f
                                dragY = rawY
                            }
                        }
                    },
                    onDragEnd = {
                        val doneAxis = axis
                        val totalX = dragX
                        val totalY = dragY
                        when {
                            doneAxis == AXIS_VERTICAL && totalY < -threshold -> onExpand()
                            doneAxis == AXIS_HORIZONTAL && totalX > threshold -> viewModel.previous()
                            doneAxis == AXIS_HORIZONTAL && totalX < -threshold -> viewModel.next()
                        }
                        bounceBack()
                    },
                    onDragCancel = { bounceBack() },
                )
            }
            .clickable(enabled = enabled, onClick = onExpand),
    ) {
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp),
            color = NcmRed,
            trackColor = TextPrimary.copy(alpha = 0.10f),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlbumArt(song = song, size = 44.dp, shape = RoundedCornerShape(8.dp))
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary,
                )
                Text(
                    text = song.artist,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 12.sp,
                    color = TextSecondary,
                )
            }
            IconButton(enabled = enabled, onClick = { viewModel.togglePlayPause() }) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "暂停" else "播放",
                    tint = NcmRed,
                    modifier = Modifier.size(30.dp),
                )
            }
            IconButton(enabled = enabled, onClick = { viewModel.next() }) {
                Icon(
                    imageVector = Icons.Default.SkipNext,
                    contentDescription = "下一曲",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(28.dp),
                )
            }
            if (onOpenQueue != null) {
                IconButton(
                    enabled = enabled,
                    onClick = onOpenQueue,
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                        contentDescription = "播放队列",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}
