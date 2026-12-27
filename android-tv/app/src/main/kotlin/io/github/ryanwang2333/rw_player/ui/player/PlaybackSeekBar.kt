package io.github.ryanwang2333.rw_player.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.tabularTextStyle
import kotlin.math.roundToInt

private val SeekAccent = RwTvColors.Primary
private val SeekInk = RwTvColors.OnSurface
private val SeekInkSub = RwTvColors.OnSurfaceVariant
private val SeekTabular = tabularTextStyle(FontWeight.Medium)

/**
 * 纯 Compose for TV 防抖进度条（统一全站 `#B4C5FF` 主色与平滑游标放缩动效）。
 */
@Composable
fun PlaybackSeekBar(
    positionMs: Long,
    bufferedMs: Long,
    durationMs: Long,
    seekPreviewMs: Long?,
    seekDeltaMs: Long,
    seekBarFocus: FocusRequester,
    downTarget: FocusRequester,
    onInteraction: () -> Unit,
    onSeekStep: (deltaMs: Long) -> Unit,
    onSeekCommit: () -> Unit,
    onSeekCancel: () -> Unit,
    onTogglePlayPause: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val displayPos = (seekPreviewMs ?: positionMs).coerceAtLeast(0L)
    val safeDur = durationMs.coerceAtLeast(1L)
    val progressRatio = (displayPos.toDouble() / safeDur.toDouble()).toFloat().coerceIn(0f, 1f)
    val bufferedRatio = (bufferedMs.toDouble() / safeDur.toDouble()).toFloat().coerceIn(0f, 1f)
    val scrubbing = seekPreviewMs != null

    val trackHeight by animateDpAsState(
        targetValue = if (isFocused || scrubbing) 8.dp else 4.dp,
        label = "seekBarHeight",
    )
    val thumbRadius by animateDpAsState(
        targetValue = if (isFocused || scrubbing) 6.5.dp else 4.dp,
        label = "seekThumbRadius",
    )
    val glowAlpha by animateFloatAsState(
        targetValue = if (isFocused || scrubbing) 0.35f else 0f,
        label = "seekGlowAlpha",
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp),
        ) {
            val density = LocalDensity.current
            val barWidthPx = with(density) { maxWidth.toPx() }
            val bubbleHalfPx = with(density) { 64.dp.toPx() }
            val centerPx = (barWidthPx * progressRatio).coerceIn(
                bubbleHalfPx,
                (barWidthPx - bubbleHalfPx).coerceAtLeast(bubbleHalfPx),
            )
            this@Column.AnimatedVisibility(
                visible = scrubbing,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.offset {
                    IntOffset((centerPx - bubbleHalfPx).roundToInt(), 0)
                },
            ) {
                val sign = if (seekDeltaMs >= 0L) "+" else ""
                val deltaSec = seekDeltaMs / 1000L
                val bubbleText = "${formatPlayerTime(displayPos)}  ($sign${deltaSec}s)"
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xE611131B))
                        .border(1.dp, SeekAccent.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = bubbleText,
                        color = SeekAccent,
                        fontSize = 12.sp,
                        style = SeekTabular,
                        maxLines = 1,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .focusRequester(seekBarFocus)
                .focusProperties {
                    up = FocusRequester.Cancel
                    down = downTarget
                }
                .onPreviewKeyEvent { ev ->
                    val key = ev.key
                    when (ev.type) {
                        KeyEventType.KeyDown -> when (key) {
                            Key.DirectionLeft -> {
                                onInteraction()
                                val repeat = ev.nativeKeyEvent.repeatCount
                                if (repeat == 0) {
                                    onSeekStep(-10_000L)
                                } else {
                                    val mult = calculateSeekAccelerationMultiplier(
                                        repeatCount = (repeat - HOLD_TO_SEEK_REPEAT_START_COUNT).coerceAtLeast(0),
                                        durationMs = durationMs,
                                    )
                                    onSeekStep(-10_000L * mult)
                                }
                                true
                            }
                            Key.DirectionRight -> {
                                onInteraction()
                                val repeat = ev.nativeKeyEvent.repeatCount
                                if (repeat == 0) {
                                    onSeekStep(10_000L)
                                } else {
                                    val mult = calculateSeekAccelerationMultiplier(
                                        repeatCount = (repeat - HOLD_TO_SEEK_REPEAT_START_COUNT).coerceAtLeast(0),
                                        durationMs = durationMs,
                                    )
                                    onSeekStep(10_000L * mult)
                                }
                                true
                            }
                            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                onInteraction()
                                if (scrubbing) {
                                    onSeekCommit()
                                } else {
                                    onTogglePlayPause()
                                }
                                true
                            }
                            Key.Back, Key.Escape -> {
                                if (scrubbing) {
                                    onSeekCancel()
                                    true
                                } else {
                                    false
                                }
                            }
                            else -> false
                        }
                        KeyEventType.KeyUp -> when (key) {
                            Key.DirectionLeft, Key.DirectionRight -> true
                            else -> false
                        }
                        else -> false
                    }
                }
                .focusable(interactionSource = interactionSource),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp),
            ) {
                val trackY = size.height / 2f
                val strokePx = trackHeight.toPx()
                val pad = strokePx / 2f
                val usableW = (size.width - pad * 2f).coerceAtLeast(1f)
                val xStart = pad
                val xEnd = size.width - pad

                drawLine(
                    color = Color.White.copy(alpha = 0.25f),
                    start = Offset(xStart, trackY),
                    end = Offset(xEnd, trackY),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round,
                )
                if (bufferedRatio > 0f) {
                    drawLine(
                        color = Color.White.copy(alpha = 0.55f),
                        start = Offset(xStart, trackY),
                        end = Offset(xStart + usableW * bufferedRatio, trackY),
                        strokeWidth = strokePx,
                        cap = StrokeCap.Round,
                    )
                }
                val playedX = xStart + usableW * progressRatio
                drawLine(
                    color = SeekAccent,
                    start = Offset(xStart, trackY),
                    end = Offset(playedX, trackY),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round,
                )
                if (glowAlpha > 0.01f) {
                    drawCircle(
                        color = SeekAccent.copy(alpha = glowAlpha),
                        radius = 11.dp.toPx(),
                        center = Offset(playedX, trackY),
                    )
                }
                drawCircle(
                    color = Color.White,
                    radius = thumbRadius.toPx(),
                    center = Offset(playedX, trackY),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = formatPlayerTime(displayPos),
                color = if (scrubbing || isFocused) SeekAccent else SeekInk,
                fontSize = 14.sp,
                style = SeekTabular,
            )
            val remainingText = if (durationMs > 0L) {
                val remain = (durationMs - displayPos).coerceAtLeast(0L)
                "${formatPlayerTime(durationMs)}   -${formatPlayerTime(remain)}"
            } else {
                "00:00"
            }
            Text(
                text = remainingText,
                color = SeekInkSub,
                fontSize = 14.sp,
                style = SeekTabular,
            )
        }
    }
}

@Composable
fun DpadMiniSeekOverlay(
    positionMs: Long,
    bufferedMs: Long,
    durationMs: Long,
    deltaMs: Long,
    modifier: Modifier = Modifier,
) {
    val safeDur = durationMs.coerceAtLeast(1L)
    val ratio = (positionMs.toDouble() / safeDur.toDouble()).toFloat().coerceIn(0f, 1f)
    val bufRatio = (bufferedMs.toDouble() / safeDur.toDouble()).toFloat().coerceIn(0f, 1f)
    val sign = if (deltaMs >= 0L) "+" else ""
    val deltaSec = deltaMs / 1000L

    Column(
        modifier = modifier
            .fillMaxWidth(0.90f)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xD911131B))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
            .padding(horizontal = 22.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = formatPlayerTime(positionMs),
                color = SeekInk,
                fontSize = 15.sp,
                style = SeekTabular,
            )
            Text(
                text = "$sign${deltaSec}s",
                color = SeekAccent,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                style = SeekTabular,
            )
            Text(
                text = if (durationMs > 0L) formatPlayerTime(durationMs) else "00:00",
                color = SeekInkSub,
                fontSize = 14.sp,
                style = SeekTabular,
            )
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp),
        ) {
            val y = size.height / 2f
            val h = 5.dp.toPx()
            drawLine(
                color = Color.White.copy(alpha = 0.25f),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = h,
                cap = StrokeCap.Round,
            )
            if (bufRatio > 0f) {
                drawLine(
                    color = Color.White.copy(alpha = 0.55f),
                    start = Offset(0f, y),
                    end = Offset(size.width * bufRatio, y),
                    strokeWidth = h,
                    cap = StrokeCap.Round,
                )
            }
            val x = size.width * ratio
            drawLine(
                color = SeekAccent,
                start = Offset(0f, y),
                end = Offset(x, y),
                strokeWidth = h,
                cap = StrokeCap.Round,
            )
            drawCircle(color = Color.White, radius = 5.dp.toPx(), center = Offset(x, y))
        }
    }
}
