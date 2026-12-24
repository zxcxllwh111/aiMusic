package com.aimusic.player.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aimusic.player.playback.PlaybackViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * 「当前播放」的轻量订阅：只关心是哪首歌、是否在出声。
 *
 * 别直接 collect 整个 [PlaybackViewModel.state]——里面的 positionMs 每 500ms 变一次，
 * 会让整个列表（含封面网格）跟着重组。列表行需要打「正在播放」标记的地方统一用这个。
 */
data class NowPlayingState(
    val songId: Long? = null,
    val playing: Boolean = false,
) {
    /** 这一行的歌是不是当前播放的那首（暂停也算，用来把歌名标红） */
    fun isCurrent(id: Long): Boolean = songId != null && songId == id

    /** 这首歌此刻是否真的在出声（暂停时波形徽标转灰） */
    fun isPlaying(id: Long): Boolean = isCurrent(id) && playing
}

@Composable
fun rememberNowPlaying(playbackViewModel: PlaybackViewModel): NowPlayingState {
    val state by remember(playbackViewModel) {
        playbackViewModel.state
            .map { NowPlayingState(it.currentSong?.id, it.isPlaying) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = NowPlayingState())
    return state
}
