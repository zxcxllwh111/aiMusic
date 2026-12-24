package com.aimusic.player.ui.history

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aimusic.player.data.repository.PlayHistoryRepository
import com.aimusic.player.playback.PlaybackViewModel
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.components.EmptyState
import com.aimusic.player.ui.components.SongRow
import com.aimusic.player.ui.components.rememberMetadataOverrides
import com.aimusic.player.ui.components.rememberNowPlaying
import com.aimusic.player.ui.components.rememberTitleOverrides
import com.aimusic.player.ui.components.withDisplayMeta
import com.aimusic.player.ui.components.withDisplayTitle
import com.aimusic.player.ui.player.LocalMiniPlayerHeight
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.AppBorder
import com.aimusic.player.ui.theme.AppSurface
import com.aimusic.player.ui.theme.DividerColor
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary
import kotlinx.coroutines.launch

/**
 * 最近播放：按最后播放时间倒序（每首歌只占一条），顶部一张「继续听」卡片。
 *
 * 顺带把「播放历史」这个以前完全缺失的入口补上——单机 App 最常见的诉求就是"刚才那首呢"。
 */
@Composable
fun RecentScreen(
    playbackViewModel: PlaybackViewModel,
    onOpenPlayer: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val repository = remember(context) { PlayHistoryRepository.get(context) }
    val rawSongs by remember(repository) { repository.recent }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val titleOverrides = rememberTitleOverrides()
    val metaOverrides = rememberMetadataOverrides()
    val songs = remember(rawSongs, titleOverrides, metaOverrides) {
        rawSongs.map { it.withDisplayTitle(titleOverrides).withDisplayMeta(metaOverrides) }
    }
    val nowPlaying = rememberNowPlaying(playbackViewModel)
    val scope = rememberCoroutineScope()
    var confirmClear by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = AppBackground,
        topBar = {
            BrandTopBar(
                title = "最近播放",
                onBack = onBack,
                actions = {
                    IconButton(
                        onClick = { confirmClear = true },
                        enabled = songs.isNotEmpty(),
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = "清空播放历史",
                            tint = if (songs.isEmpty()) TextTertiary else NcmRed,
                        )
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
            if (songs.isEmpty()) {
                EmptyState(
                    icon = Icons.Default.History,
                    title = "还没有播放记录",
                    description = "播放过的歌会留在这里，方便回头再听一遍",
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    // 迷你播放条常驻在最上面一层，末行要让开它 + 导航栏
                    contentPadding = PaddingValues(bottom = LocalMiniPlayerHeight.current),
                ) {
                    item(key = "resume") {
                        ResumeCard(
                            title = songs.first().title,
                            count = songs.size,
                            onResume = {
                                // 以整条历史当队列：接着上次往下听
                                playbackViewModel.playQueue(songs, 0)
                                onOpenPlayer()
                            },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                    itemsIndexed(songs, key = { _, song -> song.id }) { index, song ->
                        SongRow(
                            song = song,
                            nowPlaying = nowPlaying.isCurrent(song.id),
                            playing = nowPlaying.isPlaying(song.id),
                            onClick = {
                                playbackViewModel.playQueue(songs, index)
                                onOpenPlayer()
                            },
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 92.dp),
                            color = DividerColor,
                            thickness = 0.6.dp,
                        )
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空播放历史？") },
            text = { Text("只会清掉播放记录，不会删除任何歌曲文件。") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { repository.clear() }
                    confirmClear = false
                }) { Text("清空", color = NcmRed, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            },
        )
    }
}

/** 「继续听」卡片：接着最近一首继续放 */
@Composable
private fun ResumeCard(
    title: String,
    count: Int,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, AppBorder, shape)
            .background(AppSurface, shape)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "继续听",
                fontSize = 12.sp,
                color = TextTertiary,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "共 $count 首播放记录",
                fontSize = 12.sp,
                color = TextSecondary,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Button(onClick = onResume, shape = RoundedCornerShape(12.dp)) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("播放", fontSize = 13.sp)
        }
    }
}
