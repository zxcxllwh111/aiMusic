package com.aimusic.player.ui.plaza

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aimusic.player.data.remote.SongCandidate
import com.aimusic.player.data.remote.plaza.PlaylistSquare
import com.aimusic.player.data.repository.DownloadRepository
import com.aimusic.player.data.repository.DownloadTask
import com.aimusic.player.playback.PlaybackViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class PlaylistSquareUiState(
    val loadingCategories: Boolean = true,
    val categoryError: String? = null,
    val groups: List<PlaylistSquare.CategoryGroup> = emptyList(),
    val groupIndex: Int = 0,
    val selectedCategoryId: Int = 0,
    val sortId: Int = 0,
    val playlists: List<PlaylistSquare.Playlist> = emptyList(),
    val total: Int = 0,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    /** 首屏/切分类失败：列表是空的，整页给错误态 */
    val error: String? = null,
    /** 翻页失败：已加载的歌单还在，只在底部提示重试 */
    val footerError: String? = null,
    // —— 就地展开（不跳页）——
    val expandedId: String? = null,
    val songs: List<SongCandidate> = emptyList(),
    val songsLoading: Boolean = false,
    val songsError: String? = null,
    val songsTotal: Int = 0,
    val previewingKey: String? = null,
    val previewMessage: String? = null,
) {
    val group: PlaylistSquare.CategoryGroup? get() = groups.getOrNull(groupIndex)

    val categories: List<PlaylistSquare.Category> get() = group?.categories.orEmpty()

    /** 当前选中分类（先在本分组里找，找不到再全局找 —— 分组切换瞬间会出现这种中间态） */
    val selectedCategory: PlaylistSquare.Category?
        get() = categories.firstOrNull { it.id == selectedCategoryId }
            ?: groups.asSequence().flatMap { it.categories }.firstOrNull { it.id == selectedCategoryId }

    val sorts: List<PlaylistSquare.Sort> get() = selectedCategory?.sorts.orEmpty()

    val canLoadMore: Boolean get() = playlists.isNotEmpty() && playlists.size < total

    val isEmpty: Boolean get() = !loading && error == null && playlists.isEmpty()

    val canLoadMoreSongs: Boolean
        get() = songs.isNotEmpty() && (songsTotal <= 0 || songs.size < songsTotal)
}

/**
 * 歌单广场：分类 -> 歌单列表（分页）+ 点歌单就地展开歌曲。
 *
 * 展开而不是跳页：列表是 `LazyColumn`，展开的那张歌单下面直接插入歌曲行（同一个
 * LazyColumn 的后续 item），所以几百首的歌单也只 compose 可见的那几行。
 * 同一时刻只展开一张，切分类/排序/分组时自动收起。
 */
class PlaylistSquareViewModel(app: Application) : AndroidViewModel(app) {

    private val downloads = DownloadRepository.get(app)

    private val _state = MutableStateFlow(PlaylistSquareUiState())
    val state: StateFlow<PlaylistSquareUiState> = _state.asStateFlow()

    val tasks: StateFlow<Map<String, DownloadTask>> = downloads.tasks

    private var generation = 0
    private var songsGeneration = 0
    private var listJob: Job? = null
    private var songsJob: Job? = null

    /** 展开过的歌单全量歌曲（只在内存里，收起即丢；QQ 的详情接口一次给全，不需要再请求） */
    private var allSongs: List<SongCandidate> = emptyList()

    /** 进页面调一次；已经有数据就不重复拉（返回上一页再进来不会白刷一次） */
    fun start() {
        val current = _state.value
        if (current.groups.isNotEmpty()) {
            if (current.playlists.isEmpty() && !current.loading) loadFirstPage()
            return
        }
        if (!current.loadingCategories) return
        viewModelScope.launch {
            val result = runCatching { PlaylistSquare.categories() }
            val groups = result.getOrNull().orEmpty()
            if (groups.isEmpty()) {
                _state.value = _state.value.copy(
                    loadingCategories = false,
                    categoryError = result.exceptionOrNull()?.message ?: "分类加载失败",
                )
                return@launch
            }
            val firstCategory = groups.first().categories.first()
            _state.value = _state.value.copy(
                loadingCategories = false,
                categoryError = null,
                groups = groups,
                groupIndex = 0,
                selectedCategoryId = firstCategory.id,
                sortId = firstCategory.sorts.firstOrNull()?.id ?: 0,
            )
            loadFirstPage()
        }
    }

    fun selectGroup(index: Int) {
        val group = _state.value.groups.getOrNull(index) ?: return
        val category = group.categories.firstOrNull() ?: return
        if (_state.value.groupIndex == index && _state.value.selectedCategoryId == category.id) return
        collapse(clearList = true)
        _state.value = _state.value.copy(
            groupIndex = index,
            selectedCategoryId = category.id,
            sortId = category.sorts.firstOrNull()?.id ?: 0,
            playlists = emptyList(),
            total = 0,
            error = null,
        )
        loadFirstPage()
    }

    fun selectCategory(categoryId: Int) {
        if (_state.value.selectedCategoryId == categoryId) return
        val category = _state.value.groups.asSequence()
            .flatMap { it.categories }
            .firstOrNull { it.id == categoryId } ?: return
        collapse(clearList = true)
        _state.value = _state.value.copy(
            selectedCategoryId = category.id,
            sortId = category.sorts.firstOrNull()?.id ?: 0,
            playlists = emptyList(),
            total = 0,
            error = null,
        )
        loadFirstPage()
    }

    fun selectSort(sortId: Int) {
        if (_state.value.sortId == sortId) return
        collapse(clearList = true)
        _state.value = _state.value.copy(sortId = sortId, playlists = emptyList(), total = 0, error = null)
        loadFirstPage()
    }

    fun retry() {
        if (_state.value.groups.isEmpty()) {
            _state.value = _state.value.copy(loadingCategories = true, categoryError = null)
            start()
        } else {
            loadFirstPage()
        }
    }

    fun loadMore() {
        val current = _state.value
        if (current.loading || current.loadingMore || !current.canLoadMore) return
        val request = generation
        listJob = viewModelScope.launch {
            _state.value = _state.value.copy(loadingMore = true, error = null, footerError = null)
            val result = runCatching {
                PlaylistSquare.playlists(
                    categoryId = current.selectedCategoryId,
                    sortId = current.sortId,
                    offset = current.playlists.size,
                    limit = PAGE_SIZE,
                )
            }
            if (request != generation) return@launch
            val page = result.getOrNull()
            if (page == null) {
                _state.value = _state.value.copy(
                    loadingMore = false,
                    footerError = result.exceptionOrNull()?.message ?: "加载更多失败",
                )
                return@launch
            }
            // 不同页偶尔会重复返回同一张歌单（榜单排序抖动），按 dissId 去重，避免列表 key 冲突闪退
            val merged = (_state.value.playlists + page.lists).distinctBy { it.dissId }
            _state.value = _state.value.copy(
                playlists = merged,
                total = if (page.total > 0) page.total else _state.value.total,
                loadingMore = false,
                footerError = null,
            )
        }
    }

    // ———————————————————— 就地展开 ————————————————————

    fun toggleExpand(playlist: PlaylistSquare.Playlist) {
        val current = _state.value
        if (current.expandedId == playlist.dissId) {
            collapse(clearList = false)
            return
        }
        songsJob?.cancel()
        songsGeneration++
        val request = songsGeneration
        _state.value = current.copy(
            expandedId = playlist.dissId,
            songs = emptyList(),
            songsLoading = true,
            songsError = null,
            songsTotal = 0,
            previewMessage = null,
        )
        loadSongs(playlist.dissId, request = request)
    }

    fun collapseExpanded() = collapse(clearList = false)

    /**
     * QQ 的歌单详情接口一次就把整张歌单下发（上千首也是它），所以「加载更多」不是再发请求，
     * 而是把已经拿到的列表多放出几屏 —— 展开瞬间只 compose 前 100 行，滑动到底再要下一批。
     */
    fun loadMoreSongs() {
        val current = _state.value
        if (current.songsLoading || allSongs.size <= current.songs.size) return
        val visible = current.songs.size + SONGS_PAGE_SIZE
        _state.value = current.copy(songs = allSongs.take(visible))
    }

    fun retrySongs() {
        val dissId = _state.value.expandedId ?: return
        songsJob?.cancel()
        songsGeneration++
        val request = songsGeneration
        allSongs = emptyList()
        _state.value = _state.value.copy(songs = emptyList(), songsLoading = true, songsError = null)
        loadSongs(dissId, request = request)
    }

    private fun loadSongs(dissId: String, request: Int) {
        songsJob = viewModelScope.launch {
            val result = runCatching { PlaylistSquare.detail(dissId) }
            if (request != songsGeneration) return@launch
            val detail = result.getOrNull()
            if (detail == null) {
                _state.value = _state.value.copy(
                    songsLoading = false,
                    songsError = result.exceptionOrNull()?.message ?: "歌单内容加载失败",
                )
                return@launch
            }
            allSongs = detail.songs.distinctBy { "${it.source.name}_${it.id}" }
            _state.value = _state.value.copy(
                songs = allSongs.take(SONGS_PAGE_SIZE),
                songsLoading = false,
                songsError = null,
                songsTotal = if (detail.songCount > allSongs.size) detail.songCount else allSongs.size,
            )
        }
    }

    private fun collapse(clearList: Boolean) {
        songsJob?.cancel()
        songsGeneration++
        allSongs = emptyList()
        _state.value = _state.value.copy(
            expandedId = null,
            songs = emptyList(),
            songsLoading = false,
            songsError = null,
            songsTotal = 0,
            previewMessage = null,
        )
        if (clearList) {
            listJob?.cancel()
            generation++
        }
    }

    // ———————————————————— 试听 / 下载 ————————————————————

    fun download(candidate: SongCandidate) = downloads.enqueue(candidate)

    fun cancelDownload(candidate: SongCandidate) = downloads.cancel(downloads.keyOf(candidate))

    fun dismissDownload(candidate: SongCandidate) = downloads.dismiss(downloads.keyOf(candidate))

    fun downloadKeyOf(candidate: SongCandidate): String = downloads.keyOf(candidate)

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

    fun clearPreviewMessage() {
        _state.value = _state.value.copy(previewMessage = null)
    }

    /** 试听用的临时曲目 id：从四分之三 Long 最小值起，避开本地 id、榜单与在线搜索各自的临时段 */
    private fun previewIdOf(candidate: SongCandidate): Long =
        com.aimusic.player.data.remote.RemoteTracks.register(candidate)

    private fun loadFirstPage() {
        listJob?.cancel()
        generation++
        val request = generation
        val current = _state.value
        listJob = viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null, loadingMore = false, footerError = null)
            val result = runCatching {
                PlaylistSquare.playlists(
                    categoryId = current.selectedCategoryId,
                    sortId = current.sortId,
                    offset = 0,
                    limit = PAGE_SIZE,
                )
            }
            if (request != generation) return@launch
            val page = result.getOrNull()
            if (page == null) {
                _state.value = _state.value.copy(
                    loading = false,
                    playlists = emptyList(),
                    error = result.exceptionOrNull()?.message ?: "歌单加载失败",
                )
                return@launch
            }
            _state.value = _state.value.copy(
                loading = false,
                playlists = page.lists.distinctBy { it.dissId },
                total = page.total,
                error = null,
            )
        }
    }

    private companion object {
        const val PAGE_SIZE = 20
        const val SONGS_PAGE_SIZE = 100

    }
}
