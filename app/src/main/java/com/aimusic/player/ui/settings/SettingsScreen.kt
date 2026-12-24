package com.aimusic.player.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.components.RoundIcon
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.AppBorder
import com.aimusic.player.ui.theme.AppSurface
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary

/**
 * 设置首页：只负责**导航 + 当前值**，具体配置全在二级页。
 *
 * 这一版是照青听的设置做的：顶上一张「音源状态」卡（现在能不能用、几/几可用），
 * 下面按「音源 / 播放 / 曲库 / 数据」分组，每行左边一个图标、右边直接写出当前值
 * （深色、自动（无损→320k→128k）、4/4 可用、全部目录…），不进二级页也知道现在是什么状态。
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenSources: () -> Unit = {},
    onOpenSourceCheck: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onOpenPlayback: () -> Unit = {},
    onOpenLyric: () -> Unit = {},
    onOpenLibrary: () -> Unit = {},
    onOpenAppearance: () -> Unit = {},
    onOpenData: () -> Unit = {},
    onOpenQuality: () -> Unit = {},
    viewModel: SettingsViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val probeState by SourceProbeStore.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(state.toastMessage) {
        val message = state.toastMessage ?: return@LaunchedEffect
        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
        viewModel.consumeToast()
    }

    val versionName = rememberVersionName()

    Scaffold(
        containerColor = AppBackground,
        topBar = { BrandTopBar(title = "设置", onBack = onBack) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            val enabledSources = state.sourcePool.filter { it.enabled }
            SourceStatusCard(
                enabledNames = enabledSources.map { it.name },
                totalCount = state.sourcePool.size,
                probeState = probeState,
                onClick = onOpenSources,
            )

            SettingsGroup(title = "音源") {
                SettingsRow(
                    icon = Icons.Default.CloudQueue,
                    title = "音源管理",
                    subtitle = "内置直链源、自定义脚本、优先级与按平台指定",
                    value = if (probeState.hasResult) "${probeState.okCount}/${probeState.total} 可用"
                    else "已开 ${enabledSources.size} 个",
                    valueTone = when {
                        !probeState.hasResult -> if (enabledSources.isNotEmpty()) SettingsTone.OK else SettingsTone.WARN
                        probeState.okCount == probeState.total -> SettingsTone.OK
                        probeState.okCount == 0 -> SettingsTone.ERROR
                        else -> SettingsTone.WARN
                    },
                    onClick = onOpenSources,
                )
                SettingsRowDivider()
                SettingsRow(
                    icon = Icons.Default.GraphicEq,
                    title = "音质设置",
                    subtitle = buildString {
                        append("试听：${state.previewQuality?.chipLabel ?: "跟随下载"}")
                        if (state.platformQualities.isNotEmpty()) {
                            append(" · ${state.platformQualities.size} 个平台单独指定")
                        }
                    },
                    value = shortQualityLabel(state.downloadQuality.label),
                    onClick = onOpenQuality,
                )
                SettingsRowDivider()
                SettingsRow(
                    icon = Icons.Default.Speed,
                    title = "音源自检",
                    subtitle = "逐平台跑搜索/歌词/直链，可一键复制诊断信息",
                    onClick = onOpenSourceCheck,
                )
            }

            SettingsGroup(title = "播放") {
                SettingsRow(
                    icon = Icons.Default.Bluetooth,
                    title = "播放与排序",
                    subtitle = "列表默认排序、车载蓝牙歌词与延迟",
                    onClick = onOpenPlayback,
                )
                SettingsRowDivider()
                SettingsRow(
                    icon = Icons.Default.Lyrics,
                    title = "歌词与封面",
                    subtitle = "歌词接口、匹配音源、翻译、封面",
                    value = state.musicSource.label,
                    onClick = onOpenLyric,
                )
            }

            SettingsGroup(title = "曲库与外观") {
                SettingsRow(
                    icon = Icons.Default.Folder,
                    title = "曲库与扫描",
                    subtitle = "只扫勾选的文件夹",
                    value = if (state.scanFolders.isEmpty()) "全部目录" else "${state.scanFolders.size} 个目录",
                    onClick = onOpenLibrary,
                )
                SettingsRowDivider()
                SettingsRow(
                    icon = Icons.Default.Palette,
                    title = "外观",
                    subtitle = "主题、强调色、播放页样式",
                    value = "${state.themeMode.label} · ${state.accentColor.label}",
                    onClick = onOpenAppearance,
                )
            }

            SettingsGroup(title = "数据") {
                SettingsRow(
                    icon = Icons.Default.Save,
                    title = "数据与备份",
                    subtitle = "导出 / 导入分类、自定义名、设置",
                    onClick = onOpenData,
                )
                SettingsRowDivider()
                SettingsRow(
                    icon = Icons.Default.Download,
                    title = "下载管理",
                    subtitle = "进行中 / 已完成 / 失败重试",
                    onClick = onOpenDownloads,
                )
            }

            SettingsFooter("爱音乐 $versionName · 本地曲库 + 在线音源，音频文件始终留在你自己的设备上。")
        }
    }
}

/**
 * 顶部音源状态卡：一眼回答「现在用什么源、能不能听」。
 */
@Composable
private fun SourceStatusCard(
    enabledNames: List<String>,
    totalCount: Int,
    probeState: SourceProbeStore.Snapshot,
    onClick: () -> Unit,
) {
    val tone = when {
        !probeState.hasResult -> if (enabledNames.isNotEmpty()) SettingsTone.OK else SettingsTone.WARN
        probeState.okCount == probeState.total -> SettingsTone.OK
        probeState.okCount == 0 -> SettingsTone.ERROR
        else -> SettingsTone.WARN
    }
    val title = when {
        enabledNames.isEmpty() -> "未开启任何音源"
        enabledNames.size <= 3 -> enabledNames.joinToString(" · ")
        else -> "${enabledNames.take(2).joinToString(" · ")} 等 ${enabledNames.size} 个音源"
    }
    val headline = when {
        probeState.testing -> "正在检测音源…"
        !probeState.hasResult -> "按顺序自动回落 · 点进去管理或检测"
        probeState.okCount == probeState.total -> "${probeState.total} 个平台全部可用"
        probeState.okCount == 0 -> "全部平台都解析不出来"
        else -> "${probeState.okCount} / ${probeState.total} 个平台可用"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp)
            .background(AppSurface, RoundedCornerShape(18.dp))
            .border(1.dp, AppBorder, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundIcon(icon = Icons.Default.Link, size = 44)
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingsDot(tone)
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            Text(
                text = headline,
                fontSize = 12.sp,
                color = TextSecondary,
                modifier = Modifier.padding(top = 3.dp),
            )
            Row(
                modifier = Modifier.padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SettingsBadge(
                    text = "已开 ${enabledNames.size}/$totalCount",
                    tone = if (enabledNames.isNotEmpty()) SettingsTone.OK else SettingsTone.WARN,
                )
                if (probeState.checkedAtMs > 0) {
                    SettingsBadge(text = "上次检测 " + agoLabel(probeState.checkedAtMs))
                }
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = TextTertiary,
            modifier = Modifier
                .padding(start = 6.dp)
                .size(20.dp),
        )
    }
}

private fun agoLabel(atMs: Long): String {
    val minutes = (System.currentTimeMillis() - atMs).coerceAtLeast(0L) / 60_000
    return when {
        minutes < 1 -> "刚刚"
        minutes < 60 -> "${minutes} 分钟前"
        else -> "${minutes / 60} 小时前"
    }
}

private fun leadText(ms: Int): String = if (ms == 0) "不提前" else "${ms}ms"

/** 「自动（无损 → 320k → 128k）」太长，首页只要一个能扫到的短标签 */
private fun shortQualityLabel(label: String): String = when {
    label.startsWith("自动") -> "自动"
    else -> label
}

@Composable
private fun rememberVersionName(): String {
    val context = LocalContext.current
    return androidx.compose.runtime.remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }.getOrNull().orEmpty()
    }
}
