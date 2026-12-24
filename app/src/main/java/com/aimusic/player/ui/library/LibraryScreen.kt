package com.aimusic.player.ui.library

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.repository.CoverRepository
import com.aimusic.player.data.repository.LikedRepository
import com.aimusic.player.data.repository.SongMetaRepository
import com.aimusic.player.playback.PlaybackViewModel
import com.aimusic.player.ui.category.AddToCategoryDialog
import com.aimusic.player.ui.category.CategoryViewModel
import com.aimusic.player.ui.components.EmptyState
import com.aimusic.player.ui.components.SearchBar
import com.aimusic.player.ui.components.SongRow
import com.aimusic.player.ui.components.notifyCoverChanged
import com.aimusic.player.ui.components.rememberNowPlaying
import com.aimusic.player.ui.player.LocalMiniPlayerHeight
import com.aimusic.player.ui.theme.AccentOnPrimary
import com.aimusic.player.ui.theme.AppBorder
import com.aimusic.player.ui.theme.AppSurface
import com.aimusic.player.ui.theme.AppSurfaceHigh
import com.aimusic.player.ui.theme.DividerColor
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import kotlinx.coroutines.launch

/**
 * 「全部」Tab：搜索、排序、多选加入分类，点击播放
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryTab(
    playbackViewModel: PlaybackViewModel,
    libraryViewModel: LibraryViewModel,
    categoryViewModel: CategoryViewModel,
    onSongClick: () -> Unit,
) {
    val state by libraryViewModel.state.collectAsStateWithLifecycle()
    val songs by libraryViewModel.visibleSongs.collectAsStateWithLifecycle()
    // 只订阅「当前是哪首歌 + 是否在出声」：直接 collect 整个播放状态会被 positionMs 带着整列表重组
    val nowPlaying = rememberNowPlaying(playbackViewModel)

    val context = LocalContext.current
    val coverRepository = remember { CoverRepository.get(context) }
    val songMetaRepository = remember { SongMetaRepository.get(context) }
    val likedRepository = remember(context) { LikedRepository.get(context) }
    val scope = rememberCoroutineScope()
    val likedIds by remember(likedRepository) { likedRepository.likedIds }
        .collectAsStateWithLifecycle(initialValue = emptySet())

    var selectionMode by remember { mutableStateOf(false) }
    val selectedIds = remember { mutableStateListOf<Long>() }
    var showAddToCategory by remember { mutableStateOf(false) }
    var showSortSheet by remember { mutableStateOf(false) }
    var matchingCovers by remember { mutableStateOf(false) }
    var renamingSong by remember { mutableStateOf<Song?>(null) }

    val startBatchMatch: () -> Unit = {
        if (!matchingCovers && selectedIds.isNotEmpty()) {
            matchingCovers = true
            val targets = libraryViewModel.state.value.songs.filter { it.id in selectedIds }
            scope.launch {
                var ok = 0
                targets.forEach { song ->
                    if (coverRepository.matchCover(song)) {
                        ok++
                        notifyCoverChanged(song.id)
                    }
                }
                matchingCovers = false
                selectionMode = false
                selectedIds.clear()
                Toast.makeText(
                    context,
                    "已匹配 $ok/${targets.size} 首封面",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (selectionMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "已选 ${selectedIds.size} 首",
                    color = NcmRed,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    selectionMode = false
                    selectedIds.clear()
                }) { Text("取消", color = NcmRed) }

                var moreExpanded by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { moreExpanded = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "更多",
                            tint = NcmRed,
                        )
                    }
                    DropdownMenu(
                        expanded = moreExpanded,
                        onDismissRequest = { moreExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("重命名") },
                            enabled = selectedIds.size == 1,
                            onClick = {
                                moreExpanded = false
                                renamingSong = libraryViewModel.state.value.songs
                                    .firstOrNull { it.id == selectedIds.first() }
                                    ?.let { song ->
                                        song.copy(
                                            title = libraryViewModel.state.value
                                                .titleOverrides[song.id] ?: song.title,
                                        )
                                    }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("匹配封面") },
                            enabled = selectedIds.isNotEmpty() && !matchingCovers,
                            onClick = {
                                moreExpanded = false
                                startBatchMatch()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("加入分类") },
                            enabled = selectedIds.isNotEmpty(),
                            onClick = {
                                moreExpanded = false
                                showAddToCategory = true
                            },
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (selectedIds.isNotEmpty() && selectedIds.all { it in likedIds }) {
                                        "取消喜欢"
                                    } else {
                                        "加入我喜欢的音乐"
                                    },
                                )
                            },
                            enabled = selectedIds.isNotEmpty(),
                            onClick = {
                                moreExpanded = false
                                val targets = libraryViewModel.state.value.songs
                                    .filter { it.id in selectedIds }
                                val unlike = targets.isNotEmpty() && targets.all { it.id in likedIds }
                                scope.launch {
                                    targets.forEach { song ->
                                        if (unlike) likedRepository.unlike(song.id)
                                        else likedRepository.like(song)
                                    }
                                    Toast.makeText(
                                        context,
                                        if (unlike) "已取消喜欢" else "已加入我喜欢的音乐",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                                selectionMode = false
                                selectedIds.clear()
                            },
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SearchBar(
                value = state.query,
                onValueChange = libraryViewModel::onQueryChange,
                placeholder = "搜索歌曲、歌手、专辑",
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Surface(
                shape = CircleShape,
                color = AppSurfaceHigh,
                modifier = Modifier.width(46.dp).height(46.dp).border(1.dp, AppBorder, CircleShape),
            ) {
                IconButton(onClick = { showSortSheet = true }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Sort,
                        contentDescription = "排序",
                        tint = TextPrimary,
                    )
                }
            }
        }

        when {
            state.isLoading -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator(color = NcmRed) }

            songs.isEmpty() -> EmptyState(
                icon = if (state.query.isBlank()) Icons.Default.LibraryMusic else Icons.Default.SearchOff,
                title = if (state.query.isBlank()) "暂未扫描到本地音乐" else "没有匹配的歌曲",
                description = if (state.query.isBlank()) {
                    "确认已授予音频读取权限，或到设置里调整要扫描的目录"
                } else {
                    "换个关键词，或清空搜索框看全部"
                },
                actionLabel = if (state.query.isBlank()) "重新扫描" else null,
                onAction = if (state.query.isBlank()) {
                    { libraryViewModel.load() }
                } else {
                    null
                },
            )

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                // 迷你播放条常驻在公共层，末行让开它 + 导航栏
                contentPadding = PaddingValues(bottom = LocalMiniPlayerHeight.current),
            ) {
                itemsIndexed(songs, key = { _, song -> song.id }) { index, song ->
                    val checked = song.id in selectedIds
                    SongRow(
                        song = song,
                        selectionMode = selectionMode,
                        selected = checked,
                        nowPlaying = nowPlaying.isCurrent(song.id),
                        playing = nowPlaying.isPlaying(song.id),
                        liked = song.id in likedIds,
                        onToggleLiked = {
                            scope.launch { likedRepository.toggle(song) }
                        },
                        onClick = {
                            if (selectionMode) {
                                if (checked) selectedIds -= song.id else selectedIds += song.id
                            } else {
                                playbackViewModel.playQueue(songs, index)
                                onSongClick()
                            }
                        },
                        onLongClick = {
                            selectionMode = true
                            if (!checked) selectedIds += song.id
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

    if (showSortSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSortSheet = false },
            sheetState = rememberModalBottomSheetState(),
            containerColor = AppSurfaceHigh,
        ) {
            Text(
                text = "排序方式",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary,
                modifier = Modifier.padding(start = 20.dp, bottom = 8.dp),
            )
            SortType.entries.forEach { type ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            libraryViewModel.onSortChange(type)
                            showSortSheet = false
                        }
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "按${type.label}",
                        fontSize = 15.sp,
                        color = if (state.sortType == type) NcmRed else TextPrimary,
                    )
                    if (state.sortType == type) {
                        Icon(Icons.Default.Check, contentDescription = null, tint = NcmRed)
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showAddToCategory) {
        AddToCategoryDialog(
            viewModel = categoryViewModel,
            onConfirm = { categoryIds ->
                val songsById = libraryViewModel.state.value.songs.associateBy { it.id }
                val targets = selectedIds.mapNotNull { songsById[it] }
                categoryViewModel.addSongsToCategories(categoryIds, targets)
                showAddToCategory = false
                selectionMode = false
                selectedIds.clear()
            },
            onDismiss = { showAddToCategory = false },
        )
    }

    renamingSong?.let { song ->
        RenameSheet(
            initial = song.title,
            onConfirm = { newTitle ->
                scope.launch { songMetaRepository.rename(song.id, newTitle) }
                renamingSong = null
                selectionMode = false
                selectedIds.clear()
            },
            onDismiss = { renamingSong = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RenameSheet(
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
                text = "重命名",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary,
            )
            Text(
                text = "只修改 app 内显示与联网搜索用的名字，不改动源文件；留空恢复为原文件名",
                fontSize = 12.sp,
                color = TextSecondary,
                modifier = Modifier.padding(top = 6.dp),
            )
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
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
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NcmRed,
                        contentColor = AccentOnPrimary,
                    ),
                ) {
                    Text(text = "保存", fontSize = 15.sp)
                }
            }
        }
    }
}
