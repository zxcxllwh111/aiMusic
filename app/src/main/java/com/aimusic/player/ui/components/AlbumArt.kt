package com.aimusic.player.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aimusic.player.data.local.LocalArtwork
import com.aimusic.player.data.local.Song
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.NcmRedLight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** 无封面时的红色渐变占位背景 */
val AlbumArtPlaceholder: Brush
    @Composable @ReadOnlyComposable get() = Brush.linearGradient(listOf(NcmRedLight, NcmRed))

private class ArtHolder(val bitmap: Bitmap?)

/** 缓存键带上目标像素尺寸：列表小图与播放页大图互不挤占 */
private data class ArtKey(val songId: Long, val targetPx: Int)

private val artCache = object : LruCache<ArtKey, ArtHolder>(12 * 1024 * 1024) {
    override fun sizeOf(key: ArtKey, value: ArtHolder): Int =
        value.bitmap?.byteCount?.coerceAtLeast(1) ?: 1
}

/** 封面变更通知：按 songId 自增，避免一首歌换封面让全界面所有封面重启加载 */
private val coverRevisions = MutableStateFlow<Map<Long, Int>>(emptyMap())

/**
 * 封面修订号（songId → 版本号，换一次封面 +1）。
 *
 * 播放服务订阅它：封面被换掉（自动匹配 / 手动匹配）后要把新封面重新写进媒体元数据，
 * 否则通知栏、锁屏、车机蓝牙拿到的还是上一张（甚至是默认图标）。
 */
val coverRevisionsFlow: StateFlow<Map<Long, Int>> get() = coverRevisions.asStateFlow()

fun notifyCoverChanged(songId: Long) {
    artCache.snapshot().keys
        .filter { it.songId == songId }
        .forEach { artCache.remove(it) }
    coverRevisions.update { it + (songId to ((it[songId] ?: 0) + 1)) }
}

private fun decodeArt(context: Context, uri: Uri, songId: Long, targetPx: Int): Bitmap? =
    LocalArtwork.decode(context, songId, uri, targetPx)

/**
 * 异步读取封面（应用内匹配 > 内嵌封面 > MediaStore 缩略图），无封面返回 null。
 * [targetSize] 为显示尺寸，用于按需解码；缺省按 512px 处理。
 */
@Composable
fun rememberAlbumArt(song: Song?, targetSize: Dp? = null): ImageBitmap? {
    val context = LocalContext.current
    val density = LocalDensity.current
    val songId = song?.id
    val targetPx = targetSize
        ?.let { with(density) { it.roundToPx() } }
        ?.coerceIn(96, 1024)
        ?: 512
    // 只订阅当前这首的封面版本号：别的歌换封面不会让它重启
    val revision by remember(songId) {
        coverRevisions.map { it[songId ?: -1L] ?: 0 }
    }.collectAsState(0)
    val state = produceState<ImageBitmap?>(
        initialValue = null,
        songId,
        song?.uri,
        targetPx,
        revision,
    ) {
        val id = songId ?: return@produceState
        val key = ArtKey(id, targetPx)
        val cached = artCache.get(key)
        if (cached != null) {
            value = cached.bitmap?.asImageBitmap()
            return@produceState
        }
        val uri = song.uri.takeIf { it.toString().isNotEmpty() }
        value = withContext(Dispatchers.IO) {
            val bitmap = uri?.let { decodeArt(context.applicationContext, it, id, targetPx) }
            // 在线试听曲目（负数 id）封面靠联网下载，一次失败别把"没有封面"缓存住
            if (bitmap != null || id >= 0L) artCache.put(key, ArtHolder(bitmap))
            bitmap?.asImageBitmap()
        }
    }
    return state.value
}

/** 封面淡入时长：足够短，列表滚动时不会看起来「卡了一下」 */
private const val COVER_FADE_IN_MS = 200

/**
 * 专辑封面：有内嵌封面显示封面，否则显示红色渐变 + 音符占位。
 *
 * 新解码出来的封面会淡入；命中内存缓存（列表上下滚动复用的常见情况）直接出图，不做动画。
 */
@Composable
fun AlbumArt(
    song: Song?,
    size: Dp,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    showPlaceholderIcon: Boolean = true,
) {
    val art = rememberAlbumArt(song, size)
    val density = LocalDensity.current
    // 首帧就命中缓存 → 直接显示；否则等解码完再淡入
    val cachedHit = remember(song?.id, size, density) {
        val px = with(density) { size.roundToPx() }.coerceIn(96, 1024)
        song?.id?.let { artCache.get(ArtKey(it, px))?.bitmap != null } ?: false
    }
    val alpha = remember(song?.id, cachedHit) { Animatable(if (cachedHit) 1f else 0f) }
    LaunchedEffect(art) {
        if (art != null && alpha.value < 1f) {
            alpha.animateTo(1f, tween(durationMillis = COVER_FADE_IN_MS))
        }
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(AlbumArtPlaceholder),
        contentAlignment = Alignment.Center,
    ) {
        if (art != null) {
            Image(
                bitmap = art,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { this.alpha = alpha.value },
            )
        } else if (showPlaceholderIcon) {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.92f),
                modifier = Modifier.size(size * 0.42f),
            )
        }
    }
}
