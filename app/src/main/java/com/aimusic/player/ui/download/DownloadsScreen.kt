package com.aimusic.player.ui.download

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aimusic.player.data.repository.DownloadRepository
import com.aimusic.player.data.repository.DownloadState
import com.aimusic.player.data.repository.DownloadTask
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.components.CenteredHint
import com.aimusic.player.ui.player.LocalMiniPlayerInset
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.DividerColor
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary
import java.util.Locale

/**
 * 下载管理页：进行中 / 失败 / 已完成三段。
 *
 * 下载状态本来就一直活在 [DownloadRepository] 的 StateFlow 里（退出页面下载也在继续），
 * 以前只是没有页面把它显示出来——重进页面看不见，所以这里不再单独存一份状态。
 * 失败的行用任务里存的候选重试，不用再回搜索页点一次。
 */
@Composable
fun DownloadsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repository = remember(context) { DownloadRepository.get(context) }
    val tasks by repository.tasks.collectAsStateWithLifecycle()

    val all = tasks.values.toList()
    val active = all.filter { it.isActive }
    val failed = all.filter { it.state == DownloadState.FAILED }
    val done = all.filter { it.state == DownloadState.DONE }
    val finishedCount = failed.size + done.size

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppBackground),
    ) {
        BrandTopBar(
            title = "下载管理",
            onBack = onBack,
            actions = {
                IconButton(
                    onClick = { repository.clearFinished() },
                    enabled = finishedCount > 0,
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = "清除已结束的记录",
                        tint = if (finishedCount > 0) NcmRed else TextTertiary,
                    )
                }
            },
        )

        if (all.isEmpty()) {
            CenteredHint(
                text = "还没有下载任务",
                sub = "在「在线搜索」里点行尾的下载按钮",
            )
        } else {
            LazyColumn(
            modifier = Modifier.fillMaxSize(),
            // 页面没有 Scaffold，没有别处帮它吃导航栏，所以这里用含导航栏的完整 inset
            contentPadding = PaddingValues(bottom = LocalMiniPlayerInset.current),
        ) {
                section("进行中", active) { task ->
                    DownloadRow(
                        task = task,
                        actionLabel = "取消",
                        onAction = { repository.cancel(task.key) },
                    )
                }
                section("失败", failed) { task ->
                    DownloadRow(
                        task = task,
                        actionLabel = "重试",
                        onAction = { repository.retry(task.key) },
                        secondaryLabel = "移除",
                        onSecondary = { repository.dismiss(task.key) },
                    )
                }
                section("已完成", done) { task ->
                    DownloadRow(
                        task = task,
                        actionLabel = "移除",
                        onAction = { repository.dismiss(task.key) },
                    )
                }
                item { Spacer(modifier = Modifier.height(24.dp)) }
            }
        }
    }
}

/** 分段：标题 + 若干行，空段直接不画（避免出现"已完成 0"这种空壳） */
private fun LazyListScope.section(
    title: String,
    items: List<DownloadTask>,
    row: @Composable (DownloadTask) -> Unit,
) {
    if (items.isEmpty()) return
    item(key = "header-$title") {
        Text(
            text = "$title · ${items.size}",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = TextTertiary,
            modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 6.dp),
        )
    }
    items(items, key = { it.key }) { task ->
        row(task)
        HorizontalDivider(
            modifier = Modifier.padding(start = 16.dp),
            color = DividerColor,
            thickness = 0.6.dp,
        )
    }
}

@Composable
private fun DownloadRow(
    task: DownloadTask,
    actionLabel: String,
    onAction: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = task.title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = task.artist,
                fontSize = 12.sp,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(6.dp))
            when (task.state) {
                DownloadState.RESOLVING -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 2.dp,
                        color = NcmRed,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("解析直链中…", fontSize = 12.sp, color = TextSecondary)
                }

                DownloadState.DOWNLOADING -> Column {
                    LinearProgressIndicator(
                        progress = {
                            if (task.percent >= 0) task.percent / 100f else 0f
                        },
                        modifier = Modifier.fillMaxWidth(),
                        color = NcmRed,
                        trackColor = TextPrimary.copy(alpha = 0.10f),
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = buildString {
                            append("下载中")
                            if (task.percent >= 0) append(" ${task.percent}%")
                            append(" · ${formatBytes(task.bytes)}")
                            if (task.total > 0) append(" / ${formatBytes(task.total)}")
                        },
                        fontSize = 12.sp,
                        color = TextSecondary,
                    )
                }

                DownloadState.DONE -> Text(
                    text = task.message ?: "已完成",
                    fontSize = 12.sp,
                    color = TextSecondary,
                )

                DownloadState.FAILED -> Text(
                    text = task.message ?: "下载失败",
                    fontSize = 12.sp,
                    color = NcmRed,
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            TextButton(onClick = onAction, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(
                    text = actionLabel,
                    color = if (actionLabel == "取消") TextSecondary else NcmRed,
                    fontSize = 13.sp,
                )
            }
            if (secondaryLabel != null && onSecondary != null) {
                TextButton(onClick = onSecondary, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(text = secondaryLabel, color = TextTertiary, fontSize = 13.sp)
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1fMB", bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> "${bytes / 1024}KB"
    else -> "${bytes}B"
}
