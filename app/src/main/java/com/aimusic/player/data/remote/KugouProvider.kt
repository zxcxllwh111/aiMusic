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
 * 酷狗音乐音源（公开 web 接口，无需登录）。
 *
 * 搜索走 `songsearch.kugou.com/song_search_v2`；歌词走两跳：
 * `krcs.kugou.com/search`（用 FileHash 换 id + accesskey）→ `lyrics.kugou.com/download`
 * （返回 base64 编码的 LRC，开头带 UTF-8 BOM，需剥掉）。
 *
 */
class KugouProvider private constructor() : MusicProvider {

    override val source: MusicSource = MusicSource.KUGOU

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", USER_AGENT)
                    .header("Referer", "https://www.kugou.com/")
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
        val url = "https://songsearch.kugou.com/song_search_v2?keyword=${encode(keyword)}" +
            "&page=${page.coerceAtLeast(0) + 1}&pagesize=${limit.coerceIn(1, 50)}&platform=WebFilter" +
            "&userid=-1&clientver=2000&iscorrection=1&privilege_filter=0&filter=10"
        val text = fetch(url) ?: return@withContext emptyList()
        val response = runCatching { json.decodeFromString<KugouSearchResponse>(text) }.getOrNull()
        response?.data?.lists.orEmpty().mapNotNull { song ->
            if (song.fileHash.isBlank()) return@mapNotNull null
            SongCandidate(
                source = MusicSource.KUGOU,
                id = song.fileHash,
                // SongName 自带版本后缀（实测「晴天 (温柔女声版)」「晴天 (Live)」）。
                // 注意别换成 OriSongName —— 那是剥掉后缀的原始曲名，会把版本信息藏掉
                name = song.songName,
                artist = song.singerName,
                album = song.albumName,
                coverUrl = coverUrlOf(song.image),
                durationMs = song.duration * 1000L,
                publishedAtMs = parsePublishedAtMs(song.publishDate),
            )
        }
    }

    override suspend fun lyric(candidate: SongCandidate): Pair<String, String?> =
        withContext(Dispatchers.IO) {
            if (candidate.id.isBlank()) return@withContext "" to null
            val searchUrl = "https://krcs.kugou.com/search?ver=1&man=yes&client=mobi" +
                "&keyword=&duration=&hash=${encode(candidate.id)}&album_audio_id="
            val searchText = fetch(searchUrl) ?: return@withContext "" to null
            val lyricInfo = runCatching {
                json.decodeFromString<KugouLyricSearchResponse>(searchText)
            }.getOrNull()?.candidates?.firstOrNull { it.id.isNotBlank() && it.accesskey.isNotBlank() }
                ?: return@withContext "" to null

            val downloadUrl = "https://lyrics.kugou.com/download?ver=1&client=pc" +
                "&id=${encode(lyricInfo.id)}&accesskey=${encode(lyricInfo.accesskey)}" +
                "&fmt=lrc&charset=utf8"
            val downloadText = fetch(downloadUrl) ?: return@withContext "" to null
            val encoded = runCatching {
                json.decodeFromString<KugouLyricDownloadResponse>(downloadText)
            }.getOrNull()?.content.orEmpty()
            val lrc = runCatching {
                String(android.util.Base64.decode(encoded, android.util.Base64.DEFAULT))
            }.getOrNull().orEmpty()
            lrc.removePrefix("\uFEFF") to null
        }

    /** 搜索接口给的 Image 形如 `http://imge.kugou.com/stdmusic/{size}/xxx.jpg` */
    private fun coverUrlOf(image: String): String? =
        image.takeIf { it.isNotBlank() }
            ?.replace("{size}", "480")
            ?.replace("http://", "https://")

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
        private var instance: KugouProvider? = null

        fun get(): KugouProvider =
            instance ?: synchronized(this) {
                instance ?: KugouProvider().also { instance = it }
            }
    }
}

@Serializable
private data class KugouSearchResponse(val data: KugouSearchData? = null)

@Serializable
private data class KugouSearchData(val lists: List<KugouSong> = emptyList())

@Serializable
private data class KugouSong(
    @SerialName("FileHash") val fileHash: String = "",
    @SerialName("SongName") val songName: String = "",
    @SerialName("SingerName") val singerName: String = "",
    @SerialName("AlbumName") val albumName: String = "",
    @SerialName("AlbumID") val albumId: String = "",
    @SerialName("Duration") val duration: Long = 0L,
    @SerialName("Image") val image: String = "",
    /** 发行日期，形如 "2026-09-30"；Publish/PublishAge/PublishTime 都不是日期，别用 */
    @SerialName("PublishDate") val publishDate: JsonElement? = null,
)

@Serializable
private data class KugouLyricSearchResponse(
    val candidates: List<KugouLyricCandidate> = emptyList(),
)

@Serializable
private data class KugouLyricCandidate(
    val id: String = "",
    val accesskey: String = "",
)

@Serializable
private data class KugouLyricDownloadResponse(val content: String = "")
