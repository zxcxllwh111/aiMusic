package com.aimusic.player.data.remote

/**
 * 在线搜索分类标签。
 */
enum class SearchTab(val label: String) {
    SONG("单曲"),
    ARTIST("歌手"),
    ALBUM("专辑"),
    PLAYLIST("歌单"),
    LYRIC("歌词");
}

/**
 * 在线搜索音源筛选（包含「全部」聚合模式）。
 */
enum class SearchSourceFilter(
    val label: String,
    val musicSource: MusicSource?,
) {
    ALL("全部", null),
    KUWO("酷我", MusicSource.KUWO),
    NETEASE("网易云", MusicSource.NETEASE),
    KUGOU("酷狗", MusicSource.KUGOU),
    QQ("QQ音乐", MusicSource.QQ),
    QISHUI("汽水", MusicSource.QISHUI);

    companion object {
        /** 「全部」聚合搜索实际并发请求的音源（不含仅搜索不可播的汽水，避免列表混入不可播放项） */
        val AGGREGATE_SOURCES = listOf(
            MusicSource.KUWO,
            MusicSource.NETEASE,
            MusicSource.KUGOU,
            MusicSource.QQ,
        )

        fun fromMusicSource(source: MusicSource): SearchSourceFilter =
            entries.firstOrNull { it.musicSource == source } ?: KUWO
    }
}

/** 歌手搜索结果 */
data class ArtistCandidate(
    val source: MusicSource,
    val id: String,
    val name: String,
    val coverUrl: String? = null,
    val songCount: Int = 0,
    val albumCount: Int = 0,
) {
    val uniqueKey: String get() = "${source.name}_artist_$id"
}

/** 专辑搜索结果 */
data class AlbumCandidate(
    val source: MusicSource,
    val id: String,
    val name: String,
    val artist: String = "",
    val coverUrl: String? = null,
    val publishTime: String = "",
    val songCount: Int = 0,
) {
    val uniqueKey: String get() = "${source.name}_album_$id"
}

/** 歌单搜索结果 */
data class PlaylistCandidate(
    val source: MusicSource,
    val id: String,
    val name: String,
    val creator: String = "",
    val coverUrl: String? = null,
    val songCount: Int = 0,
    val playCount: Long = 0L,
    val description: String = "",
) {
    val uniqueKey: String get() = "${source.name}_playlist_$id"
}

/** 歌词搜索结果（携带命中的歌词片段） */
data class LyricSearchCandidate(
    val song: SongCandidate,
    val matchedLines: List<String>,
) {
    val uniqueKey: String get() = "${song.source.name}_lyric_${song.id}"
}

/** 搜索详情页类型 */
enum class SearchDetailType(val label: String) {
    ARTIST("歌手"),
    ALBUM("专辑"),
    PLAYLIST("歌单");

    companion object {
        fun fromKey(key: String?): SearchDetailType =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: PLAYLIST
    }
}

/** 搜索详情页加载结果 */
data class SearchDetailResult(
    val title: String,
    val subtitle: String = "",
    val description: String = "",
    val coverUrl: String? = null,
    val songs: List<SongCandidate> = emptyList(),
    val albums: List<AlbumCandidate> = emptyList(),
)
