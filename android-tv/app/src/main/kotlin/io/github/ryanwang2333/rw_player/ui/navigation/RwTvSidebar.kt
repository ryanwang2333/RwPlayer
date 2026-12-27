package io.github.ryanwang2333.rw_player.ui.navigation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.ui.components.RwTvListRowSurface
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.RwTvRadii
import kotlin.math.cos
import kotlin.math.sin

enum class TvNavTab(val label: String) {
    SEARCH("搜索"),
    MOVIES("电影"),
    SERIES("剧集"),
    ANIME("动漫"),
    MUSIC("音乐"),
    FAVORITES("收藏"),
    HISTORY("历史"),
    FILES("文件"),
    SETTINGS("设置"),
    DIAGNOSTICS("诊断"),
}

val SIDEBAR_WIDTH = 172.dp

/**
 * 1:1 复刻 Windows 桌面端 `desktop_shell.dart` 的固定常驻展开侧边栏：
 * - 固定宽度 `172.dp`，在 `Row` 左侧独立占位，绝不覆盖遮挡右侧主内容区；
 * - 媒体库：`搜索` / `电影` / `剧集` / `动漫` / `音乐`；
 * - 个人区：`收藏` / `历史` / `文件`；
 * - 底部区：`刷新`（动作项）/ `设置` / `诊断` + 后台音乐正在播放指示。
 */
@Composable
fun RwTvSidebar(
    currentTab: TvNavTab,
    tabFocusRequesters: Map<TvNavTab, FocusRequester>,
    refreshFocusRequester: FocusRequester,
    isSyncing: Boolean,
    isConnected: Boolean = false,
    nowPlayingTitle: String? = null,
    onSelectTab: (TvNavTab) -> Unit,
    onRefresh: () -> Unit,
    onExitRight: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val libraryTabs = listOf(
        TvNavTab.SEARCH,
        TvNavTab.MOVIES,
        TvNavTab.SERIES,
        TvNavTab.ANIME,
        TvNavTab.MUSIC,
    )
    val personalTabs = listOf(
        TvNavTab.FAVORITES,
        TvNavTab.HISTORY,
        TvNavTab.FILES,
    )
    val bottomTabs = listOf(TvNavTab.SETTINGS, TvNavTab.DIAGNOSTICS)

    Column(
        modifier = modifier
            .width(SIDEBAR_WIDTH)
            .fillMaxHeight()
            .background(RwTvColors.SurfaceLow)
            .focusGroup()
            .padding(horizontal = 12.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        // 顶部品牌 Logo + 在线绿点（对齐桌面端）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(RwTvRadii.BASE.dp))
                    .background(RwTvColors.Primary),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(13.dp)) {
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
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (isConnected) RwTvColors.StatusOnline else RwTvColors.TextMuted.copy(alpha = 0.45f)),
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 上区：搜索 + 媒体库（搜索 / 电影 / 剧集 / 动漫 / 音乐）
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            libraryTabs.forEachIndexed { idx, tab ->
                val req = tabFocusRequesters[tab] ?: FocusRequester.Default
                val upReq = if (idx > 0) tabFocusRequesters[libraryTabs[idx - 1]] else null
                val downReq = if (idx < libraryTabs.lastIndex) {
                    tabFocusRequesters[libraryTabs[idx + 1]]
                } else {
                    tabFocusRequesters[personalTabs.first()]
                }
                SidebarNavItem(
                    label = tab.label,
                    selected = tab == currentTab,
                    icon = { tint -> SidebarIcon(tab = tab, tint = tint, modifier = Modifier.size(17.dp)) },
                    focusRequester = req,
                    upTarget = upReq,
                    downTarget = downReq,
                    onExitRight = onExitRight,
                    onClick = { onSelectTab(tab) },
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 中区：个人库（收藏 / 历史 / 文件）
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            personalTabs.forEachIndexed { idx, tab ->
                val req = tabFocusRequesters[tab] ?: FocusRequester.Default
                val upReq = if (idx == 0) {
                    tabFocusRequesters[libraryTabs.last()]
                } else {
                    tabFocusRequesters[personalTabs[idx - 1]]
                }
                val downReq = if (idx < personalTabs.lastIndex) {
                    tabFocusRequesters[personalTabs[idx + 1]]
                } else {
                    refreshFocusRequester
                }
                SidebarNavItem(
                    label = tab.label,
                    selected = tab == currentTab,
                    icon = { tint -> SidebarIcon(tab = tab, tint = tint, modifier = Modifier.size(17.dp)) },
                    focusRequester = req,
                    upTarget = upReq,
                    downTarget = downReq,
                    onExitRight = onExitRight,
                    onClick = { onSelectTab(tab) },
                )
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        // 后台音乐迷你提示条（仅当音乐正在播且不在音乐页时显示，不可抢焦只做视觉提示）
        if (!nowPlayingTitle.isNullOrBlank() && currentTab != TvNavTab.MUSIC) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(RwTvColors.Primary.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                SidebarIcon(tab = TvNavTab.MUSIC, tint = RwTvColors.Primary, modifier = Modifier.size(13.dp))
                Text(
                    text = nowPlayingTitle,
                    color = RwTvColors.Primary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 下区：刷新 / 设置 / 诊断
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            SidebarNavItem(
                label = if (isSyncing) "同步中..." else "刷新",
                selected = false,
                icon = { tint -> RefreshIcon(tint = tint, modifier = Modifier.size(17.dp)) },
                focusRequester = refreshFocusRequester,
                upTarget = tabFocusRequesters[personalTabs.last()],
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
                    icon = { tint -> SidebarIcon(tab = tab, tint = tint, modifier = Modifier.size(17.dp)) },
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
    RwTvListRowSurface(
        onClick = onClick,
        selected = selected,
        shape = RoundedCornerShape(RwTvRadii.PILL.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(35.dp)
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
    ) {
        val tint = LocalContentColor.current
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            icon(tint)
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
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
            TvNavTab.SEARCH -> {
                drawCircle(
                    color = tint,
                    radius = w * 0.28f,
                    center = Offset(w * 0.43f, h * 0.43f),
                    style = stroke,
                )
                drawLine(
                    color = tint,
                    start = Offset(w * 0.63f, h * 0.63f),
                    end = Offset(w * 0.86f, h * 0.86f),
                    strokeWidth = w * 0.095f,
                    cap = StrokeCap.Round,
                )
            }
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
            TvNavTab.FAVORITES -> {
                val heart = Path().apply {
                    moveTo(w * 0.50f, h * 0.82f)
                    cubicTo(w * 0.16f, h * 0.60f, w * 0.10f, h * 0.34f, w * 0.28f, h * 0.22f)
                    cubicTo(w * 0.40f, h * 0.14f, w * 0.50f, h * 0.26f, w * 0.50f, h * 0.33f)
                    cubicTo(w * 0.50f, h * 0.26f, w * 0.60f, h * 0.14f, w * 0.72f, h * 0.22f)
                    cubicTo(w * 0.90f, h * 0.34f, w * 0.84f, h * 0.60f, w * 0.50f, h * 0.82f)
                    close()
                }
                drawPath(heart, color = tint, style = stroke)
            }
            TvNavTab.HISTORY -> {
                drawCircle(
                    color = tint,
                    radius = w * 0.34f,
                    center = Offset(w * 0.50f, h * 0.50f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.50f, h * 0.30f), Offset(w * 0.50f, h * 0.52f), strokeWidth = w * 0.088f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.50f, h * 0.52f), Offset(w * 0.64f, h * 0.62f), strokeWidth = w * 0.088f, cap = StrokeCap.Round)
            }
            TvNavTab.FILES -> {
                val folder = Path().apply {
                    moveTo(w * 0.14f, h * 0.26f)
                    lineTo(w * 0.42f, h * 0.26f)
                    lineTo(w * 0.50f, h * 0.35f)
                    lineTo(w * 0.86f, h * 0.35f)
                    lineTo(w * 0.86f, h * 0.78f)
                    lineTo(w * 0.14f, h * 0.78f)
                    close()
                }
                drawPath(folder, color = tint, style = stroke)
            }
            TvNavTab.SETTINGS -> {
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
