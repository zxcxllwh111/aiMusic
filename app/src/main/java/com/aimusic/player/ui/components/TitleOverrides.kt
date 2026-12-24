package com.aimusic.player.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.repository.MetadataOverride
import com.aimusic.player.data.repository.MetadataOverrideStore
import com.aimusic.player.data.repository.TitleOverrideStore
import com.aimusic.player.data.room.SongEntity

/** 监听自定义标题覆盖表 */
@Composable
fun rememberTitleOverrides(): Map<Long, String> {
    val context = LocalContext.current
    val store = remember { TitleOverrideStore.get(context) }
    val overrides by store.overrides.collectAsStateWithLifecycle(initialValue = emptyMap())
    return overrides
}

/** 监听歌手/专辑覆盖表 */
@Composable
fun rememberMetadataOverrides(): Map<Long, MetadataOverride> {
    val context = LocalContext.current
    val store = remember { MetadataOverrideStore.get(context) }
    val overrides by store.overrides.collectAsStateWithLifecycle(initialValue = emptyMap())
    return overrides
}

/** 应用自定义标题（没有修改过则保持原文件名） */
fun Song.withDisplayTitle(overrides: Map<Long, String>): Song =
    overrides[id]?.let { copy(title = it) } ?: this

fun SongEntity.withDisplayTitle(overrides: Map<Long, String>): SongEntity =
    overrides[mediaId]?.let { copy(title = it) } ?: this

/** 应用匹配到的歌手/专辑（对应字段为空则保留原值） */
fun Song.withDisplayMeta(overrides: Map<Long, MetadataOverride>): Song {
    val meta = overrides[id] ?: return this
    return copy(
        artist = meta.artist.ifBlank { artist },
        album = meta.album.ifBlank { album },
    )
}

fun SongEntity.withDisplayMeta(overrides: Map<Long, MetadataOverride>): SongEntity {
    val meta = overrides[mediaId] ?: return this
    return copy(
        artist = meta.artist.ifBlank { artist },
        album = meta.album.ifBlank { album },
    )
}
