package com.aimusic.player.data.repository

import android.content.Context
import com.aimusic.player.data.local.LocalArtwork
import com.aimusic.player.data.local.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 切歌时的自动补全：缺封面则联网匹配第一张，同时后台预取歌词。
 *
 * 说明：
 * - 封面只在「应用内匹配/内嵌/系统缩略图全都没有」时才自动下载，避免覆盖文件里本来就正确的内嵌封面；
 * - 每首歌每个进程只尝试一次，防止来回切歌时重复联网；
 * - 歌词预取走 [LyricRepository] 的缓存，播放页打开时直接命中。
 */
class AutoMatchRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val settings = SettingsRepository.get(appContext)
    private val covers = CoverRepository.get(appContext)
    private val lyrics = LyricRepository.get(appContext)
    private val metadata = MetadataMatchRepository.get(appContext)

    private val coverTried = java.util.Collections.synchronizedSet(mutableSetOf<Long>())
    private val lyricTried = java.util.Collections.synchronizedSet(mutableSetOf<Long>())
    private val metaTried = java.util.Collections.synchronizedSet(mutableSetOf<Long>())

    /**
     * 切歌时调用。返回是否成功应用了新封面（用于通知界面刷新）。
     */
    suspend fun onSongChanged(song: Song): Boolean = withContext(Dispatchers.IO) {
        prefetchLyric(song)
        autoMatchMeta(song)
        autoMatchCover(song)
    }

    /** 自动补全缺失的歌手/专辑（<unknown> 之类的脏数据也算缺失） */
    private suspend fun autoMatchMeta(song: Song) {
        if (!metaTried.add(song.id)) return
        runCatching { metadata.autoMatch(song) }
    }

    /** 自动匹配封面：无封面且开关开启时，取搜索的第一个候选下载 */
    private suspend fun autoMatchCover(song: Song): Boolean {
        if (!settings.autoMatchCover.first()) return false
        if (!coverTried.add(song.id)) return false
        val uri = song.uri.takeIf { it.toString().isNotEmpty() }
        if (LocalArtwork.hasAnyCover(appContext, song.id, uri)) return false
        return covers.matchCover(song)
    }

    /** 后台预取歌词（已缓存则直接返回） */
    private suspend fun prefetchLyric(song: Song) {
        if (!lyricTried.add(song.id)) return
        runCatching { lyrics.getLyric(song) }
    }

    /** 清除尝试记录（改名后需要按新名字重新匹配） */
    fun forget(mediaId: Long) {
        coverTried.remove(mediaId)
        lyricTried.remove(mediaId)
        metaTried.remove(mediaId)
    }

    companion object {
        @Volatile
        private var instance: AutoMatchRepository? = null

        fun get(context: Context): AutoMatchRepository =
            instance ?: synchronized(this) {
                instance ?: AutoMatchRepository(context).also { instance = it }
            }
    }
}
