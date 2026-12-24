package com.aimusic.player.ui.cover

import android.widget.Toast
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import com.aimusic.player.data.repository.CoverCandidate
import com.aimusic.player.data.repository.CoverRepository
import com.aimusic.player.data.repository.MetadataOverrideStore
import com.aimusic.player.data.repository.SourceIdStore
import com.aimusic.player.ui.components.AlbumArt
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.components.CenteredHint
import com.aimusic.player.ui.components.RemoteImage
import com.aimusic.player.ui.components.SearchBar
import com.aimusic.player.ui.components.notifyCoverChanged
import com.aimusic.player.ui.components.rememberTitleOverrides
import com.aimusic.player.ui.components.withDisplayTitle
import com.aimusic.player.ui.theme.AccentOnPrimary
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.DividerColor
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 匹配封面页：搜索候选封面列表 → 选择后下载并返回
 */
@Composable
fun CoverMatchScreen(
    songId: Long,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val coverRepository = remember { CoverRepository.get(context) }
    val sourceIdStore = remember { SourceIdStore.get(context) }
    val metaStore = remember { MetadataOverrideStore.get(context) }
    val titleOverrides = rememberTitleOverrides()
    val scope = rememberCoroutineScope()

    var song by remember { mutableStateOf<Song?>(null) }
    var keyword by remember { mutableStateOf("") }
    var source by remember { mutableStateOf(MusicSource.NETEASE) }
    var candidates by remember { mutableStateOf<List<CoverCandidate>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var applied by remember { mutableStateOf(false) }
    // 记住选中的音源侧 id：之后这首歌的歌词/封面直接用 id 取，不再按歌名联网搜一遍
    var rememberMatch by remember { mutableStateOf(true) }

    LaunchedEffect(songId, titleOverrides) {
        val loaded = withContext(Dispatchers.IO) {
            MediaStoreScanner.queryById(context, songId)
        }
        val displayed = loaded?.withDisplayTitle(titleOverrides)
        song = displayed
        if (displayed != null) {
            keyword = coverRepository.cleanTitle(displayed.title)
            source = coverRepository.defaultSource()
            searching = true
            candidates = coverRepository.searchCovers(displayed, keyword, source)
            searching = false
        }
    }

    /** 切换音源后重新搜索（顺手把这次的选择记下来，下次进候选层默认用它） */
    fun search(target: Song, useSource: MusicSource) {
        source = useSource
        searching = true
        scope.launch {
            coverRepository.rememberSource(useSource)
            candidates = coverRepository.searchCovers(target, keyword, useSource)
            searching = false
        }
    }

    Scaffold(
        containerColor = AppBackground,
        topBar = { BrandTopBar(title = "匹配封面", onBack = onBack) },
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

            // 当前歌曲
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
                        text = current.artist,
                        fontSize = 12.sp,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 音源切换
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
                        onClick = { if (!searching) search(current, item) },
                        label = { Text(item.label) },
                        modifier = Modifier.padding(end = 8.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = NcmRed,
                            selectedLabelColor = AccentOnPrimary,
                        ),
                    )
                }
            }

            // 锁定匹配结果
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Switch(
                    checked = rememberMatch,
                    onCheckedChange = { rememberMatch = it },
                    colors = SwitchDefaults.colors(checkedTrackColor = NcmRed),
                )
                Text(
                    text = "记住这个匹配结果",
                    fontSize = 13.sp,
                    color = TextPrimary,
                )
            }
            Text(
                text = "开启后这首歌以后直接用选中的音源 id 取歌词/封面，不再每次按歌名重新搜索（改名会自动失效）",
                fontSize = 11.sp,
                color = TextTertiary,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp),
            )

            // 搜索词（默认歌曲名，可改）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SearchBar(
                    value = keyword,
                    onValueChange = { keyword = it },
                    placeholder = "输入歌曲名 / 歌手搜索封面",
                    modifier = Modifier.weight(1f),
                    onSearch = { if (!searching) search(current, source) },
                )
                TextButton(
                    enabled = !searching && keyword.isNotBlank(),
                    onClick = { search(current, source) },
                ) { Text("搜索", color = NcmRed, fontWeight = FontWeight.SemiBold) }
            }

            Spacer(modifier = Modifier.height(8.dp))

            when {
                searching -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(color = NcmRed) }

                candidates.isEmpty() -> CenteredHint(
                    text = "没有找到封面",
                    sub = "换个关键词，或切换上方音源再试",
                )

                else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    // key 带上行号：音源偶尔返回重复 id，只用 id 会因 key 冲突崩溃
                    itemsIndexed(candidates, key = { index, candidate -> "${candidate.key}_$index" }) { _, candidate ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !applied) {
                                    applied = true
                                    scope.launch {
                                        val ok = coverRepository.downloadCover(current.id, candidate.picUrl)
                                        if (ok) {
                                            if (rememberMatch) {
                                                sourceIdStore.put(
                                                    candidate.source,
                                                    current.id,
                                                    candidate.id,
                                                )
                                            }
                                            // 顺带把歌手/专辑也补上：只换封面的话，专辑还会是文件夹名
                                            // （比如「元力音乐」这种），看起来像"信息没跟着变"。
                                            // 候选缺哪个字段就保留原来的覆盖值，不覆盖成空。
                                            val existing = metaStore.meta(current.id)
                                            metaStore.setMeta(
                                                current.id,
                                                candidate.artist.ifBlank { existing?.artist.orEmpty() },
                                                candidate.album.ifBlank { existing?.album.orEmpty() },
                                            )
                                            notifyCoverChanged(current.id)
                                            Toast.makeText(
                                                context,
                                                "已应用封面，并补上歌手/专辑",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                            onBack()
                                        } else {
                                            applied = false
                                            Toast.makeText(context, "封面下载失败", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RemoteImage(url = candidate.picUrl, size = 56.dp)
                            Spacer(modifier = Modifier.padding(horizontal = 6.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = candidate.name,
                                    fontSize = 15.sp,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = listOf(candidate.artist, candidate.album)
                                        .filter { it.isNotBlank() }
                                        .joinToString(" · "),
                                    fontSize = 12.sp,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 88.dp),
                            color = DividerColor,
                            thickness = 0.6.dp,
                        )
                    }
                }
            }
        }
    }
}
