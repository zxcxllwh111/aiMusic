package com.aimusic.player.data.repository

import android.content.Context
import com.aimusic.player.data.room.MusicDatabase

/**
 * 歌曲元信息：自定义显示名（不影响源文件）
 */
class SongMetaRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val titleStore = TitleOverrideStore.get(appContext)
    private val idStore = SourceIdStore.get(appContext)
    private val dao = MusicDatabase.get(appContext).musicDao()

    /** 重命名（传空则恢复原文件名）；改名后作废旧的音源匹配与歌词缓存 */
    suspend fun rename(mediaId: Long, title: String?) {
        titleStore.setTitle(mediaId, title)
        idStore.clearAll(mediaId)
        dao.deleteLyricCache(mediaId)
    }

    companion object {
        @Volatile
        private var instance: SongMetaRepository? = null

        fun get(context: Context): SongMetaRepository =
            instance ?: synchronized(this) {
                instance ?: SongMetaRepository(context).also { instance = it }
            }
    }
}
