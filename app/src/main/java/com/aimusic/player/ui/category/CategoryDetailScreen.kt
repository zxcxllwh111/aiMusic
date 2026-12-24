package com.aimusic.player.ui.category

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.room.SongEntity
import com.aimusic.player.data.room.toSong
import com.aimusic.player.playback.PlaybackViewModel
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.components.EmptyState
import com.aimusic.player.ui.components.SongRow
import com.aimusic.player.ui.components.rememberMetadataOverrides
import com.aimusic.player.ui.components.rememberNowPlaying
import com.aimusic.player.ui.components.rememberTitleOverrides
import com.aimusic.player.ui.components.withDisplayMeta
import com.aimusic.player.ui.components.withDisplayTitle
import com.aimusic.player.ui.library.LibraryViewModel
import com.aimusic.player.ui.player.LocalMiniPlayerHeight
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.AppSurfaceHigh
import com.aimusic.player.ui.theme.DividerColor
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import kotlin.math.roundToInt

/**
 * 分类详情页：按自定义播放顺序展示歌曲，可移除、可从全部歌曲中添加。
 *
 * 长按任意歌曲进入排序模式：行首是名次徽标（点它可输入指定名次），
 * 行尾是拖拽手柄——按住手柄直接拖动排序，拖到列表边缘自动滚动，
 * 松手后一次性写库。名次是连续的 1..n，
 * 输入的名次若与其他歌曲相同，则新歌占该名次、其余依次顺延。
 *
 * 防抽动要点：拖拽中只改本地顺序不写库（DB 回流合并会跳过拖拽过程）；
 * 被拖行用 graphicsLayer 位移（不参与布局测量）+ 去掉自身的 animateItem，
 * 避免布局动画和手部位移叠加打架；其余行保留 animateItem 做让位动画。
 * 重排还要在重排前钉住视口，否则 LazyColumn 的首可见行 key 锚定会把列表整体滚一行
 * （拖第一首时表现为列表闪一下、第一首消失），见 pinRevision 的注释。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CategoryDetailScreen(
    categoryId: Long,
    viewModel: CategoryViewModel,
    libraryViewModel: LibraryViewModel,
    playbackViewModel: PlaybackViewModel,
    onSongClick: () -> Unit,
    onOpenQueue: () -> Unit = {},
    onBack: () -> Unit,
) {
    val detail by viewModel.detail.collectAsStateWithLifecycle()
    // 只订阅「当前是哪首歌 + 是否在出声」：整条播放状态里还有 positionMs，
    // 每 500ms 变一次，直接 collect 会把整个列表带着重组
    val nowPlaying = rememberNowPlaying(playbackViewModel)
    val titleOverrides = rememberTitleOverrides()
    val metaOverrides = rememberMetadataOverrides()
    var showAddSongs by remember { mutableStateOf(false) }
    var sortMode by remember { mutableStateOf(false) }
    var editingMediaId by remember { mutableStateOf<Long?>(null) }

    val songs = detail?.songs.orEmpty()
    val songsById = remember(songs) { songs.associateBy { it.mediaId } }
    val dbIds = remember(songs) { songs.map { it.mediaId } }

    // 排序结果先做本地乐观更新，再写库，避免快速操作时读到旧状态
    val orderedIdsState = remember { mutableStateOf<List<Long>>(emptyList()) }
    val orderedIds = orderedIdsState.value
    val visibleIds = orderedIds.ifEmpty { dbIds }

    // 拖拽状态：用 State 对象本身（而非解包后的值），避免 pointerInput 闭包读到旧快照
    val draggingIdState = remember { mutableStateOf<Long?>(null) }
    val dragOffsetState = remember { mutableFloatStateOf(0f) }
    val dragStartState = remember { mutableIntStateOf(-1) }
    val dragHeightState = remember { mutableIntStateOf(0) }
    val draggingId = draggingIdState.value

    val listState = rememberLazyListState()

    // 拖拽期间把视口钉住，位置在重排发生前记录（见 DragHandle 里 pinViewport 的调用）。
    //
    // LazyColumn 会按 key 把「首个可见行」锚回原位：只要首行正好是被拖的那一行，
    // 重排（0→1）之后它会认为首行掉到了下面，于是整体滚一行把它拉回来——
    // 表现就是列表突然闪一下、首行不见了、第二首顶到了最上面。
    //
    // 关键在于「什么时候」请求：在手势回调里 requestScrollToItem 是无效的，
    // 因为那一刻 item provider 还是旧顺序，紧接着的强制测量会把锚点 key 又记成被拖行；
    // 放到 SideEffect 里则是在新顺序已经进入 provider 之后执行，锚点 key 清掉后不会再被改回去。
    val pinRevision = remember { mutableIntStateOf(0) }
    val pinIndex = remember { mutableIntStateOf(0) }
    val pinOffset = remember { mutableIntStateOf(0) }
    val pinnedRevision = remember { intArrayOf(-1) }
    val revision = pinRevision.intValue
    SideEffect {
        if (pinnedRevision[0] != revision) {
            pinnedRevision[0] = revision
            listState.requestScrollToItem(pinIndex.intValue, pinOffset.intValue)
        }
    }

    val orderedSongs = remember(visibleIds, songsById) { visibleIds.mapNotNull { songsById[it] } }
    val playable = remember(orderedSongs, titleOverrides, metaOverrides) {
        orderedSongs.map {
            it.withDisplayTitle(titleOverrides).withDisplayMeta(metaOverrides).toSong()
        }
    }
    // 行内取下标用查表，避免每帧 O(n) indexOf（拖拽时全列表重组）
    val indexById = remember(visibleIds) {
        visibleIds.withIndex().associate { (i, id) -> id to i }
    }

    LaunchedEffect(categoryId) { viewModel.openDetail(categoryId) }

    // 库里的歌曲集合变化时合并：保留本地相对顺序，只处理新增/移除。
    // 拖拽过程中跳过，避免 DB 回流和手指打架（松手写库后自然会再触发一次）。
    //
    // 新出现的歌要放在**最前面**：DB 里新加入的歌顺序号比所有人都小（默认 = 添加时间倒序），
    // 若在这里追加到末尾，刚加进分类的歌会先跳到列表底部，等下次进页面才回到顶部。
    LaunchedEffect(dbIds) {
        if (draggingIdState.value != null) return@LaunchedEffect
        val known = orderedIdsState.value.filter { it in dbIds }
        val added = dbIds.filterNot { it in known }
        orderedIdsState.value = added + known
    }

    fun applyOrder(ids: List<Long>) {
        orderedIdsState.value = ids
        viewModel.saveSongOrder(categoryId, ids)
    }

    fun commitOrder(ids: List<Long>) {
        viewModel.saveSongOrder(categoryId, ids)
    }

    /** 把第 [from] 位挪到第 [to] 位（0 基），其余顺延（名次徽标/无障碍操作用，单次写库） */
    fun moveTo(from: Int, to: Int) {
        val current = orderedIdsState.value.ifEmpty { dbIds }
        if (from !in current.indices) return
        val target = to.coerceIn(0, current.lastIndex)
        if (target == from) return
        applyOrder(current.toMutableList().apply { add(target, removeAt(from)) })
    }

    Scaffold(
        containerColor = AppBackground,
        topBar = {
            BrandTopBar(
                title = if (sortMode) "调整顺序" else detail?.category?.name ?: "分类详情",
                onBack = { if (sortMode) sortMode = false else onBack() },
                actions = {
                    if (sortMode) {
                        TextButton(onClick = { sortMode = false }) {
                            Text(
                                text = "完成",
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    } else {
                        TextButton(onClick = { showAddSongs = true }) {
                            Text(
                                text = "添加歌曲",
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                detail == null -> CircularProgressIndicator(
                    color = NcmRed,
                    modifier = Modifier.align(Alignment.Center),
                )

                songs.isEmpty() -> EmptyState(
                    icon = Icons.Default.LibraryMusic,
                    title = "该分类还没有歌曲",
                    description = "从本地音乐里挑几首加进来，顺序之后可以再调",
                    actionLabel = "添加歌曲",
                    onAction = { showAddSongs = true },
                )

                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    // 迷你播放条是公共层常驻的，末行要能让开它
                    contentPadding = PaddingValues(bottom = LocalMiniPlayerHeight.current),
                    // 拖拽中禁用列表自身的手势滚动，手指只归手柄，避免两者抢事件抽动；
                    // 边缘自动滚动走下面的 scrollBy，不受影响
                    userScrollEnabled = draggingId == null,
                ) {
                    // 头图只在普通模式下出现：排序模式里行首是名次徽标，头图会白占一屏
                    if (!sortMode) {
                        item(key = "category_header") {
                            CategoryHeader(
                                name = detail?.category?.name.orEmpty(),
                                categoryId = categoryId,
                                coverSongs = playable.take(4),
                                songCount = playable.size,
                                onPlayAll = {
                                    if (playable.isNotEmpty()) {
                                        playbackViewModel.playQueue(playable, 0)
                                        onSongClick()
                                    }
                                },
                                onShuffle = {
                                    if (playable.isNotEmpty()) {
                                        playbackViewModel.playQueue(playable.shuffled(), 0)
                                        onSongClick()
                                    }
                                },
                                onAddSongs = { showAddSongs = true },
                            )
                        }
                    }
                    items(orderedSongs, key = { it.mediaId }) { entity ->
                        val index = indexById[entity.mediaId] ?: return@items
                        val isDragging = sortMode && draggingId == entity.mediaId
                        SongRow(
                            song = playable.getOrNull(index) ?: return@items,
                            modifier = Modifier
                                // 被拖行去掉 animateItem：它的位置由手指位移直接驱动，
                                // 再叠加布局动画就会和手指打架抽动；其余行保留做让位动画
                                .then(if (isDragging) Modifier else Modifier.animateItem())
                                .zIndex(if (isDragging) 1f else 0f)
                                .graphicsLayer {
                                    if (isDragging) {
                                        val itemHeight = dragHeightState.intValue
                                        translationY = dragOffsetState.floatValue -
                                            (index - dragStartState.intValue) * itemHeight
                                        scaleX = 1.03f
                                        scaleY = 1.03f
                                        shadowElevation = 10.dp.toPx()
                                    }
                                }
                                .semantics {
                                    if (sortMode) {
                                        customActions = listOf(
                                            CustomAccessibilityAction("上移一位") {
                                                val i = indexById[entity.mediaId] ?: -1
                                                if (i > 0) moveTo(i, i - 1)
                                                true
                                            },
                                            CustomAccessibilityAction("下移一位") {
                                                val i = indexById[entity.mediaId] ?: -1
                                                if (i >= 0 && i < visibleIds.lastIndex) moveTo(i, i + 1)
                                                true
                                            },
                                        )
                                    }
                                },
                            // 排序模式下行内无点击行为，关掉整行手势让位给拖拽手柄
                            rowClickable = !sortMode,
                            nowPlaying = nowPlaying.isCurrent(entity.mediaId),
                            playing = nowPlaying.isPlaying(entity.mediaId),
                            onClick = {
                                if (!sortMode) {
                                    // 从分类里播放：当前播放队列变为该分类的歌曲（顺序即自定义顺序）
                                    playbackViewModel.playQueue(playable, index)
                                    onSongClick()
                                }
                            },
                            onLongClick = { if (!sortMode) sortMode = true },
                            leading = if (sortMode) {
                                {
                                    PositionBadge(
                                        position = index + 1,
                                        onClick = { editingMediaId = entity.mediaId },
                                    )
                                }
                            } else {
                                null
                            },
                            trailing = {
                                if (sortMode) {
                                    DragHandle(
                                        mediaId = entity.mediaId,
                                        listState = listState,
                                        orderedIdsState = orderedIdsState,
                                        draggingIdState = draggingIdState,
                                        dragOffsetState = dragOffsetState,
                                        dragStartState = dragStartState,
                                        dragHeightState = dragHeightState,
                                        pinIndexState = pinIndex,
                                        pinOffsetState = pinOffset,
                                        pinRevisionState = pinRevision,
                                        onCommit = ::commitOrder,
                                    )
                                } else {
                                    IconButton(
                                        onClick = {
                                            viewModel.removeSongFromCategory(categoryId, entity.mediaId)
                                        },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.RemoveCircleOutline,
                                            contentDescription = "移出分类",
                                            tint = MaterialTheme.colorScheme.outline,
                                        )
                                    }
                                }
                            },
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(start = if (sortMode) 62.dp else 76.dp),
                            color = DividerColor,
                            thickness = 0.6.dp,
                        )
                    }
                }
            }
        }
    }

    val editingId = editingMediaId
    if (editingId != null) {
        PositionDialog(
            total = orderedSongs.size,
            initial = ((indexById[editingId] ?: 0) + 1).coerceAtLeast(1),
            onDismiss = { editingMediaId = null },
            onConfirm = { position ->
                val from = orderedIdsState.value.ifEmpty { dbIds }.indexOf(editingId)
                if (from >= 0) moveTo(from, position - 1)
                editingMediaId = null
            },
        )
    }

    if (showAddSongs) {
        AddSongsDialog(
            libraryViewModel = libraryViewModel,
            onConfirm = { selected ->
                viewModel.addSongsToCategories(listOf(categoryId), selected)
                showAddSongs = false
            },
            onDismiss = { showAddSongs = false },
        )
    }
}

/**
 * 详情页头图：大封面 + 分类名 + 歌曲数 + 播放全部 / 随机播放 / 添加歌曲。
 *
 * 封面复用分类网格那一份拼贴逻辑（同一个分类在两处长得一样），
 * 三个动作也放在头图里，省得"想放随机播放还得回上一层"。
 */
@Composable
private fun CategoryHeader(
    name: String,
    categoryId: Long,
    coverSongs: List<Song>,
    songCount: Int,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onAddSongs: () -> Unit,
) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(132.dp)
                    .clip(RoundedCornerShape(16.dp)),
            ) {
                CategoryCover(
                    name = name,
                    id = categoryId,
                    songs = coverSongs,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    color = TextPrimary,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (songCount > 0) "$songCount 首" else "还没有歌曲",
                    color = TextSecondary,
                    fontSize = 13.sp,
                )
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onPlayAll,
                enabled = songCount > 0,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("播放全部", fontSize = 13.sp)
            }
            OutlinedButton(
                onClick = onShuffle,
                enabled = songCount > 0,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Shuffle,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("随机", fontSize = 13.sp)
            }
            OutlinedButton(
                onClick = onAddSongs,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("添加歌曲", fontSize = 13.sp)
            }
        }
    }
}

/**
 * 拖拽手柄：按住直接拖，不用长按。
 *
 * 用「起始下标 + 手指总位移 / 行高」算目标位置，而不是用每次布局后的
 * 可见行位置反推——后者会在列表重排时把自己的位移重复计算进去，
 * 越拖越抖，这是之前鬼畜的主要来源。
 */
@Composable
private fun DragHandle(
    mediaId: Long,
    listState: LazyListState,
    orderedIdsState: MutableState<List<Long>>,
    draggingIdState: MutableState<Long?>,
    dragOffsetState: MutableFloatState,
    dragStartState: MutableIntState,
    dragHeightState: MutableIntState,
    pinIndexState: MutableIntState,
    pinOffsetState: MutableIntState,
    pinRevisionState: MutableIntState,
    onCommit: (List<Long>) -> Unit,
) {
    val haptics = LocalHapticFeedback.current

    // 记录当前视口位置并请求钉住：重排会让 LazyColumn 按 key 把首可见行锚回原位，
    // 首行被拖走时就会整体滚一行（闪跳）。详细原因见 CategoryDetailScreen 的 pinRevision。
    val pinViewport: () -> Unit = {
        pinIndexState.intValue = listState.firstVisibleItemIndex
        pinOffsetState.intValue = listState.firstVisibleItemScrollOffset
        pinRevisionState.intValue++
    }

    // 边缘自动滚动：按帧推进，而不是在每个拖动事件里启动协程（后者一卡一卡）。
    // 只在本行被拖拽时运行，拖拽结束随 key 变化自动取消。
    LaunchedEffect(draggingIdState.value) {
        if (draggingIdState.value != mediaId) return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            val itemHeight = dragHeightState.intValue
            if (itemHeight <= 0) continue
            val info = listState.layoutInfo.visibleItemsInfo
                .firstOrNull { it.key == mediaId } ?: continue
            val current = orderedIdsState.value.indexOf(mediaId)
            if (current < 0) continue
            // 行在屏幕上的位置 = 布局位置 + 手指位移 - 被列表重排抵消掉的那部分
            val translation = dragOffsetState.floatValue -
                (current - dragStartState.intValue) * itemHeight
            val top = info.offset + translation
            val bottom = top + info.size
            val layout = listState.layoutInfo
            val edge = 120f
            val delta = when {
                top < layout.viewportStartOffset + edge ->
                    (top - layout.viewportStartOffset - edge).coerceAtMost(-8f)

                bottom > layout.viewportEndOffset - edge ->
                    (bottom - layout.viewportEndOffset + edge).coerceAtLeast(8f)

                else -> 0f
            }
            // 列表滚动后拖拽行会被一起带走，位移要同步补偿，手指才能一直"粘"着它
            if (delta != 0f) {
                // 必须用 scrollBy 实际吃掉的距离：到顶/到底时滚动会被钳住（返回 0），
                // 若仍按请求量补偿，位移会每帧多叠一份，行就自己跑偏（拖到第一名时最明显）
                val consumed = listState.scrollBy(delta)
                if (consumed != 0f) {
                    dragOffsetState.floatValue += consumed
                    // 钉住目标跟着挪：否则同一帧里重排的钉住请求会把这次自动滚动又拉回去
                    pinIndexState.intValue = listState.firstVisibleItemIndex
                    pinOffsetState.intValue = listState.firstVisibleItemScrollOffset
                }
            }
        }
    }

    Box(
        // 整块 56×56 都是拖拽热区。原来 pointerInput 挂在中间 24dp 的图标上，
        // 手指压在手柄边缘（图标之外）时事件就落到了整行的长按上，表现为"只有长按、拖不动"
        modifier = Modifier
            .size(56.dp)
            // key 只用 mediaId：拖拽中列表会不断重排，key 里不能带会变的值，
            // 否则手势检测中途重启、拖拽被取消，看起来就是一抽一抽的
            .pointerInput(mediaId) {
                detectDragGestures(
                    onDragStart = {
                        val start = orderedIdsState.value.indexOf(mediaId)
                        if (start < 0) return@detectDragGestures
                        val info = listState.layoutInfo.visibleItemsInfo
                            .firstOrNull { it.key == mediaId }
                        dragHeightState.intValue = info?.size ?: 0
                        if (dragHeightState.intValue <= 0) return@detectDragGestures
                        dragStartState.intValue = start
                        dragOffsetState.floatValue = 0f
                        draggingIdState.value = mediaId
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        if (draggingIdState.value != mediaId) return@detectDragGestures
                        dragOffsetState.floatValue += dragAmount.y
                        val itemHeight = dragHeightState.intValue
                        if (itemHeight > 0) {
                            val ids = orderedIdsState.value
                            val current = ids.indexOf(mediaId)
                            if (current >= 0) {
                                val target = (
                                    dragStartState.intValue +
                                        (dragOffsetState.floatValue / itemHeight).roundToInt()
                                    ).coerceIn(0, ids.lastIndex)
                                if (target != current) {
                                    // 重排前先钉住视口，否则 LazyColumn 会把首可见行按 key 锚回去，
                                    // 首行被拖动时整个列表会闪跳一行（详见 CategoryDetailScreen 的 pinRevision）
                                    pinViewport()
                                    orderedIdsState.value = ids.toMutableList().apply {
                                        add(target, removeAt(current))
                                    }
                                }
                            }
                        }
                    },
                    onDragEnd = {
                        draggingIdState.value = null
                        dragOffsetState.floatValue = 0f
                        onCommit(orderedIdsState.value)
                    },
                    onDragCancel = {
                        draggingIdState.value = null
                        dragOffsetState.floatValue = 0f
                        onCommit(orderedIdsState.value)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.DragHandle,
            contentDescription = "按住拖拽排序",
            tint = TextSecondary,
            modifier = Modifier.size(24.dp),
        )
    }
}

/** 名次徽标：排序模式下替代封面，点击可输入指定名次 */
@Composable
private fun PositionBadge(position: Int, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .background(color = AppSurfaceHigh, shape = CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = position.toString(),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = NcmRed,
        )
    }
}

/** 指定名次对话框（1 基） */
@Composable
private fun PositionDialog(
    total: Int,
    initial: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var input by remember { mutableStateOf(initial.toString()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("指定名次") },
        text = {
            Column {
                Text(
                    text = "输入 1 - $total 之间的名次。若该名次已被占用，这首歌会挪到该位置，其余歌曲依次顺延。",
                    fontSize = 13.sp,
                    color = TextSecondary,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { value -> input = value.filter { it.isDigit() }.take(4) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val position = input.toIntOrNull()
                    if (position != null) {
                        onConfirm(position.coerceIn(1, total.coerceAtLeast(1)))
                    } else {
                        onDismiss()
                    }
                },
            ) {
                Text("确定", color = NcmRed, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = TextSecondary)
            }
        },
    )
}

