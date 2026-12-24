package com.aimusic.player.ui.category

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aimusic.player.data.local.Song
import com.aimusic.player.ui.components.rememberAlbumArt
import com.aimusic.player.ui.theme.AppSurfaceHigh
import com.aimusic.player.ui.theme.isDarkTheme

/** 空分类封面的配色：同色系「亮起 - 主色 - 压深」三段 */
internal data class CoverPalette(val base: Color, val deep: Color)

/**
 * 按分类 id 在色相环上取色：黄金角（137.508°）散列保证**任意两个相邻分类的颜色相差约 137°**，
 * 分类多到十几个也不会像原来那 6 组固定色一样撞色。
 *
 * 只用 id（不看分类名）：改名不该让封面色跟着变。
 * 再用 `id % 3` 错开一点明度，避免只是"换成另一种同亮度的颜色"。
 */
internal fun categoryPalette(id: Long): CoverPalette {
    val hue = ((id.toDouble() * 137.508) % 360.0).let { if (it < 0) it + 360 else it }.toFloat()
    val lightShift = ((id % 3) - 1) * 0.035f
    return CoverPalette(
        base = Color.hsl(hue, 0.68f, (0.58f + lightShift).coerceIn(0.45f, 0.72f)),
        deep = Color.hsl(hue, 0.72f, (0.30f + lightShift).coerceIn(0.20f, 0.40f)),
    )
}

/**
 * 分类封面：0 首 → 分类色渐变；1 首 → 单张封面；≥2 首 → 2×2 拼贴（不足 4 张的格子留底色）
 *
 * 分类网格卡与详情页头图共用这一份，保证同一个分类在两处的封面一致。
 */
@Composable
internal fun CategoryCover(
    name: String,
    id: Long,
    songs: List<Song>,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val side = maxWidth
        when {
            songs.isEmpty() -> EmptyCategoryCover(
                palette = remember(id) { categoryPalette(id) },
                modifier = Modifier.fillMaxSize(),
            )

            songs.size == 1 -> CoverTile(
                song = songs[0],
                targetSize = side,
                modifier = Modifier.fillMaxSize(),
            )

            else -> Column(modifier = Modifier.fillMaxSize()) {
                Row(modifier = Modifier.weight(1f)) {
                    CoverTile(songs.getOrNull(0), side / 2, Modifier.weight(1f).fillMaxHeight())
                    CoverTile(songs.getOrNull(1), side / 2, Modifier.weight(1f).fillMaxHeight())
                }
                Row(modifier = Modifier.weight(1f)) {
                    CoverTile(songs.getOrNull(2), side / 2, Modifier.weight(1f).fillMaxHeight())
                    CoverTile(songs.getOrNull(3), side / 2, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }
}

/**
 * 空分类封面：线性深浅渐变打底 + 左上角光斑 + 右下角裁切的大音符当纹理。
 * 比"一整块纯渐变"更有体积感，也避免大片纯色显得廉价。
 */
@Composable
private fun EmptyCategoryCover(
    palette: CoverPalette,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        listOf(lerp(palette.base, Color.White, 0.16f), palette.base, palette.deep),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = 0.22f), Color.Transparent),
                        center = Offset(0f, 0f),
                        radius = constraints.maxWidth * 1.05f,
                    ),
                ),
        )
        Icon(
            imageVector = Icons.Default.MusicNote,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.18f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(maxWidth * 0.62f)
                // 往右下挪出画布外，靠父级的圆角裁剪出"纹理"而不是"图标"
                .offset(x = maxWidth * 0.14f, y = maxWidth * 0.14f),
        )
    }
}

/**
 * 拼贴里的一格。解码尺寸按格子大小给（整张 150dp → 每格 75dp），
 * 不会为了四宫格去解四张原图。
 */
@Composable
private fun CoverTile(
    song: Song?,
    targetSize: Dp,
    modifier: Modifier = Modifier,
) {
    val art = rememberAlbumArt(song, targetSize)
    val emptyTint = if (isDarkTheme) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.12f)
    Box(
        modifier = modifier.background(AppSurfaceHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (art != null) {
            Image(
                bitmap = art,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            // 这首歌没封面（或该格本就为空）时留个低对比音符，避免整格死黑
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                tint = emptyTint,
                modifier = Modifier.size(targetSize * 0.34f),
            )
        }
    }
}
