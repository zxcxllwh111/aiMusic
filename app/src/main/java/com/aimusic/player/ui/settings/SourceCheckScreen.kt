package com.aimusic.player.ui.settings

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aimusic.player.data.lyric.LrcParser
import com.aimusic.player.data.remote.MusicProvider
import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.remote.SongCandidate
import com.aimusic.player.data.repository.CustomSourceRepository
import com.aimusic.player.data.repository.DownloadRepository
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.AppSurface
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class CheckStatus { PENDING, RUNNING, OK, WARN, FAIL }

data class SourceCheckItem(
    val id: String,
    val group: String,
    val title: String,
    val status: CheckStatus = CheckStatus.PENDING,
    val detail: String = "",
    val elapsedMs: Long = 0L,
)

data class SourceCheckUiState(
    val keyword: String = DEFAULT_KEYWORD,
    val items: List<SourceCheckItem> = emptyList(),
    val running: Boolean = false,
    val finishedAt: Long = 0L,
    /** 本次检测时使用的自定义音源地址（诊断文本里带上） */
    val sourceUrl: String = "",
)

private const val DEFAULT_KEYWORD = "晴天"

/** 每组的自检项：默认音源看搜索+封面，酷我没歌词接口所以单独预期 */
private fun defaultItems(): List<SourceCheckItem> = buildList {
    MusicSource.entries.forEach { source ->
        add(SourceCheckItem("${source.name}/搜索", source.label, "搜索 / 封面"))
        add(SourceCheckItem("${source.name}/歌词", source.label, "歌词"))
    }
    add(SourceCheckItem("CUSTOM/加载", "自定义音源", "脚本加载"))
    add(SourceCheckItem("CUSTOM/直链", "自定义音源", "解析直链"))
}

/**
 * 音源自检：对每个音源跑一遍真实请求（搜索 → 歌词），再验证自定义音源能否加载并解析直链。
 *
 * 目的是把「QQ 搜索接口被下掉」这类事故的定位过程固化下来——
 * 以前要临时写代码跑请求才能得出结论，现在点一下 5 秒出结果，还能一键复制诊断文本。
 */
class SourceCheckViewModel(app: Application) : AndroidViewModel(app) {

    private val customSource = CustomSourceRepository.get(app)
    private val downloads = DownloadRepository.get(app)

    private val _state = MutableStateFlow(SourceCheckUiState(items = defaultItems()))
    val state: StateFlow<SourceCheckUiState> = _state.asStateFlow()

    fun onKeywordChange(value: String) {
        _state.value = _state.value.copy(keyword = value)
    }

    fun reset() {
        if (_state.value.running) return
        _state.value = SourceCheckUiState(keyword = _state.value.keyword, items = defaultItems())
    }

    fun runAll() {
        if (_state.value.running) return
        val keyword = _state.value.keyword.trim().ifBlank { DEFAULT_KEYWORD }
        viewModelScope.launch {
            val sourceUrl = runCatching { customSource.currentUrl() }.getOrDefault("")
            _state.value = _state.value.copy(
                running = true,
                items = defaultItems(),
                finishedAt = 0L,
                sourceUrl = sourceUrl,
            )
            // 直链解析需要 QQ 的 songmid：优先用搜索到的候选，拿不到就跳过
            var qqCandidate: SongCandidate? = null

            MusicSource.entries.forEach { source ->
                val found = runStep(
                    group = source.label,
                    title = "搜索 / 封面",
                    block = {
                        val list = MusicProvider.of(getApplication(), source)
                            .search(keyword, limit = 5, withCover = true)
                        if (list.isEmpty()) error("没有搜到任何结果")
                        list
                    },
                    describe = { list ->
                        val withCover = list.count { !it.coverUrl.isNullOrBlank() }
                        val head = list.first()
                        "共 ${list.size} 条 · 带封面 $withCover/${list.size} · " +
                            "首条：${head.name} - ${head.artist}"
                    },
                )
                if (source == MusicSource.QQ) qqCandidate = found?.firstOrNull()

                if (found == null) {
                    // 搜索都挂了，歌词必然也拿不到候选，直接标成跳过（原因在上一行）
                    updateItem(source.label, "歌词") {
                        it.copy(status = CheckStatus.WARN, detail = "搜索失败，无法继续取歌词")
                    }
                    return@forEach
                }

                val candidate = found.first()
                val lines = runStep(
                    group = source.label,
                    title = "歌词",
                    block = {
                        val (lrc, tlyric) = MusicProvider.of(getApplication(), source).lyric(candidate)
                        if (lrc.isBlank()) error("接口没有返回歌词内容")
                        LrcParser.parse(lrc, tlyric)
                    },
                    describe = { parsed ->
                        "《${candidate.name}》解析出 ${parsed.size} 行" +
                            if (parsed.isEmpty()) "（无时间轴）" else ""
                    },
                )
                if (lines != null && lines.isEmpty()) {
                    updateItem(source.label, "歌词") {
                        it.copy(status = CheckStatus.FAIL, detail = it.detail + "，但没有时间轴")
                    }
                }
                // 酷我 / 汽水都没有公开歌词接口，取不到属预期，降级为提示
                if (lines == null && (source == MusicSource.KUWO || source == MusicSource.QISHUI)) {
                    updateItem(source.label, "歌词") {
                        it.copy(
                            status = CheckStatus.WARN,
                            detail = it.detail + "（${source.label}没有公开歌词接口，取不到属预期）",
                        )
                    }
                }
            }

            if (sourceUrl.isBlank()) {
                updateItem("自定义音源", "脚本加载") {
                    it.copy(status = CheckStatus.WARN, detail = "未配置默认 LX 脚本，当前由内置直链源解析")
                }
            } else {
                runStep(
                    group = "自定义音源",
                    title = "脚本加载",
                    block = { customSource.test(sourceUrl) },
                    describe = { status ->
                        if (status.sources.isEmpty()) {
                            status.message
                        } else {
                            status.sources.entries.joinToString("、") { (key, info) ->
                                "$key(${info.actions.joinToString("/")})"
                            }
                        }
                    },
                )?.let { status ->
                    if (!status.ok) {
                        updateItem("自定义音源", "脚本加载") {
                            it.copy(status = CheckStatus.FAIL, detail = status.message)
                        }
                    }
                }
            }

            val candidate = qqCandidate
            if (candidate == null) {
                updateItem("自定义音源", "解析直链") {
                    it.copy(status = CheckStatus.WARN, detail = "没有可用的 QQ songmid，跳过")
                }
            } else {
                val url = runStep(
                    group = "自定义音源",
                    title = "解析直链",
                    block = { downloads.resolvePreviewUrl(candidate) },
                    describe = { direct ->
                        val head = direct.substringBefore('?').takeLast(48)
                        "《${candidate.name}》→ …$head"
                    },
                )
                if (url == null) {
                    updateItem("自定义音源", "解析直链") {
                        it.copy(
                            status = CheckStatus.FAIL,
                            detail = it.detail + "（audio-only 直链拿不到，通常是该曲目无版权 / 只给试听 / 后端不支持）",
                        )
                    }
                }
            }

            _state.value = _state.value.copy(running = false, finishedAt = System.currentTimeMillis())
        }
    }

    /** 跑一个检查项：记录耗时，成功/失败都写回列表 */
    private suspend fun <T> runStep(
        group: String,
        title: String,
        block: suspend () -> T,
        describe: (T) -> String,
    ): T? {
        updateItem(group, title) { it.copy(status = CheckStatus.RUNNING, detail = "检测中…", elapsedMs = 0L) }
        val start = SystemClock.elapsedRealtime()
        return try {
            val value = withContext(Dispatchers.IO) { block() }
            val cost = SystemClock.elapsedRealtime() - start
            updateItem(group, title) {
                it.copy(status = CheckStatus.OK, detail = describe(value), elapsedMs = cost)
            }
            value
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            val cost = SystemClock.elapsedRealtime() - start
            updateItem(group, title) {
                it.copy(
                    status = CheckStatus.FAIL,
                    detail = t.message?.take(200) ?: t.javaClass.simpleName,
                    elapsedMs = cost,
                )
            }
            null
        }
    }

    private fun updateItem(group: String, title: String, transform: (SourceCheckItem) -> SourceCheckItem) {
        _state.value = _state.value.copy(
            items = _state.value.items.map { item ->
                if (item.group == group && item.title == title) transform(item) else item
            },
        )
    }

    /** 一键复制的诊断文本 */
    fun report(): String {
        val s = _state.value
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            .format(Date(s.finishedAt.takeIf { it > 0 } ?: System.currentTimeMillis()))
        return buildString {
            appendLine("爱音乐 · 音源自检")
            appendLine("时间：$stamp")
            appendLine("关键词：${s.keyword}")
            appendLine("音源脚本：${s.sourceUrl}")
            appendLine()
            s.items.groupBy { it.group }.forEach { (group, list) ->
                appendLine("[$group]")
                list.forEach { item ->
                    val mark = when (item.status) {
                        CheckStatus.OK -> "OK  "
                        CheckStatus.WARN -> "WARN"
                        CheckStatus.FAIL -> "FAIL"
                        CheckStatus.RUNNING -> "RUN "
                        CheckStatus.PENDING -> "--  "
                    }
                    appendLine("  $mark ${item.title} ${item.elapsedMs}ms  ${item.detail}")
                }
                appendLine()
            }
        }
    }
}

/**
 * 音源自检页：设置页入口。逐个音源跑真实请求，显示结果/耗时/失败原因，可一键复制诊断信息。
 */
@Composable
fun SourceCheckScreen(
    onBack: () -> Unit,
    viewModel: SourceCheckViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val copyReport: () -> Unit = {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("音源自检", viewModel.report()))
        Toast.makeText(context, "诊断信息已复制", Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppBackground),
    ) {
        BrandTopBar(
            title = "音源自检",
            onBack = onBack,
            actions = {
                IconButton(onClick = copyReport) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "复制诊断信息",
                        tint = TextPrimary,
                    )
                }
            },
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "params") {
                SettingsGroup(title = "测试参数") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 8.dp, top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = state.keyword,
                            onValueChange = viewModel::onKeywordChange,
                            label = { Text("测试关键词") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = viewModel::reset,
                            enabled = !state.running,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "重置结果",
                                tint = TextSecondary,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = copyReport) {
                            Text("复制诊断信息", color = TextSecondary)
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Button(
                            onClick = viewModel::runAll,
                            enabled = !state.running,
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            if (state.running) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(if (state.running) "检测中…" else "开始检测")
                        }
                    }
                }
            }

            item(key = "intro") {
                SettingsNote(
                    text = "会对「网易云 / QQ / 酷我 / 酷狗 / 汽水」各跑一次搜索与歌词请求，" +
                        "验证自定义音源能否加载并解析出播放直链。关键词换个热门一点的歌名更稳。",
                    icon = Icons.Default.Info,
                )
            }

            val groups = state.items.groupBy { it.group }
            groups.forEach { (group, items) ->
                item(key = "group-$group") {
                    SettingsGroup(title = group) {
                        items.forEachIndexed { index, item ->
                            if (index > 0) SettingsRowDivider()
                            CheckItemRow(item)
                        }
                    }
                }
            }

            item(key = "footer") {
                val failed = state.items.count { it.status == CheckStatus.FAIL }
                SettingsFooter(
                    when {
                        state.running -> "正在逐个音源跑真实请求…"
                        state.finishedAt == 0L -> "点「开始检测」开始；失败的那一项会在行内写明原因"
                        failed == 0 -> "全部通过"
                        else -> "有 $failed 项失败，右上角可复制完整诊断信息"
                    },
                )
            }
        }
    }
}

@Composable
private fun CheckItemRow(item: SourceCheckItem) {
    val tone = when (item.status) {
        CheckStatus.OK -> SettingsTone.OK
        CheckStatus.WARN -> SettingsTone.WARN
        CheckStatus.FAIL -> SettingsTone.ERROR
        else -> SettingsTone.NEUTRAL
    }
    SettingsRow(
        icon = statusIcon(item.status),
        iconTone = tone,
        title = item.title,
        subtitle = item.detail.ifBlank { null },
        value = if (item.elapsedMs > 0) "${item.elapsedMs}ms" else null,
        valueTone = tone,
        trailing = if (item.status == CheckStatus.RUNNING) {
            {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = NcmRed,
                )
            }
        } else {
            null
        },
    )
}

private fun statusIcon(status: CheckStatus): ImageVector = when (status) {
    CheckStatus.OK -> Icons.Default.CheckCircle
    CheckStatus.WARN -> Icons.Default.WarningAmber
    CheckStatus.FAIL -> Icons.Default.Cancel
    CheckStatus.RUNNING -> Icons.Default.Sync
    CheckStatus.PENDING -> Icons.Default.Circle
}

