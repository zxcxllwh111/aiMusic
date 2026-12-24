package com.aimusic.player.ui.components

/**
 * 毫秒转 mm:ss 显示
 */
fun formatDuration(durationMs: Long): String {
    val totalSeconds = durationMs / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}

/**
 * 播放量 / 收藏数这类大数字：一万以上折成「x.x 万」，一亿以上折成「x.x 亿」。
 * 万位小数是刻意保留的 —— 歌单广场上 10 万和 99 万看着差不多，但用户就是靠这个判断热度。
 */
fun formatCount(count: Long): String = when {
    count >= 100_000_000L -> "%.1f 亿".format(count / 100_000_000.0)
    count >= 10_000L -> "%.1f 万".format(count / 10_000.0)
    count > 0L -> count.toString()
    else -> "0"
}
