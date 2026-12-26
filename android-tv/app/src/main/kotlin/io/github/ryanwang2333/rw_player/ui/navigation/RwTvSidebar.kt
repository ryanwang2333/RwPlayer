package io.github.ryanwang2333.rw_player.ui.navigation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.RwTvRadii
import kotlin.math.cos
import kotlin.math.sin

enum class TvNavTab(val label: String) {
    MOVIES("电影"),
    SERIES("剧集"),
    ANIME("动漫"),
    MUSIC("音乐"),
    SETTINGS("设置"),
    DIAGNOSTICS("诊断"),
}

val SIDEBAR_WIDTH = 168.dp

/**
 * 1:1 复刻 Windows 桌面端 `desktop_shell.dart` 的固定常驻展开侧边栏：
 * - 固定宽度 `168.dp`，在 `Row` 左侧独立占位，**绝不覆盖遮挡右侧主内容区**；
 * - 上区导航：电影 / 剧集 / 动漫 / 音乐；
 * - 底部导航：刷新（动作按钮）/ 设置 / 诊断；
 * - 扁平克制的圆角 `12.dp` `#282A32` 选中态（无多余左侧竖条、无夸张缩放与粗白框）。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RwTvSidebar(
    currentTab: TvNavTab,
    tabFocusRequesters: Map<TvNavTab, FocusRequester>,
    refreshFocusRequester: FocusRequester,
    isSyncing: Boolean,
    onSelectTab: (TvNavTab) -> Unit,
    onRefresh: () -> Unit,
    onExitRight: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val topTabs = listOf(TvNavTab.MOVIES, TvNavTab.SERIES, TvNavTab.ANIME, TvNavTab.MUSIC)
    val bottomTabs = listOf(TvNavTab.SETTINGS, TvNavTab.DIAGNOSTICS)

    Column(
        modifier = modifier
            .width(SIDEBAR_WIDTH)
            .fillMaxHeight()
            .background(RwTvColors.SurfaceLow)
            .focusGroup()
            .padding(horizontal = 12.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        // 顶部品牌 Logo（1:1 对齐桌面端 #B4C5FF 圆角方块 + #002A78 播放三角）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(RwTvRadii.BASE.dp))
                    .background(RwTvColors.Primary),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(14.dp)) {
                    val tri = Path().apply {
                        moveTo(size.width * 0.24f, size.height * 0.14f)
                        lineTo(size.width * 0.86f, size.height * 0.50f)
                        lineTo(size.width * 0.24f, size.height * 0.86f)
                        close()
                    }
                    drawPath(tri, color = RwTvColors.OnPrimary)
                }
            }
            Text(
                text = "RW Player",
                color = RwTvColors.OnSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }

        Spacer(modifier = Modifier.height(22.dp))

        // 上区导航：电影 / 剧集 / 动漫 / 音乐
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            topTabs.forEachIndexed { idx, tab ->
                val req = tabFocusRequesters[tab] ?: FocusRequester.Default
                val upReq = if (idx > 0) tabFocusRequesters[topTabs[idx - 1]] else null
                val downReq = if (idx < topTabs.lastIndex) tabFocusRequesters[topTabs[idx + 1]] else refreshFocusRequester
                SidebarNavItem(
                    label = tab.label,
                    selected = tab == currentTab,
                    icon = { tint -> SidebarIcon(tab = tab, tint = tint, modifier = Modifier.size(18.dp)) },
                    focusRequester = req,
                    upTarget = upReq,
                    downTarget = downReq,
                    onExitRight = onExitRight,
                    onClick = { onSelectTab(tab) },
                )
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        // 下区导航：刷新 / 设置 / 诊断（对齐桌面端留白分隔）
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SidebarNavItem(
                label = if (isSyncing) "同步中..." else "刷新",
                selected = false,
                icon = { tint -> RefreshIcon(tint = tint, modifier = Modifier.size(18.dp)) },
                focusRequester = refreshFocusRequester,
                upTarget = tabFocusRequesters[TvNavTab.MUSIC],
                downTarget = tabFocusRequesters[TvNavTab.SETTINGS],
                onExitRight = onExitRight,
                onClick = onRefresh,
            )

            bottomTabs.forEachIndexed { idx, tab ->
                val req = tabFocusRequesters[tab] ?: FocusRequester.Default
                val upReq = if (idx == 0) refreshFocusRequester else tabFocusRequesters[bottomTabs[idx - 1]]
                val downReq = if (idx < bottomTabs.lastIndex) tabFocusRequesters[bottomTabs[idx + 1]] else null
                SidebarNavItem(
                    label = tab.label,
                    selected = tab == currentTab,
                    icon = { tint -> SidebarIcon(tab = tab, tint = tint, modifier = Modifier.size(18.dp)) },
                    focusRequester = req,
                    upTarget = upReq,
                    downTarget = downReq,
                    onExitRight = onExitRight,
                    onClick = { onSelectTab(tab) },
                )
            }
        }
    }

    // 极淡 1.dp 右侧边界（对齐桌面端 border-right: rimBorder，无硬实线）
    Box(
        modifier = Modifier
            .width(1.dp)
            .fillMaxHeight()
            .background(RwTvColors.RimBorder),
    )
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SidebarNavItem(
    label: String,
    selected: Boolean,
    icon: @Composable (Color) -> Unit,
    focusRequester: FocusRequester,
    upTarget: FocusRequester?,
    downTarget: FocusRequester?,
    onExitRight: () -> Unit,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .focusRequester(focusRequester)
            .focusProperties {
                up = upTarget ?: FocusRequester.Cancel
                down = downTarget ?: FocusRequester.Cancel
                left = FocusRequester.Cancel
            }
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionRight) {
                    onExitRight()
                    true
                } else {
                    false
                }
            },
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(RwTvRadii.MD.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) RwTvColors.SurfaceHigh else Color.Transparent,
            focusedContainerColor = if (selected) RwTvColors.SurfaceHighest else RwTvColors.SurfaceHigh.copy(alpha = 0.85f),
            contentColor = if (selected) RwTvColors.OnSurface else RwTvColors.OnSurfaceVariant,
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                border = BorderStroke(
                    width = 1.dp,
                    color = if (selected) RwTvColors.RimBorder else Color.Transparent,
                ),
            ),
            focusedBorder = Border(border = BorderStroke(1.5.dp, RwTvColors.Primary.copy(alpha = 0.90f))),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.0f),
    ) {
        val tint = LocalContentColor.current
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            icon(if (selected) RwTvColors.Primary else tint)
            Text(
                text = label,
                fontSize = 13.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SidebarIcon(
    tab: TvNavTab,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.088f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (tab) {
            TvNavTab.MOVIES -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.12f, h * 0.18f),
                    size = Size(w * 0.76f, h * 0.64f),
                    cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.28f, h * 0.18f), Offset(w * 0.28f, h * 0.82f), strokeWidth = w * 0.065f)
                drawLine(tint, Offset(w * 0.72f, h * 0.18f), Offset(w * 0.72f, h * 0.82f), strokeWidth = w * 0.065f)
                drawLine(tint, Offset(w * 0.12f, h * 0.50f), Offset(w * 0.88f, h * 0.50f), strokeWidth = w * 0.065f)
            }
            TvNavTab.SERIES -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.12f, h * 0.20f),
                    size = Size(w * 0.76f, h * 0.54f),
                    cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.34f, h * 0.84f), Offset(w * 0.66f, h * 0.84f), strokeWidth = w * 0.088f, cap = StrokeCap.Round)
            }
            TvNavTab.ANIME -> {
                // 四角星芒（对齐桌面端 auto_awesome）
                val cx = w * 0.46f
                val cy = h * 0.52f
                val outer = w * 0.34f
                val inner = w * 0.11f
                val star = Path().apply {
                    moveTo(cx, cy - outer)
                    lineTo(cx + inner, cy - inner)
                    lineTo(cx + outer, cy)
                    lineTo(cx + inner, cy + inner)
                    lineTo(cx, cy + outer)
                    lineTo(cx - inner, cy + inner)
                    lineTo(cx - outer, cy)
                    lineTo(cx - inner, cy - inner)
                    close()
                }
                drawPath(star, color = tint, style = stroke)
                drawCircle(tint, radius = w * 0.065f, center = Offset(w * 0.80f, h * 0.24f))
            }
            TvNavTab.MUSIC -> {
                val p = Path().apply {
                    moveTo(w * 0.40f, h * 0.70f)
                    lineTo(w * 0.40f, h * 0.24f)
                    lineTo(w * 0.80f, h * 0.16f)
                    lineTo(w * 0.80f, h * 0.62f)
                }
                drawPath(p, color = tint, style = stroke)
                drawCircle(tint, radius = w * 0.11f, center = Offset(w * 0.30f, h * 0.72f))
                drawCircle(tint, radius = w * 0.11f, center = Offset(w * 0.70f, h * 0.64f))
            }
            TvNavTab.SETTINGS -> {
                // 真正的 8 齿齿轮图标
                val cx = w * 0.50f
                val cy = h * 0.50f
                drawCircle(tint, radius = w * 0.16f, center = Offset(cx, cy), style = stroke)
                drawCircle(tint, radius = w * 0.30f, center = Offset(cx, cy), style = stroke)
                for (i in 0 until 8) {
                    val angle = i * 45.0
                    rotate(degrees = angle.toFloat(), pivot = Offset(cx, cy)) {
                        drawRoundRect(
                            color = tint,
                            topLeft = Offset(cx - w * 0.055f, cy - w * 0.43f),
                            size = Size(w * 0.11f, w * 0.15f),
                            cornerRadius = CornerRadius(w * 0.025f, w * 0.025f),
                        )
                    }
                }
            }
            TvNavTab.DIAGNOSTICS -> {
                val barW = w * 0.14f
                val r = CornerRadius(w * 0.04f, w * 0.04f)
                drawRoundRect(tint, topLeft = Offset(w * 0.16f, h * 0.54f), size = Size(barW, h * 0.30f), cornerRadius = r)
                drawRoundRect(tint, topLeft = Offset(w * 0.43f, h * 0.20f), size = Size(barW, h * 0.64f), cornerRadius = r)
                drawRoundRect(tint, topLeft = Offset(w * 0.70f, h * 0.38f), size = Size(barW, h * 0.46f), cornerRadius = r)
            }
        }
    }
}

@Composable
private fun RefreshIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val pad = w * 0.17f
        drawArc(
            color = tint,
            startAngle = -35f,
            sweepAngle = 290f,
            useCenter = false,
            topLeft = Offset(pad, pad),
            size = Size(w - pad * 2, h - pad * 2),
            style = stroke,
        )
        val rad = Math.toRadians(-35.0)
        val r = (w - pad * 2) / 2f
        val ax = w / 2f + (r * cos(rad)).toFloat()
        val ay = h / 2f + (r * sin(rad)).toFloat()
        val arrow = Path().apply {
            moveTo(ax - w * 0.16f, ay - h * 0.02f)
            lineTo(ax + w * 0.02f, ay + h * 0.03f)
            lineTo(ax + w * 0.04f, ay - h * 0.16f)
        }
        drawPath(arrow, color = tint, style = stroke)
    }
}
