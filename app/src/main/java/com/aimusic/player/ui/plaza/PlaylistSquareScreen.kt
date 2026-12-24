package com.aimusic.player.ui.plaza

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.aimusic.player.data.remote.plaza.PlaylistSquare
import com.aimusic.player.data.repository.DownloadTask
import com.aimusic.player.playback.PlaybackViewModel
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.components.EmptyState
import com.aimusic.player.ui.components.RemoteImage
import com.aimusic.player.ui.components.RemoteSongRow
import com.aimusic.player.ui.components.formatCount
import com.aimusic.player.ui.player.LocalMiniPlayerHeight
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.AppBorder
import com.aimusic.player.ui.theme.AppSurface
import com.aimusic.player.ui.theme.AppSurfaceHigh
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary

/**
 * 歌单广场：顶部分组/分类/排序，下面是一列歌单卡片，**点卡片就地展开歌曲**（不跳新页面）。
 *
 * 展开用「同一个 LazyColumn 里插后续 item」的方式做，而不是在卡片里嵌一个列表：
 * 嵌套列表要么高度撑死、要么自己抢手势；插队进外层列表则天然懒加载，
 * 上千首的歌单也只 compose 可见的几行。
 */
@Composable
fun PlaylistSquareScreen(
    onBack: () -> Unit,
    playback: PlaybackViewModel,
    viewModel: PlaylistSquareViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    // Scaffold 已经把系统导航栏 inset 算进 padding，这里只要补「纯迷你条」那一段
    val miniHeight = LocalMiniPlayerHeight.current

    // 只订阅「当前是哪首」「是不是在响」，不拉 200ms 进度
    val currentSongId by remember(playback) {
        playback.state.map { it.currentSong?.id }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = playback.state.value.currentSong?.id)
    val previewPair by playback.preview.collectAsStateWithLifecycle(initialValue = null)
    // 试听着的那首：把播放器里的临时 id 反推回列表行
    val playingKey = previewPair
        ?.takeIf { it.first == currentSongId }
        ?.second
        ?.let { viewModel.downloadKeyOf(it) }

    LaunchedEffect(Unit) { viewModel.start() }

    LaunchedEffect(state.previewMessage) {
        val message = state.previewMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearPreviewMessage()
    }

    Scaffold(
        containerColor = AppBackground,
        topBar = { BrandTopBar(title = "歌单广场", onBack = onBack) },
        // 瞬时提示要站在迷你条上方，否则会被浮动卡遮挡
        snackbarHost = { SnackbarHost(snackbarHostState, modifier = Modifier.padding(bottom = miniHeight)) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when {
                state.loadingCategories -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = NcmRed)
                }

                state.categoryError != null -> EmptyState(
                    icon = Icons.Default.CloudOff,
                    title = "分类加载失败",
                    description = state.categoryError,
                    actionLabel = "重试",
                    onAction = viewModel::retry,
                )

                else -> {
                    if (state.groups.size > 1) {
                        GroupTabs(
                            groups = state.groups,
                            selectedIndex = state.groupIndex,
                            onSelect = viewModel::selectGroup,
                        )
                    }
                    if (state.sorts.size > 1) {
                        SortChips(
                            sorts = state.sorts,
                            selectedId = state.sortId,
                            onSelect = viewModel::selectSort,
                        )
                    }
                    CategoryTabs(
                        categories = state.categories,
                        selectedId = state.selectedCategoryId,
                        onSelect = viewModel::selectCategory,
                    )
                    HorizontalDivider(thickness = 0.6.dp, color = AppBorder)
                    Box(modifier = Modifier.weight(1f)) {
                        when {
                            state.loading -> Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(color = NcmRed)
                            }

                            state.error != null -> EmptyState(
                                icon = Icons.Default.CloudOff,
                                title = "歌单加载失败",
                                description = state.error,
                                actionLabel = "重试",
                                onAction = viewModel::retry,
                            )

                            state.isEmpty -> EmptyState(
                                icon = Icons.Default.LibraryMusic,
                                title = "这个分类下还没有歌单",
                                description = "换个分类或排序试试",
                            )

                            else -> PlaylistList(
                                state = state,
                                tasks = tasks,
                                viewModel = viewModel,
                                playback = playback,
                                playingKey = playingKey,
                                bottomInset = miniHeight,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistList(
    state: PlaylistSquareUiState,
    tasks: Map<String, DownloadTask>,
    viewModel: PlaylistSquareViewModel,
    playback: PlaybackViewModel,
    playingKey: String?,
    bottomInset: androidx.compose.ui.unit.Dp,
) {
    val listState = rememberLazyListState()
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        // 底部留出迷你播放器的高度（导航栏已由 Scaffold 的 padding 处理），最后几首不会被遮住
        contentPadding = PaddingValues(bottom = 12.dp + bottomInset),
    ) {
        state.playlists.forEach { playlist ->
            item(key = "pl_${playlist.dissId}") {
                PlaylistCard(
                    playlist = playlist,
                    expanded = state.expandedId == playlist.dissId,
                    onClick = { viewModel.toggleExpand(playlist) },
                )
            }
            if (state.expandedId == playlist.dissId) {
                when {
                    state.songsLoading -> item(key = "songs_loading_${playlist.dissId}") {
                        SongsHint(text = "正在加载歌单内容…", showSpinner = true)
                    }

                    state.songsError != null -> item(key = "songs_error_${playlist.dissId}") {
                        Column {
                            SongsHint(text = state.songsError, isError = true)
                            TextButton(
                                onClick = viewModel::retrySongs,
                                modifier = Modifier.padding(start = 8.dp),
                            ) {
                                Text("重新加载", color = NcmRed, fontSize = 13.sp)
                            }
                        }
                    }

                    state.songs.isEmpty() -> item(key = "songs_empty_${playlist.dissId}") {
                        SongsHint(text = "这个歌单里没有可播放的歌曲")
                    }

                    else -> {
                        itemsIndexed(
                            items = state.songs,
                            key = { _, song -> "s_${playlist.dissId}_${song.source.name}_${song.id}" },
                        ) { index, song ->
                            val key = viewModel.downloadKeyOf(song)
                            RemoteSongRow(
                                song = song,
                                task = tasks[key],
                                previewing = state.previewingKey == key,
                                onPreview = { viewModel.preview(song, playback) },
                                onDownload = { viewModel.download(song) },
                                onCancel = { viewModel.cancelDownload(song) },
                                onDismiss = { viewModel.dismissDownload(song) },
                                leading = { SongIndex(index + 1) },
                                nowPlaying = key == playingKey,
                                playing = key == playingKey,
                                onClick = { viewModel.preview(song, playback) },
                            )
                        }
                        if (state.songs.size < state.songsTotal) {
                            item(key = "songs_more_${playlist.dissId}") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TextButton(onClick = viewModel::loadMoreSongs) {
                                        Text(
                                            text = "展开更多（还有 ${state.songsTotal - state.songs.size} 首）",
                                            color = NcmRed,
                                            fontSize = 13.sp,
                                        )
                                    }
                                }
                            }
                        } else {
                            item(key = "songs_end_${playlist.dissId}") {
                                SongsHint(text = "共 ${state.songs.size} 首，已经到底了")
                            }
                        }
                    }
                }
            }
        }
        item(key = "list_footer") {
            when {
                state.loadingMore -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = NcmRed,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                }

                state.footerError != null -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    TextButton(onClick = viewModel::loadMore) {
                        Text("加载更多失败，点击重试", color = NcmRed, fontSize = 13.sp)
                    }
                }

                state.canLoadMore -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    TextButton(onClick = viewModel::loadMore) {
                        Text("加载更多歌单", color = TextSecondary, fontSize = 13.sp)
                    }
                }

                else -> Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

/** 歌单卡片：点整行展开/收起 */
@Composable
private fun PlaylistCard(
    playlist: PlaylistSquare.Playlist,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RemoteImage(
                url = playlist.coverUrl,
                size = 64.dp,
                shape = RoundedCornerShape(12.dp),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
            ) {
                Text(
                    text = playlist.name,
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(
                    formatCount(playlist.listenCount) + " 播放",
                    playlist.creator?.takeIf { it.isNotBlank() }?.let { "by $it" },
                ).joinToString(" · ")
                Text(
                    text = meta,
                    color = TextTertiary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
                val intro = playlist.intro?.trim()?.takeIf { it.isNotBlank() }
                if (intro != null && !expanded) {
                    Text(
                        text = intro,
                        color = TextTertiary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "收起" else "展开",
                tint = TextSecondary,
                modifier = Modifier.size(22.dp),
            )
        }
        if (expanded) {
            HorizontalDivider(
                thickness = 0.6.dp,
                color = AppBorder,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}

/** 歌曲序号：展开后的行比本地曲库更挤，序号用等宽小字避免两位/三位数跳动 */
@Composable
private fun SongIndex(index: Int) {
    Text(
        text = "%02d".format(index),
        color = TextTertiary,
        fontSize = 12.sp,
        modifier = Modifier
            .width(26.dp)
            .padding(start = 2.dp),
    )
}

@Composable
private fun SongsHint(
    text: String,
    showSpinner: Boolean = false,
    isError: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showSpinner) {
            CircularProgressIndicator(
                color = NcmRed,
                strokeWidth = 2.dp,
                modifier = Modifier.size(14.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            color = if (isError) NcmRed else TextTertiary,
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun GroupTabs(
    groups: List<PlaylistSquare.CategoryGroup>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(groups) { index, group ->
            val selected = index == selectedIndex
            Text(
                text = group.name,
                color = if (selected) TextPrimary else TextTertiary,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onSelect(index) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun CategoryTabs(
    categories: List<PlaylistSquare.Category>,
    selectedId: Int,
    onSelect: (Int) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(categories) { category ->
            val selected = category.id == selectedId
            Text(
                text = category.name,
                color = if (selected) NcmRed else TextSecondary,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (selected) AppSurfaceHigh else AppSurface)
                    .clickable { onSelect(category.id) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }
    }
}

@Composable
private fun SortChips(
    sorts: List<PlaylistSquare.Sort>,
    selectedId: Int,
    onSelect: (Int) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(sorts) { _, sort ->
            val selected = sort.id == selectedId
            Text(
                text = sort.name,
                color = if (selected) TextPrimary else TextTertiary,
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (selected) NcmRed.copy(alpha = 0.22f) else AppSurface)
                    .clickable { onSelect(sort.id) }
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }
    }
}
