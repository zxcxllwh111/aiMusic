package com.aimusic.player.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.aimusic.player.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Media3 后台播放服务：
 * ExoPlayer + MediaSession，Media3 自动生成 MediaStyle 通知与锁屏控制
 */
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var carLyricUpdater: CarLyricUpdater? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true, // handleAudioFocus
            )
            .setHandleAudioBecomingNoisy(true) // 拔耳机自动暂停
            .build()

        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        mediaSession = MediaSession.Builder(this, SkipAwarePlayer(player))
            .setSessionActivity(sessionActivityIntent)
            .setCallback(SessionCallback())
            .build()
        val session = mediaSession ?: return

        // 车载蓝牙歌词：默认关。开启后只改 title，大字位置逐句显示歌词，
        // artist / albumTitle 保留原值，不再像旧版那样一起被歌词覆盖。
        carLyricUpdater = CarLyricUpdater(this, session, serviceScope).also { it.attach() }
    }

    /**
     * 只放行本应用与受信任的系统控制器（车机/系统界面），
     * 避免任意第三方 App 绑定后完全控制播放、读取曲目元数据
     */
    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val pkg = controller.packageName
            val allowed = controller.isTrusted ||
                pkg == packageName ||
                pkg == "com.android.systemui" ||
                pkg == "android" ||
                pkg == "com.google.android.projection.gearhead"
            return if (allowed) {
                super.onConnect(session, controller)
            } else {
                MediaSession.ConnectionResult.reject()
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        carLyricUpdater?.release()
        carLyricUpdater = null
        serviceScope.cancel()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}
