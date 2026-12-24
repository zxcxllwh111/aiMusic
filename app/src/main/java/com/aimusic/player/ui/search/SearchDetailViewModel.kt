package com.aimusic.player.ui.search

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aimusic.player.data.remote.AlbumCandidate
import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.remote.SearchDetailType
import com.aimusic.player.data.remote.SearchExtrasService
import com.aimusic.player.data.remote.SongCandidate
import com.aimusic.player.data.repository.DownloadRepository
import com.aimusic.player.data.repository.DownloadTask
import com.aimusic.player.playback.PlaybackViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SearchDetailUiState(
    val loading: Boolean = true,
    val title: String = "",
    val subtitle: String = "",
    val description: String = "",
    val coverUrl: String? = null,
    val songs: List<SongCandidate> = emptyList(),
    val albums: List<AlbumCandidate> = emptyList(),
    val error: String? = null,
    val previewingKey: String? = null,
    val previewMessage: String? = null,
    val selectionMode: Boolean = false,
    val selectedKeys: Set<String> = emptySet(),
)

class SearchDetailViewModel(app: Application) : AndroidViewModel(app) {

    private val extras = SearchExtrasService.get()
    private val downloads = DownloadRepository.get(app)

    val tasks: StateFlow<Map<String, DownloadTask>> = downloads.tasks

    private val _state = MutableStateFlow(SearchDetailUiState())
    val state: StateFlow<SearchDetailUiState> = _state.asStateFlow()

    private var loadedKey: String? = null
    private var lastArgs: LoadArgs? = null

    private data class LoadArgs(
        val type: SearchDetailType,
        val source: MusicSource,
        val id: String,
        val fallbackTitle: String,
        val fallbackSubtitle: String,
        val fallbackCover: String?,
    )

    fun open(
        type: SearchDetailType,
        source: MusicSource,
        id: String,
        fallbackTitle: String,
        fallbackSubtitle: String,
        fallbackCover: String?,
    ) {
        val key = "${type.name}|${source.name}|$id"
        if (loadedKey == key && !_state.value.loading) return
        val args = LoadArgs(type, source, id, fallbackTitle, fallbackSubtitle, fallbackCover)
        lastArgs = args
        load(args, key)
    }

    fun retry() {
        val args = lastArgs ?: return
        val key = "${args.type.name}|${args.source.name}|${args.id}"
        load(args, key)
    }

    private fun load(args: LoadArgs, key: String) {
        loadedKey = key
        _state.value = SearchDetailUiState(
            loading = true,
            title = args.fallbackTitle,
            subtitle = args.fallbackSubtitle,
            coverUrl = args.fallbackCover,
        )
        viewModelScope.launch {
            runCatching {
                when (args.type) {
                    SearchDetailType.ARTIST -> extras.fetchArtistDetail(
                        source = args.source,
                        artistId = args.id,
                        fallbackTitle = args.fallbackTitle,
                        fallbackCover = args.fallbackCover,
                    )

                    SearchDetailType.ALBUM -> extras.fetchAlbumDetail(
                        source = args.source,
                        albumId = args.id,
                        fallbackTitle = args.fallbackTitle,
                        fallbackSubtitle = args.fallbackSubtitle,
                        fallbackCover = args.fallbackCover,
                    )

                    SearchDetailType.PLAYLIST -> extras.fetchPlaylistDetail(
                        source = args.source,
                        playlistId = args.id,
                        fallbackTitle = args.fallbackTitle,
                        fallbackSubtitle = args.fallbackSubtitle,
                        fallbackCover = args.fallbackCover,
                    )
                }
            }.onSuccess { detail ->
                _state.value = _state.value.copy(
                    loading = false,
                    title = detail.title.ifBlank { args.fallbackTitle },
                    subtitle = detail.subtitle.ifBlank { args.fallbackSubtitle },
                    description = detail.description,
                    coverUrl = detail.coverUrl ?: args.fallbackCover,
                    songs = detail.songs,
                    albums = detail.albums,
                    error = if (detail.songs.isEmpty() && detail.albums.isEmpty()) "暂时没有获取到曲目数据" else null,
                )
            }.onFailure { e ->
                _state.value = _state.value.copy(
                    loading = false,
                    error = e.message ?: "加载失败，请稍后重试",
                )
            }
        }
    }

    fun playAll(playback: PlaybackViewModel, startIndex: Int = 0) {
        val list = _state.value.songs
        if (list.isEmpty()) return
        playback.playRemoteQueue(list, startIndex)
    }

    fun preview(candidate: SongCandidate, playback: PlaybackViewModel) {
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

    fun enterSelectionMode() {
        _state.value = _state.value.copy(selectionMode = true, selectedKeys = emptySet())
    }

    fun exitSelectionMode() {
        _state.value = _state.value.copy(selectionMode = false, selectedKeys = emptySet())
    }

    fun toggleSelect(candidate: SongCandidate) {
        val key = keyOf(candidate)
        val cur = _state.value.selectedKeys
        _state.value = _state.value.copy(
            selectedKeys = if (key in cur) cur - key else cur + key,
        )
    }

    fun toggleSelectAll() {
        val all = _state.value.songs.map { keyOf(it) }.toSet()
        val cur = _state.value.selectedKeys
        _state.value = _state.value.copy(
            selectedKeys = if (cur.size == all.size && all.isNotEmpty()) emptySet() else all,
        )
    }

    fun batchDownloadSelected() {
        val selected = _state.value.selectedKeys
        if (selected.isEmpty()) return
        val targets = _state.value.songs.filter { keyOf(it) in selected }
        targets.forEach { downloads.enqueue(it) }
        _state.value = _state.value.copy(
            selectionMode = false,
            selectedKeys = emptySet(),
            previewMessage = "已将 ${targets.size} 首歌曲加入下载队列",
        )
    }

    fun download(candidate: SongCandidate) = downloads.enqueue(candidate)
    fun cancelDownload(candidate: SongCandidate) = downloads.cancel(keyOf(candidate))
    fun dismissDownload(candidate: SongCandidate) = downloads.dismiss(keyOf(candidate))
    fun keyOf(candidate: SongCandidate): String = downloads.keyOf(candidate)

    private fun previewIdOf(candidate: SongCandidate): Long =
        com.aimusic.player.data.remote.RemoteTracks.register(candidate)

    companion object {
    }
}
