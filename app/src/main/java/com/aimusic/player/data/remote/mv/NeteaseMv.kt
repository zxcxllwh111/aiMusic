package com.aimusic.player.data.remote.mv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * MV 数据源（网易云音乐公开 web 接口，无需登录、无需 cookie）。
 *
 * 四个接口分工：
 * - `/api/mv/all`            → 全部 MV（带总数，可无限翻页）
 * - `/api/personalized/mv`   → 首页推荐 MV
 * - `/api/search/get` + type=1004 → 搜 MV
 * - `/api/v1/mv/detail`      → 单个 MV 的标题/封面/简介/可用清晰度
 *
 * 播放地址**不在** detail 里（`brs` 只给 br/size，没有 url），要单独打
 * `/api/song/enhance/download/mv/url`；这个接口匿名可用，返回带 `wsSecret/wsTime` 的临时 mp4，约 1 小时过期，
 * 所以地址必须**每次播放现取**，不能缓存进数据库。
 */
object NeteaseMv {

    data class Item(
        val id: Long,
        val name: String,
        val artist: String,
        val coverUrl: String?,
        val playCount: Long,
        val durationMs: Long,
        val briefDesc: String?,
    )

    data class Page(val total: Int, val items: List<Item>) {
        val isEmpty: Boolean get() = items.isEmpty()
    }

    /** 详情。`resolutions` 是这条 MV 实际提供的清晰度（从高到低），播放时按它挑 */
    data class Detail(
        val id: Long,
        val name: String,
        val artist: String,
        val coverUrl: String?,
        val description: String?,
        val durationMs: Long,
        val playCount: Long,
        val resolutions: List<Int>,
    )

    /** 全部 MV（分页） */
    suspend fun all(offset: Int, limit: Int): Page = withContext(Dispatchers.IO) {
        val text = fetch("$BASE/api/mv/all?limit=$limit&offset=${offset.coerceAtLeast(0)}&total=true")
            ?: return@withContext Page(0, emptyList())
        val response = runCatching { json.decodeFromString<AllResponse>(text) }.getOrNull()
            ?: return@withContext Page(0, emptyList())
        Page(total = response.count, items = response.data.mapNotNull { it.toItem() })
    }

    /** 推荐 MV（首页那一屏，数量少，不带分页） */
    suspend fun recommended(limit: Int): List<Item> = withContext(Dispatchers.IO) {
        val text = fetch("$BASE/api/personalized/mv?limit=$limit")
            ?: return@withContext emptyList()
        runCatching { json.decodeFromString<PersonalizedResponse>(text) }.getOrNull()
            ?.result
            ?.mapNotNull { it.toItem() }
            .orEmpty()
    }

    /** 搜 MV（type=1004 是网易云的 MV 类型编号，不能省略） */
    suspend fun search(keyword: String, offset: Int, limit: Int): Page = withContext(Dispatchers.IO) {
        val url = "$BASE/api/search/get?s=${encode(keyword)}&type=1004&limit=$limit" +
            "&offset=${offset.coerceAtLeast(0)}"
        val text = fetch(url) ?: return@withContext Page(0, emptyList())
        val response = runCatching { json.decodeFromString<SearchResponse>(text) }.getOrNull()
            ?: return@withContext Page(0, emptyList())
        val result = response.result ?: return@withContext Page(0, emptyList())
        Page(total = result.mvCount, items = result.mvs.mapNotNull { it.toItem() })
    }

    suspend fun detail(id: Long): Detail? = withContext(Dispatchers.IO) {
        val text = fetch("$BASE/api/v1/mv/detail?id=$id") ?: return@withContext null
        val response = runCatching { json.decodeFromString<DetailResponse>(text) }.getOrNull()
            ?: return@withContext null
        val data = response.data ?: return@withContext null
        val resolutions = data.brs.mapNotNull { it.br }.filter { it > 0 }.sortedDescending()
        Detail(
            id = data.id,
            name = data.name,
            artist = data.artistName.orEmpty(),
            coverUrl = httpsCover(data.cover),
            description = data.desc?.takeIf { it.isNotBlank() },
            durationMs = data.duration,
            playCount = data.playCount,
            resolutions = resolutions.ifEmpty { DEFAULT_RESOLUTIONS },
        )
    }

    /** 一个可播放的视频地址 + 实际拿到的清晰度（可能比请求的低，降档后要如实告诉用户） */
    data class Video(val url: String, val br: Int)

    /**
     * 取可播放的 mp4 地址。
     *
     * 依次尝试 [preferredBr] 与更低的清晰度：某些 MV 只有 480/240，直接要 1080 会拿到 `url:null`。
     * 返回的地址带时效，只能当场用。
     */
    suspend fun playUrl(id: Long, preferredBr: Int = 1080): Video? = withContext(Dispatchers.IO) {
        val candidates = (listOf(preferredBr) + DEFAULT_RESOLUTIONS).distinct().filter { it > 0 }
        for (br in candidates) {
            val text = fetch("$BASE/api/song/enhance/download/mv/url?id=$id&r=$br") ?: continue
            val response = runCatching { json.decodeFromString<PlayUrlResponse>(text) }.getOrNull()
                ?: continue
            val url = response.data?.url
            if (response.code == 200 && !url.isNullOrBlank()) return@withContext Video(url, br)
        }
        null
    }

    // ---------------- 内部 ----------------

    private fun MvDto.toItem(): Item? {
        if (id <= 0L || name.isBlank()) return null
        return Item(
            id = id,
            name = name,
            artist = artistName.orEmpty(),
            coverUrl = httpsCover(cover),
            playCount = playCount,
            durationMs = duration,
            briefDesc = briefDesc?.takeIf { it.isNotBlank() },
        )
    }

    /** 网易云封面字段是 `http://`，Android 9+ 默认禁明文，统一升 https（同一路径实测可用） */
    private fun httpsCover(url: String?): String? =
        url?.takeIf { it.isNotBlank() }?.replaceFirst("http://", "https://")

    private fun fetch(url: String): String? = try {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (response.isSuccessful) String(response.body.bytes(), Charsets.UTF_8) else null
        }
    } catch (_: Exception) {
        null
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private const val BASE = "https://music.163.com"

    /** 1080 → 720 → 480 → 240，越低越可能真有货 */
    private val DEFAULT_RESOLUTIONS = listOf(1080, 720, 480, 240)

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", USER_AGENT)
                    // 少了 Referer 会直接 404 / 或返回 code:-460「请求频繁」
                    .header("Referer", "https://music.163.com/")
                    .build(),
            )
        }
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }
}

@Serializable
private data class MvDto(
    val id: Long = 0L,
    val name: String = "",
    val cover: String? = null,
    val playCount: Long = 0L,
    val duration: Long = 0L,
    val briefDesc: String? = null,
    val artistName: String? = null,
    val artists: List<MvArtist> = emptyList(),
)

@Serializable
private data class MvArtist(val name: String = "")

@Serializable
private data class AllResponse(
    val count: Int = 0,
    val data: List<MvDto> = emptyList(),
)

@Serializable
private data class PersonalizedResponse(val result: List<MvDto> = emptyList())

@Serializable
private data class SearchResponse(val result: SearchResult? = null)

@Serializable
private data class SearchResult(
    val mvCount: Int = 0,
    val mvs: List<MvDto> = emptyList(),
)

@Serializable
private data class DetailResponse(val code: Int = 0, val data: MvDetailDto? = null)

@Serializable
private data class MvDetailDto(
    val id: Long = 0L,
    val name: String = "",
    val artistName: String? = null,
    val cover: String? = null,
    val desc: String? = null,
    val duration: Long = 0L,
    val playCount: Long = 0L,
    val brs: List<MvBr> = emptyList(),
)

@Serializable
private data class MvBr(val br: Int = 0, val size: Long = 0L)

@Serializable
private data class PlayUrlResponse(val code: Int = 0, val data: PlayUrlDto? = null)

@Serializable
private data class PlayUrlDto(val id: Long = 0L, val url: String? = null, val r: Int = 0)
