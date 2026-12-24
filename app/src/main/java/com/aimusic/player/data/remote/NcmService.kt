package com.aimusic.player.data.remote

/**
 * 网易云接口门面：优先使用配置的镜像地址，
 * 失败或返回空时自动回退官方接口（两套响应字段会做兼容）
 */
object NcmService {

    @Volatile
    private var official: NcmOfficialApi? = null

    /** 镜像熔断：连续失败后一段时间内直接走官方接口，避免每次等超时 */
    @Volatile
    private var mirrorDownUntil = 0L

    private fun mirrorUsable(): Boolean = System.currentTimeMillis() >= mirrorDownUntil

    private fun markMirrorDown() {
        mirrorDownUntil = System.currentTimeMillis() + 5 * 60_000L
    }

    private fun officialApi(): NcmOfficialApi =
        official ?: synchronized(this) {
            official ?: NcmOfficialApi.create().also { official = it }
        }

    /** 搜索歌曲：镜像优先，失败或为空则回退官方（旧版搜索 → 云搜索） */
    suspend fun search(
        baseUrl: String,
        keyword: String,
        limit: Int = 10,
        offset: Int = 0,
    ): List<NcmSong> {
        if (mirrorUsable()) {
            val fromMirror = runCatching {
                NcmApi.create(baseUrl).search(keyword, limit, offset).result?.songs.orEmpty()
            }.onFailure { markMirrorDown() }.getOrDefault(emptyList())
            if (fromMirror.isNotEmpty()) return fromMirror
        }
        val fromOfficial = runCatching {
            officialApi().search(keyword, limit = limit, offset = offset).result?.songs.orEmpty()
        }.getOrDefault(emptyList())
        if (fromOfficial.isNotEmpty()) return fromOfficial
        // 旧搜索接口偶发 405（操作频繁），最后用云搜索兜底
        return runCatching {
            officialApi().cloudSearch(keyword, limit = limit, offset = offset).result?.songs.orEmpty()
        }.getOrDefault(emptyList())
    }

    /** 取歌曲封面地址：镜像（ids=a,b）与官方（ids=[a,b]）两套写法与字段都兼容 */
    suspend fun coverUrls(baseUrl: String, ids: List<Long>): Map<Long, String> {
        if (ids.isEmpty()) return emptyMap()
        if (mirrorUsable()) {
            val fromMirror = runCatching {
                NcmApi.create(baseUrl).songDetail(ids.joinToString(","))
            }.onFailure { markMirrorDown() }.getOrNull()?.songs.orEmpty().toCoverMap()
            if (fromMirror.isNotEmpty()) return fromMirror
        }

        val officialIds = ids.joinToString(",", prefix = "[", postfix = "]")
        return runCatching {
            officialApi().songDetail(officialIds)
        }.getOrNull()?.songs.orEmpty().toCoverMap()
    }

    /** 歌曲详情（封面 + 发行时间）：一次 /song/detail 同时取，避免为拿日期再发一次请求 */
    suspend fun details(baseUrl: String, ids: List<Long>): Map<Long, NcmDetail> {
        if (ids.isEmpty()) return emptyMap()
        if (mirrorUsable()) {
            val fromMirror = runCatching {
                NcmApi.create(baseUrl).songDetail(ids.joinToString(","))
            }.onFailure { markMirrorDown() }.getOrNull()?.songs.orEmpty().toDetailMap()
            if (fromMirror.isNotEmpty()) return fromMirror
        }
        val officialIds = ids.joinToString(",", prefix = "[", postfix = "]")
        return runCatching {
            officialApi().songDetail(officialIds)
        }.getOrNull()?.songs.orEmpty().toDetailMap()
    }

    /** 歌词：镜像优先，失败或为空则回退官方；返回 (原文, 翻译) */
    suspend fun lyric(baseUrl: String, id: Long): Pair<String, String?> {
        if (mirrorUsable()) {
            val mirror = runCatching { NcmApi.create(baseUrl).lyric(id) }
                .onFailure { markMirrorDown() }
                .getOrNull()
            val mirrorLrc = mirror?.lrc?.lyric.orEmpty()
            if (mirrorLrc.isNotBlank()) return mirrorLrc to mirror?.tlyric?.lyric
        }

        val fallback = runCatching { officialApi().lyric(id) }.getOrNull()
        return fallback?.lrc?.lyric.orEmpty() to fallback?.tlyric?.lyric
    }

    private fun List<SongDetail>.toCoverMap(): Map<Long, String> =
        mapNotNull { detail ->
            val url = (detail.al?.picUrl ?: detail.album?.picUrl)?.takeIf { it.isNotBlank() }
            url?.let { detail.id to it }
        }.toMap()

    private fun List<SongDetail>.toDetailMap(): Map<Long, NcmDetail> =
        mapNotNull { detail ->
            if (detail.id <= 0L) return@mapNotNull null
            val cover = (detail.al?.picUrl ?: detail.album?.picUrl)?.takeIf { it.isNotBlank() }
            detail.id to NcmDetail(coverUrl = cover, publishTimeMs = detail.publishTime.takeIf { it > 0L })
        }.toMap()
}

/** 网易云 song/detail 的一次性解析结果：封面 + 发行时间 */
data class NcmDetail(val coverUrl: String?, val publishTimeMs: Long?)
