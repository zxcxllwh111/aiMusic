package com.aimusic.player.data.repository

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.aimusic.player.MainActivity
import com.aimusic.player.R
import com.aimusic.player.data.remote.SongCandidate

/**
 * 下载完成的系统通知：点一下直接进「下载管理」页。
 *
 * 通知发不出去（用户关了权限/通知）时静默跳过——下载本身已经完成，
 * 不该因为发不出通知而报错打断流程，所以这里所有调用都包了 runCatching。
 */
object DownloadNotifier {

    /** 点通知进 app 时带的标记，MainActivity 读它来决定打开哪一页 */
    const val EXTRA_OPEN_DOWNLOADS = "extra_open_downloads"

    private const val CHANNEL_ID = "downloads"
    private const val CHANNEL_NAME = "下载"

    fun notifyDone(context: Context, candidate: SongCandidate) {
        runCatching {
            ensureChannel(context)
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_OPEN_DOWNLOADS, true)
            }
            val pending = PendingIntent.getActivity(
                context,
                REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_music)
                .setContentTitle("下载完成")
                .setContentText("${candidate.name} - ${candidate.artist}")
                .setContentIntent(pending)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            // 每首歌一条（用 key 的 hash 当 id），连下几首不会被后一条顶掉
            val id = "${candidate.source.name}_${candidate.id}".hashCode()
            NotificationManagerCompat.from(context).notify(id, notification)
        }
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = "在线下载完成后的提醒" },
        )
    }

    private const val REQUEST_CODE = 2001
}
