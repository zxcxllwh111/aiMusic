package com.aimusic.player.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 配置文件（只含设置）的编解码：换机导入是最容易出事的路径，先把契约钉住 */
class SettingsBundleTest {

    private val full = SettingsBundle(
        exportedAt = 1_700_000_000_000,
        appVersion = "1.0.0",
        apiBaseUrl = "https://example.com",
        carLyricEnabled = true,
        carLyricLeadMs = 1200,
        sortType = "TITLE",
        translationEnabled = false,
        autoMatchCover = false,
        musicSource = "QQ",
        customSourceUrl = "https://example.com/lx.js",
        scanFolders = listOf("Music/爱音乐", "Download"),
        playMode = "SINGLE_LOOP",
        themeMode = "LIGHT",
        downloadQuality = DownloadQuality.LOSSLESS.name,
        previewQuality = DownloadQuality.HIGH.name,
        platformQualities = mapOf("wy" to "HIGH", "tx" to "LOSSLESS"),
        qingtingGatewayEnabled = false,
        gatewayFirst = true,
        gatewayPreferredBase = "https://musicserver.haitangw.cc",
        sourceLibrary = listOf(
            SourceEntry("a1", "集合A", "https://example.com/a.js", listOf("tx", "wy")),
        ),
        platformSources = mapOf("tx" to "lib:a1", "wy" to "gateway"),
        accentColor = AccentColor.DYNAMIC.name,
        playerStyle = PlayerStyle.COVER.name,
    )

    @Test
    fun `encode then decode keeps every field`() {
        val restored = SettingsBundle.decode(SettingsBundle.encode(full))
        assertEquals(full, restored)
        assertEquals(mapOf("wy" to "HIGH", "tx" to "LOSSLESS"), restored.platformQualities)
        assertEquals(DownloadQuality.HIGH.name, restored.previewQuality)
        // v7 新增的外观项也要原样往返
        assertEquals(AccentColor.DYNAMIC.name, restored.accentColor)
        assertEquals(PlayerStyle.COVER.name, restored.playerStyle)
    }

    @Test
    fun `v6 旧文件缺外观字段，decode 后保持 null 不报错`() {
        val v6 = SettingsBundle.decode(
            """{"format":"aimusic-settings","version":6,"themeMode":"LIGHT","playMode":"SHUFFLE"}""",
        )
        assertNull(v6.accentColor)
        assertNull(v6.playerStyle)
        assertEquals("LIGHT", v6.themeMode)
    }

    @Test
    fun `非法外观值原样留在文件里不报错，词表读取时落回默认`() {
        // bundle 层不做值校验：手改坏的值能原样导进来的前提是先能解析
        val bundle = SettingsBundle(accentColor = "RED", playerStyle = "vinyl", themeMode = "BLUE")
        val restored = SettingsBundle.decode(SettingsBundle.encode(bundle))
        assertEquals("RED", restored.accentColor)
        assertEquals("vinyl", restored.playerStyle)
        assertEquals("BLUE", restored.themeMode)
        // importBundle 的真实跳过行为（DataStore 写入分支）已由 SettingsRepositoryImportTest 钉住；
        // 这里只钉词表判据：不在 entries/白名单里的键不会被写入，UI 读取时由 fromKey 兑底
        assertEquals(AccentColor.NCM_RED, AccentColor.fromKey(restored.accentColor))
        assertEquals(PlayerStyle.VINYL, PlayerStyle.fromKey(restored.playerStyle))
        assertTrue("BLUE" !in SettingsRepository.THEME_MODE_KEYS)
        assertTrue("OLED" in SettingsRepository.THEME_MODE_KEYS)
    }

    @Test
    fun `旧版本配置文件没有音源库字段，导入时保持为 null 不清空本机音源库`() {
        val old = SettingsBundle.decode("""{"format":"aimusic-settings","version":4,"themeMode":"LIGHT"}""")
        assertNull(old.sourceLibrary)
        assertNull(old.platformSources)
    }

    @Test
    fun `试听音质空串表示跟随下载，不会丢掉这一项`() {
        val bundle = SettingsBundle(downloadQuality = "AUTO", previewQuality = "")
        val restored = SettingsBundle.decode(SettingsBundle.encode(bundle))
        assertEquals("", restored.previewQuality)
    }

    @Test
    fun `missing fields stay null so导入不会把新设置清空`() {
        val partial = SettingsBundle.decode("""{"format":"aimusic-settings","version":1}""")
        assertNull(partial.apiBaseUrl)
        assertNull(partial.platformQualities)
        assertNull(partial.themeMode)
        assertNull(partial.accentColor)
        assertNull(partial.playerStyle)
    }

    @Test
    fun `unknown fields from newer file are ignored`() {
        val text = """{"format":"aimusic-settings","version":2,"themeMode":"LIGHT","futureFlag":true}"""
        assertEquals("LIGHT", SettingsBundle.decode(text).themeMode)
    }

    @Test
    fun `other app files are rejected`() {
        val error = runCatching { SettingsBundle.decode("""{"format":"ai-music","version":1}""") }
        assertTrue(error.isFailure)
        assertTrue(error.exceptionOrNull()?.message?.contains("不是「爱音乐」") == true)
    }

    @Test
    fun `file from newer app version is rejected`() {
        val text = """{"format":"aimusic-settings","version":${SettingsBundle.VERSION + 1}}"""
        val error = runCatching { SettingsBundle.decode(text) }
        assertTrue(error.isFailure)
        assertTrue(error.exceptionOrNull()?.message?.contains("升级到最新版") == true)
    }

    @Test
    fun `garbage is rejected with readable message`() {
        val error = runCatching { SettingsBundle.decode("not json at all") }
        assertTrue(error.isFailure)
        assertTrue(error.exceptionOrNull()?.message?.contains("不是合法的配置文件") == true)
    }
}
