package io.github.ryanwang2333.rw_player.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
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

enum class TvNavTab(val label: String) {
    MOVIES("影视"),
    MUSIC("音乐"),
    SETTINGS("设置"),
    DIAGNOSTICS("诊断"),
}

val SIDEBAR_COLLAPSED_WIDTH = 68.dp
val SIDEBAR_EXPANDED_WIDTH = 184.dp

/**
 * 悬浮叠层暗黑影院侧边栏：
 * - 外层以 Overlay 浮在内容区之上，展开/收起绝不推挤右侧布局坐标；
 * - 右方向键交由宿主执行确定性常驻焦点交接，100% 消除 `FOCUSED=NONE` 失焦死锁。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RwTvSidebar(
    currentTab: TvNavTab,
    tabFocusRequesters: Map<TvNavTab, FocusRequester>,
    onSelectTab: (TvNavTab) -> Unit,
    onExitRight: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val width by animateDpAsState(
        targetValue = if (expanded) SIDEBAR_EXPANDED_WIDTH else SIDEBAR_COLLAPSED_WIDTH,
        animationSpec = tween(durationMillis = 150),
        label = "sidebarWidth",
    )

    Column(
        modifier = modifier
            .width(width)
            .fillMaxHeight()
            .then(
                if (expanded) Modifier.shadow(elevation = 18.dp, ambientColor = Color.Black, spotColor = Color.Black)
                else Modifier,
            )
            .background(if (expanded) Color(0xF5151720) else RwTvColors.SidebarBg)
            .border(width = 1.dp, color = RwTvColors.RimBorder)
            .onFocusChanged { expanded = it.hasFocus }
            .focusGroup()
            .padding(horizontal = 12.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(RwTvColors.Accent),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "R",
                    color = RwTvColors.OnAccent,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn(tween(130)),
                exit = fadeOut(tween(80)),
            ) {
                Text(
                    text = "RwPlayer",
                    color = RwTvColors.OnSurface,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        val tabs = TvNavTab.entries
        tabs.forEachIndexed { idx, tab ->
            val selected = tab == currentTab
            val req = tabFocusRequesters[tab] ?: FocusRequester.Default
            val upReq = if (idx > 0) tabFocusRequesters[tabs[idx - 1]] else null
            val downReq = if (idx < tabs.lastIndex) tabFocusRequesters[tabs[idx + 1]] else null

            Surface(
                onClick = { onSelectTab(tab) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .focusRequester(req)
                    .focusProperties {
                        up = upReq ?: FocusRequester.Cancel
                        down = downReq ?: FocusRequester.Cancel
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
                shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(12.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = if (selected) RwTvColors.ActiveNavBg else Color.Transparent,
                    focusedContainerColor = RwTvColors.Accent,
                    contentColor = if (selected) RwTvColors.Primary else RwTvColors.OnSurfaceVariant,
                    focusedContentColor = RwTvColors.OnAccent,
                ),
                border = ClickableSurfaceDefaults.border(
                    border = Border(
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (selected) RwTvColors.RimBorderStrong else Color.Transparent,
                        ),
                    ),
                    focusedBorder = Border(border = BorderStroke(1.5.dp, Color.White)),
                ),
            ) {
                val tint = LocalContentColor.current
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight()
                        .padding(horizontal = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SidebarIcon(tab = tab, tint = tint, modifier = Modifier.size(20.dp))
                    AnimatedVisibility(
                        visible = expanded,
                        enter = fadeIn(tween(130)),
                        exit = fadeOut(tween(80)),
                    ) {
                        Text(
                            text = tab.label,
                            fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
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
        val stroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (tab) {
            TvNavTab.MOVIES -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.12f, h * 0.18f),
                    size = Size(w * 0.76f, h * 0.64f),
                    cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
                    style = stroke,
                )
                val tri = Path().apply {
                    moveTo(w * 0.42f, h * 0.36f)
                    lineTo(w * 0.66f, h * 0.50f)
                    lineTo(w * 0.42f, h * 0.64f)
                    close()
                }
                drawPath(tri, color = tint)
            }
            TvNavTab.MUSIC -> {
                val p = Path().apply {
                    moveTo(w * 0.40f, h * 0.70f)
                    lineTo(w * 0.40f, h * 0.24f)
                    lineTo(w * 0.80f, h * 0.16f)
                    lineTo(w * 0.80f, h * 0.62f)
                }
                drawPath(p, color = tint, style = stroke)
                drawCircle(tint, radius = w * 0.12f, center = Offset(w * 0.30f, h * 0.72f))
                drawCircle(tint, radius = w * 0.12f, center = Offset(w * 0.70f, h * 0.64f))
            }
            TvNavTab.SETTINGS -> {
                drawCircle(tint, radius = w * 0.18f, center = Offset(w * 0.50f, h * 0.50f), style = stroke)
                drawCircle(tint, radius = w * 0.36f, center = Offset(w * 0.50f, h * 0.50f), style = stroke)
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
