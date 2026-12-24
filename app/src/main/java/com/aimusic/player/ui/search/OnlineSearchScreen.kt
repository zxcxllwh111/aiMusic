package com.aimusic.player.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aimusic.player.data.remote.AlbumCandidate
import com.aimusic.player.data.remote.ArtistCandidate
import com.aimusic.player.data.remote.LyricSearchCandidate
import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.remote.PlaylistCandidate
import com.aimusic.player.data.remote.SearchDetailType
import com.aimusic.player.data.remote.SearchSourceFilter
import com.aimusic.player.data.remote.SearchTab
import com.aimusic.player.data.remote.SongCandidate
import com.aimusic.player.data.repository.DownloadTask
import com.aimusic.player.playback.PlaybackViewModel
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.components.EmptyState
import com.aimusic.player.ui.components.NowPlayingIndicator
import com.aimusic.player.ui.components.RemoteImage
import com.aimusic.player.ui.components.SearchBar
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
 * 在线搜索页：支持聚合搜索 / 历史记录 / 热搜 / 搜索联想 / 五分类（单曲·歌手·专辑·歌单·歌词）/ 播放全部 / 多选批量下载。
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun OnlineSearchScreen(
    initialQuery: String,
    onBack: () -> Unit,
    playbackViewModel: PlaybackViewModel,
    onOpenPlayer: () -> Unit,
    onOpenQueue: (() -> Unit)? = null,
    onOpenDownloads: (() -> Unit)? = null,
    onOpenDetail: ((SearchDetailType, MusicSource, String, String, String, String?) -> Unit)? = null,
    viewModel: OnlineSearchViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    val miniHeight = LocalMiniPlayerHeight.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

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

    fun hideKeyboard() {
        keyboard?.hide()
        focusManager.clearFocus()
    }

    fun runSearch() {
        viewModel.search()
        hideKeyboard()
    }

    fun submitKeyword(keyword: String) {
        viewModel.submitKeyword(keyword)
        hideKeyboard()
    }

    BackHandler(enabled = state.selectionMode) {
        viewModel.exitSelectionMode()
    }

    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank() && state.query.isBlank() && !state.searched) {
            viewModel.submitKeyword(initialQuery)
        }
    }

    LaunchedEffect(state.previewMessage) {
        val message = state.previewMessage ?: return@LaunchedEffect
        snackbar.showSnackbar(message)
        viewModel.clearPreviewMessage()
    }

    // 触底分页加载：按当前分类的已加载条数判断
    LaunchedEffect(state.hasMore, state.currentTabCount, state.tab) {
        val count = state.currentTabCount
        if (!state.hasMore || count == 0) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { lastVisible ->
                if (lastVisible >= count - 3) viewModel.loadMore()
            }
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
                val downloadableCount = when (state.tab) {
                    SearchTab.SONG -> state.visibleResults.count { !viewModel.isSearchOnly(it) }
                    SearchTab.LYRIC -> state.lyrics.count { !viewModel.isSearchOnly(it.song) }
                    else -> 0
                }
                val allSelected = downloadableCount > 0 && state.selectedKeys.size == downloadableCount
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
                    title = "在线搜索",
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
            Column(modifier = Modifier.fillMaxSize()) {
                // 第一层：搜索框
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SearchBar(
                        value = state.query,
                        onValueChange = viewModel::onQueryChange,
                        placeholder = "搜索歌曲 / 歌手 / 专辑 / 歌单 / 歌词",
                        modifier = Modifier.weight(1f),
                        onSearch = { runSearch() },
                    )
                    TextButton(
                        enabled = !state.loading && state.query.isNotBlank(),
                        onClick = { runSearch() },
                    ) {
                        Text("搜索", color = NcmRed, fontWeight = FontWeight.SemiBold)
                    }
                }

                // 第二层：音源筛选（含「全部」聚合模式）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .fadeRightEdge()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OnlineSearchViewModel.SOURCE_FILTERS.forEach { item ->
                        FilterChip(
                            selected = item == state.sourceFilter,
                            onClick = { viewModel.setSourceFilter(item) },
                            label = { Text(item.label) },
                            modifier = Modifier.padding(end = 8.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = NcmRed,
                                selectedLabelColor = AccentOnPrimary,
                            ),
                        )
                    }
                }

                // 根据当前状态分发主体内容：联想列表 / 历史+热搜落地页 / 搜索结果页
                when {
                    state.showSuggestions && state.suggestions.isNotEmpty() -> {
                        SuggestionList(
                            suggestions = state.suggestions,
                            bottomPadding = 16.dp + miniHeight,
                            onSelect = { submitKeyword(it) },
                        )
                    }

                    !state.searched && !state.loading -> {
                        SearchDiscoveryPanel(
                            history = state.history,
                            hotKeywords = state.hotKeywords,
                            bottomPadding = 24.dp + miniHeight,
                            onKeywordClick = { submitKeyword(it) },
                            onRemoveHistory = viewModel::removeHistory,
                            onClearHistory = viewModel::clearHistory,
                        )
                    }

                    else -> {
                        // 第三层：分类标签（单曲 / 歌手 / 专辑 / 歌单 / 歌词）
                        SearchCategoryBar(
                            selected = state.tab,
                            onSelect = viewModel::setTab,
                        )

                        // 第四层：单曲排序（仅单曲有结果时展示）
                        if (state.tab == SearchTab.SONG && state.results.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .fadeRightEdge()
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OnlineSearchSort.entries.forEach { item ->
                                    FilterChip(
                                        selected = item == state.sort,
                                        onClick = { viewModel.setSort(item) },
                                        label = { Text(item.label, fontSize = 12.sp) },
                                        modifier = Modifier.padding(end = 8.dp),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = NcmRed,
                                            selectedLabelColor = AccentOnPrimary,
                                        ),
                                    )
                                }
                            }
                            val noDate = state.sort == OnlineSearchSort.LATEST &&
                                state.results.all { it.publishedAtMs == null }
                            if (noDate) {
                                Text(
                                    text = "当前音源没有提供发行日期，顺序保持不变",
                                    fontSize = 11.sp,
                                    color = TextSecondary,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                                )
                            }
                        }

                        // 汽水提示
                        if (state.sourceFilter == SearchSourceFilter.QISHUI && state.tab == SearchTab.SONG) {
                            Text(
                                text = "汽水音乐仅支持搜索浏览：试听 / 下载请在「青听」App 内完成，下载后回到本地歌曲即可播放",
                                fontSize = 11.sp,
                                color = NcmRed,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                            )
                        }

                        // 播放全部 & 多选下载工具条（单曲 / 歌词分类有可播结果时展示）
                        val playableSongsCount = when (state.tab) {
                            SearchTab.SONG -> state.visibleResults.count { !viewModel.isSearchOnly(it) }
                            SearchTab.LYRIC -> state.lyrics.count { !viewModel.isSearchOnly(it.song) }
                            else -> 0
                        }
                        if (!state.loading && playableSongsCount > 0) {
                            SearchBatchToolbar(
                                playableCount = playableSongsCount,
                                selectionMode = state.selectionMode,
                                onPlayAll = { viewModel.playAll(playbackViewModel, 0) },
                                onEnterSelection = { viewModel.enterSelectionMode() },
                            )
                        }

                        val selectionBarReserve = if (state.selectionMode) 68.dp else 0.dp
                        SearchResultBody(
                            state = state,
                            tasks = tasks,
                            playingKey = playingKey,
                            isPlaying = isPlaying,
                            listState = listState,
                            bottomPadding = 16.dp + miniHeight + selectionBarReserve,
                            viewModel = viewModel,
                            playbackViewModel = playbackViewModel,
                            onRetry = { runSearch() },
                            onOpenDetail = onOpenDetail,
                        )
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
private fun SuggestionList(
    suggestions: List<String>,
    bottomPadding: Dp,
    onSelect: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = bottomPadding),
    ) {
        items(items = suggestions, key = { it }) { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(item) }
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = TextTertiary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = item,
                    color = TextPrimary,
                    fontSize = 14.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(start = 48.dp, end = 16.dp),
                color = DividerColor,
                thickness = 0.6.dp,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchDiscoveryPanel(
    history: List<String>,
    hotKeywords: List<String>,
    bottomPadding: Dp,
    onKeywordClick: (String) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding),
    ) {
        if (history.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "搜索历史",
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onClearHistory,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = null,
                        tint = TextTertiary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("清空", color = TextTertiary, fontSize = 12.sp)
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                history.forEach { keyword ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(AppSurface)
                            .border(0.8.dp, AppBorder, RoundedCornerShape(18.dp))
                            .clickable { onKeywordClick(keyword) }
                            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = keyword,
                            color = TextPrimary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .clickable { onRemoveHistory(keyword) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "删除历史",
                                tint = TextTertiary,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
        }

        if (hotKeywords.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.LocalFireDepartment,
                    contentDescription = null,
                    tint = NcmRed,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "热门搜索",
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                hotKeywords.forEachIndexed { index, keyword ->
                    val isTop = index < 3
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (isTop) NcmRedSoft else AppSurface)
                            .border(
                                width = 0.8.dp,
                                color = if (isTop) NcmRed.copy(alpha = 0.25f) else AppBorder,
                                shape = RoundedCornerShape(18.dp),
                            )
                            .clickable { onKeywordClick(keyword) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${index + 1}",
                            color = if (isTop) NcmRed else TextTertiary,
                            fontSize = 12.sp,
                            fontWeight = if (isTop) FontWeight.Bold else FontWeight.Medium,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = keyword,
                            color = TextPrimary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchCategoryBar(
    selected: SearchTab,
    onSelect: (SearchTab) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SearchTab.entries.forEach { tab ->
            val isSelected = tab == selected
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelect(tab) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = tab.label,
                    fontSize = 13.5.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) NcmRed else TextSecondary,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .width(20.dp)
                        .height(2.5.dp)
                        .clip(CircleShape)
                        .background(if (isSelected) NcmRed else Color.Transparent),
                )
            }
        }
    }
    HorizontalDivider(color = DividerColor, thickness = 0.6.dp)
}

@Composable
private fun SearchBatchToolbar(
    playableCount: Int,
    selectionMode: Boolean,
    onPlayAll: () -> Unit,
    onEnterSelection: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(NcmRedSoft)
                .clickable(onClick = onPlayAll)
                .padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                tint = NcmRed,
                modifier = Modifier.size(17.dp),
            )
            Spacer(modifier = Modifier.width(3.dp))
            Text(
                text = "播放全部 ($playableCount)",
                color = NcmRed,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        if (!selectionMode) {
            TextButton(
                onClick = onEnterSelection,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Checklist,
                    contentDescription = null,
                    tint = TextSecondary,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("多选下载", color = TextSecondary, fontSize = 12.5.sp)
            }
        }
    }
}

@Composable
private fun SearchResultBody(
    state: OnlineSearchUiState,
    tasks: Map<String, DownloadTask>,
    playingKey: String?,
    isPlaying: Boolean,
    listState: androidx.compose.foundation.lazy.LazyListState,
    bottomPadding: Dp,
    viewModel: OnlineSearchViewModel,
    playbackViewModel: PlaybackViewModel,
    onRetry: () -> Unit,
    onOpenDetail: ((SearchDetailType, MusicSource, String, String, String, String?) -> Unit)?,
) {
    val showSourceBadge = state.sourceFilter == SearchSourceFilter.ALL
    val emptyForCurrentTab = state.currentTabCount == 0

    when {
        state.loading -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) { CircularProgressIndicator(color = NcmRed) }

        emptyForCurrentTab && state.message != null -> EmptyState(
            icon = if (state.message.startsWith("搜索失败")) Icons.Default.CloudOff else Icons.Default.SearchOff,
            title = if (state.message.startsWith("搜索失败")) "搜索失败" else "没有搜到结果",
            description = state.message,
            actionLabel = "重试",
            onAction = onRetry,
        )

        emptyForCurrentTab -> EmptyState(
            icon = if (state.searched) Icons.Default.SearchOff else Icons.Default.TravelExplore,
            title = if (state.searched) "没有搜到结果" else "输入关键词后搜索",
            description = if (state.searched) "换个关键词或切换音源再试试" else "支持搜索单曲、歌手、专辑、歌单与歌词",
        )

        else -> LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottomPadding),
        ) {
            when (state.tab) {
                SearchTab.SONG -> {
                    val shown = state.visibleResults
                    itemsIndexed(
                        items = shown,
                        key = { index, candidate -> "${candidate.source.name}_${candidate.id}_$index" },
                    ) { _, candidate ->
                        val key = viewModel.keyOf(candidate)
                        val searchOnly = viewModel.isSearchOnly(candidate)
                        val nowPlaying = key == playingKey
                        ResultSongRow(
                            candidate = candidate,
                            task = tasks[key],
                            previewing = state.previewingKey == key,
                            searchOnly = searchOnly,
                            showSourceBadge = showSourceBadge,
                            nowPlaying = nowPlaying,
                            playing = nowPlaying && isPlaying,
                            selectionMode = state.selectionMode,
                            selected = key in state.selectedKeys,
                            lyricSnippet = null,
                            onClick = {
                                if (state.selectionMode) {
                                    viewModel.toggleSelect(candidate)
                                } else {
                                    viewModel.preview(candidate, playbackViewModel)
                                }
                            },
                            onLongClick = {
                                if (!state.selectionMode && !searchOnly) {
                                    viewModel.enterSelectionMode(key)
                                }
                            },
                            onDownload = { viewModel.download(candidate) },
                            onCancel = { viewModel.cancelDownload(candidate) },
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 80.dp),
                            color = DividerColor,
                            thickness = 0.6.dp,
                        )
                    }
                }

                SearchTab.ARTIST -> {
                    itemsIndexed(
                        items = state.artists,
                        key = { index, artist -> "${artist.uniqueKey}_$index" },
                    ) { _, artist ->
                        ArtistResultRow(
                            artist = artist,
                            showSourceBadge = showSourceBadge,
                            onClick = {
                                val subtitle = buildList {
                                    if (artist.songCount > 0) add("${artist.songCount} 首单曲")
                                    if (artist.albumCount > 0) add("${artist.albumCount} 张专辑")
                                }.joinToString(" · ")
                                onOpenDetail?.invoke(
                                    SearchDetailType.ARTIST,
                                    artist.source,
                                    artist.id,
                                    artist.name,
                                    subtitle,
                                    artist.coverUrl,
                                )
                            },
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 80.dp),
                            color = DividerColor,
                            thickness = 0.6.dp,
                        )
                    }
                }

                SearchTab.ALBUM -> {
                    itemsIndexed(
                        items = state.albums,
                        key = { index, album -> "${album.uniqueKey}_$index" },
                    ) { _, album ->
                        AlbumResultRow(
                            album = album,
                            showSourceBadge = showSourceBadge,
                            onClick = {
                                val subtitle = listOfNotNull(
                                    album.artist.takeIf { it.isNotBlank() },
                                    album.publishTime.takeIf { it.isNotBlank() },
                                ).joinToString(" · ")
                                onOpenDetail?.invoke(
                                    SearchDetailType.ALBUM,
                                    album.source,
                                    album.id,
                                    album.name,
                                    subtitle,
                                    album.coverUrl,
                                )
                            },
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 80.dp),
                            color = DividerColor,
                            thickness = 0.6.dp,
                        )
                    }
                }

                SearchTab.PLAYLIST -> {
                    itemsIndexed(
                        items = state.playlists,
                        key = { index, playlist -> "${playlist.uniqueKey}_$index" },
                    ) { _, playlist ->
                        PlaylistResultRow(
                            playlist = playlist,
                            showSourceBadge = showSourceBadge,
                            onClick = {
                                val subtitle = buildList {
                                    if (playlist.creator.isNotBlank()) add("by ${playlist.creator}")
                                    if (playlist.songCount > 0) add("${playlist.songCount} 首")
                                    if (playlist.playCount > 0) add(formatPlayCount(playlist.playCount))
                                }.joinToString(" · ")
                                onOpenDetail?.invoke(
                                    SearchDetailType.PLAYLIST,
                                    playlist.source,
                                    playlist.id,
                                    playlist.name,
                                    subtitle,
                                    playlist.coverUrl,
                                )
                            },
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 80.dp),
                            color = DividerColor,
                            thickness = 0.6.dp,
                        )
                    }
                }

                SearchTab.LYRIC -> {
                    itemsIndexed(
                        items = state.lyrics,
                        key = { index, item -> "${item.uniqueKey}_$index" },
                    ) { _, item ->
                        val candidate = item.song
                        val key = viewModel.keyOf(candidate)
                        val searchOnly = viewModel.isSearchOnly(candidate)
                        val nowPlaying = key == playingKey
                        ResultSongRow(
                            candidate = candidate,
                            task = tasks[key],
                            previewing = state.previewingKey == key,
                            searchOnly = searchOnly,
                            showSourceBadge = showSourceBadge,
                            nowPlaying = nowPlaying,
                            playing = nowPlaying && isPlaying,
                            selectionMode = state.selectionMode,
                            selected = key in state.selectedKeys,
                            lyricSnippet = item.matchedLines,
                            onClick = {
                                if (state.selectionMode) {
                                    viewModel.toggleSelect(candidate)
                                } else {
                                    viewModel.preview(candidate, playbackViewModel)
                                }
                            },
                            onLongClick = {
                                if (!state.selectionMode && !searchOnly) {
                                    viewModel.enterSelectionMode(key)
                                }
                            },
                            onDownload = { viewModel.download(candidate) },
                            onCancel = { viewModel.cancelDownload(candidate) },
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 80.dp),
                            color = DividerColor,
                            thickness = 0.6.dp,
                        )
                    }
                }
            }

            if (state.loadingMore) {
                item(key = "loading_more") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            color = NcmRed,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ResultSongRow(
    candidate: SongCandidate,
    task: DownloadTask?,
    previewing: Boolean,
    searchOnly: Boolean,
    showSourceBadge: Boolean,
    nowPlaying: Boolean,
    playing: Boolean,
    selectionMode: Boolean,
    selected: Boolean,
    lyricSnippet: List<String>?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (nowPlaying) NcmRed.copy(alpha = 0.08f) else Color.Transparent)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selectionMode && !searchOnly) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onClick() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = NcmRed,
                        checkmarkColor = AccentOnPrimary,
                    ),
                    modifier = Modifier.size(34.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            RemoteImage(url = candidate.coverUrl, size = 50.dp, shape = RoundedCornerShape(10.dp))
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = candidate.baseName,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (nowPlaying) NcmRed else TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    candidate.versionTag?.let { tag ->
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = tag,
                            fontSize = 11.sp,
                            color = NcmRed,
                            maxLines = 1,
                        )
                    }
                }
                Row(
                    modifier = Modifier.padding(top = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showSourceBadge) {
                        SourceBadge(candidate.source)
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        text = candidate.artist,
                        fontSize = 12.sp,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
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
                Spacer(modifier = Modifier.width(6.dp))
                if (playing) {
                    NowPlayingIndicator(
                        active = true,
                        color = NcmRed,
                        barWidth = 2.dp,
                        height = 14.dp,
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                }
                if (searchOnly) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = "在青听 App 下载",
                        tint = TextSecondary,
                        modifier = Modifier
                            .padding(horizontal = 10.dp)
                            .size(22.dp),
                    )
                } else {
                    CompactDownloadAction(
                        task = task,
                        onDownload = onDownload,
                        onCancel = onCancel,
                    )
                }
            }
        }
        if (!lyricSnippet.isNullOrEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 62.dp, top = 6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(AppSurfaceHigh)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                lyricSnippet.take(3).forEach { line ->
                    Text(
                        text = line,
                        color = TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ArtistResultRow(
    artist: ArtistCandidate,
    showSourceBadge: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RemoteImage(url = artist.coverUrl, size = 52.dp, shape = CircleShape)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = artist.name,
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.padding(top = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showSourceBadge) {
                    SourceBadge(artist.source)
                    Spacer(modifier = Modifier.width(6.dp))
                }
                val meta = buildList {
                    if (artist.songCount > 0) add("${artist.songCount} 首单曲")
                    if (artist.albumCount > 0) add("${artist.albumCount} 张专辑")
                }.joinToString(" · ").ifBlank { "查看热门歌曲与专辑" }
                Text(
                    text = meta,
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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
private fun AlbumResultRow(
    album: AlbumCandidate,
    showSourceBadge: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RemoteImage(url = album.coverUrl, size = 52.dp, shape = RoundedCornerShape(10.dp))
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
            Row(
                modifier = Modifier.padding(top = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showSourceBadge) {
                    SourceBadge(album.source)
                    Spacer(modifier = Modifier.width(6.dp))
                }
                val meta = buildList {
                    if (album.artist.isNotBlank()) add(album.artist)
                    if (album.publishTime.isNotBlank()) add(album.publishTime)
                    if (album.songCount > 0) add("${album.songCount} 首")
                }.joinToString(" · ")
                Text(
                    text = meta.ifBlank { "查看专辑曲目" },
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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
private fun PlaylistResultRow(
    playlist: PlaylistCandidate,
    showSourceBadge: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RemoteImage(url = playlist.coverUrl, size = 52.dp, shape = RoundedCornerShape(10.dp))
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.name,
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.padding(top = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showSourceBadge) {
                    SourceBadge(playlist.source)
                    Spacer(modifier = Modifier.width(6.dp))
                }
                val meta = buildList {
                    if (playlist.creator.isNotBlank()) add("by ${playlist.creator}")
                    if (playlist.songCount > 0) add("${playlist.songCount} 首")
                    if (playlist.playCount > 0) add(formatPlayCount(playlist.playCount))
                }.joinToString(" · ")
                Text(
                    text = meta.ifBlank { "查看歌单曲目" },
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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
private fun SourceBadge(source: MusicSource) {
    Text(
        text = source.label,
        fontSize = 10.sp,
        color = NcmRed,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(NcmRedSoft)
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

private fun formatPlayCount(count: Long): String = when {
    count >= 100_000_000L -> String.format("%.1f亿播放", count / 100_000_000.0)
    count >= 10_000L -> String.format("%.1f万播放", count / 10_000.0)
    else -> "${count}次播放"
}

/**
 * 横滑行的右边缘渐隐：告诉用户右边还有内容，比硬邦邦裁切好看。
 */
private fun Modifier.fadeRightEdge(width: Dp = 28.dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        if (size.width <= 0f) return@drawWithContent
        val edge = width.toPx().coerceAtMost(size.width)
        drawRect(
            brush = Brush.horizontalGradient(
                0f to Color.Black,
                ((size.width - edge) / size.width).coerceIn(0f, 1f) to Color.Black,
                1f to Color.Transparent,
            ),
            blendMode = BlendMode.DstIn,
        )
    }
