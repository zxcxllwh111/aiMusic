package com.aimusic.player.ui.lyric

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aimusic.player.data.lyric.LyricLine
import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.remote.SongCandidate
import com.aimusic.player.ui.components.formatDuration
import com.aimusic.player.ui.theme.AccentOnPrimary
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.PlayerTextPrimary
import com.aimusic.player.ui.theme.PlayerTextSecondary
import com.aimusic.player.ui.theme.PlayerTextTertiary
import kotlinx.coroutines.delay

/**
 * 播放页歌词页：当前行居中放大高亮，自动跟随滚动；手动滑动时暂停跟随。
 *
 * 交互约定（参考网易云）：点某一行歌词**只做标记**（红色高亮 + 行尾播放按钮），
 * 不会直接跳转——用户滑到自己想看的那句时，不该一点就被换成当时的播放行；
 * 要跳转得再点行尾那个播放按钮，点了立刻从这行开始播。
 * 拖动进度条时歌词仍同步定位。
 */
@Composable
fun LyricPage(
    state: LyricUiState,
    onSearchCandidates: () -> Unit,
    onRetry: () -> Unit,
    onMarkLine: (Int) -> Unit,
    onClearMark: () -> Unit,
    onPlayFromLine: (Int) -> Unit,
    scrollToIndex: Int?,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val halfViewport = maxHeight / 2
        val edgePadding = (halfViewport - 22.dp).coerceAtLeast(0.dp)

        when {
            state.isLoading && state.lines.isEmpty() -> {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            state.lines.isEmpty() -> {
                // 失败 ≠ 没有：接口报错时明确说"加载失败"并给重试，
                // 只有确实搜不到才说"暂无歌词"（否则用户会以为这首歌就是没歌词）
                val failed = state.error != null
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = if (failed) "歌词加载失败" else "暂无歌词",
                        color = PlayerTextSecondary,
                        fontSize = 15.sp,
                    )
                    if (failed) {
                        Spacer(modifier = Modifier.padding(top = 4.dp))
                        Text(
                            text = state.error.orEmpty(),
                            color = PlayerTextTertiary,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Spacer(modifier = Modifier.padding(top = 4.dp))
                    Row {
                        if (failed) {
                            TextButton(onClick = onRetry) {
                                Text("重试", color = Color.White)
                            }
                        }
                        TextButton(onClick = onSearchCandidates) {
                            Text("搜索歌词", color = Color.White)
                        }
                    }
                }
            }

            else -> {
                val listState = rememberLazyListState()
                // 手动滑动时暂停自动跟随，避免被强行拉回当前行
                val isDragged by listState.interactionSource.collectIsDraggedAsState()
                var manualScroll by remember { mutableStateOf(false) }
                // 点了行尾播放按钮后：先停在该行，等播放位置追上来再恢复自动跟随
                var pendingIndex by remember { mutableStateOf(-1) }

                LaunchedEffect(isDragged) {
                    if (isDragged) {
                        manualScroll = true
                    } else if (manualScroll) {
                        delay(5000)
                        manualScroll = false
                    }
                }

                // 从某行开始播放后立刻定位到该行，并暂停自动跟随（最长 3 秒兜底）
                LaunchedEffect(pendingIndex) {
                    if (pendingIndex < 0) return@LaunchedEffect
                    listState.scrollToItem(pendingIndex, scrollOffset = 0)
                    delay(3000)
                    pendingIndex = -1
                    manualScroll = false
                }

                // 播放位置追上目标行后立刻恢复自动跟随
                LaunchedEffect(pendingIndex, state.currentIndex) {
                    if (pendingIndex >= 0 && state.currentIndex == pendingIndex) {
                        pendingIndex = -1
                        manualScroll = false
                    }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .lyricEdgeFade(),
                    contentPadding = PaddingValues(
                        top = edgePadding,
                        bottom = edgePadding,
                    ),
                ) {
                    itemsIndexed(state.lines) { index, line ->
                        LyricLineItem(
                            line = line,
                            isCurrent = index == state.currentIndex,
                            isMarked = index == state.markedIndex,
                            showTranslation = state.translationEnabled,
                            onMark = {
                                // 标记时暂停自动跟随：否则当前行会把列表拽走，刚点的这行立刻看不见
                                manualScroll = true
                                onMarkLine(index)
                            },
                            onPlay = {
                                // 真跳转：从这行开始播，并让列表停在它上面等播放位置追上来
                                manualScroll = false
                                pendingIndex = index
                                onPlayFromLine(index)
                            },
                        )
                    }
                }

                // 播放位置追到标记行后自动取消标记（这行已经成了当前行，不需要再跳）
                LaunchedEffect(state.currentIndex, state.markedIndex) {
                    if (state.markedIndex >= 0 && state.currentIndex == state.markedIndex) {
                        onClearMark()
                    }
                }

                // 拖动进度条时反向定位歌词（此时不参与自动跟随）
                LaunchedEffect(scrollToIndex) {
                    if (scrollToIndex != null && scrollToIndex in state.lines.indices) {
                        listState.scrollToItem(scrollToIndex, scrollOffset = 0)
                    }
                }

                LaunchedEffect(state.currentIndex, maxHeight, manualScroll, scrollToIndex, pendingIndex) {
                    if (scrollToIndex == null && !manualScroll && pendingIndex < 0 && state.currentIndex >= 0) {
                        listState.animateScrollToItem(state.currentIndex, scrollOffset = 0)
                    }
                }

                if (manualScroll && pendingIndex < 0) {
                    Surface(
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.18f),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 16.dp)
                            .clickable { manualScroll = false },
                    ) {
                        Text(
                            text = "回到当前",
                            color = Color.White,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricLineItem(
    line: LyricLine,
    isCurrent: Boolean,
    isMarked: Boolean,
    showTranslation: Boolean,
    onMark: () -> Unit,
    onPlay: () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (isCurrent) 1f else 0.94f,
        label = "lyricScale",
    )
    if (isCurrent) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, top = 9.dp, end = 12.dp, bottom = 9.dp)
                // 高亮行也消费点击，避免冒泡到外层翻回封面页（它已经在播，标记没有意义）
                .pointerInput(Unit) { detectTapGestures { } },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 左侧：该行的时间轴
            Text(
                text = formatDuration(line.timeMs),
                color = PlayerTextSecondary,
                fontSize = 11.sp,
                textAlign = TextAlign.Start,
                modifier = Modifier.width(40.dp),
            )
            LyricText(
                line = line,
                isCurrent = true,
                showTranslation = showTranslation,
                scale = scale,
                modifier = Modifier.weight(1f),
            )
            // 右侧留白，保证歌词文本仍居中
            Spacer(modifier = Modifier.width(40.dp))
        }
    } else {
        // 左右各留 40dp：左边放标记行的时间轴、右边放播放按钮，
        // 两边等宽才能让歌词文本始终居中（和当前行同一条中轴）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 9.dp)
                // 点行 = 标记；点行尾播放按钮才跳转，且按钮的点击不会冒泡到这里
                .pointerInput(Unit) { detectTapGestures { onMark() } },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isMarked) formatDuration(line.timeMs) else "",
                color = NcmRed,
                fontSize = 11.sp,
                textAlign = TextAlign.Start,
                modifier = Modifier.width(40.dp),
            )
            LyricText(
                line = line,
                isCurrent = false,
                isMarked = isMarked,
                showTranslation = showTranslation,
                scale = scale,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier.width(40.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (isMarked) PlayFromLineButton(onClick = onPlay)
            }
        }
    }
}

/** 标记行行尾的播放按钮：点了立刻从这行开始播放 */
@Composable
private fun PlayFromLineButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(NcmRed)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.PlayArrow,
            contentDescription = "从这行歌词开始播放",
            tint = Color.White,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun LyricText(
    line: LyricLine,
    isCurrent: Boolean,
    showTranslation: Boolean,
    scale: Float,
    modifier: Modifier = Modifier,
    isMarked: Boolean = false,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = line.text,
            textAlign = TextAlign.Center,
            color = when {
                isCurrent -> PlayerTextPrimary
                isMarked -> NcmRed
                else -> PlayerTextTertiary
            },
            fontSize = when {
                isCurrent -> 20.sp
                isMarked -> 17.sp
                else -> 16.sp
            },
            fontWeight = if (isCurrent || isMarked) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        )
        if (showTranslation && !line.translation.isNullOrBlank()) {
            Text(
                text = line.translation,
                textAlign = TextAlign.Center,
                color = when {
                    isCurrent -> PlayerTextSecondary
                    isMarked -> NcmRed.copy(alpha = 0.75f)
                    else -> PlayerTextTertiary.copy(alpha = 0.7f)
                },
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/**
 * 候选歌词选择覆盖层（歌词不匹配时手动切换，可切换音源）
 */
@Composable
fun LyricCandidateOverlay(
    candidates: List<SongCandidate>,
    isLoading: Boolean,
    source: MusicSource,
    onSourceChange: (MusicSource) -> Unit,
    onChoose: (SongCandidate) -> Unit,
    onDismiss: () -> Unit,
    error: String? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xF20C0C0C))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("选择歌词", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = onDismiss) {
                Text("关闭", color = Color.White)
            }
        }
        // 音源切换
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MusicSource.MATCH_SOURCES.forEach { item ->
                FilterChip(
                    selected = item == source,
                    onClick = { onSourceChange(item) },
                    label = { Text(item.label) },
                    modifier = Modifier.padding(end = 8.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = NcmRed,
                        selectedLabelColor = AccentOnPrimary,
                        labelColor = PlayerTextSecondary,
                    ),
                )
            }
        }
        when {
            isLoading -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator(color = Color.White) }

            candidates.isEmpty() -> Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = if (error != null) "搜索失败" else "未搜索到候选",
                    color = PlayerTextSecondary,
                )
                if (error != null) {
                    Text(
                        text = error,
                        color = PlayerTextTertiary,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
                    )
                    TextButton(onClick = { onSourceChange(source) }) {
                        Text("重试", color = Color.White)
                    }
                }
            }

            else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                // key 带上行号：音源偶尔返回重复 id，只用 id 会因 key 冲突崩溃
                itemsIndexed(candidates, key = { index, c -> "${c.source.name}_${c.id}_$index" }) { _, candidate ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onChoose(candidate) }
                            .padding(vertical = 14.dp),
                    ) {
                        Text(candidate.name, color = Color.White, fontSize = 16.sp)
                        Text(
                            text = listOf(candidate.artist, candidate.album)
                                .filter { it.isNotBlank() }
                                .joinToString(" · "),
                            color = PlayerTextTertiary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 歌词列表上下边缘渐隐：往上淡到看不见、往下淡到看不见，中间完全清晰。
 *
 * 用 `BlendMode.DstIn` 画一张"中间黑、两头透明"的蒙版，把内容按蒙版 alpha 鲻掉，
 * 所以无论底下是纯黑还是封面搬来的氛围色都能正确渐隐（盖一层渐变矩形做不到）。
 * 鲻掉之前必须先把内容画到离屏图层（[CompositingStrategy.Offscreen]），否则 DstIn 会把屏幕上的其他东西一起鲻。
 */
private fun Modifier.lyricEdgeFade(
    topFraction: Float = 0.16f,
    bottomFraction: Float = 0.20f,
): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                topFraction to Color.Black,
                1f - bottomFraction to Color.Black,
                1f to Color.Transparent,
            ),
            blendMode = BlendMode.DstIn,
        )
    }
