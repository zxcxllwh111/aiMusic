package com.aimusic.player.ui.category

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.repository.LikedRepository
import com.aimusic.player.data.repository.PlayHistoryRepository
import com.aimusic.player.data.room.CategoryEntity
import com.aimusic.player.ui.components.CenteredHint
import com.aimusic.player.ui.components.NowPlayingIndicator
import com.aimusic.player.ui.components.RoundIcon
import com.aimusic.player.ui.components.rememberMetadataOverrides
import com.aimusic.player.ui.components.rememberTitleOverrides
import com.aimusic.player.ui.components.withDisplayMeta
import com.aimusic.player.ui.components.withDisplayTitle
import com.aimusic.player.ui.player.LocalMiniPlayerHeight
import com.aimusic.player.ui.theme.AccentOnPrimary
import com.aimusic.player.ui.theme.AppBorder
import com.aimusic.player.ui.theme.AppSurface
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary
import kotlinx.coroutines.launch

/**
 * 「分类」Tab：双列封面网格 + 新建 / 改名 / 删除，点击进入详情。
 *
 * 视觉参考网易云「歌单广场」的封面网格：**封面本身就是卡片**，
 * 不画底板、不画描边、不加阴影（深色底上阴影也看不见），靠封面之间的间距分区。
 * 每张分类封面按优先级取：分类内前 4 首的专辑封面 2×2 拼贴 → 单首封面 →
 * （空分类）按分类名生成的确定性渐变 + 音符纹理。
 *
 * 封面右下角的播放按钮直接播放整个分类（分类就是播放队列，不必先进详情）；
 * 左下角出现红色波形表示"当前播放的歌在这个分类里"。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryListTab(
    viewModel: CategoryViewModel,
    currentSongId: Long?,
    onCategoryClick: (Long) -> Unit,
    onPlaySongs: (List<Song>) -> Unit,
    onOpenRecent: () -> Unit = {},
    onOpenLiked: () -> Unit = {},
) {
    val categories by viewModel.categoriesWithCount.collectAsStateWithLifecycle()
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingCategory by remember { mutableStateOf<CategoryEntity?>(null) }
    var deletingCategory by remember { mutableStateOf<CategoryEntity?>(null) }

    val context = LocalContext.current
    val historyRepository = remember(context) { PlayHistoryRepository.get(context) }
    val recentCount by remember(historyRepository) { historyRepository.count }
        .collectAsStateWithLifecycle(initialValue = 0)
    val likedRepository = remember(context) { LikedRepository.get(context) }
    val likedSongs by remember(likedRepository) { likedRepository.liked }
        .collectAsStateWithLifecycle(initialValue = emptyList())

    val scope = rememberCoroutineScope()
    val titleOverrides = rememberTitleOverrides()
    val metaOverrides = rememberMetadataOverrides()

    // HomeScreen 的 Scaffold 已经把导航栏 inset 给了这层内容，这里只补迷你条那一段
    val miniHeight = LocalMiniPlayerHeight.current

    Box(modifier = Modifier.fillMaxSize()) {
        // 快捷入口和分区头都放进网格里当一个跨行 item：分类一多，它们跟着一起往上滑，
        // 不再把网格挤在固定高度的下半屏
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 12.dp,
                // 给右下角的 FAB 与迷你播放条留出空间，末行封面才不会被挡住
                bottom = 96.dp + miniHeight,
            ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "quick_entries", span = { GridItemSpan(maxLineSpan) }) {
                QuickEntries(
                    recentCount = recentCount,
                    likedCount = likedSongs.size,
                    onOpenRecent = onOpenRecent,
                    onOpenLiked = onOpenLiked,
                    horizontalPadding = 0.dp,
                )
            }

            if (categories.isEmpty()) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CenteredHint(
                            text = "还没有分类",
                            sub = "点右下角「+」新建，再到「全部」里长按歌曲加入",
                        )
                    }
                }
            } else {
                // 分区头：给网格一个起点，右侧顺带报一下总量
                item(key = "section_header", span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "我的分类",
                            color = TextTertiary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.5.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${categories.size} 个 · ${categories.sumOf { it.songCount }} 首",
                            color = TextTertiary,
                            fontSize = 12.sp,
                        )
                    }
                }

                items(categories, key = { it.category.id }) { item ->
                    CategoryCard(
                        item = item,
                        isPlaying = currentSongId != null && currentSongId in item.songIds,
                        onClick = { onCategoryClick(item.category.id) },
                        onPlay = {
                            scope.launch {
                                val queue = viewModel.categoryQueue(item.category.id)
                                    .map {
                                        it.withDisplayTitle(titleOverrides)
                                            .withDisplayMeta(metaOverrides)
                                    }
                                if (queue.isNotEmpty()) onPlaySongs(queue)
                            }
                        },
                        onRename = { editingCategory = item.category },
                        onDelete = { deletingCategory = item.category },
                    )
                }
            }
        }

        FloatingActionButton(
            onClick = { showCreateDialog = true },
            containerColor = NcmRed,
            contentColor = AccentOnPrimary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                // 迷你播放条是公共层常驻的，FAB 得让开它 + 系统导航栏
                .padding(end = 20.dp, bottom = 20.dp + miniHeight),
        ) {
            Icon(Icons.Default.Add, contentDescription = "新建分类")
        }
    }

    if (showCreateDialog) {
        NameInputSheet(
            title = "新建分类",
            initial = "",
            onConfirm = {
                viewModel.createCategory(it)
                showCreateDialog = false
            },
            onDismiss = { showCreateDialog = false },
        )
    }

    editingCategory?.let { category ->
        NameInputSheet(
            title = "重命名分类",
            initial = category.name,
            onConfirm = {
                viewModel.renameCategory(category.id, it)
                editingCategory = null
            },
            onDismiss = { editingCategory = null },
        )
    }

    deletingCategory?.let { category ->
        AlertDialog(
            onDismissRequest = { deletingCategory = null },
            title = { Text("删除分类") },
            text = { Text("确定删除「${category.name}」？分类内歌曲不会被删除。") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteCategory(category.id)
                    deletingCategory = null
                }) { Text("删除", color = NcmRed) }
            },
            dismissButton = {
                TextButton(onClick = { deletingCategory = null }) { Text("取消") }
            },
        )
    }
}

/** 分类 Tab 顶部的两个一等入口：最近播放 / 我喜欢的音乐 */
@Composable
private fun QuickEntries(
    recentCount: Int,
    likedCount: Int,
    onOpenRecent: () -> Unit,
    onOpenLiked: () -> Unit,
    horizontalPadding: androidx.compose.ui.unit.Dp = 16.dp,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = horizontalPadding, end = horizontalPadding, top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        QuickEntryCard(
            icon = Icons.Default.History,
            title = "最近播放",
            subtitle = if (recentCount > 0) "$recentCount 首" else "暂无记录",
            onClick = onOpenRecent,
            modifier = Modifier.weight(1f),
        )
        QuickEntryCard(
            icon = Icons.Default.Favorite,
            title = "我喜欢的音乐",
            subtitle = if (likedCount > 0) "$likedCount 首" else "还没有",
            onClick = onOpenLiked,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun QuickEntryCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = modifier
            .border(1.dp, AppBorder, shape)
            .background(AppSurface, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundIcon(icon = icon, size = 34)
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                color = TextTertiary,
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CategoryCard(
    item: CategoryWithCount,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onPlay: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    // 按下时轻微缩小：给"封面是可点的"一个即时反馈
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        label = "categoryCoverPress",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            // 读屏一次念完「分类名 + N 首」，而不是把封面上零散的图标文字逐个念一遍。
            // 里面的「播放整个分类」「⋮」自己也是独立的语义节点，不会被这里吞掉。
            .semantics(mergeDescendants = true) {
                contentDescription = if (item.songCount > 0) {
                    "${item.category.name}，${item.songCount} 首"
                } else {
                    "${item.category.name}，还没有歌曲"
                }
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(RoundedCornerShape(12.dp))
                .clickable(
                    interactionSource = interaction,
                    indication = LocalIndication.current,
                    onClick = onClick,
                ),
        ) {
            CategoryCover(
                name = item.category.name,
                id = item.category.id,
                songs = item.coverSongs,
                modifier = Modifier.fillMaxSize(),
            )

            // 浅色封面上白按钮/白图标会糊成一片：底部压一层渐变暗角再摆按钮
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.55f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.34f),
                        ),
                    ),
            )

            if (isPlaying) {
                NowPlayingBadge(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp),
                )
            }

            if (item.songCount > 0) {
                PlayCategoryButton(
                    onClick = onPlay,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp),
                )
            }

            // 改名/删除收进右上角菜单：封面才是主角，常驻两个按钮会把卡片变成工具栏
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.42f))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                        // 封面整体可点，这里必须自己消费手势，否则点菜单会连带进详情
                        .clickable { menuExpanded = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "分类操作",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("重命名") },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("删除") },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        },
                    )
                }
            }
        }

        Text(
            text = item.category.name,
            color = TextPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        Row(
            modifier = Modifier.padding(top = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (item.songCount > 0) {
                Icon(
                    imageVector = Icons.Default.Headphones,
                    contentDescription = null,
                    tint = TextTertiary,
                    modifier = Modifier.size(13.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(text = "${item.songCount} 首", color = TextTertiary, fontSize = 12.sp)
            } else {
                Text(text = "还没有歌曲", color = TextTertiary, fontSize = 12.sp)
            }
        }
    }
}

/** 封面右下角：点了直接播放整个分类 */
@Composable
private fun PlayCategoryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.94f))
            .border(1.dp, Color.Black.copy(alpha = 0.10f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.PlayArrow,
            contentDescription = "播放整个分类",
            tint = NcmRed,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 封面左下角：当前播放的歌在这个分类里（波形代替静态图标，一眼能看出在响） */
@Composable
private fun NowPlayingBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.42f))
            .padding(horizontal = 7.dp, vertical = 5.dp),
    ) {
        NowPlayingIndicator(
            active = true,
            color = NcmRed,
            barWidth = 2.dp,
            height = 12.dp,
            modifier = Modifier.semantics { contentDescription = "正在播放" },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NameInputSheet(
    title: String,
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AppSurface,
        contentColor = TextPrimary,
        dragHandle = { BottomSheetDefaults.DragHandle(color = TextPrimary.copy(alpha = 0.28f)) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
        ) {
            Text(
                text = title,
                color = TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(14.dp))
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                placeholder = {
                    Text(text = "给分类起个名字", color = TextTertiary, fontSize = 14.sp)
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = "取消", color = TextSecondary, fontSize = 15.sp)
                }
                Button(
                    onClick = { onConfirm(text) },
                    modifier = Modifier.weight(1f),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = NcmRed,
                        contentColor = AccentOnPrimary,
                    ),
                ) {
                    Text(text = "确定", fontSize = 15.sp)
                }
            }
        }
    }
}
