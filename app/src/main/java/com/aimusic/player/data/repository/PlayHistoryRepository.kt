package com.aimusic.player.data.repository

import android.content.Context
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.room.MusicDatabase
import com.aimusic.player.data.room.toSong
import com.aimusic.player.data.room.toSongEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * 播放历史：切歌时记一次（每首歌只留最后一条），供「最近播放」与播放页「继续听」。
 *
 * 只记本地曲库的歌（媒体 id 为正）；在线试听那种临时 id 没有落库的意义。
 */
class PlayHistoryRepository private constructor(context: Context) {

    private val dao = MusicDatabase.get(context.applicationContext).musicDao()

    /** 最近播放列表（按时间倒序，最多 [RECENT_LIMIT] 首） */
    val recent: Flow<List<Song>> = dao.observeRecentSongs(RECENT_LIMIT)
        .map { list -> list.map { it.toSong() } }

    val count: Flow<Int> = dao.observeHistoryCount()

    /** 记一次播放。写库不阻塞播放，调用方把它放在 IO 上跑 */
    suspend fun record(song: Song) {
        if (song.id <= 0) return
        dao.recordPlay(song.toSongEntity())
    }

    /** 「继续听」用：最近一次播放的歌 */
    suspend fun latest(): Song? =
        dao.observeRecentSongs(1).first().firstOrNull()?.toSong()

    suspend fun clear() = dao.clearHistory()

    companion object {
        /** 首页「最近播放」只展示最近这些，太多也没人看 */
        const val RECENT_LIMIT = 100

        @Volatile
        private var instance: PlayHistoryRepository? = null

        fun get(context: Context): PlayHistoryRepository =
            instance ?: synchronized(this) {
                instance ?: PlayHistoryRepository(context).also { instance = it }
            }
    }
}
