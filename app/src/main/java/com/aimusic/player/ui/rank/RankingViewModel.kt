package com.aimusic.player.ui.rank

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aimusic.player.data.remote.rank.QqToplist
import com.aimusic.player.data.remote.rank.RankGroup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class RankingUiState(
    val loading: Boolean = false,
    val groups: List<RankGroup> = emptyList(),
    val error: String? = null,
) {
    val isEmpty: Boolean get() = !loading && error == null && groups.isEmpty()
}

/**
 * 排行榜首屏：拉「巅峰榜 / 地区榜 / 特色榜 / 全球榜」四组一共 30 个榜。
 *
 * 榜单本身变化很慢（每天更新一次），所以拉到一次就记住，回到这页不再重复请求；
 * 只有用户下拉刷新或失败重试时才重新拉。
 */
class RankingViewModel : ViewModel() {

    private val _state = MutableStateFlow(RankingUiState())
    val state: StateFlow<RankingUiState> = _state.asStateFlow()

    private var loaded = false

    fun load(force: Boolean = false) {
        if (_state.value.loading) return
        if (loaded && !force) return
        _state.value = _state.value.copy(loading = true, error = null)
        viewModelScope.launch {
            val result = runCatching { QqToplist.groups() }
            val groups = result.getOrNull()
            if (groups.isNullOrEmpty()) {
                _state.value = _state.value.copy(
                    loading = false,
                    error = result.exceptionOrNull()?.message ?: "没有拿到任何榜单",
                )
                return@launch
            }
            loaded = true
            _state.value = RankingUiState(groups = groups)
        }
    }
}
