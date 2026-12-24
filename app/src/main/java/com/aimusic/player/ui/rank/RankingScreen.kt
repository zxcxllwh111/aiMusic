package com.aimusic.player.ui.rank

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aimusic.player.data.remote.rank.RankChart
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.components.EmptyState
import com.aimusic.player.ui.components.RemoteImage
import com.aimusic.player.ui.components.SectionTitle
import com.aimusic.player.ui.player.LocalMiniPlayerHeight
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.AppSurfaceHigh
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary

/**
 * 排行榜首屏（青听那个「排行榜」页面在爱音乐这边的落地）。
 *
 * 只做「浏览 + 跳进榜」两件事：榜单本身是 QQ 音乐的公开接口，
 * 点进去之后的试听/下载还是走爱音乐原来的解析链路，所以这一页不持有任何播放状态。
 */
@Composable
fun RankingScreen(
    onBack: () -> Unit,
    onOpenChart: (topId: Int, title: String) -> Unit,
    viewModel: RankingViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // 列表已经吃过 Scaffold 的 innerPadding（里面已经包含系统导航栏），
    // 这里只补「纯迷你条」那一段，否则底部会多空出一份导航栏高度
    val miniHeight = LocalMiniPlayerHeight.current

    LaunchedEffect(Unit) { viewModel.load() }

    Scaffold(
        containerColor = AppBackground,
        topBar = { BrandTopBar(title = "排行榜", onBack = onBack) },
    ) { innerPadding ->
        when {
            state.loading && state.groups.isEmpty() -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = NcmRed)
            }

            state.error != null && state.groups.isEmpty() -> EmptyState(
                icon = Icons.Default.CloudOff,
                title = "排行榜加载失败",
                description = state.error,
                actionLabel = "重试",
                onAction = { viewModel.load(force = true) },
                modifier = Modifier.padding(innerPadding),
            )

            state.isEmpty -> EmptyState(
                icon = Icons.Default.CloudOff,
                title = "现在还没有榜单",
                description = "接口通了，但一个榜都没返回，稍后再看看",
                actionLabel = "刷新",
                onAction = { viewModel.load(force = true) },
                modifier = Modifier.padding(innerPadding),
            )

            else -> LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(bottom = 28.dp + miniHeight),
            ) {
                state.groups.forEach { group ->
                    item(key = "group_${group.name}") { SectionTitle(group.name) }
                    items(
                        items = group.charts,
                        key = { chart -> "chart_${group.name}_${chart.topId}" },
                    ) { chart ->
                        ChartRow(chart = chart, onClick = { onOpenChart(chart.topId, chart.title) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ChartRow(chart: RankChart, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RemoteImage(
            url = chart.coverUrl,
            size = 56.dp,
            shape = RoundedCornerShape(14.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = chart.title,
                color = TextPrimary,
                fontSize = 15.5.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val updateLine = chart.updateTime?.takeIf { it.isNotBlank() }?.let { "更新 $it" }
            if (updateLine != null) {
                Text(
                    text = updateLine,
                    color = TextTertiary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            // 榜单简介：数据层只做了 HTML 反转义，接口原文里还带着「1. 榜单定义：」这类前缀，
            // 直接上屏会很脏，这里统一洗一道（纯函数，单测直接覆盖）
            val intro = cleanRankIntro(chart.intro, chart.title)
            if (!intro.isNullOrBlank()) {
                Text(
                    text = intro,
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(AppSurfaceHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 榜单简介清洗：接口原文里是「1. 榜单定义：xxxx<br>2. 更新时间：…」这种富文本，
// 直接上屏会有编号、前缀、HTML 片段。这里收成两个纯函数（不碰 Compose / Android API），
// 单测可以直接调用，也避免每处调用各写一道正则。
// ---------------------------------------------------------------------------

/** 行首编号：「1. 」「2、」「3）」「4:」 */
private val INTRO_NUMBER_PREFIX = Regex("^\\s*\\d+\\s*[.、,:：)）]\\s*")

/** 行首冗余前缀（按长的在前，避免「榜单简介：」被「简介：」先吃掉一半） */
private val INTRO_PREFIXES = listOf(
    "榜单简介：",
    "榜单简介:",
    "榜单介绍：",
    "榜单介绍:",
    "简介：",
    "简介:",
    "介绍：",
    "介绍:",
)

/** HTML 标签（数据层已把 `<br>` 换成换行，这里兜底其它标签） */
private val INTRO_HTML_TAG = Regex("<[^>]+>")

/** 常见实体 */
private val INTRO_ENTITIES = listOf(
    "&nbsp;" to " ",
    "&quot;" to "\"",
    "&#39;" to "'",
    "&apos;" to "'",
    "&lt;" to "<",
    "&gt;" to ">",
    "&amp;" to "&",
)

/** 连续空白（含全角空格、制表符） */
private val INTRO_SPACES = Regex("[ \\t\\u3000\\u00A0]+")

/**
 * 把接口原文洗成一句能直接上屏的简介。
 *
 * - null / 全空 → null（调用方只要能判空就行）
 * - 去 HTML 标签与实体、折叠空白
 * - 去掉行首编号和「榜单简介：」这类前缀
 * - 丢掉和榜名完全重复的行（接口常用榜名当标题行）
 * - 多行合并成一句（用空格连接）
 */
fun cleanRankIntro(raw: String?, title: String? = null): String? {
    val lines = cleanRankIntroLines(raw = raw, title = title, maxLines = Int.MAX_VALUE)
    if (lines.isEmpty()) return null
    val merged = lines.joinToString(" ").trim()
    return merged.ifBlank { null }
}

/**
 * 同 [cleanRankIntro]，但保留行结构，最多取 [maxLines] 行（多行摘要用）。
 * maxLines <= 0 时返回空列表。
 */
fun cleanRankIntroLines(raw: String?, title: String? = null, maxLines: Int = 2): List<String> {
    if (raw == null || maxLines <= 0) return emptyList()
    var text = raw.replace("\r\n", "\n").replace('\r', '\n')
    if (text.isBlank()) return emptyList()
    text = INTRO_HTML_TAG.replace(text, "\n")
    INTRO_ENTITIES.forEach { (entity, value) -> text = text.replace(entity, value, ignoreCase = true) }
    val normalizedTitle = title?.let { INTRO_SPACES.replace(it, " ").trim() }
    val cleaned = text.split('\n')
        .map { line -> INTRO_SPACES.replace(line, " ").trim() }
        .map { line -> stripIntroDecoration(line) }
        .filter { line -> line.isNotBlank() }
        .filter { line -> normalizedTitle.isNullOrBlank() || !line.equals(normalizedTitle, ignoreCase = true) }
    if (cleaned.isEmpty()) return emptyList()
    return cleaned.take(maxLines)
}

/** 去掉一行开头的编号和「简介：」类前缀（可能叠了两层，所以循环到稳定） */
private fun stripIntroDecoration(line: String): String {
    var text = line
    while (true) {
        val withoutNumber = INTRO_NUMBER_PREFIX.replaceFirst(text, "")
        val prefix = INTRO_PREFIXES.firstOrNull { withoutNumber.startsWith(it) }
        val next = if (prefix != null) withoutNumber.removePrefix(prefix) else withoutNumber
        if (next == text) return text.trim()
        text = next
    }
}
