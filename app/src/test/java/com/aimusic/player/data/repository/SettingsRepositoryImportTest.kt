package com.aimusic.player.data.repository

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * [SettingsRepository.importBundle] 真实 DataStore 分支的 Robolectric 回归：
 * theme_mode 四档白名单、accent_color / player_style 枚举校验（SettingsBundleTest 只钉了词表，
 * 这里才真正执行 SettingsRepository.kt:523-543 的写入分支）。
 *
 * SettingsRepository.get() 是进程单例、DataStore 委托是文件级静态属性——
 * 同进程里多个测试方法会共享同一份偏好，所以整个类只放一个线性脚本方法，
 * 按顺序走完「初始 → setter → snapshot/restore → v6 导入 → v7 导入 → 非法值 → 往返」。
 */
@RunWith(RobolectricTestRunner::class)
// 与 MusicDatabaseMigrationTest 一致：钉一个 SDK 版本，避开 Robolectric 对新 SDK 的支持差异
@Config(sdk = [34])
class SettingsRepositoryImportTest {

    @Test
    fun `importBundle 外观项导入校验线性回归`() = runBlocking {
        val repo = SettingsRepository.get(RuntimeEnvironment.getApplication())

        // 1. 全新安装初始值：三条 Flow 落默认，导出的 v7 外观项非 null
        assertEquals("DARK", repo.themeMode.first())
        assertEquals("NCM_RED", repo.accentColor.first())
        assertEquals("VINYL", repo.playerStyle.first())
        val fresh = repo.exportBundle()
        assertEquals(SettingsBundle.VERSION, fresh.version)
        assertEquals("NCM_RED", fresh.accentColor)
        assertEquals("VINYL", fresh.playerStyle)

        // 2. setter 往返；snapshot 的键名；restore 按原键写回
        repo.setThemeMode("OLED")
        repo.setAccentColor("FOREST_GREEN")
        repo.setPlayerStyle("COVER")
        assertEquals("OLED", repo.themeMode.first())
        assertEquals("FOREST_GREEN", repo.accentColor.first())
        assertEquals("COVER", repo.playerStyle.first())
        val snap = repo.snapshot()
        assertEquals("OLED", snap["theme_mode"])
        assertEquals("FOREST_GREEN", snap["accent_color"])
        assertEquals("COVER", snap["player_style"])
        repo.restore(
            mapOf(
                "theme_mode" to "LIGHT",
                "accent_color" to "VIOLET",
                "player_style" to "VINYL",
            ),
        )
        assertEquals("LIGHT", repo.themeMode.first())
        assertEquals("VIOLET", repo.accentColor.first())
        assertEquals("VINYL", repo.playerStyle.first())

        // 3. v6 旧文件：themeMode + playMode 两项写入（playMode 无校验），外观项 null = 保持现状
        val v6 = SettingsBundle.decode(
            """{"format":"aimusic-settings","version":6,"themeMode":"LIGHT","playMode":"SHUFFLE"}""",
        )
        assertEquals(2, repo.importBundle(v6))
        assertEquals("LIGHT", repo.themeMode.first())
        assertEquals("VIOLET", repo.accentColor.first())
        assertEquals("VINYL", repo.playerStyle.first())

        // 4. v7 合法三项：写入 3 项；原样重复导入返回仍是 3（applied 计写入项数，不是变化项数）
        val v7 = SettingsBundle(themeMode = "SYSTEM", accentColor = "VIOLET", playerStyle = "COVER")
        assertEquals(3, repo.importBundle(v7))
        assertEquals("SYSTEM", repo.themeMode.first())
        assertEquals("VIOLET", repo.accentColor.first())
        assertEquals("COVER", repo.playerStyle.first())
        assertEquals(3, repo.importBundle(v7))
        assertEquals("SYSTEM", repo.themeMode.first())
        assertEquals("VIOLET", repo.accentColor.first())
        assertEquals("COVER", repo.playerStyle.first())

        // 5. 非法值：精确匹配枚举 name——不 trim、区分大小写，全部跳过且原值不变
        assertEquals(
            0,
            repo.importBundle(
                SettingsBundle(themeMode = "system", accentColor = "RED", playerStyle = "cover"),
            ),
        )
        assertEquals("SYSTEM", repo.themeMode.first())
        assertEquals("VIOLET", repo.accentColor.first())
        assertEquals("COVER", repo.playerStyle.first())
        assertEquals(0, repo.importBundle(SettingsBundle(themeMode = "OLED ")))
        assertEquals("SYSTEM", repo.themeMode.first())
        // 混装：只有合法的主题被改
        assertEquals(1, repo.importBundle(SettingsBundle(themeMode = "LIGHT", accentColor = "RED")))
        assertEquals("LIGHT", repo.themeMode.first())
        assertEquals("VIOLET", repo.accentColor.first())

        // 6. 三项全 null（v6 之前的极简文件）：什么都不写
        assertEquals(0, repo.importBundle(SettingsBundle()))

        // 7. 导出 → encode → decode → 导入往返，三条外观 Flow 值不变
        val exported = repo.exportBundle()
        val roundTrip = SettingsBundle.decode(SettingsBundle.encode(exported))
        repo.importBundle(roundTrip)
        assertEquals(exported.themeMode, repo.themeMode.first())
        assertEquals(exported.accentColor, repo.accentColor.first())
        assertEquals(exported.playerStyle, repo.playerStyle.first())
    }
}
