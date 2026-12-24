package com.aimusic.player.ui.search

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aimusic.player.data.remote.AlbumCandidate
import com.aimusic.player.data.remote.ArtistCandidate
import com.aimusic.player.data.remote.LyricSearchCandidate
import com.aimusic.player.data.remote.MusicProvider
import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.remote.PlaylistCandidate
import com.aimusic.player.data.remote.SearchExtrasService
import com.aimusic.player.data.remote.SearchSourceFilter
import com.aimusic.player.data.remote.SearchTab
import com.aimusic.player.data.remote.SongCandidate
import com.aimusic.player.data.repository.DownloadRepository
import com.aimusic.player.data.repository.DownloadTask
import com.aimusic.player.data.repository.SearchHistoryRepository
import com.aimusic.player.playback.PlaybackViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class OnlineSearchUiState(
    val query: String = "",
    val sourceFilter: SearchSourceFilter = SearchSourceFilter.ALL,
    val tab: SearchTab = SearchTab.SONG,
    val results: List<SongCandidate> = emptyList(),
    val artists: List<ArtistCandidate> = emptyList(),
    val albums: List<AlbumCandidate> = emptyList(),
    val playlists: List<PlaylistCandidate> = emptyList(),
    val lyrics: List<LyricSearchCandidate> = emptyList(),
    /** 已提交搜索时的关键字：排序和分页都依据它，输入框里的未提交内容不影响已有结果 */
    val submittedQuery: String = "",
    val sort: OnlineSearchSort = OnlineSearchSort.MATCH,
    val history: List<String> = emptyList(),
    val hotKeywords: List<String> = SearchExtrasService.FALLBACK_HOT_KEYWORDS,
    val suggestions: List<String> = emptyList(),
    val showSuggestions: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val searched: Boolean = false,
    val hasMore: Boolean = false,
    val nextPage: Int = 1,
    val message: String? = null,
    val previewingKey: String? = null,
    val previewMessage: String? = null,
    val selectionMode: Boolean = false,
    val selectedKeys: Set<String> = emptySet(),
) {
    /**
     * 单曲列表展示顺序：只排序已加载结果，不改动 [results]。
     * lazy 避免每次重组重排（排序结果不参与 equals）。
     */
    val visibleResults: List<SongCandidate> by lazy {
        sortOnlineResults(results, submittedQuery, sort)
    }

    /** 当前分类下已加载条数 */
    val currentTabCount: Int
        get() = when (tab) {
            SearchTab.SONG -> results.size
            SearchTab.ARTIST -> artists.size
            SearchTab.ALBUM -> albums.size
            SearchTab.PLAYLIST -> playlists.size
            SearchTab.LYRIC -> lyrics.size
        }
}

class OnlineSearchViewModel(app: Application) : AndroidViewModel(app) {

    private val downloads = DownloadRepository.get(app)
    private val historyRepo = SearchHistoryRepository.get(app)
    private val extras = SearchExtrasService.get()

    val tasks: StateFlow<Map<String, DownloadTask>> = downloads.tasks

    private val _state = MutableStateFlow(OnlineSearchUiState())
    val state: StateFlow<OnlineSearchUiState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var loadMoreJob: Job? = null
    private var suggestJob: Job? = null

    private data class CachedTabResult(
        val songs: List<SongCandidate> = emptyList(),
        val artists: List<ArtistCandidate> = emptyList(),
        val albums: List<AlbumCandidate> = emptyList(),
        val playlists: List<PlaylistCandidate> = emptyList(),
        val lyrics: List<LyricSearchCandidate> = emptyList(),
        val nextPage: Int = 1,
        val hasMore: Boolean = false,
        val expiresAtMs: Long = 0L,
    )

    private val resultCache = LinkedHashMap<String, CachedTabResult>(32, 0.75f, true)

    init {
        viewModelScope.launch {
            historyRepo.history.collect { list ->
                _state.value = _state.value.copy(history = list)
            }
        }
        viewModelScope.launch {
            val hot = extras.hotKeywords()
            if (hot.isNotEmpty()) {
                _state.value = _state.value.copy(hotKeywords = hot)
            }
        }
    }

    fun onQueryChange(value: String) {
        val trimmed = value.trim()
        suggestJob?.cancel()
        if (trimmed.isEmpty()) {
            searchJob?.cancel()
            loadMoreJob?.cancel()
            _state.value = _state.value.copy(
                query = value,
                suggestions = emptyList(),
                showSuggestions = false,
                searched = false,
                loading = false,
                loadingMore = false,
                message = null,
                selectionMode = false,
                selectedKeys = emptySet(),
            )
            return
        }
        _state.value = _state.value.copy(query = value, showSuggestions = true)
        val filter = _state.value.sourceFilter
        suggestJob = viewModelScope.launch {
            delay(SUGGEST_DEBOUNCE_MS)
            val list = extras.suggest(trimmed, filter)
            if (_state.value.query.trim() == trimmed && _state.value.showSuggestions) {
                _state.value = _state.value.copy(suggestions = list)
            }
        }
    }

    fun dismissSuggestions() {
        suggestJob?.cancel()
        if (_state.value.showSuggestions) {
            _state.value = _state.value.copy(showSuggestions = false)
        }
    }

    fun submitKeyword(keyword: String) {
        val cleaned = keyword.trim()
        if (cleaned.isEmpty()) return
        suggestJob?.cancel()
        _state.value = _state.value.copy(
            query = cleaned,
            showSuggestions = false,
            suggestions = emptyList(),
        )
        search()
    }

    fun setSourceFilter(filter: SearchSourceFilter) {
        if (_state.value.sourceFilter == filter) return
        _state.value = _state.value.copy(
            sourceFilter = filter,
            selectionMode = false,
            selectedKeys = emptySet(),
            message = null,
        )
        val activeQuery = _state.value.submittedQuery.ifBlank { _state.value.query.trim() }
        if (_state.value.searched && activeQuery.isNotBlank()) {
            executeSearch(activeQuery, filter, _state.value.tab, recordHistory = false)
        } else if (_state.value.showSuggestions && _state.value.query.isNotBlank()) {
            onQueryChange(_state.value.query)
        }
    }

    fun setTab(tab: SearchTab) {
        if (_state.value.tab == tab) return
        _state.value = _state.value.copy(
            tab = tab,
            selectionMode = false,
            selectedKeys = emptySet(),
            message = null,
        )
        val activeQuery = _state.value.submittedQuery.ifBlank { _state.value.query.trim() }
        if (_state.value.searched && activeQuery.isNotBlank()) {
            executeSearch(activeQuery, _state.value.sourceFilter, tab, recordHistory = false)
        }
    }

    fun setSort(sort: OnlineSearchSort) {
        if (_state.value.sort == sort) return
        _state.value = _state.value.copy(sort = sort)
    }

    fun removeHistory(keyword: String) {
        viewModelScope.launch { historyRepo.remove(keyword) }
    }

    fun clearHistory() {
        viewModelScope.launch { historyRepo.clear() }
    }

    fun search() {
        val keyword = _state.value.query.trim()
        if (keyword.isEmpty()) return
        suggestJob?.cancel()
        _state.value = _state.value.copy(showSuggestions = false)
        executeSearch(
            keyword = keyword,
            filter = _state.value.sourceFilter,
            tab = _state.value.tab,
            recordHistory = true,
        )
    }

    private fun executeSearch(
        keyword: String,
        filter: SearchSourceFilter,
        tab: SearchTab,
        recordHistory: Boolean,
    ) {
        searchJob?.cancel()
        loadMoreJob?.cancel()
        if (recordHistory) {
            viewModelScope.launch { historyRepo.add(keyword) }
        }

        val cacheKey = cacheKeyOf(tab, filter, keyword)
        val now = System.currentTimeMillis()
        val cached = synchronized(resultCache) {
            resultCache[cacheKey]?.takeIf { it.expiresAtMs > now }
        }
        if (cached != null) {
            _state.value = _state.value.copy(
                submittedQuery = keyword,
                results = cached.songs,
                artists = cached.artists,
                albums = cached.albums,
                playlists = cached.playlists,
                lyrics = cached.lyrics,
                loading = false,
                loadingMore = false,
                searched = true,
                hasMore = cached.hasMore,
                nextPage = cached.nextPage,
                message = null,
                selectionMode = false,
                selectedKeys = emptySet(),
            )
            return
        }

        _state.value = _state.value.copy(
            submittedQuery = keyword,
            loading = true,
            loadingMore = false,
            searched = true,
            hasMore = false,
            nextPage = 1,
            message = null,
            results = if (tab == SearchTab.SONG) emptyList() else _state.value.results,
            artists = if (tab == SearchTab.ARTIST) emptyList() else _state.value.artists,
            albums = if (tab == SearchTab.ALBUM) emptyList() else _state.value.albums,
            playlists = if (tab == SearchTab.PLAYLIST) emptyList() else _state.value.playlists,
            lyrics = if (tab == SearchTab.LYRIC) emptyList() else _state.value.lyrics,
            selectionMode = false,
            selectedKeys = emptySet(),
        )

        searchJob = viewModelScope.launch {
            val outcome = runCatching { fetchPage(tab, filter, keyword, page = 0) }
            // 若用户已切换了关键词/分类/音源，忽略过期结果
            val cur = _state.value
            if (cur.submittedQuery != keyword || cur.sourceFilter != filter || cur.tab != tab) {
                return@launch
            }
            outcome.onSuccess { fetched ->
                val entry = CachedTabResult(
                    songs = fetched.songs,
                    artists = fetched.artists,
                    albums = fetched.albums,
                    playlists = fetched.playlists,
                    lyrics = fetched.lyrics,
                    nextPage = 1,
                    hasMore = fetched.hasMore,
                    expiresAtMs = System.currentTimeMillis() + RESULT_CACHE_TTL_MS,
                )
                putCache(cacheKey, entry)
                _state.value = _state.value.copy(
                    results = fetched.songs,
                    artists = fetched.artists,
                    albums = fetched.albums,
                    playlists = fetched.playlists,
                    lyrics = fetched.lyrics,
                    loading = false,
                    hasMore = fetched.hasMore,
                    nextPage = 1,
                    message = if (fetched.isEmpty) "没有找到匹配内容，换个关键词或音源试试" else null,
                )
            }.onFailure { e ->
                _state.value = _state.value.copy(
                    loading = false,
                    hasMore = false,
                    message = "搜索失败：${e.message ?: "请检查网络"}",
                )
            }
        }
    }

    fun loadMore() {
        val cur = _state.value
        val keyword = cur.submittedQuery
        if (keyword.isEmpty() || cur.loading || cur.loadingMore || !cur.hasMore) return
        val filter = cur.sourceFilter
        val tab = cur.tab
        val page = cur.nextPage

        _state.value = cur.copy(loadingMore = true)
        loadMoreJob?.cancel()
        loadMoreJob = viewModelScope.launch {
            val outcome = runCatching { fetchPage(tab, filter, keyword, page = page) }
            val latest = _state.value
            if (latest.submittedQuery != keyword || latest.sourceFilter != filter || latest.tab != tab) {
                return@launch
            }
            outcome.onSuccess { fetched ->
                val mergedSongs = if (tab == SearchTab.SONG) {
                    val existing = latest.results.map { keyOf(it) }.toHashSet()
                    latest.results + fetched.songs.filter { existing.add(keyOf(it)) }
                } else latest.results

                val mergedArtists = if (tab == SearchTab.ARTIST) {
                    val existing = latest.artists.map { it.uniqueKey }.toHashSet()
                    latest.artists + fetched.artists.filter { existing.add(it.uniqueKey) }
                } else latest.artists

                val mergedAlbums = if (tab == SearchTab.ALBUM) {
                    val existing = latest.albums.map { it.uniqueKey }.toHashSet()
                    latest.albums + fetched.albums.filter { existing.add(it.uniqueKey) }
                } else latest.albums

                val mergedPlaylists = if (tab == SearchTab.PLAYLIST) {
                    val existing = latest.playlists.map { it.uniqueKey }.toHashSet()
                    latest.playlists + fetched.playlists.filter { existing.add(it.uniqueKey) }
                } else latest.playlists

                val mergedLyrics = if (tab == SearchTab.LYRIC) {
                    val existing = latest.lyrics.map { it.uniqueKey }.toHashSet()
                    latest.lyrics + fetched.lyrics.filter { existing.add(it.uniqueKey) }
                } else latest.lyrics

                val addedAny = when (tab) {
                    SearchTab.SONG -> mergedSongs.size > latest.results.size
                    SearchTab.ARTIST -> mergedArtists.size > latest.artists.size
                    SearchTab.ALBUM -> mergedAlbums.size > latest.albums.size
                    SearchTab.PLAYLIST -> mergedPlaylists.size > latest.playlists.size
                    SearchTab.LYRIC -> mergedLyrics.size > latest.lyrics.size
                }
                val stillHasMore = addedAny && fetched.hasMore

                putCache(
                    cacheKeyOf(tab, filter, keyword),
                    CachedTabResult(
                        songs = mergedSongs,
                        artists = mergedArtists,
                        albums = mergedAlbums,
                        playlists = mergedPlaylists,
                        lyrics = mergedLyrics,
                        nextPage = page + 1,
                        hasMore = stillHasMore,
                        expiresAtMs = System.currentTimeMillis() + RESULT_CACHE_TTL_MS,
                    ),
                )
                _state.value = latest.copy(
                    results = mergedSongs,
                    artists = mergedArtists,
                    albums = mergedAlbums,
                    playlists = mergedPlaylists,
                    lyrics = mergedLyrics,
                    loadingMore = false,
                    hasMore = stillHasMore,
                    nextPage = page + 1,
                )
            }.onFailure {
                _state.value = latest.copy(loadingMore = false)
            }
        }
    }

    private data class PageFetch(
        val songs: List<SongCandidate> = emptyList(),
        val artists: List<ArtistCandidate> = emptyList(),
        val albums: List<AlbumCandidate> = emptyList(),
        val playlists: List<PlaylistCandidate> = emptyList(),
        val lyrics: List<LyricSearchCandidate> = emptyList(),
        val hasMore: Boolean = false,
    ) {
        val isEmpty: Boolean
            get() = songs.isEmpty() && artists.isEmpty() && albums.isEmpty() &&
                playlists.isEmpty() && lyrics.isEmpty()
    }

    private suspend fun fetchPage(
        tab: SearchTab,
        filter: SearchSourceFilter,
        keyword: String,
        page: Int,
    ): PageFetch = when (tab) {
        SearchTab.SONG -> {
            val list = if (filter == SearchSourceFilter.ALL) {
                extras.searchSongsAggregated(
                    context = getApplication(),
                    keyword = keyword,
                    page = page,
                    perSourceLimit = AGGREGATE_PER_SOURCE,
                )
            } else {
                val src = filter.musicSource ?: MusicSource.KUWO
                MusicProvider.of(getApplication(), src).search(
                    keyword = keyword,
                    limit = PAGE_SIZE,
                    withCover = true,
                    page = page,
                )
            }
            val threshold = if (filter == SearchSourceFilter.ALL) AGGREGATE_PER_SOURCE else PAGE_SIZE / 2
            PageFetch(songs = list, hasMore = list.size >= threshold)
        }

        SearchTab.ARTIST -> {
            val list = extras.searchArtists(keyword, filter, page, PAGE_SIZE)
            PageFetch(artists = list, hasMore = list.size >= PAGE_SIZE / 2)
        }

        SearchTab.ALBUM -> {
            val list = extras.searchAlbums(keyword, filter, page, PAGE_SIZE)
            PageFetch(albums = list, hasMore = list.size >= PAGE_SIZE / 2)
        }

        SearchTab.PLAYLIST -> {
            val list = extras.searchPlaylists(keyword, filter, page, PAGE_SIZE)
            PageFetch(playlists = list, hasMore = list.size >= PAGE_SIZE / 2)
        }

        SearchTab.LYRIC -> {
            val list = extras.searchLyrics(keyword, filter, page, PAGE_SIZE)
            PageFetch(lyrics = list, hasMore = list.size >= PAGE_SIZE / 2)
        }
    }

    // =========================================================================
    // 播放 & 批量操作
    // =========================================================================

    fun playAll(playback: PlaybackViewModel, startIndex: Int = 0) {
        val list = when (_state.value.tab) {
            SearchTab.SONG -> _state.value.visibleResults
            SearchTab.LYRIC -> _state.value.lyrics.map { it.song }
            else -> emptyList()
        }
        val playable = list.filterNot { isSearchOnly(it) }
        if (playable.isEmpty()) {
            _state.value = _state.value.copy(previewMessage = "当前列表没有可在线播放的歌曲")
            return
        }
        playback.playRemoteQueue(list, startIndex)
    }

    fun preview(candidate: SongCandidate, playback: PlaybackViewModel) {
        if (isSearchOnly(candidate)) {
            _state.value = _state.value.copy(previewMessage = SEARCH_ONLY_HINT)
            return
        }
        val key = keyOf(candidate)
        if (_state.value.previewingKey == key) return
        _state.value = _state.value.copy(previewingKey = key, previewMessage = null)
        viewModelScope.launch {
            try {
                val url = downloads.resolvePreviewUrl(candidate)
                if (url.isBlank()) {
                    _state.value = _state.value.copy(
                        previewingKey = null,
                        previewMessage = "无法试听",
                    )
                    return@launch
                }
                playback.playRemote(
                    url = url,
                    candidate = candidate,
                    previewId = previewIdOf(candidate),
                )
                _state.value = _state.value.copy(previewingKey = null, previewMessage = null)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    previewingKey = null,
                    previewMessage = e.message ?: "无法试听",
                )
            }
        }
    }

    fun clearPreviewMessage() {
        if (_state.value.previewMessage != null) {
            _state.value = _state.value.copy(previewMessage = null)
        }
    }

    fun enterSelectionMode(initialKey: String? = null) {
        val keys = if (initialKey != null) setOf(initialKey) else emptySet()
        _state.value = _state.value.copy(selectionMode = true, selectedKeys = keys)
    }

    fun exitSelectionMode() {
        _state.value = _state.value.copy(selectionMode = false, selectedKeys = emptySet())
    }

    fun toggleSelect(candidate: SongCandidate) {
        if (isSearchOnly(candidate)) return
        val key = keyOf(candidate)
        val cur = _state.value.selectedKeys
        val updated = if (key in cur) cur - key else cur + key
        _state.value = _state.value.copy(selectedKeys = updated)
    }

    fun toggleSelectAll() {
        val candidates = downloadableCandidatesInCurrentTab()
        val allKeys = candidates.map { keyOf(it) }.toSet()
        val cur = _state.value.selectedKeys
        val updated = if (cur.size == allKeys.size && allKeys.isNotEmpty()) emptySet() else allKeys
        _state.value = _state.value.copy(selectedKeys = updated)
    }

    fun batchDownloadSelected() {
        val selected = _state.value.selectedKeys
        if (selected.isEmpty()) return
        val targets = downloadableCandidatesInCurrentTab().filter { keyOf(it) in selected }
        targets.forEach { downloads.enqueue(it) }
        _state.value = _state.value.copy(
            selectionMode = false,
            selectedKeys = emptySet(),
            previewMessage = "已将 ${targets.size} 首歌曲加入下载队列",
        )
    }

    private fun downloadableCandidatesInCurrentTab(): List<SongCandidate> = when (_state.value.tab) {
        SearchTab.SONG -> _state.value.visibleResults.filterNot { isSearchOnly(it) }
        SearchTab.LYRIC -> _state.value.lyrics.map { it.song }.filterNot { isSearchOnly(it) }
        else -> emptyList()
    }

    fun download(candidate: SongCandidate) {
        if (isSearchOnly(candidate)) {
            _state.value = _state.value.copy(previewMessage = SEARCH_ONLY_HINT)
            return
        }
        downloads.enqueue(candidate)
    }

    fun cancelDownload(candidate: SongCandidate) {
        downloads.cancel(keyOf(candidate))
    }

    fun dismissDownload(candidate: SongCandidate) {
        downloads.dismiss(keyOf(candidate))
    }

    fun keyOf(candidate: SongCandidate): String = downloads.keyOf(candidate)

    fun isSearchOnly(candidate: SongCandidate): Boolean =
        candidate.source == MusicSource.QISHUI

    private fun cacheKeyOf(tab: SearchTab, filter: SearchSourceFilter, keyword: String): String =
        "${tab.name}|${filter.name}|${keyword.trim().lowercase()}"

    private fun putCache(key: String, entry: CachedTabResult) {
        synchronized(resultCache) {
            resultCache[key] = entry
            while (resultCache.size > MAX_RESULT_CACHE_SIZE) {
                val eldest = resultCache.entries.firstOrNull()?.key ?: break
                resultCache.remove(eldest)
            }
        }
    }

    private fun previewIdOf(candidate: SongCandidate): Long =
        com.aimusic.player.data.remote.RemoteTracks.register(candidate)

    companion object {
        const val PAGE_SIZE = 20
        private const val AGGREGATE_PER_SOURCE = 10
        private const val SUGGEST_DEBOUNCE_MS = 280L
        private const val RESULT_CACHE_TTL_MS = 5 * 60 * 1000L
        private const val MAX_RESULT_CACHE_SIZE = 32

        /** 汽水音乐仅支持搜索：试听/下载需在「青听」App 内完成 */
        const val SEARCH_ONLY_HINT = "汽水音乐暂不支持在线试听/下载，请在「青听」App 下载后回到本地歌曲播放"

        /** 在线搜索页的音源筛选顺序：全部 → 酷我 → 网易云 → 酷狗 → QQ音乐 → 汽水 */
        val SOURCE_FILTERS = SearchSourceFilter.entries

        /** 负数区间，和 MediaStore 的正数 id 天然隔离 */
    }
}
