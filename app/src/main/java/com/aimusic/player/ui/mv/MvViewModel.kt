package com.aimusic.player.ui.mv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aimusic.player.data.remote.mv.NeteaseMv
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class MvMode { RECOMMENDED, ALL, SEARCH }

data class MvUiState(
    val mode: MvMode = MvMode.ALL,
    val keyword: String = "",
    val submittedKeyword: String = "",
    val items: List<NeteaseMv.Item> = emptyList(),
    val total: Int = 0,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    /** 首屏/切栏失败：此时列表是空的，整页给错误态 */
    val error: String? = null,
    /** 翻页失败：列表还在，只在底部给一条重试，不要把已经看到的内容清掉 */
    val footerError: String? = null,
) {
    val isEmpty: Boolean get() = !loading && error == null && items.isEmpty()

    /** 推荐那一栏接口不给总数（就一屏），所以只有「全部 / 搜索」能继续翻 */
    val canLoadMore: Boolean
        get() = mode != MvMode.RECOMMENDED &&
            items.isNotEmpty() &&
            (total <= 0 || items.size < total)
}

/**
 * MV：推荐 / 全部 / 搜索 三态共用一份列表状态。
 *
 * 「推荐」是固定一屏（接口没有分页），切过去时清空分页游标；
 * 「搜索」在关键词为空时自动退回上一次的模式，避免用户清空输入框后看到一片空。
 */
class MvViewModel : ViewModel() {

    private val _state = MutableStateFlow(MvUiState())
    val state: StateFlow<MvUiState> = _state.asStateFlow()

    private var generation = 0
    private var job: Job? = null
    private var lastListMode: MvMode = MvMode.ALL

    fun start() {
        val current = _state.value
        if (current.loading || current.items.isNotEmpty()) return
        reload()
    }

    fun setKeyword(keyword: String) {
        _state.value = _state.value.copy(keyword = keyword)
        if (keyword.isBlank() && _state.value.mode == MvMode.SEARCH) {
            selectMode(lastListMode)
        }
    }

    fun submitSearch() {
        val keyword = _state.value.keyword.trim()
        if (keyword.isBlank()) {
            if (_state.value.mode == MvMode.SEARCH) selectMode(lastListMode)
            return
        }
        generation++
        val request = generation
        job?.cancel()
        _state.value = _state.value.copy(
            mode = MvMode.SEARCH,
            submittedKeyword = keyword,
            items = emptyList(),
            total = 0,
            loading = true,
            loadingMore = false,
            error = null,
            footerError = null,
        )
        job = viewModelScope.launch {
            val result = runCatching { NeteaseMv.search(keyword, offset = 0, limit = PAGE_SIZE) }
            if (request != generation) return@launch
            val page = result.getOrNull()
            if (page == null) {
                _state.value = _state.value.copy(
                    loading = false,
                    error = result.exceptionOrNull()?.message ?: "MV 搜索失败",
                )
                return@launch
            }
            _state.value = _state.value.copy(
                loading = false,
                error = null,
                items = page.items,
                total = page.total,
            )
        }
    }

    fun selectMode(mode: MvMode) {
        if (mode == MvMode.SEARCH) return
        if (_state.value.mode == mode && _state.value.items.isNotEmpty()) return
        lastListMode = mode
        _state.value = _state.value.copy(
            mode = mode,
            submittedKeyword = "",
            items = emptyList(),
            total = 0,
            error = null,
        )
        reload()
    }

    fun retry() {
        if (_state.value.mode == MvMode.SEARCH) submitSearch() else reload()
    }

    fun loadMore() {
        val current = _state.value
        if (current.loading || current.loadingMore || !current.canLoadMore) return
        val request = generation
        val mode = current.mode
        val keyword = current.submittedKeyword
        job = viewModelScope.launch {
            _state.value = _state.value.copy(loadingMore = true, error = null, footerError = null)
            val result = runCatching {
                if (mode == MvMode.SEARCH) {
                    NeteaseMv.search(keyword, offset = current.items.size, limit = PAGE_SIZE)
                } else {
                    NeteaseMv.all(offset = current.items.size, limit = PAGE_SIZE)
                }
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
            _state.value = _state.value.copy(
                loadingMore = false,
                footerError = null,
                items = (_state.value.items + page.items).distinctBy { it.id },
                total = if (page.total > 0) page.total else _state.value.total,
            )
        }
    }

    private fun reload() {
        generation++
        val request = generation
        job?.cancel()
        val mode = _state.value.mode
        _state.value = _state.value.copy(loading = true, loadingMore = false, error = null, footerError = null)
        job = viewModelScope.launch {
            val result = runCatching {
                if (mode == MvMode.RECOMMENDED) {
                    NeteaseMv.Page(total = 0, items = NeteaseMv.recommended(RECOMMEND_LIMIT))
                } else {
                    NeteaseMv.all(offset = 0, limit = PAGE_SIZE)
                }
            }
            if (request != generation) return@launch
            val page = result.getOrNull()
            if (page == null) {
                _state.value = _state.value.copy(
                    loading = false,
                    items = emptyList(),
                    error = result.exceptionOrNull()?.message ?: "MV 加载失败",
                )
                return@launch
            }
            _state.value = _state.value.copy(
                loading = false,
                items = page.items,
                total = page.total,
                error = null,
            )
        }
    }

    private companion object {
        const val PAGE_SIZE = 20
        const val RECOMMEND_LIMIT = 12
    }
}
