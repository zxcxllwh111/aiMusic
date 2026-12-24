package com.aimusic.player.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aimusic.player.data.remote.SongCandidate
import com.aimusic.player.data.repository.DownloadState
import com.aimusic.player.data.repository.DownloadTask
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary

/**
 * 在线歌曲行：封面 + 歌名/歌手 + 「试听」「下载」两个动作。
 *
 * 排行榜和歌单广场是同一套交互，所以抽成一份 —— 之前两处各写一遍时，
 * 取消下载的点击区域、失败重试的图标都是慢慢长歪的。
 *
 * [leading] 用来放序号或名次；下载状态机四态与下载页保持一致：
 * 未开始 → 下载 → 进行中（点击取消）→ 完成 / 失败（点击重试）。
 *
 * [onClick] 不为空时整行可点（试听），比只能点那个小播放键好按；
 * [nowPlaying] 这一行是正在试听的那首：整行微高亮 + 歌名变红 + 尾部换跳动的波形。
 */
@Composable
fun RemoteSongRow(
    song: SongCandidate,
    task: DownloadTask?,
    previewing: Boolean,
    onPreview: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    nowPlaying: Boolean = false,
    playing: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(if (nowPlaying) NcmRed.copy(alpha = 0.08f) else Color.Transparent)
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        RemoteImage(
            url = song.coverUrl,
            size = 52.dp,
            shape = RoundedCornerShape(10.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp),
        ) {
            Text(
                text = song.name,
                color = if (nowPlaying) NcmRed else TextPrimary,
                fontSize = 14.5.sp,
                fontWeight = if (nowPlaying) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(
                song.artist.takeIf { it.isNotBlank() },
                if (song.durationMs > 0) formatDuration(song.durationMs) else null,
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    color = TextTertiary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (task?.state == DownloadState.FAILED && !task.message.isNullOrBlank()) {
                Text(
                    text = task.message,
                    color = NcmRed,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (playing) {
            // 正在出声：尾部换成跳动的波形，比一个还能拄的播放键诚实
            Spacer(modifier = Modifier.width(6.dp))
            NowPlayingIndicator(
                active = true,
                color = NcmRed,
                barWidth = 2.dp,
                height = 14.dp,
            )
            Spacer(modifier = Modifier.width(6.dp))
        } else {
            IconButton(onClick = onPreview, enabled = !previewing) {
                if (previewing) {
                    CircularProgressIndicator(
                        color = NcmRed,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "试听",
                        tint = if (nowPlaying) NcmRed else TextSecondary,
                    )
                }
            }
        }
        Box(
            modifier = Modifier.size(40.dp),
            contentAlignment = Alignment.Center,
        ) {
            when (task?.state) {
                null -> IconButton(onClick = onDownload) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = "下载",
                        tint = TextSecondary,
                    )
                }

                DownloadState.RESOLVING, DownloadState.DOWNLOADING -> Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clickable(onClick = onCancel),
                    contentAlignment = Alignment.Center,
                ) {
                    if (task.percent >= 0) {
                        CircularProgressIndicator(
                            progress = { task.percent / 100f },
                            color = NcmRed,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                        )
                    } else {
                        CircularProgressIndicator(
                            color = NcmRed,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                DownloadState.DONE -> IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "已下载",
                        tint = NcmRed,
                    )
                }

                DownloadState.FAILED -> IconButton(onClick = onDownload) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "重试",
                        tint = TextSecondary,
                    )
                }
            }
        }
    }
}
