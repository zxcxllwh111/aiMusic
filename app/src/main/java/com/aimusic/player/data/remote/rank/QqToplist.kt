package com.aimusic.player.data.remote.rank

import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.remote.SongCandidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
import java.util.concurrent.TimeUnit

/** 一个榜单（如「热歌榜」），[topId] 是 QQ 音乐的榜单 id */
data class RankChart(
    val topId: Int,
    val title: String,
    /** 榜单更新日期，如 `2026-10-25` */
    val updateTime: String? = null,
    val coverUrl: String? = null,
    /** 榜单简介（QQ 原文里带 `<br>`，展示前会清洗） */
    val intro: String? = null,
)

/** 榜单分组：巅峰榜 / 地区榜 / 特色榜 / 全球榜 */
data class RankGroup(
    val name: String,
    val charts: List<RankChart>,
)

/** 榜单详情（一次拉一页） */
data class RankDetail(
    val topId: Int,
    val title: String,
    /** 「热歌榜 第298天」这类副标题 */
    val subtitle: String? = null,
    val updateTime: String? = null,
    val intro: String? = null,
    val coverUrl: String? = null,
    val total: Int = 0,
    val songs: List<SongCandidate> = emptyList(),
)

/**
 * QQ 音乐排行榜（公开 web 接口，无需登录、无签名）。
 *
 * 青听的排行榜页就是这套 `musicToplist` 接口拼出来的：4 组共 30 个榜，
 * 覆盖热歌/飙升/新歌/地区/特色/公告牌/Melon/公信榜。这里把「组列表 + 榜单歌曲」
 * 两件事做成独立数据源，和爱音乐自己的搜索/下载链路完全解耦——
 * 榜单只负责"告诉我有哪些歌"，真正下载/试听还是走原来的 ResolveChain。
 *
 * 编码坑同 [com.aimusic.player.data.remote.QqProvider]：QQ 的响应头不可信，
 * 偶尔是 GBK，所以统一按字节嗅探。
 */
object QqToplist {

    private const val ENDPOINT = "https://u.y.qq.com/cgi-bin/musicu.fcg"

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    /** 榜单分组（4 组），带缓存意识的调用方可以自己存 */
    suspend fun groups(): List<RankGroup> = withContext(Dispatchers.IO) {
        val body = """{"comm":{"ct":24,"cv":0},"req_0":{"module":"musicToplist.ToplistInfoServer","method":"GetAll","param":{}}}"""
        val text = post(body) ?: throw IllegalStateException("排行榜列表请求失败（网络或接口变更）")
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw IllegalStateException("排行榜列表返回了无法解析的内容")
        val groups = root["req_0"]?.jsonObject?.get("data")?.jsonObject
            ?.get("group") as? JsonArray
            ?: throw IllegalStateException(
                "排行榜列表结构异常：" + (root["req_0"]?.jsonObject?.get("code")?.jsonPrimitive?.contentOrNull ?: "无数据"),
            )
        groups.mapNotNull { element ->
            val group = element as? JsonObject ?: return@mapNotNull null
            val charts = (group["toplist"] as? JsonArray).orEmpty()
                .mapNotNull { item -> parseChart(item as? JsonObject ?: return@mapNotNull null) }
            if (charts.isEmpty()) null
            else RankGroup(
                name = group["groupName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                charts = charts,
            )
        }
    }

    /**
     * 榜单歌曲。
     *
     * @param offset 从第几首开始（0 起）
     * @param num    一次取几首（QQ 单页上限 100 左右，这里默认 30）
     */
    suspend fun detail(topId: Int, offset: Int = 0, num: Int = 30): RankDetail =
        withContext(Dispatchers.IO) {
            val body = """{"comm":{"ct":24,"cv":0},"req_0":{"module":"musicToplist.ToplistInfoServer","method":"GetDetail","param":{"topId":$topId,"offset":$offset,"num":$num,"period":""}}}"""
            val text = post(body) ?: throw IllegalStateException("榜单详情请求失败（网络或接口变更）")
            val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                ?: throw IllegalStateException("榜单详情返回了无法解析的内容")
            val data = root["req_0"]?.jsonObject?.get("data")?.jsonObject
                ?: throw IllegalStateException("榜单详情结构异常")
            // 榜单头信息在 data.data 里，歌曲在 data.songInfoList
            val header = data["data"] as? JsonObject
            val songs = (data["songInfoList"] as? JsonArray).orEmpty()
                .mapNotNull { parseSong(it as? JsonObject ?: return@mapNotNull null) }
            RankDetail(
                topId = topId,
                title = header?.get("title")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: "榜单 $topId",
                subtitle = header?.get("titleDetail")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                updateTime = header?.get("updateTime")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                intro = header?.get("intro")?.jsonPrimitive?.contentOrNull?.let { cleanText(it) },
                // 详情里的封面字段和榜单列表不是同一套，两个都试一下
                coverUrl = listOf("frontPicUrl", "headPicUrl", "mbHeadPicUrl", "logoImgURL")
                    .firstNotNullOfOrNull { key ->
                        header?.get(key)?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    }
                    ?.replaceFirst("http://", "https://"),
                total = header?.get("totalNum")?.jsonPrimitive?.intOrNull ?: songs.size,
                songs = songs,
            )
        }

    private fun parseChart(item: JsonObject): RankChart? {
        val topId = item["topId"]?.jsonPrimitive?.intOrNull ?: return null
        val title = item["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val cover = listOf("headPicUrl", "frontPicUrl", "mbHeadPicUrl", "logoImgURL")
            .firstNotNullOfOrNull { key ->
                item[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            }
        return RankChart(
            topId = topId,
            title = title,
            updateTime = item["updateTime"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
            coverUrl = cover?.replaceFirst("http://", "https://"),
            intro = item["intro"]?.jsonPrimitive?.contentOrNull?.let { cleanText(it) },
        )
    }

    private fun parseSong(item: JsonObject): SongCandidate? {
        val mid = item["mid"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it != "0" } ?: return null
        val name = item["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val singers = (item["singer"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
        val album = item["album"] as? JsonObject
        val albumMid = album?.get("mid")?.jsonPrimitive?.contentOrNull.orEmpty()
        val interval = item["interval"]?.jsonPrimitive?.longOrNull ?: 0L
        return SongCandidate(
            source = MusicSource.QQ,
            id = mid,
            name = name,
            artist = singers.joinToString("/"),
            album = album?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty(),
            // 专辑 mid 直接拼封面，不用额外请求
            coverUrl = albumMid.takeIf { it.isNotBlank() }
                ?.let { "https://y.gtimg.cn/music/photo_new/T002R500x500M000$it.jpg" },
            durationMs = interval * 1000L,
        )
    }

    /** QQ 的简介里混着 `<br>` 和 HTML 实体 */
    private fun cleanText(raw: String): String = raw
        .replace(Regex("""<\s*br\s*/?\s*>""", RegexOption.IGNORE_CASE), "\n")
        .replace("&nbsp;", " ")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")
        .trim()

    private fun post(body: String): String? = try {
        val request = Request.Builder()
            .url(ENDPOINT)
            .post(body.toByteArray(Charsets.UTF_8).toRequestBody(JSON_MEDIA))
            .header("User-Agent", USER_AGENT)
            .header("Referer", "https://y.qq.com/")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) null else decode(response.body?.bytes() ?: ByteArray(0))
        }
    } catch (_: Exception) {
        null
    }

    /** 响应头一律声明 utf-8，但 body 有时是 GBK：按字节嗅探 */
    private fun decode(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: Exception) {
        String(bytes, java.nio.charset.Charset.forName("GBK"))
    }
}
