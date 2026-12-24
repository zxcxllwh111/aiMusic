package com.aimusic.player.ui.category

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aimusic.player.data.local.Song
import com.aimusic.player.ui.components.CenteredHint
import com.aimusic.player.ui.components.SearchBar
import com.aimusic.player.ui.components.SongRow
import com.aimusic.player.ui.library.LibraryViewModel
import com.aimusic.player.ui.library.SortType
import com.aimusic.player.ui.library.sortSongs
import com.aimusic.player.ui.theme.AccentOnPrimary
import com.aimusic.player.ui.theme.AppSurfaceHigh
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary

/**
 * 从全部本地歌曲里多选加入当前分类
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSongsDialog(
    libraryViewModel: LibraryViewModel,
    onConfirm: (List<Song>) -> Unit,
    onDismiss: () -> Unit,
) {
    val state by libraryViewModel.state.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var sortType by remember { mutableStateOf(SortType.DATE_ADDED) }
    val selected = remember { mutableStateListOf<Long>() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val songs = remember(state.songs, state.titleOverrides, query, sortType) {
        val resolved = state.songs.map { song ->
            state.titleOverrides[song.id]?.let { song.copy(title = it) } ?: song
        }
        val filtered = if (query.isBlank()) {
            resolved
        } else {
            resolved.filter {
                it.title.contains(query, ignoreCase = true) ||
                    it.artist.contains(query, ignoreCase = true) ||
                    it.album.contains(query, ignoreCase = true)
            }
        }
        sortSongs(filtered, sortType)
    }
    // 按弹窗里的显示顺序返回（默认创建时间倒序）：这批歌会被整批插到分类最前面，
    // 顺序跟用户眼前看到的一致，而不是曲库扫描顺序（按标题排）
    val selectedSongs = remember(songs, state.songs, selected.toList()) {
        val rank = songs.withIndex().associate { (index, song) -> song.id to index }
        state.songs.filter { it.id in selected }.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AppSurfaceHigh,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "添加歌曲",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { onConfirm(selectedSongs) },
                    enabled = selected.isNotEmpty(),
                ) {
                    Text(
                        text = if (selected.isEmpty()) "确定" else "确定(${selected.size})",
                        color = if (selected.isEmpty()) TextPrimary.copy(alpha = 0.3f) else NcmRed,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            SearchBar(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索歌曲、歌手、专辑",
                containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 2.dp),
            ) {
                SortType.entries.forEach { type ->
                    FilterChip(
                        selected = sortType == type,
                        onClick = { sortType = type },
                        label = { Text(type.label) },
                        modifier = Modifier.padding(end = 8.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = NcmRed,
                            selectedLabelColor = AccentOnPrimary,
                        ),
                    )
                }
            }

            if (state.isLoading) {
                CenteredHint(text = "扫描中…", modifier = Modifier.height(240.dp))
            } else if (songs.isEmpty()) {
                CenteredHint(text = "没有可添加的歌曲", modifier = Modifier.height(240.dp))
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 440.dp)) {
                    items(songs, key = { it.id }) { song ->
                        val checked = song.id in selected
                        SongRow(
                            song = song,
                            selectionMode = true,
                            selected = checked,
                            onClick = {
                                if (checked) selected -= song.id else selected += song.id
                            },
                        )
                    }
                    item { androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(24.dp)) }
                }
            }
        }
    }
}
