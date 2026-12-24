package com.aimusic.player.data.remote

import kotlinx.serialization.Serializable

/**
 * 网易云搜索响应：/search?keywords=xxx
 */
@Serializable
data class SearchResponse(
    val result: SearchResult? = null,
)

@Serializable
data class SearchResult(
    val songs: List<NcmSong> = emptyList(),
)

@Serializable
data class NcmSong(
    val id: Long,
    val name: String = "",
    /** /api/search/get/ 的歌手字段 */
    val artists: List<NcmArtist> = emptyList(),
    /** /api/cloudsearch/pc 的歌手字段 */
    val ar: List<NcmArtist> = emptyList(),
    /** /api/search/get/ 的专辑字段 */
    val album: NcmAlbum? = null,
    /** /api/cloudsearch/pc 的专辑字段 */
    val al: NcmAlbum? = null,
    /** 发行时间（毫秒 epoch），专辑表上带的时间就是歌曲发行时间；缺失时为 0 */
    val publishTime: Long = 0L,
    /** 时长：老搜索接口给毫秒（duration），云搜索给秒（interval） */
    val duration: Long = 0L,
    val interval: Long = 0L,
) {
    val artistText: String
        get() = (artists.ifEmpty { ar }).joinToString("/") { it.name }

    val albumText: String
        get() = album?.name ?: al?.name.orEmpty()

    val durationMs: Long
        get() = if (duration > 0) duration else interval * 1000L
}

@Serializable
data class NcmArtist(
    val name: String = "",
)

@Serializable
data class NcmAlbum(
    val name: String = "",
)

/**
 * 网易云歌词响应：/lyric?id=xxx
 */
@Serializable
data class LyricResponse(
    val lrc: LyricPart? = null,
    val tlyric: LyricPart? = null,
)

@Serializable
data class LyricPart(
    val lyric: String? = null,
)

/**
 * 网易云歌曲详情响应：/song/detail?ids=xxx（用于取专辑封面 picUrl）
 */
@Serializable
data class SongDetailResponse(
    val songs: List<SongDetail> = emptyList(),
)

@Serializable
data class SongDetail(
    val id: Long = 0L,
    val al: AlbumDto? = null,
    val album: AlbumDto? = null,
    /** 歌曲发行时间（毫秒 epoch），/song/detail 会带；缺失为 0 */
    val publishTime: Long = 0L,
)

@Serializable
data class AlbumDto(
    val picUrl: String? = null,
)
