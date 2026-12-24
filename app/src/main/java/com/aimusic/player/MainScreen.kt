package com.aimusic.player

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.rememberNavController
import com.aimusic.player.playback.PlaybackViewModel
import com.aimusic.player.ui.components.AlbumArtPlaceholder
import com.aimusic.player.ui.library.LibraryViewModel
import com.aimusic.player.data.repository.SettingsRepository
import com.aimusic.player.ui.navigation.AppNavHost
import com.aimusic.player.ui.navigation.Routes
import com.aimusic.player.ui.onboarding.OnboardingScreen
import com.aimusic.player.ui.theme.AccentOnPrimary
import com.aimusic.player.ui.theme.AppBackground
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

/**
 * 音频读取权限：Android 13+ 为 READ_MEDIA_AUDIO，之前为 READ_EXTERNAL_STORAGE
 */
private val audioPermission: String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

/** Android 9 及以下下载写公共 Music 目录还需要写权限 */
private val writePermission: String? =
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        Manifest.permission.WRITE_EXTERNAL_STORAGE
    } else {
        null
    }

@Composable
fun MainScreen(
    openDownloads: MutableStateFlow<Boolean> = MutableStateFlow(false),
) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED,
        )
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPermission = granted
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    val writeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    LaunchedEffect(hasPermission) {
        if (!hasPermission) {
            launcher.launch(audioPermission)
        } else {
            writePermission?.let { permission ->
                if (ContextCompat.checkSelfPermission(context, permission) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    writeLauncher.launch(permission)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }

    // 从系统设置授权/撤销后返回时刷新权限状态
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasPermission = ContextCompat.checkSelfPermission(context, audioPermission) ==
            PackageManager.PERMISSION_GRANTED
    }

    // 首启引导：权限拿到、曲库还空着的时候先走三步引导（走完写标记，不再弹）。
    // 初次读取用同步值当初始态，避免老用户每次冷启动都闪一下引导。
    val settings = remember { SettingsRepository.get(context) }
    var onboardingDone by remember {
        mutableStateOf(
            runCatching { runBlocking { settings.onboardingDone.first() } }.getOrDefault(true),
        )
    }

    if (hasPermission && !onboardingDone) {
        OnboardingScreen(onDone = { onboardingDone = true })
    } else if (hasPermission) {
        val navController = rememberNavController()
        val playbackViewModel: PlaybackViewModel = viewModel()
        val libraryViewModel: LibraryViewModel = viewModel()

        // 「下载完成」通知点进来 → 直接落在下载管理页
        val wantsDownloads by openDownloads.collectAsStateWithLifecycle()
        LaunchedEffect(wantsDownloads) {
            if (wantsDownloads) {
                navController.navigate(Routes.DOWNLOADS)
                openDownloads.value = false
            }
        }

        // 播放失败等一次性错误通过 Toast 提示。
        // 只订阅 errorMessage（不是整份 state）：播放进度每 200ms 变一次，
        // 整份订阅会让整个主界面跟着重组。
        val errorFlow = remember(playbackViewModel) {
            playbackViewModel.state.map { it.errorMessage }.distinctUntilChanged()
        }
        val errorMessage by errorFlow.collectAsStateWithLifecycle(
            initialValue = playbackViewModel.state.value.errorMessage,
        )
        LaunchedEffect(errorMessage) {
            errorMessage?.let { message ->
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                playbackViewModel.consumeError()
            }
        }

        AppNavHost(
            navController = navController,
            playbackViewModel = playbackViewModel,
            libraryViewModel = libraryViewModel,
        )
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(AppBackground)
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .clip(CircleShape)
                    .background(AlbumArtPlaceholder),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.MusicNote,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(40.dp),
                )
            }
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = "需要音频读取权限",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary,
            )
            Text(
                text = "授予权限后即可扫描并播放设备中的本地音乐",
                fontSize = 13.sp,
                color = TextSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = { launcher.launch(audioPermission) },
                colors = ButtonDefaults.buttonColors(containerColor = NcmRed, contentColor = AccentOnPrimary),
            ) {
                Text("重新授权")
            }
        }
    }
}
