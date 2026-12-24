package com.aimusic.player.ui.player

import android.os.Build
import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import com.aimusic.player.data.repository.DownloadRepository
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlin.math.abs
import com.aimusic.player.LocalSystemBarController
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.lyric.LrcParser
import com.aimusic.player.data.repository.LikedRepository
import com.aimusic.player.data.repository.PlayHistoryRepository
import com.aimusic.player.data.repository.PlayerStyle
import com.aimusic.player.data.repository.SettingsRepository
import com.aimusic.player.playback.PlayMode
import com.aimusic.player.playback.PlaybackUiState
import com.aimusic.player.playback.PlaybackViewModel
import com.aimusic.player.ui.components.AlbumArt
import com.aimusic.player.ui.components.formatDuration
import com.aimusic.player.ui.components.rememberAlbumArt
import com.aimusic.player.ui.components.rememberAmbientColor
import com.aimusic.player.ui.lyric.LyricCandidateOverlay
import com.aimusic.player.ui.lyric.LyricPage
import com.aimusic.player.ui.lyric.LyricViewModel
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.PlayerBgBottom
import com.aimusic.player.ui.theme.PlayerBgTop
import com.aimusic.player.ui.theme.PlayerTextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.exp

/**
 * 沉浸式播放页：封面 / 歌词两页左右滑动切换，大歌词居中高亮
 */
@Composable
fun PlayerScreen(
    viewModel: PlaybackViewModel,
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenCoverMatch: (Long) -> Unit,
    onOpenMetaMatch: (Long) -> Unit,
    lyricViewModel: LyricViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val lyricState by lyricViewModel.state.collectAsStateWithLifecycle()
    val preview by viewModel.preview.collectAsStateWithLifecycle()
    val song = state.currentSong
    val context = LocalContext.current

    val likedRepository = remember(context) { LikedRepository.get(context) }
    val likedIds by remember(likedRepository) { likedRepository.likedIds }
        .collectAsStateWithLifecycle(initialValue = emptySet())
    val historyRepository = remember(context) { PlayHistoryRepository.get(context) }
    val isLiked = song != null && song.id in likedIds

    // 没在播放时给一条「继续听」：上次听到哪就接着放（只在真的没歌时才查一次库）
    var resumeQueue by remember { mutableStateOf<List<Song>>(emptyList()) }
    LaunchedEffect(song?.id) {
        resumeQueue = if (song == null) {
            withContext(Dispatchers.IO) { historyRepository.recent.first() }
        } else {
            emptyList()
        }
    }

    val pagerState = rememberPagerState(pageCount = { 2 })
    val scope = rememberCoroutineScope()
    var isSeeking by remember { mutableStateOf(false) }
    var seekValue by remember { mutableFloatStateOf(0f) }
    var showSleepTimer by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }

    // 外观设置里的播放页样式：黑胶唱片 / 大圆角封面
    val settings = remember(context) { SettingsRepository.get(context) }
    val playerStyleKey by remember(settings) { settings.playerStyle }
        .collectAsStateWithLifecycle(initialValue = PlayerStyle.VINYL.name)
    val playerStyle = PlayerStyle.fromKey(playerStyleKey)

    // 播放页永远是深色：进来强制浅色状态栏图标，退出时恢复全局主题样式。
    // 不做这件事的话，亮色主题下状态栏图标是深色的，压在深色播放页上直接看不见。
    val systemBars = LocalSystemBarController.current
    DisposableEffect(systemBars) {
        systemBars?.pushLightIcons()
        onDispose { systemBars?.popLightIcons() }
    }

    val haptic = LocalHapticFeedback.current
    // 红心切换时先缩一下再弹回去
    val heartScale by animateFloatAsState(
        targetValue = if (isLiked) 1f else 0.86f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMediumLow),
        label = "heartScale",
    )

    // 跟手下拉关闭：松手不过阈值弹回原处，过了阈值再往下送一截并退出。
    // 手势挂在最外层 Box 上：Compose 的手势分发是先子后父，歌词页的 LazyColumn
    // 和左右翻页的 HorizontalPager 会先吃掉自己的方向，所以这里只可能接住
    // 「竖向、且没人消费」的那段位移；再叠加一道主轴判定（竖向明显占优才认），
    // 斜着划的时候不会既翻页又把页面往下拖。
    val density = LocalDensity.current
    val closeThreshold = with(density) { 132.dp.toPx() }
    val axisSlop = with(density) { 12.dp.toPx() }
    var pullY by remember { mutableFloatStateOf(0f) }
    // 关闭动画进行中：不允许再开第二次 settle，也不允许再 pop 一次
    var closing by remember { mutableStateOf(false) }
    // 回弹/离场协程：新手势一落下就先取消，避免动画和手指抢同一个 pullY
    var settleJob by remember { mutableStateOf<Job?>(null) }

    // 只负责「执行」结论，判断全部在纯函数 pullGestureEndAction 里做（可单测）
    fun settlePull(action: PullReleaseAction) {
        // closing 已在决策函数里归一成 IGNORE：离场动画的协程里已经排了 onBack()，
        // 这里再 cancel 会把 onBack 一起取消，页面就永远停在偏移位置。
        // （回归用例：PullReleaseActionTest）
        if (action == PullReleaseAction.IGNORE) return
        settleJob?.cancel()
        if (action == PullReleaseAction.SPRING_BACK) {
            // 松手不过阈值、或者手势被打断（onDragCancel）：只回弹，绝不关闭
            settleJob = scope.launch {
                animate(
                    initialValue = pullY,
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow),
                ) { value, _ -> pullY = value }
            }
            return
        }
        // 过了阈值：只允许一次离场，且不要再把 pullY 归零——
        // 归零会让页面先闪回屏幕顶部再被 pop 掉。
        closing = true
        settleJob = scope.launch {
            animate(
                initialValue = pullY,
                targetValue = pullY + closeThreshold,
                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
            ) { value, _ -> pullY = value }
            onBack()
        }
    }

    LaunchedEffect(song?.id) {
        if (song != null) lyricViewModel.load(song)
    }
    // 进度每 500ms 更新一次：用 snapshotFlow 观察而不是把它当 key，避免反复重启协程
    LaunchedEffect(Unit) {
        snapshotFlow { state.positionMs }.collect { lyricViewModel.updatePosition(it) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationY = pullY
                // 往下拖时整体轻微缩小，像真的把这张卡片放下去
                val progress = (pullY / (closeThreshold * 1.6f)).coerceIn(0f, 1f)
                val scale = 1f - progress * 0.06f
                scaleX = scale
                scaleY = scale
            }
            .pointerInput(closeThreshold) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var totalX = 0f
                    var totalY = 0f
                    // null = 还没判定主轴；true = 认可为下拉关闭；false = 让给别人（翻页/上调歌词）
                    var vertical: Boolean? = null
                    // 手势是怎么结束的：只有「有效且未被消费的松手」才能提交关闭，
                    // 消费（歌词滚屏 / 横向翻页）与异常终止（指针消失、已在离场中）只回弹。
                    // null = 手势被主动放弃（主轴判定为非下拉，或已经在离场），不结算。
                    var end: PullGestureEnd? = null
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null) {
                            end = PullGestureEnd.POINTER_LOST
                            break
                        }
                        // 歌词滚屏、左右翻页已经消费掉这段位移：彻底放手，只回弹不关闭
                        if (change.isConsumed) {
                            end = PullGestureEnd.CONSUMED
                            break
                        }
                        if (!change.pressed) {
                            end = PullGestureEnd.RELEASED
                            break
                        }
                        val dx = change.positionChange().x
                        val dy = change.positionChange().y
                        totalX += dx
                        totalY += dy
                        if (vertical == null) {
                            val ax = abs(totalX)
                            val ay = abs(totalY)
                            if (ax > axisSlop || ay > axisSlop) {
                                // 必须是「明确向下」且竖向明显占优，斜滑交给翻页
                                vertical = ay > ax * 1.6f && totalY > 0f
                                // 让给翻页 / 上调歌词：主动放弃，不结算
                                if (vertical == false) break
                            }
                        }
                        if (vertical == true) {
                            // 已在离场：交给离场协程，不结算、不碰 settleJob
                            if (closing) break
                            settleJob?.cancel()
                            pullY = (pullY + dy * 0.9f).coerceIn(0f, closeThreshold * 2.5f)
                            change.consume()
                        }
                    }
                    // 只有真正认可了下拉手势且有明确的结束原因才结算；
                    // 判断（含 closing 优先、只认 RELEASED）全在纯函数里，这里只交参。
                    val terminated = end
                    if (vertical == true && terminated != null) {
                        settlePull(pullGestureEndAction(terminated, pullY, closeThreshold, closing))
                    }
                }
            },
    ) {
        PlayerBackground(song)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
        ) {
            // 顶栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .height(56.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = Color.White,
                    )
                }
                Text(
                    text = "正在播放",
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                if (song != null) {
                    IconButton(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        scope.launch {
                            val liked = likedRepository.toggle(song)
                            Toast.makeText(
                                context,
                                if (liked) "已加入我喜欢的音乐" else "已取消喜欢",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }) {
                        Icon(
                            imageVector = if (isLiked) {
                                Icons.Default.Favorite
                            } else {
                                Icons.Default.FavoriteBorder
                            },
                            contentDescription = if (isLiked) "取消喜欢" else "喜欢",
                            tint = if (isLiked) NcmRed else Color.White,
                            modifier = Modifier.graphicsLayer {
                                scaleX = heartScale
                                scaleY = heartScale
                            },
                        )
                    }
                }
                // 顶栏降噪：换歌词 / 更换封面 / 修改信息 / 下载试听歌曲都收进这个菜单，
                // 只留返回、标题、红心、更多四个位置
                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "更多操作",
                            tint = Color.White,
                        )
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("换歌词") },
                            onClick = {
                                showMenu = false
                                song?.let { lyricViewModel.searchCandidates(it) }
                            },
                        )
                        if (song != null) {
                            DropdownMenuItem(
                                text = { Text("更换封面 / 匹配封面") },
                                onClick = {
                                    showMenu = false
                                    onOpenCoverMatch(song.id)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("修改歌曲信息") },
                                onClick = {
                                    showMenu = false
                                    onOpenMetaMatch(song.id)
                                },
                            )
                        }
                        preview?.takeIf { it.first == song?.id }?.second?.let { candidate ->
                            DropdownMenuItem(
                                text = { Text("下载当前试听歌曲") },
                                onClick = {
                                    showMenu = false
                                    DownloadRepository.get(context).enqueue(candidate)
                                    Toast.makeText(context, "已加入下载队列", Toast.LENGTH_SHORT).show()
                                },
                            )
                        }
                    }
                }
            }

            // 歌名/歌手不放在这里：跟着封面页的唱片走（见 CoverPage），
            // 歌词页只留歌词，顶栏只留「正在播放」+ 操作

            // 封面页 / 歌词页
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) { page ->
                if (page == 0) {
                    // 点击封面/碟片 → 切到歌词
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectTapGestures {
                                    scope.launch { pagerState.animateScrollToPage(1) }
                                }
                            },
                    ) {
                        CoverPage(
                            song = song,
                            isPlaying = state.isPlaying,
                            playerStyle = playerStyle,
                            resumeTitle = resumeQueue.firstOrNull()?.title,
                            onResume = {
                                if (resumeQueue.isNotEmpty()) {
                                    viewModel.playQueue(resumeQueue, 0)
                                }
                            },
                            onMatchCover = { song?.let { onOpenCoverMatch(it.id) } },
                            onEditInfo = { song?.let { onOpenMetaMatch(it.id) } },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                } else {
                    // 单点歌词空白处 → 切回封面（点某一行仍是 seek，由行自身消费）
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectTapGestures {
                                    scope.launch { pagerState.animateScrollToPage(0) }
                                }
                            },
                    ) {
                        LyricPage(
                            state = lyricState,
                            onSearchCandidates = { song?.let { lyricViewModel.searchCandidates(it) } },
                            // 重试 = 重新走一遍"匹配 + 拉取"（失败结果不缓存，所以是真重试）
                            onRetry = { song?.let { lyricViewModel.load(it) } },
                            onMarkLine = { lyricViewModel.markLine(it) },
                            onClearMark = { lyricViewModel.clearMark() },
                            onPlayFromLine = { index ->
                                lyricState.lines.getOrNull(index)?.let { viewModel.playFrom(it.timeMs) }
                            },
                            scrollToIndex = if (isSeeking && lyricState.lines.isNotEmpty()) {
                                LrcParser.findCurrentIndex(lyricState.lines, seekValue.toLong())
                            } else {
                                null
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            // 页码小圆点
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(2) { index ->
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .size(if (pagerState.currentPage == index) 7.dp else 5.dp)
                            .clip(CircleShape)
                            .background(
                                if (pagerState.currentPage == index) {
                                    Color.White
                                } else {
                                    Color.White.copy(alpha = 0.35f)
                                },
                            ),
                    )
                }
            }

            // 进度：细轨道胶囊，拖动时滑块放大
            val position = if (isSeeking) seekValue.toLong() else state.positionMs
            val duration = state.durationMs.coerceAtLeast(1L)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatDuration(position),
                    color = PlayerTextSecondary,
                    fontSize = 11.sp,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(42.dp),
                )
                CapsuleProgressBar(
                    progress = position.toFloat() / duration.toFloat(),
                    onSeekStart = { isSeeking = true },
                    onSeek = {
                        isSeeking = true
                        seekValue = it * duration
                    },
                    onSeekCommit = { fraction ->
                        // 提交时才用最新 duration 换算，切歌后不会按上一首的时长落位
                        viewModel.seekTo((fraction * duration).toLong())
                        isSeeking = false
                    },
                    // 拖动被系统打断：只复位状态，不提交 seek，
                    // 否则 isSeeking 会永久停在 true，进度条从此卡死
                    onSeekCancel = { isSeeking = false },
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 10.dp),
                )
                Text(
                    text = formatDuration(state.durationMs),
                    color = PlayerTextSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.width(42.dp),
                )
            }

            // 控制条：左=播放模式 / 中=上一首·播放·下一首（严格居中） / 右=占位保持居中
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                val mode = viewModel.cyclePlayMode()
                                Toast.makeText(context, mode.label, Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                imageVector = playModeIcon(state.playMode),
                                contentDescription = state.playMode.label,
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        SleepTimerButton(
                            state = state,
                            onClick = { showSleepTimer = true },
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { viewModel.previous() },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipPrevious,
                            contentDescription = "上一曲",
                            tint = Color.White,
                            modifier = Modifier.size(38.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .clickable { viewModel.togglePlayPause() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (state.isPlaying) "暂停" else "播放",
                            tint = NcmRed,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    IconButton(
                        onClick = { viewModel.next() },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipNext,
                            contentDescription = "下一曲",
                            tint = Color.White,
                            modifier = Modifier.size(38.dp),
                        )
                    }
                }

                // 与左侧等宽，保证中间的播放控件严格居中
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    IconButton(
                        onClick = onOpenQueue,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                            contentDescription = "播放队列",
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
        }

        if (showSleepTimer) {
            SleepTimerSheet(
                state = state,
                onPickMinutes = { minutes ->
                    viewModel.setSleepTimer(minutes)
                    showSleepTimer = false
                },
                onEndOfTrack = {
                    viewModel.setSleepTimerEndOfTrack()
                    showSleepTimer = false
                },
                onCancelTimer = {
                    viewModel.cancelSleepTimer()
                    showSleepTimer = false
                },
                onDismiss = { showSleepTimer = false },
            )
        }

        if (lyricState.showPicker) {
            LyricCandidateOverlay(
                candidates = lyricState.candidates,
                isLoading = lyricState.isLoading,
                source = lyricState.source,
                error = lyricState.error,
                onSourceChange = { source -> song?.let { lyricViewModel.searchCandidates(it, source) } },
                onChoose = { lyricViewModel.chooseCandidate(it) },
                onDismiss = { lyricViewModel.dismissPicker() },
            )
        }
    }
}

/** 播放页左下角的睡眠定时器入口：开启后直接显示剩余时间 */
@Composable
private fun SleepTimerButton(state: PlaybackUiState, onClick: () -> Unit) {
    val active = state.sleepTimerRemainingMs >= 0 || state.sleepTimerEndOfTrack
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Default.Timer,
            contentDescription = "睡眠定时器",
            tint = if (active) NcmRed else Color.White.copy(alpha = 0.85f),
            modifier = Modifier.size(22.dp),
        )
        if (state.sleepTimerRemainingMs > 0) {
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = formatDuration(state.sleepTimerRemainingMs),
                color = NcmRed,
                fontSize = 11.sp,
            )
        } else if (state.sleepTimerEndOfTrack) {
            Spacer(modifier = Modifier.width(4.dp))
            Text(text = "本曲", color = NcmRed, fontSize = 11.sp)
        }
    }
}

/** 睡眠定时器：圆角抽屉，选播完当前歌 / 15·30·60 分钟后淡出暂停 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SleepTimerSheet(
    state: PlaybackUiState,
    onPickMinutes: (Int) -> Unit,
    onEndOfTrack: () -> Unit,
    onCancelTimer: () -> Unit,
    onDismiss: () -> Unit,
) {
    val active = state.sleepTimerRemainingMs >= 0 || state.sleepTimerEndOfTrack
    val current = when {
        state.sleepTimerRemainingMs > 0 -> "剩余 ${formatDuration(state.sleepTimerRemainingMs)}"
        state.sleepTimerEndOfTrack -> "当前：播完这首就停"
        else -> "到时音量会先淡出，再自动暂停"
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF17171A),
        contentColor = Color.White,
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = Color.White.copy(alpha = 0.28f))
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Text(
                text = "睡眠定时器",
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = current, color = PlayerTextSecondary, fontSize = 12.sp)
            Spacer(modifier = Modifier.height(8.dp))
            listOf(15, 30, 60).forEach { minutes ->
                TimerOption(text = "$minutes 分钟后") { onPickMinutes(minutes) }
            }
            TimerOption(
                text = "播完当前这首",
                selected = state.sleepTimerEndOfTrack,
                onClick = onEndOfTrack,
            )
            if (active) {
                TimerOption(text = "关闭定时器", onClick = onCancelTimer)
            }
        }
    }
}

@Composable
private fun TimerOption(
    text: String,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            fontSize = 15.sp,
            color = if (selected) NcmRed else MaterialTheme.colorScheme.onSurface,
        )
        if (selected) {
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = NcmRed,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * 细轨道胶囊进度条：4dp 轨道 + 白色已播段 + 小滑块，拖动时滑块放大，点击/拖动都能跳转。
 * 交互面积高 26dp，比视觉轨道高得多，但不参与任何布局变动。
 *
 * 手势协程是长命的（pointerInput(Unit)），所以回调一律经 rememberUpdatedState 取最新值：
 * 否则切歌之后还会拿上一首的 duration 去换算，seek 会落到错位置。
 */
@Composable
private fun CapsuleProgressBar(
    progress: Float,
    onSeekStart: () -> Unit,
    onSeek: (Float) -> Unit,
    onSeekCommit: (Float) -> Unit,
    onSeekCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragging by remember { mutableStateOf(false) }
    val thumbScale by animateFloatAsState(
        targetValue = if (dragging) 1.5f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium),
        label = "thumbScale",
    )
    val safe = progress.coerceIn(0f, 1f)

    val currentOnSeekStart by rememberUpdatedState(onSeekStart)
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnSeekCommit by rememberUpdatedState(onSeekCommit)
    val currentOnSeekCancel by rememberUpdatedState(onSeekCancel)
    val currentProgress by rememberUpdatedState(safe)
    // 拖动中的最后一个位置：松手时用它提交，不依赖父级 state 的写入时机
    val dragFraction = remember { mutableFloatStateOf(safe) }

    BoxWithConstraints(
        modifier = modifier
            .height(26.dp)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(safe, 0f..1f)
                setProgress { target ->
                    val fraction = target.coerceIn(0f, 1f)
                    currentOnSeek(fraction)
                    currentOnSeekCommit(fraction)
                    true
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragging = true
                        // 从当前位置开始，避免首帧未更新时提交到 0
                        dragFraction.floatValue = currentProgress
                        currentOnSeekStart()
                    },
                    onDragEnd = {
                        dragging = false
                        currentOnSeekCommit(dragFraction.floatValue)
                    },
                    onDragCancel = {
                        // 取消不等于松手：只复位状态，不提交 seek
                        dragging = false
                        currentOnSeekCancel()
                    },
                ) { change, _ ->
                    val w = size.width
                    if (w > 0) {
                        val fraction = (change.position.x / w).coerceIn(0f, 1f)
                        dragFraction.floatValue = fraction
                        currentOnSeek(fraction)
                        change.consume()
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val w = size.width
                    if (w > 0) {
                        val fraction = (offset.x / w).coerceIn(0f, 1f)
                        currentOnSeek(fraction)
                        currentOnSeekCommit(fraction)
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val trackHeight = 4.dp
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.18f)),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(safe)
                .height(trackHeight)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.92f)),
        )
        val thumbSize = 12.dp * thumbScale
        Box(
            modifier = Modifier
                .offset(x = maxWidth * safe - thumbSize / 2)
                .size(thumbSize)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

/** 封面/背景：按封面主色生成的氛围渐变 + 模糊封面，无封面时用默认红黑渐变 */
@Composable
private fun PlayerBackground(song: Song?) {
    val art = rememberAlbumArt(song)
    // 换歌时主色用 600ms 抹过去，不硬切
    val ambientTop by animateColorAsState(
        targetValue = rememberAmbientColor(art) ?: PlayerBgTop,
        animationSpec = tween(durationMillis = 600),
        label = "playerAmbient",
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(ambientTop, PlayerBgBottom))),
    ) {
        // 模糊背景跟着换歌淡入淡出
        Crossfade(
            targetState = art,
            animationSpec = tween(durationMillis = 500),
            label = "playerBackdrop",
        ) { bitmap ->
            if (bitmap != null) {
                val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Modifier.blur(48.dp)
                } else {
                    Modifier
                }
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(blurModifier)
                        .alpha(0.5f),
                )
            } else {
                Box(modifier = Modifier.fillMaxSize())
            }
        }
        // 遮罩比原来淡一档：封面主色的氛围要真的透出来
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0x85000000),
                            Color(0xB3000000),
                            Color(0xE60A0505),
                        ),
                    ),
                ),
        )
    }
}

/** 封面页：播放页样式里二选一——黑胶唱片机 / 大圆角封面 */
@Composable
private fun CoverPage(
    song: Song?,
    isPlaying: Boolean,
    playerStyle: PlayerStyle,
    resumeTitle: String?,
    onResume: () -> Unit,
    onMatchCover: () -> Unit,
    onEditInfo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val art = rememberAlbumArt(song)
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        // 唱片机直径固定 320dp；屏幕不够高时按可用高度收缩，避免整台机器被挤出屏幕。
        // 这里的 maxHeight 是整页高度、不扣下面的歌名/歌手/按钮，所以系数压到 0.66
        // （歌名+歌手搬下来之后又占掉约 50dp，系数太大时小屏会把它们顶出可视区）。
        // contentAlignment 必须显式写 Center：BoxWithConstraints 默认是 TopStart，
        // 会把整台机器贴到屏幕左边（Column 的 CenterHorizontally 管不到它的子级）。
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val diameter = minOf(320.dp, maxHeight * 0.66f)
            when (playerStyle) {
                PlayerStyle.VINYL -> RotatingDisc(
                    song = song,
                    isPlaying = isPlaying,
                    diameter = diameter,
                )

                PlayerStyle.COVER -> CoverArtCard(
                    song = song,
                    isPlaying = isPlaying,
                    diameter = diameter,
                )
            }
        }
        // 歌名（大） + 歌手（小灰）跟着唱片走，专辑不单独占一行（要看/改专辑走「修改信息」）
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = song?.title ?: "未在播放",
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 28.dp),
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = song?.artist.orEmpty(),
            color = PlayerTextSecondary,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 48.dp),
        )
        if (song != null) {
            Spacer(modifier = Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.16f),
                    modifier = Modifier.clickable { onMatchCover() },
                ) {
                    Text(
                        text = if (art != null) "更换封面" else "匹配封面",
                        color = Color.White,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.16f),
                    modifier = Modifier.clickable { onEditInfo() },
                ) {
                    Text(
                        text = "修改信息",
                        color = Color.White,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        } else if (resumeTitle != null) {
            // 没在播放（冷启动直接进播放页）：给一条「继续听」，免得面对空唱片机
            Spacer(modifier = Modifier.height(14.dp))
            Surface(
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.16f),
                modifier = Modifier.clickable(onClick = onResume),
            ) {
                Text(
                    text = "继续听《$resumeTitle》",
                    color = Color.White,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                )
            }
        }
    }
}

/**
 * 大圆角封面样式：整张封面铺满、播放时放大、暂停时微缩，背后一圈用封面主色的弥散光晕。
 * 深色页面上不用阴影表达层次，改用主色光晕把封面托起来。
 */
@Composable
private fun CoverArtCard(song: Song?, isPlaying: Boolean, diameter: Dp) {
    val art = rememberAlbumArt(song)
    val ambient = rememberAmbientColor(art) ?: NcmRed
    val scale by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0.92f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessMediumLow),
        label = "coverScale",
    )
    Box(
        modifier = Modifier.size(diameter),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(diameter * 1.02f)
                .graphicsLayer { alpha = if (isPlaying) 0.6f else 0.34f }
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(ambient.copy(alpha = 0.55f), Color.Transparent),
                    ),
                    shape = CircleShape,
                ),
        )
        AlbumArt(
            song = song,
            size = diameter * 0.86f,
            shape = RoundedCornerShape(diameter * 0.08f),
            modifier = Modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        )
    }
}

/**
 * 唱片机：金属转盘 + 黑胶盘（纹路/光泽）+ 会转的封面标签 + 中心轴钉，外加一支会摆动的唱臂。
 *
 * 层次由里到外：标签（专辑封面，跟着转）→ 黑胶盘（同心纹路 + 静态光泽）→ 转盘外圈（拉丝金属）。
 * **只有标签和轴钉在转**：纹路是同心圆、转了看不出来；光泽不跟着转才像"固定光源照在黑胶上"。
 * 唱臂播放时落到唱片上、暂停时抬回支架，靠 [Tonearm] 的 rotationZ 摆动。
 * 所有尺寸都按 [diameter] 等比算，屏幕变小时整机一起缩，不会出现比例走样。
 */
@Composable
private fun RotatingDisc(song: Song?, isPlaying: Boolean, diameter: Dp) {
    var angle by remember { mutableFloatStateOf(0f) }
    var speed by remember { mutableFloatStateOf(0f) }
    var sweep by remember { mutableFloatStateOf(0f) }
    val art = rememberAlbumArt(song)
    // 转盘金属圈微染封面主色：让"机器"和封面属于同一套配色
    val ambient = rememberAmbientColor(art)
    val playing = rememberUpdatedState(isPlaying)
    // 进页动效：整机淡入 + 从静止加速到额定转速（speed 初值就是 0）
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        appear.animateTo(1f, tween(durationMillis = 520, easing = FastOutSlowInEasing))
    }
    val armAngle by animateFloatAsState(
        targetValue = if (isPlaying) TONEARM_PLAYING else TONEARM_IDLE,
        animationSpec = tween(durationMillis = 650),
        label = "tonearmAngle",
    )

    // 一条帧循环同时驱动「唱片转身」与「高光扫过」：
    // 转速按指数逼近目标值——加速快（0.45s 常数）、减速慢（1.6s 常数），暂停时像真唱盘一样惯性停下；
    // 高光与播放状态无关，固定 10 秒转一圈。
    LaunchedEffect(Unit) {
        var last = 0L
        while (isActive) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val dt = (now - last) / 1_000_000_000f
                    val target = if (playing.value) SPIN_SPEED else 0f
                    val tau = if (target > speed) SPIN_ACCEL_TAU else SPIN_DECEL_TAU
                    speed += (target - speed) * (1f - exp(-dt / tau))
                    angle = (angle + speed * dt) % 360f
                    sweep = (sweep + dt * SWEEP_SPEED) % 360f
                }
                last = now
            }
        }
    }

    val vinyl = diameter * 0.9375f
    val label = diameter * 0.675f
    val grooveGap = diameter * 0.0081f
    // 金属圈的扫掠渐变：有封面主色时往主色偏一点，没有就用原来的中性灰
    val rimColors = remember(ambient) {
        val base = listOf(
            Color(0xFF35353B),
            Color(0xFF131316),
            Color(0xFF3C3C43),
            Color(0xFF16161A),
            Color(0xFF35353B),
        )
        if (ambient == null) base else base.map { lerp(it, ambient, 0.38f) }
    }

    Box(
        modifier = Modifier
            .size(diameter)
            .graphicsLayer {
                alpha = appear.value
                val scale = 0.94f + 0.06f * appear.value
                scaleX = scale
                scaleY = scale
            },
        contentAlignment = Alignment.Center,
    ) {
        // 转盘外圈：贴着外沿一层柔黑晕（深色页面上用"更黑"把整机托起来），
        // 再铺一圈拉丝金属 + 外沿高光描边
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2, size.height / 2)
            val half = size.minDimension / 2
            val rimRadius = half * 0.985f
            drawCircle(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.86f to Color.Transparent,
                        0.95f to Color.Black.copy(alpha = 0.60f),
                        1f to Color.Transparent,
                    ),
                    center = center,
                    radius = half,
                ),
                radius = half,
                center = center,
            )
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = rimColors,
                    center = center,
                ),
                radius = rimRadius,
                center = center,
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.10f),
                radius = rimRadius,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
        }

        // 黑胶盘
        Box(
            modifier = Modifier
                .size(vinyl)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF1E1E22), Color(0xFF0B0B0D), Color(0xFF26262B)),
                    ),
                ),
        ) {
            // 同心纹路（静止）：纹路是同心圆，转了也看不出来，所以不参与旋转
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2, size.height / 2)
                val outer = size.minDimension / 2
                var radius = label.toPx() / 2 + grooveGap.toPx()
                var index = 0
                while (radius < outer - 1.dp.toPx()) {
                    drawCircle(
                        color = Color.White.copy(alpha = if (index % 3 == 0) 0.07f else 0.04f),
                        radius = radius,
                        center = center,
                        style = Stroke(width = 0.8.dp.toPx()),
                    )
                    radius += grooveGap.toPx()
                    index++
                }
            }
            // 缓慢扫过的高光：极淡的一道光带 10 秒绕一圈，
            // 亮度压得很低（0.07/0.05）是为了只提示"盘在动"，不抢封面
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { rotationZ = sweep },
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val center = Offset(size.width / 2, size.height / 2)
                    val outer = size.minDimension / 2
                    drawCircle(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = 0.07f),
                                Color.Transparent,
                                Color.White.copy(alpha = 0.05f),
                                Color.Transparent,
                            ),
                            start = Offset(0f, 0f),
                            end = Offset(size.width, size.height),
                        ),
                        radius = outer,
                        center = center,
                    )
                }
            }

            // 会转的部分：封面标签 + 中心轴钉
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { rotationZ = angle },
                contentAlignment = Alignment.Center,
            ) {
                AlbumArt(
                    song = song,
                    size = label,
                    shape = CircleShape,
                    showPlaceholderIcon = false,
                    modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape),
                )
                if (art == null) {
                    Box(
                        modifier = Modifier
                            .size(label * 0.42f)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.92f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = NcmRed,
                            modifier = Modifier.size(label * 0.19f),
                        )
                    }
                }
                // 中心轴钉：深色轴 + 细高光环 + 一点高光，替代原来那个"洞"
                Box(
                    modifier = Modifier
                        .size(diameter * 0.045f)
                        .clip(CircleShape)
                        .background(Color(0xFF121214))
                        .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(diameter * 0.009f)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.55f)),
                    )
                }
            }
        }

        // 唱臂：支点在转盘右上外侧，播放时落到唱片上、暂停时抬起。
        // 抬起时整体再往上挪 2.5dp，让"唱头离开了盘面"这件事在旋转角之外也看得出来
        Tonearm(
            angle = armAngle,
            diameter = diameter,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(
                    x = -(diameter * 0.047f),
                    y = diameter * 0.0753f - if (isPlaying) 0.dp else 2.5.dp,
                ),
        )
    }
}

/**
 * 唱臂：右端是支点、左端是唱头，所以旋转原点取 `TransformOrigin(1f, 0.5f)`——
 * 在支点上摆动，而不是绕整条臂的中点转（那样唱头会横移，一眼假）。
 */
@Composable
private fun Tonearm(angle: Float, diameter: Dp, modifier: Modifier = Modifier) {
    val armWidth = diameter * 0.30f
    val rodThickness = diameter * 0.014f
    val headWidth = diameter * 0.05f
    val headHeight = diameter * 0.0375f
    val pivotSize = diameter * 0.0375f
    val metal = Brush.linearGradient(
        listOf(Color(0xFF9A9AA4), Color(0xFF3A3A42), Color(0xFF202024)),
    )
    Row(
        modifier = modifier.graphicsLayer {
            rotationZ = angle
            transformOrigin = TransformOrigin(1f, 0.5f)
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 唱头（远端）
        Box(
            modifier = Modifier
                .size(width = headWidth, height = headHeight)
                .clip(RoundedCornerShape(diameter * 0.008f))
                .background(metal),
        )
        // 臂杆
        Box(
            modifier = Modifier
                .width(armWidth - headWidth - pivotSize)
                .height(rodThickness)
                .background(metal),
        )
        // 支点轴帽
        Box(
            modifier = Modifier
                .size(pivotSize)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Color(0xFF8E8E98), Color(0xFF26262B)))),
        )
    }
}

/** 唱臂角度：播放时落在唱片上，暂停时抬回支架（0° = 水平指向左侧，负角度往下压） */
private const val TONEARM_PLAYING = -42f
private const val TONEARM_IDLE = 12f

/** 唱盘额定转速（度/秒）：12°/s ≈ 30 秒一圈，和黑胶的观感接近 */
private const val SPIN_SPEED = 12f

/** 转速的时间常数（秒）：加速快、减速慢，才有"有惯性的转盘"的感觉 */
private const val SPIN_ACCEL_TAU = 0.45f
private const val SPIN_DECEL_TAU = 1.6f

/** 高光扫过的角速度（度/秒）：36°/s = 10 秒一圈 */
private const val SWEEP_SPEED = 36f

private fun playModeIcon(mode: PlayMode): ImageVector = when (mode) {
    PlayMode.ORDER -> Icons.AutoMirrored.Filled.PlaylistPlay
    PlayMode.LIST_LOOP -> Icons.Default.Repeat
    PlayMode.SINGLE_LOOP -> Icons.Default.RepeatOne
    PlayMode.SHUFFLE -> Icons.Default.Shuffle
}

/** 下拉手势的结束方式。 */
internal enum class PullGestureEnd {
    /** 有效且未被消费的松手：**只有这条**能提交关闭 */
    RELEASED,

    /** 位移已被子组件消费（歌词滚屏、横向翻页） */
    CONSUMED,

    /** 指针丢失 / 事件流中断（异常终止） */
    POINTER_LOST,
}

/** 下拉手势松手时该做什么。 */
internal enum class PullReleaseAction {
    /** 离场动画已经在跑：既不能取消它（会连带取消 onBack），也不能再结算一次 */
    IGNORE,

    /** 不过阀值 / 手势被打断：弹回原处 */
    SPRING_BACK,

    /** 过阀值：滑出屏幕后再退出页面 */
    CLOSE,
}

/**
 * 「事件终止」到「结算」的唯一接线口。
 * 生产代码只负责把 end / pullY / closing 原样交进来，判断全在这个函数里，
 * 所以单元测试用同一参数形状就能覆盖真实路径（上一版正是「测一份参数、传另一份」被打回）。
 *
 * 只有 RELEASED（有效且未被消费的松手）才可能 CLOSE；被消费、指针丢失一律只回弹；
 * closing 优先于一切（否则二次结算会取消离场协程里的 onBack）。
 */
internal fun pullGestureEndAction(
    end: PullGestureEnd,
    pullY: Float,
    closeThreshold: Float,
    closing: Boolean,
): PullReleaseAction = when {
    closing -> PullReleaseAction.IGNORE
    end != PullGestureEnd.RELEASED -> PullReleaseAction.SPRING_BACK
    pullY >= closeThreshold -> PullReleaseAction.CLOSE
    else -> PullReleaseAction.SPRING_BACK
}
