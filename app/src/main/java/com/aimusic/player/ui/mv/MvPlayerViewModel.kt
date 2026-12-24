package com.aimusic.player.ui.mv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aimusic.player.data.remote.mv.NeteaseMv
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class MvPlayerUiState(
    val loading: Boolean = true,
    val url: String? = null,
    val title: String = "",
    val artist: String = "",
    val resolution: Int = 0,
    val publishedHint: String? = null,
    val error: String? = null,
)

/**
 * MV 播放页：详情（标题/清晰度）与实际地址是两次请求，分开是因为
 * 播放地址带 `wsSecret/wsTime` 只会活一小时，**不能**缓存到数据库或列表里复用。
 *
 * 第一次拿不到 1080 会自动往下降档（见 [NeteaseMv.playUrl]），降档成功后把实际清晰度
 * 显示在播放器下面，免得用户以为「这 MV 就是糊的」。
 */
class MvPlayerViewModel : ViewModel() {

    private val _state = MutableStateFlow(MvPlayerUiState())
    val state: StateFlow<MvPlayerUiState> = _state.asStateFlow()

    private var requestedId: Long = 0L

    fun open(id: Long, fallbackTitle: String) {
        if (id <= 0L) {
            _state.value = MvPlayerUiState(loading = false, error = "无效的 MV")
            return
        }
        // 旋转屏幕等重组会再次调用 open，同一个 id 且已经拿到地址就别再打一次接口
        if (requestedId == id && (_state.value.url != null || _state.value.loading)) {
            if (_state.value.title.isBlank() && fallbackTitle.isNotBlank()) {
                _state.value = _state.value.copy(title = fallbackTitle)
            }
            return
        }
        requestedId = id
        _state.value = MvPlayerUiState(loading = true, title = fallbackTitle)
        viewModelScope.launch {
            val detail = runCatching { NeteaseMv.detail(id) }.getOrNull()
            val title = detail?.name?.takeIf { it.isNotBlank() } ?: fallbackTitle
            val preferred = detail?.resolutions?.maxOrNull() ?: 1080
            val video = runCatching { NeteaseMv.playUrl(id, preferred) }.getOrNull()
            if (video == null || video.url.isBlank()) {
                _state.value = MvPlayerUiState(
                    loading = false,
                    title = title,
                    artist = detail?.artist.orEmpty(),
                    error = "没拿到播放地址（版权下架或该清晰度不可用）",
                )
                return@launch
            }
            _state.value = MvPlayerUiState(
                loading = false,
                url = video.url,
                title = title,
                artist = detail?.artist.orEmpty(),
                resolution = video.br,
                publishedHint = detail?.description?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() },
            )
        }
    }

    fun retry() {
        val id = requestedId
        val title = _state.value.title
        requestedId = 0L
        open(id, title)
    }
}
