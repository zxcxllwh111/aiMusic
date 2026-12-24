package com.aimusic.player.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.ui.settings.SettingsViewModel
import com.aimusic.player.ui.theme.AccentOnPrimary
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary
import com.aimusic.player.ui.theme.ThemeMode

private val STEPS = listOf("扫描目录", "默认音源", "主题")

/**
 * 首启引导：权限门之后、曲库还空着的时候出现的三步引导。
 *
 * 以前授予权限后直接是一个空列表，用户不知道"要不要选目录、歌词从哪来、为什么是深色"。
 * 三个选择都直接落到设置里（复用 [SettingsViewModel]），走完或跳过就写一个标记，不再弹。
 */
@Composable
fun OnboardingScreen(
    onDone: () -> Unit,
    viewModel: SettingsViewModel = viewModel(),
) {
    var step by remember { mutableIntStateOf(0) }

    // 目录列表要读 MediaStore
    LaunchedEffect(Unit) { viewModel.refreshFolders() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppBackground)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                STEPS.forEachIndexed { index, _ ->
                    Box(
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .size(if (index == step) 8.dp else 6.dp)
                            .clip(CircleShape)
                            .background(if (index == step) NcmRed else TextTertiary),
                    )
                }
            }
            TextButton(onClick = {
                viewModel.finishOnboarding()
                onDone()
            }) {
                Text("跳过", color = TextSecondary, fontSize = 14.sp)
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
        ) {
            Text(
                text = STEPS[step],
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                modifier = Modifier.padding(top = 8.dp),
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = when (step) {
                    0 -> "只扫描你勾选的文件夹；一个都不勾 = 扫描全部目录。在线下载的歌会存到 Music/爱音乐，" +
                        "想让它出现在曲库里记得勾上。"
                    1 -> "按歌名/歌手匹配封面与歌词时默认用哪个音源；手动匹配时还可以临时切换。"
                    else -> "播放页与歌词页固定沉浸深色，不跟随主题；这个设置只影响其余页面。"
                },
                fontSize = 13.sp,
                color = TextSecondary,
            )
            Spacer(modifier = Modifier.height(20.dp))

            when (step) {
                0 -> FolderStep(viewModel)
                1 -> SourceStep(viewModel)
                else -> ThemeStep(viewModel)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (step > 0) {
                TextButton(onClick = { step-- }) { Text("上一步", color = TextSecondary) }
            }
            Spacer(modifier = Modifier.weight(1f))
            Button(
                onClick = {
                    if (step < STEPS.lastIndex) {
                        step++
                    } else {
                        viewModel.finishOnboarding()
                        onDone()
                    }
                },
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(if (step < STEPS.lastIndex) "下一步" else "开始使用")
            }
        }
    }
}

@Composable
private fun FolderStep(viewModel: SettingsViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // 已选但当前扫不到的目录也要列出来，否则没法取消勾选
    val options = (state.availableFolders + state.scanFolders).distinct().sorted()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        if (options.isEmpty()) {
            Text("正在读取设备上的音乐目录…", fontSize = 13.sp, color = TextSecondary)
        } else {
            Text(
                text = if (state.scanFolders.isEmpty()) "当前：扫描全部目录" else "已选 ${state.scanFolders.size} 个目录",
                fontSize = 12.sp,
                color = NcmRed,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            options.forEach { folder ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            viewModel.setScanFolder(folder, folder !in state.scanFolders)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = folder in state.scanFolders,
                        onCheckedChange = { viewModel.setScanFolder(folder, it) },
                        colors = CheckboxDefaults.colors(checkedColor = NcmRed),
                    )
                    Text(folder, fontSize = 14.sp, color = TextPrimary)
                }
            }
        }
    }
}

@Composable
private fun SourceStep(viewModel: SettingsViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Column(modifier = Modifier.fillMaxWidth()) {
        MusicSource.MATCH_SOURCES.forEach { source ->
            FilterChip(
                selected = state.musicSource == source,
                onClick = { viewModel.setMusicSource(source) },
                label = { Text(source.label) },
                modifier = Modifier.padding(bottom = 8.dp),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = NcmRed,
                    selectedLabelColor = AccentOnPrimary,
                ),
            )
        }
        Text(
            text = "酷我 / 酷狗只提供搜索与封面；歌词会自动回退到有歌词接口的音源。",
            fontSize = 12.sp,
            color = TextSecondary,
        )
    }
}

@Composable
private fun ThemeStep(viewModel: SettingsViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ThemeMode.entries.forEach { mode ->
            FilterChip(
                selected = state.themeMode == mode,
                onClick = { viewModel.setThemeMode(mode) },
                label = { Text(mode.label) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = NcmRed,
                    selectedLabelColor = AccentOnPrimary,
                ),
            )
        }
    }
}
