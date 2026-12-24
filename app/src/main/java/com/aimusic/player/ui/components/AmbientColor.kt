package com.aimusic.player.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap

/**
 * 从封面位图里取一个主色调，用于播放页的氛围背景。
 *
 * 没有引入 androidx.palette：把封面缩到 24x24 后按「饱和度 + 亮度」加权求平均，
 * 再把结果压暗到安全区间，保证上面的白字始终可读。取不到时返回 null，调用方回退默认色。
 */
@Composable
fun rememberAmbientColor(art: ImageBitmap?): Color? {
    val color by produceState<Color?>(initialValue = null, key1 = art) {
        value = art?.let { runCatching { dominantColor(it) }.getOrNull() }
    }
    return color
}

private const val SAMPLE_SIZE = 24
private const val DARKEN = 0.34f

private fun dominantColor(art: ImageBitmap): Color? {
    val source = art.asAndroidBitmap()
    if (source.isRecycled) return null
    val width = minOf(SAMPLE_SIZE, source.width).coerceAtLeast(1)
    val height = minOf(SAMPLE_SIZE, source.height).coerceAtLeast(1)
    val scaled = android.graphics.Bitmap.createScaledBitmap(source, width, height, true)
    val pixels = IntArray(width * height)
    scaled.getPixels(pixels, 0, width, 0, 0, width, height)
    if (scaled !== source) scaled.recycle()

    var redSum = 0.0
    var greenSum = 0.0
    var blueSum = 0.0
    var weightSum = 0.0
    for (pixel in pixels) {
        val alpha = (pixel ushr 24) and 0xFF
        if (alpha < 128) continue
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        // 越鲜艳、越明亮的像素越能代表封面气质；近黑近灰的图块权重很低
        val saturation = if (max == 0) 0.0 else (max - min).toDouble() / max
        val weight = 0.1 + saturation * saturation * (max / 255.0)
        redSum += r * weight
        greenSum += g * weight
        blueSum += b * weight
        weightSum += weight
    }
    if (weightSum <= 0.0) return null

    // 直接取平均容易发灰，这里按最大通道归一化放大，再整体压暗
    val avgR = redSum / weightSum
    val avgG = greenSum / weightSum
    val avgB = blueSum / weightSum
    val peak = maxOf(avgR, avgG, avgB)
    if (peak <= 0.0) return null
    val boost = (255.0 / peak).coerceAtMost(2.2)

    return Color(
        red = ((avgR * boost * DARKEN) / 255.0).toFloat().coerceIn(0f, 1f),
        green = ((avgG * boost * DARKEN) / 255.0).toFloat().coerceIn(0f, 1f),
        blue = ((avgB * boost * DARKEN) / 255.0).toFloat().coerceIn(0f, 1f),
    )
}
