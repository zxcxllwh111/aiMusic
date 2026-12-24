package com.aimusic.player.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aimusic.player.data.remote.QingTingGateway
import com.aimusic.player.data.remote.custom.CustomSourcePresets
import com.aimusic.player.data.repository.BuiltInSource
import com.aimusic.player.data.repository.SettingsRepository
import com.aimusic.player.data.repository.SourceBinding
import com.aimusic.player.data.repository.SourcePoolItem
import com.aimusic.player.ui.components.BrandTopBar
import com.aimusic.player.ui.components.RoundIcon
import com.aimusic.player.ui.components.SectionCard
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.AppBorder
import com.aimusic.player.ui.theme.AppSurface
import com.aimusic.player.ui.theme.AppSurfaceHigh
import com.aimusic.player.ui.theme.DividerColor
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.NcmRedSoft
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary

/**
 * 「音源管理」页 —— 统一音源池 + 按平台指定。
 *
 * 布局只有 3 块：
 * 1. 顶部状态卡（已启用概况 + 唯一「一键检测」入口 + 逐平台实测结果）
 * 2. 音源优先级列表（内置直链源 + 自定义 LX 脚本统一开关/排序，点行弹操作抽屉，右上角弹窗导入脚本）
 * 3. 按平台指定（5 行紧凑列表，点行弹窗单选，默认「自动」按优先级顺序回落）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceSettingsScreen(
    onBack: () -> Unit,
    @Suppress("UNUSED_PARAMETER")
    onOpenQuality: () -> Unit = {},
    viewModel: SettingsViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val probeState by SourceProbeStore.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(state.toastMessage) {
        val message = state.toastMessage ?: return@LaunchedEffect
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        viewModel.consumeToast()
    }

    var showImportDialog by remember { mutableStateOf(false) }
    var activeItemId by remember { mutableStateOf<String?>(null) }
    var activePlatform by remember { mutableStateOf<String?>(null) }

    val activeItem = remember(state.sourcePool, activeItemId) {
        activeItemId?.let { id -> state.sourcePool.firstOrNull { it.id == id } }
    }

    Scaffold(
        containerColor = AppBackground,
        topBar = { BrandTopBar(title = "音源管理", onBack = onBack) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            // 1. 顶部状态卡（唯一检测入口）
            SourceOverviewCard(
                pool = state.sourcePool,
                probeState = probeState,
                onTest = { viewModel.testChannels() },
            )

            // 2. 音源优先级列表
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 20.dp, bottom = 6.dp, start = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "音源优先级",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextSecondary,
                    )
                    Text(
                        text = "自动模式从上到下依次尝试已开启的音源 · 点击条目调整顺序",
                        fontSize = 11.sp,
                        color = TextTertiary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                TextButton(onClick = { showImportDialog = true }) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        tint = NcmRed,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "导入脚本",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = NcmRed,
                        modifier = Modifier.padding(start = 2.dp),
                    )
                }
            }

            SectionCard {
                state.sourcePool.forEachIndexed { index, item ->
                    if (index > 0) SettingsRowDivider()
                    val isQingTing = item.builtIn == BuiltInSource.QINGTING
                    val gatewayLineLabel = if (isQingTing) {
                        if (state.gatewayPreferredBase == QingTingGateway.BACKUP_BASE) "备用线路" else "主线路"
                    } else {
                        null
                    }
                    SourcePoolRow(
                        rank = index + 1,
                        item = item,
                        extraTag = gatewayLineLabel,
                        testing = state.testingSourceId == item.id,
                        testResult = state.sourceTestResults[item.id],
                        onClick = { activeItemId = item.id },
                        onToggle = { enabled -> viewModel.setSourceEnabled(item.id, enabled) },
                    )
                }
            }

            // 3. 按平台指定（5 行紧凑列表）
            SettingsGroup(title = "按平台指定") {
                SettingsRepository.PLATFORMS.forEachIndexed { index, platform ->
                    if (index > 0) SettingsRowDivider()
                    val binding = state.platformSources[platform].orEmpty()
                    val isLocked = binding != SourceBinding.AUTO
                    val valueText = if (isLocked) {
                        viewModel.bindingLabel(binding)
                    } else {
                        val lead = viewModel.autoLeadingSourceName(platform)
                        if (lead != null) "自动（$lead）" else "自动（无可用源）"
                    }
                    PlatformBindingRow(
                        title = PLATFORM_TITLES[platform] ?: platform,
                        value = valueText,
                        locked = isLocked,
                        onClick = { activePlatform = platform },
                    )
                }
            }

            SettingsFooter("内置直链源与 LX 脚本均来自第三方服务；某源失效时关闭或下移即可，音质请在「设置 → 音质设置」里调整。")
        }
    }

    // 导入 LX 脚本弹窗（附常用预置一键填入）
    if (showImportDialog) {
        ImportScriptDialog(
            importing = state.importing,
            onDismiss = { showImportDialog = false },
            onImport = { url, name ->
                viewModel.addSourceToLibrary(url, name)
                showImportDialog = false
            },
        )
    }

    // 单个音源操作抽屉（排序 / 单源检测 / 青听主备线路测速 / 脚本地址与删除）
    if (activeItem != null) {
        val index = state.sourcePool.indexOfFirst { it.id == activeItem.id }
        SourceActionSheet(
            item = activeItem,
            index = index,
            total = state.sourcePool.size,
            testing = state.testingSourceId == activeItem.id,
            testResult = state.sourceTestResults[activeItem.id],
            gatewayPreferredBase = state.gatewayPreferredBase,
            lineSpeeds = state.lineSpeeds,
            speedTesting = state.speedTesting,
            onDismiss = { activeItemId = null },
            onMoveUp = { viewModel.moveSource(activeItem.id, -1) },
            onMoveDown = { viewModel.moveSource(activeItem.id, 1) },
            onPinTop = {
                viewModel.pinSourceToTop(activeItem.id)
                activeItemId = null
            },
            onTest = { viewModel.testSingleSource(activeItem) },
            onSpeedTestGateway = { viewModel.speedTestGateway() },
            onSelectGatewayBase = { viewModel.selectGatewayBase(it) },
            onCopyUrl = { url ->
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("音源地址", url))
                Toast.makeText(context, "已复制脚本地址", Toast.LENGTH_SHORT).show()
            },
            onDeleteScript = {
                viewModel.removePoolScript(activeItem)
                activeItemId = null
            },
        )
    }

    // 按平台单选音源抽屉
    if (activePlatform != null) {
        val platform = activePlatform!!
        PlatformPickerSheet(
            platform = platform,
            platformLabel = PLATFORM_TITLES[platform] ?: platform,
            pool = state.sourcePool,
            currentBinding = state.platformSources[platform].orEmpty(),
            autoLead = viewModel.autoLeadingSourceName(platform),
            onDismiss = { activePlatform = null },
            onSelect = { binding ->
                viewModel.setPlatformSource(platform, binding)
                activePlatform = null
            },
        )
    }
}

private val ToneOk = Color(0xFF3DDC84)

private val PLATFORM_TITLES = mapOf(
    "wy" to "网易云",
    "tx" to "QQ音乐",
    "kw" to "酷我",
    "kg" to "酷狗",
    "qs" to "汽水音乐",
)

private val PLATFORM_SHORT = mapOf(
    "wy" to "网易",
    "tx" to "QQ",
    "kw" to "酷我",
    "kg" to "酷狗",
    "qs" to "汽水",
)

private fun formatPlatforms(platforms: List<String>): String =
    if (platforms.isEmpty()) "全平台（按脚本声明）"
    else platforms.joinToString(" / ") { PLATFORM_SHORT[it] ?: it }

/** 顶部结论卡：已开音源数 + 检测状态 + 唯一「一键检测」按钮 + 逐平台实测结果 */
@Composable
private fun SourceOverviewCard(
    pool: List<SourcePoolItem>,
    probeState: SourceProbeStore.Snapshot,
    onTest: () -> Unit,
) {
    val enabledCount = pool.count { it.enabled }
    val tone = when {
        !probeState.hasResult -> SettingsTone.NEUTRAL
        probeState.okCount == probeState.total -> SettingsTone.OK
        probeState.okCount == 0 -> SettingsTone.ERROR
        else -> SettingsTone.WARN
    }
    val headline = when {
        probeState.testing -> "正在逐平台检测直链…"
        !probeState.hasResult -> "已开启 $enabledCount / ${pool.size} 个音源 · 尚未检测"
        probeState.okCount == probeState.total -> "${probeState.total} 个平台全部可用 · 已开 $enabledCount 个音源"
        probeState.okCount == 0 -> "全部平台解析失败"
        else -> "${probeState.okCount} / ${probeState.total} 个平台可用 · 已开 $enabledCount 个音源"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp)
            .background(AppSurface, RoundedCornerShape(18.dp))
            .border(1.dp, AppBorder, RoundedCornerShape(18.dp))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(icon = Icons.Default.Link, size = 40)
            Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    text = pool.firstOrNull { it.enabled }?.let { "首选：${it.name}" } ?: "未开启任何音源",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 3.dp),
                ) {
                    SettingsDot(tone)
                    Text(
                        text = headline,
                        fontSize = 12.sp,
                        color = if (tone == SettingsTone.NEUTRAL) TextSecondary else toneColorOf(tone),
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = onTest,
                enabled = !probeState.testing,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NcmRedSoft, contentColor = NcmRed),
            ) {
                Icon(
                    imageVector = if (probeState.testing) Icons.Default.Refresh else Icons.Default.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = if (probeState.testing) "检测中…" else "一键检测",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            if (probeState.checkedAtMs > 0) {
                Text(
                    text = agoText(probeState.checkedAtMs),
                    fontSize = 11.sp,
                    color = TextTertiary,
                )
            }
        }

        if (probeState.probes.isNotEmpty()) {
            HorizontalDivider(color = DividerColor, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
            probeState.probes.forEach { probe -> ProbeRow(probe) }
        }
    }
}

/** 音源池单行：排名序号 + 名称/标签 + 平台覆盖 + 开关 */
@Composable
private fun SourcePoolRow(
    rank: Int,
    item: SourcePoolItem,
    extraTag: String?,
    testing: Boolean,
    testResult: Pair<Boolean, String>?,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .alpha(if (item.enabled) 1f else 0.55f)
            .padding(start = 16.dp, end = 12.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .background(
                    color = if (item.enabled) NcmRedSoft else AppSurfaceHigh,
                    shape = RoundedCornerShape(8.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (testing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = NcmRed,
                )
            } else {
                Text(
                    text = "$rank",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (item.enabled) NcmRed else TextTertiary,
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp, end = 8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = item.name,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                SettingsBadge(
                    text = if (item.isBuiltIn) "内置" else "脚本",
                    tone = if (item.isBuiltIn) SettingsTone.OK else SettingsTone.NEUTRAL,
                )
                if (extraTag != null) {
                    SettingsBadge(text = extraTag, tone = SettingsTone.NEUTRAL)
                }
            }
            Text(
                text = formatPlatforms(item.platforms),
                fontSize = 12.sp,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
            if (testResult != null) {
                Text(
                    text = testResult.second,
                    fontSize = 11.sp,
                    color = if (testResult.first) ToneOk else NcmRed,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Switch(
            checked = item.enabled,
            onCheckedChange = onToggle,
            colors = SwitchDefaults.colors(checkedTrackColor = NcmRed),
        )
    }
}

/** 按平台指定的紧凑行 */
@Composable
private fun PlatformBindingRow(
    title: String,
    value: String,
    locked: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = TextPrimary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            fontSize = 13.sp,
            color = if (locked) NcmRed else TextSecondary,
            fontWeight = if (locked) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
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

/** 单个音源的操作底部抽屉 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourceActionSheet(
    item: SourcePoolItem,
    index: Int,
    total: Int,
    testing: Boolean,
    testResult: Pair<Boolean, String>?,
    gatewayPreferredBase: String,
    lineSpeeds: List<QingTingGateway.LineSpeed>,
    speedTesting: Boolean,
    onDismiss: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onPinTop: () -> Unit,
    onTest: () -> Unit,
    onSpeedTestGateway: () -> Unit,
    onSelectGatewayBase: (String) -> Unit,
    onCopyUrl: (String) -> Unit,
    onDeleteScript: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                    )
                    Text(
                        text = "${item.subtitle} · ${formatPlatforms(item.platforms)}",
                        fontSize = 12.sp,
                        color = TextSecondary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                SettingsBadge(
                    text = if (item.enabled) "已开启" else "已关闭",
                    tone = if (item.enabled) SettingsTone.OK else SettingsTone.NEUTRAL,
                )
            }

            if (testResult != null) {
                Text(
                    text = testResult.second,
                    fontSize = 12.sp,
                    color = if (testResult.first) ToneOk else NcmRed,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 优先级调整按钮组
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SheetActionChip(
                    icon = Icons.Default.ArrowUpward,
                    label = "上移",
                    enabled = index > 0,
                    onClick = onMoveUp,
                    modifier = Modifier.weight(1f),
                )
                SheetActionChip(
                    icon = Icons.Default.ArrowDownward,
                    label = "下移",
                    enabled = index in 0 until total - 1,
                    onClick = onMoveDown,
                    modifier = Modifier.weight(1f),
                )
                SheetActionChip(
                    icon = Icons.Default.VerticalAlignTop,
                    label = "置顶",
                    enabled = index > 0,
                    onClick = onPinTop,
                    modifier = Modifier.weight(1f),
                )
                SheetActionChip(
                    icon = Icons.Default.PlayArrow,
                    label = if (testing) "测中" else "测试",
                    enabled = !testing,
                    onClick = onTest,
                    modifier = Modifier.weight(1f),
                )
            }

            // 青听网关专属：主备线路切换与测速
            if (item.builtIn == BuiltInSource.QINGTING) {
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "青听线路",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(enabled = !speedTesting, onClick = onSpeedTestGateway) {
                        if (speedTesting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 2.dp,
                                color = NcmRed,
                            )
                            Text("测速中…", fontSize = 12.sp, color = TextSecondary, modifier = Modifier.padding(start = 6.dp))
                        } else {
                            Icon(
                                imageVector = Icons.Default.Speed,
                                contentDescription = null,
                                tint = NcmRed,
                                modifier = Modifier.size(15.dp),
                            )
                            Text("测速", fontSize = 12.sp, color = NcmRed, modifier = Modifier.padding(start = 4.dp))
                        }
                    }
                }
                LineRow(
                    base = QingTingGateway.PRIMARY_BASE,
                    name = "主线路",
                    preferred = gatewayPreferredBase == QingTingGateway.PRIMARY_BASE,
                    speed = lineSpeeds.firstOrNull { it.base == QingTingGateway.PRIMARY_BASE },
                    onSelect = { onSelectGatewayBase(QingTingGateway.PRIMARY_BASE) },
                    modifier = Modifier.padding(top = 4.dp),
                )
                LineRow(
                    base = QingTingGateway.BACKUP_BASE,
                    name = "备用线路",
                    preferred = gatewayPreferredBase == QingTingGateway.BACKUP_BASE,
                    speed = lineSpeeds.firstOrNull { it.base == QingTingGateway.BACKUP_BASE },
                    onSelect = { onSelectGatewayBase(QingTingGateway.BACKUP_BASE) },
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            // 自定义 LX 脚本专属：复制地址 & 删除
            if (!item.isBuiltIn && !item.scriptUrl.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = item.scriptUrl,
                    fontSize = 11.sp,
                    color = TextTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AppSurfaceHigh, RoundedCornerShape(10.dp))
                        .padding(10.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SheetActionChip(
                        icon = Icons.Default.ContentCopy,
                        label = "复制地址",
                        enabled = true,
                        onClick = { onCopyUrl(item.scriptUrl) },
                        modifier = Modifier.weight(1f),
                    )
                    SheetActionChip(
                        icon = Icons.Default.DeleteOutline,
                        label = "删除脚本",
                        enabled = true,
                        danger = true,
                        onClick = onDeleteScript,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetActionChip(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
) {
    val contentColor = when {
        !enabled -> TextTertiary
        danger -> NcmRed
        else -> TextPrimary
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (danger) NcmRedSoft else AppSurfaceHigh)
            .border(1.dp, if (danger) NcmRed.copy(alpha = 0.35f) else AppBorder, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            fontSize = 11.sp,
            color = contentColor,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** 按平台单选音源抽屉 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlatformPickerSheet(
    platform: String,
    platformLabel: String,
    pool: List<SourcePoolItem>,
    currentBinding: String,
    autoLead: String?,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val candidates = remember(pool, platform) {
        pool.filter { it.supports(platform) }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
                text = "$platformLabel · 选择音源",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary,
            )
            Text(
                text = "选「自动」按优先级依次回落；选具体音源则只用它，失败不自动换源。",
                fontSize = 12.sp,
                color = TextSecondary,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            PickerOptionRow(
                title = "自动（推荐）",
                subtitle = autoLead?.let { "当前优先使用：$it" } ?: "当前没有开启的支持源",
                selected = currentBinding == SourceBinding.AUTO,
                onClick = { onSelect(SourceBinding.AUTO) },
            )
            candidates.forEach { item ->
                HorizontalDivider(color = DividerColor)
                PickerOptionRow(
                    title = item.name,
                    subtitle = if (item.enabled) item.subtitle else "${item.subtitle} · 列表中已关闭（锁定时仍生效）",
                    selected = currentBinding == item.id,
                    onClick = { onSelect(item.id) },
                )
            }
        }
    }
}

@Composable
private fun PickerOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) NcmRed else TextPrimary,
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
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

/** 导入 LX 脚本弹窗（含常用预置一键填入） */
@Composable
private fun ImportScriptDialog(
    importing: Boolean,
    onDismiss: () -> Unit,
    onImport: (url: String, name: String) -> Unit,
) {
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    val presets = remember { CustomSourcePresets.all.filterNot { it.id == "sixyin" }.take(5) }

    AlertDialog(
        onDismissRequest = { if (!importing) onDismiss() },
        containerColor = AppSurface,
        title = {
            Text("导入 LX 音源脚本", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    textStyle = TextStyle(fontSize = 13.sp),
                    placeholder = { Text("https://…/latest.js", fontSize = 13.sp) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NcmRed,
                        unfocusedBorderColor = AppBorder,
                        cursorColor = NcmRed,
                    ),
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    textStyle = TextStyle(fontSize = 13.sp),
                    placeholder = { Text("名称（选填，默认自动识别）", fontSize = 13.sp) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NcmRed,
                        unfocusedBorderColor = AppBorder,
                        cursorColor = NcmRed,
                    ),
                )
                Text(
                    text = "快捷预置（点一下自动填入）",
                    fontSize = 11.sp,
                    color = TextTertiary,
                    modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
                )
                presets.forEach { preset ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                url = preset.url
                                name = preset.name
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = preset.name,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = TextPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        if (preset.platforms.isNotBlank()) {
                            Text(
                                text = preset.platforms,
                                fontSize = 11.sp,
                                color = TextTertiary,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = url.isNotBlank() && !importing,
                onClick = { onImport(url, name) },
            ) {
                if (importing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = NcmRed,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("校验中…", color = TextSecondary)
                } else {
                    Text("导入", color = NcmRed, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !importing, onClick = onDismiss) {
                Text("取消", color = TextSecondary)
            }
        },
    )
}

@Composable
private fun toneColorOf(tone: SettingsTone): Color = when (tone) {
    SettingsTone.OK -> ToneOk
    SettingsTone.WARN -> Color(0xFFE0A33E)
    SettingsTone.ERROR -> NcmRed
    SettingsTone.NEUTRAL -> TextTertiary
}

private fun agoText(atMs: Long): String {
    val diff = (System.currentTimeMillis() - atMs).coerceAtLeast(0L)
    val minutes = diff / 60_000
    return when {
        minutes < 1 -> "刚刚"
        minutes < 60 -> "${minutes} 分钟前"
        else -> "${minutes / 60} 小时前"
    }
}

private fun hostOf(url: String): String =
    runCatching { java.net.URI(url.trim()).host }.getOrNull().orEmpty()

/** 一条服务线路：状态灯 + 名字 + 域名 + 延迟，点一下切到这条线路 */
@Composable
private fun LineRow(
    base: String,
    name: String,
    preferred: Boolean,
    speed: QingTingGateway.LineSpeed?,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tone = when {
        speed == null -> SettingsTone.NEUTRAL
        speed.ok -> SettingsTone.OK
        else -> SettingsTone.ERROR
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(AppSurfaceHigh, RoundedCornerShape(12.dp))
            .border(
                width = 1.dp,
                color = if (preferred) NcmRed.copy(alpha = 0.5f) else AppBorder,
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsDot(tone)
        Column(modifier = Modifier.weight(1f).padding(start = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = name,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary,
                )
                if (preferred) {
                    SettingsBadge(
                        text = "当前",
                        tone = SettingsTone.OK,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
            Text(
                text = hostOf(base),
                fontSize = 11.sp,
                color = TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when {
            speed == null -> Text("未测速", fontSize = 11.sp, color = TextTertiary)
            speed.ok -> SettingsBadge(text = "${speed.latencyMs}ms", tone = SettingsTone.OK)
            else -> SettingsBadge(text = "不可用", tone = SettingsTone.ERROR)
        }
    }
}

/** 一个平台一行：可用（附命中的音源和域名）／不可用（附原因） */
@Composable
private fun ProbeRow(probe: SourceProbe) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProbeBadge(probe.status)
        Column(modifier = Modifier.weight(1f).padding(start = 10.dp)) {
            Text(
                text = probe.label,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = TextPrimary,
            )
            if (probe.detail.isNotBlank()) {
                Text(
                    text = probe.detail,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = if (probe.status == ProbeStatus.FAIL) NcmRed else TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
        }
    }
}

@Composable
private fun ProbeBadge(status: ProbeStatus) {
    val bg = when (status) {
        ProbeStatus.OK -> ToneOk.copy(alpha = 0.16f)
        ProbeStatus.FAIL -> NcmRed.copy(alpha = 0.16f)
        ProbeStatus.RUNNING -> NcmRedSoft
        ProbeStatus.PENDING -> AppSurfaceHigh
    }
    val fg = when (status) {
        ProbeStatus.OK -> ToneOk
        ProbeStatus.FAIL -> NcmRed
        ProbeStatus.RUNNING -> NcmRed
        ProbeStatus.PENDING -> TextTertiary
    }
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        when (status) {
            ProbeStatus.RUNNING -> CircularProgressIndicator(
                modifier = Modifier.size(12.dp),
                strokeWidth = 2.dp,
                color = fg,
            )
            ProbeStatus.OK -> Text("✓", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = fg)
            ProbeStatus.FAIL -> Text("✕", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = fg)
            ProbeStatus.PENDING -> Text("·", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = fg)
        }
    }
}
