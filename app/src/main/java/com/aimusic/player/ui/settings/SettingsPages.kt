package com.aimusic.player.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import com.aimusic.player.ui.theme.AppSurface
import com.aimusic.player.ui.theme.DividerColor
import com.aimusic.player.ui.theme.TextTertiary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.repository.AccentColor
import com.aimusic.player.data.repository.BackupRepository
import com.aimusic.player.data.repository.DownloadQuality
import com.aimusic.player.data.repository.PlayerStyle
import com.aimusic.player.data.repository.SettingsRepository
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.AppBorder
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.ThemeMode
import com.aimusic.player.ui.theme.isDarkTheme
import com.aimusic.player.ui.library.SortType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 设置首页点进来的几个二级页面。
 *
 * 拆开的原因和青听一样：原来一页从上滚到下要经过「外观 → 歌词封面 → 曲库 → 播放 → 音源 → 备份 → 诊断」，
 * 找一项设置等于翻一遍整页。现在每个二级页只放同一类东西，首页只负责导航和「当前值」。
 */

@Composable
private fun SettingsPageScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScopeAlias.() -> Unit,
) {
    Scaffold(
        containerColor = AppBackground,
        topBar = { BrandTopBar(title = title, onBack = onBack) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            content()
        }
    }
}

/** 让 [SettingsPageScaffold] 的 content 能用 Column 的 scope，又不用把 imports 撒得到处都是 */
private typealias ColumnScopeAlias = androidx.compose.foundation.layout.ColumnScope

/** 外观：主题模式、强调色、播放页样式 */
@Composable
fun AppearanceSettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SettingsPageScaffold(title = "外观", onBack = onBack) {
        SettingsGroup(title = "主题") {
            SettingsFieldLabel(
                text = "主题模式",
                hint = "播放页与歌词页固定为沉浸深色，不随主题变化；这里只管列表、设置等常规页面。「纯黑」在 OLED 屏上更省电。",
            )
            SettingsChips(
                options = ThemeMode.entries,
                selected = state.themeMode,
                label = { it.label },
                onSelect = { viewModel.setThemeMode(it) },
            )
            SettingsRowDivider()
            SettingsRow(
                icon = Icons.Default.Palette,
                title = "当前主题",
                subtitle = if (state.themeMode == ThemeMode.SYSTEM) "按手机的深色设置自动切换" else null,
                value = state.themeMode.label,
            )
        }

        SettingsSpacer(16)

        SettingsGroup(title = "强调色") {
            SettingsFieldLabel(
                text = "主题强调色",
                hint = "按钮、选中态与红心都会跟着变。「跟随封面」取当前歌曲的封面主色，取不到时回落经典红。",
            )
            AccentColorRow(
                selected = state.accentColor,
                onSelect = { viewModel.setAccentColor(it) },
            )
            SettingsRowDivider()
            SettingsRow(
                icon = Icons.Default.AutoAwesome,
                title = "当前强调色",
                value = state.accentColor.label,
            )
        }

        SettingsSpacer(16)

        SettingsGroup(title = "播放页") {
            SettingsFieldLabel(
                text = "播放页样式",
                hint = "只改大封面区域：黑胶唱片会随播放旋转，大圆角封面在暂停时轻微回缩。歌词、进度条与手势保持一致。",
            )
            SettingsChips(
                options = PlayerStyle.entries,
                selected = state.playerStyle,
                label = { it.label },
                onSelect = { viewModel.setPlayerStyle(it) },
                scrollable = false,
            )
            SettingsRowDivider()
            SettingsRow(
                icon = if (state.playerStyle == PlayerStyle.VINYL) Icons.Default.Album else Icons.Default.Image,
                title = "当前样式",
                value = state.playerStyle.label,
            )
        }

        SettingsFooter("外观设置会跟着「数据与备份」一起导出；导入旧版备份时这两项保持当前选择不变。")
    }
}

/** 强调色圆点色卡（横向滑） */
@Composable
private fun AccentColorRow(
    selected: AccentColor,
    onSelect: (AccentColor) -> Unit,
) {
    val scroll = rememberScrollState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        AccentColor.entries.forEach { accent ->
            AccentSwatch(
                accent = accent,
                selected = accent == selected,
                onClick = { onSelect(accent) },
            )
        }
    }
}

@Composable
private fun AccentSwatch(
    accent: AccentColor,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val dark = isDarkTheme
    Column(
        modifier = Modifier
            .width(52.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(accentBrush(accent, dark), CircleShape)
                    .border(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) TextPrimary else AppBorder,
                        shape = CircleShape,
                    ),
            )
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = accent.label,
            fontSize = 11.sp,
            color = if (selected) TextPrimary else TextSecondary,
            maxLines = 1,
        )
    }
}

/** 色卡填充：跟随封面用一个多色环代表「随封面变」 */
private fun accentBrush(accent: AccentColor, dark: Boolean): Brush {
    val main = when (accent) {
        AccentColor.NCM_RED -> if (dark) Color(0xFFFF4A55) else Color(0xFFE53935)
        AccentColor.OCEAN_BLUE -> if (dark) Color(0xFF4A90FF) else Color(0xFF1E6FE0)
        AccentColor.FOREST_GREEN -> if (dark) Color(0xFF3FC98A) else Color(0xFF1B9663)
        AccentColor.AMBER_GOLD -> if (dark) Color(0xFFF2B33D) else Color(0xFFC08208)
        AccentColor.VIOLET -> if (dark) Color(0xFFA98BFF) else Color(0xFF7B4FE0)
        AccentColor.DYNAMIC -> return Brush.sweepGradient(
            listOf(
                Color(0xFFFF4A55),
                Color(0xFFF2B33D),
                Color(0xFF3FC98A),
                Color(0xFF4A90FF),
                Color(0xFFA98BFF),
                Color(0xFFFF4A55),
            ),
        )
    }
    return Brush.linearGradient(listOf(main, main.copy(alpha = 0.70f)))
}

/** 歌词与封面：歌词 API、匹配音源、翻译 */
@Composable
fun LyricSettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var apiInput by remember(state.apiBaseUrl) { mutableStateOf(state.apiBaseUrl) }

    SettingsPageScaffold(title = "歌词与封面", onBack = onBack) {
        SettingsGroup(title = "歌词接口") {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(
                    text = "歌词 API 地址",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary,
                )
                Text(
                    text = "默认公共镜像，不可用时自动回退网易云官方接口；也可替换为自建地址。",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = TextSecondary,
                    modifier = Modifier.padding(top = 2.dp),
                )
                OutlinedTextField(
                    value = apiInput,
                    onValueChange = { apiInput = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NcmRed,
                        unfocusedBorderColor = AppBorder,
                        cursorColor = NcmRed,
                    ),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End,
                ) {
                    TextButton(onClick = { viewModel.setApiBaseUrl(apiInput) }) {
                        Text("保存", fontSize = 13.sp, color = NcmRed, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        SettingsGroup(title = "匹配音源") {
            SettingsFieldLabel(
                text = "默认音源",
                hint = "用于按歌名/歌手匹配封面与歌词；与实际播放/下载来源无关。酷我没有公开歌词接口，" +
                    "选它时歌词会自动回退网易云 / QQ。",
            )
            SettingsChips(
                options = MusicSource.entries.filter { it != MusicSource.QISHUI },
                selected = state.musicSource,
                label = { it.label },
                onSelect = { viewModel.setMusicSource(it) },
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Translate,
                title = "歌词翻译",
                subtitle = "有翻译歌词时在原文下方显示译文",
                checked = state.translationEnabled,
                onCheckedChange = { viewModel.setTranslationEnabled(it) },
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Image,
                title = "自动匹配封面",
                subtitle = "播放时若歌曲完全没有封面，自动搜一张（不会覆盖内嵌封面）",
                checked = state.autoMatchCover,
                onCheckedChange = { viewModel.setAutoMatchCover(it) },
            )
        }
        SettingsFooter("歌词只作用于本地曲库；在线试听/下载的音源自带歌词时以音源返回的为准。")
    }
}

/** 曲库：扫描目录 */
@Composable
fun LibrarySettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.refreshFolders() }

    SettingsPageScaffold(title = "曲库", onBack = onBack) {
        SettingsGroup(title = "扫描范围") {
            SettingsNote(
                icon = Icons.Default.Folder,
                text = "只扫描勾选的文件夹；一个都不勾 = 扫描全部目录，新歌的实时监听也按这个范围来。" +
                    "在线下载存到 Music/爱音乐，若没勾选该目录，下载的歌不会出现在曲库。",
            )
            val folderOptions = (state.availableFolders + state.scanFolders).distinct().sorted()
            if (folderOptions.isEmpty()) {
                SettingsRow(
                    icon = Icons.Default.Folder,
                    title = "正在读取目录…",
                    subtitle = "首次读取需要等媒体库扫描完成",
                )
            } else {
                folderOptions.forEachIndexed { index, folder ->
                    if (index > 0) SettingsRowDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.setScanFolder(folder, folder !in state.scanFolders) }
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = folder in state.scanFolders,
                            onCheckedChange = { viewModel.setScanFolder(folder, it) },
                            colors = CheckboxDefaults.colors(checkedColor = NcmRed),
                        )
                        Text(
                            text = folder,
                            fontSize = 13.sp,
                            color = TextPrimary,
                            modifier = Modifier.padding(start = 2.dp),
                        )
                    }
                }
            }
        }
        SettingsFooter(
            if (state.scanFolders.isEmpty()) "当前：全部目录"
            else "当前：${state.scanFolders.size} 个目录",
        )
    }
}

/** 播放：默认排序与车载蓝牙歌词 */
@Composable
fun PlaybackSettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    SettingsPageScaffold(title = "播放", onBack = onBack) {
        SettingsGroup(title = "列表") {
            SettingsFieldLabel(
                text = "默认排序",
                hint = "「全部」列表进来时用的排序；列表页右上角随时可以临时换。",
            )
            SettingsChips(
                options = SortType.entries,
                selected = state.sortType,
                label = { it.label },
                onSelect = { viewModel.setSortType(it) },
            )
        }

        SettingsGroup(title = "车载蓝牙歌词") {
            SettingsSwitchRow(
                icon = Icons.Default.Bluetooth,
                title = "车机显示歌词",
                subtitle = "仅最大字体的标题位置逐句显示歌词，歌手与专辑信息保持不变",
                checked = state.carLyricEnabled,
                onCheckedChange = { viewModel.setCarLyricEnabled(it) },
            )
            SettingsRowDivider()
            CarLyricLeadEditor(
                leadMs = state.carLyricLeadMs,
                enabled = state.carLyricEnabled,
                onChange = { viewModel.setCarLyricLeadMs(it) },
            )
        }
        SettingsFooter("车载歌词默认关闭；开启后，标题位置会由真实歌名切换为当前歌词。时间调整改完立即生效，不用重启播放。")
    }
}

/**
 * 车载歌词时间调整：常用档位一键选 + ±100ms 微调 + 任意数值输入。
 *
 * 正数 = 提前推送（车机显示偏晚时调大）；负数 = 延后推送（车机显示偏早时用）。
 */
@Composable
private fun CarLyricLeadEditor(
    leadMs: Int,
    enabled: Boolean,
    onChange: (Int) -> Unit,
) {
    val min = SettingsRepository.MIN_CAR_LYRIC_LEAD_MS
    val max = SettingsRepository.MAX_CAR_LYRIC_LEAD_MS
    var input by remember(leadMs) { mutableStateOf(leadMs.toString()) }
    val parsed = input.trim().toIntOrNull()
    val inputError = parsed == null || parsed !in min..max
    fun describe(ms: Int): String = when {
        ms > 0 -> "提前 $ms ms"
        ms < 0 -> "延后 ${-ms} ms"
        else -> "不调整"
    }

    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(
            text = "歌词时间调整：${describe(leadMs)}",
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) TextPrimary else TextSecondary,
        )
        Text(
            text = "车机刷新通常慢半拍：歌词比声音晚就调大，比声音早就调小；" +
                "可以填负数表示延后推送。范围 $min ~ $max ms。" +
                if (enabled) "" else "（当前未开启车机歌词，可先调好）",
            fontSize = 12.sp,
            lineHeight = 18.sp,
            color = TextSecondary,
            modifier = Modifier.padding(top = 2.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { onChange((leadMs - 100).coerceIn(min, max)) }) {
                Text("-100", fontSize = 13.sp, color = NcmRed, fontWeight = FontWeight.SemiBold)
            }
            OutlinedTextField(
                value = input,
                onValueChange = { value ->
                    // 只留数字和开头的负号
                    input = value.filterIndexed { i, c -> c.isDigit() || (i == 0 && c == '-') }.take(6)
                },
                modifier = Modifier.weight(1f),
                singleLine = true,
                isError = inputError,
                suffix = { Text("ms", fontSize = 12.sp, color = TextSecondary) },
                shape = RoundedCornerShape(12.dp),
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                    imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                    onDone = { parsed?.takeIf { it in min..max }?.let(onChange) },
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = NcmRed,
                    unfocusedBorderColor = AppBorder,
                    cursorColor = NcmRed,
                ),
            )
            TextButton(onClick = { onChange((leadMs + 100).coerceIn(min, max)) }) {
                Text("+100", fontSize = 13.sp, color = NcmRed, fontWeight = FontWeight.SemiBold)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(
                onClick = { parsed?.let(onChange) },
                enabled = !inputError && parsed != leadMs,
            ) {
                Text("保存", fontSize = 13.sp, color = NcmRed, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    SettingsChips(
        options = listOf(-500, 0, 400, 800, 1200, 1600, 2000),
        selected = leadMs,
        label = { if (it == 0) "不调整" else if (it > 0) "提前${it / 1000.0}s" else "延后${-it / 1000.0}s" },
        onSelect = onChange,
    )
}

/** 数据：备份导出/导入、下载管理 */
@Composable
fun DataSettingsScreen(
    onBack: () -> Unit,
    onOpenDownloads: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val backupRepository = remember(context) { BackupRepository.get(context) }

    // 备份导出/导入走 SAF：不需要存储权限，用户可以自己挑位置和文件名
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val text = backupRepository.exportJson()
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(text.toByteArray())
                    } ?: error("无法写入所选位置")
                }
            }
            toast(
                context,
                if (result.isSuccess) "已导出备份" else "导出失败：${result.exceptionOrNull()?.message}",
            )
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                }.getOrNull()
            }
            if (text.isNullOrBlank()) {
                toast(context, "读取备份文件失败")
                return@launch
            }
            runCatching { backupRepository.importJson(text) }
                .onSuccess { r ->
                    toast(
                        context,
                        "已导入：${r.categories} 个分类 / ${r.songs} 首歌 / ${r.titles} 个自定义名",
                        long = true,
                    )
                }
                .onFailure { toast(context, "导入失败：${it.message}", long = true) }
        }
    }

    // 配置文件：只有设置（音源地址、网关线路、音质、目录、主题…），不含曲库
    val settingsViewModel: SettingsViewModel = viewModel()
    val configExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val text = settingsViewModel.exportSettingsJson()
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(text.toByteArray())
                    } ?: error("无法写入所选位置")
                }
            }
            toast(
                context,
                if (result.isSuccess) "已导出配置文件" else "导出失败：${result.exceptionOrNull()?.message}",
            )
        }
    }
    val configImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                }.getOrNull()
            }
            if (text.isNullOrBlank()) {
                toast(context, "读取配置文件失败")
                return@launch
            }
            runCatching { settingsViewModel.importSettingsJson(text) }
                .onSuccess { count -> toast(context, "已导入配置：$count 项", long = true) }
                .onFailure { toast(context, "导入失败：${it.message}", long = true) }
        }
    }

    SettingsPageScaffold(title = "数据与备份", onBack = onBack) {
        SettingsGroup(title = "配置文件") {
            SettingsNote(
                icon = Icons.Default.Info,
                text = "只装设置：音源脚本地址、青听网关线路、下载音质（含按平台音质）、扫描目录、" +
                    "主题、车机歌词提前量……换机后导进来就不用重新配一遍。",
            )
            SettingsRow(
                icon = Icons.Default.FileUpload,
                title = "导出配置",
                subtitle = "一个 JSON 文件，自己挑位置",
                onClick = { configExportLauncher.launch(configFileName()) },
            )
            SettingsRowDivider()
            SettingsRow(
                icon = Icons.Default.FileDownload,
                title = "导入配置",
                subtitle = "文件里没有的项保持原样，不会被清成默认值",
                onClick = { configImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
            )
        }
        SettingsGroup(title = "备份") {
            SettingsNote(
                icon = Icons.Default.Info,
                text = "备份包含分类、自定义歌名、匹配到的音源 id、歌手/专辑覆盖和设置，不含音频文件本身。",
            )
            SettingsRow(
                icon = Icons.Default.FileUpload,
                title = "导出数据",
                subtitle = "写成一个 JSON 文件，自己挑位置",
                onClick = { exportLauncher.launch(BackupRepository.defaultFileName()) },
            )
            SettingsRowDivider()
            SettingsRow(
                icon = Icons.Default.FileDownload,
                title = "导入数据",
                subtitle = "同一首歌/同一个分类按 id 覆盖，其余保留，不会清空现有数据",
                onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
            )
        }
        SettingsGroup(title = "下载") {
            SettingsRow(
                icon = Icons.Default.Download,
                title = "下载管理",
                subtitle = "进行中 / 已完成 / 失败重试",
                onClick = onOpenDownloads,
            )
        }
        SettingsFooter("导入前建议先导出一份，出问题还能退回去。")
    }
}

/** 音质设置：统一收纳下载音质、试听音质与按平台单独定档 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QualitySettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var activePlatform by remember { mutableStateOf<String?>(null) }

    SettingsPageScaffold(title = "音质设置", onBack = onBack) {
        SettingsGroup(title = "全局音质") {
            SettingsFieldLabel(
                text = "下载音质",
                hint = "「自动」从无损一路降级到 128k；指定档位只试那一档，不会偷偷降级。",
            )
            SettingsChips(
                options = DownloadQuality.entries,
                selected = state.downloadQuality,
                label = { it.chipLabel },
                onSelect = { viewModel.setDownloadQuality(it) },
            )
            SettingsRowDivider()
            SettingsFieldLabel(
                text = "试听音质",
                hint = "在线边听边放，单独选低档更省流量；选具体档位后会盖过按平台设置。",
            )
            SettingsChips(
                options = PREVIEW_QUALITY_OPTIONS,
                selected = state.previewQuality,
                label = { it?.chipLabel ?: "跟随下载" },
                onSelect = { viewModel.setPreviewQuality(it) },
            )
        }

        SettingsGroup(title = "按平台音质") {
            QUALITY_PLATFORM_LABELS.forEachIndexed { index, (platform, label) ->
                if (index > 0) SettingsRowDivider()
                val overrideKey = state.platformQualities[platform].orEmpty()
                val overridden = overrideKey.isNotBlank()
                val display = if (overridden) {
                    DownloadQuality.fromKey(overrideKey).chipLabel
                } else {
                    "跟随全局（${state.downloadQuality.chipLabel}）"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { activePlatform = platform }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = label,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = display,
                        fontSize = 13.sp,
                        color = if (overridden) NcmRed else TextSecondary,
                        fontWeight = if (overridden) FontWeight.Medium else FontWeight.Normal,
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = TextTertiary,
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .size(20.dp),
                    )
                }
            }
        }

        SettingsNote(
            icon = Icons.Default.GraphicEq,
            text = "内置直链源（念心 / 酷我官方 / 青听 / AYA / 星海）统一映射到「无损 / 320k / 128k」三档，避免部分平台请求母带直接报错。",
        )
        SettingsFooter("只影响之后新发起的试听与下载；某平台在「自动」下经常先失败再降档时，单独定一档能明显提速。")
    }

    if (activePlatform != null) {
        val platform = activePlatform!!
        val label = QUALITY_PLATFORM_LABELS.firstOrNull { it.first == platform }?.second ?: platform
        val current = state.platformQualities[platform].orEmpty()
        ModalBottomSheet(
            onDismissRequest = { activePlatform = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = AppSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp),
            ) {
                Text(
                    text = "$label · 下载音质",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
                QUALITY_OPTIONS.forEachIndexed { idx, key ->
                    if (idx > 0) HorizontalDivider(color = DividerColor)
                    val selected = key == current
                    val title = if (key.isBlank()) "跟随全局（${state.downloadQuality.chipLabel}）"
                    else DownloadQuality.fromKey(key).label
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                viewModel.setPlatformQuality(platform, key)
                                activePlatform = null
                            }
                            .padding(vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = title,
                            fontSize = 15.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) NcmRed else TextPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        if (selected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = NcmRed,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 试听音质可选项：null = 跟随下载音质 */
private val PREVIEW_QUALITY_OPTIONS: List<DownloadQuality?> =
    listOf(null) + DownloadQuality.entries

/** 平台键 → 中文名（和 DownloadRepository.platformOf 对齐） */
private val QUALITY_PLATFORM_LABELS: List<Pair<String, String>> = SettingsRepository.PLATFORMS.map { platform ->
    platform to when (platform) {
        "wy" -> "网易云"
        "tx" -> "QQ音乐"
        "kw" -> "酷我"
        "kg" -> "酷狗"
        "qs" -> "汽水"
        else -> platform
    }
}

/** 空串 = 跟随全局，后面跟四档 */
private val QUALITY_OPTIONS: List<String> = listOf("") + DownloadQuality.entries.map { it.name }

/** 推荐的文件名：aimusic-settings-20261026-1405.json */
private fun configFileName(): String {
    val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
        .format(java.util.Date())
    return "aimusic-settings-$stamp.json"
}

private fun toast(context: android.content.Context, text: String, long: Boolean = false) {
    android.widget.Toast.makeText(
        context,
        text,
        if (long) android.widget.Toast.LENGTH_LONG else android.widget.Toast.LENGTH_SHORT,
    ).show()
}

