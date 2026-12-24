package com.aimusic.player.ui.mv

import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.aimusic.player.LocalSystemBarController
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextSecondary

/**
 * MV 播放页。
 *
 * 播放器用 ExoPlayer 直接播放网络 mp4，不走 MediaSession：MV 和音乐是两条独立的东西，
 * 塞进音乐队列会让「下一首」行为变得莫名其妙（视频播一半跳去下一首歌）。
 * 生命周期只跟这个页面绑定 —— 退出即释放，后台不留声。
 */
@OptIn(UnstableApi::class)
@Composable
fun MvPlayerScreen(
    mvId: Long,
    title: String,
    onBack: () -> Unit,
    viewModel: MvPlayerViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // MV 页永远是黑底：亮色主题进来时状态栏图标要改成浅色，退出时再换回去
    val systemBars = LocalSystemBarController.current
    DisposableEffect(systemBars) {
        systemBars?.pushLightIcons()
        onDispose { systemBars?.popLightIcons() }
    }

    val exoPlayer = remember {
        ExoPlayer.Builder(context)
            // 申请音频焦点（handleAudioFocus = true）：MV 一播，后台的音乐播放器会自己暂停，
            // 否则两个播放器会同时出声
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
            .build()
            .apply { playWhenReady = true }
    }
    DisposableEffect(exoPlayer) {
        onDispose { exoPlayer.release() }
    }

    LaunchedEffect(state.url) {
        val url = state.url ?: return@LaunchedEffect
        exoPlayer.setMediaItem(MediaItem.fromUri(url))
        exoPlayer.prepare()
        exoPlayer.play()
    }

    LaunchedEffect(mvId) { viewModel.open(mvId, title) }

    Scaffold(
        containerColor = Color.Black,
        topBar = {
            BrandTopBar(
                title = state.title.ifBlank { title.ifBlank { "MV" } },
                onBack = onBack,
                forceDark = true,
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            when {
                state.loading -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = NcmRed, strokeWidth = 2.dp)
                    Text(
                        text = "正在解析视频地址…",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }

                state.error != null -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 32.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        tint = TextSecondary,
                    )
                    Text(
                        text = state.error.orEmpty(),
                        color = TextSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    TextButton(onClick = viewModel::retry) {
                        Text("重试", color = NcmRed)
                    }
                }

                else -> Column(modifier = Modifier.fillMaxSize()) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                player = exoPlayer
                                useController = true
                                setShowNextButton(false)
                                setShowPreviousButton(false)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                    if (state.artist.isNotBlank() || state.resolution > 0) {
                        val meta = listOfNotNull(
                            state.artist.takeIf { it.isNotBlank() },
                            if (state.resolution > 0) "${state.resolution}P" else null,
                        ).joinToString(" · ")
                        Text(
                            text = meta,
                            color = TextSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }
            }
        }
    }
}
