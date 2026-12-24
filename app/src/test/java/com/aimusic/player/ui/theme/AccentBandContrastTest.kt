package com.aimusic.player.ui.theme

import com.aimusic.player.data.repository.AccentColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * 强调色色带的可读性回归用例。
 *
 * 强调色会垫在**普通字号**的按钮 / 选中态 Chip 文字下面（设置页分段 Chip、搜索页音源 Chip、
 * 分类页 FAB、各处「确定 / 保存」按钮），按 WCAG 要求普通文本要 4.5:1，
 * 不能用 3:1 的大字号阈值。这里对 [ACCENT_BAND_COLORS] 里的每个主色都算一遍，
 * 复现 [onAccentColor] 的选色规则（白字够 4.5:1 就用白字，否则用墨字），
 * 断言两条路里总有一条真的够读。
 *
 * 如果以后有人把某个色值调浅/调深却没验证，这个用例会直接变红。
 */
class AccentBandContrastTest {

    private val white = 0xFFFFFFFFL
    private val ink = 0xFF16161AL // 与 Theme.kt 的 InkOnAccent 一致

    @Test
    fun `每个强调色主色都能挑出至少 4_5 比 1 的前景色`() {
        assertTrue("强调色词表不该为空", ACCENT_BAND_COLORS.isNotEmpty())

        ACCENT_BAND_COLORS.forEach { (accent, band) ->
            assertBandReadable(accent, "dark", band.darkMain)
            assertBandReadable(accent, "light", band.lightMain)
        }
    }

    @Test
    fun `经典红在两种主题下都保持 4_5 比 1 以上`() {
        val band = ACCENT_BAND_COLORS.getValue(AccentColor.NCM_RED)
        // 亮色主题的经典红曾经是 0xFFE53935，白字只有 4.23:1，被压深到 0xFFD32F2F
        assertTrue(band.lightMain == 0xFFD32F2FL)
        assertTrue(contrast(white, band.lightMain) >= 4.5)
        // 深色主题的亮红不跟白字比，跟墨字比
        assertTrue(contrast(ink, band.darkMain) >= 4.5)
    }

    private fun assertBandReadable(accent: AccentColor, mode: String, main: Long) {
        val foreground = bestForeground(main)
        val ratio = contrast(foreground, main)
        val message = buildString {
            append(accent.name)
            append('.')
            append(mode)
            append(" 主色 ")
            append(hex(main))
            append(" 的最佳前景色对比度只有 ")
            append(String.format(java.util.Locale.US, "%.2f", ratio))
            append(":1，低于普通文本要求的 4.5:1")
        }
        assertTrue(message, ratio >= 4.5)
    }

    /** 与 Theme.kt 的 onAccentColor 同一套规则：先试白字，不够 4.5:1 再试墨字。 */
    private fun bestForeground(accent: Long): Long =
        if (contrast(white, accent) >= 4.5) white else ink

    private fun contrast(a: Long, b: Long): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun luminance(argb: Long): Double {
        val r = channel((argb shr 16) and 0xFF)
        val g = channel((argb shr 8) and 0xFF)
        val b = channel(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun channel(component: Long): Double {
        val c = component / 255.0
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun hex(argb: Long): String = "0x" + java.lang.Long.toHexString(argb).uppercase()
}
