package com.aimusic.player.data.remote

import android.content.Context
import com.aimusic.player.data.repository.SettingsRepository
import kotlinx.coroutines.flow.first

/**
 * 网易云音源：包装 [NcmService]（镜像优先 + 官方兜底），把 [NcmSong] 转成通用候选
 */
class NeteaseProvider private constructor(context: Context) : MusicProvider {

    private val settings = SettingsRepository.get(context.applicationContext)

    override val source: MusicSource = MusicSource.NETEASE

    override suspend fun search(
        keyword: String,
        limit: Int,
        withCover: Boolean,
        page: Int,
    ): List<SongCandidate> {
        val baseUrl = settings.apiBaseUrl.first()
        val offset = page.coerceAtLeast(0) * limit.coerceAtLeast(1)
        val songs = NcmService.search(baseUrl, keyword, limit, offset)
        if (songs.isEmpty()) return emptyList()
        val detailMap = if (withCover) {
            NcmService.details(baseUrl, songs.map { it.id })
        } else {
            emptyMap()
        }
        return songs.map { song ->
            SongCandidate(
                source = MusicSource.NETEASE,
                id = song.id.toString(),
                // 网易云的 name 自带版本后缀（实测「晴天(深情版)」「晴天 (钢琴版) [原唱: 周杰伦]」）；
                // alia/alias 是别名不是版本，别混用
                name = song.name,
                artist = song.artistText,
                album = song.albumText,
                coverUrl = detailMap[song.id]?.coverUrl,
                durationMs = song.durationMs,
                // 搜索接口不带发行日期，用 /song/detail 的 publishTime（毫秒）兜底
                publishedAtMs = detailMap[song.id]?.publishTimeMs
                    ?: song.publishTime.takeIf { it > 0L },
            )
        }
    }

    override suspend fun lyric(candidate: SongCandidate): Pair<String, String?> {
        val id = candidate.id.toLongOrNull() ?: return "" to null
        return NcmService.lyric(settings.apiBaseUrl.first(), id)
    }

    companion object {
        @Volatile
        private var instance: NeteaseProvider? = null

        fun get(context: Context): NeteaseProvider =
            instance ?: synchronized(this) {
                instance ?: NeteaseProvider(context).also { instance = it }
            }
    }
}
