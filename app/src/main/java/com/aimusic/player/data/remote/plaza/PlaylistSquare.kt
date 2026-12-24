package com.aimusic.player.data.remote.plaza

import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.remote.SongCandidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.concurrent.TimeUnit

/**
 * 歌单广场（QQ 音乐公开 web 接口，无需登录）。
 *
 * 三个接口分工：
 * - `fcg_get_diss_tag_conf.fcg` → 分类/排序的元数据（一次拉完，基本不变，调用方自己缓存）
 * - `fcg_get_diss_by_tag.fcg`   → 按分类 + 排序翻页拿歌单
 * - `fcg_ucc_getcdinfo_byids_cp.fcg` → 单个歌单里的歌
 *
 * 编码坑与 [com.aimusic.player.data.remote.QqProvider] 完全一致：响应头声明的 utf-8 不可信，按字节嗅探。
 */
object PlaylistSquare {

    /** 分类下的排序方式（最新/最热/评分/默认） */
    data class Sort(val id: Int, val name: String)

    /** 一个分类（国语/粤语/摇滚…），[sorts] 是该分类支持的排序方式 */
    data class Category(val id: Int, val name: String, val sorts: List<Sort>)

    /** 分类分组（热门/语种/风格/场景/情感…），界面按分组展示可减少一屏塞不下的拥挤 */
    data class CategoryGroup(val name: String, val categories: List<Category>)

    data class Playlist(
        val dissId: String,
        val name: String,
        val coverUrl: String?,
        val listenCount: Long,
        val creator: String?,
        val intro: String?,
    )

    /** 一页歌单 + 总数（用来判断还能不能继续翻） */
    data class Page(val total: Int, val lists: List<Playlist>) {
        val isEmpty: Boolean get() = lists.isEmpty()
    }

    data class Detail(
        val dissId: String,
        val name: String,
        val coverUrl: String?,
        val creator: String?,
        val description: String?,
        val songs: List<SongCandidate>,
        /** 歌单标称歌曲总数（接口 `songnum`）；小于 [songs] 时以下发的条数为准 */
        val songCount: Int = 0,
    )

    /**
     * 分类 + 排序元数据。
     *
     * 接口偶尔会漏掉 `allsorts`（分组里个别分类没有排序表），这时补一份默认排序，
     * 否则界面上切到那个分类会让排序 chips 直接消失。
     */
    suspend fun categories(): List<CategoryGroup> = withContext(Dispatchers.IO) {
        val text = fetch("$TAG_CONF_PATH?format=json") ?: return@withContext emptyList()
        val response = runCatching { json.decodeFromString<TagConfResponse>(text) }.getOrNull()
            ?: return@withContext emptyList()
        response.data?.categories.orEmpty().mapNotNull { group ->
            val categories = group.items.mapNotNull { item ->
                val id = item.categoryId
                val name = item.categoryName
                if (id <= 0 || name.isBlank()) return@mapNotNull null
                val sorts = item.allsorts
                    .mapNotNull { sort -> sort.sortName.takeIf { it.isNotBlank() }?.let { Sort(sort.sortId, it) } }
                    .ifEmpty { DEFAULT_SORTS }
                Category(id = id, name = name, sorts = sorts)
            }
            if (categories.isEmpty()) null else CategoryGroup(group.categoryGroupName, categories)
        }
    }

    /**
     * 按分类翻页拿歌单。
     *
     * [offset] / [limit] 是本项目统一的分页语义，QQ 那边用的是**闭区间** `sin..ein`，这里换算掉，
     * 免得每个调用点自己记住"要减一"。
     */
    suspend fun playlists(
        categoryId: Int,
        sortId: Int,
        offset: Int,
        limit: Int,
    ): Page = withContext(Dispatchers.IO) {
        val start = offset.coerceAtLeast(0)
        val end = (start + limit.coerceAtLeast(1) - 1)
        val url = "$DISS_BY_TAG_PATH?picmid=1&g_tk=5381&loginUin=0&hostUin=0&format=json" +
            "&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0" +
            "&categoryId=$categoryId&sortId=$sortId&sin=$start&ein=$end"
        val text = fetch(url) ?: return@withContext Page(0, emptyList())
        val response = runCatching { json.decodeFromString<DissListResponse>(text) }.getOrNull()
            ?: return@withContext Page(0, emptyList())
        val data = response.data ?: return@withContext Page(0, emptyList())
        Page(
            total = data.sum,
            lists = data.list.distinctBy { it.dissid }.mapNotNull { item ->
                val id = item.dissid
                val name = item.dissname
                if (id.isBlank() || name.isBlank()) return@mapNotNull null
                Playlist(
                    dissId = id,
                    name = name,
                    coverUrl = httpsCover(item.imgurl),
                    listenCount = item.listennum,
                    creator = item.creator?.name?.takeIf { it.isNotBlank() },
                    intro = item.introduction?.takeIf { it.isNotBlank() },
                )
            },
        )
    }

    /** 歌单详情（含全部歌曲）。QQ 这个接口一次就把整张歌单的 songlist 给全，不需要分页 */
    suspend fun detail(dissId: String): Detail? = withContext(Dispatchers.IO) {
        val url = "$CD_INFO_PATH?type=1&json=1&utf8=1&onlysong=0&disstid=${encode(dissId)}" +
            "&format=json&g_tk=5381&loginUin=0&hostUin=0&inCharset=utf8&outCharset=utf-8" +
            "&notice=0&platform=yqq.json&needNewCode=0"
        val text = fetch(url) ?: return@withContext null
        val response = runCatching { json.decodeFromString<CdInfoResponse>(text) }.getOrNull()
            ?: return@withContext null
        val info = response.cdlist.firstOrNull() ?: return@withContext null
        val songs = info.songlist.distinctBy { it.songmid }.mapNotNull { song ->
            val mid = song.songmid
            if (mid.isBlank() || mid == "0") return@mapNotNull null
            SongCandidate(
                source = MusicSource.QQ,
                id = mid,
                name = song.songname,
                artist = song.singer.joinToString("/") { it.name },
                album = song.albumname,
                coverUrl = albumCover(song.albummid),
                durationMs = song.interval * 1000L,
                // QQ 歌单接口不给发行时间，保持 null 而不是拿歌单创建时间充数
                publishedAtMs = null,
            )
        }
        Detail(
            dissId = info.disstid.ifBlank { dissId },
            name = info.dissname,
            coverUrl = httpsCover(info.logo),
            creator = null,
            description = info.desc?.takeIf { it.isNotBlank() },
            songs = songs,
            songCount = if (info.songnum > songs.size) info.songnum else songs.size,
        )
    }

    // ---------------- 内部 ----------------

    /** QQ 的封面字段是 `http://`，Android 9+ 默认禁明文，统一升到 https（实测同一路径 https 可用） */
    private fun httpsCover(url: String?): String? =
        url?.takeIf { it.isNotBlank() }?.replaceFirst("http://", "https://")

    private fun albumCover(albumMid: String): String? =
        albumMid.takeIf { it.isNotBlank() }
            ?.let { "https://y.gtimg.cn/music/photo_new/T002R500x500M000$it.jpg" }

    private fun fetch(url: String): String? = try {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (response.isSuccessful) decode(response.body.bytes()) else null
        }
    } catch (_: Exception) {
        null
    }

    /** 不信响应头：先严格解 UTF-8，非法字节说明其实是 GBK */
    private fun decode(bytes: ByteArray): String = try {
        UTF8_STRICT.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: Exception) {
        String(bytes, GBK)
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private const val TAG_CONF_PATH = "https://c.y.qq.com/splcloud/fcgi-bin/fcg_get_diss_tag_conf.fcg"
    private const val DISS_BY_TAG_PATH = "https://c.y.qq.com/splcloud/fcgi-bin/fcg_get_diss_by_tag.fcg"
    private const val CD_INFO_PATH = "https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg"

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private val DEFAULT_SORTS = listOf(
        Sort(2, "最新"),
        Sort(3, "最热"),
        Sort(4, "评分"),
    )

    private val GBK: Charset = Charset.forName("GBK")
    private val UTF8_STRICT: Charset = Charset.forName("UTF-8")

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", USER_AGENT)
                    // 三个接口都校验 Referer，缺了会返回 code:-1 或空 data
                    .header("Referer", "https://y.qq.com/")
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
private data class TagConfResponse(val data: TagConfData? = null)

@Serializable
private data class TagConfData(val categories: List<TagConfGroup> = emptyList())

@Serializable
private data class TagConfGroup(
    val categoryGroupName: String = "",
    val items: List<TagConfItem> = emptyList(),
)

@Serializable
private data class TagConfItem(
    val categoryId: Int = 0,
    val categoryName: String = "",
    val allsorts: List<TagConfSort> = emptyList(),
)

@Serializable
private data class TagConfSort(val sortId: Int = 0, val sortName: String = "")

@Serializable
private data class DissListResponse(val data: DissListData? = null)

@Serializable
private data class DissListData(
    val sum: Int = 0,
    val list: List<DissItem> = emptyList(),
)

@Serializable
private data class DissItem(
    val dissid: String = "",
    val dissname: String = "",
    val imgurl: String? = null,
    val listennum: Long = 0L,
    val introduction: String? = null,
    val creator: DissCreator? = null,
)

@Serializable
private data class DissCreator(val name: String = "")

@Serializable
private data class CdInfoResponse(val cdlist: List<CdInfo> = emptyList())

@Serializable
private data class CdInfo(
    val disstid: String = "",
    val dissname: String = "",
    val logo: String? = null,
    val desc: String? = null,
    val songnum: Int = 0,
    val songlist: List<CdSong> = emptyList(),
)

@Serializable
private data class CdSong(
    val songmid: String = "",
    val songname: String = "",
    val albummid: String = "",
    val albumname: String = "",
    val interval: Long = 0L,
    val singer: List<CdSinger> = emptyList(),
)

@Serializable
private data class CdSinger(val name: String = "")
