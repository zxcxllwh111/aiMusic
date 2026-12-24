package com.aimusic.player.data.repository

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aimusic.player.data.remote.NcmApi
import com.aimusic.player.data.remote.QingTingGateway
import com.aimusic.player.data.remote.custom.CustomSourcePresets
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "settings")

/**
 * 下载音质：对应自定义音源脚本（LX）的 quality 参数。
 *
 * AUTO 会从高到低试——后端不支持高音质时自动退回低音质（原来的固定行为）；
 * 选具体的档位就只试那一档，失败了不再降级（用户明确要 320k 时别偷偷给 128k）。
 *
 * 无损档的键名是 `flac`，LX 脚本直接用，青听网关再映射成它的 `lossless` 档位。
 */
enum class DownloadQuality(val label: String, val qualities: List<String>) {
    AUTO("自动（无损 → 320k → 128k）", listOf("flac", "320k", "128k")),
    LOSSLESS("无损 FLAC", listOf("flac")),
    HIGH("320k", listOf("320k")),
    LOW("128k", listOf("128k")),
    ;

    /**
     * 胶囊用的短标签：[label] 里带箭头说明（"自动（无损 → 320k → 128k）"），
     * 横排胶囊放不下会把后面的档位挤出屏幕，所以另给一个短名字。
     */
    val chipLabel: String
        get() = when (this) {
            AUTO -> "自动"
            LOSSLESS -> "无损"
            HIGH -> "320k"
            LOW -> "128k"
        }

    companion object {
        fun fromKey(key: String?): DownloadQuality =
            entries.firstOrNull { it.name == key } ?: AUTO
    }
}

/**
 * 解析直链的用途，决定吃哪一档音质：
 * - [DOWNLOAD]：下载（含「边听边缓存」的落地文件），可按平台单独定档位；
 * - [PREVIEW]：试听 / 在线播放 / 车机播歌，走一个**全局**的试听档位（留空 = 跟随下载音质）。
 *
 * 分两个用途是因为代价不一样：试听是流式的，一次拉几十秒；下载是整首落地。
 * 同一个人完全可能「下载存无损、试听只要 320k 省流量」。
 */
enum class QualityPurpose { PREVIEW, DOWNLOAD }

/**
 * 主题强调色：界面上品牌红那一组点缀色换成哪种色相。
 *
 * 这里只管「选了哪一档」的键名和显示名；每个档位在深色/亮色下的具体色值属于主题层
 * （`ui.theme`），数据层不反向依赖 UI。持久化和配置文件里写的都是 [name]。
 */
enum class AccentColor(val label: String) {
    /** 默认档：保持原有观感 */
    NCM_RED("经典红"),
    OCEAN_BLUE("海洋蓝"),
    FOREST_GREEN("森林绿"),
    AMBER_GOLD("琥珀金"),
    VIOLET("紫罗兰"),
    /** 跟随封面：取当前播放歌曲封面的主色；没有封面时落回 [NCM_RED] */
    DYNAMIC("跟随封面"),
    ;

    companion object {
        /** 不认识的键（更老的版本、手改过的配置）落回默认档，不抛异常 */
        fun fromKey(key: String?): AccentColor =
            entries.firstOrNull { it.name == key } ?: NCM_RED
    }
}

/**
 * 播放页封面样式：黑胶（封面嵌在旋转的唱片里，默认，保持原有观感）或大圆角封面。
 * 只影响播放页/歌词页的观感，两种样式都是沉浸式深色、不随全局亮色主题变白。
 */
enum class PlayerStyle(val label: String) {
    VINYL("黑胶唱片"),
    COVER("大圆角封面"),
    ;

    companion object {
        /** 不认识的键（更老的版本、手改过的配置）落回默认档，不抛异常 */
        fun fromKey(key: String?): PlayerStyle =
            entries.firstOrNull { it.name == key } ?: VINYL
    }
}

/**
 * 设置存储（DataStore）：API 地址、车载歌词开关、排序偏好
 */
class SettingsRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val dataStore = context.applicationContext.settingsDataStore
    val apiBaseUrl: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_API_BASE_URL] ?: NcmApi.DEFAULT_BASE_URL
    }

    val carLyricEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_CAR_LYRIC] ?: false // 默认关
    }

    /**
     * 车载歌词提前量（毫秒）。
     *
     * 车机拿到新标题后要等自己的属性轮询才刷新（实测 1~2 秒），
     * 所以歌词要提前推送。默认 800ms，可按车机实际延迟微调。
     */
    val carLyricLeadMs: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_CAR_LYRIC_LEAD_MS] ?: DEFAULT_CAR_LYRIC_LEAD_MS
    }

    val sortType: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_SORT_TYPE] ?: "DATE_ADDED"
    }

    val translationEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_TRANSLATION] ?: true
    }

    /** 播放时若完全没有封面（含内嵌/系统缩略图），自动联网匹配第一张 */
    val autoMatchCover: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_AUTO_MATCH_COVER] ?: true
    }

    /** 歌词/封面搜索的默认音源 */
    val musicSource: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_MUSIC_SOURCE] ?: "NETEASE"
    }

    /** 自定义音源脚本地址（LX 格式），默认指向聚合源的 ghproxy 镜像 */
    val customSourceUrl: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_CUSTOM_SOURCE_URL] ?: CustomSourcePresets.defaultUrl
    }

    /**
     * 音源库：用户导入过的 LX 脚本（多半是「集合」）。
     *
     * 导入只往这里**追加**，不动默认脚本、也不动任何渠道的当前选择；
     * 每个渠道用哪一项由 [platformSources] 决定。
     */
    val sourceLibrary: Flow<List<SourceEntry>> = dataStore.data.map { prefs ->
        SourceLibrary.decode(prefs[KEY_SOURCE_LIBRARY])
    }

    /**
     * 每个渠道（wy/tx/kw/kg/qs）选的音源，见 [SourceBinding]。
     * 只放用户改过的渠道；没有的渠道就是「自动」。
     */
    val platformSources: Flow<Map<String, String>> = dataStore.data.map { prefs ->
        readPlatformSources(prefs)
    }

    /**
     * 统一音源池：内置直链源 + 自定义 LX 脚本，按用户保存的顺序与开关组装。
     *
     * 兼容迁移：如果老用户之前关闭过青听网关，且还没写过新版开关集合，自动把青听网关标为关闭。
     */
    val sourcePool: Flow<List<SourcePoolItem>> = dataStore.data.map { prefs ->
        val library = SourceLibrary.decode(prefs[KEY_SOURCE_LIBRARY])
        val defaultUrl = prefs[KEY_CUSTOM_SOURCE_URL] ?: CustomSourcePresets.defaultUrl
        val order = readSourceOrder(prefs)
        val disabled = readDisabledSources(prefs)
        SourcePool.assemble(
            library = library,
            defaultScriptUrl = defaultUrl,
            savedOrder = order,
            disabledIds = disabled,
        )
    }

    /**
     * 曲库扫描/监听的目录白名单（相对路径，如 `Music/爱音乐`）。
     * **空集 = 不限制**，扫描全部目录。
     */
    val scanFolders: Flow<Set<String>> = dataStore.data.map { prefs ->
        prefs[KEY_SCAN_FOLDERS].orEmpty()
    }

    val playMode: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_PLAY_MODE] ?: "LIST_LOOP"
    }

    /**
     * 主题档位键名（[THEME_MODE_KEYS] 之一）：SYSTEM（跟随系统）/ DARK（默认，保持原有观感）/
     * OLED（纯黑）/ LIGHT。枚举和显示名在 `ui.theme.ThemeMode`，这里原样透传。
     */
    val themeMode: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_THEME_MODE] ?: "DARK"
    }

    /** 主题强调色键名（[AccentColor.name]）；默认经典红，保持原有观感 */
    val accentColor: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_ACCENT_COLOR] ?: AccentColor.NCM_RED.name
    }

    /** 播放页封面样式键名（[PlayerStyle.name]）；默认黑胶 */
    val playerStyle: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_PLAYER_STYLE] ?: PlayerStyle.VINYL.name
    }

    /** 在线下载音质（见 [DownloadQuality]） */
    val downloadQuality: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_DOWNLOAD_QUALITY] ?: DownloadQuality.AUTO.name
    }

    /**
     * 试听 / 在线播放的音质（见 [DownloadQuality]）。
     *
     * 空串 = 「跟随下载音质」，这是默认值——升级上来的用户行为保持不变。
     * 非空时**压过**按平台设置：试听只有一个总档位，不按平台拆。
     */
    val previewQuality: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_PREVIEW_QUALITY]?.trim().orEmpty()
    }

    /**
     * 按平台单独指定的音质：platform（wy/tx/kw/kg/th）→ [DownloadQuality.name]。
     *
     * 空 map 里的平台就是「跟随全局」——所以这里只放用户真正改过的平台，
     * 剩下的一律回落到 [downloadQuality]。
     */
    val platformQualities: Flow<Map<String, String>> = dataStore.data.map { prefs ->
        PLATFORMS.mapNotNull { platform ->
            prefs[platformQualityKey(platform)]
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { platform to it }
        }.toMap()
    }

    /**
     * 是否允许「青听网关」作为最后一级直链兜底。
     *
     * 它是第三方服务器（签名 + 匿名票据），能补上六平台多档音质，
     * 但也可能随时改协议或关停；关掉之后解析链路完全回到自建状态。
     */
    val qingtingGatewayEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_QINGTING_GATEWAY] ?: true
    }

    /**
     * 解析顺序（只在 [qingtingGatewayEnabled] 打开时才有意义）：
     * `false` = 先跑自己的聚合脚本、脚本解析不出来才问青听（默认）；
     * `true`  = 先问青听，青听拿不到再退回脚本。
     */
    val gatewayFirst: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_GATEWAY_FIRST] ?: false
    }

    /** 首启引导是否已经走完（走完就不再弹） */
    val onboardingDone: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_ONBOARDING_DONE] ?: false
    }

    /**
     * 候选层（歌词候选 / 匹配封面页）上次手动选的音源。
     * 空串 = 跟随 [musicSource]；手动切过一次之后，下次进候选层直接用它。
     */
    val candidateSource: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_CANDIDATE_SOURCE] ?: ""
    }

    /** 候选层用的音源：优先上次手动选的，没选过就跟随默认音源 */
    suspend fun resolvedCandidateSource(): String {
        val remembered = candidateSource.first()
        return remembered.ifBlank { musicSource.first() }
    }

    /**
     * 保存 API 地址。非法值直接拒绝（返回 false），避免存进去后在请求阶段抛异常、
     * 被上层当成「镜像不可用」而误触发熔断。空串表示恢复默认。
     */
    suspend fun setApiBaseUrl(url: String): Boolean {
        val normalized = url.trim()
        if (normalized.isNotEmpty() && !isValidHttpUrl(normalized)) return false
        dataStore.edit { it[KEY_API_BASE_URL] = normalized }
        return true
    }

    suspend fun setCarLyricEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_CAR_LYRIC] = enabled }
    }

    suspend fun setCarLyricLeadMs(ms: Int) {
        dataStore.edit { it[KEY_CAR_LYRIC_LEAD_MS] = ms.coerceIn(MIN_CAR_LYRIC_LEAD_MS, MAX_CAR_LYRIC_LEAD_MS) }
    }

    suspend fun setSortType(value: String) {
        dataStore.edit { it[KEY_SORT_TYPE] = value }
    }

    suspend fun setTranslationEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_TRANSLATION] = enabled }
    }

    suspend fun setAutoMatchCover(enabled: Boolean) {
        dataStore.edit { it[KEY_AUTO_MATCH_COVER] = enabled }
    }

    suspend fun setMusicSource(value: String) {
        dataStore.edit { it[KEY_MUSIC_SOURCE] = value }
    }

    suspend fun setCustomSourceUrl(url: String) {
        dataStore.edit { it[KEY_CUSTOM_SOURCE_URL] = url.trim() }
    }

    /**
     * 往音源库**追加**一项，返回 (最终那一项, 是不是新加的)。
     *
     * 地址已经在库里就不重复加：只在原来不知道支持哪些平台时补上 [platforms]，
     * 其余（名字、id、渠道绑定）都不动。
     */
    suspend fun addSource(url: String, name: String, platforms: List<String>): Pair<SourceEntry, Boolean> {
        val target = url.trim()
        var result: Pair<SourceEntry, Boolean>? = null
        dataStore.edit { prefs ->
            val current = SourceLibrary.decode(prefs[KEY_SOURCE_LIBRARY])
            val incoming = SourceEntry(
                id = SourceLibrary.newId(),
                name = name.trim().ifBlank { SourceLibrary.defaultName(target) },
                url = target,
                platforms = platforms,
            )
            val merged = SourceLibrary.merge(current, listOf(incoming))
            prefs[KEY_SOURCE_LIBRARY] = SourceLibrary.encode(merged.library)
            val finalId = merged.idRemap[incoming.id]
            val entry = merged.library.firstOrNull { it.id == finalId }
            if (entry != null) result = entry to (current.none { it.id == entry.id })
        }
        return result ?: throw IllegalArgumentException("音源地址不合法")
    }

    /** 从库里删掉一项，同时把绑定在它身上的渠道改回「自动」（不留悬空绑定） */
    suspend fun removeSource(id: String) {
        dataStore.edit { prefs ->
            val current = SourceLibrary.decode(prefs[KEY_SOURCE_LIBRARY])
            prefs[KEY_SOURCE_LIBRARY] = SourceLibrary.encode(current.filterNot { it.id == id })
            val poolId = SourceBinding.library(id)
            readPlatformSources(prefs).forEach { (platform, binding) ->
                if (SourceBinding.libraryId(binding) == id) prefs.remove(platformSourceKey(platform))
            }
            val nextOrder = readSourceOrder(prefs).filterNot { it == poolId }
            if (nextOrder.isNotEmpty()) prefs[KEY_SOURCE_ORDER] = nextOrder.joinToString(",")
            val disabled = readDisabledSources(prefs) - poolId
            prefs[KEY_DISABLED_SOURCES] = disabled
        }
    }

    /** 移除历史默认脚本（清空 customSourceUrl，避免删不掉） */
    suspend fun clearDefaultScript() {
        dataStore.edit { prefs ->
            prefs[KEY_CUSTOM_SOURCE_URL] = ""
            readPlatformSources(prefs).forEach { (platform, binding) ->
                if (binding == SourceBinding.DEFAULT_SCRIPT) prefs.remove(platformSourceKey(platform))
            }
            val nextOrder = readSourceOrder(prefs).filterNot { it == SourceBinding.DEFAULT_SCRIPT }
            if (nextOrder.isNotEmpty()) prefs[KEY_SOURCE_ORDER] = nextOrder.joinToString(",")
            prefs[KEY_DISABLED_SOURCES] = readDisabledSources(prefs) - SourceBinding.DEFAULT_SCRIPT
        }
    }

    /** 开关音源池中的某一项（同步更新旧版青听网关开关键，保持设置首页与旧逻辑一致） */
    suspend fun setSourceEnabled(poolId: String, enabled: Boolean) {
        dataStore.edit { prefs ->
            val current = readDisabledSources(prefs).toMutableSet()
            if (enabled) current -= poolId else current += poolId
            prefs[KEY_DISABLED_SOURCES] = current
            if (poolId == SourceBinding.GATEWAY) {
                prefs[KEY_QINGTING_GATEWAY] = enabled
            }
        }
    }

    /** 保存音源池的完整优先级顺序 */
    suspend fun setSourceOrder(orderedIds: List<String>) {
        val clean = orderedIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        dataStore.edit { prefs ->
            prefs[KEY_SOURCE_ORDER] = clean.joinToString(",")
        }
    }

    /** 上移/下移/置顶某一项音源 */
    suspend fun moveSource(poolId: String, delta: Int) {
        val current = sourcePool.first().map { it.id }.toMutableList()
        val index = current.indexOf(poolId)
        if (index < 0) return
        val target = (index + delta).coerceIn(0, current.lastIndex)
        if (target == index) return
        current.removeAt(index)
        current.add(target, poolId)
        setSourceOrder(current)
    }

    /** 置顶某一项音源 */
    suspend fun pinSourceToTop(poolId: String) {
        val current = sourcePool.first().map { it.id }.toMutableList()
        val index = current.indexOf(poolId)
        if (index <= 0) return
        current.removeAt(index)
        current.add(0, poolId)
        setSourceOrder(current)
    }

    /** 按统一顺序返回某个平台所有已启用且支持该平台的音源 */
    suspend fun orderedEnabledSourcesFor(platform: String): List<SourcePoolItem> =
        sourcePool.first().filter { it.enabled && it.supports(platform) }

    /** 传 [SourceBinding.AUTO]（空串）表示这个渠道改回「自动」 */
    suspend fun setPlatformSource(platform: String, binding: String) {
        if (platform !in PLATFORMS) return
        dataStore.edit { prefs ->
            if (binding.isBlank()) prefs.remove(platformSourceKey(platform))
            else prefs[platformSourceKey(platform)] = binding
        }
    }

    /** 某个渠道当前的绑定值；没设过就是 [SourceBinding.AUTO] */
    suspend fun platformSourceOf(platform: String): String =
        platformSources.first()[platform].orEmpty()

    suspend fun sourceEntry(id: String): SourceEntry? =
        sourceLibrary.first().firstOrNull { it.id == id }

    /**
     * 备份用：导出所有字符串型设置（主题、默认音源、音质、播放模式、API 地址……）。
     * 目录白名单是 Set 类型，不在这里导出。
     */
    suspend fun snapshot(): Map<String, String> =
        dataStore.data.first().asMap().mapNotNull { (key, value) ->
            (value as? String)?.let { key.name to it }
        }.toMap()

    /** 备份恢复：按原键写回 */
    suspend fun restore(values: Map<String, String>) {
        if (values.isEmpty()) return
        dataStore.edit { prefs ->
            values.forEach { (name, value) -> prefs[stringPreferencesKey(name)] = value }
        }
    }

    /**
     * 导出「配置文件」。
     *
     * 和 [snapshot] 的区别：这里带上布尔/整数/目录白名单/按平台音质/网关优先线路，
     * 也就是换机之后真正需要重新配一遍的全部内容（曲库、分类走 [BackupRepository]）。
     */
    suspend fun exportBundle(appVersion: String? = null): SettingsBundle = SettingsBundle(
        exportedAt = System.currentTimeMillis(),
        appVersion = appVersion,
        apiBaseUrl = apiBaseUrl.first(),
        carLyricEnabled = carLyricEnabled.first(),
        carLyricLeadMs = carLyricLeadMs.first(),
        sortType = sortType.first(),
        translationEnabled = translationEnabled.first(),
        autoMatchCover = autoMatchCover.first(),
        musicSource = musicSource.first(),
        customSourceUrl = customSourceUrl.first(),
        scanFolders = scanFolders.first().sorted(),
        playMode = playMode.first(),
        themeMode = themeMode.first(),
        accentColor = accentColor.first(),
        playerStyle = playerStyle.first(),
        downloadQuality = downloadQuality.first(),
        previewQuality = previewQuality.first().takeIf { it.isNotEmpty() },
        platformQualities = platformQualities.first(),
        qingtingGatewayEnabled = qingtingGatewayEnabled.first(),
        gatewayFirst = gatewayFirst.first(),
        gatewayPreferredBase = QingTingGateway.preferredBase(appContext),
        sourceLibrary = sourceLibrary.first(),
        platformSources = platformSources.first(),
        sourceOrder = sourcePool.first().map { it.id },
        disabledSources = sourcePool.first().filterNot { it.enabled }.map { it.id },
    )

    /**
     * 导入配置文件：只改文件里出现过的项（null = 保持现状），返回实际改了多少项。
     *
     * 非法值（API 地址不是 http/https、音质档位不认识、线路不是那两条）跳过而不是整份拒绝，
     * 否则用户在别处手改了一个字符就整份导入失败，很挫败。
     */
    suspend fun importBundle(bundle: SettingsBundle): Int {
        var applied = 0
        dataStore.edit { prefs ->
            bundle.apiBaseUrl?.let { url ->
                val normalized = url.trim()
                if (normalized.isEmpty() || isValidHttpUrl(normalized)) {
                    prefs[KEY_API_BASE_URL] = normalized
                    applied++
                }
            }
            bundle.carLyricEnabled?.let { prefs[KEY_CAR_LYRIC] = it; applied++ }
            bundle.carLyricLeadMs?.let {
                prefs[KEY_CAR_LYRIC_LEAD_MS] = it.coerceIn(MIN_CAR_LYRIC_LEAD_MS, MAX_CAR_LYRIC_LEAD_MS)
                applied++
            }
            bundle.sortType?.let { prefs[KEY_SORT_TYPE] = it; applied++ }
            bundle.translationEnabled?.let { prefs[KEY_TRANSLATION] = it; applied++ }
            bundle.autoMatchCover?.let { prefs[KEY_AUTO_MATCH_COVER] = it; applied++ }
            bundle.musicSource?.let { prefs[KEY_MUSIC_SOURCE] = it; applied++ }
            bundle.customSourceUrl?.let { prefs[KEY_CUSTOM_SOURCE_URL] = it.trim(); applied++ }
            bundle.scanFolders?.let { folders ->
                val clean = folders.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                if (clean.isEmpty()) prefs.remove(KEY_SCAN_FOLDERS) else prefs[KEY_SCAN_FOLDERS] = clean
                applied++
            }
            bundle.playMode?.let { prefs[KEY_PLAY_MODE] = it; applied++ }
            bundle.themeMode?.let { mode ->
                // 只认合法键名：手改坏的配置不该把主题带成一个不存在的档位
                if (mode in THEME_MODE_KEYS) {
                    prefs[KEY_THEME_MODE] = mode
                    applied++
                }
            }
            // v7 起才有的外观项：旧版文件里是 null，保持现状
            bundle.accentColor?.let { color ->
                if (AccentColor.entries.any { it.name == color }) {
                    prefs[KEY_ACCENT_COLOR] = color
                    applied++
                }
            }
            bundle.playerStyle?.let { style ->
                if (PlayerStyle.entries.any { it.name == style }) {
                    prefs[KEY_PLAYER_STYLE] = style
                    applied++
                }
            }
            bundle.downloadQuality?.let { quality ->
                if (DownloadQuality.entries.any { it.name == quality }) {
                    prefs[KEY_DOWNLOAD_QUALITY] = quality
                    applied++
                }
            }
            bundle.previewQuality?.let { quality ->
                // 空串（导出时就是「跟随下载音质」）也认，等于把这项改回跟随
                if (quality.isBlank()) {
                    prefs.remove(KEY_PREVIEW_QUALITY)
                    applied++
                } else if (DownloadQuality.entries.any { it.name == quality }) {
                    prefs[KEY_PREVIEW_QUALITY] = quality
                    applied++
                }
            }
            bundle.platformQualities?.let { overrides ->
                // 先清掉旧覆盖再写新的：配置文件就是「这台机器上的完整状态」
                PLATFORMS.forEach { prefs.remove(platformQualityKey(it)) }
                overrides.forEach { (platform, quality) ->
                    if (platform in PLATFORMS && DownloadQuality.entries.any { it.name == quality }) {
                        prefs[platformQualityKey(platform)] = quality
                        applied++
                    }
                }
            }
            bundle.qingtingGatewayEnabled?.let { prefs[KEY_QINGTING_GATEWAY] = it; applied++ }
            bundle.gatewayFirst?.let { prefs[KEY_GATEWAY_FIRST] = it; applied++ }

            // 音源库是「追加」不是覆盖：本机已有的音源一个都不丢，文件里新的才加进来
            var remap: Map<String, String> = emptyMap()
            bundle.sourceLibrary?.let { incoming ->
                val merged = SourceLibrary.merge(SourceLibrary.decode(prefs[KEY_SOURCE_LIBRARY]), incoming)
                prefs[KEY_SOURCE_LIBRARY] = SourceLibrary.encode(merged.library)
                remap = merged.idRemap
                applied++
            }
            bundle.platformSources?.let { bindings ->
                val known = SourceLibrary.decode(prefs[KEY_SOURCE_LIBRARY]).map { it.id }.toSet()
                val hasDefault = (prefs[KEY_CUSTOM_SOURCE_URL] ?: CustomSourcePresets.defaultUrl).isNotBlank()
                // 绑定是「这台机器上的完整状态」：先清再写；指向找不到的音源就退回自动
                PLATFORMS.forEach { prefs.remove(platformSourceKey(it)) }
                bindings.forEach { (platform, raw) ->
                    if (platform !in PLATFORMS) return@forEach
                    val binding = SourceBinding.libraryId(raw)
                        ?.let { id -> (remap[id] ?: id).takeIf { it in known }?.let(SourceBinding::library) }
                        ?: raw.takeIf { SourceBinding.builtInOf(it) != null || (it == SourceBinding.DEFAULT_SCRIPT && hasDefault) }
                    if (binding != null) {
                        prefs[platformSourceKey(platform)] = binding
                        applied++
                    }
                }
            }
            bundle.sourceOrder?.let { order ->
                val remapped = order.map { id ->
                    SourceBinding.libraryId(id)?.let { libId ->
                        SourceBinding.library(remap[libId] ?: libId)
                    } ?: id
                }.filter { it.isNotBlank() }.distinct()
                prefs[KEY_SOURCE_ORDER] = remapped.joinToString(",")
                applied++
            }
            bundle.disabledSources?.let { disabled ->
                val remapped = disabled.map { id ->
                    SourceBinding.libraryId(id)?.let { libId ->
                        SourceBinding.library(remap[libId] ?: libId)
                    } ?: id
                }.filter { it.isNotBlank() }.toSet()
                prefs[KEY_DISABLED_SOURCES] = remapped
                prefs[KEY_QINGTING_GATEWAY] = SourceBinding.GATEWAY !in remapped
                applied++
            }
        }
        bundle.gatewayPreferredBase?.let { base ->
            if (base == QingTingGateway.PRIMARY_BASE || base == QingTingGateway.BACKUP_BASE) {
                QingTingGateway.setPreferredBase(appContext, base)
                applied++
            }
        }
        return applied
    }

    /** 传空集表示恢复「扫描全部目录」 */
    suspend fun setScanFolders(folders: Set<String>) {
        dataStore.edit { prefs ->
            if (folders.isEmpty()) prefs.remove(KEY_SCAN_FOLDERS)
            else prefs[KEY_SCAN_FOLDERS] = folders
        }
    }

    suspend fun setPlayMode(value: String) {
        dataStore.edit { it[KEY_PLAY_MODE] = value }
    }

    suspend fun setThemeMode(value: String) {
        dataStore.edit { it[KEY_THEME_MODE] = value }
    }

    /** 传 [AccentColor.name] */
    suspend fun setAccentColor(value: String) {
        dataStore.edit { it[KEY_ACCENT_COLOR] = value }
    }

    /** 传 [PlayerStyle.name] */
    suspend fun setPlayerStyle(value: String) {
        dataStore.edit { it[KEY_PLAYER_STYLE] = value }
    }

    suspend fun setDownloadQuality(value: String) {
        dataStore.edit { it[KEY_DOWNLOAD_QUALITY] = value }
    }

    /** 传空串表示试听改回「跟随下载音质」 */
    suspend fun setPreviewQuality(value: String) {
        dataStore.edit { prefs ->
            if (value.isBlank()) prefs.remove(KEY_PREVIEW_QUALITY) else prefs[KEY_PREVIEW_QUALITY] = value
        }
    }

    /**
     * 某个平台实际生效的音质：单独指定优先，否则跟随全局。
     *
     * 解析直链时按这个来挑档位，所以「网易云要无损、QQ 只要 320k」这种组合能同时成立。
     * 试听（[QualityPurpose.PREVIEW]）另有一个全局档位，设置了就压过上面这套细分。
     */
    suspend fun effectiveQuality(
        platform: String,
        purpose: QualityPurpose = QualityPurpose.DOWNLOAD,
    ): DownloadQuality {
        val prefs = dataStore.data.first()
        if (purpose == QualityPurpose.PREVIEW) {
            prefs[KEY_PREVIEW_QUALITY]?.trim()?.takeIf { it.isNotEmpty() }?.let {
                return DownloadQuality.fromKey(it)
            }
        }
        val override = prefs[platformQualityKey(platform)]?.trim()
        val key = override?.takeIf { it.isNotEmpty() }
            ?: prefs[KEY_DOWNLOAD_QUALITY]
            ?: DownloadQuality.AUTO.name
        return DownloadQuality.fromKey(key)
    }

    /** 解析直链用的档位列表（AUTO 是多档，指定档位就一档） */
    suspend fun qualitiesFor(
        platform: String,
        purpose: QualityPurpose = QualityPurpose.DOWNLOAD,
    ): List<String> = effectiveQuality(platform, purpose).qualities

    /** 传空串表示这个平台改回「跟随全局」 */
    suspend fun setPlatformQuality(platform: String, quality: String) {
        val key = platformQualityKey(platform)
        dataStore.edit { prefs ->
            if (quality.isBlank()) prefs.remove(key) else prefs[key] = quality
        }
    }

    suspend fun setQingtingGatewayEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_QINGTING_GATEWAY] = enabled }
    }

    suspend fun setGatewayFirst(enabled: Boolean) {
        dataStore.edit { it[KEY_GATEWAY_FIRST] = enabled }
    }

    /**
     * 一处写「来源优先级」三态：关掉 = 只用脚本；开着时再决定谁先试。
     *
     * 关掉时**不改** [KEY_GATEWAY_FIRST]，这样重新打开还记得上次选的顺序；
     * 两个键一次 edit 写完，避免界面先闪一帧「开着但顺序还是旧的」。
     */
    suspend fun setGatewayMode(enabled: Boolean, gatewayFirst: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_QINGTING_GATEWAY] = enabled
            if (enabled) prefs[KEY_GATEWAY_FIRST] = gatewayFirst
        }
    }

    suspend fun setOnboardingDone(done: Boolean) {
        dataStore.edit { it[KEY_ONBOARDING_DONE] = done }
    }

    /** 传空串表示重新跟随默认音源 */
    suspend fun setCandidateSource(value: String) {
        dataStore.edit { it[KEY_CANDIDATE_SOURCE] = value }
    }

    companion object {
        /** 车载歌词默认提前量：补偿车机端 1~2 秒的属性刷新延迟 */
        const val DEFAULT_CAR_LYRIC_LEAD_MS = 800

        /** 车载歌词时间调整范围：负数 = 延后推送，正数 = 提前推送 */
        const val MIN_CAR_LYRIC_LEAD_MS = -5000
        const val MAX_CAR_LYRIC_LEAD_MS = 10000

        /**
         * 「按平台音质」「渠道音源」支持的平台，和 `DownloadRepository.platformOf` 对齐。
         * 顺序就是界面上出现的顺序。
         */
        val PLATFORMS: List<String> = listOf("wy", "tx", "kw", "kg", "qs")

        /**
         * 主题档位（theme_mode）允许落盘的键名：SYSTEM（跟随系统）/ DARK / OLED（纯黑）/ LIGHT。
         *
         * 枚举本体在 `ui.theme.ThemeMode`——数据层不反向依赖 UI 层，所以这里单独列一份键名，
         * 只用于导入配置文件时校验；两边的条目必须保持一致。
         */
        val THEME_MODE_KEYS: Set<String> = setOf("SYSTEM", "DARK", "OLED", "LIGHT")

        private fun platformQualityKey(platform: String) =
            stringPreferencesKey("platform_quality_$platform")

        private fun platformSourceKey(platform: String) =
            stringPreferencesKey("platform_source_$platform")

        private fun readPlatformSources(prefs: androidx.datastore.preferences.core.Preferences) =
            PLATFORMS.mapNotNull { platform ->
                prefs[platformSourceKey(platform)]
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { platform to it }
            }.toMap()

        private fun readSourceOrder(prefs: androidx.datastore.preferences.core.Preferences): List<String> =
            prefs[KEY_SOURCE_ORDER]
                ?.split(",")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()

        private fun readDisabledSources(prefs: androidx.datastore.preferences.core.Preferences): Set<String> {
            val saved = prefs[KEY_DISABLED_SOURCES]
            if (saved != null) return saved
            // 兼容旧配置：还没落过新版开关集合时，若老开关关了青听网关，则自动同步为关闭
            return if (prefs[KEY_QINGTING_GATEWAY] == false) setOf(SourceBinding.GATEWAY) else emptySet()
        }

        private fun isValidHttpUrl(value: String): Boolean {
            val uri = android.net.Uri.parse(value)
            return (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank()
        }

        private val KEY_API_BASE_URL = stringPreferencesKey("api_base_url")
        private val KEY_CAR_LYRIC = booleanPreferencesKey("car_lyric_enabled")
        private val KEY_CAR_LYRIC_LEAD_MS = intPreferencesKey("car_lyric_lead_ms")
        private val KEY_SORT_TYPE = stringPreferencesKey("sort_type")
        private val KEY_TRANSLATION = booleanPreferencesKey("translation_enabled")
        private val KEY_AUTO_MATCH_COVER = booleanPreferencesKey("auto_match_cover")
        private val KEY_MUSIC_SOURCE = stringPreferencesKey("music_source")
        private val KEY_CUSTOM_SOURCE_URL = stringPreferencesKey("custom_source_url")
        private val KEY_SCAN_FOLDERS = stringSetPreferencesKey("scan_folders")
        private val KEY_PLAY_MODE = stringPreferencesKey("play_mode")
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_ACCENT_COLOR = stringPreferencesKey("accent_color")
        private val KEY_PLAYER_STYLE = stringPreferencesKey("player_style")
        private val KEY_DOWNLOAD_QUALITY = stringPreferencesKey("download_quality")
        private val KEY_PREVIEW_QUALITY = stringPreferencesKey("preview_quality")
        private val KEY_ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        private val KEY_CANDIDATE_SOURCE = stringPreferencesKey("candidate_source")
        private val KEY_QINGTING_GATEWAY = booleanPreferencesKey("qingting_gateway_enabled")
        private val KEY_GATEWAY_FIRST = booleanPreferencesKey("gateway_first")
        private val KEY_SOURCE_LIBRARY = stringPreferencesKey("source_library")
        private val KEY_SOURCE_ORDER = stringPreferencesKey("source_order")
        private val KEY_DISABLED_SOURCES = stringSetPreferencesKey("disabled_sources")

        @Volatile
        private var instance: SettingsRepository? = null

        fun get(context: Context): SettingsRepository =
            instance ?: synchronized(this) {
                instance ?: SettingsRepository(context).also { instance = it }
            }
    }
}
