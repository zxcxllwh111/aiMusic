package com.aimusic.player.ui.rank

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.aimusic.player.data.remote.SongCandidate
import com.aimusic.player.data.repository.DownloadState
import com.aimusic.player.data.repository.DownloadTask
import com.aimusic.player.playback.PlaybackViewModel
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.components.EmptyState
import com.aimusic.player.ui.components.RemoteImage
import com.aimusic.player.ui.components.RemoteSongRow
import com.aimusic.player.ui.components.formatDuration
import com.aimusic.player.ui.player.LocalMiniPlayerHeight
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.AppSurfaceHigh
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary

/**
 * 榜单详情：上面一张榜单信息卡，下面是排好序的歌。
 *
 * 每首歌两个动作——试听（走在线解析链路）和下载（走下载队列），
 * 和在线搜索页的交互保持一致，用户不用学两套。
 */
@Composable
fun RankDetailScreen(
    topId: Int,
    fallbackTitle: String,
    onBack: () -> Unit,
    playback: PlaybackViewModel,
    viewModel: RankDetailViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    // 列表已经吃过 Scaffold 的 innerPadding（含导航栏），这里只补迷你条那一段
    val miniHeight = LocalMiniPlayerHeight.current

    // 只订阅「当前是哪首」「是不是在响」：播放进度是 200ms 级的，不能拉进这一页的订阅
    val currentSongId by remember(playback) {
        playback.state.map { it.currentSong?.id }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = playback.state.value.currentSong?.id)
    val isPlaying by remember(playback) {
        playback.state.map { it.isPlaying }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = playback.state.value.isPlaying)
    // 试听会把候选曲目转成一首临时曲目交给播放器，这里把临时 id 反推回列表行
    val previewPair by playback.preview.collectAsStateWithLifecycle(initialValue = null)
    val playingKey = previewPair
        ?.takeIf { it.first == currentSongId }
        ?.second
        ?.let { viewModel.downloadKeyOf(it) }

    LaunchedEffect(topId) { viewModel.open(topId) }

    LaunchedEffect(state.previewMessage) {
        val message = state.previewMessage ?: return@LaunchedEffect
        snackbar.showSnackbar(message)
        viewModel.clearPreviewMessage()
    }

    Scaffold(
        containerColor = AppBackground,
        topBar = {
            BrandTopBar(
                title = state.header?.title ?: fallbackTitle.ifBlank { "榜单" },
                onBack = onBack,
            )
        },
        // 瞬时提示也要站在迷你条上方，不能被卡片遮住
        snackbarHost = { SnackbarHost(snackbar, modifier = Modifier.padding(bottom = miniHeight)) },
    ) { innerPadding ->
        when {
            state.loading -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = NcmRed)
            }

            state.error != null && state.songs.isEmpty() -> EmptyState(
                icon = Icons.Default.CloudOff,
                title = "榜单没加载出来",
                description = state.error,
                actionLabel = "重试",
                onAction = { viewModel.retry() },
                modifier = Modifier.padding(innerPadding),
            )

            state.songs.isEmpty() -> EmptyState(
                icon = Icons.Default.CloudOff,
                title = "这个榜暂时是空的",
                description = "榜单接口通了，但歌单里没有歌，换个榜试试",
                modifier = Modifier.padding(innerPadding),
            )

            else -> LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(bottom = 28.dp + miniHeight),
            ) {
                item(key = "header") {
                    ChartHeader(state = state)
                }
                itemsIndexed(
                    items = state.songs,
                    key = { _, song -> "${song.source.name}_${song.id}" },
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
                        leading = { RankBadge(index + 1) },
                        // 这时这行就是正在试听的那首：整行微高亮 + 歌名变红 + 波形
                        nowPlaying = key == playingKey,
                        playing = key == playingKey && isPlaying,
                        // 整行可点试听，比只能点右侧小按钮好按
                        onClick = { viewModel.preview(song, playback) },
                    )
                }
                if (state.hasMore) {
                    item(key = "more") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            TextButton(
                                onClick = { viewModel.loadMore() },
                                enabled = !state.loadingMore,
                            ) {
                                if (state.loadingMore) {
                                    CircularProgressIndicator(
                                        color = NcmRed,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp),
                                    )
                                } else {
                                    Text(
                                        text = if (state.remaining > 0) {
                                            "加载更多（还剩 ${state.remaining} 首）"
                                        } else {
                                            "加载更多"
                                        },
                                        color = TextSecondary,
                                        fontSize = 13.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChartHeader(state: RankDetailUiState) {
    val header = state.header
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RemoteImage(
            url = header?.coverUrl,
            size = 96.dp,
            shape = RoundedCornerShape(16.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 14.dp),
        ) {
            Text(
                text = header?.title ?: "榜单",
                color = TextPrimary,
                fontSize = 17.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(
                header?.updateTime?.takeIf { it.isNotBlank() }?.let { "更新 $it" },
                "共 ${state.total} 首",
            ).joinToString(" · ")
            Text(
                text = meta,
                color = TextTertiary,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
            header?.intro?.takeIf { it.isNotBlank() }?.let { intro ->
                // 接口原文带「1. 榜单定义：」这类前缀，洗一道再上屏
                val cleaned = cleanRankIntroLines(intro, header.title, maxLines = 3)
                if (cleaned.isNotEmpty()) {
                    Text(
                        text = cleaned.joinToString("\n"),
                        color = TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
    }
}


/** 排行名次：前三名放大并染主色，其余淡一档 —— 就是原来行内那段文字，抽出来给共用行用 */
@Composable
private fun RankBadge(rank: Int) {
    Text(
        text = rank.toString(),
        color = if (rank <= 3) NcmRed else TextTertiary,
        fontSize = if (rank <= 3) 16.sp else 14.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.width(26.dp),
    )
}
