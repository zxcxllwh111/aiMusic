package com.aimusic.player.data.remote

import java.util.concurrent.ConcurrentHashMap

/**
 * 在线试听曲目的「临时 id」与候选信息登记处。
 *
 * 以前每个页面各自用一个进程内自增序列发 id，App 重启后序列从头开始，
 * 同一个负数 id 会被分给另一首歌；而歌词缓存、音源 id 锁定、封面文件都按 id 落盘，
 * 结果就是试听时拿到上一次另一首歌的歌词/封面。
 *
 * 现在改成按「音源 + 音源侧歌曲 id」做稳定哈希：同一首歌永远是同一个 id，
 * 不同歌几乎不可能撞车；且始终为负数（≤ -2），不会与 MediaStore 的本地 id（正数）冲突，
 * 也避开了 -1（"没有歌"）。
 */
object RemoteTracks {

    private val candidates = ConcurrentHashMap<Long, SongCandidate>()

    fun idOf(candidate: SongCandidate): Long = idOf(candidate.source, candidate.id)

    fun idOf(source: MusicSource, sourceId: String): Long {
        // FNV-1a 64 位
        var h = -0x340d631b7bdddcdbL
        for (ch in "${source.name}_$sourceId") {
            h = h xor ch.code.toLong()
            h *= 0x100000001b3L
        }
        return -((h and 0x3FFF_FFFF_FFFF_FFFFL) + 2L)
    }

    /** 记下这首在线歌的候选信息（封面地址、音源 id），返回它的稳定 id */
    fun register(candidate: SongCandidate): Long {
        val id = idOf(candidate)
        candidates[id] = candidate
        return id
    }

    fun candidateOf(songId: Long): SongCandidate? =
        if (songId < 0L) candidates[songId] else null
}
