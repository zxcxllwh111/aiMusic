package com.aimusic.player.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 汽水音乐音源（字节跳动，无需登录、无需签名）。
 *
 * 搜索走 `https://api.qishui.com/luna/search/track`（GET，公开实测可用，不经过 sign-pc）。
 * 播放/下载不在本类：汽水直链由青听网关解析（见 DownloadRepository，platform="qs"）。
 *
 * 返回结构：`result_groups[]` 里 `id=="tracks"` 那组的 `data[].entity.track` 才是歌曲，
 * 组上 `has_more` 表示还有下一页；`next_cursor` 可留作扩展，翻页用 page*count 即可。
 */
class QishuiProvider private constructor() : MusicProvider {

    override val source: MusicSource = MusicSource.QISHUI

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", USER_AGENT)
                    .build(),
            )
        }
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    override suspend fun search(
        keyword: String,
        limit: Int,
        withCover: Boolean,
        page: Int,
    ): List<SongCandidate> = withContext(Dispatchers.IO) {
        val count = limit.coerceIn(1, 50)
        val cursor = page.coerceAtLeast(0) * count
        val url = "$BASE/search/track?q=${encode(keyword)}&cursor=$cursor&count=$count&aid=$AID"
        val text = fetch(url) ?: return@withContext emptyList()
        val response = runCatching { json.decodeFromString<QishuiSearchResponse>(text) }.getOrNull()
            ?: return@withContext emptyList()
        if (response.statusCode != 0) return@withContext emptyList()
        val trackGroup = response.resultGroups.firstOrNull { it.id == "tracks" }
            ?: return@withContext emptyList()
        trackGroup.data.mapNotNull { it.entity?.track?.toCandidate() }
    }

    /** 汽水没有公开歌词接口；歌词交给本地曲库 / 其它源，这里返回空 */
    override suspend fun lyric(candidate: SongCandidate): Pair<String, String?> = "" to null

    private fun QishuiTrack.toCandidate(): SongCandidate? {
        val trackId = id.asText()
        if (trackId.isBlank() || name.isBlank()) return null
        val releaseMs = album?.releaseDate
            ?.takeIf { it > 0L }
            ?.let { if (it < 100_000_000_000L) it * 1000L else it }
        return SongCandidate(
            source = MusicSource.QISHUI,
            id = trackId,
            name = name,
            artist = artists.joinToString("/") { it.name },
            album = album?.name.orEmpty(),
            coverUrl = buildCoverUrl(cover ?: album?.cover),
            durationMs = duration,
            publishedAtMs = releaseMs,
        )
    }

    /** 汽水的 id 是超大整数（如 7680602431163582499），用 JsonElement 接再转字符串，避免数字→String 解码失败 */
    private fun JsonElement?.asText(): String = when (this) {
        is JsonPrimitive -> content
        else -> ""
    }

    /** 封面：对象带 uri + template_prefix 时拼 p3-luna.douyinpic.com，否则取 urls[0]+uri */
    private fun buildCoverUrl(cover: QishuiCover?): String? {
        cover ?: return null
        val uri = cover.uri
        val prefix = cover.templatePrefix
        return when {
            !uri.isNullOrBlank() && !prefix.isNullOrBlank() ->
                "https://p3-luna.douyinpic.com/img/$uri~$prefix-resize:960:960.png"
            !uri.isNullOrBlank() && !cover.urls.isNullOrEmpty() -> cover.urls.first() + uri
            cover.urls?.firstOrNull()?.isNotBlank() == true -> cover.urls.first()
            else -> null
        }
    }

    private fun fetch(url: String): String? = try {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (response.isSuccessful) response.body.string() else null
        }
    } catch (_: Exception) {
        null
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    companion object {
        private const val BASE = "https://api.qishui.com/luna"
        private const val AID = "386088"
        private const val USER_AGENT =
            "com.luna.music/100198030 (Linux; U; Android 15; zh_CN_#Hans; ABR-AL80; Build/V417IR;tt-ok/3.12.13.19)"

        @Volatile
        private var instance: QishuiProvider? = null

        fun get(): QishuiProvider =
            instance ?: synchronized(this) {
                instance ?: QishuiProvider().also { instance = it }
            }
    }
}

@Serializable
private data class QishuiSearchResponse(
    @SerialName("status_code") val statusCode: Int = 0,
    @SerialName("result_groups") val resultGroups: List<QishuiGroup> = emptyList(),
)

@Serializable
private data class QishuiGroup(
    val id: String = "",
    val data: List<QishuiEntityWrapper> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("next_cursor") val nextCursor: Long = 0L,
)

@Serializable
private data class QishuiEntityWrapper(
    val entity: QishuiEntity? = null,
)

@Serializable
private data class QishuiEntity(
    val track: QishuiTrack? = null,
)

@Serializable
private data class QishuiTrack(
    @SerialName("id") val id: JsonElement? = null,
    val name: String = "",
    /** 时长（毫秒） */
    val duration: Long = 0L,
    val album: QishuiAlbum? = null,
    val artists: List<QishuiArtist> = emptyList(),
    /** 少数结果在 track 级也带 url_cover，作为 album.url_cover 的兜底 */
    @SerialName("url_cover") val cover: QishuiCover? = null,
)

@Serializable
private data class QishuiAlbum(
    val name: String = "",
    /** 发行日期（epoch 秒）；搜索结果里通常带，可作「最新发布」排序依据 */
    @SerialName("release_date") val releaseDate: Long = 0L,
    @SerialName("url_cover") val cover: QishuiCover? = null,
)

@Serializable
private data class QishuiArtist(
    val name: String = "",
)

@Serializable
private data class QishuiCover(
    val uri: String? = null,
    val urls: List<String>? = null,
    @SerialName("template_prefix") val templatePrefix: String? = null,
)
