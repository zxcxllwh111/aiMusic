package com.aimusic.player.data.remote

import android.content.Context

/**
 * 单个音源的能力：按关键词搜索候选、取候选歌词。
 *
 * 封面地址直接在搜索结果里给出（[SongCandidate.coverUrl]）：
 * QQ 音乐可由 albummid 直接拼出，网易云需要额外一次详情请求（见 withCover）。
 */
interface MusicProvider {

    val source: MusicSource

    /**
     * 搜索候选。
     * @param withCover 为 true 时保证返回的 [SongCandidate.coverUrl] 已解析
     * @param page 从 0 开始的页码，在线搜索翻页用
     */
    suspend fun search(
        keyword: String,
        limit: Int = 10,
        withCover: Boolean = false,
        page: Int = 0,
    ): List<SongCandidate>

    /** 取歌词，返回 (原文 LRC, 翻译 LRC?) */
    suspend fun lyric(candidate: SongCandidate): Pair<String, String?>

    companion object {
        fun of(context: Context, source: MusicSource): MusicProvider = when (source) {
            MusicSource.NETEASE -> NeteaseProvider.get(context)
            MusicSource.QQ -> QqProvider.get()
            MusicSource.KUWO -> KuwoProvider.get()
            MusicSource.KUGOU -> KugouProvider.get()
            MusicSource.QISHUI -> QishuiProvider.get()
        }
    }
}
