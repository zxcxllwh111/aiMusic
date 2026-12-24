package com.aimusic.player.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 酷我音乐音源（公开 web 接口，无需登录）。
 *
 * 搜索走 `search.kuwo.cn/r.s`（`rformat=json` 后是标准 JSON，字段全是大写、值是字符串）。
 *
 * 限制（2026-09 实测）：
 * - **歌词不可用**：`m.kuwo.cn/newh5/singles/songinfoandlrc` 对所有 id 返回 `status:301 音乐查询失败`，
 *   `www.kuwo.cn/api/www/...` 需要 `csrf` + 登录态 cookie（403）。`lyric()` 直接返回空，歌词由
 *   [com.aimusic.player.data.repository.LyricRepository] 回退到其它音源。
 */
class KuwoProvider private constructor() : MusicProvider {

    override val source: MusicSource = MusicSource.KUWO

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", USER_AGENT)
                    .header("Referer", "https://www.kuwo.cn/")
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
        val url = "https://search.kuwo.cn/r.s?all=${encode(keyword)}" +
            "&ft=music&itemset=web_2013&client=kt&pn=${page.coerceAtLeast(0)}" +
            "&rn=${limit.coerceIn(1, 50)}" +
            "&rformat=json&encoding=utf8&mobi=1"
        val text = fetch(url) ?: return@withContext emptyList()
        val response = runCatching { json.decodeFromString<KuwoSearchResponse>(text) }.getOrNull()
        response?.abslist.orEmpty().mapNotNull { song ->
            // MUSICRID 形如 "MUSIC_51685512"，解析直链时用纯数字 rid
            val rid = song.musicRid.removePrefix("MUSIC_").takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            SongCandidate(
                source = MusicSource.KUWO,
                id = rid,
                // 必须用 SONGNAME：酷我的 NAME 是**剥掉版本后缀的干净曲名**，
                // SONGNAME 才保留「(DJ 阿若版)」「(片段)」「(KTV版伴奏)」这类标注。
                // 用 NAME 的话列表里全显示成「花海」，用户根本看不出拿到的是 DJ 版。
                name = song.songName.ifBlank { song.name },
                artist = song.artist,
                album = song.album,
                coverUrl = coverUrlOf(song.albumPic, song.artistPic),
                durationMs = song.duration.toLongOrNull()?.times(1000L) ?: 0L,
                // RELEASEDATE 是酷我搜索接口给的发行日期；解析不出来就留空，
                // 因为「最新发布」排序宁可少排也不要排错
                publishedAtMs = parsePublishedAtMs(song.releaseDate),
            )
        }
    }

    /** 酷我歌词需要登录态，公开接口已不可用 → 返回空，由歌词仓库回退其它音源 */
    override suspend fun lyric(candidate: SongCandidate): Pair<String, String?> = "" to null

    private fun coverUrlOf(albumPic: String, artistPic: String): String? = when {
        albumPic.isNotBlank() -> "https://img1.kuwo.cn/star/albumcover/$albumPic"
        // 搜索接口通常不给专辑图，退而用歌手图（CDN 上 120 前缀的路径已验证可用）
        artistPic.isNotBlank() -> "https://img1.kuwo.cn/star/starheads/$artistPic"
        else -> null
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
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

        @Volatile
        private var instance: KuwoProvider? = null

        fun get(): KuwoProvider =
            instance ?: synchronized(this) {
                instance ?: KuwoProvider().also { instance = it }
            }
    }
}

@Serializable
private data class KuwoSearchResponse(
    val abslist: List<KuwoSong> = emptyList(),
)

@Serializable
private data class KuwoSong(
    @SerialName("MUSICRID") val musicRid: String = "",
    /** 剥掉版本后缀的干净曲名（如「花海」）——只作兜底，不要拿它当展示名 */
    @SerialName("NAME") val name: String = "",
    /** 带版本后缀的完整曲名（如「花海 (DJ 阿若版)」）——展示与判重都用这个 */
    @SerialName("SONGNAME") val songName: String = "",
    @SerialName("ARTIST") val artist: String = "",
    @SerialName("ALBUM") val album: String = "",
    @SerialName("DURATION") val duration: String = "",
    /** 发行日期：接口给的是字符串（如 "2019-11-20"），解析失败就当作没有 */
    @SerialName("RELEASEDATE") val releaseDate: JsonElement? = null,
    @SerialName("web_albumpic_short") val albumPic: String = "",
    @SerialName("web_artistpic_short") val artistPic: String = "",
)
