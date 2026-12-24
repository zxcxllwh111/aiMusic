package com.aimusic.player

import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.repository.AccentColor
import com.aimusic.player.data.repository.DownloadQuality
import com.aimusic.player.data.repository.PlayerStyle
import com.aimusic.player.data.repository.SettingsRepository
import com.aimusic.player.playback.PlayMode
import com.aimusic.player.ui.library.SortType
import com.aimusic.player.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnumFromKeyTest {

    @Test
    fun `MusicSource resolves known keys and falls back to netease`() {
        assertEquals(MusicSource.NETEASE, MusicSource.fromKey("NETEASE"))
        assertEquals(MusicSource.QQ, MusicSource.fromKey("QQ"))
        assertEquals(MusicSource.KUWO, MusicSource.fromKey("KUWO"))
        assertEquals(MusicSource.KUGOU, MusicSource.fromKey("KUGOU"))
        // 听海渠道已移除：老用户存在设置里的 TINGHAI 键要安全落回网易云，不能崩
        assertEquals(MusicSource.NETEASE, MusicSource.fromKey("TINGHAI"))
        assertEquals(MusicSource.NETEASE, MusicSource.fromKey(null))
        assertEquals(MusicSource.NETEASE, MusicSource.fromKey("bogus"))
        assertEquals("网易云", MusicSource.NETEASE.label)
        assertEquals("酷狗音乐", MusicSource.KUGOU.label)
    }

    @Test
    fun `channels are the five platforms without tinghai`() {
        // 汽水音乐仅青听网关支持（搜索/浏览），听海渠道移除后不再出现在枚举里
        assertEquals(
            listOf(MusicSource.NETEASE, MusicSource.QQ, MusicSource.KUWO, MusicSource.KUGOU, MusicSource.QISHUI),
            MusicSource.entries.toList(),
        )
    }

    @Test
    fun `download quality keeps lossless on top for auto`() {
        assertEquals(listOf("flac", "320k", "128k"), DownloadQuality.AUTO.qualities)
        // 明确选无损时只试无损，不能偷偷降级成 128k
        assertEquals(listOf("flac"), DownloadQuality.LOSSLESS.qualities)
        assertEquals(DownloadQuality.AUTO, DownloadQuality.fromKey(null))
        assertEquals(DownloadQuality.LOSSLESS, DownloadQuality.fromKey("LOSSLESS"))
    }

    @Test
    fun `match source only keeps netease and qq`() {
        assertEquals(listOf(MusicSource.NETEASE, MusicSource.QQ), MusicSource.MATCH_SOURCES)
        assertEquals(MusicSource.NETEASE, MusicSource.matchSource("NETEASE"))
        assertEquals(MusicSource.QQ, MusicSource.matchSource("QQ"))
        assertEquals(MusicSource.NETEASE, MusicSource.matchSource("KUWO"))
        assertEquals(MusicSource.NETEASE, MusicSource.matchSource("KUGOU"))
        assertEquals(MusicSource.NETEASE, MusicSource.matchSource(null))
    }

    @Test
    fun `SortType resolves known keys and falls back to date added`() {
        assertEquals(SortType.DURATION, SortType.fromKey("DURATION"))
        assertEquals(SortType.TITLE, SortType.fromKey("TITLE"))
        assertEquals(SortType.ARTIST, SortType.fromKey("ARTIST"))
        assertEquals(SortType.ALBUM, SortType.fromKey("ALBUM"))
        assertEquals(SortType.DATE_ADDED, SortType.fromKey("DATE_ADDED"))
        assertEquals(SortType.DATE_ADDED, SortType.fromKey("nope"))
    }

    @Test
    fun `PlayMode resolves known keys and falls back to list loop`() {
        assertEquals(PlayMode.ORDER, PlayMode.fromKey("ORDER"))
        assertEquals(PlayMode.SINGLE_LOOP, PlayMode.fromKey("SINGLE_LOOP"))
        assertEquals(PlayMode.SHUFFLE, PlayMode.fromKey("SHUFFLE"))
        assertEquals(PlayMode.LIST_LOOP, PlayMode.fromKey("LIST_LOOP"))
        assertEquals(PlayMode.LIST_LOOP, PlayMode.fromKey(null))
        assertEquals(PlayMode.LIST_LOOP, PlayMode.fromKey("nope"))
    }

    @Test
    fun `ThemeMode resolves four modes and falls back to dark`() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromKey("SYSTEM"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromKey("DARK"))
        assertEquals(ThemeMode.OLED, ThemeMode.fromKey("OLED"))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromKey("LIGHT"))
        // 未知/空/旧版本值一律落回默认深色，不能崩
        assertEquals(ThemeMode.DARK, ThemeMode.fromKey(null))
        assertEquals(ThemeMode.DARK, ThemeMode.fromKey(""))
        assertEquals(ThemeMode.DARK, ThemeMode.fromKey("blue"))
        // 键名校验区分大小写，与音质档位一致
        assertEquals(ThemeMode.DARK, ThemeMode.fromKey("dark"))
        assertEquals("跟随系统", ThemeMode.SYSTEM.label)
        assertEquals("纯黑", ThemeMode.OLED.label)
    }

    @Test
    fun `ThemeMode resolveDark follows system only for SYSTEM`() {
        assertTrue(ThemeMode.SYSTEM.resolveDark(true))
        assertFalse(ThemeMode.SYSTEM.resolveDark(false))
        // 深色/纯黑永远是深底；亮色永远是浅底
        assertTrue(ThemeMode.DARK.resolveDark(false))
        assertTrue(ThemeMode.OLED.resolveDark(false))
        assertFalse(ThemeMode.LIGHT.resolveDark(true))
    }

    @Test
    fun `theme mode keys stay in sync with ThemeMode enum`() {
        // 数据层不反向依赖 UI，白名单单独列了一份；两边条目不一致时导入校验就会漏档
        assertEquals(ThemeMode.entries.map { it.name }.toSet(), SettingsRepository.THEME_MODE_KEYS)
        assertEquals(setOf("SYSTEM", "DARK", "OLED", "LIGHT"), SettingsRepository.THEME_MODE_KEYS)
    }

    @Test
    fun `AccentColor resolves six accents and falls back to ncm red`() {
        assertEquals(AccentColor.NCM_RED, AccentColor.fromKey("NCM_RED"))
        assertEquals(AccentColor.OCEAN_BLUE, AccentColor.fromKey("OCEAN_BLUE"))
        assertEquals(AccentColor.FOREST_GREEN, AccentColor.fromKey("FOREST_GREEN"))
        assertEquals(AccentColor.AMBER_GOLD, AccentColor.fromKey("AMBER_GOLD"))
        assertEquals(AccentColor.VIOLET, AccentColor.fromKey("VIOLET"))
        assertEquals(AccentColor.DYNAMIC, AccentColor.fromKey("DYNAMIC"))
        // 未知/空落回经典红
        assertEquals(AccentColor.NCM_RED, AccentColor.fromKey(null))
        assertEquals(AccentColor.NCM_RED, AccentColor.fromKey(""))
        // 旧契约（帖 #2）的 RED/COVER 键名从未落盘过，也不能被识别
        assertEquals(AccentColor.NCM_RED, AccentColor.fromKey("RED"))
        assertEquals(AccentColor.NCM_RED, AccentColor.fromKey("COVER"))
        assertEquals("经典红", AccentColor.NCM_RED.label)
        assertEquals("跟随封面", AccentColor.DYNAMIC.label)
    }

    @Test
    fun `PlayerStyle resolves vinyl and cover and falls back to vinyl`() {
        assertEquals(PlayerStyle.VINYL, PlayerStyle.fromKey("VINYL"))
        assertEquals(PlayerStyle.COVER, PlayerStyle.fromKey("COVER"))
        assertEquals(PlayerStyle.VINYL, PlayerStyle.fromKey(null))
        assertEquals(PlayerStyle.VINYL, PlayerStyle.fromKey(""))
        assertEquals(PlayerStyle.VINYL, PlayerStyle.fromKey("vinyl"))
        assertEquals("黑胶唱片", PlayerStyle.VINYL.label)
        assertEquals("大圆角封面", PlayerStyle.COVER.label)
    }
}
