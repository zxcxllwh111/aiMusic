package com.aimusic.player.ui.removed

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aimusic.player.data.remote.cloud.PanLink
import com.aimusic.player.data.remote.cloud.RemovedMusic
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.player.LocalMiniPlayerInset
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.AppSurface
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary

@Composable
fun RemovedMusicScreen(
    onBack: () -> Unit,
    viewModel: RemovedMusicViewModel = viewModel(factory = RemovedMusicViewModel.Factory),
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    var keyword by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().background(AppBackground)) {
        BrandTopBar(title = "下架音乐", onBack = onBack)
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("搜索歌曲名或歌手") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { viewModel.search(keyword) }),
                shape = RoundedCornerShape(14.dp),
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (state.searched) "搜索结果" else "最新分享",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { viewModel.search(keyword) }) { Text("搜索") }
            }
            Text(
                text = "资源来自网友分享，点击网盘按钮直接打开链接",
                fontSize = 12.sp,
                color = TextSecondary,
            )
        }
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                state.loading -> CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = NcmRed,
                )
                state.error != null -> Column(
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(state.error ?: "加载失败", color = TextSecondary)
                    TextButton(onClick = { viewModel.search(keyword) }) { Text("重试") }
                }
                state.results.isEmpty() -> Text(
                    text = "暂无相关资源，换个关键词试试",
                    modifier = Modifier.align(Alignment.Center),
                    color = TextSecondary,
                )
                else -> LazyColumn(
                    contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    // 没有 Scaffold，自己把迷你条与导航栏一并让出来
                    bottom = 24.dp + LocalMiniPlayerInset.current,
                ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.results, key = { "${it.id}-${it.name}-${it.artist}" }) { music ->
                        RemovedMusicCard(music) { link ->
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.url)))
                            } catch (_: ActivityNotFoundException) {
                                Toast.makeText(context, "没有可打开网盘链接的应用", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemovedMusicCard(music: RemovedMusic, onOpen: (PanLink) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().background(AppSurface, RoundedCornerShape(14.dp)).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Default.CloudDownload,
                contentDescription = null,
                tint = NcmRed,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = music.name.ifBlank { "未知歌曲" },
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOf(music.artist, music.quality, music.duration)
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    fontSize = 12.sp,
                    color = TextSecondary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        if (music.description.isNotBlank()) {
            Text(
                text = music.description,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = TextTertiary,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        FlowRow(
            modifier = Modifier.padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            music.panLinks.forEach { link ->
                Button(
                    onClick = { onOpen(link) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) { Text(link.name, fontSize = 12.sp) }
            }
            if (music.panLinks.isEmpty()) {
                Text("暂无可用分享链接", fontSize = 12.sp, color = TextSecondary)
            }
        }
    }
}
