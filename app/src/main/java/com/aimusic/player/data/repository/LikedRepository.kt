package com.aimusic.player.data.repository

import android.content.Context
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.room.MusicDatabase
import com.aimusic.player.data.room.toSong
import com.aimusic.player.data.room.toSongEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 「我喜欢的音乐」（红心）：一个固定的一等概念，不占用「分类」的位置。
 *
 * 和分类一样，写关联时会把歌曲元数据 upsert 进 songs 表，
 * 否则列表按 mediaId 关联不到标题/歌手。
 */
class LikedRepository private constructor(context: Context) {

    private val dao = MusicDatabase.get(context.applicationContext).musicDao()

    /** 喜欢列表（最近喜欢的在前） */
    val liked: Flow<List<Song>> = dao.observeLikedSongs().map { list -> list.map { it.toSong() } }

    /** 用于给列表行打红心标记 */
    val likedIds: Flow<Set<Long>> = dao.observeLikedIds()
        .map { ids -> ids.toSet() }

    suspend fun like(song: Song) {
        if (song.id <= 0) return
        dao.likeSong(song.toSongEntity())
    }

    suspend fun unlike(mediaId: Long) = dao.unlikeSong(mediaId)

    /** 红心按钮：已喜欢就取消，否则加入。返回操作后是否已喜欢 */
    suspend fun toggle(song: Song): Boolean {
        if (song.id <= 0) return false
        return if (dao.likedCount(song.id) > 0) {
            dao.unlikeSong(song.id)
            false
        } else {
            dao.likeSong(song.toSongEntity())
            true
        }
    }

    companion object {
        @Volatile
        private var instance: LikedRepository? = null

        fun get(context: Context): LikedRepository =
            instance ?: synchronized(this) {
                instance ?: LikedRepository(context).also { instance = it }
            }
    }
}
