package com.aimusic.player.playback

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/**
 * MediaController 连接封装：
 * 通过 SessionToken 绑定 PlaybackService，供 UI 层控制播放
 */
class PlayerConnection(context: Context) {

    private val controllerFuture: ListenableFuture<MediaController>
    private val mainExecutor = ContextCompat.getMainExecutor(context.applicationContext)

    val controller: MediaController?
        get() = runCatching {
            if (controllerFuture.isDone) controllerFuture.get() else null
        }.getOrNull()

    init {
        val token = SessionToken(
            context.applicationContext,
            ComponentName(context.applicationContext, PlaybackService::class.java),
        )
        controllerFuture = MediaController.Builder(context.applicationContext, token).buildAsync()
    }

    /** controller 就绪后回调（在主线程）；连接失败时静默忽略，getter 返回 null */
    fun whenReady(onReady: (MediaController) -> Unit) {
        controllerFuture.addListener(
            {
                runCatching { controllerFuture.get() }
                    .onSuccess { onReady(it) }
            },
            mainExecutor,
        )
    }

    fun release() {
        MediaController.releaseFuture(controllerFuture)
    }
}
