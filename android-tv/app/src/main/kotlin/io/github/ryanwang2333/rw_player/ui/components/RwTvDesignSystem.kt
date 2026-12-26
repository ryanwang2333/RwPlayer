package io.github.ryanwang2333.rw_player.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.RwTvRadii

/**
 * 全站唯一聚焦与交互语法（1:1 对齐播放器 `PlaybackIconPillButton` 实测方案）：
 *
 * - **常态**：半透明深炭黑底 `0xB3191B23` + `1.dp` `0x26FFFFFF` 细描边 + `#E1E2ED` 字；
 * - **激活 / 选中态**：柔和雾蓝半透明底 `#B4C5FF @ 22%` + `1.dp` `#B4C5FF @ 55%` 细描边 + `#E1E2ED` 字；
 * - **聚焦态（全站唯一）**：冷银灰实心底 `#C3C6D7` + 深炭黑字 `#0C0E16` + `2.dp` 纯白框 `Color.White`；
 * - 卡片（海报卡）：聚焦 `2.dp` 纯白框 + `1.04f` 缩放。
 */
object RwTvFocusTokens {
    val REST_BG: Color = Color(0xB3191B23)
    val REST_BORDER: Color = Color(0x26FFFFFF)
    val REST_INK: Color = RwTvColors.OnSurface // #E1E2ED

    val ACTIVE_ACCENT: Color = RwTvColors.Primary // #B4C5FF
    val ACTIVE_BG: Color = ACTIVE_ACCENT.copy(alpha = 0.22f)
    val ACTIVE_BORDER: Color = ACTIVE_ACCENT.copy(alpha = 0.55f)

    val FOCUSED_BG: Color = RwTvColors.OnSurfaceVariant // #C3C6D7（同播放器「音轨」聚焦底）
    val FOCUSED_INK: Color = RwTvColors.SurfaceLowest // #0C0E16
    val FOCUSED_BORDER: Color = Color.White

    val FOCUS_BORDER_WIDTH: Dp = 2.dp
    val REST_BORDER_WIDTH: Dp = 1.dp

    const val SCALE_CONTROL = 1.05f
    const val SCALE_CARD = 1.04f
    const val SCALE_ROW = 1.00f
}

enum class RwTvButtonStyle {
    /** 主要操作（同播放器播放中「暂停」激活态）：柔和雾蓝半透明底 + 柔蓝细框。 */
    PRIMARY,

    /** 次要操作（同播放器「音轨/字幕/统计」常态）：深炭半透明底 + 微白细框。 */
    SECONDARY,

    /** 危险操作（清空/停止等）：柔和红底边提示，聚焦仍严格统一冷银灰 + 白框。 */
    DESTRUCTIVE,
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RwTvButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: RwTvButtonStyle = RwTvButtonStyle.SECONDARY,
    enabled: Boolean = true,
) {
    val bg = when (style) {
        RwTvButtonStyle.PRIMARY -> RwTvFocusTokens.ACTIVE_BG
        RwTvButtonStyle.SECONDARY -> RwTvFocusTokens.REST_BG
        RwTvButtonStyle.DESTRUCTIVE -> RwTvColors.ErrorStrong.copy(alpha = 0.16f)
    }
    val restBorderColor = when (style) {
        RwTvButtonStyle.PRIMARY -> RwTvFocusTokens.ACTIVE_BORDER
        RwTvButtonStyle.SECONDARY -> RwTvFocusTokens.REST_BORDER
        RwTvButtonStyle.DESTRUCTIVE -> RwTvColors.ErrorStrong.copy(alpha = 0.45f)
    }
    val fg = when (style) {
        RwTvButtonStyle.DESTRUCTIVE -> RwTvColors.Error
        else -> RwTvFocusTokens.REST_INK
    }

    val shape = RoundedCornerShape(RwTvRadii.PILL.dp)
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(36.dp),
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = bg,
            focusedContainerColor = RwTvFocusTokens.FOCUSED_BG,
            contentColor = fg,
            focusedContentColor = RwTvFocusTokens.FOCUSED_INK,
            disabledContainerColor = RwTvColors.SurfaceLow,
            disabledContentColor = RwTvColors.TextMuted,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(border = BorderStroke(RwTvFocusTokens.REST_BORDER_WIDTH, restBorderColor), shape = shape),
            focusedBorder = Border(border = BorderStroke(RwTvFocusTokens.FOCUS_BORDER_WIDTH, RwTvFocusTokens.FOCUSED_BORDER), shape = shape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = RwTvFocusTokens.SCALE_CONTROL),
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 全站唯一筛选 / 选季 / 分段胶囊（1:1 对齐播放器 `PlaybackIconPillButton`）。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RwTvChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = if (selected) RwTvFocusTokens.ACTIVE_BG else RwTvFocusTokens.REST_BG
    val restBorder = if (selected) RwTvFocusTokens.ACTIVE_BORDER else RwTvFocusTokens.REST_BORDER
    val shape = RoundedCornerShape(RwTvRadii.PILL.dp)

    Surface(
        onClick = onClick,
        modifier = modifier.height(32.dp),
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = bg,
            focusedContainerColor = RwTvFocusTokens.FOCUSED_BG,
            contentColor = RwTvFocusTokens.REST_INK,
            focusedContentColor = RwTvFocusTokens.FOCUSED_INK,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(border = BorderStroke(RwTvFocusTokens.REST_BORDER_WIDTH, restBorder), shape = shape),
            focusedBorder = Border(border = BorderStroke(RwTvFocusTokens.FOCUS_BORDER_WIDTH, RwTvFocusTokens.FOCUSED_BORDER), shape = shape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = RwTvFocusTokens.SCALE_CONTROL),
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

/**
 * 全站唯一卡片交互容器（2:3 海报卡 / 紧凑分集方格共用）。
 * 分集方格（`invertOnFocus = true`）聚焦时同按钮一样反转为冷银灰 `#C3C6D7` + 深黑字 + `2.dp` 白框；
 * 海报卡（`invertOnFocus = false`）保留原图不被蒙灰，仅亮起 `2.dp` 纯白框 + `1.04f` 缩放。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RwTvCardSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(RwTvRadii.LG.dp),
    containerColor: Color = RwTvFocusTokens.REST_BG,
    invertOnFocus: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = containerColor,
            focusedContainerColor = if (invertOnFocus) RwTvFocusTokens.FOCUSED_BG else containerColor,
            contentColor = RwTvFocusTokens.REST_INK,
            focusedContentColor = if (invertOnFocus) RwTvFocusTokens.FOCUSED_INK else Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(border = BorderStroke(RwTvFocusTokens.REST_BORDER_WIDTH, RwTvFocusTokens.REST_BORDER), shape = shape),
            focusedBorder = Border(border = BorderStroke(RwTvFocusTokens.FOCUS_BORDER_WIDTH, RwTvFocusTokens.FOCUSED_BORDER), shape = shape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = if (invertOnFocus) RwTvFocusTokens.SCALE_CONTROL else RwTvFocusTokens.SCALE_CARD),
        content = content,
    )
}

/**
 * 全站唯一列表行容器（侧边栏项 / 音乐曲目行 / 设置输入框行共用）：
 * 选中态柔雾蓝 `#B4C5FF @ 22%` + `55%` 柔蓝细框；聚焦态反转为冷银灰 `#C3C6D7` + 深炭黑字 `#0C0E16` + `2.dp` 白框。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RwTvListRowSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    unselectedContainerColor: Color = Color.Transparent,
    selectedContainerColor: Color = RwTvFocusTokens.ACTIVE_BG,
    selectedBorderColor: Color = RwTvFocusTokens.ACTIVE_BORDER,
    shape: Shape = RoundedCornerShape(RwTvRadii.PILL.dp),
    content: @Composable BoxScope.() -> Unit,
) {
    val bg = if (selected) selectedContainerColor else unselectedContainerColor
    val restBorder = if (selected) selectedBorderColor else Color.Transparent

    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = bg,
            focusedContainerColor = RwTvFocusTokens.FOCUSED_BG,
            contentColor = RwTvFocusTokens.REST_INK,
            focusedContentColor = RwTvFocusTokens.FOCUSED_INK,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(border = BorderStroke(RwTvFocusTokens.REST_BORDER_WIDTH, restBorder), shape = shape),
            focusedBorder = Border(border = BorderStroke(RwTvFocusTokens.FOCUS_BORDER_WIDTH, RwTvFocusTokens.FOCUSED_BORDER), shape = shape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = RwTvFocusTokens.SCALE_ROW),
        content = content,
    )
}
