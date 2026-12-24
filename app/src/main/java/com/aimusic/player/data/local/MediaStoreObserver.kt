package com.aimusic.player.data.local

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/**
 * MediaStore 音频表的变化监听：别的 App、文件管理器、USB 拷贝进来的新歌都会触发。
 *
 * 只上报「有变化」这一件事，重新扫描由调用方来做——重扫时会带上设置里的目录白名单，
 * 口径和手动扫描完全一致（避免监听到范围外的目录反而把曲库撑大）。
 *
 * 系统在批量操作时会连续回调多次，这里做了防抖。
 */
object MediaStoreObserver {

    private const val DEBOUNCE_MS = 800L

    fun changes(context: Context): Flow<Unit> = callbackFlow {
        val appContext = context.applicationContext
        val handler = Handler(Looper.getMainLooper())
        var pending: Runnable? = null

        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                pending?.let { handler.removeCallbacks(it) }
                val job = Runnable { trySend(Unit) }
                pending = job
                handler.postDelayed(job, DEBOUNCE_MS)
            }
        }
        appContext.contentResolver.registerContentObserver(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            true,
            observer,
        )
        awaitClose {
            pending?.let { handler.removeCallbacks(it) }
            appContext.contentResolver.unregisterContentObserver(observer)
        }
    // 只关心「有变化」这一件事：收集端繁忙时的中间通知直接合并掉，别丢最后一次
    }.conflate()
}
