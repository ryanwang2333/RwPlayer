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
 * 全站唯一聚焦与交互语法（单一真相来源，对齐 Google Android TV JetStream / tv-material 规范）：
 *
 * - **唯一聚焦环**：`2.dp` 纯白 `#FFFFFF`（严禁各页面私自混用蓝紫框、`2.5.dp` 粗框或彩色反转底）；
 * - **唯一静态边框**：`1.dp` `RwTvColors.RimBorder`（`rgba(255,255,255,0.10)`）；
 * - **唯一缩放梯度**：卡片 `1.04f`、按钮/胶囊 `1.03f`、列表行/侧边栏 `1.00f`（不膨胀顶边）；
 * - **唯一激活态**：主按钮/选中胶囊统一为 `#E1E2ED` 白底 + `#12141E` 深炭字；列表行/侧边栏选中态统一为 `#282A32` 柔和底。
 */
object RwTvFocusTokens {
    val FOCUS_BORDER_WIDTH: Dp = 2.dp
    /** 全站唯一高对比聚焦环：与深炭黑底、彩色海报、纯白主按钮/选中胶囊均形成清晰反差，绝不撞色消失。 */
    val FOCUS_BORDER_COLOR: Color = Color(0xFF60A5FA)
    val FOCUS_BORDER_INSET: Dp = (-3).dp
    val REST_BORDER_WIDTH: Dp = 1.dp
    val REST_BORDER_COLOR: Color = RwTvColors.RimBorder

    const val SCALE_CARD = 1.04f
    const val SCALE_CONTROL = 1.03f
    const val SCALE_ROW = 1.00f
}

enum class RwTvButtonStyle {
    /** 主要操作：白底深字（每块区域最多 1 个）。 */
    PRIMARY,

    /** 次要操作：深炭底 + 微暗描边 + 白字。 */
    SECONDARY,

    /** 危险操作（清空/停止等）：深炭底 + 柔和红字，聚焦仍遵循唯一白框。 */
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
    val bg: Color
    val fg: Color
    val restBorderColor: Color
    when (style) {
        RwTvButtonStyle.PRIMARY -> {
            bg = RwTvColors.InverseSurface
            fg = RwTvColors.CinemaStageBg
            restBorderColor = Color.Transparent
        }
        RwTvButtonStyle.SECONDARY -> {
            bg = RwTvColors.SurfaceHigh.copy(alpha = 0.85f)
            fg = RwTvColors.OnSurface
            restBorderColor = RwTvColors.RimBorderStrong
        }
        RwTvButtonStyle.DESTRUCTIVE -> {
            bg = RwTvColors.SurfaceHigh.copy(alpha = 0.85f)
            fg = RwTvColors.Error
            restBorderColor = RwTvColors.ErrorStrong.copy(alpha = 0.35f)
        }
    }

    val shape = RoundedCornerShape(RwTvRadii.PILL.dp)
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(34.dp),
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = bg,
            focusedContainerColor = bg,
            contentColor = fg,
            focusedContentColor = fg,
            disabledContainerColor = RwTvColors.SurfaceLow,
            disabledContentColor = RwTvColors.TextMuted,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(border = BorderStroke(RwTvFocusTokens.REST_BORDER_WIDTH, restBorderColor), shape = shape),
            focusedBorder = Border(
                border = BorderStroke(RwTvFocusTokens.FOCUS_BORDER_WIDTH, RwTvFocusTokens.FOCUS_BORDER_COLOR),
                inset = RwTvFocusTokens.FOCUS_BORDER_INSET,
                shape = shape,
            ),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = RwTvFocusTokens.SCALE_CONTROL),
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = label,
                fontSize = 12.5.sp,
                fontWeight = if (style == RwTvButtonStyle.PRIMARY) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 全站唯一筛选 / 选季 / 分段胶囊（去除地区分段器套壳等异类样式）。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RwTvChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = if (selected) RwTvColors.InverseSurface else RwTvColors.SurfaceHigh.copy(alpha = 0.65f)
    val fg = if (selected) RwTvColors.CinemaStageBg else RwTvColors.OnSurfaceVariant
    val focusedFg = if (selected) RwTvColors.CinemaStageBg else Color.White
    val restBorder = if (selected) Color.Transparent else RwTvFocusTokens.REST_BORDER_COLOR
    val shape = RoundedCornerShape(RwTvRadii.PILL.dp)

    Surface(
        onClick = onClick,
        modifier = modifier.height(30.dp),
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = bg,
            focusedContainerColor = bg,
            contentColor = fg,
            focusedContentColor = focusedFg,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(border = BorderStroke(RwTvFocusTokens.REST_BORDER_WIDTH, restBorder), shape = shape),
            focusedBorder = Border(
                border = BorderStroke(RwTvFocusTokens.FOCUS_BORDER_WIDTH, RwTvFocusTokens.FOCUS_BORDER_COLOR),
                inset = RwTvFocusTokens.FOCUS_BORDER_INSET,
                shape = shape,
            ),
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
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

/**
 * 全站唯一卡片交互容器（2:3 海报卡 / 紧凑分集方格共用）。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RwTvCardSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(RwTvRadii.LG.dp),
    containerColor: Color = RwTvColors.SurfaceLow,
    content: @Composable BoxScope.() -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = containerColor,
            focusedContainerColor = containerColor,
            contentColor = RwTvColors.OnSurface,
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(border = BorderStroke(RwTvFocusTokens.REST_BORDER_WIDTH, RwTvFocusTokens.REST_BORDER_COLOR), shape = shape),
            focusedBorder = Border(border = BorderStroke(RwTvFocusTokens.FOCUS_BORDER_WIDTH, RwTvFocusTokens.FOCUS_BORDER_COLOR), shape = shape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = RwTvFocusTokens.SCALE_CARD),
        content = content,
    )
}

/**
 * 全站唯一列表行容器（侧边栏项 / 音乐曲目行 / 设置输入框行共用：零缩放防顶边，统一 `2.dp` 白框）。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RwTvListRowSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    unselectedContainerColor: Color = Color.Transparent,
    selectedContainerColor: Color = RwTvColors.SurfaceHigh,
    shape: Shape = RoundedCornerShape(RwTvRadii.MD.dp),
    content: @Composable BoxScope.() -> Unit,
) {
    val bg = if (selected) selectedContainerColor else unselectedContainerColor
    val fg = if (selected) Color.White else RwTvColors.OnSurfaceVariant
    val restBorder = if (selected) RwTvFocusTokens.REST_BORDER_COLOR else Color.Transparent

    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = bg,
            focusedContainerColor = if (selected) RwTvColors.SurfaceHigh else RwTvColors.SurfaceHigh.copy(alpha = 0.55f),
            contentColor = fg,
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(border = BorderStroke(RwTvFocusTokens.REST_BORDER_WIDTH, restBorder), shape = shape),
            focusedBorder = Border(
                border = BorderStroke(RwTvFocusTokens.FOCUS_BORDER_WIDTH, RwTvFocusTokens.FOCUS_BORDER_COLOR),
                inset = RwTvFocusTokens.FOCUS_BORDER_INSET,
                shape = shape,
            ),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = RwTvFocusTokens.SCALE_ROW),
        content = content,
    )
}
