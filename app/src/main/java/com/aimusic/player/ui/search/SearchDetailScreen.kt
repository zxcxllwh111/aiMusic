package com.aimusic.player.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aimusic.player.data.remote.AlbumCandidate
import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.remote.SearchDetailType
import com.aimusic.player.data.remote.SongCandidate
import com.aimusic.player.data.repository.DownloadState
import com.aimusic.player.data.repository.DownloadTask
import com.aimusic.player.playback.PlaybackViewModel
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.components.EmptyState
import com.aimusic.player.ui.components.NowPlayingIndicator
import com.aimusic.player.ui.components.RemoteImage
import com.aimusic.player.ui.components.formatDuration
import com.aimusic.player.ui.player.LocalMiniPlayerHeight
import com.aimusic.player.ui.theme.AccentOnPrimary
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.AppBorder
import com.aimusic.player.ui.theme.AppSurface
import com.aimusic.player.ui.theme.AppSurfaceHigh
import com.aimusic.player.ui.theme.DividerColor
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.NcmRedSoft
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * 搜索结果详情页：统一承接「歌手 / 专辑 / 歌单」三类详情，支持播放全部与多选批量下载。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SearchDetailScreen(
    type: SearchDetailType,
    source: MusicSource,
    id: String,
    fallbackTitle: String,
    fallbackSubtitle: String,
    fallbackCover: String?,
    onBack: () -> Unit,
    playbackViewModel: PlaybackViewModel,
    onOpenAlbum: (AlbumCandidate) -> Unit,
    onOpenDownloads: (() -> Unit)? = null,
    viewModel: SearchDetailViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val miniHeight = LocalMiniPlayerHeight.current

    // 歌手页在有专辑列表时提供「热门歌曲 / 专辑」切换
    var artistSubTab by remember(type, source, id) { mutableIntStateOf(0) }

    val currentSongId by remember(playbackViewModel) {
        playbackViewModel.state.map { it.currentSong?.id }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = playbackViewModel.state.value.currentSong?.id)
    val isPlaying by remember(playbackViewModel) {
        playbackViewModel.state.map { it.isPlaying }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = playbackViewModel.state.value.isPlaying)
    val previewPair by playbackViewModel.preview.collectAsStateWithLifecycle(initialValue = null)
    val playingKey = previewPair
        ?.takeIf { it.first == currentSongId }
        ?.second
        ?.let { viewModel.keyOf(it) }

    BackHandler(enabled = state.selectionMode) {
        viewModel.exitSelectionMode()
    }

    LaunchedEffect(type, source, id) {
        viewModel.open(
            type = type,
            source = source,
            id = id,
            fallbackTitle = fallbackTitle,
            fallbackSubtitle = fallbackSubtitle,
            fallbackCover = fallbackCover,
        )
    }

    LaunchedEffect(state.previewMessage) {
        val message = state.previewMessage ?: return@LaunchedEffect
        snackbar.showSnackbar(message)
        viewModel.clearPreviewMessage()
    }

    Scaffold(
        containerColor = AppBackground,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier.padding(bottom = miniHeight),
            )
        },
        topBar = {
            if (state.selectionMode) {
                val allSelected = state.songs.isNotEmpty() &&
                    state.selectedKeys.size == state.songs.size
                BrandTopBar(
                    title = "已选 ${state.selectedKeys.size} 首",
                    onBack = { viewModel.exitSelectionMode() },
                    actions = {
                        TextButton(onClick = { viewModel.toggleSelectAll() }) {
                            Text(
                                text = if (allSelected) "取消全选" else "全选",
                                color = NcmRed,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    },
                )
            } else {
                BrandTopBar(
                    title = "${type.label}详情",
                    onBack = onBack,
                    actions = {
                        if (onOpenDownloads != null) {
                            IconButton(onClick = onOpenDownloads) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = "下载管理",
                                    tint = TextPrimary,
                                )
                            }
                        }
                    },
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                state.loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(color = NcmRed) }

                state.error != null && state.songs.isEmpty() && state.albums.isEmpty() -> EmptyState(
                    icon = Icons.Default.CloudOff,
                    title = "加载失败",
                    description = state.error.orEmpty(),
                    actionLabel = "重试",
                    onAction = { viewModel.retry() },
                )

                else -> {
                    val showAlbumsTab = type == SearchDetailType.ARTIST && state.albums.isNotEmpty()
                    val viewingAlbums = showAlbumsTab && artistSubTab == 1
                    val selectionBarReserve = if (state.selectionMode) 68.dp else 0.dp

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp + miniHeight + selectionBarReserve),
                    ) {
                        item(key = "header") {
                            DetailHeader(
                                type = type,
                                source = source,
                                title = state.title,
                                subtitle = state.subtitle,
                                description = state.description,
                                coverUrl = state.coverUrl,
                                songCount = state.songs.size,
                            )
                        }

                        if (showAlbumsTab) {
                            item(key = "artist_tabs") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    FilterChip(
                                        selected = artistSubTab == 0,
                                        onClick = {
                                            artistSubTab = 0
                                        },
                                        label = { Text("热门歌曲 (${state.songs.size})") },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = NcmRed,
                                            selectedLabelColor = AccentOnPrimary,
                                        ),
                                    )
                                    FilterChip(
                                        selected = artistSubTab == 1,
                                        onClick = {
                                            if (state.selectionMode) viewModel.exitSelectionMode()
                                            artistSubTab = 1
                                        },
                                        label = { Text("专辑 (${state.albums.size})") },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = NcmRed,
                                            selectedLabelColor = AccentOnPrimary,
                                        ),
                                    )
                                }
                            }
                        }

                        if (!viewingAlbums && state.songs.isNotEmpty()) {
                            item(key = "action_bar") {
                                DetailSongActionBar(
                                    songCount = state.songs.size,
                                    selectionMode = state.selectionMode,
                                    onPlayAll = { viewModel.playAll(playbackViewModel, 0) },
                                    onEnterSelection = { viewModel.enterSelectionMode() },
                                )
                            }
                        }

                        if (viewingAlbums) {
                            items(
                                items = state.albums,
                                key = { it.uniqueKey },
                            ) { album ->
                                DetailAlbumRow(
                                    album = album,
                                    onClick = { onOpenAlbum(album) },
                                )
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 82.dp),
                                    color = DividerColor,
                                    thickness = 0.6.dp,
                                )
                            }
                        } else {
                            itemsIndexed(
                                items = state.songs,
                                key = { index, song -> "${song.source.name}_${song.id}_$index" },
                            ) { index, song ->
                                val key = viewModel.keyOf(song)
                                val selected = key in state.selectedKeys
                                val nowPlaying = key == playingKey
                                DetailSongRow(
                                    index = index + 1,
                                    song = song,
                                    task = tasks[key],
                                    previewing = state.previewingKey == key,
                                    nowPlaying = nowPlaying,
                                    playing = nowPlaying && isPlaying,
                                    selectionMode = state.selectionMode,
                                    selected = selected,
                                    onClick = {
                                        if (state.selectionMode) {
                                            viewModel.toggleSelect(song)
                                        } else {
                                            viewModel.playAll(playbackViewModel, index)
                                        }
                                    },
                                    onLongClick = {
                                        if (!state.selectionMode) {
                                            viewModel.enterSelectionMode()
                                            viewModel.toggleSelect(song)
                                        }
                                    },
                                    onDownload = { viewModel.download(song) },
                                    onCancel = { viewModel.cancelDownload(song) },
                                )
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = if (state.selectionMode) 110.dp else 94.dp),
                                    color = DividerColor,
                                    thickness = 0.6.dp,
                                )
                            }
                        }
                    }
                }
            }

            if (state.selectionMode) {
                BatchDownloadBar(
                    selectedCount = state.selectedKeys.size,
                    onCancel = { viewModel.exitSelectionMode() },
                    onDownloadSelected = { viewModel.batchDownloadSelected() },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = miniHeight),
                )
            }
        }
    }
}

@Composable
private fun DetailHeader(
    type: SearchDetailType,
    source: MusicSource,
    title: String,
    subtitle: String,
    description: String,
    coverUrl: String?,
    songCount: Int,
) {
    var expanded by remember(description) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RemoteImage(
                url = coverUrl,
                size = 92.dp,
                shape = if (type == SearchDetailType.ARTIST) CircleShape else RoundedCornerShape(14.dp),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 14.dp),
            ) {
                Text(
                    text = title.ifBlank { type.label },
                    color = TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = source.label,
                        fontSize = 11.sp,
                        color = NcmRed,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(NcmRedSoft)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                    if (songCount > 0) {
                        Text(
                            text = "共 $songCount 首",
                            fontSize = 12.sp,
                            color = TextTertiary,
                        )
                    }
                }
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        color = TextSecondary,
                        fontSize = 12.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 5.dp),
                    )
                }
            }
        }
        if (description.isNotBlank()) {
            Text(
                text = description,
                color = TextSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                maxLines = if (expanded) 12 else 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(top = 10.dp)
                    .clickable { expanded = !expanded },
            )
        }
    }
}

@Composable
private fun DetailSongActionBar(
    songCount: Int,
    selectionMode: Boolean,
    onPlayAll: () -> Unit,
    onEnterSelection: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(NcmRedSoft)
                .clickable(onClick = onPlayAll)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                tint = NcmRed,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "播放全部 ($songCount)",
                color = NcmRed,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        if (!selectionMode) {
            TextButton(onClick = onEnterSelection) {
                Icon(
                    imageVector = Icons.Default.Checklist,
                    contentDescription = null,
                    tint = TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "多选下载",
                    color = TextSecondary,
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DetailSongRow(
    index: Int,
    song: SongCandidate,
    task: DownloadTask?,
    previewing: Boolean,
    nowPlaying: Boolean,
    playing: Boolean,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (nowPlaying) NcmRed.copy(alpha = 0.08f) else Color.Transparent)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectionMode) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onClick() },
                colors = CheckboxDefaults.colors(
                    checkedColor = NcmRed,
                    checkmarkColor = AccentOnPrimary,
                ),
                modifier = Modifier.size(36.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
        } else {
            Text(
                text = "$index",
                color = if (nowPlaying) NcmRed else TextTertiary,
                fontSize = 13.sp,
                fontWeight = if (nowPlaying) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(28.dp),
            )
        }
        RemoteImage(
            url = song.coverUrl,
            size = 48.dp,
            shape = RoundedCornerShape(9.dp),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = song.baseName,
                    color = if (nowPlaying) NcmRed else TextPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = if (nowPlaying) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                song.versionTag?.let { tag ->
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = tag,
                        fontSize = 11.sp,
                        color = NcmRed,
                        maxLines = 1,
                    )
                }
            }
            val meta = listOfNotNull(
                song.artist.takeIf { it.isNotBlank() },
                if (song.durationMs > 0) formatDuration(song.durationMs) else null,
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (previewing) {
                Text(
                    text = "解析试听地址…",
                    fontSize = 11.sp,
                    color = NcmRed,
                    modifier = Modifier.padding(top = 3.dp),
                )
            } else if (task != null) {
                CompactDownloadStatus(task = task)
            }
        }
        if (!selectionMode) {
            if (playing) {
                Spacer(modifier = Modifier.width(6.dp))
                NowPlayingIndicator(
                    active = true,
                    color = NcmRed,
                    barWidth = 2.dp,
                    height = 14.dp,
                )
                Spacer(modifier = Modifier.width(4.dp))
            }
            CompactDownloadAction(
                task = task,
                onDownload = onDownload,
                onCancel = onCancel,
            )
        }
    }
}

@Composable
private fun DetailAlbumRow(
    album: AlbumCandidate,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RemoteImage(
            url = album.coverUrl,
            size = 54.dp,
            shape = RoundedCornerShape(10.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = album.name,
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(
                album.publishTime.takeIf { it.isNotBlank() },
                if (album.songCount > 0) "${album.songCount} 首" else null,
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = TextTertiary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun BatchDownloadBar(
    selectedCount: Int,
    onCancel: () -> Unit,
    onDownloadSelected: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .border(1.dp, AppBorder, RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        color = AppSurfaceHigh,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onCancel) {
                Text("取消", color = TextSecondary)
            }
            Spacer(modifier = Modifier.weight(1f))
            Button(
                onClick = onDownloadSelected,
                enabled = selectedCount > 0,
                colors = ButtonDefaults.buttonColors(
                    containerColor = NcmRed,
                    contentColor = AccentOnPrimary,
                ),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (selectedCount > 0) "下载选中 ($selectedCount)" else "请选择歌曲",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
internal fun CompactDownloadStatus(task: DownloadTask) {
    when (task.state) {
        DownloadState.RESOLVING -> Text(
            text = "解析直链…",
            fontSize = 11.sp,
            color = NcmRed,
            modifier = Modifier.padding(top = 3.dp),
        )

        DownloadState.DOWNLOADING -> Column(modifier = Modifier.padding(top = 3.dp)) {
            val percent = task.percent
            Text(
                text = if (percent >= 0) "下载中 $percent%" else "下载中…",
                fontSize = 11.sp,
                color = NcmRed,
            )
            if (percent >= 0) {
                LinearProgressIndicator(
                    progress = { percent / 100f },
                    color = NcmRed,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 3.dp)
                        .height(3.dp)
                        .clip(CircleShape),
                )
            }
        }

        DownloadState.DONE -> Text(
            text = task.message ?: "已下载到 Music/爱音乐",
            fontSize = 11.sp,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 3.dp),
        )

        DownloadState.FAILED -> Text(
            text = "失败：${task.message.orEmpty().take(60)}",
            fontSize = 11.sp,
            color = NcmRed,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}

@Composable
internal fun CompactDownloadAction(
    task: DownloadTask?,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
) {
    when (task?.state) {
        DownloadState.RESOLVING, DownloadState.DOWNLOADING -> IconButton(onClick = onCancel) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "取消下载",
                tint = TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }

        DownloadState.DONE -> Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = "已下载",
            tint = NcmRed,
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .size(22.dp),
        )

        DownloadState.FAILED -> IconButton(onClick = onDownload) {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = "重试下载",
                tint = NcmRed,
                modifier = Modifier.size(22.dp),
            )
        }

        null -> IconButton(onClick = onDownload) {
            Icon(
                imageVector = Icons.Default.Download,
                contentDescription = "下载",
                tint = TextPrimary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}
