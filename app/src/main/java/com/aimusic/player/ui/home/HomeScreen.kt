package com.aimusic.player.ui.home

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aimusic.player.playback.PlaybackViewModel
import com.aimusic.player.ui.category.CategoryListTab
import com.aimusic.player.ui.category.CategoryViewModel
import com.aimusic.player.ui.discover.DiscoverTab
import com.aimusic.player.ui.library.LibraryTab
import com.aimusic.player.ui.library.LibraryViewModel
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.BrandGradient
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import kotlin.math.abs
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 首页：顶部「分类 / 全部 / 发现」三个 Tab（默认分类），左右滑动或点击切换，
 * 底部常驻迷你播放条。在线能力（搜索/排行榜/歌单广场/MV）都收在「发现」里，
 * 标题栏只留设置，本地曲库那栏也不再塞在线搜索入口。
 *
 * [pagerState] 由外层（AppNavHost）持有：系统返回键要在「全部 / 发现」上先退回「分类」，
 * 这份状态必须能被返回逻辑摸到，所以不在本页内部 remember。
 */
@Composable
fun HomeScreen(
    pagerState: PagerState,
    playbackViewModel: PlaybackViewModel,
    libraryViewModel: LibraryViewModel,
    categoryViewModel: CategoryViewModel,
    onSettings: () -> Unit,
    onCategoryClick: (Long) -> Unit,
    onSongClick: () -> Unit,
    onOnlineSearch: (String) -> Unit,
    onOpenQueue: () -> Unit,
    onOpenRecent: () -> Unit,
    onOpenLiked: () -> Unit,
    onOpenRanking: () -> Unit,
    onOpenPlaza: () -> Unit,
    onOpenMv: () -> Unit,
    onOpenRemovedMusic: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // 点 Tab：相邻页滑过去（有过渡感），跨页直接切 —— 跨页动画会把中间那页也完整组合一遍，
    // 手上还要多滑一整屏，反而更像卡顿
    val onSelectTab: (Int) -> Unit = remember(scope, pagerState) {
        { index ->
            scope.launch {
                if (abs(index - pagerState.currentPage) <= 1) {
                    pagerState.animateScrollToPage(
                        page = index,
                        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                    )
                } else {
                    pagerState.scrollToPage(index)
                }
            }
        }
    }
    // 只订阅「当前是哪首歌」：直接 collect 整个播放状态会被进度回调带着整页重组
    val currentSongId by remember(playbackViewModel) {
        playbackViewModel.state.map { it.currentSong?.id }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)

    Scaffold(
        containerColor = AppBackground,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(BrandGradient)
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "爱音乐",
                        color = TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 8.dp),
                    )
                    IconButton(onClick = onSettings) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "设置",
                            tint = TextPrimary,
                        )
                    }
                }

                HomeTabRow(pagerState = pagerState, onSelect = onSelectTab)
            }
        },
    ) { innerPadding ->
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            // 三页全部常驻：从「发现」跳回「分类」时不用把清掉的整页重新组合一遍，
            // 切 Tab 才是真的没有构建成本。三页都很轻，留着不吃内存
            beyondViewportPageCount = 2,
            key = { it },
        ) { page ->
            when (page) {
                0 -> CategoryListTab(
                    viewModel = categoryViewModel,
                    currentSongId = currentSongId,
                    onCategoryClick = onCategoryClick,
                    onPlaySongs = { songs ->
                        playbackViewModel.playQueue(songs, 0)
                        onSongClick()
                    },
                    onOpenRecent = onOpenRecent,
                    onOpenLiked = onOpenLiked,
                )

                1 -> LibraryTab(
                    playbackViewModel = playbackViewModel,
                    libraryViewModel = libraryViewModel,
                    categoryViewModel = categoryViewModel,
                    onSongClick = onSongClick,
                )

                2 -> DiscoverTab(
                    onOpenOnlineSearch = { onOnlineSearch("") },
                    onOpenRanking = onOpenRanking,
                    onOpenPlaza = onOpenPlaza,
                    onOpenMv = onOpenMv,
                    onOpenRemovedMusic = onOpenRemovedMusic,
                )
            }
        }
    }
}

/** 首页 Tab 行：单独一个函数，切换时只有这一行重组，不会把整条标题栏拖下水 */
private val HOME_TABS = listOf("分类", "全部", "发现")

@Composable
private fun HomeTabRow(
    pagerState: PagerState,
    onSelect: (Int) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth()) {
        HOME_TABS.forEachIndexed { index, label ->
            val selected = pagerState.currentPage == index
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelect(index) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = label,
                    color = if (selected) TextPrimary else TextSecondary,
                    fontSize = 15.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                )
                Box(
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .width(22.dp)
                        .height(3.dp)
                        // graphicsLayer 必须写在 background 之前：修饰符按顺序向外包，
                        // 放在 background 后面只能盖住"子内容"，红条本身不受 alpha 影响
                        .graphicsLayer {
                            // 指示条跟着翻页位置连续淡入淡出：拖的过程中就跟着走，
                            // 而不是「过半页才跳一下」。读的都是 pagerState，
                            // graphicsLayer 里读会推迟到绘制阶段，不触发重组。
                            val page = if (pagerState.isScrollInProgress) {
                                pagerState.currentPage + pagerState.currentPageOffsetFraction
                            } else {
                                pagerState.currentPage.toFloat()
                            }
                            alpha = (1f - abs(page - index)).coerceIn(0f, 1f)
                        }
                        .clip(CircleShape)
                        .background(NcmRed),
                )
            }
        }
    }
}



