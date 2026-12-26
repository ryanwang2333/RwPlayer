package io.github.ryanwang2333.rw_player.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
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

private val DlgAccent = Color(0xFF38BDF8)
private val DlgInk = Color(0xFFF8FAFC)
private val DlgInkMuted = Color(0xFF94A3B8)
private val DlgBg = Color(0xEB0E141F)

private val SUPPORTED_PLAYBACK_SPEEDS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

/**
 * 移植自 Wholphin `PlaybackDialog.kt` 选单理念的暗黑 TV 焦点侧栏：
 * - 支持音轨、字幕（内封 ASS/PGS/SRT + 同目录外挂 + 关闭）、倍速（0.75x–2.0x）；
 * - 优先聚焦当前已选中项，返回键平滑退回控制层。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PlaybackSelectionDrawer(
    drawer: PlayerDrawerKind,
    state: PlayerOverlayState,
    firstFocus: FocusRequester,
    onSelectAudio: (String) -> Unit,
    onSelectSubtitle: (String) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onClose: () -> Unit,
) {
    val title = when (drawer) {
        PlayerDrawerKind.AUDIO -> "音轨选择"
        PlayerDrawerKind.SUBTITLE -> "字幕选择"
        PlayerDrawerKind.SPEED -> "播放倍速"
        PlayerDrawerKind.NONE -> ""
    }

    Column(
        modifier = Modifier
            .width(348.dp)
            .fillMaxHeight()
            .background(DlgBg)
            .border(width = 1.dp, color = Color(0x26FFFFFF))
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
                color = DlgInk,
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
                PlayerDrawerKind.NONE -> Unit
            }
        }

        PlaybackIconPillButton(
            label = "关闭",
            accent = Color(0xFFCBD5E1),
            modifier = if (drawer == PlayerDrawerKind.AUDIO && state.audioTracks.isEmpty()) {
                Modifier.focusRequester(firstFocus)
            } else {
                Modifier
            },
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
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) DlgAccent.copy(alpha = 0.22f) else Color(0xFF1A2232),
            focusedContainerColor = DlgAccent,
            contentColor = DlgInk,
            focusedContentColor = Color(0xFF06131E),
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                border = BorderStroke(
                    width = 1.dp,
                    color = if (selected) DlgAccent else Color(0x22FFFFFF),
                ),
            ),
            focusedBorder = Border(border = BorderStroke(2.dp, Color.White)),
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
