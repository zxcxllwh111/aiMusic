package com.aimusic.player.data.local

import android.net.Uri

/**
 * 本地歌曲模型（来自 MediaStore 扫描）
 */
data class Song(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val uri: Uri,
    val dateAdded: Long,
)

/** MediaStore / 车机常把缺元数据写成 unknown */
fun CharSequence?.isUnknownMediaText(): Boolean {
    val text = this?.toString()?.trim().orEmpty()
    if (text.isEmpty()) return true
    val normalized = text.trim('<', '>').trim()
    return normalized.equals("unknown", ignoreCase = true) ||
        normalized.equals("unknow", ignoreCase = true) ||
        normalized == "未知" ||
        normalized == "未知艺术家" ||
        normalized == "未知歌手"
}

fun CharSequence?.asDisplayArtist(): String =
    if (isUnknownMediaText()) "" else this.toString().trim()

fun CharSequence?.asDisplayAlbum(): String =
    if (isUnknownMediaText()) "" else this.toString().trim()
