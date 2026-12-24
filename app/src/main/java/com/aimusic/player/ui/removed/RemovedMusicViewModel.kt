package com.aimusic.player.ui.removed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.aimusic.player.data.remote.cloud.RemovedMusic
import com.aimusic.player.data.remote.cloud.RemovedMusicService
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class RemovedMusicUiState(
    val results: List<RemovedMusic> = emptyList(),
    val loading: Boolean = false,
    val searched: Boolean = false,
    val error: String? = null,
)

class RemovedMusicViewModel(
    private val service: RemovedMusicService = RemovedMusicService(),
) : ViewModel() {
    private val _state = MutableStateFlow(RemovedMusicUiState())
    val state: StateFlow<RemovedMusicUiState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        loadLatest()
    }

    fun loadLatest() {
        job?.cancel()
        job = viewModelScope.launch {
            _state.value = RemovedMusicUiState(loading = true)
            runCatching { service.latest() }
                .onSuccess { _state.value = RemovedMusicUiState(results = it) }
                .onFailure {
                    _state.value = RemovedMusicUiState(
                        error = it.message ?: "加载失败，请稍后重试",
                    )
                }
        }
    }

    fun search(keyword: String) {
        if (keyword.isBlank()) {
            loadLatest()
            return
        }
        job?.cancel()
        job = viewModelScope.launch {
            _state.value = RemovedMusicUiState(loading = true, searched = true)
            runCatching { service.search(keyword) }
                .onSuccess { _state.value = RemovedMusicUiState(results = it, searched = true) }
                .onFailure {
                    _state.value = RemovedMusicUiState(
                        searched = true,
                        error = it.message ?: "搜索失败，请稍后重试",
                    )
                }
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                RemovedMusicViewModel() as T
        }
    }
}
