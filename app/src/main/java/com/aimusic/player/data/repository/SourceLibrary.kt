package com.aimusic.player.data.repository

import com.aimusic.player.data.remote.custom.CustomSourcePresets
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.net.URI

/**
 * 音源库里的一项：一个 LX 脚本地址。
 *
 * 网上找到的 LX 脚本多半是「集合」——一个脚本同时声明 tx / wy / kw / kg / mg 等好几个平台，
 * 其中常有个别平台不能用。所以脚本本身只是「可选项」，真正用哪个由每个渠道自己挑
 * （见 [SourceBinding]）：同一个脚本可以只给 QQ 用、不给网易云用。
 *
 * @param platforms 脚本加载时声明了 musicUrl 能力的平台；空 = 不清楚（旧数据 / 导入时没检测）
 */
@Serializable
data class SourceEntry(
    val id: String,
    val name: String,
    val url: String,
    val platforms: List<String> = emptyList(),
) {
    /** 这个脚本声明过支持该平台，或者根本不知道它支持什么（不能先替用户判死刑） */
    fun supports(platform: String): Boolean = platforms.isEmpty() || platform in platforms
}

/**
 * 内置直链解析源（无需导入脚本，开箱即用）。
 *
 * 声明顺序即新装用户的默认优先级顺序。
 * [QINGTING] 的 id 沿用 `"gateway"`，与历史配置 [SourceBinding.GATEWAY] 保持无缝兼容。
 */
enum class BuiltInSource(
    val id: String,
    val title: String,
    val description: String,
    val platforms: List<String>,
) {
    NIANXIN(
        id = SourceBinding.NIANXIN,
        title = "念心",
        description = "直链主力 · 支持无损 FLAC",
        platforms = listOf("tx", "wy", "kg"),
    ),
    KUWO_OFFICIAL(
        id = SourceBinding.KUWO_OFFICIAL,
        title = "酷我官方",
        description = "官方免签 · 支持 2000k FLAC",
        platforms = listOf("kw"),
    ),
    QINGTING(
        id = SourceBinding.GATEWAY,
        title = "青听网关",
        description = "全平台网关 · 主备双线路",
        platforms = listOf("wy", "tx", "kw", "kg", "qs"),
    ),
    AYA(
        id = SourceBinding.AYA,
        title = "AYA",
        description = "公开聚合 · 无需令牌",
        platforms = listOf("wy", "kw", "kg"),
    ),
    XINGHAI(
        id = SourceBinding.XINGHAI,
        title = "星海",
        description = "令牌网关 · 双节点热备",
        platforms = listOf("wy", "kw", "kg"),
    ),
    ;

    fun supports(platform: String): Boolean = platform in platforms

    companion object {
        fun fromId(id: String): BuiltInSource? = entries.firstOrNull { it.id == id }
    }
}

/**
 * 统一音源池里的一条记录：把「内置直链源」和「自定义 LX 脚本」拉平为同级对象，
 * 统一参与开关、优先级排序、自动回落与按平台锁源。
 */
data class SourcePoolItem(
    val id: String,
    val name: String,
    val subtitle: String,
    val platforms: List<String>,
    val enabled: Boolean,
    val builtIn: BuiltInSource? = null,
    val scriptUrl: String? = null,
    val libraryId: String? = null,
) {
    val isBuiltIn: Boolean get() = builtIn != null

    /** 脚本未声明平台时默认放行，避免误杀 */
    fun supports(platform: String): Boolean = platforms.isEmpty() || platform in platforms
}

/**
 * 某个渠道（wy / tx / kw / kg / qs）选了哪个音源。存成一个字符串：
 * - [AUTO]（空串）：默认值，按统一音源池顺序自动尝试所有「已开启且支持该平台」的音源；
 * - 内置源 id（[NIANXIN] / [KUWO_OFFICIAL] / [GATEWAY] / [AYA] / [XINGHAI]）：严格只走该内置源；
 * - [DEFAULT_SCRIPT]：严格只走历史默认脚本（`customSourceUrl`）；
 * - `lib:<id>`：严格只走音源库里的那一项。
 *
 * 选了具体音源就是「严格」模式：解析失败直接报错，不悄悄换别的音源兜底。
 */
object SourceBinding {
    const val AUTO = ""
    const val GATEWAY = "gateway"
    const val NIANXIN = "nianxin"
    const val KUWO_OFFICIAL = "kuwo_official"
    const val AYA = "aya"
    const val XINGHAI = "xinghai"
    const val DEFAULT_SCRIPT = "default_script"
    private const val LIB_PREFIX = "lib:"

    fun library(id: String): String = LIB_PREFIX + id

    /** 绑定值指向音源库里哪一项；不是库绑定就返回 null */
    fun libraryId(binding: String): String? =
        binding.takeIf { it.startsWith(LIB_PREFIX) }
            ?.removePrefix(LIB_PREFIX)
            ?.takeIf { it.isNotBlank() }

    fun builtInOf(binding: String): BuiltInSource? = BuiltInSource.fromId(binding)

    fun isKnownBinding(binding: String, knownLibraryIds: Set<String>, hasDefaultScript: Boolean): Boolean =
        when {
            binding == AUTO -> true
            builtInOf(binding) != null -> true
            binding == DEFAULT_SCRIPT -> hasDefaultScript
            else -> libraryId(binding)?.let { it in knownLibraryIds } == true
        }
}

/** 音源池组装与排序（纯逻辑，不碰 Android） */
object SourcePool {

    /**
     * 把内置源 + 音源库脚本 + 尚未迁入库的旧默认脚本合并成有序列表。
     *
     * @param savedOrder 用户保存的优先级顺序；未出现在其中的新源按默认顺序追加在后
     * @param disabledIds 被用户关闭的音源 id 集合
     */
    fun assemble(
        library: List<SourceEntry>,
        defaultScriptUrl: String,
        savedOrder: List<String>,
        disabledIds: Set<String>,
    ): List<SourcePoolItem> {
        val raw = mutableListOf<SourcePoolItem>()
        BuiltInSource.entries.forEach { src ->
            raw += SourcePoolItem(
                id = src.id,
                name = src.title,
                subtitle = src.description,
                platforms = src.platforms,
                enabled = src.id !in disabledIds,
                builtIn = src,
            )
        }
        val cleanDefault = defaultScriptUrl.trim()
        val hasDefaultInLib = cleanDefault.isNotBlank() && library.any { it.url == cleanDefault }
        if (cleanDefault.isNotBlank() && !hasDefaultInLib) {
            raw += SourcePoolItem(
                id = SourceBinding.DEFAULT_SCRIPT,
                name = SourceLibrary.defaultName(cleanDefault),
                subtitle = hostLabel(cleanDefault),
                platforms = emptyList(),
                enabled = SourceBinding.DEFAULT_SCRIPT !in disabledIds,
                scriptUrl = cleanDefault,
            )
        }
        library.forEach { entry ->
            val poolId = SourceBinding.library(entry.id)
            raw += SourcePoolItem(
                id = poolId,
                name = entry.name,
                subtitle = hostLabel(entry.url),
                platforms = entry.platforms,
                enabled = poolId !in disabledIds,
                scriptUrl = entry.url,
                libraryId = entry.id,
            )
        }
        if (savedOrder.isEmpty()) return raw
        val orderIndex = savedOrder.withIndex().associate { (i, id) -> id to i }
        return raw.withIndex()
            .sortedWith(compareBy({ orderIndex[it.value.id] ?: Int.MAX_VALUE }, { it.index }))
            .map { it.value }
    }

    private fun hostLabel(url: String): String =
        runCatching { URI(url.trim()).host }.getOrNull().orEmpty().ifBlank { url }
}

/** 音源库的编解码与校验（纯逻辑，不碰 Android） */
object SourceLibrary {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun encode(list: List<SourceEntry>): String =
        json.encodeToString(ListSerializer(SourceEntry.serializer()), list)

    /** 坏数据不抛异常：音源库只是便利功能，解析不出来就当空库，不能把设置页带崩 */
    fun decode(text: String?): List<SourceEntry> {
        if (text.isNullOrBlank()) return emptyList()
        val raw = runCatching {
            json.decodeFromString(ListSerializer(SourceEntry.serializer()), text)
        }.getOrDefault(emptyList())
        return sanitize(raw)
    }

    /** 丢掉空 id / 非法地址，id 与地址都去重（保留先出现的） */
    fun sanitize(list: List<SourceEntry>): List<SourceEntry> {
        val ids = HashSet<String>()
        val urls = HashSet<String>()
        return list.mapNotNull { entry ->
            val url = entry.url.trim()
            val id = entry.id.trim()
            if (id.isEmpty() || !isHttpUrl(url)) return@mapNotNull null
            if (!ids.add(id) || !urls.add(url)) return@mapNotNull null
            entry.copy(
                id = id,
                url = url,
                name = entry.name.trim().ifBlank { defaultName(url) },
            )
        }
    }

    fun isHttpUrl(value: String): Boolean = runCatching {
        val uri = URI(value.trim())
        (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank()
    }.getOrDefault(false)

    /**
     * 没填名字时给的默认名：先认预置，其次取路径里最后一段有意义的名字
     * （`…/huibq/latest.js` → `huibq`），都没有再退到域名。
     */
    fun defaultName(url: String): String {
        val target = url.trim()
        CustomSourcePresets.byUrl(target)?.let { return it.name }
        val uri = runCatching { URI(target) }.getOrNull()
        val segment = uri?.path.orEmpty()
            .split('/')
            .map { it.substringBeforeLast('.').trim() }
            .lastOrNull { it.isNotEmpty() && it.lowercase() !in GENERIC_SEGMENTS }
        return segment ?: uri?.host?.takeIf { it.isNotBlank() } ?: "自定义音源"
    }

    private val GENERIC_SEGMENTS = setOf("latest", "index", "main", "script", "min")

    /** 合并结果：新的库 + 「文件里的 id → 合并后实际 id」映射，供绑定一起改写 */
    data class MergeResult(
        val library: List<SourceEntry>,
        val idRemap: Map<String, String>,
    )

    /**
     * 把 [incoming] 追加进 [existing]：**只增不删不改**。
     *
     * - 地址相同视为同一个音源：保留本机那条（名字、id 不动），只在本机不知道它支持哪些平台时补上；
     * - id 撞了但地址不同：给导入的那条换新 id，避免两个不同脚本共用一个绑定；
     * - [idRemap] 记下每个导入 id 最终落在哪个 id 上，配置文件里的渠道绑定要据此改写。
     */
    fun merge(existing: List<SourceEntry>, incoming: List<SourceEntry>): MergeResult {
        val result = existing.toMutableList()
        val remap = HashMap<String, String>()
        for (entry in sanitize(incoming)) {
            val sameUrl = result.indexOfFirst { it.url == entry.url }
            if (sameUrl >= 0) {
                val local = result[sameUrl]
                if (local.platforms.isEmpty() && entry.platforms.isNotEmpty()) {
                    result[sameUrl] = local.copy(platforms = entry.platforms)
                }
                remap[entry.id] = local.id
                continue
            }
            var id = entry.id
            while (result.any { it.id == id }) id = newId()
            result += entry.copy(id = id)
            remap[entry.id] = id
        }
        return MergeResult(result, remap)
    }

    fun newId(): String = java.util.UUID.randomUUID().toString().take(8)
}
