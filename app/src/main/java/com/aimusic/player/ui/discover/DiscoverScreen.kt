package com.aimusic.player.ui.discover

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aimusic.player.ui.player.LocalMiniPlayerHeight
import com.aimusic.player.ui.settings.SettingsFooter
import com.aimusic.player.ui.settings.SettingsSpacer
import com.aimusic.player.ui.theme.AppBorder
import com.aimusic.player.ui.theme.AppSurfaceHigh
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary

/**
 * 「发现」Tab：把在线能力（搜索 / 排行榜 / 歌单广场 / MV）收到一页里。
 *
 * 这些入口原先挤在首页标题栏的四个图标上，图标本身说不清用途，位置也抢了本地曲库的地盘；
 * 集中成一页之后，首页标题栏只留设置，本地曲库那一栏也不再塞「在线搜索」按钮。
 *
 * 视觉：搜索是这一页最高频的入口，留成整宽卡片；另外四项做成 2×2 的彩色微渐变磁贴，
 * 每块带一个大水印图标。这样和设置页那种"一行一个开关"的列表明确区分开。
 */
@Composable
fun DiscoverTab(
    onOpenOnlineSearch: () -> Unit,
    onOpenRanking: () -> Unit,
    onOpenPlaza: () -> Unit,
    onOpenMv: () -> Unit,
    onOpenRemovedMusic: () -> Unit,
) {
    // fillMaxSize 是必需的：pager 的页面槽位会把内容居中，不撑满时整页会垂直居中、顶部多出一大块空白
    // 底部同时让出迷你条：最下面的说明文字不能被浮动卡遮住
    val miniHeight = LocalMiniPlayerHeight.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp, bottom = 24.dp + miniHeight),
    ) {
        // 搜索是这一页最高频的入口，做成卡片而不是磁贴，视觉上先于其它四项
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = AppSurfaceHigh,
            border = BorderStroke(1.dp, AppBorder),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenOnlineSearch),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = RoundedCornerShape(14.dp), color = NcmRed.copy(alpha = 0.14f)) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = NcmRed,
                            modifier = Modifier
                                .padding(9.dp)
                                .size(22.dp),
                        )
                    }
                    Spacer(modifier = Modifier.size(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "搜索在线歌曲",
                            color = TextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "五个平台一起搜，点开即可试听",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = TextSecondary,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 2×2 磁贴：第一行排行榜 / 歌单广场，第二行 MV / 下架音乐
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DiscoverTile(
                icon = Icons.Default.Leaderboard,
                title = "排行榜",
                subtitle = "QQ 官方榜 30 个",
                gradient = TileGradients.rank,
                onClick = onOpenRanking,
                modifier = Modifier.weight(1f),
            )
            DiscoverTile(
                icon = Icons.Default.QueueMusic,
                title = "歌单广场",
                subtitle = "分类刷歌单",
                gradient = TileGradients.playlist,
                onClick = onOpenPlaza,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DiscoverTile(
                icon = Icons.Default.Movie,
                title = "MV",
                subtitle = "推荐与搜索，最高 1080P",
                gradient = TileGradients.mv,
                onClick = onOpenMv,
                modifier = Modifier.weight(1f),
            )
            DiscoverTile(
                icon = Icons.Default.CloudDownload,
                title = "下架音乐",
                subtitle = "网盘分享直链",
                gradient = TileGradients.removed,
                onClick = onOpenRemovedMusic,
                modifier = Modifier.weight(1f),
            )
        }

        SettingsSpacer(16)
        SettingsFooter("在线内容都走公开接口，不需要登录；解析不出直链时可到设置里换线路或音源。")
    }
}

/** 四块磁贴的渐变（都是深色调到浅色调，保证白字在上面够清楚） */
private object TileGradients {
    val rank = listOf(Color(0xFFFF5F68), Color(0xFF8C1F2C))
    val playlist = listOf(Color(0xFF4F93F5), Color(0xFF1B3D7D))
    val mv = listOf(Color(0xFFA184F5), Color(0xFF3D2A78))
    val removed = listOf(Color(0xFF39BF90), Color(0xFF135144))
}

/**
 * 发现页磁贴：微渐变底 + 右下角大水印图标 + 左下角标题/副标题。
 * 水印只做氛围，压在角落并向右下溢出一点，避免被当成可点的图标。
 */
@Composable
private fun DiscoverTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    gradient: List<Color>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .aspectRatio(1.1f)
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(gradient))
            .clickable(onClick = onClick),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.16f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 12.dp, y = 12.dp)
                .size(84.dp),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(14.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
