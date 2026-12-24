package com.aimusic.player.data.repository

import android.content.Context
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.lyric.LrcParser
import com.aimusic.player.data.lyric.LyricLine
import com.aimusic.player.data.remote.MusicProvider
import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.remote.RemoteTracks
import com.aimusic.player.data.remote.SongCandidate
import com.aimusic.player.data.room.LyricCacheEntity
import com.aimusic.player.data.room.MusicDatabase
import com.aimusic.player.data.local.asDisplayArtist
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * 歌词结果：解析后的行 + 搜索候选（供手动选择）
 *
 * [error] 只在「接口本身失败」时有值——用来把「网络/接口挂了」和「确实没有这首歌的歌词」
 * 区分开，前者要给重试入口，后者不该让用户白等（评论页当年就是混在一起被吐槽的）。
 */
data class LyricResult(
    val lines: List<LyricLine>,
    val candidates: List<SongCandidate>,
    val fromCache: Boolean,
    val error: String? = null,
)

/**
 * 歌词仓库：Room 缓存优先 → 音源 API（网易云 / QQ 音乐）；失败静默降级返回空
 */
class LyricRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val dao = MusicDatabase.get(appContext).musicDao()
    private val settings = SettingsRepository.get(appContext)
    private val titleStore = TitleOverrideStore.get(appContext)
    private val idStore = SourceIdStore.get(appContext)

    /** 同一首歌的歌词请求串行化：后台预取与播放页加载并发时，后到者直接命中缓存 */
    private val locks = ConcurrentHashMap<Long, Mutex>()

    /** 每次进程只清理一次过期缓存 */
    @Volatile
    private var pruned = false

    private fun lockFor(mediaId: Long): Mutex {
        // 长期播放会为每首歌留下一个 Mutex：超过上限时回收没人持有的锁
        if (locks.size > MAX_LOCKS) {
            val iterator = locks.entries.iterator()
            while (iterator.hasNext() && locks.size > MAX_LOCKS) {
                val entry = iterator.next()
                if (!entry.value.isLocked) locks.remove(entry.key, entry.value)
            }
        }
        return locks.getOrPut(mediaId) { Mutex() }
    }

    private suspend fun pruneIfNeeded() {
        if (pruned) return
        pruned = true
        runCatching { dao.pruneLyricCache(System.currentTimeMillis() - CACHE_TTL_MS) }
    }

    /** 候选层用的音源：上次手动选过的优先，否则用设置里的默认音源 */
    suspend fun defaultSource(): MusicSource =
        MusicSource.matchSource(settings.resolvedCandidateSource())

    /** 显示名（自定义标题优先，否则原文件名） */
    private suspend fun displayTitle(song: Song): String =
        titleStore.title(song.id) ?: song.title

    /**
     * 获取歌词：优先缓存，其次按「标题 歌手」搜索并逐个候选尝试，
     * 直到取到带时间轴的歌词（跳过纯音乐/无歌词候选）
     */
    suspend fun getLyric(song: Song, source: MusicSource? = null): LyricResult {
        pruneIfNeeded()
        return lockFor(song.id).withLock { loadLyric(song, source ?: defaultSource()) }
    }

    private suspend fun loadLyric(song: Song, source: MusicSource): LyricResult {
        // 1. 缓存
        dao.lyricCache(song.id)?.let { cache ->
            val lines = LrcParser.parse(cache.lrc, cache.tlyric)
            if (lines.isNotEmpty()) {
                return LyricResult(lines, emptyList(), fromCache = true)
            }
        }
        // 1.5 在线试听：直接用这首歌自己的音源 id 取歌词，而不是再按歌名去别的音源搜
        //     （按名字搜容易匹配到翻唱 / DJ 版等别的版本，歌词就对不上）
        RemoteTracks.candidateOf(song.id)?.let { own ->
            val lines = runCatching { fetchAndCache(song.id, own) }.getOrDefault(emptyList())
            if (lines.isNotEmpty()) {
                return LyricResult(lines, emptyList(), fromCache = false)
            }
        }
        // 2. 已「锁定」的音源侧 id（上次匹配成功或手动选过的那个）：
        //    直接用 id 取歌词，省掉一次按歌名搜索——这也是"匹配结果锁定"的落点。
        //    改名时 SongMetaRepository 会清掉映射，所以改了名字仍然会重新匹配。
        idStore.get(source, song.id)?.takeIf { it.isNotBlank() }?.let { lockedId ->
            val locked = SongCandidate(
                source = source,
                id = lockedId,
                name = song.title,
                artist = song.artist,
            )
            val lines = runCatching { fetchAndCache(song.id, locked) }.getOrDefault(emptyList())
            if (lines.isNotEmpty()) {
                return LyricResult(lines, emptyList(), fromCache = false)
            }
        }

        // 3. 联网：默认音源优先；酷我没有公开歌词接口，自动回退到其它音源
        val keyword = searchKeyword(song)
        var primaryCandidates: List<SongCandidate> = emptyList()
        var searchError: String? = null
        for (target in lyricSources(source)) {
            val result = runCatching {
                MusicProvider.of(appContext, target).search(keyword)
            }
            // 记下第一个接口报错：全都搜不到时要能告诉用户"是接口挂了"而不是"没有歌词"
            result.exceptionOrNull()?.let { error ->
                if (searchError == null) searchError = error.message ?: error.javaClass.simpleName
            }
            val candidates = result.getOrDefault(emptyList())
            if (target == source) primaryCandidates = candidates
            for (candidate in rankCandidates(song, candidates)) {
                val lines = runCatching { fetchAndCache(song.id, candidate) }.getOrDefault(emptyList())
                if (lines.isNotEmpty()) {
                    return LyricResult(lines, candidates, fromCache = false)
                }
            }
        }
        // 静默降级：有错误信息就带回去，界面据此给出"重试"
        return LyricResult(emptyList(), primaryCandidates, fromCache = false, error = searchError)
    }

    /** 歌词音源顺序：酷我没歌词接口，命中不到时回退到酷狗/QQ/网易云 */
    private fun lyricSources(source: MusicSource): List<MusicSource> = when (source) {
        MusicSource.KUWO -> listOf(
            MusicSource.KUWO,
            MusicSource.KUGOU,
            MusicSource.QQ,
            MusicSource.NETEASE,
        )

        else -> listOf(source)
    }

    /**
     * 搜索候选歌曲列表（手动切换歌词用）
     */
    suspend fun searchCandidates(
        song: Song,
        source: MusicSource? = null,
    ): Result<List<SongCandidate>> = runCatching {
        val target = source ?: defaultSource()
        MusicProvider.of(appContext, target).search(searchKeyword(song))
    }

    /**
     * 手动选择候选后拉取歌词
     */
    suspend fun getLyricByCandidate(songId: Long, candidate: SongCandidate): LyricResult =
        lockFor(songId).withLock {
            try {
                val lines = fetchAndCache(songId, candidate)
                LyricResult(lines, emptyList(), fromCache = false)
            } catch (e: Exception) {
                LyricResult(emptyList(), emptyList(), false)
            }
        }

    private suspend fun searchKeyword(song: Song): String {
        val title = displayTitle(song).trim()
        val artist = song.artist.asDisplayArtist()
        return listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
    }

    /** 歌名+歌手更接近的候选优先，避免把 unknown 歌手匹配成完全不相干的歌词 */
    private suspend fun rankCandidates(song: Song, candidates: List<SongCandidate>): List<SongCandidate> {
        val title = normalize(displayTitle(song))
        val artist = normalize(song.artist.asDisplayArtist())
        return candidates.sortedByDescending { candidate ->
            var score = 0
            val name = normalize(candidate.name)
            val singer = normalize(candidate.artist)
            if (title.isNotEmpty() && name == title) score += 4
            else if (title.isNotEmpty() && (name.contains(title) || title.contains(name))) score += 2
            if (artist.isNotEmpty() && singer.contains(artist)) score += 3
            score
        }
    }

    private fun normalize(value: String): String =
        value.lowercase().replace(Regex("""[\s\-_/·.，,（）()]"""), "")

    /** 拉取并解析单个候选的歌词，成功（有歌词行）时写入缓存 */
    private suspend fun fetchAndCache(
        mediaId: Long,
        candidate: SongCandidate,
    ): List<LyricLine> {
        val provider = MusicProvider.of(appContext, candidate.source)
        val (lrc, tlyric) = provider.lyric(candidate)
        val lines = LrcParser.parse(lrc, tlyric)
        if (lines.isNotEmpty()) {
            dao.cacheLyric(LyricCacheEntity(mediaId = mediaId, lrc = lrc, tlyric = tlyric))
            // 命中即锁定：这首歌以后直接用这个音源 id 取歌词，不再按歌名搜
            runCatching { idStore.put(candidate.source, mediaId, candidate.id) }
        }
        return lines
    }

    companion object {
        /** 歌词缓存有效期：过期后重新联网匹配，避免错误匹配永久占位 */
        private const val CACHE_TTL_MS = 30L * 24 * 60 * 60 * 1000

        /** 常驻互斥锁上限，超过后回收未持有的锁 */
        private const val MAX_LOCKS = 256

        @Volatile
        private var instance: LyricRepository? = null

        fun get(context: Context): LyricRepository =
            instance ?: synchronized(this) {
                instance ?: LyricRepository(context).also { instance = it }
            }
    }
}
