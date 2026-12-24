package com.aimusic.player.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aimusic.player.data.local.Song
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary

/**
 * 网易云风歌曲行：封面 + 标题 + 歌手 + 时长，支持多选与长按。
 * 专辑名不在这里展示（只在「匹配信息」里查看/修改）
 *
 * [leading] 不为空时替代封面位置（分类排序模式用来放名次徽标）
 *
 * [nowPlaying] 这一行是当前播放的歌：歌名变红并在末尾带一个波形徽标；
 * [playing] 表示它此刻是否真的在出声（暂停时波形转灰）。两者分开是因为
 * "当前这首歌"和"正在出声"在暂停后并不一致。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongRow(
    song: Song,
    modifier: Modifier = Modifier,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    nowPlaying: Boolean = false,
    playing: Boolean = false,
    /**
     * 行尾红心。[liked] 不为 null 时显示：true = 已喜欢。
     * 与 [trailing] 同时存在时，红心排在 trailing 前面。
     */
    liked: Boolean? = null,
    onToggleLiked: (() -> Unit)? = null,
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {},
    trailing: (@Composable () -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    /**
     * 行自身的点按/长按开关。排序模式下行内没有点击行为，
     * 关掉它整行就不会跟行尾的拖拽手柄抢手势（长按会把手势吃掉，表现为"拖不动、只有长按"）
     */
    rowClickable: Boolean = true,
) {
    val haptic = LocalHapticFeedback.current
    // 点红心：先缩一下再弹回来
    val likeScale by animateFloatAsState(
        targetValue = if (liked == true) 1f else 0.86f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMediumLow),
        label = "songRowLikeScale",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(if (selected && selectionMode) NcmRed.copy(alpha = 0.10f) else androidx.compose.ui.graphics.Color.Transparent)
            .combinedClickable(
                enabled = rowClickable,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectionMode) {
            Icon(
                imageVector = if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                contentDescription = if (selected) "已选" else "未选",
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
        } else if (leading != null) {
            leading()
            Spacer(modifier = Modifier.width(12.dp))
        } else {
            AlbumArt(song = song, size = 56.dp, shape = RoundedCornerShape(12.dp))
            Spacer(modifier = Modifier.width(12.dp))
        }

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = song.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (nowPlaying) NcmRed else TextPrimary,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (nowPlaying) {
                    Spacer(modifier = Modifier.width(6.dp))
                    NowPlayingIndicator(
                        active = playing,
                        color = NcmRed,
                        barWidth = 2.dp,
                        height = 13.dp,
                    )
                }
            }
            Spacer(modifier = Modifier.height(3.dp))
            // 专辑名不在这里显示：只在「匹配信息」里查看，避免车机/列表把他当歌名来源
            Text(
                text = song.artist.ifBlank { "未知歌手" },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 12.sp,
                color = TextSecondary,
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        if (liked != null && onToggleLiked != null) {
            IconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onToggleLiked()
                },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = if (liked) "取消喜欢" else "喜欢",
                    tint = if (liked) NcmRed else TextTertiary,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer {
                            scaleX = likeScale
                            scaleY = likeScale
                        },
                )
            }
        }

        if (trailing != null) {
            trailing()
        } else {
            Text(
                text = formatDuration(song.durationMs),
                fontSize = 12.sp,
                color = TextTertiary,
            )
        }
    }
}
