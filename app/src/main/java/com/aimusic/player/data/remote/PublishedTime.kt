package com.aimusic.player.data.remote

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 把音源给的「发行时间」原始值转成毫秒 epoch；语义拿不准就返回 null。
 *
 * 为什么要走 [JsonElement]：不同音源这个字段可能是数字（秒/毫秒时间戳）也可能是字符串
 * （"2019-11-20"），若直接声明成 Long/String，字段类型一变整个搜索响应就解码失败、
 * 整页结果变空。这里按"任意 JSON"接收，只有确实解析得出来才给值。
 *
 * 绝不使用当前时间/下载时间兜底 —— 那会把「排序」变成假的。
 */
internal fun parsePublishedAtMs(raw: JsonElement?): Long? {
    val primitive = raw as? JsonPrimitive ?: return null
    val text = primitive.content.trim()
    if (text.isEmpty()) return null
    // 纯数字：秒级（10 位）或毫秒级（13 位）
    text.toLongOrNull()?.let { return epochToMillis(it) }
    return parseDateText(text)
}

private fun epochToMillis(value: Long): Long? = when {
    value <= 0L -> null
    value < 100_000_000_000L -> value * 1000L // 秒 → 毫秒
    else -> value
}

private val DATE_TIME_FORMATS = listOf(
    "yyyy-MM-dd HH:mm:ss",
    "yyyy/MM/dd HH:mm:ss",
    "yyyy.MM.dd HH:mm:ss",
    "yyyy-MM-dd'T'HH:mm:ss",
)

private val DATE_FORMATS = listOf(
    "yyyy-MM-dd",
    "yyyy/MM/dd",
    "yyyy.MM.dd",
    "yyyyMMdd",
)

private fun parseDateText(text: String): Long? {
    val zone = ZoneId.systemDefault()
    DATE_TIME_FORMATS.forEach { pattern ->
        runCatching {
            LocalDateTime.parse(text, DateTimeFormatter.ofPattern(pattern))
        }.getOrNull()?.let { return it.atZone(zone).toInstant().toEpochMilli() }
    }
    DATE_FORMATS.forEach { pattern ->
        runCatching {
            LocalDate.parse(text, DateTimeFormatter.ofPattern(pattern))
        }.getOrNull()?.let { return it.atStartOfDay(zone).toInstant().toEpochMilli() }
    }
    return null
}
