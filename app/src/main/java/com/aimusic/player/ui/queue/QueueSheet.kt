package com.aimusic.player.ui.queue

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aimusic.player.data.local.Song
import com.aimusic.player.playback.PlaybackViewModel
import com.aimusic.player.ui.category.AddToCategoryDialog
import com.aimusic.player.ui.category.CategoryViewModel
import com.aimusic.player.ui.components.CenteredHint
import com.aimusic.player.ui.components.SongRow
import com.aimusic.player.ui.theme.AppSurface
import com.aimusic.player.ui.theme.DividerColor
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary
import kotlin.math.roundToInt

/** SongRow 本身的高度固定：56dp 封面 + 上下各 8dp 内边距 */
private val ROW_CONTENT_HEIGHT = 72.dp

/** 列表项的完整高度 = 行 + 底部 0.6dp 分割线，拖拽换算位移要用它 */
private val ITEM_HEIGHT = 72.6.dp

/** 抽屉的头部（标题 + 数量 + 两个操作 + 「正在播放」那行） */
private val HEADER_HEIGHT = 104.dp

/** 抽屉最高占屏幕的比例：再高就顶到状态栏，反而不像"抽屉"了 */
private const val MAX_SHEET_FRACTION = 0.86f

/** 拖拽结束后的点击冷却：抬手不该被当成"点这首歌" */
private const val CLICK_COOLDOWN_MS = 350L

/**
 * 播放队列：**从下往上拉起的独立抽屉**（不是导航目的地，所以不进返回栈、也不挡迷你播放条）。
 *
 * 高度跟着队列长度走——短队列就是一张卡片，长队列最多占屏幕 86% 然后内部滚动。
 * 队列数据直接来自 MediaController（不在 ViewModel 里另存一份），
 * 所以抽屉开着的时候后台自动切歌、顺序变化都能实时反映。
 *
 * 拖动排序：手柄上的长按拖动会 consume 掉手势，抽屉自身的下拉手势收不到这段位移，
 * 所以拖行不会把抽屉拽下去。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueSheet(
    playbackViewModel: PlaybackViewModel,
    categoryViewModel: CategoryViewModel,
    onDismiss: () -> Unit,
) {
    val state by playbackViewModel.state.collectAsStateWithLifecycle()
    val queue = state.queue

    var showClearConfirm by remember { mutableStateOf(false) }
    var showAddToCategory by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = AppSurface,
        contentColor = TextPrimary,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val wanted = HEADER_HEIGHT + ITEM_HEIGHT * queue.size + 24.dp
            val height = wanted
                .coerceAtMost(maxHeight * MAX_SHEET_FRACTION)
                .coerceAtLeast(HEADER_HEIGHT + 120.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(height),
            ) {
                QueueHeader(
                    count = queue.size,
                    currentIndex = state.currentIndex,
                    currentTitle = state.currentSong?.title,
                    onSaveToCategory = { showAddToCategory = true },
                    onClear = { showClearConfirm = true },
                )
                HorizontalDivider(color = DividerColor, thickness = 0.6.dp)

                if (queue.isEmpty()) {
                    CenteredHint(
                        text = "播放队列是空的",
                        sub = "在「全部」或分类里点一首歌就会加进来",
                    )
                } else {
                    QueueList(
                        queue = queue,
                        currentIndex = state.currentIndex,
                        isPlaying = state.isPlaying,
                        onPlay = { index -> playbackViewModel.playQueueIndex(index) },
                        onMove = { from, to -> playbackViewModel.moveQueueItem(from, to) },
                    )
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("清空播放队列？") },
            text = { Text("会停止播放并移除队列里的全部歌曲，不会删除本地文件。") },
            confirmButton = {
                TextButton(onClick = {
                    playbackViewModel.clearQueue()
                    showClearConfirm = false
                }) { Text("清空", color = NcmRed, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("取消") }
            },
        )
    }

    if (showAddToCategory) {
        AddToCategoryDialog(
            viewModel = categoryViewModel,
            onConfirm = { categoryIds ->
                categoryViewModel.addSongsToCategories(categoryIds, queue)
                showAddToCategory = false
            },
            onDismiss = { showAddToCategory = false },
        )
    }
}

@Composable
private fun QueueHeader(
    count: Int,
    currentIndex: Int,
    currentTitle: String?,
    onSaveToCategory: () -> Unit,
    onClear: () -> Unit,
) {
    val empty = count == 0
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "播放队列",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "共 $count 首",
                fontSize = 12.sp,
                color = TextTertiary,
            )
            Spacer(modifier = Modifier.weight(1f))
            IconButton(onClick = onSaveToCategory, enabled = !empty) {
                Icon(
                    imageVector = Icons.Default.PlaylistAdd,
                    contentDescription = "整队列存为分类",
                    tint = if (empty) TextTertiary else NcmRed,
                )
            }
            IconButton(onClick = onClear, enabled = !empty) {
                Icon(
                    imageVector = Icons.Default.DeleteSweep,
                    contentDescription = "清空队列",
                    tint = if (empty) TextTertiary else NcmRed,
                )
            }
        }
        if (currentIndex >= 0 && currentTitle != null) {
            Text(
                text = "正在播放 ${currentIndex + 1}/$count · $currentTitle",
                fontSize = 12.sp,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        } else {
            Text(
                text = "长按行尾手柄可上下拖动排序",
                fontSize = 12.sp,
                color = TextTertiary,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun QueueList(
    queue: List<Song>,
    currentIndex: Int,
    isPlaying: Boolean,
    onPlay: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
) {
    val rowHeightPx = with(LocalDensity.current) { ITEM_HEIGHT.toPx() }
    var dragIndex by remember { mutableStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    /**
     * 拖拽刚结束时把点击挡掉一小会儿。
     *
     * 拖拽手柄只 consume 了移动事件，抬手那次 up 没被 consume，
     * 于是行的 clickable 会把它当成一次点击；而这时列表已经重排过，
     * 被拖的那一行拿到的 index 是新位置上的那位——表现就是"拖完顺序跳歌"。
     */
    var suppressClickUntil by remember { mutableLongStateOf(0L) }
    val downNow: () -> Unit = { suppressClickUntil = SystemClock.uptimeMillis() + CLICK_COOLDOWN_MS }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        itemsIndexed(queue, key = { index, song -> "$index-${song.id}" }) { index, song ->
            val dragging = dragIndex == index
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ITEM_HEIGHT)
                    .zIndex(if (dragging) 1f else 0f)
                    .graphicsLayer { translationY = if (dragging) dragOffset else 0f },
            ) {
                SongRow(
                    song = song,
                    modifier = Modifier.height(ROW_CONTENT_HEIGHT),
                    nowPlaying = index == currentIndex,
                    playing = index == currentIndex && isPlaying,
                    onClick = {
                        if (SystemClock.uptimeMillis() >= suppressClickUntil) onPlay(index)
                    },
                    trailing = {
                        DragHandle(
                            onDragStart = {
                                dragIndex = index
                                dragOffset = 0f
                                downNow()
                            },
                            onDrag = { dragOffset += it },
                            onDragEnd = {
                                val to = (index + (dragOffset / rowHeightPx).roundToInt())
                                    .coerceIn(0, queue.lastIndex)
                                dragIndex = -1
                                dragOffset = 0f
                                downNow()
                                if (to != index) onMove(index, to)
                            },
                            onDragCancel = {
                                dragIndex = -1
                                dragOffset = 0f
                                downNow()
                            },
                        )
                    },
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = 92.dp),
                    color = DividerColor,
                    thickness = 0.6.dp,
                )
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

/**
 * 拖拽手柄：长按后上下拖动，松手时按位移换算落到第几个位置。
 *
 * 手势只挂在手柄上（不是整行），否则会和「点击跳播」抢事件；
 * 拖动中 consume 掉位移，抽屉自身的下拉手势也就不会跟着动。
 */
@Composable
private fun DragHandle(
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(AppSurface)
            .pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { onDragStart() },
                    onDrag = { change, amount ->
                        change.consume()
                        onDrag(amount.y)
                    },
                    onDragEnd = { onDragEnd() },
                    onDragCancel = { onDragCancel() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.DragHandle,
            contentDescription = "拖动排序",
            tint = TextTertiary,
            modifier = Modifier.size(22.dp),
        )
    }
}
