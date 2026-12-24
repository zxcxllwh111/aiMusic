package com.aimusic.player.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

private val remoteImageCache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
}

@Volatile
private var imageClient: OkHttpClient? = null

/** 带磁盘缓存的共享客户端：在线封面冷启动后不必重新下载 */
private fun imageClient(context: Context): OkHttpClient {
    imageClient?.let { return it }
    return synchronized(RemoteImageLock) {
        imageClient ?: OkHttpClient.Builder()
            .cache(Cache(File(context.cacheDir, "remote_images"), 32L * 1024 * 1024))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
            .also { imageClient = it }
    }
}

private object RemoteImageLock

/** 相同 URL 的并发请求合并成一次下载 */
private val inFlight = ConcurrentHashMap<String, Deferred<Bitmap?>>()
private val imageScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private const val THUMB_SIZE = 160

/** 网络图片淡入时长，与新解码封面的 200ms 保持一致 */
private const val REMOTE_FADE_IN_MS = 200

private suspend fun fetchBytes(client: OkHttpClient, url: String): ByteArray? =
    suspendCancellableCoroutine { cont ->
        val call = client.newCall(Request.Builder().url(url).build())
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resume(null)
            }

            override fun onResponse(call: Call, response: Response) {
                val bytes = try {
                    if (response.isSuccessful) response.body.bytes() else null
                } catch (_: Exception) {
                    null
                } finally {
                    response.close()
                }
                if (cont.isActive) cont.resume(bytes)
            }
        })
    }

private suspend fun fetchAndDecode(client: OkHttpClient, url: String): Bitmap? {
    val bytes = fetchBytes(client, url) ?: return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, THUMB_SIZE)
        inPreferredConfig = Bitmap.Config.RGB_565
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

private fun requestImage(client: OkHttpClient, url: String): Deferred<Bitmap?> {
    inFlight[url]?.let { return it }
    val deferred = imageScope.async { fetchAndDecode(client, url) }
    val previous = inFlight.putIfAbsent(url, deferred)
    if (previous != null) {
        deferred.cancel()
        return previous
    }
    deferred.invokeOnCompletion { inFlight.remove(url, deferred) }
    return deferred
}

private fun sampleSize(width: Int, height: Int, target: Int): Int {
    if (width <= 0 || height <= 0) return 1
    var sample = 1
    while (width / sample > target * 2 || height / sample > target * 2) {
        sample *= 2
    }
    return sample
}

/** 异步加载网络图片（内存缓存 + 磁盘缓存 + 并发去重） */
@Composable
fun rememberRemoteImage(url: String?): ImageBitmap? {
    val context = LocalContext.current
    val state = produceState<ImageBitmap?>(initialValue = null, url) {
        if (url.isNullOrBlank()) return@produceState
        remoteImageCache.get(url)?.let {
            value = it.asImageBitmap()
            return@produceState
        }
        val bitmap = withContext(Dispatchers.IO) {
            requestImage(imageClient(context.applicationContext), url).await()
        } ?: return@produceState
        remoteImageCache.put(url, bitmap)
        value = bitmap.asImageBitmap()
    }
    return state.value
}

/**
 * 网络图片缩略图，失败或未加载时显示红色渐变占位。
 *
 * 默认是 [size] 见方的正方形（歌单/专辑封面）；给 [aspectRatio] 时改为撑满宽度并按比例裁切，
 * MV 封面那种 16:9 的图靠这个，不然硬塞进正方形会把画面裁得只剩半张脸。
 *
 * 新下载完成的图会 200ms 淡入；命中内存缓存直出，不重复做动画。
 */
@Composable
fun RemoteImage(
    url: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    aspectRatio: Float? = null,
) {
    val image = rememberRemoteImage(url)
    // 首帧就命中内存缓存（列表回滚复用）直接显示，新下载完的才淡入
    val cachedHit = remember(url) { url != null && remoteImageCache.get(url) != null }
    val alpha = remember(url, cachedHit) { Animatable(if (cachedHit) 1f else 0f) }
    LaunchedEffect(image) {
        if (image != null && alpha.value < 1f) {
            alpha.animateTo(1f, tween(durationMillis = REMOTE_FADE_IN_MS))
        }
    }
    val dimensionModifier = if (aspectRatio != null) {
        Modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
    } else {
        Modifier.size(size)
    }
    Box(
        modifier = modifier
            .then(dimensionModifier)
            .clip(shape)
            .background(AlbumArtPlaceholder),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { this.alpha = alpha.value },
            )
        } else {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.9f),
                modifier = Modifier.size(size * 0.4f),
            )
        }
    }
}
