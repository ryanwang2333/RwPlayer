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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import io.github.ryanwang2333.rw_player.ui.focus.ProvideRwTvPivotScroll
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import io.github.ryanwang2333.rw_player.ui.player.formatPlayerTime
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.RwTvRadii
import io.github.ryanwang2333.rw_player.ui.theme.tabularTextStyle
import kotlinx.coroutines.launch

/**
 * 1:1 对齐 Windows 桌面端 `app/lib/ui/desktop/music_page.dart` 的无损音乐页：
 * - 深炭黑无冗余外框单层曲目列表（`54.dp` 舒适行高、当前播放在 `primary@15%` 柔和底条高亮）；
 * - 超过 50 首时轻量分批加载保护 TV 内存；
 * - 全常驻单层可滚，方向键零死角零丢焦。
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
    val scope = rememberCoroutineScope()
    var loadedLimit by remember(tracks.size) { mutableIntStateOf(CatalogViewHelpers.MUSIC_LIST_BATCH_SIZE) }
    val pagedSlice = remember(tracks, loadedLimit) {
        CatalogViewHelpers.slicePagedItems(
            items = tracks,
            loadedLimit = loadedLimit,
            minBatchSize = CatalogViewHelpers.MUSIC_LIST_BATCH_SIZE,
        )
    }

    val toggleFocus = remember { FocusRequester() }
    val loadMoreFocus = remember { FocusRequester() }
    val trackRequesters = remember(pagedSlice.items.size) {
        List(pagedSlice.items.size) { FocusRequester() }
    }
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

    ProvideRwTvPivotScroll {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(RwTvColors.Background)
                .verticalScroll(pageScroll)
                .padding(horizontal = 32.dp, vertical = 22.dp),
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
                        text = "音乐",
                        color = RwTvColors.OnSurface,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    RwMetaBadge(
                        text = "${tracks.size} 首",
                        tone = RwBadgeTone.NEUTRAL,
                    )
                }
                Text(
                    text = musicRootPath.ifBlank { "/音乐" },
                    color = RwTvColors.TextMuted,
                    fontSize = 12.sp,
                )
            }

            // 顶部极简播控台（对齐桌面端 SurfaceLow + RimBorder，杜绝花哨霓虹色块）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(RwTvRadii.LG.dp))
                    .background(RwTvColors.SurfaceLow)
                    .border(1.dp, RwTvColors.RimBorder, RoundedCornerShape(RwTvRadii.LG.dp))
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
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val fmtText = activeTrack?.formatLabel
                                ?: audioState.codec.substringAfter('/').uppercase().takeIf { it.isNotBlank() }
                            if (!fmtText.isNullOrBlank()) {
                                RwMetaBadge(fmtText, RwBadgeTone.ACCENT)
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
                                RwMetaBadge("${audioState.bitDepth}-bit", RwBadgeTone.ONLINE)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(16.dp))

                    Text(
                        text = "${formatPlayerTime(audioState.positionMs)} / ${formatPlayerTime(audioState.durationMs)}",
                        color = RwTvColors.OnSurfaceVariant,
                        fontSize = 13.sp,
                        style = tabularTextStyle(FontWeight.Medium),
                    )
                }

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp),
                ) {
                    val y = size.height / 2f
                    val h = 3.dp.toPx()
                    drawLine(
                        color = Color.White.copy(alpha = 0.14f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = h,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = RwTvColors.Primary,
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
                            down = trackRequesters.firstOrNull() ?: FocusRequester.Cancel
                        },
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MusicControlPill(
                        label = if (audioState.isPlaying) "暂停" else "播放",
                        primary = true,
                        modifier = Modifier
                            .focusRequester(toggleFocus)
                            .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = { onExitLeft(toggleFocus) }),
                        onClick = onTogglePlayPause,
                    )
                    MusicControlPill(label = "上一首", primary = false, onClick = onPrevTrack)
                    MusicControlPill(label = "下一首", primary = false, onClick = onNextTrack)
                    MusicControlPill(label = "停止", primary = false, onClick = onStop)
                    Spacer(modifier = Modifier.weight(1f))
                    MusicControlPill(
                        label = if (busy) "刷新中..." else "刷新目录",
                        primary = false,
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
                        .clip(RoundedCornerShape(RwTvRadii.LG.dp))
                        .background(RwTvColors.SurfaceLow)
                        .border(1.dp, RwTvColors.RimBorder, RoundedCornerShape(RwTvRadii.LG.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "音乐目录暂无可播音频文件",
                        color = RwTvColors.TextMuted,
                        fontSize = 14.sp,
                    )
                }
            } else {
                // 1:1 复刻桌面端 `_MusicTrackRow` 无多余外框行排布
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    pagedSlice.items.forEachIndexed { idx, track ->
                        val isCurrent = idx == currentTrackIndex
                        val trackFocus = trackRequesters[idx]
                        val upTarget = if (idx == 0) toggleFocus else trackRequesters[idx - 1]
                        val downTarget = when {
                            idx < trackRequesters.lastIndex -> trackRequesters[idx + 1]
                            pagedSlice.hasMore -> loadMoreFocus
                            else -> null
                        }

                        Surface(
                            onClick = { onPlayTrackAt(idx) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .focusRequester(trackFocus)
                                .focusProperties {
                                    up = upTarget
                                    down = downTarget ?: FocusRequester.Cancel
                                }
                                .onPreviewKeyEvent { ev ->
                                    if (ev.type == KeyEventType.KeyDown) {
                                        when (ev.key) {
                                            Key.DirectionLeft -> {
                                                onExitLeft(trackFocus)
                                                true
                                            }
                                            Key.DirectionRight -> true
                                            else -> false
                                        }
                                    } else {
                                        false
                                    }
                                },
                            shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(RwTvRadii.MD.dp)),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = if (isCurrent) RwTvColors.Primary.copy(alpha = 0.15f) else Color.Transparent,
                                focusedContainerColor = if (isCurrent) RwTvColors.Primary.copy(alpha = 0.24f) else RwTvColors.HoverFill,
                                contentColor = if (isCurrent) RwTvColors.Primary else RwTvColors.OnSurface,
                                focusedContentColor = Color.White,
                            ),
                            border = ClickableSurfaceDefaults.border(
                                border = Border(border = BorderStroke(1.dp, Color.Transparent)),
                                focusedBorder = Border(border = BorderStroke(1.5.dp, RwTvColors.Primary)),
                            ),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier.width(28.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = (idx + 1).toString().padStart(2, '0'),
                                        color = if (isCurrent) RwTvColors.Primary else RwTvColors.TextMuted,
                                        fontSize = 12.sp,
                                        style = tabularTextStyle(if (isCurrent) FontWeight.SemiBold else FontWeight.Normal),
                                    )
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = track.title,
                                        color = if (isCurrent) RwTvColors.Primary else RwTvColors.OnSurface,
                                        fontSize = 14.sp,
                                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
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

                                RwMetaBadge(
                                    text = track.formatLabel,
                                    tone = if (isCurrent) RwBadgeTone.ACCENT else RwBadgeTone.NEUTRAL,
                                )

                                val sizeStr = CatalogViewHelpers.formatFileSize(track.sizeBytes)
                                Box(
                                    modifier = Modifier.width(68.dp),
                                    contentAlignment = Alignment.CenterEnd,
                                ) {
                                    Text(
                                        text = sizeStr.ifEmpty { "-" },
                                        color = RwTvColors.TextMuted,
                                        fontSize = 12.sp,
                                        style = tabularTextStyle(FontWeight.Normal),
                                    )
                                }
                            }
                        }
                    }
                }

                if (pagedSlice.hasMore) {
                    val lastTrackReq = trackRequesters.lastOrNull() ?: toggleFocus
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, bottom = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        MusicControlPill(
                            label = "加载更多（剩余 ${pagedSlice.remainingCount} 首）",
                            primary = false,
                            modifier = Modifier
                                .focusRequester(loadMoreFocus)
                                .focusProperties { up = lastTrackReq }
                                .onPreviewKeyEvent { ev ->
                                    if (ev.type == KeyEventType.KeyDown) {
                                        when (ev.key) {
                                            Key.DirectionLeft -> {
                                                onExitLeft(loadMoreFocus)
                                                true
                                            }
                                            Key.DirectionRight, Key.DirectionDown -> true
                                            else -> false
                                        }
                                    } else {
                                        false
                                    }
                                },
                            onClick = {
                                val prevCount = pagedSlice.items.size
                                loadedLimit += CatalogViewHelpers.MUSIC_LIST_BATCH_SIZE
                                scope.launch {
                                    withFrameNanos { }
                                    withFrameNanos { }
                                    trackRequesters.getOrNull(prevCount)?.let { req ->
                                        runCatching { req.requestFocus() }
                                    }
                                }
                            },
                        )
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
    primary: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(34.dp),
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(RwTvRadii.PILL.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) Color.White else RwTvColors.SurfaceHigh.copy(alpha = 0.72f),
            focusedContainerColor = if (primary) RwTvColors.Primary else RwTvColors.SurfaceHighest,
            contentColor = if (primary) RwTvColors.CinemaStageBg else RwTvColors.OnSurface,
            focusedContentColor = if (primary) RwTvColors.CinemaStageBg else Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                border = BorderStroke(
                    width = 1.dp,
                    color = if (primary) Color.Transparent else RwTvColors.RimBorder,
                ),
            ),
            focusedBorder = Border(border = BorderStroke(2.dp, RwTvColors.Primary)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}
