package com.aimusic.player.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aimusic.player.data.local.MediaStoreScanner
import com.aimusic.player.data.remote.MusicProvider
import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.remote.NcmApi
import com.aimusic.player.data.remote.QingTingGateway
import com.aimusic.player.data.remote.SongCandidate
import com.aimusic.player.data.remote.custom.CustomSourcePresets
import com.aimusic.player.data.repository.AccentColor
import com.aimusic.player.data.repository.BuiltInSource
import com.aimusic.player.data.repository.CustomSourceRepository
import com.aimusic.player.data.repository.DownloadQuality
import com.aimusic.player.data.repository.DownloadRepository
import com.aimusic.player.data.repository.SettingsBundle
import com.aimusic.player.data.repository.SettingsRepository
import com.aimusic.player.data.repository.PlayerStyle
import com.aimusic.player.data.repository.SourceBinding
import com.aimusic.player.data.repository.SourceEntry
import com.aimusic.player.data.repository.SourceLibrary
import com.aimusic.player.data.repository.SourcePoolItem
import com.aimusic.player.ui.library.SortType
import com.aimusic.player.ui.theme.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI

/** 音源检测里单个平台的状态 */
enum class ProbeStatus { PENDING, RUNNING, OK, FAIL }

/** 检测音源时每个平台搜的那首歌（和「音源自检」页保持一致） */
private const val CHECK_KEYWORD = "晴天"

/** 一个音源平台（wy / tx / kw / kg）的检测结果 */
data class SourceProbe(
    val platform: String,
    val label: String,
    val status: ProbeStatus = ProbeStatus.PENDING,
    val detail: String = "",
)

/**
 * 音源检测结果的进程内共享点。
 *
 * 「设置首页」和「音源与音质」是两个导航目的地，各自持有一份 ViewModel；
 * 检测是在音源页发起的，如果结果只留在那边的 ViewModel 里，返回首页就看不见了。
 * 这个仓库只存"最近一次检测"，进程死了就没了——本来也就是一次性信息。
 */
object SourceProbeStore {
    data class Snapshot(
        val probes: List<SourceProbe> = emptyList(),
        val status: String = "",
        val testing: Boolean = false,
        val checkedAtMs: Long = 0L,
    ) {
        val total: Int get() = probes.size
        val okCount: Int get() = probes.count { it.status == ProbeStatus.OK }
        val hasResult: Boolean get() = probes.isNotEmpty()
    }

    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state.asStateFlow()

    fun update(transform: (Snapshot) -> Snapshot) = _state.update(transform)

    fun reset(probes: List<SourceProbe>) {
        _state.value = Snapshot(
            probes = probes,
            status = "正在逐个音源真解析…",
            testing = true,
            checkedAtMs = 0L,
        )
    }
}

data class SettingsUiState(
    val apiBaseUrl: String = NcmApi.DEFAULT_BASE_URL,
    val carLyricEnabled: Boolean = false,
    /** 车载歌词提前量（毫秒）：补偿车机刷新延迟 */
    val carLyricLeadMs: Int = SettingsRepository.DEFAULT_CAR_LYRIC_LEAD_MS,
    val sortType: SortType = SortType.DATE_ADDED,
    val translationEnabled: Boolean = true,
    val autoMatchCover: Boolean = true,
    val musicSource: MusicSource = MusicSource.NETEASE,
    val customSourceUrl: String = CustomSourcePresets.defaultUrl,
    val themeMode: ThemeMode = ThemeMode.DARK,
    /** 主题强调色；DYNAMIC = 跟随当前歌曲封面主色 */
    val accentColor: AccentColor = AccentColor.NCM_RED,
    /** 播放页封面样式：黑胶唱片 / 大圆角封面 */
    val playerStyle: PlayerStyle = PlayerStyle.VINYL,
    val downloadQuality: DownloadQuality = DownloadQuality.AUTO,
    /** null = 试听跟随下载音质 */
    val previewQuality: DownloadQuality? = null,
    /** 按平台单独指定的音质（platform → DownloadQuality.name）；没有的平台跟随全局 */
    val platformQualities: Map<String, String> = emptyMap(),
    /** 勾选的扫描目录，空集 = 全盘 */
    val scanFolders: Set<String> = emptySet(),
    /** MediaStore 里实际出现过的目录，供勾选 */
    val availableFolders: List<String> = emptyList(),
    /** 一次性提示（如地址非法） */
    val toastMessage: String? = null,
    /** 青听网关兜底：平台自己解析不出直链时，再让青听的服务端试一次 */
    val qingtingGatewayEnabled: Boolean = true,
    /** 解析顺序：true = 青听先试、脚本兜底；false = 脚本先试（默认） */
    val gatewayFirst: Boolean = false,
    /** 青听网关当前优先线路 */
    val gatewayPreferredBase: String = QingTingGateway.PRIMARY_BASE,
    /** 两条线路的测速结果（空 = 还没测过） */
    val lineSpeeds: List<QingTingGateway.LineSpeed> = emptyList(),
    val speedTesting: Boolean = false,
    /** 音源库：导入过的脚本（集合），只追加，不影响任何渠道当前的选择 */
    val sourceLibrary: List<SourceEntry> = emptyList(),
    /** 统一音源池（内置直链源 + 自定义 LX 脚本，按优先级排序） */
    val sourcePool: List<SourcePoolItem> = emptyList(),
    /** 每个渠道选的音源（platform → [SourceBinding]）；没有的渠道 = 自动 */
    val platformSources: Map<String, String> = emptyMap(),
    /** 正在加载并导入一个脚本 */
    val importing: Boolean = false,
    /** 正在执行单源测试的音源 id */
    val testingSourceId: String? = null,
    /** 单源测试结果：poolId → (是否成功, 简短说明) */
    val sourceTestResults: Map<String, Pair<Boolean, String>> = emptyMap(),
)

class SettingsViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = SettingsRepository.get(app)
    private val customSource = CustomSourceRepository.get(app)
    private val downloads = DownloadRepository.get(app)

    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            repository.apiBaseUrl.collect { url ->
                _state.value = _state.value.copy(apiBaseUrl = url)
            }
        }
        viewModelScope.launch {
            repository.carLyricEnabled.collect { enabled ->
                _state.value = _state.value.copy(carLyricEnabled = enabled)
            }
        }
        viewModelScope.launch {
            repository.carLyricLeadMs.collect { ms ->
                _state.value = _state.value.copy(carLyricLeadMs = ms)
            }
        }
        viewModelScope.launch {
            repository.sortType.collect { key ->
                _state.value = _state.value.copy(sortType = SortType.fromKey(key))
            }
        }
        viewModelScope.launch {
            repository.translationEnabled.collect { enabled ->
                _state.value = _state.value.copy(translationEnabled = enabled)
            }
        }
        viewModelScope.launch {
            repository.autoMatchCover.collect { enabled ->
                _state.value = _state.value.copy(autoMatchCover = enabled)
            }
        }
        viewModelScope.launch {
            repository.musicSource.collect { key ->
                _state.value = _state.value.copy(musicSource = MusicSource.matchSource(key))
            }
        }
        viewModelScope.launch {
            repository.customSourceUrl.collect { url ->
                _state.value = _state.value.copy(customSourceUrl = url)
            }
        }
        viewModelScope.launch {
            repository.scanFolders.collect { folders ->
                _state.value = _state.value.copy(scanFolders = folders)
            }
        }
        viewModelScope.launch {
            repository.themeMode.collect { key ->
                _state.value = _state.value.copy(themeMode = ThemeMode.fromKey(key))
            }
        }
        viewModelScope.launch {
            repository.accentColor.collect { key ->
                _state.value = _state.value.copy(accentColor = AccentColor.fromKey(key))
            }
        }
        viewModelScope.launch {
            repository.playerStyle.collect { key ->
                _state.value = _state.value.copy(playerStyle = PlayerStyle.fromKey(key))
            }
        }
        viewModelScope.launch {
            repository.downloadQuality.collect { key ->
                _state.value = _state.value.copy(downloadQuality = DownloadQuality.fromKey(key))
            }
        }
        viewModelScope.launch {
            repository.previewQuality.collect { key ->
                _state.value = _state.value.copy(
                    previewQuality = key.trim().takeIf { it.isNotEmpty() }?.let { DownloadQuality.fromKey(it) },
                )
            }
        }
        viewModelScope.launch {
            repository.platformQualities.collect { overrides ->
                _state.value = _state.value.copy(platformQualities = overrides)
            }
        }
        viewModelScope.launch {
            repository.qingtingGatewayEnabled.collect { enabled ->
                _state.value = _state.value.copy(qingtingGatewayEnabled = enabled)
            }
        }
        viewModelScope.launch {
            repository.gatewayFirst.collect { first ->
                _state.value = _state.value.copy(gatewayFirst = first)
            }
        }
        viewModelScope.launch {
            repository.sourceLibrary.collect { library ->
                _state.value = _state.value.copy(sourceLibrary = library)
            }
        }
        viewModelScope.launch {
            repository.sourcePool.collect { pool ->
                _state.value = _state.value.copy(sourcePool = pool)
            }
        }
        viewModelScope.launch {
            repository.platformSources.collect { bindings ->
                _state.value = _state.value.copy(platformSources = bindings)
            }
        }
        _state.value = _state.value.copy(
            gatewayPreferredBase = QingTingGateway.preferredBase(app),
        )
    }

    /**
     * 把一个脚本（多半是「集合」）**追加**进音源库。
     *
     * 只加一个可选项：不改默认脚本、不动任何渠道当前的选择——想让哪个渠道用它，
     * 之后在「渠道音源」里自己挑。导入前先真加载一次：地址填错/脚本失效在这里就能发现，
     * 同时记下它声明了哪些平台，渠道里只会列出它真正支持的。
     */
    fun addSourceToLibrary(url: String, name: String) {
        val target = url.trim()
        if (!SourceLibrary.isHttpUrl(target)) {
            _state.value = _state.value.copy(toastMessage = "地址无效，需以 http:// 或 https:// 开头")
            return
        }
        if (_state.value.importing) return
        viewModelScope.launch {
            _state.value = _state.value.copy(importing = true)
            val status = customSource.test(target)
            if (!status.ok) {
                _state.value = _state.value.copy(
                    importing = false,
                    toastMessage = "没有导入，脚本加载失败：${status.message.take(80)}",
                )
                return@launch
            }
            val message = try {
                val (entry, added) = withContext(NonCancellable) {
                    repository.addSource(target, name, status.platforms)
                }
                val supported = if (entry.platforms.isEmpty()) "没有声明平台" else entry.platforms.joinToString("/")
                if (added) "已加入音源库：${entry.name}（$supported）" else "这个地址已经在音源库里：${entry.name}"
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                "导入失败：${t.message ?: t.javaClass.simpleName}"
            }
            _state.value = _state.value.copy(importing = false, toastMessage = message)
        }
    }

    fun removeSourceFromLibrary(id: String) {
        viewModelScope.launch { withContext(NonCancellable) { repository.removeSource(id) } }
    }

    /** 删除音源池里的自定义脚本（兼容旧版默认脚本和音源库条目） */
    fun removePoolScript(item: SourcePoolItem) {
        if (item.isBuiltIn) return
        viewModelScope.launch {
            withContext(NonCancellable) {
                when {
                    item.libraryId != null -> repository.removeSource(item.libraryId)
                    item.id == SourceBinding.DEFAULT_SCRIPT -> repository.clearDefaultScript()
                }
            }
            _state.value = _state.value.copy(toastMessage = "已删除脚本：${item.name}")
        }
    }

    /** 开关音源池里的某一项 */
    fun setSourceEnabled(poolId: String, enabled: Boolean) {
        viewModelScope.launch {
            withContext(NonCancellable) { repository.setSourceEnabled(poolId, enabled) }
        }
    }

    /** 上移/下移音源优先级 */
    fun moveSource(poolId: String, delta: Int) {
        viewModelScope.launch {
            withContext(NonCancellable) { repository.moveSource(poolId, delta) }
        }
    }

    /** 置顶音源 */
    fun pinSourceToTop(poolId: String) {
        viewModelScope.launch {
            withContext(NonCancellable) { repository.pinSourceToTop(poolId) }
        }
    }

    /** 对音源池中的单个源做一次真实解析测试（选它支持的第一个常规平台） */
    fun testSingleSource(item: SourcePoolItem) {
        if (_state.value.testingSourceId != null) return
        viewModelScope.launch {
            _state.value = _state.value.copy(testingSourceId = item.id)
            val targetSource = CHECKABLE_SOURCES.firstOrNull { item.supports(downloads.platformOf(it)) }
                ?: MusicSource.QQ
            val start = android.os.SystemClock.elapsedRealtime()
            val (ok, detail) = withContext(Dispatchers.IO) {
                val found = runCatching {
                    MusicProvider.of(getApplication(), targetSource).search(CHECK_KEYWORD, limit = 3)
                }.getOrDefault(emptyList())
                if (found.isEmpty()) {
                    false to "${targetSource.label}搜索无结果"
                } else {
                    var lastErr = "解析失败"
                    var hit: String? = null
                    for (candidate in found.take(2)) {
                        val res = downloads.resolveSingleItem(item, targetSource, candidate)
                        val url = res.getOrNull()
                        if (url != null) {
                            val host = runCatching { URI(url).host }.getOrNull().orEmpty().trim()
                            hit = "${targetSource.label}《${candidate.name}》→ ${host.ifBlank { "已出链" }}"
                            break
                        }
                        lastErr = res.exceptionOrNull()?.message?.take(100) ?: lastErr
                    }
                    if (hit != null) {
                        val cost = android.os.SystemClock.elapsedRealtime() - start
                        true to "${cost}ms · $hit"
                    } else {
                        false to lastErr
                    }
                }
            }
            _state.value = _state.value.copy(
                testingSourceId = null,
                sourceTestResults = _state.value.sourceTestResults + (item.id to (ok to detail)),
                toastMessage = if (ok) "${item.name} 可用（$detail）" else "${item.name} 不可用：$detail",
            )
        }
    }

    /** 给一个渠道（wy/tx/kw/kg/qs）选音源；传 [SourceBinding.AUTO] 改回自动 */
    fun setPlatformSource(platform: String, binding: String) {
        viewModelScope.launch { withContext(NonCancellable) { repository.setPlatformSource(platform, binding) } }
    }

    /** 某个渠道当前选的音源，界面显示用 */
    fun bindingLabel(binding: String): String = when {
        binding == SourceBinding.AUTO -> "自动"
        else -> BuiltInSource.fromId(binding)?.title
            ?: _state.value.sourcePool.firstOrNull { it.id == binding }?.name
            ?: SourceBinding.libraryId(binding)
                ?.let { id -> _state.value.sourceLibrary.firstOrNull { it.id == id }?.name }
            ?: "音源已删除"
    }

    /** 某平台在「自动」模式下排第一位的启用音源名，用于行右侧提示（如「自动 · 念心优先」） */
    fun autoLeadingSourceName(platform: String): String? {
        if (platform == "qs") return BuiltInSource.QINGTING.title
        return _state.value.sourcePool.firstOrNull { it.enabled && it.supports(platform) }?.name
    }

    /**
     * 一键检测：对 4 个常规在线渠道（网易云 / QQ / 酷我 / 酷狗）按当前真实配置跑一次解析，
     * 并在结果里标出实际命中的音源。
     */
    fun testChannels() {
        if (SourceProbeStore.state.value.testing) return
        viewModelScope.launch {
            SourceProbeStore.reset(blankProbes().map { it.copy(status = ProbeStatus.RUNNING, detail = "等待检测") })
            var okCount = 0
            val sources = CHECKABLE_SOURCES
            for (source in sources) {
                val platform = downloads.platformOf(source)
                updateProbe(platform) { it.copy(status = ProbeStatus.RUNNING, detail = "检测中…") }
                val (probeStatus, detail) = probePlatform(source, url = null, declared = true)
                if (probeStatus == ProbeStatus.OK) okCount++
                updateProbe(platform) { it.copy(status = probeStatus, detail = detail) }
            }
            SourceProbeStore.update {
                it.copy(
                    testing = false,
                    checkedAtMs = System.currentTimeMillis(),
                    status = if (okCount == sources.size) "${sources.size} 个平台全部可用"
                    else "可用 $okCount / ${sources.size} 个平台",
                )
            }
        }
    }

    /** 列出 MediaStore 里出现过的音频目录（内部存储 / SD 卡上的都会带进来） */
    fun refreshFolders() {
        viewModelScope.launch {
            val folders = withContext(Dispatchers.IO) {
                MediaStoreScanner.availableFolders(getApplication())
            }
            _state.value = _state.value.copy(availableFolders = folders)
        }
    }

    /** 多选；空集即「全盘」 */
    fun setScanFolder(folder: String, selected: Boolean) {
        val next = _state.value.scanFolders.toMutableSet()
        if (selected) next += folder else next -= folder
        viewModelScope.launch { repository.setScanFolders(next) }
    }

    fun setApiBaseUrl(url: String) {
        viewModelScope.launch {
            if (!repository.setApiBaseUrl(url)) {
                _state.value = _state.value.copy(toastMessage = "地址无效，需以 http:// 或 https:// 开头")
            }
        }
    }

    fun consumeToast() {
        _state.value = _state.value.copy(toastMessage = null)
    }

    fun setQingtingGatewayEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setQingtingGatewayEnabled(enabled) }
    }

    fun setGatewayFirst(first: Boolean) {
        viewModelScope.launch { repository.setGatewayFirst(first) }
    }

    /** 三态「来源优先级」：enabled=false 就是「只用脚本」 */
    fun setGatewayMode(enabled: Boolean, gatewayFirst: Boolean) {
        viewModelScope.launch { repository.setGatewayMode(enabled, gatewayFirst) }
    }

    fun setCarLyricEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setCarLyricEnabled(enabled) }
    }

    fun setCarLyricLeadMs(ms: Int) {
        viewModelScope.launch { repository.setCarLyricLeadMs(ms) }
    }

    fun setSortType(type: SortType) {
        viewModelScope.launch { repository.setSortType(type.name) }
    }

    fun setTranslationEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setTranslationEnabled(enabled) }
    }

    fun setAutoMatchCover(enabled: Boolean) {
        viewModelScope.launch { repository.setAutoMatchCover(enabled) }
    }

    fun setMusicSource(source: MusicSource) {
        viewModelScope.launch { repository.setMusicSource(source.name) }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { repository.setThemeMode(mode.name) }
    }

    fun setAccentColor(accent: AccentColor) {
        viewModelScope.launch { repository.setAccentColor(accent.name) }
    }

    fun setPlayerStyle(style: PlayerStyle) {
        viewModelScope.launch { repository.setPlayerStyle(style.name) }
    }

    fun setDownloadQuality(quality: DownloadQuality) {
        viewModelScope.launch { repository.setDownloadQuality(quality.name) }
    }

    /** 试听音质；传 null 表示试听改回「跟随下载音质」 */
    fun setPreviewQuality(quality: DownloadQuality?) {
        viewModelScope.launch { repository.setPreviewQuality(quality?.name ?: "") }
    }

    /** 某个平台单独选音质；传空串表示该平台改回「跟随全局」 */
    fun setPlatformQuality(platform: String, qualityName: String) {
        viewModelScope.launch { repository.setPlatformQuality(platform, qualityName) }
    }

    /**
     * 导出配置文件（纯设置，不含曲库）。
     *
     * 走 `suspend` 而不是在 ViewModel 里直接写文件：文件位置由界面用 SAF 让用户自己挑，
     * ViewModel 只负责把内容拼出来。
     */
    suspend fun exportSettingsJson(): String =
        SettingsBundle.encode(repository.exportBundle(appVersionName()))

    /** 导入配置文件，返回实际改动了多少项 */
    suspend fun importSettingsJson(text: String): Int =
        repository.importBundle(SettingsBundle.decode(text))

    private fun appVersionName(): String? = runCatching {
        val app = getApplication<Application>()
        @Suppress("DEPRECATION")
        app.packageManager.getPackageInfo(app.packageName, 0).versionName
    }.getOrNull()

    /** 首启引导走完（或跳过）：之后不再弹 */
    fun finishOnboarding() {
        viewModelScope.launch { repository.setOnboardingDone(true) }
    }

    /**
     * 保存音源地址。
     *
     * 写盘用 [NonCancellable] 包着：用户点完「保存」往往立刻返回上一级，
     * 页面销毁会取消 viewModelScope，普通写法在这里可能直接被取消、什么都没存进去
     * （表现就是「每次重启都没变」）。
     */
    fun setCustomSourceUrl(url: String) {
        val target = url.trim()
        if (target.isBlank()) {
            _state.value = _state.value.copy(toastMessage = "地址不能为空")
            return
        }
        viewModelScope.launch {
            try {
                withContext(NonCancellable) { repository.setCustomSourceUrl(target) }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                SourceProbeStore.update {
                    it.copy(status = "保存失败：${t.message ?: t.javaClass.simpleName}", testing = false)
                }
                return@launch
            }
            // 保存成功要留着检测结果、并明确告诉用户「现在生效了」，否则一片安静像是没反应
            SourceProbeStore.update {
                it.copy(status = "已保存：之后下载 / 试听都用这个地址")
            }
            _state.value = _state.value.copy(toastMessage = "音源地址已保存")
        }
    }

    /** 每个常规可直链下载的渠道一个待检测格子（汽水为加密流，不计入失败） */
    private fun blankProbes(): List<SourceProbe> =
        CHECKABLE_SOURCES.map { source ->
            SourceProbe(platform = downloads.platformOf(source), label = source.label)
        }

    private fun updateProbe(platform: String, transform: (SourceProbe) -> SourceProbe) {
        SourceProbeStore.update { snapshot ->
            snapshot.copy(
                probes = snapshot.probes.map { if (it.platform == platform) transform(it) else it },
            )
        }
    }

    /**
     * 检测音源：先把脚本加载一遍（地址填错/脚本失效在这里就会失败），
     * 再拿 4 个平台各搜一首歌、真解析一次直链 —— 4 格全绿才算这个地址能用。
     */
    fun testCustomSource(url: String) {
        if (SourceProbeStore.state.value.testing) return
        val target = url.trim()
        if (target.isBlank()) {
            _state.value = _state.value.copy(toastMessage = "先填音源地址再检测")
            return
        }
        viewModelScope.launch {
            SourceProbeStore.reset(
                blankProbes().map { it.copy(status = ProbeStatus.RUNNING, detail = "等待脚本加载") },
            )
            SourceProbeStore.update { it.copy(status = "脚本加载中…") }
            val status = customSource.test(target)
            if (!status.ok) {
                SourceProbeStore.update {
                    it.copy(
                        testing = false,
                        checkedAtMs = System.currentTimeMillis(),
                        status = "脚本加载失败：${status.message}",
                        probes = it.probes.map { probe ->
                            probe.copy(status = ProbeStatus.FAIL, detail = "脚本没加载起来，4 个音源都无法验证")
                        },
                    )
                }
                return@launch
            }

            val declared = status.platforms
            SourceProbeStore.update {
                it.copy(
                    status = if (declared.isEmpty()) {
                        "脚本已加载，但没声明任何音源，正在逐个平台真解析…"
                    } else {
                        "脚本已加载（声明支持 ${declared.joinToString(" / ")}），正在逐个音源真解析…"
                    },
                )
            }
            var okCount = 0
            for (source in MusicSource.entries) {
                val platform = downloads.platformOf(source)
                updateProbe(platform) { it.copy(status = ProbeStatus.RUNNING, detail = "检测中…") }
                val (probeStatus, detail) = probePlatform(source, target, platform in declared)
                if (probeStatus == ProbeStatus.OK) okCount++
                updateProbe(platform) { it.copy(status = probeStatus, detail = detail) }
            }
            val total = MusicSource.entries.size
            // 检测通过就直接保存：点完「检测」用户就以为生效了，再逼人多点一次「保存」纯属坑
            val alreadyInUse = customSource.currentUrl().trim() == target
            val saved = when {
                alreadyInUse -> true
                okCount > 0 -> runCatching {
                    withContext(NonCancellable) { customSource.setSourceUrl(target) }
                }.isSuccess
                else -> false
            }
            SourceProbeStore.update {
                it.copy(
                    testing = false,
                    checkedAtMs = System.currentTimeMillis(),
                    status = buildString {
                        append(
                            if (okCount == total) "$total 个音源全部可用"
                            else "可用 $okCount / $total 个音源",
                        )
                        when {
                            alreadyInUse -> append("｜这个地址已经在用")
                            saved -> append("｜已自动保存，下载 / 试听就用它")
                            okCount == 0 -> append("｜一个都解析不出来，地址没有保存")
                            else -> append("｜保存失败，再点一次「保存」试试")
                        }
                    },
                )
            }
            if (saved && !alreadyInUse) {
                _state.value = _state.value.copy(toastMessage = "音源地址已自动保存")
            }
        }
    }

    /** 给青听网关的两条线路各发一次真实取票请求，并自动把更快的设为优先线路 */
    fun speedTestGateway() {
        if (_state.value.speedTesting) return
        viewModelScope.launch {
            _state.value = _state.value.copy(speedTesting = true)
            val app = getApplication<Application>()
            val speeds = withContext(Dispatchers.IO) {
                runCatching { QingTingGateway.speedTest(app) }.getOrElse { emptyList() }
            }
            val fastest = speeds.filter { it.ok }.minByOrNull { it.latencyMs }
            if (fastest != null) QingTingGateway.setPreferredBase(app, fastest.base)
            _state.value = _state.value.copy(
                speedTesting = false,
                lineSpeeds = speeds,
                gatewayPreferredBase = QingTingGateway.preferredBase(app),
                toastMessage = when {
                    speeds.isEmpty() -> "测速失败：两条线路都没响应"
                    fastest == null -> "两条线路都不通，检查网络后再试"
                    else -> "已选最快的线路（${fastest.latencyMs}ms）"
                },
            )
        }
    }

    /** 手动指定优先线路（不测速也能选） */
    fun selectGatewayBase(base: String) {
        QingTingGateway.setPreferredBase(getApplication(), base)
        _state.value = _state.value.copy(gatewayPreferredBase = QingTingGateway.preferredBase(getApplication()))
    }

    /**
     * 单个平台：搜一首热门歌 → 真解析一次直链。
     *
     * 前 2 个候选都试（测试歌可能刚好是 VIP / 无版权），两个都解析不出来才算这个平台不可用，
     * 原因取最后一次的 —— 只报一句「失败」是排查不动的。
     */
    private suspend fun probePlatform(
        source: MusicSource,
        /** 要检测的脚本地址；null = 按这个渠道当前选的音源检测（含严格模式） */
        url: String?,
        declared: Boolean,
    ): Pair<ProbeStatus, String> = withContext(Dispatchers.IO) {
        val found: List<SongCandidate> = try {
            MusicProvider.of(getApplication(), source).search(CHECK_KEYWORD, limit = 3)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            return@withContext ProbeStatus.FAIL to
                "搜索失败：${t.message ?: t.javaClass.simpleName}"
        }
        if (found.isEmpty()) {
            return@withContext ProbeStatus.FAIL to "搜索「$CHECK_KEYWORD」没有结果，无法验证"
        }
        var lastError = if (declared) "解析失败" else "解析失败（脚本也没有声明这个平台）"
        for (candidate in found.take(2)) {
            if (url == null) {
                val result = downloads.resolveBoundWithOrigin(source, candidate)
                val pair = result.getOrNull()
                if (pair != null) {
                    val (origin, direct) = pair
                    val host = runCatching { URI(direct).host }.getOrNull().orEmpty().trim()
                    val shown = host.ifBlank { direct.substringBefore('?').takeLast(24) }
                    return@withContext ProbeStatus.OK to "[$origin] 《${candidate.name}》→ $shown"
                }
                lastError = result.exceptionOrNull()?.message
                    ?.take(140)
                    ?.takeIf { it.isNotBlank() }
                    ?: "解析失败"
            } else {
                val result = downloads.resolveForCheck(source, candidate, url)
                val direct = result.getOrNull()
                if (direct != null) {
                    val host = runCatching { URI(direct).host }.getOrNull().orEmpty().trim()
                    val shown = host.ifBlank { direct.substringBefore('?').takeLast(24) }
                    return@withContext ProbeStatus.OK to "《${candidate.name}》→ $shown"
                }
                lastError = result.exceptionOrNull()?.message
                    ?.take(140)
                    ?.takeIf { it.isNotBlank() }
                    ?: "解析失败"
            }
        }
        ProbeStatus.FAIL to lastError
    }

    companion object {
        /** 参与「一键检测」与单源测试的 4 个非加密直链平台 */
        private val CHECKABLE_SOURCES: List<MusicSource> = listOf(
            MusicSource.NETEASE,
            MusicSource.QQ,
            MusicSource.KUWO,
            MusicSource.KUGOU,
        )
    }
}
