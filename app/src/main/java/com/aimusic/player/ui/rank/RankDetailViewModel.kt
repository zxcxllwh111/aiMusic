package com.aimusic.player.ui.rank

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aimusic.player.data.remote.SongCandidate
import com.aimusic.player.data.remote.rank.QqToplist
import com.aimusic.player.data.remote.rank.RankDetail
import com.aimusic.player.data.repository.DownloadRepository
import com.aimusic.player.data.repository.DownloadTask
import com.aimusic.player.playback.PlaybackViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class RankDetailUiState(
    val topId: Int = 0,
    val header: RankDetail? = null,
    val songs: List<SongCandidate> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val hasMore: Boolean = true,
    val previewingKey: String? = null,
    val previewMessage: String? = null,
) {
    val total: Int get() = header?.total ?: songs.size

    /** 还剩几首没加载（给「加载更多」按钮显示，比干巴巴一个按钮好懂） */
    val remaining: Int get() = (total - songs.size).coerceAtLeast(0)
}

/**
 * 榜单详情：分页拉 QQ 榜单的歌曲，试听/下载复用爱音乐原有的解析与下载链路。
 *
 * 这里刻意不缓存整张榜单：榜单每天变，缓存反而容易让人听到昨天的排名。
 * 只在同一个页面生命周期内累积已加载的页。
 */
class RankDetailViewModel(app: Application) : AndroidViewModel(app) {

    private val downloads = DownloadRepository.get(app)

    private val _state = MutableStateFlow(RankDetailUiState())
    val state: StateFlow<RankDetailUiState> = _state.asStateFlow()

    val tasks: StateFlow<Map<String, DownloadTask>> = downloads.tasks

    private var generation = 0

    /** 打开某个榜单（同一榜单重复进入不再重复拉第一页） */
    fun open(topId: Int) {
        if (topId <= 0) return
        val current = _state.value
        if (current.topId == topId && (current.songs.isNotEmpty() || current.loading)) return
        generation++
        _state.value = RankDetailUiState(topId = topId, loading = true)
        loadPage(offset = 0, replace = true, request = generation)
    }

    fun retry() {
        val topId = _state.value.topId
        if (topId <= 0) return
        generation++
        _state.value = RankDetailUiState(topId = topId, loading = true)
        loadPage(offset = 0, replace = true, request = generation)
    }

    fun loadMore() {
        val current = _state.value
        if (current.loading || current.loadingMore || !current.hasMore) return
        if (current.topId <= 0) return
        _state.value = current.copy(loadingMore = true)
        loadPage(offset = current.songs.size, replace = false, request = generation)
    }

    private fun loadPage(offset: Int, replace: Boolean, request: Int) {
        viewModelScope.launch {
            val topId = _state.value.topId
            val result = runCatching { QqToplist.detail(topId = topId, offset = offset, num = PAGE_SIZE) }
            if (request != generation) return@launch
            val detail = result.getOrNull()
            if (detail == null) {
                _state.value = _state.value.copy(
                    loading = false,
                    loadingMore = false,
                    error = result.exceptionOrNull()?.message ?: "榜单加载失败",
                )
                return@launch
            }
            val incoming = detail.songs
            val accumulated = if (replace) incoming else _state.value.songs + incoming
            _state.value = _state.value.copy(
                header = if (replace) detail else _state.value.header ?: detail,
                songs = accumulated,
                loading = false,
                loadingMore = false,
                error = null,
                // 拿不到完整信息时以「这一页没返回东西」作为兜底判据，避免无限点加载更多
                hasMore = incoming.isNotEmpty() && accumulated.size < (detail.total.takeIf { it > 0 } ?: Int.MAX_VALUE),
            )
        }
    }

    fun download(candidate: SongCandidate) = downloads.enqueue(candidate)

    fun cancelDownload(candidate: SongCandidate) = downloads.cancel(downloads.keyOf(candidate))

    fun dismissDownload(candidate: SongCandidate) = downloads.dismiss(downloads.keyOf(candidate))

    fun downloadKeyOf(candidate: SongCandidate): String = downloads.keyOf(candidate)

    fun taskOf(candidate: SongCandidate): DownloadTask? = tasks.value[downloads.keyOf(candidate)]

    /**
     * 试听：先解析直链再交给播放器。
     *
     * 榜单里的歌都是 QQ 的 songmid，走的是和在线搜索完全相同的解析链路，
     * 所以这里只需要把「解析中/解析失败」的界面状态管住就行。
     */
    fun preview(candidate: SongCandidate, playback: PlaybackViewModel) {
        val key = downloadKeyOf(candidate)
        if (_state.value.previewingKey == key) return
        _state.value = _state.value.copy(previewingKey = key, previewMessage = null)
        viewModelScope.launch {
            val result = runCatching { downloads.resolvePreviewUrl(candidate) }
            if (_state.value.previewingKey != key) return@launch
            val url = result.getOrNull()
            if (url.isNullOrBlank()) {
                _state.value = _state.value.copy(
                    previewingKey = null,
                    previewMessage = result.exceptionOrNull()?.message ?: "无法试听",
                )
                return@launch
            }
            playback.playRemote(
                url = url,
                candidate = candidate,
                previewId = previewIdOf(candidate),
            )
            _state.value = _state.value.copy(previewingKey = null, previewMessage = null)
        }
    }

    /** 榜单试听用的临时曲目 id：从半个 Long 最小值起，避开本地歌曲 id 与在线搜索的临时 id */
    private fun previewIdOf(candidate: SongCandidate): Long =
        com.aimusic.player.data.remote.RemoteTracks.register(candidate)

    fun clearPreviewMessage() {
        _state.value = _state.value.copy(previewMessage = null)
    }

    private companion object {
        const val PAGE_SIZE = 30

    }
}
