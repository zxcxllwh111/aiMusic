package com.aimusic.player.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aimusic.player.ui.components.SectionCard
import com.aimusic.player.ui.components.SectionTitle
import com.aimusic.player.ui.theme.AppBorder
import com.aimusic.player.ui.theme.AppSurface
import com.aimusic.player.ui.theme.AppSurfaceHigh
import com.aimusic.player.ui.theme.AccentOnPrimary
import com.aimusic.player.ui.theme.DividerColor
import com.aimusic.player.ui.theme.NcmRed
import com.aimusic.player.ui.theme.NcmRedSoft
import com.aimusic.player.ui.theme.TextPrimary
import com.aimusic.player.ui.theme.TextSecondary
import com.aimusic.player.ui.theme.TextTertiary

/**
 * 设置页的统一骨架与行样式。
 *
 * 之前的设置页是「一堆 16dp 内边距的 Column 直接摞在一起」，每一段都靠一句说明硬撑起可读性，
 * 结果一眼扫下去只有密密麻麻的文字。现在统一成：
 * **分组标题 → 卡片 → 每行 = 图标 + 标题 + 说明 + 当前值 + 箭头**。
 * 当前值（[SettingsRow.value]）是关键：不进二级页面也能知道这一项现在是什么。
 */

/** 状态色：可用 / 提醒 / 出错 / 中性 */
enum class SettingsTone { OK, WARN, ERROR, NEUTRAL }

/** 状态 -> 颜色（主题色是 CompositionLocal，必须从 @Composable 里取） */
@Composable
private fun toneColor(tone: SettingsTone): Color = when (tone) {
    SettingsTone.OK -> Color(0xFF3DDC84)
    SettingsTone.WARN -> Color(0xFFE0A33E)
    SettingsTone.ERROR -> NcmRed
    SettingsTone.NEUTRAL -> TextTertiary
}


/** 分组：可选的小标题 + 一张卡片，卡片内部用 [SettingsRowDivider] 分行 */
@Composable
fun SettingsGroup(
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (title != null) SectionTitle(text = title)
    SectionCard(content = content)
}

@Composable
fun SettingsRowDivider() {
    HorizontalDivider(color = DividerColor, modifier = Modifier.padding(start = 60.dp))
}

/**
 * 一行设置项。
 *
 * @param value 右侧的当前值（如「深色」「4/4 可用」），不传就只显示箭头
 */
@Composable
fun SettingsRow(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    value: String? = null,
    valueTone: SettingsTone = SettingsTone.NEUTRAL,
    iconTone: SettingsTone = SettingsTone.NEUTRAL,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIcon(icon, iconTone)
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = TextPrimary,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = TextSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (value != null) {
            Text(
                text = value,
                fontSize = 13.sp,
                color = toneColor(valueTone),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // 有副标题时把数值对齐到标题那一行，避免夹在两行文字中间
                modifier = Modifier
                    .align(if (subtitle != null) Alignment.Top else Alignment.CenterVertically)
                    .padding(start = 8.dp, top = if (subtitle != null) 3.dp else 0.dp),
            )
        }
        if (trailing != null) {
            trailing()
        } else if (onClick != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = TextTertiary,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(20.dp),
            )
        }
    }
}

/** 带开关的一行 */
@Composable
fun SettingsSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIcon(icon)
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = TextPrimary,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = TextSecondary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.padding(start = 8.dp),
            colors = SwitchDefaults.colors(checkedTrackColor = NcmRed),
        )
    }
}

/** 36dp 的圆角方形图标（比纯圆形更像"应用图标"，和卡片圆角呼应） */
@Composable
fun SettingsIcon(icon: ImageVector, tone: SettingsTone = SettingsTone.NEUTRAL) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .background(
                color = if (tone == SettingsTone.NEUTRAL) NcmRedSoft else toneColor(tone).copy(alpha = 0.14f),
                shape = RoundedCornerShape(11.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (tone == SettingsTone.NEUTRAL) NcmRed else toneColor(tone),
            modifier = Modifier.size(19.dp),
        )
    }
}

/** 说明卡：一段短文字 + 可选图标，用来替代原来的大段副标题 */
@Composable
fun SettingsNote(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tone: SettingsTone = SettingsTone.NEUTRAL,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .background(AppSurfaceHigh, RoundedCornerShape(12.dp))
            .border(1.dp, AppBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (tone == SettingsTone.NEUTRAL) TextTertiary else toneColor(tone),
                modifier = Modifier
                    .padding(top = 1.dp, end = 8.dp)
                    .size(15.dp),
            )
        }
        Text(
            text = text,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            color = TextSecondary,
        )
    }
}

/** 小圆点状态灯 */
@Composable
fun SettingsDot(tone: SettingsTone, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(8.dp)
            .background(toneColor(tone), CircleShape),
    )
}

/** 圆角标签（如「已启用」「4/4」「320ms」） */
@Composable
fun SettingsBadge(
    text: String,
    tone: SettingsTone = SettingsTone.NEUTRAL,
    modifier: Modifier = Modifier,
) {
    val color = if (tone == SettingsTone.NEUTRAL) TextSecondary else toneColor(tone)
    Box(
        modifier = modifier
            .background(color.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = color,
        )
    }
}

/** 横向排列的单选 chip 列表（主题 / 音质 / 排序都长这样，抽出来避免每处重写一遍配色） */
@Composable
fun <T> SettingsChips(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
) {
    val scroll = rememberScrollState()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (scrollable) Modifier.horizontalScroll(scroll) else Modifier)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                label = { Text(label(option), fontSize = 13.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = NcmRed,
                    selectedLabelColor = AccentOnPrimary,
                    labelColor = TextSecondary,
                    containerColor = AppSurface,
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = option == selected,
                    borderColor = AppBorder,
                    selectedBorderColor = NcmRed,
                ),
            )
        }
    }
}

/** chip 区块标题（卡片内的小标题） */
@Composable
fun SettingsFieldLabel(text: String, hint: String? = null) {
    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
        Text(
            text = text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = TextPrimary,
        )
        if (hint != null) {
            Text(
                text = hint,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = TextSecondary,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
fun SettingsSpacer(height: Int = 16) {
    Spacer(modifier = Modifier.height(height.dp))
}

/** 页面底部说明（版本号 / 一句提示） */
@Composable
fun SettingsFooter(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        color = TextTertiary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 22.dp, bottom = 28.dp)
            .padding(horizontal = 8.dp),
    )
}
