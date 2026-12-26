package io.github.ryanwang2333.rw_player.ui.music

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.audio.AudioBridge
import io.github.ryanwang2333.rw_player.data.CatalogViewHelpers
import io.github.ryanwang2333.rw_player.data.MusicTrack
import io.github.ryanwang2333.rw_player.ui.components.RwBadgeTone
import io.github.ryanwang2333.rw_player.ui.components.RwMetaBadge
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import io.github.ryanwang2333.rw_player.ui.player.formatPlayerTime
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.tabularTextStyle

/**
 * 大屏暗黑无损音乐页（常驻 `Column(verticalScroll)`，零懒加载回收悬空）：
 * 对接真实 OpenList 音乐目录与 `RwAudioService` / `AudioBridge StateFlow`。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun MusicScreen(
    musicRootPath: String,
    tracks: List<MusicTrack>,
    audioState: AudioBridge.AudioStateSnapshot,
    currentTrackIndex: Int,
    busy: Boolean,
    focusSignal: Int,
    onExitLeft: (FocusRequester?) -> Unit,
    onPlayTrackAt: (Int) -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevTrack: () -> Unit,
    onNextTrack: () -> Unit,
    onStop: () -> Unit,
    onRefresh: () -> Unit,
) {
    val toggleFocus = remember { FocusRequester() }
    val firstTrackFocus = remember { FocusRequester() }
    val pageScroll = rememberScrollState()

    LaunchedEffect(focusSignal) {
        if (focusSignal <= 0) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        runCatching { toggleFocus.requestFocus() }
    }

    val activeTrack = tracks.getOrNull(currentTrackIndex)
    val progressRatio = if (audioState.durationMs > 0L) {
        (audioState.positionMs.toFloat() / audioState.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(RwTvColors.Background)
            .verticalScroll(pageScroll)
            .padding(horizontal = 36.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "无损音乐",
                    color = RwTvColors.OnSurface,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                )
                RwMetaBadge(
                    text = "${tracks.size} 首",
                    tone = RwBadgeTone.NEUTRAL,
                )
            }
            Text(
                text = musicRootPath.ifBlank { "/音乐" },
                color = RwTvColors.TextMuted,
                fontSize = 13.sp,
            )
        }

        // 当前播放控制卡
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(RwTvColors.SurfaceLow)
                .border(1.dp, RwTvColors.RimBorder, RoundedCornerShape(16.dp))
                .padding(horizontal = 22.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = activeTrack?.title ?: "选择曲目开始无损播放",
                        color = RwTvColors.OnSurface,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val fmtText = activeTrack?.formatLabel
                            ?: audioState.codec.substringAfter('/').uppercase().takeIf { it.isNotBlank() }
                        if (!fmtText.isNullOrBlank()) {
                            RwMetaBadge(fmtText, RwBadgeTone.ONLINE)
                        }
                        if (audioState.sampleRate > 0) {
                            val khz = if (audioState.sampleRate % 1000 == 0) {
                                "${audioState.sampleRate / 1000} kHz"
                            } else {
                                "${"%.1f".format(audioState.sampleRate / 1000.0)} kHz"
                            }
                            RwMetaBadge(khz, RwBadgeTone.NEUTRAL)
                        }
                        if (audioState.bitDepth > 0) {
                            RwMetaBadge("${audioState.bitDepth}-bit", RwBadgeTone.ACCENT)
                        }
                    }
                }

                Spacer(modifier = Modifier.width(16.dp))

                Text(
                    text = "${formatPlayerTime(audioState.positionMs)} / ${formatPlayerTime(audioState.durationMs)}",
                    color = RwTvColors.OnSurfaceVariant,
                    fontSize = 14.sp,
                    style = tabularTextStyle(FontWeight.Medium),
                )
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
            ) {
                val y = size.height / 2f
                val h = 4.dp.toPx()
                drawLine(
                    color = Color.White.copy(alpha = 0.14f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = h,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = RwTvColors.StatusOnline,
                    start = Offset(0f, y),
                    end = Offset(size.width * progressRatio, y),
                    strokeWidth = h,
                    cap = StrokeCap.Round,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup()
                    .focusProperties {
                        down = if (tracks.isNotEmpty()) firstTrackFocus else FocusRequester.Cancel
                    },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MusicControlPill(
                    label = if (audioState.isPlaying) "暂停" else "播放",
                    accent = RwTvColors.StatusOnline,
                    modifier = Modifier
                        .focusRequester(toggleFocus)
                        .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = { onExitLeft(toggleFocus) }),
                    onClick = onTogglePlayPause,
                )
                MusicControlPill(
                    label = "上一首",
                    accent = RwTvColors.Primary,
                    onClick = onPrevTrack,
                )
                MusicControlPill(
                    label = "下一首",
                    accent = RwTvColors.Primary,
                    onClick = onNextTrack,
                )
                MusicControlPill(
                    label = "停止",
                    accent = RwTvColors.ErrorStrong,
                    onClick = onStop,
                )
                Spacer(modifier = Modifier.weight(1f))
                MusicControlPill(
                    label = if (busy) "刷新中..." else "刷新目录",
                    accent = RwTvColors.OnSurfaceVariant,
                    modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                    onClick = onRefresh,
                )
            }
        }

        if (tracks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(RwTvColors.SurfaceLow)
                    .border(1.dp, RwTvColors.RimBorder, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "音乐目录暂无可播音频文件",
                    color = RwTvColors.TextMuted,
                    fontSize = 14.sp,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                tracks.forEachIndexed { idx, track ->
                    val isCurrent = idx == currentTrackIndex
                    val trackFocus = if (idx == 0) firstTrackFocus else remember(track.filePath) { FocusRequester() }
                    Surface(
                        onClick = { onPlayTrackAt(idx) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(trackFocus)
                            .focusProperties {
                                if (idx == 0) up = toggleFocus
                            }
                            .onPreviewKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionLeft) {
                                    onExitLeft(trackFocus)
                                    true
                                } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionRight) {
                                    true
                                } else {
                                    false
                                }
                            },
                        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(10.dp)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (isCurrent) RwTvColors.StatusOnline.copy(alpha = 0.14f) else RwTvColors.SurfaceLow,
                            focusedContainerColor = RwTvColors.SurfaceHigh,
                            contentColor = RwTvColors.OnSurface,
                            focusedContentColor = Color.White,
                        ),
                        border = ClickableSurfaceDefaults.border(
                            border = Border(
                                border = BorderStroke(
                                    1.dp,
                                    if (isCurrent) RwTvColors.StatusOnline.copy(alpha = 0.55f) else RwTvColors.RimBorder,
                                ),
                            ),
                            focusedBorder = Border(border = BorderStroke(2.dp, RwTvColors.CardFocusedBorder)),
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = (idx + 1).toString().padStart(2, '0'),
                                    color = if (isCurrent) RwTvColors.StatusOnlineLight else RwTvColors.TextMuted,
                                    fontSize = 12.sp,
                                    style = tabularTextStyle(FontWeight.SemiBold),
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = track.title,
                                        fontSize = 14.sp,
                                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val parent = track.filePath.substringBeforeLast('/').ifBlank { "/" }
                                    Text(
                                        text = parent,
                                        color = RwTvColors.TextMuted,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                val sizeStr = CatalogViewHelpers.formatFileSize(track.sizeBytes)
                                if (sizeStr.isNotEmpty()) {
                                    Text(
                                        text = sizeStr,
                                        color = RwTvColors.TextMuted,
                                        fontSize = 12.sp,
                                        style = tabularTextStyle(FontWeight.Normal),
                                    )
                                }
                                RwMetaBadge(
                                    text = track.formatLabel,
                                    tone = if (isCurrent) RwBadgeTone.ONLINE else RwBadgeTone.NEUTRAL,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MusicControlPill(
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = RwTvColors.Surface,
            focusedContainerColor = accent,
            contentColor = RwTvColors.OnSurface,
            focusedContentColor = RwTvColors.SurfaceLowest,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))),
            focusedBorder = Border(border = BorderStroke(2.dp, Color.White)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}
