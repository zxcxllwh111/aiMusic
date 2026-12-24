package com.aimusic.player.ui.liked

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aimusic.player.data.repository.LikedRepository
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
import com.aimusic.player.ui.theme.DividerColor
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextTertiary
import kotlinx.coroutines.launch

/**
 * 「我喜欢的音乐」：以前只有「分类」，喜欢没有一等概念。
 *
 * 红心的入口有两处——播放页顶栏，以及「全部」列表长按多选后的菜单；
 * 本页行尾的红心负责取消喜欢。
 */
@Composable
fun LikedScreen(
    playbackViewModel: PlaybackViewModel,
    onOpenPlayer: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val repository = remember(context) { LikedRepository.get(context) }
    val rawSongs by remember(repository) { repository.liked }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val titleOverrides = rememberTitleOverrides()
    val metaOverrides = rememberMetadataOverrides()
    val songs = remember(rawSongs, titleOverrides, metaOverrides) {
        rawSongs.map { it.withDisplayTitle(titleOverrides).withDisplayMeta(metaOverrides) }
    }
    val nowPlaying = rememberNowPlaying(playbackViewModel)
    val scope = rememberCoroutineScope()

    Scaffold(
        containerColor = AppBackground,
        topBar = {
            BrandTopBar(
                title = "我喜欢的音乐",
                onBack = onBack,
                actions = {
                    TextButton(
                        enabled = songs.isNotEmpty(),
                        onClick = {
                            playbackViewModel.playQueue(songs, 0)
                            onOpenPlayer()
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = if (songs.isEmpty()) TextTertiary else TextPrimary,
                            modifier = Modifier.padding(end = 4.dp),
                        )
                        Text(
                            text = "播放全部",
                            color = if (songs.isEmpty()) TextTertiary else TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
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
                    icon = Icons.Default.Favorite,
                    title = "还没有喜欢的歌",
                    description = "播放页点红心，或在「全部」里长按歌曲加入",
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    // 迷你播放条常驻，末行让开它 + 导航栏
                    contentPadding = PaddingValues(bottom = LocalMiniPlayerHeight.current),
                ) {
                    item(key = "count") {
                        Text(
                            text = "共 ${songs.size} 首",
                            fontSize = 13.sp,
                            color = TextTertiary,
                            modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 4.dp),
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
                            trailing = {
                                IconButton(onClick = { scope.launch { repository.unlike(song.id) } }) {
                                    Icon(
                                        imageVector = Icons.Default.Favorite,
                                        contentDescription = "取消喜欢",
                                        tint = NcmRed,
                                    )
                                }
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
}
