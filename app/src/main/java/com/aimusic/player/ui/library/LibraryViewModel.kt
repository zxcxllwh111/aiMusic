package com.aimusic.player.ui.library

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aimusic.player.data.local.MediaStoreObserver
import com.aimusic.player.data.local.MediaStoreScanner
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.repository.DownloadRepository
import com.aimusic.player.data.repository.MetadataOverride
import com.aimusic.player.data.repository.MetadataOverrideStore
import com.aimusic.player.data.repository.SettingsRepository
import com.aimusic.player.data.repository.TitleOverrideStore
import com.aimusic.player.ui.components.withDisplayMeta
import com.aimusic.player.ui.components.withDisplayTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SortType(val label: String) {
    DATE_ADDED("创建时间"),
    TITLE("标题"),
    ARTIST("歌手"),
    ALBUM("专辑"),
    DURATION("时长");

    companion object {
        fun fromKey(key: String): SortType = entries.firstOrNull { it.name == key } ?: DATE_ADDED
    }
}

data class LibraryUiState(
    val songs: List<Song> = emptyList(),
    val query: String = "",
    val sortType: SortType = SortType.DATE_ADDED,
    val isLoading: Boolean = false,
    val titleOverrides: Map<Long, String> = emptyMap(),
    val metaOverrides: Map<Long, MetadataOverride> = emptyMap(),
)

class LibraryViewModel(app: Application) : AndroidViewModel(app) {

    private val settings = SettingsRepository.get(app)
    private val titleStore = TitleOverrideStore.get(app)
    private val metaStore = MetadataOverrideStore.get(app)

    private val _state = MutableStateFlow(LibraryUiState())
    val state: StateFlow<LibraryUiState> = _state.asStateFlow()

    /** 「全部」列表的过滤+排序结果：派生一次，避免每次重组全量重算 */
    val visibleSongs: StateFlow<List<Song>> = _state
        .map { computeVisibleSongs(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 扫描目录白名单，空集 = 全盘 */
    private var scanFolders: Set<String> = emptySet()

    private var scanning = false
    private var rescanQueued = false

    /** 已消费的下载完成计数，避免进程内累加值反复触发重扫 */
    private var consumedDownloads = 0

    init {
        // 首次加载（MediaStoreObserver 只在变化时上报，冷启动需要主动扫一次）
        load()
        // 排序偏好持久化（设置页与本地音乐页共享）
        viewModelScope.launch {
            settings.sortType.collect { key ->
                _state.value = _state.value.copy(sortType = SortType.fromKey(key))
            }
        }
        // 自定义标题（改名后列表即时生效）
        viewModelScope.launch {
            titleStore.overrides.collect { overrides ->
                _state.value = _state.value.copy(titleOverrides = overrides)
            }
        }
        // 匹配到的歌手/专辑（匹配或手动修改后列表即时生效）
        viewModelScope.launch {
            metaStore.overrides.collect { overrides ->
                _state.value = _state.value.copy(metaOverrides = overrides)
            }
        }
        // 改了扫描目录 → 立刻按新范围重扫
        viewModelScope.launch {
            settings.scanFolders.collect { folders ->
                if (folders != scanFolders) {
                    scanFolders = folders
                    load()
                }
            }
        }
        // MediaStore 有新歌/删歌 → 重扫（重扫时同样按目录白名单过滤）
        viewModelScope.launch {
            MediaStoreObserver.changes(getApplication()).collect { load() }
        }
        // 有下载完成 → 刷新曲库；只在计数增长时触发
        viewModelScope.launch {
            DownloadRepository.get(getApplication()).completedCount.collect { count ->
                if (count > consumedDownloads) {
                    consumedDownloads = count
                    load()
                }
            }
        }
    }

    fun load() {
        if (scanning) {
            // 扫描期间来的请求不能丢：标记一下，当前这轮结束后再补一次
            rescanQueued = true
            return
        }
        scanning = true
        _state.value = _state.value.copy(isLoading = true)
        viewModelScope.launch {
            try {
                var first = true
                while (first || rescanQueued) {
                    first = false
                    rescanQueued = false
                    val folders = scanFolders
                    val songs = withContext(Dispatchers.IO) {
                        MediaStoreScanner.scan(getApplication(), folders)
                    }
                    _state.value = _state.value.copy(songs = songs)
                }
            } finally {
                scanning = false
                _state.value = _state.value.copy(isLoading = false)
            }
        }
    }

    fun onQueryChange(query: String) {
        _state.value = _state.value.copy(query = query)
    }

    fun onSortChange(sortType: SortType) {
        _state.value = _state.value.copy(sortType = sortType)
        viewModelScope.launch { settings.setSortType(sortType.name) }
    }

    private fun computeVisibleSongs(s: LibraryUiState): List<Song> {
        val resolved = s.songs.map { song ->
            song.withDisplayTitle(s.titleOverrides).withDisplayMeta(s.metaOverrides)
        }
        val filtered = if (s.query.isBlank()) resolved
        else resolved.filter {
            it.title.contains(s.query, ignoreCase = true) ||
                it.artist.contains(s.query, ignoreCase = true) ||
                it.album.contains(s.query, ignoreCase = true)
        }
        return sortSongs(filtered, s.sortType)
    }
}

/** 统一的排序规则（「全部」列表与「添加歌曲」弹窗共用） */
fun sortSongs(songs: List<Song>, sortType: SortType): List<Song> = when (sortType) {
    SortType.DATE_ADDED -> songs.sortedByDescending { it.dateAdded }
    SortType.TITLE -> songs.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
    SortType.ARTIST -> songs.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.artist })
    SortType.ALBUM -> songs.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.album })
    SortType.DURATION -> songs.sortedByDescending { it.durationMs }
}
