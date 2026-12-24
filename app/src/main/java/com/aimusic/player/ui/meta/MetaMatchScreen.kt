package com.aimusic.player.ui.meta

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aimusic.player.data.local.MediaStoreScanner
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.repository.MetaCandidate
import com.aimusic.player.data.repository.MetadataMatchRepository
import com.aimusic.player.data.repository.MetadataOverrideStore
import com.aimusic.player.data.repository.SongMetaRepository
import com.aimusic.player.data.repository.TitleOverrideStore
import com.aimusic.player.ui.components.AlbumArt
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.components.CenteredHint
import com.aimusic.player.ui.components.formatDuration
import com.aimusic.player.ui.theme.AccentOnPrimary
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.DividerColor
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 修改/匹配歌曲信息：三个字段（歌曲名/歌手名/专辑名）都可留空，
 * 既可手动填写保存，也可搜索候选一键应用。
 */
@Composable
fun MetaMatchScreen(
    songId: Long,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val repository = remember { MetadataMatchRepository.get(context) }
    val songMetaRepository = remember { SongMetaRepository.get(context) }
    val metaStore = remember { MetadataOverrideStore.get(context) }
    val titleStore = remember { TitleOverrideStore.get(context) }
    val scope = rememberCoroutineScope()

    var song by remember { mutableStateOf<Song?>(null) }
    var titleField by remember { mutableStateOf("") }
    var artistField by remember { mutableStateOf("") }
    var albumField by remember { mutableStateOf("") }
    var source by remember { mutableStateOf(MusicSource.NETEASE) }
    var candidates by remember { mutableStateOf<List<MetaCandidate>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var applying by remember { mutableStateOf(false) }
    /** 刚填入输入框的那条候选（只做高亮与提示，没写入任何东西） */
    var pickedKey by remember { mutableStateOf<String?>(null) }
    var showDiscardConfirm by remember { mutableStateOf(false) }

    // 输入框内容和当前显示值不一样 = 有没保存的改动（进页时会自动填成显示值，所以初始不脏）
    val dirty = song?.let {
        titleField.trim() != it.title ||
            artistField.trim() != it.artist ||
            albumField.trim() != it.album
    } ?: false

    /** 退出前拦一下：有未保存的改动就问一句，别让人"出去之后不确定存没存" */
    fun leave() {
        if (dirty && !applying) showDiscardConfirm = true else onBack()
    }

    BackHandler(enabled = dirty && !applying) { showDiscardConfirm = true }

    /**
     * 进页只加载一次：歌曲 + 当前覆盖值 → 填输入框 + 自动搜一次候选。
     *
     * 覆盖值**直接读 store**，不走 `rememberTitleOverrides()` 那两个 Flow：
     * Flow 首次发射是异步的，进页第一帧它还可能是空的（于是输入框被填成原始文件名/空歌手），
     * 而如果把这个 effect 挂在 Flow 上让它重跑，保存时覆盖表一变又会把用户正在编辑的内容冲掉
     * ——这正是"改了专辑却没保存上"的根因。
     */
    LaunchedEffect(songId) {
        val loaded = withContext(Dispatchers.IO) { MediaStoreScanner.queryById(context, songId) }
            ?: return@LaunchedEffect
        val titleOverride = withContext(Dispatchers.IO) { titleStore.title(songId) }
        val metaOverride = withContext(Dispatchers.IO) { metaStore.meta(songId) }
        val displayed = loaded.copy(
            title = titleOverride ?: loaded.title,
            artist = metaOverride?.artist?.ifBlank { null } ?: loaded.artist,
            album = metaOverride?.album?.ifBlank { null } ?: loaded.album,
        )
        song = displayed
        titleField = displayed.title
        artistField = displayed.artist
        albumField = displayed.album
        source = repository.defaultSource()
        searching = true
        candidates = repository.search(
            title = displayed.title,
            artist = displayed.artist,
            album = displayed.album,
            durationMs = displayed.durationMs,
            source = source,
        )
        searching = false
    }

    /** 按当前输入重新搜索匹配 */
    fun runSearch(useSource: MusicSource) {
        if (searching || applying) return
        source = useSource
        searching = true
        scope.launch {
            candidates = repository.search(
                title = titleField,
                artist = artistField,
                album = albumField,
                durationMs = song?.durationMs ?: 0L,
                source = useSource,
            )
            searching = false
        }
    }

    /** 保存歌曲名/歌手名/专辑名（手填的或从候选填进来之后再改过的，都走这里） */
    fun save() {
        if (applying) return
        applying = true
        // 先把三样值取出来再进协程：写库期间覆盖表会变，直接读字段可能已经是被重置后的旧值
        val title = titleField.trim()
        val artist = artistField.trim()
        val album = albumField.trim()
        scope.launch {
            // 只有歌名真的变了才走 rename：它会作废音源 id 锁定和歌词缓存，
            // 只是补一下歌手/专辑时不该顺手清掉这些
            if (title != song?.title) songMetaRepository.rename(songId, title)
            metaStore.setMeta(songId, artist, album)
            Toast.makeText(context, "已保存", Toast.LENGTH_SHORT).show()
            onBack()
        }
    }

    /**
     * 点候选：**只把内容填进上面的输入框**，既不写库也不退出。
     *
     * 以前是"点一下立刻写库 + 返回"——用户来不及改（比如候选给的专辑名不想要），
     * 而且页面已经退出去了，会让人不确定到底存没存。
     * 候选某个字段为空时保留输入框里原来的内容，不会被清空。
     */
    fun pickCandidate(candidate: MetaCandidate) {
        if (applying) return
        if (candidate.name.isNotBlank()) titleField = candidate.name
        if (candidate.artist.isNotBlank()) artistField = candidate.artist
        if (candidate.album.isNotBlank()) albumField = candidate.album
        pickedKey = candidate.key
    }

    Scaffold(
        containerColor = AppBackground,
        topBar = { BrandTopBar(title = "修改信息", onBack = { leave() }) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            val current = song
            if (current == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = NcmRed)
                }
                return@Column
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlbumArt(song = current, size = 52.dp, shape = RoundedCornerShape(10.dp))
                Spacer(modifier = Modifier.padding(horizontal = 6.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = current.title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = listOf(current.artist, current.album)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                            .ifBlank { "未匹配到信息" },
                        fontSize = 12.sp,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                OutlinedTextField(
                    value = titleField,
                    onValueChange = { titleField = it },
                    label = { Text("歌曲名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = artistField,
                    onValueChange = { artistField = it },
                    label = { Text("歌手名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = albumField,
                    onValueChange = { albumField = it },
                    label = { Text("专辑名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    enabled = !searching && !applying && titleField.isNotBlank(),
                    onClick = { runSearch(source) },
                ) { Text("搜索匹配", color = TextSecondary) }
                TextButton(
                    // 搜索没回来也该能保存：输入框里的内容跟联网没关系
                    enabled = !applying,
                    onClick = { save() },
                ) { Text("保存修改", color = NcmRed, fontWeight = FontWeight.SemiBold) }
            }

            if (pickedKey != null) {
                Text(
                    text = "已把候选内容填进上方的输入框，改完点「保存修改」才会写入",
                    fontSize = 12.sp,
                    color = NcmRed,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MusicSource.MATCH_SOURCES.forEach { item ->
                    FilterChip(
                        selected = item == source,
                        onClick = { runSearch(item) },
                        label = { Text(item.label) },
                        modifier = Modifier.padding(end = 8.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = NcmRed,
                            selectedLabelColor = AccentOnPrimary,
                        ),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            when {
                searching -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(color = NcmRed) }

                candidates.isEmpty() -> CenteredHint(
                    text = "没有找到匹配",
                    sub = "改一改歌名或歌手，或切换上方音源再搜",
                )

                else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    // key 带上行号：音源偶尔返回重复 id，只用 id 会因 key 冲突崩溃
                    itemsIndexed(candidates, key = { index, candidate -> "${candidate.key}_$index" }) { _, candidate ->
                        val picked = pickedKey == candidate.key
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !applying) { pickCandidate(candidate) }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = candidate.name,
                                    fontSize = 15.sp,
                                    color = if (picked) NcmRed else TextPrimary,
                                    fontWeight = if (picked) FontWeight.Medium else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = listOf(
                                        candidate.artist,
                                        candidate.album,
                                        candidate.source.label,
                                    )
                                        .filter { it.isNotBlank() }
                                        .joinToString(" · "),
                                    fontSize = 12.sp,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                            if (picked) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "已填入输入框",
                                    tint = NcmRed,
                                    modifier = Modifier
                                        .padding(end = 6.dp)
                                        .size(18.dp),
                                )
                            }
                            if (candidate.durationMs > 0) {
                                Text(
                                    text = formatDuration(candidate.durationMs),
                                    fontSize = 12.sp,
                                    color = TextSecondary,
                                )
                            }
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 16.dp),
                            color = DividerColor,
                            thickness = 0.6.dp,
                        )
                    }
                }
            }
        }
    }

    if (showDiscardConfirm) {
        AlertDialog(
            onDismissRequest = { showDiscardConfirm = false },
            title = { Text("还没保存") },
            text = { Text("输入框里的内容改过了但没保存，现在离开就丢了。") },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardConfirm = false
                    onBack()
                }) { Text("放弃修改", color = NcmRed, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardConfirm = false }) { Text("继续编辑") }
            },
        )
    }
}
