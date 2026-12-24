package com.aimusic.player.ui.lyric

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.lyric.LyricLine
import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.remote.SongCandidate
import com.aimusic.player.data.repository.LyricRepository
import com.aimusic.player.data.repository.SettingsRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class LyricUiState(
    val lines: List<LyricLine> = emptyList(),
    val candidates: List<SongCandidate> = emptyList(),
    val currentIndex: Int = -1,
    val isLoading: Boolean = false,
    val fromCache: Boolean = false,
    val showPicker: Boolean = false,
    val translationEnabled: Boolean = true,
    val source: MusicSource = MusicSource.NETEASE,
    /** 接口失败的原因（非空表示"是搜不到/连不上"，而不是"这首歌确实没歌词"） */
    val error: String? = null,
    /**
     * 手动标记的行（点击歌词行产生，-1 表示没有）。
     *
     * 点击只做标记、不跳转：用户需要先看清自己定位到了哪一行，
     * 再决定要不要点行尾的播放按钮从这行开始播。
     */
    val markedIndex: Int = -1,
)

/**
 * 歌词 ViewModel：加载歌词、根据播放位置计算当前行
 */
class LyricViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = LyricRepository.get(app)
    private val settings = SettingsRepository.get(app)

    private val _state = MutableStateFlow(LyricUiState())
    val state: StateFlow<LyricUiState> = _state.asStateFlow()

    private var currentSongId: Long = -1L
    private var loadJob: Job? = null
    private var candidateJob: Job? = null

    init {
        viewModelScope.launch {
            settings.translationEnabled.collect { enabled ->
                _state.value = _state.value.copy(translationEnabled = enabled)
            }
        }
        // 音源：候选层手动选过一次就记住它，否则跟随设置里的默认音源
        viewModelScope.launch {
            combine(settings.musicSource, settings.candidateSource) { default, remembered ->
                MusicSource.matchSource(remembered.ifBlank { default })
            }.collect { resolved ->
                _state.value = _state.value.copy(source = resolved)
            }
        }
    }

    fun load(song: Song) {
        if (song.id == currentSongId && _state.value.lines.isNotEmpty()) return
        currentSongId = song.id
        _state.value = _state.value.copy(
            lines = emptyList(),
            candidates = emptyList(),
            currentIndex = -1,
            fromCache = false,
            showPicker = false,
            isLoading = true,
            markedIndex = -1,
            error = null,
        )
        val source = _state.value.source
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val result = repository.getLyric(song, source)
            // 快速切歌时旧请求可能后返回：结果不属于当前歌就丢弃
            if (currentSongId != song.id) return@launch
            _state.value = _state.value.copy(
                lines = result.lines,
                candidates = result.candidates,
                isLoading = false,
                fromCache = result.fromCache,
                error = result.error,
            )
        }
    }

    /**
     * 手动打开候选列表；可指定音源（默认用当前选中的来源）
     */
    fun searchCandidates(song: Song, source: MusicSource? = null) {
        val target = source ?: _state.value.source
        _state.value = _state.value.copy(
            isLoading = true,
            showPicker = true,
            source = target,
            candidates = emptyList(),
            error = null,
        )
        // 手动切过的音源记下来：下次进候选层默认就用它（不再每次都从默认音源重搜）
        if (source != null) {
            viewModelScope.launch { settings.setCandidateSource(source.name) }
        }
        candidateJob?.cancel()
        candidateJob = viewModelScope.launch {
            val result = repository.searchCandidates(song, target)
            if (currentSongId != song.id) return@launch
            val candidates = result.getOrDefault(emptyList())
            _state.value = _state.value.copy(
                candidates = candidates,
                isLoading = false,
                showPicker = true,
                error = if (candidates.isEmpty()) result.exceptionOrNull()?.message else null,
            )
        }
    }

    fun dismissPicker() {
        _state.value = _state.value.copy(showPicker = false, candidates = emptyList())
    }

    fun chooseCandidate(candidate: SongCandidate) {
        val songId = currentSongId
        _state.value = _state.value.copy(isLoading = true, showPicker = false, error = null)
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val result = repository.getLyricByCandidate(songId, candidate)
            // 候选歌词要落库缓存到「点选时那首歌」的 id 下，期间切歌则丢弃
            if (currentSongId != songId) return@launch
            _state.value = _state.value.copy(
                lines = result.lines,
                candidates = emptyList(),
                isLoading = false,
                fromCache = result.fromCache,
                currentIndex = -1,
                markedIndex = -1,
            )
        }
    }

    /**
     * 标记某行歌词（再次点击同一行取消标记）。
     *
     * 只标记、不跳转：跳转必须由行尾的播放按钮触发，
     * 避免用户滑到自己想看的那句时一点就被强行换成当前播放行。
     */
    fun markLine(index: Int) {
        if (index !in _state.value.lines.indices) return
        val marked = _state.value.markedIndex
        _state.value = _state.value.copy(markedIndex = if (marked == index) -1 else index)
    }

    /** 取消标记（播放位置已追到该行、切换歌词等场景） */
    fun clearMark() {
        if (_state.value.markedIndex != -1) {
            _state.value = _state.value.copy(markedIndex = -1)
        }
    }

    /** 由播放进度驱动，更新当前高亮行 */
    fun updatePosition(positionMs: Long) {
        val lines = _state.value.lines
        if (lines.isEmpty()) return
        val index = com.aimusic.player.data.lyric.LrcParser.findCurrentIndex(lines, positionMs)
        if (index != _state.value.currentIndex) {
            _state.value = _state.value.copy(currentIndex = index)
        }
    }

    fun lineAt(index: Int): LyricLine? = _state.value.lines.getOrNull(index)
}
