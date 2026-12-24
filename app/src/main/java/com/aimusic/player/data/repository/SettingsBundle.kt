package com.aimusic.player.data.repository

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 「配置文件」：只装设置，不装曲库/分类/歌词。
 *
 * 数据备份（[BackupRepository]）解决的是「换机别丢收藏」，这份文件解决的是
 * 「换机别重新配一遍」——音源脚本地址、网关线路、每个平台的音质都在这里。
 *
 * 每个字段都是**可空**的，null 表示「这项不动」。这样旧版本导出的文件导进新版本，
 * 不会把新增的设置项清成默认值；反过来新文件导进旧版本，旧版本也不认识新字段（忽略）。
 */
@Serializable
data class SettingsBundle(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val exportedAt: Long = 0L,
    /** 导出时的 App 版本号，纯给人看 */
    val appVersion: String? = null,
    val apiBaseUrl: String? = null,
    val carLyricEnabled: Boolean? = null,
    val carLyricLeadMs: Int? = null,
    val sortType: String? = null,
    val translationEnabled: Boolean? = null,
    val autoMatchCover: Boolean? = null,
    val musicSource: String? = null,
    val customSourceUrl: String? = null,
    /** 扫描目录白名单；空列表 = 全盘 */
    val scanFolders: List<String>? = null,
    val playMode: String? = null,
    val themeMode: String? = null,
    /** 全局下载音质（[DownloadQuality.name]） */
    val downloadQuality: String? = null,
    /** 全局试听音质（[DownloadQuality.name]）；null/空串 = 跟随下载音质 */
    val previewQuality: String? = null,
    /** 按平台单独指定的音质：platform（wy/tx/kw/kg） → DownloadQuality.name */
    val platformQualities: Map<String, String>? = null,
    val qingtingGatewayEnabled: Boolean? = null,
    /** 解析顺序：true = 青听优先、脚本兜底；false/null = 脚本优先 */
    val gatewayFirst: Boolean? = null,
    /** 青听网关优先线路（主/备二选一） */
    val gatewayPreferredBase: String? = null,
    /** 音源库（导入时只追加，不覆盖本机已有的）；null = 这项不动 */
    val sourceLibrary: List<SourceEntry>? = null,
    /** 每个渠道选的音源：platform（wy/tx/kw/kg/qs）→ [SourceBinding]；缺的渠道 = 自动 */
    val platformSources: Map<String, String>? = null,
    /** 统一音源池的优先级顺序（[SourcePoolItem.id] 列表） */
    val sourceOrder: List<String>? = null,
    /** 被关闭的音源 id 列表 */
    val disabledSources: List<String>? = null,
    /** 主题强调色（[AccentColor.name]）；v7 起才有，null = 这项不动 */
    val accentColor: String? = null,
    /** 播放页封面样式（[PlayerStyle.name]）；v7 起才有，null = 这项不动 */
    val playerStyle: String? = null,
) {
    companion object {
        const val FORMAT = "aimusic-settings"

        /** 4 = 试听音质；5 = 音源库与渠道绑定；6 = 统一音源池顺序与开关；7 = 外观（强调色、播放页样式） */
        const val VERSION = 7

        private val json = Json {
            prettyPrint = true
            encodeDefaults = true
            ignoreUnknownKeys = true
        }

        fun encode(bundle: SettingsBundle): String = json.encodeToString(serializer(), bundle)

        /** 解析失败/不是本 App 的文件都会抛异常，异常 message 直接给用户看 */
        fun decode(text: String): SettingsBundle {
            val bundle = runCatching { json.decodeFromString(serializer(), text) }
                .getOrElse { throw IllegalArgumentException("不是合法的配置文件：${it.message ?: "解析失败"}") }
            require(bundle.format == FORMAT) { "不是「爱音乐」导出的配置文件" }
            require(bundle.version <= VERSION) {
                "配置文件版本 ${bundle.version} 比当前 App 还新，先把 App 升级到最新版"
            }
            return bundle
        }
    }
}
