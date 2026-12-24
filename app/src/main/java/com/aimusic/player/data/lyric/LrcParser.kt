package com.aimusic.player.data.lyric

/**
 * 单行歌词
 */
data class LyricLine(
    val timeMs: Long,
    val text: String,
    val translation: String? = null,
)

/**
 * LRC 解析器：解析 [mm:ss.xxx] 时间轴，支持一行多时间戳
 */
object LrcParser {

    private val TIME_TAG_REGEX = Regex("""\[(\d{1,2}):(\d{1,2})(?:[.:](\d{1,3}))?]""")

    fun parse(lrc: String, translation: String? = null): List<LyricLine> {
        val translationMap = parseTimeText(translation ?: "")
        val lines = mutableListOf<LyricLine>()
        for (rawLine in lrc.lines()) {
            val matches = TIME_TAG_REGEX.findAll(rawLine).toList()
            if (matches.isEmpty()) continue
            val text = rawLine.substring(matches.last().range.last + 1).trim()
            if (text.isEmpty()) continue
            for (match in matches) {
                val minutes = match.groupValues[1].toLongOrNull() ?: 0L
                val seconds = match.groupValues[2].toLongOrNull() ?: 0L
                val fractionRaw = match.groupValues[3]
                val fraction = when (fractionRaw.length) {
                    0 -> 0L
                    1 -> fractionRaw.toLong() * 100
                    2 -> fractionRaw.toLong() * 10
                    else -> fractionRaw.take(3).toLong()
                }
                val timeMs = minutes * 60_000 + seconds * 1000 + fraction
                lines += LyricLine(timeMs, text, translationMap[timeMs])
            }
        }
        return lines.sortedBy { it.timeMs }
    }

    /** 解析翻译歌词为 时间戳 -> 文本 映射（按时间戳对齐） */
    private fun parseTimeText(lrc: String): Map<Long, String> {
        val map = mutableMapOf<Long, String>()
        for (rawLine in lrc.lines()) {
            val matches = TIME_TAG_REGEX.findAll(rawLine).toList()
            if (matches.isEmpty()) continue
            val text = rawLine.substring(matches.last().range.last + 1).trim()
            if (text.isEmpty()) continue
            val match = matches.first()
            val minutes = match.groupValues[1].toLongOrNull() ?: 0L
            val seconds = match.groupValues[2].toLongOrNull() ?: 0L
            val fractionRaw = match.groupValues[3]
            val fraction = when (fractionRaw.length) {
                0 -> 0L
                1 -> fractionRaw.toLong() * 100
                2 -> fractionRaw.toLong() * 10
                else -> fractionRaw.take(3).toLong()
            }
            map[minutes * 60_000 + seconds * 1000 + fraction] = text
        }
        return map
    }

    /**
     * 二分查找当前播放位置对应的歌词行索引，无匹配返回 -1
     */
    fun findCurrentIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var lo = 0
        var hi = lines.size - 1
        var result = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (lines[mid].timeMs <= positionMs) {
                result = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return result
    }
}
