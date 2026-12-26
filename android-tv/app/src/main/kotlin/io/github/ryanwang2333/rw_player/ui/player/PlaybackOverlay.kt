package io.github.ryanwang2333.rw_player.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.ui.components.RwFloatingHintPill
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val OvAccent = Color(0xFF38BDF8)
private val OvWarn = Color(0xFFFBBF24)
private val OvDanger = Color(0xFFF87171)
private val OvInk = Color(0xFFF8FAFC)
private val OvInkSub = Color(0xFFCBD5E1)
private val OvInkMuted = Color(0xFF94A3B8)
private val OvPillBg = Color(0x47FFFFFF)

private val OvTabularTime = TextStyle(
    fontFeatureSettings = "tnum",
    fontWeight = FontWeight.Medium,
)

/**
 * 移植自 Wholphin `PlaybackOverlay.kt` + `PlaybackController.kt` + `PlaybackDebugOverlay.kt` 的顶层播放叠加层：
 * - 底层硬件 `SurfaceView` + 标准 `SubtitleView` + `AssSubtitleView(OVERLAY_CANVAS)` 完全独立零遮挡；
 * - **焦点锁定铁律**：仅在 HUD「隐藏 → 首次显示」、错误态出现、选单打开/关闭切换时触发一次 `requestFocus()`；
 *   HUD 已可见期间发生任何 `BUFFERING` / `PLAYING` / `PAUSED` 变化、进度跳动或轨道更新，严禁重新抢焦！
 * - **播停意图态**：按钮状态严格绑定 `state.showPlayButton`（对齐 Media3 `Util.shouldShowPlayButton`）。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PlaybackOverlay(
    state: PlayerOverlayState,
    onUserInteraction: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekStep: (deltaMs: Long) -> Unit,
    onSeekCommit: () -> Unit,
    onSeekCancel: () -> Unit,
    onSelectAudioTrack: (String) -> Unit,
    onSelectSubtitleTrack: (String) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onOpenDrawer: (PlayerDrawerKind, ControlButtonId) -> Unit,
    onCloseDrawer: () -> Unit,
    onToggleStats: () -> Unit,
    onPrevEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onOpenExternal: () -> Unit,
    onRetry: () -> Unit,
    onExit: () -> Unit,
) {
    val seekBarFocus = remember { FocusRequester() }
    val buttonRequesters = remember {
        ControlButtonId.entries.associateWith { FocusRequester() }
    }
    val playBtnFocus = buttonRequesters.getValue(ControlButtonId.PLAY_PAUSE)
    val retryBtnFocus = remember { FocusRequester() }
    val drawerFirstFocus = remember { FocusRequester() }

    var liveClock by remember { mutableStateOf(currentClockText()) }
    LaunchedEffect(Unit) {
        while (true) {
            liveClock = currentClockText()
            delay(15_000L)
        }
    }

    // 关键修复：记录上一次 (phase, hudVisible, drawer)，严禁在 HUD 已可见期间因 phase 变动或原地点击抢焦；
    // 关闭抽屉回到控制层时精准归还来源按钮焦点。
    var prevPhase by remember { mutableStateOf(PlaybackUiPhase.PREPARING) }
    var prevHudVisible by remember { mutableStateOf(false) }
    var prevDrawer by remember { mutableStateOf(PlayerDrawerKind.NONE) }

    LaunchedEffect(state.phase, state.hudVisible, state.drawer) {
        val directive = resolveHudFocusDirective(
            prevPhase = prevPhase,
            nextPhase = state.phase,
            prevHudVisible = prevHudVisible,
            nextHudVisible = state.hudVisible,
            prevDrawer = prevDrawer,
            nextDrawer = state.drawer,
            lastDrawerSourceButton = state.lastDrawerSourceButton,
        )
        prevPhase = state.phase
        prevHudVisible = state.hudVisible
        prevDrawer = state.drawer

        if (directive.target != HudFocusTarget.NONE) {
            withFrameNanos { }
            withFrameNanos { }
            when (directive.target) {
                HudFocusTarget.RETRY_BUTTON -> runCatching { retryBtnFocus.requestFocus() }
                HudFocusTarget.DRAWER -> runCatching { drawerFirstFocus.requestFocus() }
                HudFocusTarget.CONTROL_BUTTON, HudFocusTarget.PLAY_BUTTON -> {
                    val targetReq = directive.controlButtonId?.let { buttonRequesters[it] } ?: playBtnFocus
                    runCatching { targetReq.requestFocus() }.onFailure {
                        runCatching { playBtnFocus.requestFocus() }
                    }
                }
                HudFocusTarget.NONE -> Unit
            }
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

        // 左上角极客统计卡片（含实际生效的视频/音频解码器与 Seek 模式）
        AnimatedVisibility(
            visible = state.showStats && state.phase != PlaybackUiPhase.ERROR,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 38.dp, top = if (state.hudVisible) 96.dp else 28.dp),
        ) {
            PlaybackStatsCard(state)
        }

        // 居中轻量缓冲环（缓冲期间播停按钮保持「暂停」，仅此处指示正在缓冲）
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
                MinimalBufferingSpinner(modifier = Modifier.size(34.dp))
                Text(
                    text = playbackPhaseLabel(state.phase),
                    color = OvInkSub,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // HUD 隐藏态居中短时播停指示
        AnimatedVisibility(
            visible = !state.hudVisible &&
                state.phase != PlaybackUiPhase.ERROR &&
                !state.isScrubbing &&
                !state.centerPulseIcon.isNullOrBlank(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xB80E141F))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
                    .padding(horizontal = 24.dp, vertical = 16.dp),
            ) {
                if (state.centerPulseIcon == "pause") {
                    PauseIcon(color = OvInk, modifier = Modifier.size(28.dp))
                } else {
                    PlayIcon(color = OvInk, modifier = Modifier.size(28.dp))
                }
            }
        }

        // HUD 隐藏态底部防抖快退/快进预览条（Wholphin DpadSeekOverlay 风格）
        AnimatedVisibility(
            visible = !state.hudVisible &&
                state.phase != PlaybackUiPhase.ERROR &&
                state.seekPreviewMs != null,
            enter = slideInVertically { it / 2 } + fadeIn(),
            exit = slideOutVertically { it / 2 } + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 28.dp),
        ) {
            DpadMiniSeekOverlay(
                positionMs = state.seekPreviewMs ?: state.positionMs,
                bufferedMs = state.bufferedPositionMs,
                durationMs = state.durationMs,
                deltaMs = state.seekDeltaMs,
            )
        }

        // 完整 HUD 渐变层（Wholphin 风格）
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
                        .height(235.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color(0xE6070A10)),
                            ),
                        ),
                )

                // 顶栏：片名/副标题 + 右上角真实能力徽章与实时等宽时钟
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
                            color = OvInk,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val sub = state.subtitle.ifBlank { state.statusHint.orEmpty() }
                        if (sub.isNotBlank()) {
                            Text(
                                text = sub,
                                color = OvInkSub,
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
                                color = OvInk,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(OvPillBg)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = liveClock,
                            color = OvInkSub,
                            fontSize = 18.sp,
                            style = OvTabularTime,
                        )
                    }
                }

                // 底部控制区：独立防抖 SeekBar + 矢量操作排
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 44.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PlaybackSeekBar(
                        positionMs = state.positionMs,
                        bufferedMs = state.bufferedPositionMs,
                        durationMs = state.durationMs,
                        seekPreviewMs = state.seekPreviewMs,
                        seekDeltaMs = state.seekDeltaMs,
                        seekBarFocus = seekBarFocus,
                        downTarget = playBtnFocus,
                        onInteraction = onUserInteraction,
                        onSeekStep = onSeekStep,
                        onSeekCommit = onSeekCommit,
                        onSeekCancel = onSeekCancel,
                        onTogglePlayPause = onTogglePlayPause,
                    )

                    PlaybackActionRow(
                        state = state,
                        buttonRequesters = buttonRequesters,
                        seekBarFocus = seekBarFocus,
                        onInteraction = onUserInteraction,
                        onTogglePlayPause = onTogglePlayPause,
                        onPrevEpisode = onPrevEpisode,
                        onNextEpisode = onNextEpisode,
                        onOpenDrawer = onOpenDrawer,
                        onToggleStats = onToggleStats,
                        onOpenExternal = onOpenExternal,
                    )
                }
            }
        }

        // 右侧暗黑焦点选单侧栏（音轨 / 字幕 / 倍速）
        AnimatedVisibility(
            visible = state.drawer != PlayerDrawerKind.NONE && state.phase != PlaybackUiPhase.ERROR,
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            PlaybackSelectionDrawer(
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

        // 透明错误恢复卡片（绝不伪装为「已暂停」）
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
                        .border(1.dp, OvDanger.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 28.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "播放失败",
                        color = OvDanger,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "错误码：${state.errorCode ?: "PLAYBACK_ERROR"}",
                        color = OvWarn,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = state.errorMessage.orEmpty().ifBlank { "未知播放异常" },
                        color = OvInk,
                        fontSize = 14.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (state.trackSupportSummary.isNotBlank()) {
                        Text(
                            text = state.trackSupportSummary,
                            color = OvInkMuted,
                            fontSize = 12.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PlaybackIconPillButton(
                            label = "重试",
                            accent = OvAccent,
                            modifier = Modifier
                                .focusRequester(retryBtnFocus)
                                .rwHorizontalBoundary(isFirst = true, isLast = false),
                            onClick = onRetry,
                        )
                        PlaybackIconPillButton(
                            label = "切外部播放器",
                            accent = OvWarn,
                            onClick = onOpenExternal,
                        )
                        PlaybackIconPillButton(
                            label = "返回",
                            accent = OvInkSub,
                            modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                            onClick = onExit,
                        )
                    }
                }
            }
        }

        // 底部居中双击返回防误触提示胶囊（干净画面首次按返回键浮现 2 秒）
        RwFloatingHintPill(
            visible = state.exitHintVisible && !state.hudVisible && state.phase != PlaybackUiPhase.ERROR,
            message = state.exitHintMessage,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 36.dp),
        )
    }
}

@Composable
private fun PlaybackStatsCard(state: PlayerOverlayState) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xC80B0F17))
            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("播放统计", color = OvAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        val res = if (state.videoWidth > 0 && state.videoHeight > 0) "${state.videoWidth}×${state.videoHeight}" else "未解析"
        val fps = if (state.frameRate > 0.0) String.format(Locale.US, "%.2f fps", state.frameRate) else "—"
        Text("视频：${state.videoCodecFull.ifBlank { "—" }} · $res · $fps", color = OvInk, fontSize = 12.sp)
        val vDecTag = classifyDecoderLabel(state.videoDecoderName)
        val vDecText = if (state.videoDecoderName.isNotBlank()) {
            "${state.videoDecoderName}${if (vDecTag.isNotEmpty()) " ($vDecTag)" else ""}"
        } else {
            "—"
        }
        Text("视频解码：$vDecText", color = OvInkSub, fontSize = 12.sp)
        if (state.colorSpace.isNotBlank()) {
            Text("色彩：${state.colorSpace}", color = OvInkSub, fontSize = 12.sp)
        }
        Text("音频：${state.audioCodecSummary.ifBlank { "—" }}", color = OvInkSub, fontSize = 12.sp)
        if (state.audioDecoderName.isNotBlank()) {
            val aDecTag = classifyDecoderLabel(state.audioDecoderName)
            Text(
                "音频解码：${state.audioDecoderName}${if (aDecTag.isNotEmpty()) " ($aDecTag)" else ""}",
                color = OvInkMuted,
                fontSize = 11.sp,
            )
        }
        Text("寻址模式：${state.seekModeLabel} · 丢帧 ${state.droppedFrames}", color = OvInkMuted, fontSize = 11.sp)
        Text("缓冲：档位 ${state.memoryTier} · Exo ${state.cacheMb} MB", color = OvInkMuted, fontSize = 11.sp)
        Text("模式：HDR ${state.hdrMode} · AFR ${state.afrMode}", color = OvInkMuted, fontSize = 11.sp)
    }
}

@Composable
private fun MinimalBufferingSpinner(modifier: Modifier = Modifier) {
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
            color = OvAccent,
            startAngle = rotation,
            sweepAngle = 95f,
            useCenter = false,
            style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

private fun currentClockText(): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
