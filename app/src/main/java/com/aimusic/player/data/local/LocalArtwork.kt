package com.aimusic.player.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import com.aimusic.player.data.remote.RemoteTracks
import com.aimusic.player.data.repository.CoverRepository
import java.io.File

/**
 * 本地封面来源读取：应用内匹配 > 文件内嵌 > MediaStore 缩略图
 *
 * 抽到这里是为了让数据层（自动匹配）也能判断「这首歌到底有没有封面」，
 * UI 层（AlbumArt）与本文件共用同一套优先级。
 */
object LocalArtwork {

    /** 应用内匹配下载的封面文件（可能不存在，需自行判断 exists） */
    fun localizedFile(context: Context, songId: Long): File =
        File(context.filesDir, "covers/$songId.jpg")

    /**
     * 是否已有任意来源的封面（应用内匹配 / 内嵌 / 系统缩略图）。
     * 用于避免自动匹配覆盖文件里本来就正确的内嵌封面。
     */
    fun hasAnyCover(context: Context, songId: Long, uri: Uri?): Boolean {
        val ctx = context.applicationContext
        if (localizedFile(ctx, songId).exists()) return true
        if (uri == null) return false
        return embeddedPicture(ctx, uri) != null || thumbnail(ctx, uri, 512) != null
    }

    /** 按优先级解码封面，全部缺失返回 null。target 为目标像素边长（列表小图可传小值） */
    fun decode(context: Context, songId: Long, uri: Uri, target: Int = 512): Bitmap? {
        val px = target.coerceIn(96, 1024)
        localized(context, songId, px)?.let { return it }
        // 在线试听：先按候选自带的封面地址下载到本地（按稳定 id 缓存），
        // 不再拿 http 直链去跑 MediaMetadataRetriever——那要边下边解析，又慢又经常失败
        if (songId < 0L) {
            val coverUrl = RemoteTracks.candidateOf(songId)?.coverUrl
            if (!coverUrl.isNullOrBlank() &&
                CoverRepository.get(context).downloadCoverBlocking(songId, coverUrl)
            ) {
                localized(context, songId, px)?.let { return it }
            }
            if (uri.scheme == "http" || uri.scheme == "https") {
                return embedded(context, uri, px)
            }
        }
        embedded(context, uri, px)?.let { return it }
        return thumbnail(context, uri, px)
    }

    /**
     * 车机 / 通知栏 / 锁屏用的封面字节（JPEG）。
     *
     * MediaSession 的元数据只能带「URI」或「字节数组」两种封面，而蓝牙车机只认位图数据，
     * URI 它解析不了，所以这里统一压成 JPEG 字节交给 `MediaMetadata.setArtworkData`。
     * 这份数据要跟着 MediaItem 走 Binder（上限约 1MB），所以最长边压到 [MAX_ARTWORK_DIM]
     * 以内、超过 [MAX_ARTWORK_BYTES] 再降一档重压。
     */
    fun artworkBytes(context: Context, songId: Long, uri: Uri): ByteArray? {
        val ctx = context.applicationContext
        val bitmap = decode(ctx, songId, uri, MAX_ARTWORK_DIM) ?: return null
        return try {
            var dim = MAX_ARTWORK_DIM
            var quality = 88
            var bytes = compress(bitmap, dim, quality)
            while (bytes != null && bytes.size > MAX_ARTWORK_BYTES && dim > 128) {
                dim /= 2
                quality = (quality - 8).coerceAtLeast(60)
                bytes = compress(bitmap, dim, quality)
            }
            bytes
        } finally {
            bitmap.recycle()
        }
    }

    private const val MAX_ARTWORK_DIM = 512
    private const val MAX_ARTWORK_BYTES = 256 * 1024

    private fun compress(bitmap: Bitmap, maxDim: Int, quality: Int): ByteArray? = try {
        val maxSide = maxOf(bitmap.width, bitmap.height)
        val scaled = if (maxSide > maxDim) {
            val scale = maxDim.toFloat() / maxSide
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            null
        }
        java.io.ByteArrayOutputStream().use { out ->
            (scaled ?: bitmap).compress(Bitmap.CompressFormat.JPEG, quality, out)
            scaled?.recycle()
            out.toByteArray()
        }
    } catch (_: Exception) {
        null
    }

    /** 应用内已匹配下载的封面 */
    private fun localized(context: Context, songId: Long, target: Int): Bitmap? {
        val file = localizedFile(context, songId)
        if (!file.exists()) return null
        return try {
            BitmapFactory.decodeFile(file.absolutePath)?.let { scaleBitmap(it, target) }
        } catch (_: Exception) {
            null
        }
    }

    /** 读取文件内嵌封面（仅探测有无） */
    private fun embeddedPicture(context: Context, uri: Uri): ByteArray? {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(context, uri)
            mmr.embeddedPicture
        } catch (_: Exception) {
            null
        } finally {
            runCatching { mmr.release() }
        }
    }

    /** 读取文件内嵌封面 */
    private fun embedded(context: Context, uri: Uri, target: Int): Bitmap? {
        val bytes = embeddedPicture(context, uri) ?: return null
        return decodeScaled(bytes, target)
    }

    /** 内嵌封面缺失时，退回 MediaStore 缩略图（部分机型可从专辑图缓存取到） */
    private fun thumbnail(context: Context, uri: Uri, target: Int): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        // 请求尺寸不能小于占位图标过滤阈值，否则会把正常封面误判为占位图
        val px = target.coerceAtLeast(128)
        return try {
            val bitmap = context.contentResolver.loadThumbnail(uri, Size(px, px), null)
            // 过滤系统默认的小图标，避免把占位图当封面
            if (bitmap.width < 100 || bitmap.height < 100) {
                bitmap.recycle()
                null
            } else {
                bitmap
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun scaleBitmap(bitmap: Bitmap, target: Int): Bitmap {
        val maxDim = maxOf(bitmap.width, bitmap.height)
        if (maxDim <= target * 2) return bitmap
        val scale = target.toFloat() / maxDim
        val scaled = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true,
        )
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    private fun decodeScaled(bytes: ByteArray, target: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        while (maxDim / (sample * 2) >= target) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        val scale = target.toFloat() / maxOf(bitmap.width, bitmap.height)
        if (scale >= 1f) return bitmap
        val scaled = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true,
        )
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }
}
