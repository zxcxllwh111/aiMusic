package com.aimusic.player.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.lyric.LrcParser
import com.aimusic.player.data.lyric.LyricLine
import com.aimusic.player.data.repository.LyricRepository
import com.aimusic.player.data.repository.SettingsRepository
import com.aimusic.player.data.local.asDisplayArtist
import com.aimusic.player.data.local.isUnknownMediaText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 车载蓝牙歌词：开关开启后，按当前歌词行重设 MediaSession metadata 的 title。
 *
 * 大众探歌 MIB 实测布局为 artist / albumTitle / title，其中 title 用最大字体显示。
 * 因此只借 title 一格展示当前歌词，artist、albumTitle、description 等其余字段
 * 一律保留原值；开关默认关闭，关闭时恢复真实歌名。
 */
class CarLyricUpdater(
    private val context: Context,
    private val session: MediaSession,
    private val scope: CoroutineScope,
) {

    private val settings = SettingsRepository.get(context)
    private val lyricRepository = LyricRepository.get(context)

    private var lyricLines: List<LyricLine> = emptyList()
    private var lastLineIndex = -1
    private var lastUpdateTime = 0L
    private var loopJob: Job? = null
    private var settingsJob: Job? = null
    private var enabled = false

    /**
     * 提前量：算"当前行"时把播放位置往前挪一点。
     *
     * 车机拿到新标题后还要等自己的属性轮询才刷新（实测 1~2 秒），
     * 所以这句歌词必须"提前"推过去，否则用户听到的是这一句、看到的还是上一句。
     */
    private var leadMs = 0L

    /** 已加载歌词的歌曲 id，避免 metadata 更新触发的过渡重复拉取 */
    private var loadedSongId = -1L

    /** 当前歌名：用来识别 LRC 里「歌名 - 歌手」那种首行（它不是歌词） */
    private var currentTitle = ""

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            loadLyricForCurrent(mediaItem)
        }
    }

    fun attach() {
        session.player.addListener(playerListener)
        settingsJob = scope.launch {
            settings.carLyricEnabled.collect { on ->
                enabled = on
                if (on) {
                    loadLyricForCurrent(session.player.currentMediaItem)
                    startLoop()
                } else {
                    stopLoop()
                    restoreTitle()
                }
            }
        }
        // 提前量随时可调（设置页改完立刻生效，不用重启播放）
        scope.launch {
            settings.carLyricLeadMs.collect { ms -> leadMs = ms.toLong() }
        }
    }

    fun release() {
        session.player.removeListener(playerListener)
        settingsJob?.cancel()
        settingsJob = null
        stopLoop()
    }

    private fun loadLyricForCurrent(mediaItem: MediaItem?) {
        if (!enabled) return
        val item = mediaItem ?: return
        val meta = item.mediaMetadata
        val songId = meta.extras
            ?.takeIf { it.containsKey("songId") }
            ?.getLong("songId") ?: return
        // 同一首歌不重复拉取（updateSessionTitle 的 replaceMediaItem 会触发本回调）
        if (songId == loadedSongId && lyricLines.isNotEmpty()) return
        loadedSongId = songId
        lyricLines = emptyList()
        lastLineIndex = -1
        val originalTitle = meta.extras?.getString("originalTitle")
            ?.takeIf { !it.isUnknownMediaText() }
            ?: meta.title?.toString()?.takeIf { !it.isUnknownMediaText() }
            ?: ""
        val artist = meta.artist.asDisplayArtist()
        val album = meta.extras?.getString("internalAlbum").orEmpty()
        val uri = item.localConfiguration?.uri ?: Uri.EMPTY
        currentTitle = originalTitle
        scope.launch(Dispatchers.IO) {
            val lines = try {
                val song = Song(
                    id = songId,
                    title = originalTitle,
                    artist = artist,
                    album = album,
                    durationMs = 0L,
                    uri = uri,
                    dateAdded = 0L,
                )
                lyricRepository.getLyric(song).lines
            } catch (_: Exception) {
                emptyList()
            }
            // 结果切回主线程再赋值，避免与主线程的读取竞态；切歌后丢弃过期结果
            withContext(Dispatchers.Main) {
                if (loadedSongId != songId) return@withContext
                lyricLines = lines
                lastLineIndex = -1
            }
        }
    }

    /**
     * 车载歌词推送循环。
     *
     * 以前是固定 800ms 粗轮询，导致每句歌词最多晚 800ms 才推给车机
     * （车机端再叠加自己的属性轮询，就要 2 秒才看到）。现在改成：
     * 按"下一行歌词还有多久开始"精确 sleep，加上 [leadMs] 提前量，
     * 让车机在自己的刷新周期到达时手里已经是新的一句。
     */
    private fun startLoop() {
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            while (isActive) {
                if (!enabled) break
                val player = session.player
                if (lyricLines.isEmpty() || !player.isPlaying) {
                    delay(IDLE_POLL_MS)
                    continue
                }
                // 提前量：把播放位置往前挪，等价于"提前 N 毫秒切到这一行"
                val position = player.currentPosition + leadMs
                val index = LrcParser.findCurrentIndex(lyricLines, position)
                if (index < 0) {
                    delay(IDLE_POLL_MS)
                    continue
                }
                val line = lyricLines[index]
                // 制作信息行（作词/作曲/编曲…）和 LRC 首行「歌名 - 歌手」都不是歌词，
                // 写到车机的"歌名"位置只会让人以为显示错了；跳过它们，
                // 这一段车机保持显示真正的歌曲名。
                if (isCreditLine(line.text)) {
                    delay(IDLE_POLL_MS)
                    continue
                }
                val now = System.currentTimeMillis()
                // 行变化即更新；行未变时 5 秒兜底重设一次（部分车机需要刷新）
                if (index != lastLineIndex || now - lastUpdateTime > 5000L) {
                    lastLineIndex = index
                    lastUpdateTime = now
                    updateSessionTitle(line.text)
                }
                // 睡到"下一行开始 - 提前量"那一刻；行很长也不会睡过头
                val nextTime = lyricLines.getOrNull(index + 1)?.timeMs
                val wait = if (nextTime == null) {
                    IDLE_POLL_MS
                } else {
                    (nextTime - position).coerceIn(MIN_WAIT_MS, MAX_WAIT_MS)
                }
                delay(wait)
            }
        }
    }

    /**
     * 通过替换当前 MediaItem 的 metadata 更新车载显示。
     *
     * 只写 title：探歌 MIB 的最大字体行读取该字段；其余元数据原样保留，
     * 避免小字的歌手、专辑也跟随歌词变化。
     */
    private fun updateSessionTitle(title: String) {
        val player = session.player
        val itemIndex = player.currentMediaItemIndex
        val current = player.currentMediaItem ?: return
        val newItem = current.buildUpon()
            .setMediaMetadata(
                current.mediaMetadata.buildUpon()
                    .setTitle(title)
                    .build(),
            )
            .build()
        player.replaceMediaItem(itemIndex, newItem)
    }

    private fun stopLoop() {
        loopJob?.cancel()
        loopJob = null
    }

    /**
     * 是不是「制作信息」而不是歌词。
     *
     * 中文歌词源的前几行基本都是「作词 : 方文山」「出品：xxx」，外文歌是
     * 「Lyrics by：…」；另外不少 LRC 的第一行是「歌名 - 歌手」。
     * 这些行写进车机的歌名位置，用户看到的就是"歌名显示不对"。
     */
    private fun isCreditLine(text: String): Boolean =
        CREDIT_PREFIX.containsMatchIn(text) ||
            (currentTitle.isNotBlank() &&
                text.startsWith(currentTitle) &&
                text.contains(" - "))

    /** 关闭车载歌词时只恢复 title，其他字段始终保持原值。 */
    private fun restoreTitle() {
        val player = session.player
        val itemIndex = player.currentMediaItemIndex
        val current = player.currentMediaItem ?: return
        val meta = current.mediaMetadata
        val restored = meta.extras?.getString("originalTitle")
            ?.takeIf { it.isNotBlank() && !it.isUnknownMediaText() }
            ?: "未知歌曲"
        val newItem = current.buildUpon()
            .setMediaMetadata(
                current.mediaMetadata.buildUpon()
                    .setTitle(restored)
                    .build(),
            )
            .build()
        player.replaceMediaItem(itemIndex, newItem)
    }

    private companion object {
        /** 没有歌词/暂停时的兜底轮询间隔（不参与正常歌词节奏） */
        const val IDLE_POLL_MS = 500L

        /** 单次最长沙睡：保证暂停、拖动进度、切歌能被及时发现 */
        const val MAX_WAIT_MS = 1000L

        /** 单次最短等待：避免相邻两行时间戳过近时疯狂 replaceMediaItem */
        const val MIN_WAIT_MS = 80L

        /**
         * 制作信息行前缀：中文词/曲/制作团队 + 英文同类标签。
         * 只认行首（允许前导空白），避免把歌词正文里出现的"曲"字误判。
         */
        val CREDIT_PREFIX = Regex(
            """^\s*(作词|作曲|编曲|制作人|出品|监制|混音|母带|录音|和声|配唱|弦乐|统筹|企划|""" +
                """发行|音乐总监|录音棚|演唱|词|曲|合声|OP|SP|""" +
                """Lyricist|Lyrics?\s+by|Composed\s+by|Composer|Arranged?\s+by|Arranger|""" +
                """Produced\s+by|Producer|Mixed\s+by|Mix(ing)?|Mastered\s+by|Mastering|""" +
                """Written\s+by|Music\s+by|Vocal|Backing\s+Vocal)\s*[:：]""",
            RegexOption.IGNORE_CASE,
        )
    }
}
