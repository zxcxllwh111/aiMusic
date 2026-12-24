package com.aimusic.player

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color as UiColor
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aimusic.player.data.repository.AccentColor
import com.aimusic.player.data.repository.DownloadNotifier
import com.aimusic.player.data.repository.PlayerStyle
import com.aimusic.player.data.repository.SettingsRepository
import com.aimusic.player.playback.PlaybackViewModel
import com.aimusic.player.ui.components.rememberAlbumArt
import com.aimusic.player.ui.components.rememberAmbientColor
import com.aimusic.player.ui.theme.AiMusicTheme
import com.aimusic.player.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

/**
 * 系统状态栏 / 导航栏图标的明暗控制。
 *
 * 全局主题只决定「底色深浅」这一层基线；播放页、MV 页这类永远是沉浸深色的页面
 * 在进入时用 [pushLightIcons] 临时把图标压成浅色（白色），退出时 [popLightIcons]
 * 还原到基线，所以亮色主题下进播放页也不会出现「黑图标看不见」。
 */
@Stable
class SystemBarController internal constructor(private val window: Window) {

    /** 基线：全局主题是不是深色底（深色底 → 图标用浅色） */
    private var baseDarkBackground: Boolean = true

    /** 沉浸深色页的进入次数（页面重叠时不会提前还原） */
    private var lightIconRequests: Int = 0

    internal fun setBaseDarkBackground(darkBackground: Boolean) {
        baseDarkBackground = darkBackground
        sync()
    }

    /** 进入沉浸深色页：图标必须是浅色 */
    fun pushLightIcons() {
        lightIconRequests++
        sync()
    }

    /** 离开沉浸深色页：还原到全局基线 */
    fun popLightIcons() {
        if (lightIconRequests > 0) lightIconRequests--
        sync()
    }

    private fun sync() {
        val darkBackground = baseDarkBackground || lightIconRequests > 0
        val controller = WindowCompat.getInsetsController(window, window.decorView) ?: return
        // darkBackground=true 表示底是深的，图标要浅（isAppearanceLight*Bars=false）
        controller.isAppearanceLightStatusBars = !darkBackground
        controller.isAppearanceLightNavigationBars = !darkBackground
    }
}

/** 供播放页 / MV 页临时改写系统栏图标明暗；未提供时（如预览）为空实现 */
val LocalSystemBarController = staticCompositionLocalOf<SystemBarController?> { null }

/**
 * 当前播放歌曲的封面主色，只在强调色选「跟随封面」时才算，避免白白解码封面。
 */
@Composable
private fun rememberDynamicAccent(
    viewModel: PlaybackViewModel,
    enabled: Boolean,
): UiColor? {
    if (!enabled) return null
    val songFlow = remember(viewModel) {
        viewModel.state.map { it.currentSong }.distinctUntilChanged()
    }
    val song by songFlow.collectAsStateWithLifecycle(initialValue = viewModel.state.value.currentSong)
    val art = rememberAlbumArt(song)
    return rememberAmbientColor(art)
}

/**
 * 外观三件套的快照：合并成一条流推送，避免导入配置时出现「新主题 + 旧强调色」的中间帧。
 */
private data class AppearanceSnapshot(
    val themeMode: String,
    val accentColor: String,
    val playerStyle: String,
)

class MainActivity : ComponentActivity() {

    /**
     * 「下载完成」通知点进来的标记。launchMode 是 singleTask，
     * 二次进入走 onNewIntent，所以用 StateFlow 而不是读一次 intent。
     */
    private val openDownloads = MutableStateFlow(false)

    /** 全局唯一的播放 ViewModel：主题层的「跟随封面强调色」和主界面共用同一份 */
    private val playbackViewModel: PlaybackViewModel by viewModels()

    private lateinit var systemBars: SystemBarController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openDownloads.value = intent?.getBooleanExtra(DownloadNotifier.EXTRA_OPEN_DOWNLOADS, false) == true

        systemBars = SystemBarController(window)

        val settings = SettingsRepository.get(this)
        // 首帧就要用正确的主题（否则亮色用户会先闪一下深色），
        // 所以这里同步读一次已经落盘的偏好；之后由 Compose 侧持续收集。
        fun <T> initial(flow: kotlinx.coroutines.flow.Flow<T>, fallback: T): T =
            runCatching { runBlocking { flow.first() } }.getOrDefault(fallback)

        val initialThemeKey = initial(settings.themeMode, ThemeMode.DARK.name)
        val initialAccentKey = initial(settings.accentColor, AccentColor.NCM_RED.name)
        val initialStyleKey = initial(settings.playerStyle, PlayerStyle.VINYL.name)

        val initialDark = ThemeMode.fromKey(initialThemeKey).resolveDark(systemDarkNow())
        applySystemBarStyle(initialDark)
        systemBars.setBaseDarkBackground(initialDark)
        // 让窗口自身的底色跟随主题，避免亮色用户在过渡动画里看到深色底
        window.setBackgroundDrawable(
            ColorDrawable(ThemeMode.fromKey(initialThemeKey).windowBackgroundColor(initialDark)),
        )

        setContent {
            // 三条 Flow 合并成一份「外观快照」：导入配置时 theme_mode / accent_color /
            // player_style 是依次落盘的，分开收集会中间闪出一帧「新主题 + 旧强调色」的混合状态。
            val appearanceFlow = remember(settings) {
                combine(
                    settings.themeMode,
                    settings.accentColor,
                    settings.playerStyle,
                ) { theme, accent, style -> AppearanceSnapshot(theme, accent, style) }
            }
            val appearance by appearanceFlow.collectAsStateWithLifecycle(
                initialValue = AppearanceSnapshot(initialThemeKey, initialAccentKey, initialStyleKey),
            )

            val mode = ThemeMode.fromKey(appearance.themeMode)
            val accent = AccentColor.fromKey(appearance.accentColor)
            val playerStyle = PlayerStyle.fromKey(appearance.playerStyle)
            // 跟随系统时，系统切换深浅色也要重新配一次系统栏与窗口底色
            val dark = mode.resolveDark(isSystemInDarkTheme())
            LaunchedEffect(dark, mode) {
                applySystemBarStyle(dark)
                systemBars.setBaseDarkBackground(dark)
                window.setBackgroundDrawable(ColorDrawable(mode.windowBackgroundColor(dark)))
            }

            val dynamicAccent = rememberDynamicAccent(playbackViewModel, accent == AccentColor.DYNAMIC)
            CompositionLocalProvider(LocalSystemBarController provides systemBars) {
                AiMusicTheme(
                    mode = mode,
                    accentColor = accent,
                    dynamicAccent = dynamicAccent,
                    playerStyle = playerStyle,
                ) {
                    MainScreen(openDownloads = openDownloads)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(DownloadNotifier.EXTRA_OPEN_DOWNLOADS, false)) {
            openDownloads.value = true
        }
    }

    /** 现在是深色底（icon 用浅色）还是浅色底（icon 用深色） */
    private fun systemDarkNow(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun applySystemBarStyle(darkBackground: Boolean) {
        val statusBar = if (darkBackground) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        val navigationBar = if (darkBackground) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = statusBar, navigationBarStyle = navigationBar)
    }
}

/** 窗口兜底底色（只在 Compose 首帧之前可见），跟随主题档位与解析后的深浅 */
private fun ThemeMode.windowBackgroundColor(dark: Boolean): Int = when {
    this == ThemeMode.OLED -> 0xFF000000.toInt()
    dark -> 0xFF0E0E10.toInt()
    else -> 0xFFF6F6F8.toInt()
}
