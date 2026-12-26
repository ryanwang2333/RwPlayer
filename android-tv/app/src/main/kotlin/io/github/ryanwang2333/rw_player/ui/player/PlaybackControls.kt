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

private val CtrlAccent = Color(0xFF38BDF8)
private val CtrlEmerald = Color(0xFF34D399)
private val CtrlWarn = Color(0xFFFBBF24)
private val CtrlInk = Color(0xFFF8FAFC)
private val CtrlInkSub = Color(0xFFCBD5E1)

/**
 * 移植自 Wholphin `PlaybackControls.kt` 的底部控制按钮排：
 * - 播放/暂停按钮严格使用 `state.showPlayButton`（对齐 Media3 `Util.shouldShowPlayButton`），
 *   缓冲期间绝不翻回「播放」图标；
 * - 清晰 D-Pad 上下/左右焦点拓扑：上移进入进度条，左右边界锁死不跑飞。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PlaybackActionRow(
    state: PlayerOverlayState,
    playBtnFocus: FocusRequester,
    seekBarFocus: FocusRequester,
    onInteraction: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onOpenDrawer: (PlayerDrawerKind) -> Unit,
    onToggleStats: () -> Unit,
    onOpenExternal: () -> Unit,
    modifier: Modifier = Modifier,
) {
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
        // 播放 / 暂停主按钮（意图态由 Util.shouldShowPlayButton 唯一驱动）
        PlaybackIconPillButton(
            label = if (state.showPlayButton) "播放" else "暂停",
            accent = CtrlAccent,
            isActive = !state.showPlayButton,
            modifier = Modifier
                .focusRequester(playBtnFocus)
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
            icon = { color -> AudioTrackIcon(color = color, modifier = Modifier.size(17.dp)) },
            onClick = {
                onInteraction()
                onOpenDrawer(PlayerDrawerKind.AUDIO)
            },
        )

        PlaybackIconPillButton(
            label = "字幕",
            accent = CtrlInkSub,
            icon = { color -> SubtitlesIcon(color = color, modifier = Modifier.size(17.dp)) },
            onClick = {
                onInteraction()
                onOpenDrawer(PlayerDrawerKind.SUBTITLE)
            },
        )

        val speedStr = if (state.playbackSpeed == 1.0f) "1.0x" else "${state.playbackSpeed}x"
        PlaybackIconPillButton(
            label = speedStr,
            accent = CtrlInkSub,
            icon = { color -> SpeedIcon(color = color, modifier = Modifier.size(17.dp)) },
            onClick = {
                onInteraction()
                onOpenDrawer(PlayerDrawerKind.SPEED)
            },
        )

        PlaybackIconPillButton(
            label = if (state.showStats) "统计·开" else "统计",
            accent = if (state.showStats) CtrlEmerald else CtrlInkSub,
            isActive = state.showStats,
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
            modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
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
            containerColor = if (isActive) accent.copy(alpha = 0.22f) else Color(0x99161E2C),
            focusedContainerColor = accent,
            contentColor = CtrlInk,
            focusedContentColor = Color(0xFF06131E),
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isActive) accent.copy(alpha = 0.55f) else Color(0x33FFFFFF),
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
