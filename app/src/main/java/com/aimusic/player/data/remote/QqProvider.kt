package com.aimusic.player.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.concurrent.TimeUnit

/**
 * QQ 音乐音源（公开 web 接口，无需登录）。
 *
 * 编码坑：响应头一律声明 `charset=utf-8`，但**不同接口/不同时刻的 body 可能是 UTF-8 也可能是 GBK**，
 * 所以不信任响应头，统一用 [decode] 嗅探：先严格按 UTF-8 解，出现非法字节再退回 GBK。
 */
class QqProvider private constructor() : MusicProvider {

    override val source: MusicSource = MusicSource.QQ

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", USER_AGENT)
                    // 歌词/搜索接口都校验 Referer
                    .header("Referer", "https://y.qq.com/portal/player.html")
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
        // 同一 songmid 偶尔在结果里重复出现（同曲不同版本）；列表 key 与下载 key 都按 id 去重，
        // 重复项会让 Compose LazyColumn 的 key 冲突直接闪退，这里先按 songmid 去重
        searchSongs(keyword, limit, page).distinctBy { it.songmid }.mapNotNull { song ->
            if (song.songmid.isBlank() || song.songmid == "0") return@mapNotNull null
            SongCandidate(
                source = MusicSource.QQ,
                id = song.songmid,
                // QQ 的 songname 自带版本后缀（实测「晴天 (Live)」「晴天 (深情版)」），
                // 直接展示即可，不要改读其它被清洗过的字段
                name = song.songname,
                artist = song.singer.joinToString("/") { it.name },
                album = song.albumname,
                coverUrl = coverUrlOf(song.albummid),
                durationMs = song.interval * 1000L,
                // pubtime 是发行时间；缺失或类型异常时保持 null（不伪造时间）
                publishedAtMs = parsePublishedAtMs(song.pubtime),
            )
        }
    }

    /**
     * 搜索候选歌曲，按可靠性依次降级：
     * 1. 新版签名网关 `u.y.qq.com/cgi-bin/musics.fcg?sign=...`（`DoSearchForQQMusicDesktop`）
     * 2. 公开旧接口 `c.y.qq.com/soso/fcgi-bin/search_for_qq_cp`（及 `client_search_cp` 兜底）
     * 3. 移动端聚合网关 `u.y.qq.com/cgi-bin/musicu.fcg`（`DoSearchForQQMusicMobile`）
     */
    private fun searchSongs(keyword: String, limit: Int, page: Int): List<QqSong> {
        searchSongsViaSignedGateway(keyword, limit, page).takeIf { it.isNotEmpty() }?.let { return it }

        for (path in SEARCH_PATHS) {
            val url = "https://c.y.qq.com/soso/fcgi-bin/$path?w=${encode(keyword)}" +
                "&format=json&n=$limit&p=${page.coerceAtLeast(0) + 1}&cr=1&t=0"
            val text = fetch(url) ?: continue
            val songs = runCatching { json.decodeFromString<QqSearchResponse>(text) }
                .getOrNull()?.data?.song?.list.orEmpty()
            if (songs.isNotEmpty()) return songs
        }

        searchSongsViaMobileGateway(keyword, limit, page).takeIf { it.isNotEmpty() }?.let { return it }
        return emptyList()
    }

    private fun searchSongsViaSignedGateway(keyword: String, limit: Int, page: Int): List<QqSong> {
        val body = signedSearchBody(keyword, searchType = 0, limit = limit, page = page) ?: return emptyList()
        val list = body["song"]?.jsonObject?.get("list")?.jsonArray ?: return emptyList()
        return parseGatewaySongArray(list)
    }

    private fun searchSongsViaMobileGateway(keyword: String, limit: Int, page: Int): List<QqSong> {
        val body = mobileSearchBody(keyword, searchType = 0, limit = limit, page = page) ?: return emptyList()
        val list = body["item_song"]?.jsonArray
            ?: body["song"]?.jsonObject?.get("list")?.jsonArray
            ?: return emptyList()
        return parseGatewaySongArray(list)
    }

    private fun parseGatewaySongArray(list: JsonArray): List<QqSong> = list.mapNotNull { elem ->
        val obj = elem as? JsonObject ?: return@mapNotNull null
        val mid = obj["mid"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: obj["songmid"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (mid.isBlank() || mid == "0") return@mapNotNull null
        val title = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: obj["songname"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val subtitle = obj["subtitle"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val displayTitle = if (subtitle.isNotBlank() && !title.contains(subtitle, ignoreCase = true)) {
            "$title ($subtitle)"
        } else {
            title
        }
        val albumObj = obj["album"] as? JsonObject
        val albumMid = albumObj?.get("mid")?.jsonPrimitive?.contentOrNull
            ?: obj["albummid"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val albumName = albumObj?.get("name")?.jsonPrimitive?.contentOrNull
            ?: obj["albumname"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val singers = (obj["singer"] as? JsonArray).orEmpty().mapNotNull { s ->
            val name = (s as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull
            if (name.isNullOrBlank()) null else QqSinger(name = name)
        }
        val interval = obj["interval"]?.jsonPrimitive?.longOrNull ?: 0L
        val pubtime = obj["time_public"] ?: obj["pubtime"]
        QqSong(
            songmid = mid,
            songname = displayTitle,
            albummid = albumMid,
            albumname = albumName,
            interval = interval,
            pubtime = pubtime,
            singer = singers,
        )
    }

    /**
     * 调用 QQ 新版签名搜索接口，返回 `data.body` JSON 对象（供单曲/歌手/专辑/歌单/歌词搜索复用）。
     */
    internal fun signedSearchBody(
        keyword: String,
        searchType: Int,
        limit: Int,
        page: Int,
    ): JsonObject? {
        val payload = QqSearchSign.buildDesktopSearchBody(keyword, searchType, limit, page)
        val sign = QqSearchSign.createSign(payload)
        val url = "https://u.y.qq.com/cgi-bin/musics.fcg?sign=$sign"
        val text = postJson(url, payload, userAgent = QQ_APP_USER_AGENT) ?: return null
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        val svc = root["music.search.SearchCgiService"] as? JsonObject ?: return null
        if (svc["code"]?.jsonPrimitive?.intOrNull != 0) return null
        return svc["data"]?.jsonObject?.get("body") as? JsonObject
    }

    /**
     * 调用 QQ 移动端搜索接口 `u.y.qq.com/cgi-bin/musicu.fcg`，返回 `req_0.data.body` JSON 对象。
     */
    internal fun mobileSearchBody(
        keyword: String,
        searchType: Int,
        limit: Int,
        page: Int,
    ): JsonObject? {
        val payload = QqSearchSign.buildMobileSearchBody(keyword, searchType, limit, page)
        val root = postMusicu(payload) ?: return null
        val req0 = root["req_0"] as? JsonObject ?: return null
        if (req0["code"]?.jsonPrimitive?.intOrNull != 0) return null
        return req0["data"]?.jsonObject?.get("body") as? JsonObject
    }

    /** 向 `u.y.qq.com/cgi-bin/musicu.fcg` 发送通用 JSON POST 请求 */
    internal fun postMusicu(payload: String): JsonObject? {
        val text = postJson(
            url = "https://u.y.qq.com/cgi-bin/musicu.fcg",
            payload = payload,
            userAgent = USER_AGENT,
        ) ?: return null
        return runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
    }

    internal fun fetchText(url: String): String? = fetch(url)

    private fun postJson(url: String, payload: String, userAgent: String): String? = try {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Referer", "https://y.qq.com/")
            .header("Origin", "https://y.qq.com")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        client.newCall(req).execute().use { response ->
            if (response.isSuccessful) decode(response.body.bytes()) else null
        }
    } catch (_: Exception) {
        null
    }

    override suspend fun lyric(candidate: SongCandidate): Pair<String, String?> =
        withContext(Dispatchers.IO) {
            val url = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg" +
                "?songmid=${encode(candidate.id)}&format=json&nobase64=1&g_tk=5381&trans=1"
            val text = fetch(url) ?: return@withContext "" to null
            val response = runCatching { json.decodeFromString<QqLyricResponse>(text) }.getOrNull()
                ?: return@withContext "" to null
            val lrc = response.lyric?.let { unescapeHtml(it) }.orEmpty()
            val trans = response.trans?.takeIf { it.isNotBlank() }?.let { unescapeHtml(it) }
            lrc to trans
        }

    /** 专辑封面：由 albummid 直接拼 URL，不需要额外请求 */
    private fun coverUrlOf(albumMid: String): String? =
        albumMid.takeIf { it.isNotBlank() }
            ?.let { "https://y.gtimg.cn/music/photo_new/T002R500x500M000$it.jpg" }

    /** QQ 接口不信任响应头声明的编码，按字节嗅探 UTF-8 / GBK */
    private fun fetch(url: String): String? = try {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (response.isSuccessful) decode(response.body.bytes()) else null
        }
    } catch (_: Exception) {
        null
    }

    private fun decode(bytes: ByteArray): String = try {
        // 严格模式：遇到非法 UTF-8 序列就抛异常，说明其实是 GBK
        UTF8_STRICT.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: Exception) {
        String(bytes, GBK)
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    /** 歌词里可能带 HTML 实体（`&apos;` 等） */
    private fun unescapeHtml(text: String): String = text
        .replace("&apos;", "'")
        .replace("&#39;", "'")
        .replace("&quot;", "\"")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")

    companion object {
        private val GBK: Charset = Charset.forName("GBK")
        private val UTF8_STRICT: Charset = Charset.forName("UTF-8")

        /** 搜索路径：`search_for_qq_cp` 可用，`client_search_cp` 已 500（保留兜底） */
        private val SEARCH_PATHS = listOf("search_for_qq_cp", "client_search_cp")

        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

        private const val QQ_APP_USER_AGENT = "QQMusic 14090508(android 12)"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        @Volatile
        private var instance: QqProvider? = null

        fun get(): QqProvider =
            instance ?: synchronized(this) {
                instance ?: QqProvider().also { instance = it }
            }
    }
}

@Serializable
private data class QqSearchResponse(val data: QqSearchData? = null)

@Serializable
private data class QqSearchData(val song: QqSongList? = null)

@Serializable
private data class QqSongList(val list: List<QqSong> = emptyList())

@Serializable
private data class QqSong(
    val songmid: String = "",
    val songname: String = "",
    val albummid: String = "",
    val albumname: String = "",
    val interval: Long = 0L,
    /** 发行时间：不同接口可能给数字时间戳或 "yyyy-MM-dd" 字符串，按任意 JSON 收 */
    val pubtime: JsonElement? = null,
    val singer: List<QqSinger> = emptyList(),
)

@Serializable
private data class QqSinger(val name: String = "")

@Serializable
private data class QqLyricResponse(val lyric: String? = null, val trans: String? = null)
