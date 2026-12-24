package com.aimusic.player.data.remote

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 在线搜索增强服务：
 * - 实时热搜（酷狗公开接口 + 本地精选兜底，15 分钟缓存）
 * - 多平台实时联想（QQ / 网易云 / 酷我 / 酷狗，5 分钟内存缓存）
 * - 「全部」多音源聚合单曲搜索（并发请求 + 轮询交错合并）
 * - 多分类搜索（歌手 / 专辑 / 歌单 / 歌词）
 * - 歌手 / 专辑 / 歌单详情拉取（统一转为 [SearchDetailResult]）
 */
class SearchExtrasService private constructor() {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private data class CacheEntry<T>(val value: T, val expiresAtMs: Long)

    @Volatile
    private var hotCache: CacheEntry<List<String>>? = null

    private val suggestCache = ConcurrentHashMap<String, CacheEntry<List<String>>>()

    // =========================================================================
    // 1. 热搜 & 实时联想
    // =========================================================================

    suspend fun hotKeywords(): List<String> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        hotCache?.takeIf { it.expiresAtMs > now && it.value.isNotEmpty() }?.let { return@withContext it.value }

        val live = runCatching {
            val text = get(
                url = "https://msearch.kugou.com/api/v3/search/hot?format=json&plat=0&count=20",
                referer = "https://www.kugou.com/",
            ) ?: return@runCatching emptyList()
            val root = json.parseToJsonElement(text).jsonObject
            val info = root["data"]?.jsonObject?.get("info") as? JsonArray ?: return@runCatching emptyList()
            info.mapNotNull { item ->
                (item as? JsonObject)?.get("keyword")?.jsonPrimitive?.contentOrNull?.trim()
                    ?.takeIf { it.isNotBlank() }
            }.distinct().take(16)
        }.getOrDefault(emptyList())

        val result = if (live.isNotEmpty()) live else FALLBACK_HOT_KEYWORDS
        hotCache = CacheEntry(result, now + HOT_CACHE_TTL_MS)
        result
    }

    suspend fun suggest(keyword: String, filter: SearchSourceFilter): List<String> = withContext(Dispatchers.IO) {
        val q = keyword.trim()
        if (q.isEmpty()) return@withContext emptyList()
        val now = System.currentTimeMillis()
        val cacheKey = "${filter.name}|${q.lowercase()}"
        suggestCache[cacheKey]?.takeIf { it.expiresAtMs > now }?.let { return@withContext it.value }

        val items = when (filter) {
            SearchSourceFilter.ALL -> coroutineScope {
                val qq = async { suggestQq(q) }
                val wy = async { suggestNetease(q) }
                val kw = async { suggestKuwo(q) }
                val kg = async { suggestKugou(q) }
                interleaveMerge(
                    lists = listOf(qq.await(), wy.await(), kw.await(), kg.await()),
                    keyOf = { it.lowercase() },
                    limit = MAX_SUGGESTIONS,
                )
            }

            SearchSourceFilter.QQ -> suggestQq(q).ifEmpty { suggestNetease(q) }
            SearchSourceFilter.NETEASE -> suggestNetease(q).ifEmpty { suggestQq(q) }
            SearchSourceFilter.KUWO -> suggestKuwo(q).ifEmpty { suggestQq(q) }
            SearchSourceFilter.KUGOU -> suggestKugou(q).ifEmpty { suggestQq(q) }
            SearchSourceFilter.QISHUI -> suggestNetease(q).ifEmpty { suggestQq(q) }
        }.take(MAX_SUGGESTIONS)

        if (suggestCache.size > MAX_SUGGEST_CACHE_SIZE) {
            suggestCache.entries.removeIf { it.value.expiresAtMs <= now }
            if (suggestCache.size > MAX_SUGGEST_CACHE_SIZE) suggestCache.clear()
        }
        if (items.isNotEmpty()) {
            suggestCache[cacheKey] = CacheEntry(items, now + SUGGEST_CACHE_TTL_MS)
        }
        items
    }

    private fun suggestQq(keyword: String): List<String> = runCatching {
        val text = get(
            url = "https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg?is_xml=0&format=json&key=${encode(keyword)}",
            referer = "https://y.qq.com/portal/player.html",
        ) ?: return@runCatching emptyList()
        val data = json.parseToJsonElement(text).jsonObject["data"] as? JsonObject ?: return@runCatching emptyList()
        val out = LinkedHashSet<String>()
        fun collect(section: String, appendSinger: Boolean) {
            val list = data[section]?.jsonObject?.get("itemlist") as? JsonArray ?: return
            for (el in list) {
                val obj = el as? JsonObject ?: continue
                val name = cleanSearchText(obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty())
                if (name.isBlank()) continue
                val singer = cleanSearchText(obj["singer"]?.jsonPrimitive?.contentOrNull.orEmpty())
                out += if (appendSinger && singer.isNotBlank() && !name.contains(singer, ignoreCase = true)) {
                    "$name $singer"
                } else {
                    name
                }
            }
        }
        collect("song", appendSinger = true)
        collect("singer", appendSinger = false)
        collect("album", appendSinger = false)
        out.take(MAX_SUGGESTIONS)
    }.getOrDefault(emptyList())

    private fun suggestNetease(keyword: String): List<String> = runCatching {
        val text = get(
            url = "https://music.163.com/api/search/suggest/web?s=${encode(keyword)}&limit=8",
            referer = "https://music.163.com/",
        ) ?: return@runCatching emptyList()
        val result = json.parseToJsonElement(text).jsonObject["result"] as? JsonObject ?: return@runCatching emptyList()
        val out = LinkedHashSet<String>()
        (result["songs"] as? JsonArray)?.forEach { el ->
            val obj = el as? JsonObject ?: return@forEach
            val name = cleanSearchText(obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty())
            val artist = (obj["artists"] as? JsonArray)?.firstOrNull()
                ?.let { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }.orEmpty()
            if (name.isNotBlank()) {
                out += if (artist.isNotBlank()) "$name $artist" else name
            }
        }
        (result["artists"] as? JsonArray)?.forEach { el ->
            val name = cleanSearchText((el as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty())
            if (name.isNotBlank()) out += name
        }
        (result["albums"] as? JsonArray)?.forEach { el ->
            val name = cleanSearchText((el as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty())
            if (name.isNotBlank()) out += name
        }
        out.take(MAX_SUGGESTIONS)
    }.getOrDefault(emptyList())

    private fun suggestKuwo(keyword: String): List<String> = runCatching {
        val text = get(
            url = "https://tips.kuwo.cn/t.s?corp=kuwo&newver=3&p2p=1&notrace=0&c=mbox&w=${encode(keyword)}&encoding=utf8&rformat=json",
            referer = "https://www.kuwo.cn/",
        ) ?: return@runCatching emptyList()
        val root = parseKuwoObject(text) ?: return@runCatching emptyList()
        val items = root["WORDITEMS"] as? JsonArray ?: return@runCatching emptyList()
        items.mapNotNull { el ->
            cleanSearchText((el as? JsonObject)?.get("RELWORD")?.jsonPrimitive?.contentOrNull.orEmpty())
                .takeIf { it.isNotBlank() }
        }.distinct().take(MAX_SUGGESTIONS)
    }.getOrDefault(emptyList())

    private fun suggestKugou(keyword: String): List<String> = runCatching {
        val text = get(
            url = "https://searchtip.kugou.com/getSearchTip?MusicTipCount=10&keyword=${encode(keyword)}",
            referer = "https://www.kugou.com/",
        ) ?: return@runCatching emptyList()
        val data = json.parseToJsonElement(text).jsonObject["data"] as? JsonArray ?: return@runCatching emptyList()
        val out = LinkedHashSet<String>()
        data.forEach { group ->
            val records = (group as? JsonObject)?.get("RecordDatas") as? JsonArray ?: return@forEach
            records.forEach { rec ->
                val hint = cleanSearchText((rec as? JsonObject)?.get("HintInfo")?.jsonPrimitive?.contentOrNull.orEmpty())
                if (hint.isNotBlank()) out += hint
            }
        }
        out.take(MAX_SUGGESTIONS)
    }.getOrDefault(emptyList())

    // =========================================================================
    // 2. 「全部」聚合单曲搜索
    // =========================================================================

    suspend fun searchSongsAggregated(
        context: Context,
        keyword: String,
        page: Int,
        perSourceLimit: Int = 10,
    ): List<SongCandidate> = withContext(Dispatchers.IO) {
        coroutineScope {
            val lists = SearchSourceFilter.AGGREGATE_SOURCES.map { src ->
                async {
                    runCatching {
                        MusicProvider.of(context, src).search(
                            keyword = keyword,
                            limit = perSourceLimit,
                            withCover = true,
                            page = page,
                        )
                    }.getOrDefault(emptyList())
                }
            }.awaitAll()
            interleaveMerge(
                lists = lists,
                keyOf = { "${it.source.name}_${it.id}" },
                limit = perSourceLimit * SearchSourceFilter.AGGREGATE_SOURCES.size,
            )
        }
    }

    // =========================================================================
    // 3. 多分类搜索（歌手 / 专辑 / 歌单 / 歌词）
    // =========================================================================

    suspend fun searchArtists(
        keyword: String,
        filter: SearchSourceFilter,
        page: Int,
        limit: Int = 20,
    ): List<ArtistCandidate> = withContext(Dispatchers.IO) {
        when (filter) {
            SearchSourceFilter.ALL -> coroutineScope {
                val per = (limit / 2).coerceAtLeast(8)
                val lists = listOf(
                    async { searchArtistsQq(keyword, page, per) },
                    async { searchArtistsNetease(keyword, page, per) },
                    async { searchArtistsKuwo(keyword, page, per) },
                    async { searchArtistsKugou(keyword, page, per) },
                ).awaitAll()
                interleaveMerge(lists, keyOf = { it.uniqueKey }, limit = limit * 2)
            }

            SearchSourceFilter.QQ -> searchArtistsQq(keyword, page, limit)
            SearchSourceFilter.NETEASE -> searchArtistsNetease(keyword, page, limit)
            SearchSourceFilter.KUWO -> searchArtistsKuwo(keyword, page, limit)
            SearchSourceFilter.KUGOU -> searchArtistsKugou(keyword, page, limit)
            SearchSourceFilter.QISHUI -> searchArtistsNetease(keyword, page, limit)
        }
    }

    suspend fun searchAlbums(
        keyword: String,
        filter: SearchSourceFilter,
        page: Int,
        limit: Int = 20,
    ): List<AlbumCandidate> = withContext(Dispatchers.IO) {
        when (filter) {
            SearchSourceFilter.ALL -> coroutineScope {
                val per = (limit / 2).coerceAtLeast(8)
                val lists = listOf(
                    async { searchAlbumsQq(keyword, page, per) },
                    async { searchAlbumsNetease(keyword, page, per) },
                    async { searchAlbumsKuwo(keyword, page, per) },
                    async { searchAlbumsKugou(keyword, page, per) },
                ).awaitAll()
                interleaveMerge(lists, keyOf = { it.uniqueKey }, limit = limit * 2)
            }

            SearchSourceFilter.QQ -> searchAlbumsQq(keyword, page, limit)
            SearchSourceFilter.NETEASE -> searchAlbumsNetease(keyword, page, limit)
            SearchSourceFilter.KUWO -> searchAlbumsKuwo(keyword, page, limit)
            SearchSourceFilter.KUGOU -> searchAlbumsKugou(keyword, page, limit)
            SearchSourceFilter.QISHUI -> searchAlbumsNetease(keyword, page, limit)
        }
    }

    suspend fun searchPlaylists(
        keyword: String,
        filter: SearchSourceFilter,
        page: Int,
        limit: Int = 20,
    ): List<PlaylistCandidate> = withContext(Dispatchers.IO) {
        when (filter) {
            SearchSourceFilter.ALL -> coroutineScope {
                val per = (limit / 2).coerceAtLeast(8)
                val lists = listOf(
                    async { searchPlaylistsQq(keyword, page, per) },
                    async { searchPlaylistsNetease(keyword, page, per) },
                    async { searchPlaylistsKuwo(keyword, page, per) },
                    async { searchPlaylistsKugou(keyword, page, per) },
                ).awaitAll()
                interleaveMerge(lists, keyOf = { it.uniqueKey }, limit = limit * 2)
            }

            SearchSourceFilter.QQ -> searchPlaylistsQq(keyword, page, limit)
            SearchSourceFilter.NETEASE -> searchPlaylistsNetease(keyword, page, limit)
            SearchSourceFilter.KUWO -> searchPlaylistsKuwo(keyword, page, limit)
            SearchSourceFilter.KUGOU -> searchPlaylistsKugou(keyword, page, limit)
            SearchSourceFilter.QISHUI -> searchPlaylistsNetease(keyword, page, limit)
        }
    }

    suspend fun searchLyrics(
        keyword: String,
        filter: SearchSourceFilter,
        page: Int,
        limit: Int = 20,
    ): List<LyricSearchCandidate> = withContext(Dispatchers.IO) {
        when (filter) {
            SearchSourceFilter.QQ -> searchLyricsQq(keyword, page, limit)
            SearchSourceFilter.NETEASE -> searchLyricsNetease(keyword, page, limit)
            // 酷我/酷狗/汽水未开放稳定全文歌词搜索，全部与这些源统一聚合 QQ + 网易云歌词搜索
            SearchSourceFilter.ALL,
            SearchSourceFilter.KUWO,
            SearchSourceFilter.KUGOU,
            SearchSourceFilter.QISHUI,
            -> coroutineScope {
                val per = (limit / 2).coerceAtLeast(10)
                val lists = listOf(
                    async { searchLyricsQq(keyword, page, per) },
                    async { searchLyricsNetease(keyword, page, per) },
                ).awaitAll()
                interleaveMerge(lists, keyOf = { it.uniqueKey }, limit = limit * 2)
            }
        }
    }

    // ---- QQ 分类搜索 ----

    private fun searchArtistsQq(keyword: String, page: Int, limit: Int): List<ArtistCandidate> = runCatching {
        val body = QqProvider.get().signedSearchBody(keyword, searchType = 1, limit = limit, page = page)
            ?: QqProvider.get().mobileSearchBody(keyword, searchType = 1, limit = limit, page = page)
            ?: return@runCatching emptyList()
        val list = body["singer"]?.jsonObject?.get("list") as? JsonArray ?: return@runCatching emptyList()
        list.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val mid = obj.str("singerMID").ifBlank { obj.str("singerMid") }
            val name = cleanSearchText(obj.str("singerName"))
            if (mid.isBlank() || name.isBlank()) return@mapNotNull null
            ArtistCandidate(
                source = MusicSource.QQ,
                id = mid,
                name = name,
                coverUrl = httpsUrl(obj.str("singerPic"))
                    ?: "https://y.gtimg.cn/music/photo_new/T001R300x300M000$mid.jpg",
                songCount = obj.int("songNum"),
                albumCount = obj.int("albumNum"),
            )
        }.distinctBy { it.uniqueKey }
    }.getOrDefault(emptyList())

    private fun searchAlbumsQq(keyword: String, page: Int, limit: Int): List<AlbumCandidate> = runCatching {
        val body = QqProvider.get().signedSearchBody(keyword, searchType = 2, limit = limit, page = page)
            ?: QqProvider.get().mobileSearchBody(keyword, searchType = 2, limit = limit, page = page)
            ?: return@runCatching emptyList()
        val list = (body["album"]?.jsonObject?.get("list") ?: body["item_album"]) as? JsonArray
            ?: return@runCatching emptyList()
        list.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val mid = obj.str("albumMID").ifBlank { obj.str("albumMid") }
            val name = cleanSearchText(obj.str("albumName"))
            if (mid.isBlank() || name.isBlank()) return@mapNotNull null
            AlbumCandidate(
                source = MusicSource.QQ,
                id = mid,
                name = name,
                artist = cleanSearchText(obj.str("singerName")),
                coverUrl = httpsUrl(obj.str("albumPic"))
                    ?: "https://y.gtimg.cn/music/photo_new/T002R500x500M000$mid.jpg",
                publishTime = obj.str("publicTime"),
                songCount = obj.int("song_count"),
            )
        }.distinctBy { it.uniqueKey }
    }.getOrDefault(emptyList())

    private fun searchPlaylistsQq(keyword: String, page: Int, limit: Int): List<PlaylistCandidate> = runCatching {
        val body = QqProvider.get().signedSearchBody(keyword, searchType = 3, limit = limit, page = page)
            ?: QqProvider.get().mobileSearchBody(keyword, searchType = 3, limit = limit, page = page)
            ?: return@runCatching emptyList()
        val list = (body["songlist"]?.jsonObject?.get("list") ?: body["item_songlist"]) as? JsonArray
            ?: return@runCatching emptyList()
        list.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("dissid")
            val name = cleanSearchText(obj.str("dissname"))
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            val creator = cleanSearchText((obj["creator"] as? JsonObject)?.str("name").orEmpty())
            PlaylistCandidate(
                source = MusicSource.QQ,
                id = id,
                name = name,
                creator = creator,
                coverUrl = httpsUrl(obj.str("imgurl")),
                songCount = obj.int("song_count"),
                playCount = obj.long("listennum"),
                description = cleanSearchText(obj.str("introduction")),
            )
        }.distinctBy { it.uniqueKey }
    }.getOrDefault(emptyList())

    private fun searchLyricsQq(keyword: String, page: Int, limit: Int): List<LyricSearchCandidate> = runCatching {
        val body = QqProvider.get().signedSearchBody(keyword, searchType = 7, limit = limit, page = page)
            ?: QqProvider.get().mobileSearchBody(keyword, searchType = 7, limit = limit, page = page)
            ?: return@runCatching emptyList()
        val list = (body["song"]?.jsonObject?.get("list") ?: body["item_song"]) as? JsonArray
            ?: return@runCatching emptyList()
        list.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val song = parseQqGatewaySong(obj) ?: return@mapNotNull null
            val rawLyric = obj.str("content").ifBlank { obj.str("lyric") }
            val lines = extractLyricSnippet(rawLyric, keyword)
            LyricSearchCandidate(song = song, matchedLines = lines)
        }.distinctBy { it.uniqueKey }
    }.getOrDefault(emptyList())

    // ---- 网易云分类搜索 ----

    private fun neteaseCloudSearch(keyword: String, type: Int, page: Int, limit: Int): JsonObject? {
        val offset = page.coerceAtLeast(0) * limit
        val url = "https://music.163.com/api/cloudsearch/pc" +
            "?s=${encode(keyword)}&type=$type&offset=$offset&limit=$limit&total=true"
        val text = get(url, referer = "https://music.163.com/") ?: return null
        return runCatching { json.parseToJsonElement(text).jsonObject["result"] as? JsonObject }.getOrNull()
    }

    private fun searchArtistsNetease(keyword: String, page: Int, limit: Int): List<ArtistCandidate> = runCatching {
        val result = neteaseCloudSearch(keyword, type = 100, page = page, limit = limit) ?: return@runCatching emptyList()
        val list = result["artists"] as? JsonArray ?: return@runCatching emptyList()
        list.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id")
            val name = cleanSearchText(obj.str("name"))
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            val pic = obj.str("img1v1Url").ifBlank { obj.str("picUrl") }
            ArtistCandidate(
                source = MusicSource.NETEASE,
                id = id,
                name = name,
                coverUrl = httpsUrl(pic)?.let { "$it?param=300y300" },
                songCount = obj.int("musicSize"),
                albumCount = obj.int("albumSize"),
            )
        }.distinctBy { it.uniqueKey }
    }.getOrDefault(emptyList())

    private fun searchAlbumsNetease(keyword: String, page: Int, limit: Int): List<AlbumCandidate> = runCatching {
        val result = neteaseCloudSearch(keyword, type = 10, page = page, limit = limit) ?: return@runCatching emptyList()
        val list = result["albums"] as? JsonArray ?: return@runCatching emptyList()
        list.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id")
            val name = cleanSearchText(obj.str("name"))
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            val artist = (obj["artist"] as? JsonObject)?.str("name").orEmpty()
                .ifBlank {
                    (obj["artists"] as? JsonArray).orEmpty().mapNotNull {
                        (it as? JsonObject)?.str("name")?.takeIf { n -> n.isNotBlank() }
                    }.joinToString("/")
                }
            val pubMs = obj.long("publishTime")
            AlbumCandidate(
                source = MusicSource.NETEASE,
                id = id,
                name = name,
                artist = cleanSearchText(artist),
                coverUrl = httpsUrl(obj.str("picUrl"))?.let { "$it?param=400y400" },
                publishTime = formatEpochDate(pubMs),
                songCount = obj.int("size"),
            )
        }.distinctBy { it.uniqueKey }
    }.getOrDefault(emptyList())

    private fun searchPlaylistsNetease(keyword: String, page: Int, limit: Int): List<PlaylistCandidate> = runCatching {
        val result = neteaseCloudSearch(keyword, type = 1000, page = page, limit = limit) ?: return@runCatching emptyList()
        val list = result["playlists"] as? JsonArray ?: return@runCatching emptyList()
        list.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id")
            val name = cleanSearchText(obj.str("name"))
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            val creator = (obj["creator"] as? JsonObject)?.str("nickname").orEmpty()
            PlaylistCandidate(
                source = MusicSource.NETEASE,
                id = id,
                name = name,
                creator = cleanSearchText(creator),
                coverUrl = httpsUrl(obj.str("coverImgUrl"))?.let { "$it?param=400y400" },
                songCount = obj.int("trackCount"),
                playCount = obj.long("playCount"),
                description = cleanSearchText(obj.str("description")),
            )
        }.distinctBy { it.uniqueKey }
    }.getOrDefault(emptyList())

    private fun searchLyricsNetease(keyword: String, page: Int, limit: Int): List<LyricSearchCandidate> = runCatching {
        val result = neteaseCloudSearch(keyword, type = 1006, page = page, limit = limit) ?: return@runCatching emptyList()
        val list = result["songs"] as? JsonArray ?: return@runCatching emptyList()
        list.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val song = parseNeteaseSong(obj) ?: return@mapNotNull null
            val rawLines = (obj["lyrics"] as? JsonArray).orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }
            val lines = if (rawLines.isNotEmpty()) {
                rawLines.map { cleanSearchText(it) }.filter { it.isNotBlank() }.take(3)
            } else {
                emptyList()
            }
            LyricSearchCandidate(song = song, matchedLines = lines)
        }.distinctBy { it.uniqueKey }
    }.getOrDefault(emptyList())

    // ---- 酷我分类搜索 ----

    private fun searchArtistsKuwo(keyword: String, page: Int, limit: Int): List<ArtistCandidate> = runCatching {
        val url = "https://search.kuwo.cn/r.s?all=${encode(keyword)}&ft=artist" +
            "&itemset=web_2013&client=kt&pn=${page.coerceAtLeast(0)}&rn=$limit&rformat=json&encoding=utf8"
        val text = get(url, referer = "https://www.kuwo.cn/") ?: return@runCatching emptyList()
        val root = parseKuwoObject(text) ?: return@runCatching emptyList()
        val list = root["abslist"] as? JsonArray ?: return@runCatching emptyList()
        list.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("ARTISTID")
            val name = cleanSearchText(obj.str("ARTIST"))
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            ArtistCandidate(
                source = MusicSource.KUWO,
                id = id,
                name = name,
                coverUrl = httpsUrl(obj.str("hts_PICPATH").ifBlank { obj.str("PICPATH") }),
                songCount = obj.int("SONGNUM"),
                albumCount = obj.int("ALBUMNUM"),
            )
        }.distinctBy { it.uniqueKey }
    }.getOrDefault(emptyList())

    private fun searchAlbumsKuwo(keyword: String, page: Int, limit: Int): List<AlbumCandidate> = runCatching {
        val url = "https://search.kuwo.cn/r.s?all=${encode(keyword)}&ft=album" +
            "&itemset=web_2013&client=kt&pn=${page.coerceAtLeast(0)}&rn=$limit&rformat=json&encoding=utf8"
        val text = get(url, referer = "https://www.kuwo.cn/") ?: return@runCatching emptyList()
        val root = parseKuwoObject(text) ?: return@runCatching emptyList()
        val list = root["albumlist"] as? JsonArray ?: return@runCatching emptyList()
        list.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("albumid")
            val name = cleanSearchText(obj.str("name"))
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            val rawPic = obj.str("hts_pic").ifBlank { obj.str("pic") }
            val cover = when {
                rawPic.startsWith("http", ignoreCase = true) -> httpsUrl(rawPic)
                rawPic.isNotBlank() -> "https://img1.kuwo.cn/star/albumcover/$rawPic"
                else -> null
            }
            AlbumCandidate(
                source = MusicSource.KUWO,
                id = id,
                name = name,
                artist = cleanSearchText(obj.str("artist")),
                coverUrl = cover,
                publishTime = obj.str("pub"),
                songCount = obj.int("songnum"),
            )
        }.distinctBy { it.uniqueKey }
    }.getOrDefault(emptyList())

    private fun searchPlaylistsKuwo(keyword: String, page: Int, limit: Int): List<PlaylistCandidate> = runCatching {
        val url = "https://search.kuwo.cn/r.s?all=${encode(keyword)}&ft=playlist" +
            "&itemset=web_2013&client=kt&pn=${page.coerceAtLeast(0)}&rn=$limit&rformat=json&encoding=utf8"
        val text = get(url, referer = "https://www.kuwo.cn/") ?: return@runCatching emptyList()
        val root = parseKuwoObject(text) ?: return@runCatching emptyList()
        val list = root["abslist"] as? JsonArray ?: return@runCatching emptyList()
        list.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("playlistid")
            val name = cleanSearchText(obj.str("name"))
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            PlaylistCandidate(
                source = MusicSource.KUWO,
                id = id,
                name = name,
                creator = cleanSearchText(obj.str("nickname")),
                coverUrl = httpsUrl(obj.str("hts_pic").ifBlank { obj.str("pic") }),
                songCount = obj.int("songnum"),
                playCount = obj.long("playcnt"),
                description = cleanSearchText(obj.str("intro")),
            )
        }.distinctBy { it.uniqueKey }
    }.getOrDefault(emptyList())

    // ---- 酷狗分类搜索（统一走 HTTPS 的 msearch.kugou.com） ----

    private fun searchArtistsKugou(keyword: String, page: Int, limit: Int): List<ArtistCandidate> = runCatching {
        val url = "https://msearch.kugou.com/api/v3/search/singer" +
            "?keyword=${encode(keyword)}&page=${page.coerceAtLeast(0) + 1}&pagesize=$limit"
        val text = get(url, referer = "https://www.kugou.com/") ?: return@runCatching emptyList()
        val root = json.parseToJsonElement(text).jsonObject
        val dataElem = root["data"]
        val list = when (dataElem) {
            is JsonArray -> dataElem
            is JsonObject -> dataElem["info"] as? JsonArray
            else -> null
        } ?: return@runCatching emptyList()
        list.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("singerid")
            val name = cleanSearchText(obj.str("singername"))
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            ArtistCandidate(
                source = MusicSource.KUGOU,
                id = id,
                name = name,
                coverUrl = kugouImage(obj.str("imgurl")),
                songCount = obj.int("songcount"),
                albumCount = obj.int("albumcount"),
            )
        }.distinctBy { it.uniqueKey }
    }.getOrDefault(emptyList())

    private fun searchAlbumsKugou(keyword: String, page: Int, limit: Int): List<AlbumCandidate> = runCatching {
        val url = "https://msearch.kugou.com/api/v3/search/album" +
            "?keyword=${encode(keyword)}&page=${page.coerceAtLeast(0) + 1}&pagesize=$limit"
        val text = get(url, referer = "https://www.kugou.com/") ?: return@runCatching emptyList()
        val list = json.parseToJsonElement(text).jsonObject["data"]?.jsonObject?.get("info") as? JsonArray
            ?: return@runCatching emptyList()
        list.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("albumid")
            val name = cleanSearchText(obj.str("albumname"))
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            AlbumCandidate(
                source = MusicSource.KUGOU,
                id = id,
                name = name,
                artist = cleanSearchText(obj.str("singername")),
                coverUrl = kugouImage(obj.str("imgurl")),
                publishTime = obj.str("publishtime").take(10),
                songCount = obj.int("songcount"),
            )
        }.distinctBy { it.uniqueKey }
    }.getOrDefault(emptyList())

    private fun searchPlaylistsKugou(keyword: String, page: Int, limit: Int): List<PlaylistCandidate> = runCatching {
        val url = "https://msearch.kugou.com/api/v3/search/special" +
            "?keyword=${encode(keyword)}&page=${page.coerceAtLeast(0) + 1}&pagesize=$limit"
        val text = get(url, referer = "https://www.kugou.com/") ?: return@runCatching emptyList()
        val list = json.parseToJsonElement(text).jsonObject["data"]?.jsonObject?.get("info") as? JsonArray
            ?: return@runCatching emptyList()
        list.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("specialid")
            val name = cleanSearchText(obj.str("specialname"))
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            PlaylistCandidate(
                source = MusicSource.KUGOU,
                id = id,
                name = name,
                creator = cleanSearchText(obj.str("nickname")),
                coverUrl = kugouImage(obj.str("imgurl")),
                songCount = obj.int("songcount"),
                playCount = obj.long("playcount"),
                description = cleanSearchText(obj.str("intro")),
            )
        }.distinctBy { it.uniqueKey }
    }.getOrDefault(emptyList())

    // =========================================================================
    // 4. 详情页拉取（歌手 / 专辑 / 歌单）
    // =========================================================================

    suspend fun fetchArtistDetail(
        source: MusicSource,
        artistId: String,
        fallbackTitle: String,
        fallbackCover: String?,
    ): SearchDetailResult = withContext(Dispatchers.IO) {
        when (source) {
            MusicSource.NETEASE -> fetchArtistDetailNetease(artistId, fallbackTitle, fallbackCover)
            MusicSource.QQ -> fetchArtistDetailQq(artistId, fallbackTitle, fallbackCover)
            MusicSource.KUWO -> fetchArtistDetailKuwo(artistId, fallbackTitle, fallbackCover)
            MusicSource.KUGOU -> fetchArtistDetailKugou(artistId, fallbackTitle, fallbackCover)
            MusicSource.QISHUI -> SearchDetailResult(title = fallbackTitle, coverUrl = fallbackCover)
        }
    }

    suspend fun fetchAlbumDetail(
        source: MusicSource,
        albumId: String,
        fallbackTitle: String,
        fallbackSubtitle: String,
        fallbackCover: String?,
    ): SearchDetailResult = withContext(Dispatchers.IO) {
        when (source) {
            MusicSource.NETEASE -> fetchAlbumDetailNetease(albumId, fallbackTitle, fallbackSubtitle, fallbackCover)
            MusicSource.QQ -> fetchAlbumDetailQq(albumId, fallbackTitle, fallbackSubtitle, fallbackCover)
            MusicSource.KUWO -> fetchAlbumDetailKuwo(albumId, fallbackTitle, fallbackSubtitle, fallbackCover)
            MusicSource.KUGOU -> fetchAlbumDetailKugou(albumId, fallbackTitle, fallbackSubtitle, fallbackCover)
            MusicSource.QISHUI -> SearchDetailResult(
                title = fallbackTitle,
                subtitle = fallbackSubtitle,
                coverUrl = fallbackCover,
            )
        }
    }

    suspend fun fetchPlaylistDetail(
        source: MusicSource,
        playlistId: String,
        fallbackTitle: String,
        fallbackSubtitle: String,
        fallbackCover: String?,
    ): SearchDetailResult = withContext(Dispatchers.IO) {
        when (source) {
            MusicSource.NETEASE -> fetchPlaylistDetailNetease(playlistId, fallbackTitle, fallbackSubtitle, fallbackCover)
            MusicSource.QQ -> fetchPlaylistDetailQq(playlistId, fallbackTitle, fallbackSubtitle, fallbackCover)
            MusicSource.KUWO -> fetchPlaylistDetailKuwo(playlistId, fallbackTitle, fallbackSubtitle, fallbackCover)
            MusicSource.KUGOU -> fetchPlaylistDetailKugou(playlistId, fallbackTitle, fallbackSubtitle, fallbackCover)
            MusicSource.QISHUI -> SearchDetailResult(
                title = fallbackTitle,
                subtitle = fallbackSubtitle,
                coverUrl = fallbackCover,
            )
        }
    }

    // ---- 歌手详情 ----

    private suspend fun fetchArtistDetailNetease(
        artistId: String,
        fallbackTitle: String,
        fallbackCover: String?,
    ): SearchDetailResult = coroutineScope {
        val infoDeferred = async {
            runCatching {
                val text = get("https://music.163.com/api/v1/artist/$artistId", referer = "https://music.163.com/")
                    ?: return@runCatching null
                json.parseToJsonElement(text).jsonObject
            }.getOrNull()
        }
        val albumsDeferred = async {
            runCatching {
                val text = get(
                    "https://music.163.com/api/artist/albums/$artistId?limit=30&offset=0",
                    referer = "https://music.163.com/",
                ) ?: return@runCatching emptyList()
                val arr = json.parseToJsonElement(text).jsonObject["hotAlbums"] as? JsonArray
                    ?: return@runCatching emptyList()
                arr.mapNotNull { el ->
                    val obj = el as? JsonObject ?: return@mapNotNull null
                    val id = obj.str("id")
                    val name = cleanSearchText(obj.str("name"))
                    if (id.isBlank() || name.isBlank()) return@mapNotNull null
                    AlbumCandidate(
                        source = MusicSource.NETEASE,
                        id = id,
                        name = name,
                        artist = cleanSearchText((obj["artist"] as? JsonObject)?.str("name").orEmpty())
                            .ifBlank { fallbackTitle },
                        coverUrl = httpsUrl(obj.str("picUrl"))?.let { "$it?param=400y400" },
                        publishTime = formatEpochDate(obj.long("publishTime")),
                        songCount = obj.int("size"),
                    )
                }
            }.getOrDefault(emptyList())
        }
        val root = infoDeferred.await()
        val artistObj = root?.get("artist") as? JsonObject
        val songs = (root?.get("hotSongs") as? JsonArray).orEmpty().mapNotNull { el ->
            (el as? JsonObject)?.let { parseNeteaseSong(it) }
        }.distinctBy { it.id }
        val title = cleanSearchText(artistObj?.str("name").orEmpty()).ifBlank { fallbackTitle }
        val desc = cleanSearchText(artistObj?.str("briefDesc").orEmpty())
        val cover = httpsUrl(artistObj?.str("img1v1Url").orEmpty().ifBlank { artistObj?.str("picUrl").orEmpty() })
            ?.let { "$it?param=400y400" }
            ?: fallbackCover
        SearchDetailResult(
            title = title,
            subtitle = "网易云音乐 · ${songs.size} 首热门单曲",
            description = desc,
            coverUrl = cover,
            songs = songs,
            albums = albumsDeferred.await(),
        )
    }

    private suspend fun fetchArtistDetailQq(
        singerMid: String,
        fallbackTitle: String,
        fallbackCover: String?,
    ): SearchDetailResult = coroutineScope {
        val songsDeferred = async {
            runCatching {
                val payload = buildJsonObject {
                    put("comm", buildJsonObject { put("ct", 24); put("cv", 0) })
                    put(
                        "req_0",
                        buildJsonObject {
                            put("module", "musichall.song_list_server")
                            put("method", "GetSingerSongList")
                            put(
                                "param",
                                buildJsonObject {
                                    put("singerMid", singerMid)
                                    put("order", 1)
                                    put("begin", 0)
                                    put("num", 60)
                                },
                            )
                        },
                    )
                }.toString()
                val root = QqProvider.get().postMusicu(payload) ?: return@runCatching emptyList()
                val arr = root["req_0"]?.jsonObject?.get("data")?.jsonObject?.get("songList") as? JsonArray
                    ?: return@runCatching emptyList()
                arr.mapNotNull { el ->
                    val info = (el as? JsonObject)?.get("songInfo") as? JsonObject ?: return@mapNotNull null
                    parseQqGatewaySong(info)
                }.distinctBy { it.id }
            }.getOrDefault(emptyList())
        }
        val albumsDeferred = async {
            runCatching {
                val payload = buildJsonObject {
                    put("comm", buildJsonObject { put("ct", 24); put("cv", 0) })
                    put(
                        "req_0",
                        buildJsonObject {
                            put("module", "music.musichallAlbum.AlbumListServer")
                            put("method", "GetAlbumList")
                            put(
                                "param",
                                buildJsonObject {
                                    put("singerMid", singerMid)
                                    put("order", 0)
                                    put("begin", 0)
                                    put("num", 30)
                                },
                            )
                        },
                    )
                }.toString()
                val root = QqProvider.get().postMusicu(payload) ?: return@runCatching emptyList()
                val arr = root["req_0"]?.jsonObject?.get("data")?.jsonObject?.get("albumList") as? JsonArray
                    ?: return@runCatching emptyList()
                arr.mapNotNull { el ->
                    val obj = el as? JsonObject ?: return@mapNotNull null
                    val mid = obj.str("albumMid").ifBlank { obj.str("albumMID") }
                    val name = cleanSearchText(obj.str("albumName"))
                    if (mid.isBlank() || name.isBlank()) return@mapNotNull null
                    AlbumCandidate(
                        source = MusicSource.QQ,
                        id = mid,
                        name = name,
                        artist = cleanSearchText(obj.str("singerName")).ifBlank { fallbackTitle },
                        coverUrl = "https://y.gtimg.cn/music/photo_new/T002R500x500M000$mid.jpg",
                        publishTime = obj.str("publishDate"),
                        songCount = obj.int("totalNum"),
                    )
                }
            }.getOrDefault(emptyList())
        }
        val songs = songsDeferred.await()
        val albums = albumsDeferred.await()
        SearchDetailResult(
            title = fallbackTitle,
            subtitle = "QQ音乐 · ${songs.size} 首热门单曲",
            coverUrl = fallbackCover ?: "https://y.gtimg.cn/music/photo_new/T001R300x300M000$singerMid.jpg",
            songs = songs,
            albums = albums,
        )
    }

    private suspend fun fetchArtistDetailKuwo(
        artistId: String,
        fallbackTitle: String,
        fallbackCover: String?,
    ): SearchDetailResult = coroutineScope {
        val songsDeferred = async {
            runCatching {
                val url = "https://search.kuwo.cn/r.s?stype=artist2music&artistid=${encode(artistId)}" +
                    "&pn=0&rn=60&show_copyright_off=1&vipver=MUSIC_9.1.1.2_BCS2&rformat=json&encoding=utf8"
                val text = get(url, referer = "https://www.kuwo.cn/") ?: return@runCatching emptyList()
                val root = parseKuwoObject(text) ?: return@runCatching emptyList()
                val arr = root["musiclist"] as? JsonArray ?: return@runCatching emptyList()
                arr.mapNotNull { el -> (el as? JsonObject)?.let { parseKuwoTrack(it) } }.distinctBy { it.id }
            }.getOrDefault(emptyList())
        }
        val albumsDeferred = async {
            runCatching {
                val url = "https://search.kuwo.cn/r.s?stype=albumlist&artistid=${encode(artistId)}" +
                    "&sortby=1&pn=0&rn=30&rformat=json&encoding=utf8"
                val text = get(url, referer = "https://www.kuwo.cn/") ?: return@runCatching emptyList()
                val root = parseKuwoObject(text) ?: return@runCatching emptyList()
                val arr = root["albumlist"] as? JsonArray ?: return@runCatching emptyList()
                arr.mapNotNull { el ->
                    val obj = el as? JsonObject ?: return@mapNotNull null
                    val id = obj.str("albumid")
                    val name = cleanSearchText(obj.str("name"))
                    if (id.isBlank() || name.isBlank()) return@mapNotNull null
                    val rawPic = obj.str("hts_pic").ifBlank { obj.str("pic") }
                    val cover = when {
                        rawPic.startsWith("http", ignoreCase = true) -> httpsUrl(rawPic)
                        rawPic.isNotBlank() -> "https://img1.kuwo.cn/star/albumcover/$rawPic"
                        else -> null
                    }
                    AlbumCandidate(
                        source = MusicSource.KUWO,
                        id = id,
                        name = name,
                        artist = cleanSearchText(obj.str("artist")).ifBlank { fallbackTitle },
                        coverUrl = cover,
                        publishTime = obj.str("pub"),
                        songCount = obj.int("songnum"),
                    )
                }
            }.getOrDefault(emptyList())
        }
        val songs = songsDeferred.await()
        val albums = albumsDeferred.await()
        SearchDetailResult(
            title = fallbackTitle,
            subtitle = "酷我音乐 · ${songs.size} 首热门单曲",
            coverUrl = fallbackCover,
            songs = songs,
            albums = albums,
        )
    }

    private suspend fun fetchArtistDetailKugou(
        singerId: String,
        fallbackTitle: String,
        fallbackCover: String?,
    ): SearchDetailResult = coroutineScope {
        val infoDeferred = async {
            runCatching {
                val text = get("https://mobiles.kugou.com/api/v3/singer/info?singerid=${encode(singerId)}")
                    ?: return@runCatching null
                json.parseToJsonElement(text).jsonObject["data"] as? JsonObject
            }.getOrNull()
        }
        val songsDeferred = async {
            runCatching {
                val text = get(
                    "https://mobiles.kugou.com/api/v3/singer/song?singerid=${encode(singerId)}&page=1&pagesize=60",
                ) ?: return@runCatching emptyList()
                val arr = json.parseToJsonElement(text).jsonObject["data"]?.jsonObject?.get("info") as? JsonArray
                    ?: return@runCatching emptyList()
                arr.mapNotNull { el -> (el as? JsonObject)?.let { parseKugouDetailSong(it, fallbackTitle) } }
                    .distinctBy { it.id }
            }.getOrDefault(emptyList())
        }
        val albumsDeferred = async {
            runCatching {
                val text = get(
                    "https://mobiles.kugou.com/api/v3/singer/album?singerid=${encode(singerId)}&page=1&pagesize=30",
                ) ?: return@runCatching emptyList()
                val arr = json.parseToJsonElement(text).jsonObject["data"]?.jsonObject?.get("info") as? JsonArray
                    ?: return@runCatching emptyList()
                arr.mapNotNull { el ->
                    val obj = el as? JsonObject ?: return@mapNotNull null
                    val id = obj.str("albumid")
                    val name = cleanSearchText(obj.str("albumname"))
                    if (id.isBlank() || name.isBlank()) return@mapNotNull null
                    AlbumCandidate(
                        source = MusicSource.KUGOU,
                        id = id,
                        name = name,
                        artist = cleanSearchText(obj.str("singername")).ifBlank { fallbackTitle },
                        coverUrl = kugouImage(obj.str("imgurl")),
                        publishTime = obj.str("publishtime").take(10),
                        songCount = obj.int("songcount"),
                    )
                }
            }.getOrDefault(emptyList())
        }
        val info = infoDeferred.await()
        val songs = songsDeferred.await()
        val albums = albumsDeferred.await()
        SearchDetailResult(
            title = cleanSearchText(info?.str("singername").orEmpty()).ifBlank { fallbackTitle },
            subtitle = "酷狗音乐 · ${songs.size} 首热门单曲",
            description = cleanSearchText(info?.str("intro").orEmpty()),
            coverUrl = kugouImage(info?.str("imgurl").orEmpty()) ?: fallbackCover,
            songs = songs,
            albums = albums,
        )
    }

    // ---- 专辑详情 ----

    private fun fetchAlbumDetailNetease(
        albumId: String,
        fallbackTitle: String,
        fallbackSubtitle: String,
        fallbackCover: String?,
    ): SearchDetailResult = runCatching {
        val text = get("https://music.163.com/api/v1/album/$albumId", referer = "https://music.163.com/")
            ?: return@runCatching SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover)
        val root = json.parseToJsonElement(text).jsonObject
        val albumObj = root["album"] as? JsonObject
        val cover = httpsUrl(albumObj?.str("picUrl").orEmpty())?.let { "$it?param=400y400" } ?: fallbackCover
        val songs = (root["songs"] as? JsonArray).orEmpty().mapNotNull { el ->
            (el as? JsonObject)?.let { parseNeteaseSong(it, fallbackCover = cover) }
        }.distinctBy { it.id }
        val artist = cleanSearchText((albumObj?.get("artist") as? JsonObject)?.str("name").orEmpty())
            .ifBlank { fallbackSubtitle }
        val date = formatEpochDate(albumObj?.long("publishTime") ?: 0L)
        val sub = listOfNotNull(artist.takeIf { it.isNotBlank() }, date.takeIf { it.isNotBlank() })
            .joinToString(" · ")
        SearchDetailResult(
            title = cleanSearchText(albumObj?.str("name").orEmpty()).ifBlank { fallbackTitle },
            subtitle = sub.ifBlank { fallbackSubtitle },
            description = cleanSearchText(albumObj?.str("description").orEmpty()),
            coverUrl = cover,
            songs = songs,
        )
    }.getOrDefault(SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover))

    private fun fetchAlbumDetailQq(
        albumMid: String,
        fallbackTitle: String,
        fallbackSubtitle: String,
        fallbackCover: String?,
    ): SearchDetailResult = runCatching {
        val text = QqProvider.get().fetchText(
            "https://c.y.qq.com/v8/fcg-bin/fcg_v8_album_info_cp.fcg?albummid=${encode(albumMid)}&format=json",
        ) ?: return@runCatching SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover)
        val data = json.parseToJsonElement(text).jsonObject["data"] as? JsonObject
            ?: return@runCatching SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover)
        val cover = "https://y.gtimg.cn/music/photo_new/T002R500x500M000$albumMid.jpg"
        val songs = (data["list"] as? JsonArray).orEmpty().mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val mid = obj.str("songmid")
            val name = cleanSearchText(obj.str("songname"))
            if (mid.isBlank() || name.isBlank()) return@mapNotNull null
            val artist = (obj["singer"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.str("name")?.takeIf { n -> n.isNotBlank() } }
                .joinToString("/")
            SongCandidate(
                source = MusicSource.QQ,
                id = mid,
                name = name,
                artist = cleanSearchText(artist),
                album = cleanSearchText(obj.str("albumname").ifBlank { data.str("name") }),
                coverUrl = cover,
                durationMs = obj.long("interval") * 1000L,
                publishedAtMs = parsePublishedAtMs(data["aDate"]),
            )
        }.distinctBy { it.id }
        val sub = listOfNotNull(
            cleanSearchText(data.str("singername")).takeIf { it.isNotBlank() },
            data.str("aDate").takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        SearchDetailResult(
            title = cleanSearchText(data.str("name")).ifBlank { fallbackTitle },
            subtitle = sub.ifBlank { fallbackSubtitle },
            description = cleanSearchText(data.str("desc")),
            coverUrl = cover,
            songs = songs,
        )
    }.getOrDefault(SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover))

    private fun fetchAlbumDetailKuwo(
        albumId: String,
        fallbackTitle: String,
        fallbackSubtitle: String,
        fallbackCover: String?,
    ): SearchDetailResult = runCatching {
        val url = "https://search.kuwo.cn/r.s?stype=albuminfo&albumid=${encode(albumId)}" +
            "&show_copyright_off=1&vipver=MUSIC_9.1.1.2_BCS2&rformat=json&encoding=utf8"
        val text = get(url, referer = "https://www.kuwo.cn/")
            ?: return@runCatching SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover)
        val root = parseKuwoObject(text)
            ?: return@runCatching SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover)
        val rawPic = root.str("hts_img").ifBlank { root.str("img") }
        val cover = when {
            rawPic.startsWith("http", ignoreCase = true) -> httpsUrl(rawPic)
            rawPic.isNotBlank() -> "https://img1.kuwo.cn/star/albumcover/$rawPic"
            else -> fallbackCover
        }
        val albumName = cleanSearchText(root.str("name")).ifBlank { fallbackTitle }
        val songs = (root["musiclist"] as? JsonArray).orEmpty().mapNotNull { el ->
            (el as? JsonObject)?.let { parseKuwoTrack(it, fallbackAlbum = albumName, fallbackCover = cover) }
        }.distinctBy { it.id }
        val sub = listOfNotNull(
            cleanSearchText(root.str("artist")).takeIf { it.isNotBlank() },
            root.str("pub").takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        SearchDetailResult(
            title = albumName,
            subtitle = sub.ifBlank { fallbackSubtitle },
            description = cleanSearchText(root.str("info")),
            coverUrl = cover,
            songs = songs,
        )
    }.getOrDefault(SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover))

    private fun fetchAlbumDetailKugou(
        albumId: String,
        fallbackTitle: String,
        fallbackSubtitle: String,
        fallbackCover: String?,
    ): SearchDetailResult = runCatching {
        val text = get("https://mobiles.kugou.com/api/v3/album/song?albumid=${encode(albumId)}&page=1&pagesize=100")
            ?: return@runCatching SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover)
        val arr = json.parseToJsonElement(text).jsonObject["data"]?.jsonObject?.get("info") as? JsonArray
            ?: return@runCatching SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover)
        val songs = arr.mapNotNull { el ->
            (el as? JsonObject)?.let {
                parseKugouDetailSong(it, fallbackArtist = fallbackSubtitle, fallbackCover = fallbackCover)
            }
        }.distinctBy { it.id }
        SearchDetailResult(
            title = fallbackTitle,
            subtitle = fallbackSubtitle.ifBlank { "酷狗专辑 · ${songs.size} 首" },
            coverUrl = fallbackCover,
            songs = songs,
        )
    }.getOrDefault(SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover))

    // ---- 歌单详情 ----

    private fun fetchPlaylistDetailNetease(
        playlistId: String,
        fallbackTitle: String,
        fallbackSubtitle: String,
        fallbackCover: String?,
    ): SearchDetailResult = runCatching {
        val text = get(
            "https://music.163.com/api/v6/playlist/detail?id=${encode(playlistId)}&n=100",
            referer = "https://music.163.com/",
        ) ?: return@runCatching SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover)
        val playlist = json.parseToJsonElement(text).jsonObject["playlist"] as? JsonObject
            ?: return@runCatching SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover)
        var songs = (playlist["tracks"] as? JsonArray).orEmpty().mapNotNull { el ->
            (el as? JsonObject)?.let { parseNeteaseSong(it) }
        }.distinctBy { it.id }

        // 网易云未登录时 tracks 有时只返回前 10~20 首，若 trackIds 更多，批量补全前 80 首
        val trackIds = (playlist["trackIds"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.str("id")?.takeIf { id -> id.isNotBlank() } }
        if (trackIds.size > songs.size && songs.size < 50) {
            val missingIds = trackIds.take(80).filterNot { id -> songs.any { it.id == id } }
            if (missingIds.isNotEmpty()) {
                val idsParam = missingIds.joinToString(",", prefix = "[", postfix = "]")
                val detailText = get(
                    "https://music.163.com/api/song/detail/?ids=${encode(idsParam)}",
                    referer = "https://music.163.com/",
                )
                val extra = detailText?.let {
                    runCatching {
                        (json.parseToJsonElement(it).jsonObject["songs"] as? JsonArray).orEmpty()
                            .mapNotNull { el -> (el as? JsonObject)?.let { parseNeteaseSong(it) } }
                    }.getOrDefault(emptyList())
                }.orEmpty()
                if (extra.isNotEmpty()) {
                    songs = (songs + extra).distinctBy { it.id }
                }
            }
        }

        val creator = cleanSearchText((playlist["creator"] as? JsonObject)?.str("nickname").orEmpty())
        val cover = httpsUrl(playlist.str("coverImgUrl"))?.let { "$it?param=400y400" } ?: fallbackCover
        SearchDetailResult(
            title = cleanSearchText(playlist.str("name")).ifBlank { fallbackTitle },
            subtitle = creator.takeIf { it.isNotBlank() }?.let { "创建者：$it · ${songs.size} 首" }
                ?: fallbackSubtitle,
            description = cleanSearchText(playlist.str("description")),
            coverUrl = cover,
            songs = songs,
        )
    }.getOrDefault(SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover))

    private fun fetchPlaylistDetailQq(
        playlistId: String,
        fallbackTitle: String,
        fallbackSubtitle: String,
        fallbackCover: String?,
    ): SearchDetailResult = runCatching {
        val text = QqProvider.get().fetchText(
            "https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg" +
                "?type=1&json=1&utf8=1&onlysong=0&disstid=${encode(playlistId)}&format=json",
        ) ?: return@runCatching SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover)
        val cd = (json.parseToJsonElement(text).jsonObject["cdlist"] as? JsonArray)
            ?.firstOrNull() as? JsonObject
            ?: return@runCatching SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover)
        val songs = (cd["songlist"] as? JsonArray).orEmpty().mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val mid = obj.str("songmid").ifBlank { obj.str("mid") }
            val name = cleanSearchText(obj.str("songname").ifBlank { obj.str("name") })
            if (mid.isBlank() || name.isBlank()) return@mapNotNull null
            val albumMid = obj.str("albummid")
            val artist = (obj["singer"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.str("name")?.takeIf { n -> n.isNotBlank() } }
                .joinToString("/")
            SongCandidate(
                source = MusicSource.QQ,
                id = mid,
                name = name,
                artist = cleanSearchText(artist),
                album = cleanSearchText(obj.str("albumname")),
                coverUrl = albumMid.takeIf { it.isNotBlank() }
                    ?.let { "https://y.gtimg.cn/music/photo_new/T002R500x500M000$it.jpg" },
                durationMs = obj.long("interval") * 1000L,
            )
        }.distinctBy { it.id }
        val creator = cleanSearchText(cd.str("nickname"))
        SearchDetailResult(
            title = cleanSearchText(cd.str("dissname")).ifBlank { fallbackTitle },
            subtitle = creator.takeIf { it.isNotBlank() }?.let { "创建者：$it · ${songs.size} 首" }
                ?: fallbackSubtitle,
            description = cleanSearchText(cd.str("desc")),
            coverUrl = httpsUrl(cd.str("logo")) ?: fallbackCover,
            songs = songs,
        )
    }.getOrDefault(SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover))

    private fun fetchPlaylistDetailKuwo(
        playlistId: String,
        fallbackTitle: String,
        fallbackSubtitle: String,
        fallbackCover: String?,
    ): SearchDetailResult = runCatching {
        val text = get(
            "https://m.kuwo.cn/newh5app/wapi/api/www/playlist/playListInfo?pid=${encode(playlistId)}&pn=1&rn=100",
            referer = "https://www.kuwo.cn/",
        ) ?: return@runCatching SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover)
        val data = json.parseToJsonElement(text).jsonObject["data"] as? JsonObject
            ?: return@runCatching SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover)
        val songs = (data["musicList"] as? JsonArray).orEmpty().mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val rid = obj.str("rid").ifBlank { obj.str("musicrid").removePrefix("MUSIC_") }
            val name = cleanSearchText(obj.str("name"))
            if (rid.isBlank() || name.isBlank()) return@mapNotNull null
            SongCandidate(
                source = MusicSource.KUWO,
                id = rid,
                name = name,
                artist = cleanSearchText(obj.str("artist")).replace("&", "/"),
                album = cleanSearchText(obj.str("album")),
                coverUrl = httpsUrl(obj.str("pic").ifBlank { obj.str("albumpic") }),
                durationMs = obj.long("duration") * 1000L,
            )
        }.distinctBy { it.id }
        val creator = cleanSearchText(data.str("uname"))
        SearchDetailResult(
            title = cleanSearchText(data.str("name")).ifBlank { fallbackTitle },
            subtitle = creator.takeIf { it.isNotBlank() }?.let { "创建者：$it · ${songs.size} 首" }
                ?: fallbackSubtitle,
            description = cleanSearchText(data.str("info")),
            coverUrl = httpsUrl(data.str("img700").ifBlank { data.str("img") }) ?: fallbackCover,
            songs = songs,
        )
    }.getOrDefault(SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover))

    private fun fetchPlaylistDetailKugou(
        playlistId: String,
        fallbackTitle: String,
        fallbackSubtitle: String,
        fallbackCover: String?,
    ): SearchDetailResult = runCatching {
        val text = get(
            "https://mobiles.kugou.com/api/v3/special/song?specialid=${encode(playlistId)}&page=1&pagesize=100",
        ) ?: return@runCatching SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover)
        val arr = json.parseToJsonElement(text).jsonObject["data"]?.jsonObject?.get("info") as? JsonArray
            ?: return@runCatching SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover)
        val songs = arr.mapNotNull { el ->
            (el as? JsonObject)?.let { parseKugouDetailSong(it, fallbackArtist = "", fallbackCover = fallbackCover) }
        }.distinctBy { it.id }
        SearchDetailResult(
            title = fallbackTitle,
            subtitle = fallbackSubtitle.ifBlank { "酷狗歌单 · ${songs.size} 首" },
            coverUrl = fallbackCover,
            songs = songs,
        )
    }.getOrDefault(SearchDetailResult(fallbackTitle, fallbackSubtitle, coverUrl = fallbackCover))

    // =========================================================================
    // 5. 曲目解析辅助
    // =========================================================================

    private fun parseQqGatewaySong(obj: JsonObject): SongCandidate? {
        val mid = obj.str("mid").ifBlank { obj.str("songmid") }
        val name = cleanSearchText(obj.str("title").ifBlank { obj.str("name").ifBlank { obj.str("songname") } })
        if (mid.isBlank() || mid == "0" || name.isBlank()) return null
        val albumObj = obj["album"] as? JsonObject
        val albumMid = albumObj?.str("mid").orEmpty().ifBlank { obj.str("albummid") }
        val albumName = cleanSearchText(albumObj?.str("name").orEmpty().ifBlank { obj.str("albumname") })
        val artist = (obj["singer"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.str("name")?.takeIf { n -> n.isNotBlank() } }
            .joinToString("/")
        return SongCandidate(
            source = MusicSource.QQ,
            id = mid,
            name = name,
            artist = cleanSearchText(artist),
            album = albumName,
            coverUrl = albumMid.takeIf { it.isNotBlank() }
                ?.let { "https://y.gtimg.cn/music/photo_new/T002R500x500M000$it.jpg" },
            durationMs = obj.long("interval") * 1000L,
            publishedAtMs = parsePublishedAtMs(obj["time_public"] ?: obj["pubtime"]),
        )
    }

    private fun parseNeteaseSong(obj: JsonObject, fallbackCover: String? = null): SongCandidate? {
        val id = obj.str("id")
        val name = cleanSearchText(obj.str("name"))
        if (id.isBlank() || name.isBlank()) return null
        val artistsArr = (obj["ar"] as? JsonArray) ?: (obj["artists"] as? JsonArray)
        val artist = artistsArr.orEmpty()
            .mapNotNull { (it as? JsonObject)?.str("name")?.takeIf { n -> n.isNotBlank() } }
            .joinToString("/")
        val albumObj = (obj["al"] as? JsonObject) ?: (obj["album"] as? JsonObject)
        val albumName = cleanSearchText(albumObj?.str("name").orEmpty())
        val cover = httpsUrl(albumObj?.str("picUrl").orEmpty())?.let { "$it?param=400y400" } ?: fallbackCover
        val duration = obj.long("dt").takeIf { it > 0L } ?: obj.long("duration")
        return SongCandidate(
            source = MusicSource.NETEASE,
            id = id,
            name = name,
            artist = cleanSearchText(artist),
            album = albumName,
            coverUrl = cover,
            durationMs = duration,
            publishedAtMs = parsePublishedAtMs(obj["publishTime"] ?: albumObj?.get("publishTime")),
        )
    }

    private fun parseKuwoTrack(
        obj: JsonObject,
        fallbackAlbum: String = "",
        fallbackCover: String? = null,
    ): SongCandidate? {
        val rid = obj.str("musicrid").removePrefix("MUSIC_").ifBlank { obj.str("rid") }
        val name = cleanSearchText(obj.str("name").ifBlank { obj.str("SONGNAME") })
        if (rid.isBlank() || name.isBlank()) return null
        val rawPic = obj.str("web_albumpic_short").ifBlank { obj.str("hts_MVPIC") }
        val cover = when {
            rawPic.startsWith("http", ignoreCase = true) -> httpsUrl(rawPic)
            rawPic.isNotBlank() -> "https://img1.kuwo.cn/star/albumcover/$rawPic"
            else -> fallbackCover
        }
        return SongCandidate(
            source = MusicSource.KUWO,
            id = rid,
            name = name,
            artist = cleanSearchText(obj.str("artist").ifBlank { obj.str("ARTIST") }).replace("&", "/"),
            album = cleanSearchText(obj.str("album").ifBlank { obj.str("ALBUM") }).ifBlank { fallbackAlbum },
            coverUrl = cover,
            durationMs = obj.long("duration") * 1000L,
        )
    }

    private fun parseKugouDetailSong(
        obj: JsonObject,
        fallbackArtist: String,
        fallbackCover: String? = null,
    ): SongCandidate? {
        val hash = obj.str("hash")
        if (hash.isBlank()) return null
        val filename = cleanSearchText(obj.str("filename"))
        val split = filename.split(" - ", limit = 2)
        val (artist, name) = if (split.size == 2) {
            split[0].trim() to split[1].trim()
        } else {
            fallbackArtist to filename
        }
        if (name.isBlank()) return null
        val cover = kugouImage(obj.str("trans_param").ifBlank { obj.str("imgurl") }) ?: fallbackCover
        return SongCandidate(
            source = MusicSource.KUGOU,
            id = hash,
            name = name,
            artist = artist,
            album = cleanSearchText(obj.str("album_name").ifBlank { obj.str("remark") }),
            coverUrl = cover,
            durationMs = obj.long("duration") * 1000L,
        )
    }

    // =========================================================================
    // 6. 网络与 JSON 工具
    // =========================================================================

    private fun get(url: String, referer: String? = null): String? = try {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
        if (!referer.isNullOrBlank()) builder.header("Referer", referer)
        client.newCall(builder.build()).execute().use { resp ->
            if (resp.isSuccessful) resp.body.string() else null
        }
    } catch (_: Exception) {
        null
    }

    private fun parseKuwoObject(raw: String): JsonObject? {
        runCatching { return json.parseToJsonElement(raw).jsonObject }
        val normalized = normalizeSingleQuotedJson(raw)
        return runCatching { json.parseToJsonElement(normalized).jsonObject }.getOrNull()
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun JsonObject.int(key: String): Int =
        (this[key] as? JsonPrimitive)?.intOrNull ?: str(key).toIntOrNull() ?: 0

    private fun JsonObject.long(key: String): Long =
        (this[key] as? JsonPrimitive)?.longOrNull ?: str(key).toLongOrNull() ?: 0L

    private fun httpsUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("http://", ignoreCase = true) -> "https://" + trimmed.removePrefix("http://")
            trimmed.startsWith("//") -> "https:$trimmed"
            else -> null
        }
    }

    private fun kugouImage(raw: String): String? =
        httpsUrl(raw.replace("{size}", "400"))

    private fun formatEpochDate(ms: Long): String {
        if (ms <= 0L) return ""
        return runCatching {
            java.time.Instant.ofEpochMilli(ms)
                .atZone(java.time.ZoneId.systemDefault())
                .toLocalDate()
                .toString()
        }.getOrDefault("")
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

        private const val HOT_CACHE_TTL_MS = 15 * 60 * 1000L
        private const val SUGGEST_CACHE_TTL_MS = 5 * 60 * 1000L
        private const val MAX_SUGGESTIONS = 10
        private const val MAX_SUGGEST_CACHE_SIZE = 64

        val FALLBACK_HOT_KEYWORDS = listOf(
            "周杰伦", "陈奕迅", "林俊杰", "薛之谦",
            "邓紫棋", "晴天", "起风了", "孤勇者",
            "稻香", "海阔天空", "不再犹豫", "遇见",
        )

        @Volatile
        private var instance: SearchExtrasService? = null

        fun get(): SearchExtrasService =
            instance ?: synchronized(this) {
                instance ?: SearchExtrasService().also { instance = it }
            }
    }
}

/**
 * 将酷我接口返回的 JS 单引号风格 JSON 转成标准双引号 JSON。
 * 正确处理字符串内部的 `\'`、`"`、反斜杠与换行符，避免简单 `replace("'", "\"")` 破坏英文撇号。
 */
internal fun normalizeSingleQuotedJson(raw: String): String {
    val sb = StringBuilder(raw.length + 32)
    var inSingle = false
    var inDouble = false
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        when {
            inSingle -> when (c) {
                '\\' -> {
                    val next = raw.getOrNull(i + 1)
                    if (next == '\'') {
                        sb.append('\'')
                        i += 2
                        continue
                    } else if (next != null) {
                        sb.append('\\').append(next)
                        i += 2
                        continue
                    }
                }
                '\'' -> {
                    sb.append('"')
                    inSingle = false
                }
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(c)
            }

            inDouble -> when (c) {
                '\\' -> {
                    val next = raw.getOrNull(i + 1)
                    if (next != null) {
                        sb.append('\\').append(next)
                        i += 2
                        continue
                    }
                }
                '"' -> {
                    sb.append('"')
                    inDouble = false
                }
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(c)
            }

            else -> when (c) {
                '\'' -> {
                    sb.append('"')
                    inSingle = true
                }
                '"' -> {
                    sb.append('"')
                    inDouble = true
                }
                else -> sb.append(c)
            }
        }
        i++
    }
    return sb.toString()
}

/** 清理搜索结果里的 HTML 实体与高亮标签（`<em>`, `<b>`, `&nbsp;` 等） */
internal fun cleanSearchText(raw: String): String = raw
    .replace(Regex("</?(?:em|b|i|span)[^>]*>", RegexOption.IGNORE_CASE), "")
    .replace("&apos;", "'")
    .replace("&#39;", "'")
    .replace("&quot;", "\"")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&nbsp;", " ")
    .replace("&amp;", "&")
    .trim()

/** 从完整歌词文本中截取命中关键字的 1~3 行摘要（用于 QQ 歌词搜索结果展示） */
internal fun extractLyricSnippet(rawLyric: String, keyword: String, maxLines: Int = 3): List<String> {
    if (rawLyric.isBlank()) return emptyList()
    val lines = rawLyric
        .replace("\\n", "\n")
        .split('\n', '\r')
        .map { cleanSearchText(it).replace(Regex("^\\[\\d{1,2}:\\d{2}(?:\\.\\d{1,3})?]"), "").trim() }
        .filter { it.isNotBlank() }
    if (lines.isEmpty()) return emptyList()
    val key = keyword.trim()
    val hitIndex = if (key.isNotEmpty()) {
        lines.indexOfFirst { it.contains(key, ignoreCase = true) }
    } else {
        -1
    }
    if (hitIndex < 0) return lines.take(maxLines)
    val start = (hitIndex - 1).coerceAtLeast(0)
    val end = (start + maxLines).coerceAtMost(lines.size)
    return lines.subList(start, end)
}

/** 多源结果轮询交错合并并去重，保证「全部」聚合模式下各音源均匀呈现 */
internal fun <T> interleaveMerge(
    lists: List<List<T>>,
    keyOf: (T) -> String,
    limit: Int = Int.MAX_VALUE,
): List<T> {
    if (lists.isEmpty() || limit <= 0) return emptyList()
    val maxLen = lists.maxOfOrNull { it.size } ?: 0
    val seen = HashSet<String>()
    val result = ArrayList<T>()
    for (i in 0 until maxLen) {
        for (list in lists) {
            val item = list.getOrNull(i) ?: continue
            if (seen.add(keyOf(item))) {
                result += item
                if (result.size >= limit) return result
            }
        }
    }
    return result
}
