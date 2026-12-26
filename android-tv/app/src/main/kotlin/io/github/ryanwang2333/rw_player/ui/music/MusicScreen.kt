package io.github.ryanwang2333.rw_player.ui.music

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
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
 * 大屏暗黑无损音乐页（Step 3）：
 * - 对接真实 OpenList 音乐目录与 `RwAudioService` / `AudioBridge StateFlow`；
 * - 顶部播放控制卡实时显示曲目、采样率/位深/格式徽章、进度条与播停/上首/下首/停止；
 * - 下方曲目列表支持 D-Pad 流畅选择，确定键经 Rust `core-proxy` 代理流后台播放。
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
    onExitLeft: () -> Unit,
    onPlayTrackAt: (Int) -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevTrack: () -> Unit,
    onNextTrack: () -> Unit,
    onStop: () -> Unit,
    onRefresh: () -> Unit,
) {
    val toggleFocus = remember { FocusRequester() }
    val firstTrackFocus = remember { FocusRequester() }

    LaunchedEffect(focusSignal) {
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
            .padding(horizontal = 36.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // 顶部标题与当前播放控制卡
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

            // 简洁高对比进度轨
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

            // 播控按钮排
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup()
                    .focusProperties {
                        if (tracks.isNotEmpty()) down = firstTrackFocus
                    },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MusicControlPill(
                    label = if (audioState.isPlaying) "暂停" else "播放",
                    accent = RwTvColors.StatusOnline,
                    modifier = Modifier
                        .focusRequester(toggleFocus)
                        .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = onExitLeft),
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

        // 曲目列表
        if (tracks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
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
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .focusGroup(),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(
                    items = tracks,
                    key = { _, t -> t.filePath },
                ) { idx, track ->
                    val isCurrent = idx == currentTrackIndex
                    Surface(
                        onClick = { onPlayTrackAt(idx) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .let { m -> if (idx == 0) m.focusRequester(firstTrackFocus) else m }
                            .focusProperties {
                                if (idx == 0) up = toggleFocus
                            }
                            .onPreviewKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionLeft) {
                                    onExitLeft()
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
