package io.github.ryanwang2333.rw_player.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.ui.components.RwTvFocusTokens
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors

private val DlgBg = Color(0xFA11131B)
private val DlgInkMuted = RwTvColors.TextMuted

private val SUPPORTED_PLAYBACK_SPEEDS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
private val SUPPORTED_ASPECT_RATIOS = listOf(
    "fit" to "自动适应（原始比例）",
    "16:9" to "16:9 宽屏",
    "4:3" to "4:3 经典",
    "21:9" to "21:9 电影宽幅",
    "zoom" to "铺满裁剪",
)

/**
 * 暗黑 TV 焦点选单侧栏（严格焦点围栏，按 ←/→ 绝不穿透至背后 HUD）：
 * 支持选集、音轨、字幕、倍速（0.5x–2.0x）、画面比例，统一采用 `RwTvFocusTokens`。
 */
@Composable
fun PlaybackSelectionDrawer(
    drawer: PlayerDrawerKind,
    state: PlayerOverlayState,
    firstFocus: FocusRequester,
    onSelectEpisode: (Int) -> Unit,
    onSelectAudio: (String) -> Unit,
    onSelectSubtitle: (String) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onSelectAspect: (String) -> Unit,
    onClose: () -> Unit,
) {
    val title = when (drawer) {
        PlayerDrawerKind.EPISODES -> "选集切换"
        PlayerDrawerKind.AUDIO -> "音轨选择"
        PlayerDrawerKind.SUBTITLE -> "字幕选择"
        PlayerDrawerKind.SPEED -> "播放倍速"
        PlayerDrawerKind.ASPECT -> "画面比例"
        PlayerDrawerKind.NONE -> ""
    }

    val isEmptyList = when (drawer) {
        PlayerDrawerKind.EPISODES -> state.episodes.isEmpty()
        PlayerDrawerKind.AUDIO -> state.audioTracks.isEmpty()
        PlayerDrawerKind.SUBTITLE -> state.subtitleTracks.isEmpty()
        PlayerDrawerKind.SPEED, PlayerDrawerKind.ASPECT, PlayerDrawerKind.NONE -> false
    }

    Column(
        modifier = Modifier
            .width(356.dp)
            .fillMaxHeight()
            .background(DlgBg)
            .border(width = 1.dp, color = RwTvColors.RimBorder)
            .focusGroup()
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown &&
                    (ev.key == Key.DirectionLeft || ev.key == Key.DirectionRight)
                ) {
                    // 严格锁定左右边界，防止焦点穿透至背后仍可见的 HUD 控件
                    true
                } else {
                    false
                }
            }
            .padding(horizontal = 20.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                color = RwTvColors.OnSurface,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "返回键关闭",
                color = DlgInkMuted,
                fontSize = 11.sp,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (drawer) {
                PlayerDrawerKind.EPISODES -> {
                    if (state.episodes.isEmpty()) {
                        Text("暂无可选剧集", color = DlgInkMuted, fontSize = 13.sp)
                    } else {
                        val targetIdx = state.episodes.indexOfFirst { it.isCurrent }.coerceAtLeast(0)
                        state.episodes.forEachIndexed { idx, ep ->
                            DrawerOptionRow(
                                label = ep.label,
                                meta = ep.subLabel,
                                selected = ep.isCurrent,
                                modifier = if (idx == targetIdx) Modifier.focusRequester(firstFocus) else Modifier,
                                onClick = { onSelectEpisode(ep.index) },
                            )
                        }
                    }
                }
                PlayerDrawerKind.AUDIO -> {
                    if (state.audioTracks.isEmpty()) {
                        Text("暂无可选音轨", color = DlgInkMuted, fontSize = 13.sp)
                    } else {
                        val targetIdx = state.audioTracks.indexOfFirst { it.selected }.coerceAtLeast(0)
                        state.audioTracks.forEachIndexed { idx, opt ->
                            DrawerOptionRow(
                                label = opt.label,
                                meta = opt.meta,
                                selected = opt.selected,
                                modifier = if (idx == targetIdx) Modifier.focusRequester(firstFocus) else Modifier,
                                onClick = { onSelectAudio(opt.id) },
                            )
                        }
                    }
                }
                PlayerDrawerKind.SUBTITLE -> {
                    if (state.subtitleTracks.isEmpty()) {
                        Text("暂无可选字幕", color = DlgInkMuted, fontSize = 13.sp)
                    } else {
                        val targetIdx = state.subtitleTracks.indexOfFirst { it.selected }.coerceAtLeast(0)
                        state.subtitleTracks.forEachIndexed { idx, opt ->
                            DrawerOptionRow(
                                label = opt.label,
                                meta = opt.meta,
                                selected = opt.selected,
                                modifier = if (idx == targetIdx) Modifier.focusRequester(firstFocus) else Modifier,
                                onClick = { onSelectSubtitle(opt.id) },
                            )
                        }
                    }
                }
                PlayerDrawerKind.SPEED -> {
                    val targetIdx = SUPPORTED_PLAYBACK_SPEEDS.indexOfFirst {
                        kotlin.math.abs(state.playbackSpeed - it) < 0.01f
                    }.coerceAtLeast(0)
                    SUPPORTED_PLAYBACK_SPEEDS.forEachIndexed { idx, spd ->
                        DrawerOptionRow(
                            label = "${spd}x",
                            meta = if (spd == 1.0f) "默认原速" else "",
                            selected = kotlin.math.abs(state.playbackSpeed - spd) < 0.01f,
                            modifier = if (idx == targetIdx) Modifier.focusRequester(firstFocus) else Modifier,
                            onClick = { onSelectSpeed(spd) },
                        )
                    }
                }
                PlayerDrawerKind.ASPECT -> {
                    val targetIdx = SUPPORTED_ASPECT_RATIOS.indexOfFirst {
                        it.first == state.aspectRatioMode
                    }.coerceAtLeast(0)
                    SUPPORTED_ASPECT_RATIOS.forEachIndexed { idx, (mode, label) ->
                        DrawerOptionRow(
                            label = label,
                            meta = "",
                            selected = state.aspectRatioMode == mode,
                            modifier = if (idx == targetIdx) Modifier.focusRequester(firstFocus) else Modifier,
                            onClick = { onSelectAspect(mode) },
                        )
                    }
                }
                PlayerDrawerKind.NONE -> Unit
            }
        }

        PlaybackIconPillButton(
            label = "关闭",
            accent = RwTvColors.OnSurfaceVariant,
            modifier = (if (isEmptyList) Modifier.focusRequester(firstFocus) else Modifier)
                .focusProperties { down = FocusRequester.Cancel },
            onClick = onClose,
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun DrawerOptionRow(
    label: String,
    meta: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) RwTvFocusTokens.ACTIVE_BG else RwTvColors.SurfaceLow,
            focusedContainerColor = RwTvFocusTokens.FOCUSED_BG,
            contentColor = RwTvFocusTokens.REST_INK,
            focusedContentColor = RwTvFocusTokens.FOCUSED_INK,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                border = BorderStroke(
                    width = RwTvFocusTokens.REST_BORDER_WIDTH,
                    color = if (selected) RwTvFocusTokens.ACTIVE_BORDER else RwTvFocusTokens.REST_BORDER,
                ),
                shape = shape,
            ),
            focusedBorder = Border(
                border = BorderStroke(RwTvFocusTokens.FOCUS_BORDER_WIDTH, RwTvFocusTokens.FOCUSED_BORDER),
                shape = shape,
            ),
        ),
    ) {
        val contentColor = LocalContentColor.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = if (selected) "✓  $label" else label,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    fontSize = 11.sp,
                    color = contentColor.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
