package io.github.ryanwang2333.rw_player.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary

private val CtrlAccent = Color(0xFFB4C5FF)
private val CtrlEmerald = Color(0xFF34D399)
private val CtrlWarn = Color(0xFFFBBF24)
private val CtrlInk = Color(0xFFE1E2ED)
private val CtrlInkSub = Color(0xFFC3C6D7)

/**
 * 底部控制按钮排（Step 3 收尾精修）：
 * - 每个按钮绑定独立 `FocusRequester`，关闭抽屉时精准归还来源按钮焦点；
 * - 点击「统计」等原地开关按钮绝不重置焦点；
 * - 播停图标严格绑定 `state.showPlayButton`（对齐 Media3 `Util.shouldShowPlayButton`）。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PlaybackActionRow(
    state: PlayerOverlayState,
    buttonRequesters: Map<ControlButtonId, FocusRequester>,
    seekBarFocus: FocusRequester,
    onInteraction: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onOpenDrawer: (PlayerDrawerKind, ControlButtonId) -> Unit,
    onToggleStats: () -> Unit,
    onOpenExternal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    fun req(id: ControlButtonId): FocusRequester = buttonRequesters[id] ?: FocusRequester.Default

    Row(
        modifier = modifier
            .fillMaxWidth()
            .focusGroup()
            .focusProperties {
                up = seekBarFocus
            },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaybackIconPillButton(
            label = if (state.showPlayButton) "播放" else "暂停",
            accent = CtrlAccent,
            isActive = !state.showPlayButton,
            modifier = Modifier
                .focusRequester(req(ControlButtonId.PLAY_PAUSE))
                .rwHorizontalBoundary(isFirst = true, isLast = false),
            icon = { color ->
                if (state.showPlayButton) {
                    PlayIcon(color = color, modifier = Modifier.size(18.dp))
                } else {
                    PauseIcon(color = color, modifier = Modifier.size(18.dp))
                }
            },
            onClick = {
                onInteraction()
                onTogglePlayPause()
            },
        )

        if (state.hasPrevEpisode) {
            PlaybackIconPillButton(
                label = "上一集",
                accent = CtrlInkSub,
                modifier = Modifier.focusRequester(req(ControlButtonId.PREV)),
                icon = { color -> SkipPrevIcon(color = color, modifier = Modifier.size(17.dp)) },
                onClick = {
                    onInteraction()
                    onPrevEpisode()
                },
            )
        }

        if (state.hasNextEpisode) {
            PlaybackIconPillButton(
                label = "下一集",
                accent = CtrlInkSub,
                modifier = Modifier.focusRequester(req(ControlButtonId.NEXT)),
                icon = { color -> SkipNextIcon(color = color, modifier = Modifier.size(17.dp)) },
                onClick = {
                    onInteraction()
                    onNextEpisode()
                },
            )
        }

        PlaybackIconPillButton(
            label = "音轨",
            accent = CtrlInkSub,
            modifier = Modifier.focusRequester(req(ControlButtonId.AUDIO)),
            icon = { color -> AudioTrackIcon(color = color, modifier = Modifier.size(17.dp)) },
            onClick = {
                onInteraction()
                onOpenDrawer(PlayerDrawerKind.AUDIO, ControlButtonId.AUDIO)
            },
        )

        PlaybackIconPillButton(
            label = "字幕",
            accent = CtrlInkSub,
            modifier = Modifier.focusRequester(req(ControlButtonId.SUBTITLE)),
            icon = { color -> SubtitlesIcon(color = color, modifier = Modifier.size(17.dp)) },
            onClick = {
                onInteraction()
                onOpenDrawer(PlayerDrawerKind.SUBTITLE, ControlButtonId.SUBTITLE)
            },
        )

        val speedStr = if (state.playbackSpeed == 1.0f) "1.0x" else "${state.playbackSpeed}x"
        PlaybackIconPillButton(
            label = speedStr,
            accent = CtrlInkSub,
            modifier = Modifier.focusRequester(req(ControlButtonId.SPEED)),
            icon = { color -> SpeedIcon(color = color, modifier = Modifier.size(17.dp)) },
            onClick = {
                onInteraction()
                onOpenDrawer(PlayerDrawerKind.SPEED, ControlButtonId.SPEED)
            },
        )

        PlaybackIconPillButton(
            label = if (state.showStats) "统计·开" else "统计",
            accent = if (state.showStats) CtrlEmerald else CtrlInkSub,
            isActive = state.showStats,
            modifier = Modifier.focusRequester(req(ControlButtonId.STATS)),
            icon = { color -> StatsIcon(color = color, modifier = Modifier.size(17.dp)) },
            onClick = {
                onInteraction()
                onToggleStats()
            },
        )

        Spacer(modifier = Modifier.weight(1f))

        if (state.phase == PlaybackUiPhase.SUPPRESSED) {
            Text(
                text = "等待音频焦点",
                color = CtrlWarn,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.width(6.dp))
        }

        PlaybackIconPillButton(
            label = "外部播放",
            accent = CtrlWarn,
            modifier = Modifier
                .focusRequester(req(ControlButtonId.EXTERNAL))
                .rwHorizontalBoundary(isFirst = false, isLast = true),
            icon = { color -> ExternalPlayerIcon(color = color, modifier = Modifier.size(16.dp)) },
            onClick = {
                onInteraction()
                onOpenExternal()
            },
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PlaybackIconPillButton(
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    isActive: Boolean = false,
    icon: (@Composable (Color) -> Unit)? = null,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isActive) accent.copy(alpha = 0.22f) else Color(0xB3191B23),
            focusedContainerColor = accent,
            contentColor = CtrlInk,
            focusedContentColor = Color(0xFF0C0E16),
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isActive) accent.copy(alpha = 0.55f) else Color(0x26FFFFFF),
                ),
            ),
            focusedBorder = Border(border = BorderStroke(2.dp, Color.White)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            val contentColor = LocalContentColor.current
            if (icon != null) {
                icon(contentColor)
            }
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}
