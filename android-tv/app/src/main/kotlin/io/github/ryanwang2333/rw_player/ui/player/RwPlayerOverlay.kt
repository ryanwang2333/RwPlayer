package io.github.ryanwang2333.rw_player.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val AccentCyan = Color(0xFF38BDF8)
private val AccentEmerald = Color(0xFF34D399)
private val AccentWarn = Color(0xFFFBBF24)
private val AccentDanger = Color(0xFFF87171)
private val InkPrimary = Color(0xFFF8FAFC)
private val InkSecondary = Color(0xFFCBD5E1)
private val InkMuted = Color(0xFF94A3B8)
private val DrawerBg = Color(0xEB10151F)
private val PillBg = Color(0x47FFFFFF)

private val TabularTimeStyle = TextStyle(
    fontFeatureSettings = "tnum",
    fontWeight = FontWeight.Medium,
)

private val SUPPORTED_SPEEDS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

/**
 * 现代 TV 影院级纯原生 Compose 覆盖层（参考 Infuse / Wholphin / VidHub 审美）：
 * - 底层硬件 SurfaceView + SubtitleView + AssSubtitleView(OVERLAY_CANVAS) 完全独立零遮挡；
 * - 顶/底柔和纵向渐变遮罩，无操作自动淡出；
 * - 支持进度条 D-Pad 聚焦快进/快退、图标化操作排、右侧磨砂选单抽屉（音轨/字幕/倍速）、
 *   可选左上角极客统计卡以及优雅的错误重试卡片。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RwPlayerOverlay(
    state: PlayerOverlayState,
    onUserInteraction: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekStep: (deltaMs: Long, commit: Boolean) -> Unit,
    onSelectAudioTrack: (String) -> Unit,
    onSelectSubtitleTrack: (String) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onOpenDrawer: (PlayerDrawerKind) -> Unit,
    onCloseDrawer: () -> Unit,
    onToggleStats: () -> Unit,
    onPrevEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onOpenExternal: () -> Unit,
    onRetry: () -> Unit,
    onExit: () -> Unit,
) {
    val seekBarFocus = remember { FocusRequester() }
    val playBtnFocus = remember { FocusRequester() }
    val retryBtnFocus = remember { FocusRequester() }
    val drawerFirstFocus = remember { FocusRequester() }

    var liveClock by remember { mutableStateOf(currentClockText()) }
    LaunchedEffect(Unit) {
        while (true) {
            liveClock = currentClockText()
            delay(15_000L)
        }
    }

    // 根据状态精准落焦
    LaunchedEffect(state.phase, state.hudVisible, state.drawer) {
        withFrameNanos { }
        withFrameNanos { }
        when {
            state.phase == PlaybackUiPhase.ERROR -> runCatching { retryBtnFocus.requestFocus() }
            state.drawer != PlayerDrawerKind.NONE -> runCatching { drawerFirstFocus.requestFocus() }
            state.hudVisible -> runCatching { playBtnFocus.requestFocus() }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 顶部柔和告警条（例如 DV P5 不兼容）
        AnimatedVisibility(
            visible = !state.warningBanner.isNullOrBlank() && state.phase != PlaybackUiPhase.ERROR,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 20.dp, start = 48.dp, end = 48.dp),
        ) {
            Text(
                text = state.warningBanner.orEmpty(),
                color = Color.White,
                fontSize = 13.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xD992400E))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        // 左上角可选极客统计卡片（默认关闭）
        AnimatedVisibility(
            visible = state.showStats && state.phase != PlaybackUiPhase.ERROR,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 38.dp, top = if (state.hudVisible) 96.dp else 30.dp),
        ) {
            StatsOverlayCard(state)
        }

        // 居中轻量缓冲环
        AnimatedVisibility(
            visible = state.phase == PlaybackUiPhase.BUFFERING || state.phase == PlaybackUiPhase.PREPARING,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0x880B0E14))
                    .padding(horizontal = 24.dp, vertical = 18.dp),
            ) {
                MinimalSpinner(modifier = Modifier.size(34.dp))
                Text(
                    text = playbackPhaseLabel(state.phase),
                    color = InkSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // HUD 隐藏时的居中短时操作指示徽章（播放/暂停/快进快退）
        AnimatedVisibility(
            visible = !state.hudVisible &&
                state.phase != PlaybackUiPhase.ERROR &&
                (state.seekPreviewMs != null || !state.centerPulseIcon.isNullOrBlank()),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            val label = if (state.seekPreviewMs != null) {
                val sign = if (state.seekDeltaMs >= 0L) "+" else ""
                val sec = state.seekDeltaMs / 1000L
                "${formatPlayerTime(state.seekPreviewMs)}  (${sign}${sec}s)"
            } else {
                state.centerPulseIcon.orEmpty()
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xB80E141F))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
                    .padding(horizontal = 26.dp, vertical = 12.dp),
            ) {
                Text(
                    text = label,
                    color = InkPrimary,
                    fontSize = 18.sp,
                    style = TabularTimeStyle,
                )
            }
        }

        // 完整 HUD 渐变层
        AnimatedVisibility(
            visible = state.hudVisible && state.phase != PlaybackUiPhase.ERROR,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // 顶部渐变遮罩
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color(0xCC070A10), Color.Transparent),
                            ),
                        ),
                )
                // 底部渐变遮罩
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color(0xE0070A10)),
                            ),
                        ),
                )

                // 顶栏：片名 + 右侧时钟与真实能力徽章
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 44.dp, vertical = 28.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = state.title.ifBlank { "RwPlayer" },
                            color = InkPrimary,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val sub = state.subtitle.ifBlank { state.statusHint.orEmpty() }
                        if (sub.isNotBlank()) {
                            Text(
                                text = sub,
                                color = InkSecondary,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(24.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.badges.forEach { badge ->
                            Text(
                                text = badge,
                                color = InkPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(PillBg)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = liveClock,
                            color = InkSecondary,
                            fontSize = 18.sp,
                            style = TabularTimeStyle,
                        )
                    }
                }

                // 底部进度条与操作排
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 44.dp, vertical = 26.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // 进度条行
                    PlayerProgressBar(
                        positionMs = state.displayPositionMs,
                        bufferedMs = state.bufferedPositionMs,
                        durationMs = state.durationMs,
                        seekPreviewActive = state.seekPreviewMs != null,
                        seekBarFocus = seekBarFocus,
                        downTarget = playBtnFocus,
                        onInteraction = onUserInteraction,
                        onSeekStep = onSeekStep,
                        onTogglePlayPause = onTogglePlayPause,
                    )

                    // 操作按钮排（左对齐，FirstItem）
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusGroup()
                            .focusProperties {
                                up = seekBarFocus
                            },
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HudActionButton(
                            label = if (state.isPlaying) "⏸ 暂停" else "▶ 播放",
                            accent = AccentCyan,
                            modifier = Modifier
                                .focusRequester(playBtnFocus)
                                .rwHorizontalBoundary(isFirst = true, isLast = false),
                            onClick = {
                                onUserInteraction()
                                onTogglePlayPause()
                            },
                        )
                        if (state.hasPrevEpisode) {
                            HudActionButton(
                                label = "⏮ 上一集",
                                accent = InkSecondary,
                                onClick = {
                                    onUserInteraction()
                                    onPrevEpisode()
                                },
                            )
                        }
                        if (state.hasNextEpisode) {
                            HudActionButton(
                                label = "⏭ 下一集",
                                accent = InkSecondary,
                                onClick = {
                                    onUserInteraction()
                                    onNextEpisode()
                                },
                            )
                        }
                        HudActionButton(
                            label = "♪ 音轨",
                            accent = InkSecondary,
                            onClick = {
                                onUserInteraction()
                                onOpenDrawer(PlayerDrawerKind.AUDIO)
                            },
                        )
                        HudActionButton(
                            label = "CC 字幕",
                            accent = InkSecondary,
                            onClick = {
                                onUserInteraction()
                                onOpenDrawer(PlayerDrawerKind.SUBTITLE)
                            },
                        )
                        val speedStr = if (state.playbackSpeed == 1.0f) "1.0x" else "${state.playbackSpeed}x"
                        HudActionButton(
                            label = "倍速 $speedStr",
                            accent = InkSecondary,
                            onClick = {
                                onUserInteraction()
                                onOpenDrawer(PlayerDrawerKind.SPEED)
                            },
                        )
                        HudActionButton(
                            label = if (state.showStats) "统计 · 开" else "统计",
                            accent = if (state.showStats) AccentEmerald else InkSecondary,
                            onClick = {
                                onUserInteraction()
                                onToggleStats()
                            },
                        )
                        HudActionButton(
                            label = "外部播放",
                            accent = AccentWarn,
                            modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                            onClick = {
                                onUserInteraction()
                                onOpenExternal()
                            },
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        if (state.phase == PlaybackUiPhase.SUPPRESSED) {
                            Text(
                                text = "等待音频焦点",
                                color = AccentWarn,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }

        // 右侧磨砂选单抽屉（音轨 / 字幕 / 倍速）
        AnimatedVisibility(
            visible = state.drawer != PlayerDrawerKind.NONE && state.phase != PlaybackUiPhase.ERROR,
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            SelectionDrawer(
                drawer = state.drawer,
                state = state,
                firstFocus = drawerFirstFocus,
                onSelectAudio = {
                    onSelectAudioTrack(it)
                    onCloseDrawer()
                },
                onSelectSubtitle = {
                    onSelectSubtitleTrack(it)
                    onCloseDrawer()
                },
                onSelectSpeed = {
                    onSelectSpeed(it)
                    onCloseDrawer()
                },
                onClose = onCloseDrawer,
            )
        }

        // 透明错误兜底卡片（绝不假装「已暂停」）
        AnimatedVisibility(
            visible = state.phase == PlaybackUiPhase.ERROR,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xD9070A10)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .width(560.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF141B26))
                        .border(1.dp, AccentDanger.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 28.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "播放失败",
                        color = AccentDanger,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "错误码：${state.errorCode ?: "PLAYBACK_ERROR"}",
                        color = AccentWarn,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = state.errorMessage.orEmpty().ifBlank { "未知播放异常" },
                        color = InkPrimary,
                        fontSize = 14.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (state.trackSupportSummary.isNotBlank()) {
                        Text(
                            text = state.trackSupportSummary,
                            color = InkMuted,
                            fontSize = 12.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        HudActionButton(
                            label = "重试",
                            accent = AccentCyan,
                            modifier = Modifier
                                .focusRequester(retryBtnFocus)
                                .rwHorizontalBoundary(isFirst = true, isLast = false),
                            onClick = onRetry,
                        )
                        HudActionButton(
                            label = "切外部播放器",
                            accent = AccentWarn,
                            onClick = onOpenExternal,
                        )
                        HudActionButton(
                            label = "返回",
                            accent = InkSecondary,
                            modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                            onClick = onExit,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerProgressBar(
    positionMs: Long,
    bufferedMs: Long,
    durationMs: Long,
    seekPreviewActive: Boolean,
    seekBarFocus: FocusRequester,
    downTarget: FocusRequester,
    onInteraction: () -> Unit,
    onSeekStep: (deltaMs: Long, commit: Boolean) -> Unit,
    onTogglePlayPause: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val safeDur = durationMs.coerceAtLeast(1L)
    val progressRatio = (positionMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)
    val bufferedRatio = (bufferedMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = formatPlayerTime(positionMs),
            color = if (seekPreviewActive || focused) AccentCyan else InkPrimary,
            fontSize = 14.sp,
            style = TabularTimeStyle,
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .height(26.dp)
                .focusRequester(seekBarFocus)
                .focusProperties {
                    down = downTarget
                }
                .onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown) {
                        when (ev.key) {
                            Key.DirectionLeft -> {
                                onInteraction()
                                onSeekStep(-10_000L, false)
                                true
                            }
                            Key.DirectionRight -> {
                                onInteraction()
                                onSeekStep(10_000L, false)
                                true
                            }
                            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                onInteraction()
                                onTogglePlayPause()
                                true
                            }
                            else -> false
                        }
                    } else if (ev.type == KeyEventType.KeyUp) {
                        when (ev.key) {
                            Key.DirectionLeft, Key.DirectionRight -> {
                                onSeekStep(0L, true)
                                true
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                }
                .focusable(),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(16.dp),
            ) {
                val trackY = size.height / 2f
                val trackH = if (focused) 6.dp.toPx() else 4.dp.toPx()
                // 底轨
                drawLine(
                    color = Color(0x4DFFFFFF),
                    start = Offset(0f, trackY),
                    end = Offset(size.width, trackY),
                    strokeWidth = trackH,
                    cap = StrokeCap.Round,
                )
                // 缓冲轨
                if (bufferedRatio > 0f) {
                    drawLine(
                        color = Color(0x88CBD5E1),
                        start = Offset(0f, trackY),
                        end = Offset(size.width * bufferedRatio, trackY),
                        strokeWidth = trackH,
                        cap = StrokeCap.Round,
                    )
                }
                // 已播轨
                val playedX = size.width * progressRatio
                drawLine(
                    color = AccentCyan,
                    start = Offset(0f, trackY),
                    end = Offset(playedX, trackY),
                    strokeWidth = trackH,
                    cap = StrokeCap.Round,
                )
                // 滑块圆点
                if (focused) {
                    drawCircle(
                        color = AccentCyan.copy(alpha = 0.35f),
                        radius = 10.dp.toPx(),
                        center = Offset(playedX, trackY),
                    )
                }
                drawCircle(
                    color = Color.White,
                    radius = if (focused) 6.dp.toPx() else 4.dp.toPx(),
                    center = Offset(playedX, trackY),
                )
            }
        }

        val remainingMs = (durationMs - positionMs).coerceAtLeast(0L)
        Text(
            text = if (durationMs > 0L) "${formatPlayerTime(durationMs)}  -${formatPlayerTime(remainingMs)}"
            else "00:00",
            color = InkSecondary,
            fontSize = 14.sp,
            style = TabularTimeStyle,
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SelectionDrawer(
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
            .width(340.dp)
            .fillMaxHeight()
            .background(DrawerBg)
            .border(width = 1.dp, color = Color(0x26FFFFFF))
            .padding(horizontal = 20.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                color = InkPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "返回关闭",
                color = InkMuted,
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
                        Text("暂无可选音轨", color = InkMuted, fontSize = 13.sp)
                    } else {
                        state.audioTracks.forEachIndexed { idx, opt ->
                            DrawerRowItem(
                                label = opt.label,
                                meta = opt.meta,
                                selected = opt.selected,
                                modifier = if (idx == 0) Modifier.focusRequester(firstFocus) else Modifier,
                                onClick = { onSelectAudio(opt.id) },
                            )
                        }
                    }
                }
                PlayerDrawerKind.SUBTITLE -> {
                    state.subtitleTracks.forEachIndexed { idx, opt ->
                        DrawerRowItem(
                            label = opt.label,
                            meta = opt.meta,
                            selected = opt.selected,
                            modifier = if (idx == 0) Modifier.focusRequester(firstFocus) else Modifier,
                            onClick = { onSelectSubtitle(opt.id) },
                        )
                    }
                }
                PlayerDrawerKind.SPEED -> {
                    SUPPORTED_SPEEDS.forEachIndexed { idx, spd ->
                        DrawerRowItem(
                            label = "${spd}x",
                            meta = if (spd == 1.0f) "默认" else "",
                            selected = kotlin.math.abs(state.playbackSpeed - spd) < 0.01f,
                            modifier = if (idx == 0) Modifier.focusRequester(firstFocus) else Modifier,
                            onClick = { onSelectSpeed(spd) },
                        )
                    }
                }
                PlayerDrawerKind.NONE -> Unit
            }
        }

        HudActionButton(
            label = "关闭",
            accent = InkSecondary,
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
private fun DrawerRowItem(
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
            containerColor = if (selected) AccentCyan.copy(alpha = 0.22f) else Color(0xFF1A2232),
            focusedContainerColor = AccentCyan,
            contentColor = InkPrimary,
            focusedContentColor = Color(0xFF06131E),
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                border = BorderStroke(
                    width = 1.dp,
                    color = if (selected) AccentCyan else Color(0x22FFFFFF),
                ),
            ),
            focusedBorder = Border(border = BorderStroke(2.dp, Color.White)),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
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
                        color = InkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatsOverlayCard(state: PlayerOverlayState) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xC20B0F17))
            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("播放统计", color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        val res = if (state.videoWidth > 0 && state.videoHeight > 0) "${state.videoWidth}×${state.videoHeight}" else "未解析"
        val fps = if (state.frameRate > 0.0) String.format(Locale.US, "%.2f fps", state.frameRate) else "—"
        Text("视频：${state.videoCodecFull.ifBlank { "—" }} · $res · $fps", color = InkPrimary, fontSize = 12.sp)
        if (state.colorSpace.isNotBlank()) {
            Text("色彩：${state.colorSpace}", color = InkSecondary, fontSize = 12.sp)
        }
        Text("音频：${state.audioCodecSummary.ifBlank { "—" }}", color = InkSecondary, fontSize = 12.sp)
        Text("缓冲：档位 ${state.memoryTier} · Exo ${state.cacheMb} MB", color = InkMuted, fontSize = 11.sp)
        Text("模式：HDR ${state.hdrMode} · AFR ${state.afrMode}", color = InkMuted, fontSize = 11.sp)
    }
}

@Composable
private fun MinimalSpinner(modifier: Modifier = Modifier) {
    var rotation by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            rotation = (rotation + 12f) % 360f
            delay(16L)
        }
    }
    Canvas(modifier = modifier) {
        drawArc(
            color = Color(0x33FFFFFF),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round),
        )
        drawArc(
            color = AccentCyan,
            startAngle = rotation,
            sweepAngle = 95f,
            useCenter = false,
            style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HudActionButton(
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.colors(
            containerColor = Color(0x99161E2C),
            contentColor = InkPrimary,
            focusedContainerColor = accent,
            focusedContentColor = Color(0xFF06131E),
        ),
        border = ButtonDefaults.border(
            border = Border(border = BorderStroke(1.dp, Color(0x33FFFFFF))),
            focusedBorder = Border(border = BorderStroke(2.dp, Color.White)),
        ),
        scale = ButtonDefaults.scale(focusedScale = 1.05f),
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

private fun currentClockText(): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
