package com.aimusic.player.playback

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.aimusic.player.data.local.LocalArtwork
import com.aimusic.player.data.local.MediaStoreScanner
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.repository.AutoMatchRepository
import com.aimusic.player.data.repository.MetadataOverride
import com.aimusic.player.data.repository.MetadataOverrideStore
import com.aimusic.player.data.repository.PlayHistoryRepository
import com.aimusic.player.data.repository.SettingsRepository
import com.aimusic.player.data.repository.TitleOverrideStore
import com.aimusic.player.data.local.asDisplayArtist
import com.aimusic.player.data.local.isUnknownMediaText
import com.aimusic.player.ui.components.coverRevisionsFlow
import com.aimusic.player.ui.components.notifyCoverChanged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.remote.SongCandidate
import com.aimusic.player.data.repository.DownloadRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 播放模式：顺序播放 / 列表循环 / 单曲循环 / 随机播放
 */
enum class PlayMode(val label: String) {
    ORDER("顺序播放"),
    LIST_LOOP("列表循环"),
    SINGLE_LOOP("单曲循环"),
    SHUFFLE("随机播放");

    companion object {
        fun fromKey(key: String?): PlayMode = entries.firstOrNull { it.name == key } ?: LIST_LOOP
    }
}

data class PlaybackUiState(
    val currentSong: Song? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playMode: PlayMode = PlayMode.LIST_LOOP,
    /** 当前播放队列（按播放列表顺序，与随机模式无关），供队列页展示/排序 */
    val queue: List<Song> = emptyList(),
    /** 当前歌在 [queue] 中的下标，-1 表示无 */
    val currentIndex: Int = -1,
    /** 队列页的「上次进入」时间戳：用于重新进入时保证状态一致（仅调试用，可忽略） */
    val queueRevision: Int = 0,
    /** 睡眠定时器剩余毫秒，-1 表示没开（播完当前歌的模式下也是 -1） */
    val sleepTimerRemainingMs: Long = -1L,
    /** 睡眠定时器：播完当前这首歌就停 */
    val sleepTimerEndOfTrack: Boolean = false,
    /** 一次性播放错误提示，UI 消费后调用 [PlaybackViewModel.consumeError] 清除 */
    val errorMessage: String? = null,
)

/**
 * 播放状态管理：桥接 MediaController 与 Compose UI
 */
class PlaybackViewModel(app: Application) : AndroidViewModel(app) {

    val connection = PlayerConnection(app)

    private val settings = SettingsRepository.get(app)
    private val titleStore = TitleOverrideStore.get(app)
    private val metaStore = MetadataOverrideStore.get(app)
    private val autoMatch = AutoMatchRepository.get(app)
    private val history = PlayHistoryRepository.get(app)
    private val downloads = DownloadRepository.get(app)

    /** 在线播放队列（按需解析直链，不阻塞一次解析整份列表） */
    private val remoteQueue = mutableListOf<SongCandidate>()
    private var remoteQueueIndex: Int = -1
    private var remoteResolveJob: Job? = null
    private var remoteErrorStreak: Int = 0

    /** 已写入播放历史的歌曲，避免同一首歌因元数据刷新被反复写库 */
    private var recordedSongId = -1L

    private var titleOverrides: Map<Long, String> = emptyMap()
    private var metaOverrides: Map<Long, MetadataOverride> = emptyMap()

    /** 已触发过自动补全的歌曲，避免同一首歌重复联网 */
    private var enrichedSongId: Long = -1L

    /**
     * 已把封面写进媒体项的歌 + 已处理过的封面版本。
     * 媒体元数据是通知栏 / 锁屏 / 车机蓝牙拿封面的唯一出口，缺了就永远是默认图标。
     */
    private var artworkSongId: Long = -1L
    private var artworkRevision: Pair<Long, Int>? = null
    private var artworkJob: Job? = null

    private val _preview = MutableStateFlow<Pair<Long, SongCandidate>?>(null)
    val preview = _preview.asStateFlow()

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private var progressJob: Job? = null
    private var sleepJob: Job? = null

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.value = _state.value.copy(isPlaying = isPlaying)
            syncProgressLoop()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            updateCurrentSong()
            // 「播完当前歌」模式：自动切到下一首的那一刻淡出暂停（用户手动切歌不算）
            if (_state.value.sleepTimerEndOfTrack &&
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
            ) {
                viewModelScope.launch {
                    fadeOutAndPause()
                    cancelSleepTimer()
                }
            }
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            syncQueue()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            updateDuration()
            syncProgressLoop()
            if (playbackState == Player.STATE_ENDED &&
                remoteQueue.isNotEmpty() &&
                remoteResolveJob?.isActive != true
            ) {
                if (_state.value.sleepTimerEndOfTrack) {
                    cancelSleepTimer()
                    return
                }
                if (_state.value.playMode != PlayMode.SINGLE_LOOP) {
                    val nextIdx = nextRemoteIndex(auto = true)
                    if (nextIdx != null) {
                        remoteQueueIndex = nextIdx
                        resolveAndPlayRemoteAt(nextIdx)
                    }
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "播放失败(${error.errorCodeName}): ${error.message}")
            if (remoteQueue.isNotEmpty()) {
                val failedTitle = remoteQueue.getOrNull(remoteQueueIndex)?.name
                    ?: _state.value.currentSong?.title.orEmpty()
                remoteErrorStreak++
                val nextIdx = if (remoteErrorStreak < MAX_REMOTE_SKIP_STREAK && remoteQueue.size > 1) {
                    nextRemoteIndex(auto = true)
                } else {
                    null
                }
                if (nextIdx != null) {
                    remoteQueueIndex = nextIdx
                    resolveAndPlayRemoteAt(nextIdx)
                } else {
                    _state.value = _state.value.copy(errorMessage = "无法播放：$failedTitle")
                    connection.controller?.pause()
                }
                return
            }
            _state.value = _state.value.copy(
                errorMessage = "无法播放：${_state.value.currentSong?.title.orEmpty()}",
            )
            // 当前项失败就跳下一首，避免整条队列卡死
            val controller = connection.controller ?: return
            if (controller.hasNextMediaItem()) {
                controller.seekToNextMediaItem()
            } else {
                controller.pause()
            }
        }
    }

    init {
        connection.whenReady { controller ->
            controller.addListener(listener)
            updateCurrentSong(controller)
            // settings 的 collect 可能还没首次发射：直接读一次持久化值，
            // 否则会把播放器先设成默认 LIST_LOOP，与持久化的 SHUFFLE 等不一致
            viewModelScope.launch {
                applyPlayMode(controller, PlayMode.fromKey(settings.playMode.first()))
            }
        }
        // 播放模式持久化并应用到当前播放器
        viewModelScope.launch {
            settings.playMode.collect { key ->
                val mode = PlayMode.fromKey(key)
                _state.value = _state.value.copy(playMode = mode)
                connection.controller?.let { applyPlayMode(it, mode) }
            }
        }
        // 自定义标题：仅在当前歌曲的覆盖值变化时才刷新并允许重新自动匹配
        viewModelScope.launch {
            titleStore.overrides.collect { overrides ->
                val currentId = _state.value.currentSong?.id
                val changed = currentId != null &&
                    titleOverrides[currentId] != overrides[currentId]
                titleOverrides = overrides
                if (changed) {
                    autoMatch.forget(currentId)
                    enrichedSongId = -1L
                    updateCurrentSong()
                    refreshCurrentMediaMetadata()
                }
            }
        }
        // 匹配到的歌手/专辑：仅当前歌曲变化时刷新媒体元数据
        viewModelScope.launch {
            metaStore.overrides.collect { overrides ->
                val currentId = _state.value.currentSong?.id
                val changed = currentId != null &&
                    metaOverrides[currentId] != overrides[currentId]
                metaOverrides = overrides
                if (changed) {
                    updateCurrentSong()
                    refreshCurrentMediaMetadata()
                }
            }
        }
        // 封面被换掉（自动匹配 / 手动匹配）：媒体项里的旧封面要一起换，
        // 否则通知栏、锁屏、车机上还挂着上一张图
        viewModelScope.launch {
            coverRevisionsFlow.collect { revisions ->
                val id = _state.value.currentSong?.id ?: return@collect
                val revision = revisions[id] ?: return@collect
                if (artworkRevision == id to revision) return@collect
                artworkRevision = id to revision
                val controller = connection.controller ?: return@collect
                _state.value.currentSong?.let { attachArtwork(controller, it, force = true) }
            }
        }
    }

    // ---- 睡眠定时器 ----

    /**
     * 定时 [minutes] 分钟后淡出并暂停。
     * 用「截止时间戳 + 每秒刷一次剩余」而不是 delay(minutes)：暂停/恢复播放不影响倒计时。
     */
    fun setSleepTimer(minutes: Int) {
        if (minutes <= 0) return
        sleepJob?.cancel()
        val endsAt = System.currentTimeMillis() + minutes * 60_000L
        _state.value = _state.value.copy(
            sleepTimerRemainingMs = minutes * 60_000L,
            sleepTimerEndOfTrack = false,
        )
        sleepJob = viewModelScope.launch {
            while (isActive) {
                val left = endsAt - System.currentTimeMillis()
                if (left <= 0L) break
                _state.value = _state.value.copy(sleepTimerRemainingMs = left)
                delay(1000L)
            }
            if (isActive) {
                fadeOutAndPause()
                cancelSleepTimer()
            }
        }
    }

    /** 播完当前这首歌就停 */
    fun setSleepTimerEndOfTrack() {
        sleepJob?.cancel()
        sleepJob = null
        _state.value = _state.value.copy(
            sleepTimerRemainingMs = -1L,
            sleepTimerEndOfTrack = true,
        )
    }

    fun cancelSleepTimer() {
        sleepJob?.cancel()
        sleepJob = null
        _state.value = _state.value.copy(
            sleepTimerRemainingMs = -1L,
            sleepTimerEndOfTrack = false,
        )
    }

    /** 睡着前先淡出再暂停：突然静音容易把人吵醒 */
    private suspend fun fadeOutAndPause() {
        val controller = connection.controller ?: return
        runCatching {
            val steps = 25
            for (step in steps downTo 1) {
                controller.volume = step / steps.toFloat()
                delay(90L)
            }
            controller.pause()
        }
        connection.controller?.volume = 1f
    }

    /** 清除一次性错误提示 */
    fun consumeError() {
        if (_state.value.errorMessage != null) {
            _state.value = _state.value.copy(errorMessage = null)
        }
    }

    /** 改名/改歌手/改专辑后同步播放器内的媒体元数据（通知/锁屏/车机也更新） */
    private suspend fun refreshCurrentMediaMetadata() {
        val controller = connection.controller ?: return
        val current = controller.currentMediaItem ?: return
        val id = current.mediaMetadata.extras
            ?.takeIf { it.containsKey("songId") }
            ?.getLong("songId") ?: return
        val stored = withContext(Dispatchers.IO) {
            MediaStoreScanner.queryById(getApplication(), id)
        } ?: return
        val meta = metaOverrides[id]
        val resolved = stored.copy(
            title = titleOverrides[id] ?: stored.title,
            artist = meta?.artist?.ifBlank { null } ?: stored.artist,
            album = meta?.album?.ifBlank { null } ?: stored.album,
        )

        val newItem = resolved.toMediaItem()
        // 重建出来的媒体项没有封面，这里重置标记，
        // 交给 onMediaItemTransition → attachArtwork 重新补
        artworkSongId = -1L
        val old = current.mediaMetadata
        val updated = newItem.mediaMetadata
        if (old.title == updated.title &&
            old.artist == updated.artist &&
            old.albumTitle == updated.albumTitle &&
            old.description == updated.description &&
            old.extras?.getString("internalAlbum") == updated.extras?.getString("internalAlbum")
        ) {
            return
        }
        // 元数据随 onMediaItemTransition 回调刷新，不必在这里立刻读（此时还没生效）
        controller.replaceMediaItem(controller.currentMediaItemIndex, newItem)
    }

    /** 顺序切换播放模式，返回切换后的模式（供 UI 提示） */
    fun cyclePlayMode(): PlayMode {
        val next = PlayMode.entries[(_state.value.playMode.ordinal + 1) % PlayMode.entries.size]
        _state.value = _state.value.copy(playMode = next)
        connection.controller?.let { applyPlayMode(it, next) }
        viewModelScope.launch { settings.setPlayMode(next.name) }
        return next
    }

    private fun applyPlayMode(controller: MediaController, mode: PlayMode) {
        // 在线队列按需单首解析：ExoPlayer 里只有当前一首，由本类监听 STATE_ENDED 控制切歌。
        // 因此非单曲循环时必须关闭 REPEAT_MODE_ALL，否则单首会无限循环无法触发切下一首。
        if (remoteQueue.isNotEmpty()) {
            controller.repeatMode = if (mode == PlayMode.SINGLE_LOOP) {
                Player.REPEAT_MODE_ONE
            } else {
                Player.REPEAT_MODE_OFF
            }
            controller.shuffleModeEnabled = false
            return
        }
        when (mode) {
            PlayMode.ORDER -> {
                controller.repeatMode = Player.REPEAT_MODE_OFF
                controller.shuffleModeEnabled = false
            }

            PlayMode.LIST_LOOP -> {
                controller.repeatMode = Player.REPEAT_MODE_ALL
                controller.shuffleModeEnabled = false
            }

            PlayMode.SINGLE_LOOP -> {
                controller.repeatMode = Player.REPEAT_MODE_ONE
                controller.shuffleModeEnabled = false
            }

            PlayMode.SHUFFLE -> {
                controller.repeatMode = Player.REPEAT_MODE_ALL
                controller.shuffleModeEnabled = true
            }
        }
    }

    fun playRemote(
        url: String,
        candidate: SongCandidate,
        previewId: Long,
    ) {
        clearRemoteQueueState()
        // 登记候选：封面地址 / 音源 id 后面取封面、取歌词都要用
        com.aimusic.player.data.remote.RemoteTracks.register(candidate)
        _preview.value = previewId to candidate
        playQueue(
            listOf(
                Song(
                    id = previewId,
                    title = candidate.name,
                    artist = candidate.artist,
                    album = candidate.album,
                    durationMs = candidate.durationMs,
                    uri = android.net.Uri.parse(url),
                    dateAdded = 0L,
                ),
            ),
            0,
        )
    }

    /**
     * 播放整份在线曲目列表（「播放全部」）：
     * 过滤掉仅支持搜索的曲目（汽水音乐），按需解析当前曲目直链，切歌/播完自动解析下一首。
     */
    fun playRemoteQueue(
        candidates: List<SongCandidate>,
        startIndex: Int = 0,
    ) {
        val playable = candidates.filter { it.source != MusicSource.QISHUI }
        if (playable.isEmpty()) {
            _state.value = _state.value.copy(errorMessage = "当前列表没有可在线播放的歌曲")
            return
        }
        val targetCandidate = candidates.getOrNull(startIndex)
        val resolvedIndex = if (targetCandidate != null) {
            playable.indexOfFirst { it.source == targetCandidate.source && it.id == targetCandidate.id }
                .takeIf { it >= 0 } ?: 0
        } else {
            0
        }
        remoteResolveJob?.cancel()
        remoteQueue.clear()
        remoteQueue.addAll(playable)
        remoteQueueIndex = resolvedIndex
        remoteErrorStreak = 0
        _state.value = _state.value.copy(
            queue = remoteQueueSongs(),
            currentIndex = remoteQueueIndex,
        )
        resolveAndPlayRemoteAt(resolvedIndex)
    }

    private fun resolveAndPlayRemoteAt(index: Int) {
        val candidate = remoteQueue.getOrNull(index) ?: return
        remoteResolveJob?.cancel()
        remoteResolveJob = viewModelScope.launch {
            var errorMessage: String? = null
            val url = try {
                downloads.resolvePreviewUrl(candidate).takeIf { it.isNotBlank() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = e.message
                null
            }
            if (url == null) {
                remoteErrorStreak++
                val nextIdx = if (remoteErrorStreak < MAX_REMOTE_SKIP_STREAK && remoteQueue.size > 1) {
                    nextRemoteIndex(auto = true)
                } else {
                    null
                }
                if (nextIdx != null) {
                    remoteQueueIndex = nextIdx
                    resolveAndPlayRemoteAt(nextIdx)
                } else {
                    val reason = errorMessage ?: "解析失败"
                    _state.value = _state.value.copy(errorMessage = "无法播放 ${candidate.name}：$reason")
                }
                return@launch
            }
            remoteErrorStreak = 0
            val previewId = remoteSongIdOf(candidate)
            _preview.value = previewId to candidate
            val song = candidate.toRemoteSong(previewId, url)
            connection.whenReady { controller ->
                applyPlayMode(controller, _state.value.playMode)
                controller.setMediaItems(listOf(song.toMediaItem()), 0, 0L)
                controller.prepare()
                controller.play()
                _state.value = _state.value.copy(
                    queue = remoteQueueSongs(),
                    currentIndex = remoteQueueIndex,
                )
            }
        }
    }

    private fun clearRemoteQueueState() {
        remoteResolveJob?.cancel()
        remoteResolveJob = null
        remoteQueue.clear()
        remoteQueueIndex = -1
        remoteErrorStreak = 0
    }

    private fun nextRemoteIndex(auto: Boolean): Int? {
        val size = remoteQueue.size
        if (size == 0) return null
        if (size == 1) return if (auto && _state.value.playMode == PlayMode.ORDER) null else 0
        return when (_state.value.playMode) {
            PlayMode.SHUFFLE -> {
                val pool = (0 until size).filter { it != remoteQueueIndex }
                pool.randomOrNull() ?: 0
            }

            PlayMode.ORDER -> {
                val next = remoteQueueIndex + 1
                if (next < size) next else if (auto) null else 0
            }

            PlayMode.LIST_LOOP, PlayMode.SINGLE_LOOP -> (remoteQueueIndex + 1) % size
        }
    }

    private fun prevRemoteIndex(): Int? {
        val size = remoteQueue.size
        if (size == 0) return null
        if (size == 1) return 0
        return when (_state.value.playMode) {
            PlayMode.SHUFFLE -> {
                val pool = (0 until size).filter { it != remoteQueueIndex }
                pool.randomOrNull() ?: 0
            }

            else -> (remoteQueueIndex - 1 + size) % size
        }
    }

    private fun remoteQueueSongs(): List<Song> =
        remoteQueue.map { candidate ->
            candidate.toRemoteSong(remoteSongIdOf(candidate), url = "")
        }

    private fun SongCandidate.toRemoteSong(id: Long, url: String): Song = Song(
        id = id,
        title = name,
        artist = artist,
        album = album,
        durationMs = durationMs,
        uri = android.net.Uri.parse(url.ifBlank { "remote://${source.name}/$id" }),
        dateAdded = 0L,
    )

    fun playQueue(songs: List<Song>, startIndex: Int) {
        clearRemoteQueueState()
        connection.whenReady { controller ->
            applyPlayMode(controller, _state.value.playMode)
            val target = songs.getOrNull(startIndex) ?: return@whenReady
            val currentId = controller.currentMediaItem
                ?.mediaMetadata?.extras
                ?.takeIf { it.containsKey("songId") }
                ?.getLong("songId")
            // 点的就是当前这首歌：不重头播，仅在暂停时继续
            if (currentId == target.id) {
                if (!controller.isPlaying) controller.play()
                return@whenReady
            }
            val items = songs.map { it.toMediaItem() }
            controller.setMediaItems(items, startIndex, 0L)
            controller.prepare()
            controller.play()
        }
    }

    fun togglePlayPause() {
        val controller = connection.controller ?: return
        if (controller.isPlaying) controller.pause() else controller.play()
    }

    fun next() {
        if (remoteQueue.isNotEmpty()) {
            val nextIdx = nextRemoteIndex(auto = false) ?: return
            remoteQueueIndex = nextIdx
            remoteErrorStreak = 0
            resolveAndPlayRemoteAt(nextIdx)
            return
        }
        val controller = connection.controller ?: return
        if (controller.hasNextMediaItem()) controller.seekToNextMediaItem()
    }

    fun previous() {
        if (remoteQueue.isNotEmpty()) {
            val prevIdx = prevRemoteIndex() ?: return
            remoteQueueIndex = prevIdx
            remoteErrorStreak = 0
            resolveAndPlayRemoteAt(prevIdx)
            return
        }
        val controller = connection.controller ?: return
        if (controller.hasPreviousMediaItem()) controller.seekToPreviousMediaItem()
    }

    fun seekTo(positionMs: Long) {
        connection.controller?.seekTo(positionMs)
        _state.value = _state.value.copy(positionMs = positionMs)
    }

    /** 从指定位置开始播放（歌词行「从这行开始播放」用：暂停状态下也要真的播起来） */
    fun playFrom(positionMs: Long) {
        val controller = connection.controller ?: return
        controller.seekTo(positionMs)
        if (!controller.isPlaying) controller.play()
        _state.value = _state.value.copy(positionMs = positionMs)
    }

    private fun updateCurrentSong(controller: MediaController? = connection.controller) {
        val c = controller ?: return
        val queue = if (remoteQueue.isNotEmpty()) remoteQueueSongs() else readQueue(c)
        val item = c.currentMediaItem ?: run {
            // 只清空当前歌曲相关字段，保留 playMode（DataStore 不会因重置再发射）
            _state.value = _state.value.copy(
                currentSong = null,
                isPlaying = false,
                positionMs = 0L,
                durationMs = 0L,
                queue = queue,
                currentIndex = if (remoteQueue.isNotEmpty()) remoteQueueIndex else -1,
            )
            return
        }
        val meta = item.mediaMetadata
        val songId = meta.extras
            ?.takeIf { it.containsKey("songId") }
            ?.getLong("songId") ?: -1L
        // 歌手/专辑也要按覆盖表取：媒体项里存的是建队列时那份，
        // 在「修改信息」里补上的歌手/专辑如果不在这里合并，播放页会一直显示旧值
        val override = metaOverrides[songId]
        _state.value = _state.value.copy(
            currentSong = Song(
                id = songId,
                title = titleOverrides[songId]
                    ?: meta.extras?.getString("originalTitle")?.takeIf { !it.isUnknownMediaText() }
                    ?: meta.title?.toString()?.takeIf { !it.isUnknownMediaText() }
                    ?: "",
                artist = override?.artist?.ifBlank { null } ?: meta.artist.asDisplayArtist(),
                album = (override?.album?.ifBlank { null }
                    ?: meta.extras?.getString("internalAlbum")?.takeIf { !it.isUnknownMediaText() }).orEmpty(),
                durationMs = c.duration.coerceAtLeast(0L),
                uri = item.localConfiguration?.uri ?: item.mediaId.let {
                    android.net.Uri.parse(it)
                },
                dateAdded = 0L,
            ),
            durationMs = c.duration.coerceAtLeast(0L),
            queue = queue,
            currentIndex = if (remoteQueue.isNotEmpty()) remoteQueueIndex else c.currentMediaItemIndex,
        )
        syncProgressLoop()
        _state.value.currentSong?.let { attachArtwork(c, it) }
        enrichCurrentSong()
        recordHistory()
    }

    /**
     * 把当前这首歌的封面写进媒体项元数据（artworkData）。
     *
     * 队列可能有几百首，逐首解码封面太慢，所以只给「当前这首歌」补，切歌时按需刷新。
     * [force] = true 用于封面被换掉之后重写（此时要先忽略"已经有了"的判断）。
     */
    private fun attachArtwork(controller: MediaController, song: Song, force: Boolean = false) {
        // 在线试听曲目是负数 id（≤ -2），同样要把封面写进媒体项；-1 / 0 才是"没有歌"
        if (song.id == -1L || song.id == 0L) return
        val item = controller.currentMediaItem ?: return
        // 只认 artworkData（位图字节）：artworkUri 那种私有 file:// 地址系统蓝牙栈读不到，
        // AVRCP 里会退化成 image source=URI，车机上照样没有封面
        if (!force) {
            if (item.mediaMetadata.artworkData != null) return
            // 这首歌已经试过了（可能本来就没有封面），别反复解码
            if (artworkSongId == song.id) return
        }
        artworkSongId = song.id
        artworkJob?.cancel()
        artworkJob = viewModelScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                LocalArtwork.artworkBytes(getApplication(), song.id, song.uri)
            } ?: return@launch
            // 解码期间可能已经切歌 / 媒体项被替换过，按 id 复核一次再写
            if (_state.value.currentSong?.id != song.id) return@launch
            val current = controller.currentMediaItem ?: return@launch
            if (current.mediaMetadata.extras?.getLong("songId") != song.id) return@launch
            val updated = current.buildUpon()
                .setMediaMetadata(
                    current.mediaMetadata.buildUpon()
                        .setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                        .build(),
                )
                .build()
            controller.replaceMediaItem(controller.currentMediaItemIndex, updated)
        }
    }

    /** 切歌时记一次播放历史（每首歌只留最后一条），供「最近播放」与播放页「继续听」 */
    private fun recordHistory() {
        val song = _state.value.currentSong ?: return
        if (song.id <= 0 || song.id == recordedSongId) return
        recordedSongId = song.id
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { history.record(song) }
        }
    }

    // ---- 播放队列 ----

    /** 从播放器读回整条队列（改名/改歌手后的显示值也在这里合并进去） */
    private fun readQueue(controller: MediaController): List<Song> =
        (0 until controller.mediaItemCount).map { i ->
            queueSongOf(controller.getMediaItemAt(i))
        }

    /** MediaItem → Song：队列里只有 id/标题/歌手/专辑/uri 这些信息，时长按 0 处理 */
    private fun queueSongOf(item: MediaItem): Song {
        val meta = item.mediaMetadata
        val songId = meta.extras
            ?.takeIf { it.containsKey("songId") }
            ?.getLong("songId") ?: -1L
        val override = metaOverrides[songId]
        return Song(
            id = songId,
            title = titleOverrides[songId]
                ?: meta.extras?.getString("originalTitle")?.takeIf { !it.isUnknownMediaText() }
                ?: meta.title?.toString()?.takeIf { !it.isUnknownMediaText() }
                ?: "",
            artist = override?.artist?.ifBlank { null } ?: meta.artist.asDisplayArtist(),
            album = (override?.album?.ifBlank { null }
                ?: meta.extras?.getString("internalAlbum")?.takeIf { !it.isUnknownMediaText() }).orEmpty(),
            durationMs = 0L,
            uri = item.localConfiguration?.uri ?: android.net.Uri.parse(item.mediaId),
            dateAdded = 0L,
        )
    }

    /** 时间轴变化（setMediaItems / addMediaItem / clear）后刷新队列快照 */
    fun syncQueue() {
        if (remoteQueue.isNotEmpty()) {
            _state.value = _state.value.copy(
                queue = remoteQueueSongs(),
                currentIndex = remoteQueueIndex,
            )
            return
        }
        val c = connection.controller ?: return
        _state.value = _state.value.copy(
            queue = readQueue(c),
            currentIndex = c.currentMediaItemIndex,
        )
    }

    /** 拖拽排序：把第 [from] 首移动到第 [to] 首（Media3 会保持当前播放项不变） */
    fun moveQueueItem(from: Int, to: Int) {
        if (remoteQueue.isNotEmpty()) {
            if (from == to || from !in remoteQueue.indices || to !in remoteQueue.indices) return
            val moved = remoteQueue.removeAt(from)
            remoteQueue.add(to, moved)
            remoteQueueIndex = when {
                remoteQueueIndex == from -> to
                from < remoteQueueIndex && to >= remoteQueueIndex -> remoteQueueIndex - 1
                from > remoteQueueIndex && to <= remoteQueueIndex -> remoteQueueIndex + 1
                else -> remoteQueueIndex
            }
            syncQueue()
            return
        }
        val c = connection.controller ?: return
        if (from == to) return
        val count = c.mediaItemCount
        if (from !in 0 until count || to !in 0 until count) return
        c.moveMediaItem(from, to)
        syncQueue()
    }

    /** 队列页点第 [index] 首直接跳播 */
    fun playQueueIndex(index: Int) {
        if (remoteQueue.isNotEmpty()) {
            if (index !in remoteQueue.indices) return
            remoteQueueIndex = index
            remoteErrorStreak = 0
            resolveAndPlayRemoteAt(index)
            return
        }
        val c = connection.controller ?: return
        if (index !in 0 until c.mediaItemCount) return
        c.seekTo(index, 0L)
        c.prepare()
        c.play()
        updateCurrentSong(c)
    }

    /** 从队列里移除一首 */
    fun removeQueueItem(index: Int) {
        if (remoteQueue.isNotEmpty()) {
            if (index !in remoteQueue.indices) return
            remoteQueue.removeAt(index)
            if (remoteQueue.isEmpty()) {
                clearQueue()
                return
            }
            when {
                index < remoteQueueIndex -> remoteQueueIndex--
                index == remoteQueueIndex -> {
                    remoteQueueIndex = remoteQueueIndex.coerceAtMost(remoteQueue.lastIndex)
                    resolveAndPlayRemoteAt(remoteQueueIndex)
                }
            }
            syncQueue()
            return
        }
        val c = connection.controller ?: return
        if (index !in 0 until c.mediaItemCount) return
        c.removeMediaItem(index)
        syncQueue()
    }

    /** 清空队列并停止播放 */
    fun clearQueue() {
        clearRemoteQueueState()
        val c = connection.controller ?: return
        c.stop()
        c.clearMediaItems()
        _state.value = _state.value.copy(
            currentSong = null,
            isPlaying = false,
            positionMs = 0L,
            durationMs = 0L,
            queue = emptyList(),
            currentIndex = -1,
        )
    }

    /**
     * 切歌后自动补全：缺封面则匹配第一张，并后台预取歌词。
     * 改名导致的重命名走同一 id，不会重复触发。
     */
    private fun enrichCurrentSong() {
        val song = _state.value.currentSong ?: return
        if (song.id < 0 || song.id == enrichedSongId) return
        enrichedSongId = song.id
        viewModelScope.launch {
            if (autoMatch.onSongChanged(song)) notifyCoverChanged(song.id)
        }
    }

    private fun updateDuration() {
        val c = connection.controller ?: return
        if (c.duration >= 0) {
            _state.value = _state.value.copy(durationMs = c.duration)
        }
    }

    /**
     * 播放进度轮询。
     *
     * 早先是 500ms：歌词高亮最晚要等半秒才追上，观感上"歌词比声音慢半拍"。
     * 现在改成 200ms —— 误差压到 0.1 秒以内，人耳基本听不出；
     * 列表页/mimiPlayer 只订阅"当前歌 + 是否在播"，不会因为这个频率而整列表重组。
     */
    private fun syncProgressLoop() {
        progressJob?.cancel()
        val controller = connection.controller ?: return
        if (!controller.isPlaying) {
            _state.value = _state.value.copy(positionMs = controller.currentPosition.coerceAtLeast(0L))
            return
        }
        progressJob = viewModelScope.launch(Dispatchers.Main) {
            while (isActive) {
                val c = connection.controller ?: break
                _state.value = _state.value.copy(
                    positionMs = c.currentPosition.coerceAtLeast(0L),
                    durationMs = c.duration.coerceAtLeast(0L),
                )
                delay(PROGRESS_POLL_MS)
            }
        }
    }

    override fun onCleared() {
        connection.release()
    }

    private companion object {
        const val TAG = "PlaybackViewModel"

        /** 进度轮询周期：越小歌词高亮越跟手，200ms ≈ 肉眼无感 */
        const val PROGRESS_POLL_MS = 200L

        /** 在线队列连续解析/播放失败最大跳过次数，避免无止境循环 */
        const val MAX_REMOTE_SKIP_STREAK = 3

        /** 稳定 id（跨进程不变），同时登记候选信息供封面/歌词使用 */
        fun remoteSongIdOf(candidate: SongCandidate): Long =
            com.aimusic.player.data.remote.RemoteTracks.register(candidate)
    }
}

fun Song.toMediaItem(): MediaItem =
    MediaItem.Builder()
        .setMediaId(uri.toString())
        .setUri(uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(mediaTitle())
                // 车机第二行（作者）就是读 ARTIST：空值会被车机拿去回落显示专辑/歌名，
                // 所以这里必须给非空值，宁可显示「未知艺术家」也不要留 null。
                .setArtist(artistDisplay())
                // 车机（蓝牙 AVRCP）对 album 字段的读取很不一致：本机实测把它当作
                // "曲目名"的备用来源，album 为空时直接显示 unavailable。
                // 所以这里把歌名同时写进 album/description —— 车机无论读哪个字段都
                // 拿到歌曲名；手机端界面不展示专辑（见 SongRow / OnlineSearchScreen），
                // 真实专辑只放在私有 extras 的 internalAlbum 里给应用内部用。
                .setAlbumTitle(mediaTitle())
                // 传统 MediaSessionCompat 应用（网易云/QQ音乐）都会额外填 DISPLAY_* 三件套，
                // 通知栏/系统媒体 UI 优先读它们。Media3 不会自动补。
                .setDisplayTitle(mediaTitle())
                .setSubtitle(artistDisplay())
                .setDescription(mediaTitle())
                // 队列里带上真实时长：蓝牙 AVRCP 的 PlayingTime 取这里，
                // 不给的话车机上进度条/总时长全是 0
                .setDurationMs(durationMs.takeIf { it > 0L })
                .setExtras(
                    android.os.Bundle().apply {
                        putLong("songId", id)
                        putString("internalAlbum", album)
                        putString("originalTitle", title) // 车载歌词恢复歌曲名用
                    },
                )
                .build(),
        )
        .build()

/**
 * 媒体元数据里的「歌名」：不能为空。
 *
 * 部分车机在 TITLE 属性为空时会"顶"别的字段上来显示，甚至直接显示 unavailable，
 * 而 Media3 对空串是原样写进元数据的（不会自动改成 null）。
 * 所以这里兜一层：脏标题/空标题 → 「未知歌曲」，保证车机任何字段都读得到东西。
 */
private fun Song.mediaTitle(): String =
    title.takeIf { it.isNotBlank() && !it.isUnknownMediaText() }
        ?: "未知歌曲"

/**
 * 媒体元数据里的「歌手」：同样不能为空。
 *
 * AVRCP 的 Artist（0x02）为空时，车机会回落去显示 Album —— 那正是以前
 * 「作者那一栏被顶成别的内容」的成因之一。给一个明确的占位比留空更可控。
 */
private fun Song.artistDisplay(): String =
    artist.asDisplayArtist().ifBlank { "未知艺术家" }
