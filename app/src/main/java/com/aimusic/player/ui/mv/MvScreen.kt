package com.aimusic.player.ui.mv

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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aimusic.player.data.remote.mv.NeteaseMv
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.components.EmptyState
import com.aimusic.player.ui.components.RemoteImage
import com.aimusic.player.ui.components.SearchBar
import com.aimusic.player.ui.components.formatCount
import com.aimusic.player.ui.components.formatDuration
import com.aimusic.player.ui.player.LocalMiniPlayerHeight
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.AppSurface
import com.aimusic.player.ui.theme.AppSurfaceHigh
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary

/**
 * MV：顶部搜索框 + 「推荐 / 全部」两栏，下面是两列视频卡片，点开进播放页。
 *
 * 卡片封面是 16:9（[RemoteImage] 的 aspectRatio 分支），时长压在右下角 —— 视频列表
 * 没有时长就没法预判要不要点，这一点和歌曲列表不同。
 */
@Composable
fun MvScreen(
    onBack: () -> Unit,
    onOpenMv: (id: Long, title: String) -> Unit,
    viewModel: MvViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { viewModel.start() }

    Scaffold(
        containerColor = AppBackground,
        topBar = { BrandTopBar(title = "MV", onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            SearchBar(
                value = state.keyword,
                onValueChange = viewModel::setKeyword,
                placeholder = "搜索 MV",
                onSearch = viewModel::submitSearch,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
            if (state.mode != MvMode.SEARCH) {
                ModeTabs(
                    selected = state.mode,
                    onSelect = viewModel::selectMode,
                )
            }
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
                        title = if (state.mode == MvMode.SEARCH) "MV 搜索失败" else "MV 加载失败",
                        description = state.error,
                        actionLabel = "重试",
                        onAction = viewModel::retry,
                    )

                    state.isEmpty -> EmptyState(
                        icon = Icons.Default.VideocamOff,
                        title = if (state.mode == MvMode.SEARCH) "没搜到这个 MV" else "暂时没有 MV",
                        description = if (state.mode == MvMode.SEARCH) "换个关键词试试" else null,
                    )

                    else -> LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp + LocalMiniPlayerHeight.current),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(state.items, key = { it.id }) { item ->
                            MvCard(
                                item = item,
                                onClick = { onOpenMv(item.id, item.name) },
                            )
                        }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            when {
                                state.loadingMore -> Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        color = NcmRed,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }

                                state.footerError != null -> Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TextButton(onClick = viewModel::loadMore) {
                                        Text("加载更多失败，点击重试", color = NcmRed, fontSize = 13.sp)
                                    }
                                }

                                state.canLoadMore -> Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TextButton(onClick = viewModel::loadMore) {
                                        Text("加载更多 MV", color = TextSecondary, fontSize = 13.sp)
                                    }
                                }

                                else -> Spacer(modifier = Modifier.height(4.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeTabs(
    selected: MvMode,
    onSelect: (MvMode) -> Unit,
) {
    val modes = listOf(MvMode.RECOMMENDED to "推荐", MvMode.ALL to "全部")
    Row(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        modes.forEach { (mode, label) ->
            val active = mode == selected
            Text(
                text = label,
                color = if (active) NcmRed else TextSecondary,
                fontSize = 13.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (active) AppSurfaceHigh else AppSurface)
                    .clickable { onSelect(mode) }
                    .padding(horizontal = 16.dp, vertical = 7.dp),
            )
        }
    }
}

@Composable
private fun MvCard(
    item: NeteaseMv.Item,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp)),
        ) {
            RemoteImage(
                url = item.coverUrl,
                size = 0.dp,
                aspectRatio = 16f / 9f,
                shape = RoundedCornerShape(12.dp),
            )
            // 半透明遮罩 + 播放图标：纯封面在深色背景上看着像缩略图，不像可播的视频
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (item.durationMs > 0) {
                Text(
                    text = formatDuration(item.durationMs),
                    color = Color.White,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        Text(
            text = item.name,
            color = TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        val meta = listOfNotNull(
            item.artist.takeIf { it.isNotBlank() },
            if (item.playCount > 0) formatCount(item.playCount) + " 播放" else null,
        ).joinToString(" · ")
        if (meta.isNotBlank()) {
            Text(
                text = meta,
                color = TextTertiary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}
