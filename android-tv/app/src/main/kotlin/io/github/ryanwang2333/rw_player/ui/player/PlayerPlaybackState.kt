package io.github.ryanwang2333.rw_player.ui.player

import java.util.Locale

enum class PlaybackUiPhase {
    PREPARING,
    BUFFERING,
    PLAYING,
    PAUSED,
    SUPPRESSED,
    ENDED,
    ERROR,
}

enum class PlayerDrawerKind {
    NONE,
    EPISODES,
    AUDIO,
    SUBTITLE,
    SPEED,
    ASPECT,
}

/**
 * 底部操作排来源按钮标识（Step 3 收尾精修）：
 * - 打开音轨/字幕/倍速/选集/画面抽屉时记录来源按钮，关闭抽屉回到控制层时精准归还焦点；
 * - 原地点击「统计」等开关按钮时严禁重置焦点。
 */
enum class ControlButtonId {
    PLAY_PAUSE,
    PREV,
    NEXT,
    EPISODES,
    AUDIO,
    SUBTITLE,
    SPEED,
    ASPECT,
    STATS,
    EXTERNAL,
}

data class PlayerEpisodeSlot(
    val index: Int,
    val label: String,
    val subLabel: String = "",
    val isCurrent: Boolean = false,
)

data class TrackOption(
    val id: String,
    val label: String,
    val meta: String = "",
    val selected: Boolean = false,
)

data class PlayerOverlayState(
    val title: String = "",
    val subtitle: String = "",
    val phase: PlaybackUiPhase = PlaybackUiPhase.PREPARING,
    /**
     * 播放/暂停按钮唯一意图态真源（严格对齐 Media3 `Util.shouldShowPlayButton(player)`）：
     * - `true`：展示「播放」图标（用户已暂停 / 已播完 / 报错 / 音频焦点抑制）
     * - `false`：展示「暂停」图标（用户意图播放中，即使正处于 BUFFERING / PREPARING 也绝不翻回「播放」）
     */
    val showPlayButton: Boolean = true,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val seekPreviewMs: Long? = null,
    val seekDeltaMs: Long = 0L,
    val isScrubbing: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val resolutionBadge: String? = null,
    val videoCodecBadge: String? = null,
    val hdrBadge: String? = null,
    val subtitleBadge: String? = null,
    val subtitleEngineLabel: String = "标准(SubtitleView)",
    val subtitleTrackFormatSummary: String = "未选择",
    val subtitleLibassSummary: String = "",
    val audioCodecSummary: String = "",
    val videoCodecFull: String = "",
    val videoDecoderName: String = "",
    val audioDecoderName: String = "",
    val droppedFrames: Int = 0,
    val seekModeLabel: String = "PREVIOUS_SYNC",
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val frameRate: Double = 0.0,
    val colorSpace: String = "",
    val memoryTier: String = "standard",
    val cacheMb: Int = 32,
    val hdrMode: String = "auto",
    val afrMode: String = "seamless",
    val warningBanner: String? = null,
    val statusHint: String? = null,
    val exitHintVisible: Boolean = false,
    val exitHintMessage: String = "再按一次返回键退出播放",
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val trackSupportSummary: String = "",
    val audioTracks: List<TrackOption> = emptyList(),
    val subtitleTracks: List<TrackOption> = emptyList(),
    val episodes: List<PlayerEpisodeSlot> = emptyList(),
    val aspectRatioMode: String = "fit",
    val autoPlayCountdownSec: Int? = null,
    val proxyTelemetrySummary: String = "",
    val hasPrevEpisode: Boolean = false,
    val hasNextEpisode: Boolean = false,
    val hudVisible: Boolean = true,
    val drawer: PlayerDrawerKind = PlayerDrawerKind.NONE,
    val lastDrawerSourceButton: ControlButtonId? = null,
    val showStats: Boolean = false,
    val centerPulseIcon: String? = null,
) {
    val badges: List<String>
        get() = listOfNotNull(resolutionBadge, videoCodecBadge, hdrBadge, subtitleBadge)
            .filter { it.isNotBlank() }
            .distinct()

    val displayPositionMs: Long
        get() = (seekPreviewMs ?: positionMs).coerceAtLeast(0L)
}

/**
 * 纯 Kotlin 播放意图判定（等价对齐 Media3 `Util.shouldShowPlayButton(player)` 逻辑，便于 JVM 单元测试）：
 * - 铁律：只要 `playWhenReady == true` 且未结束/未报错/未被抑制，即使处于 `STATE_BUFFERING` 或 `STATE_IDLE`
 *   也返回 `false`（显示「暂停」按钮），彻底杜绝缓冲卡顿时按钮图标闪回「播放」。
 */
fun resolveShouldShowPlayButton(
    playbackState: Int,
    playWhenReady: Boolean,
    playbackSuppressionReason: Int,
    hasError: Boolean,
): Boolean = when {
    hasError -> true
    playbackState == 4 -> true // STATE_ENDED
    playbackState == 1 && !playWhenReady -> true // STATE_IDLE & not ready to play
    playbackSuppressionReason != 0 -> true // suppressed (e.g. transient audio focus loss)
    else -> !playWhenReady
}

/**
 * 纯 Kotlin 播放器 UI 状态映射函数（严格对齐 ExoPlayer 常量值，便于 JVM 单元测试）。
 * - `STATE_IDLE = 1`, `STATE_BUFFERING = 2`, `STATE_READY = 3`, `STATE_ENDED = 4`
 * - `PLAYBACK_SUPPRESSION_REASON_NONE = 0`
 * - 铁律：一旦存在真实错误（`hasError == true`），永远返回 `ERROR`，绝不误标为「已暂停」。
 */
fun resolvePlaybackPhase(
    playbackState: Int,
    playWhenReady: Boolean,
    isPlaying: Boolean,
    playbackSuppressionReason: Int,
    hasError: Boolean,
): PlaybackUiPhase = when {
    hasError -> PlaybackUiPhase.ERROR
    playbackState == 4 -> PlaybackUiPhase.ENDED
    playbackState == 2 -> PlaybackUiPhase.BUFFERING
    playbackState == 1 -> PlaybackUiPhase.PREPARING
    playbackSuppressionReason != 0 && playWhenReady -> PlaybackUiPhase.SUPPRESSED
    isPlaying || (playbackState == 3 && playWhenReady && playbackSuppressionReason == 0) -> PlaybackUiPhase.PLAYING
    playbackState == 3 -> PlaybackUiPhase.PAUSED
    else -> PlaybackUiPhase.PREPARING
}

fun playbackPhaseLabel(phase: PlaybackUiPhase): String = when (phase) {
    PlaybackUiPhase.PREPARING -> "准备中"
    PlaybackUiPhase.BUFFERING -> "缓冲中"
    PlaybackUiPhase.PLAYING -> "播放中"
    PlaybackUiPhase.PAUSED -> "已暂停"
    PlaybackUiPhase.SUPPRESSED -> "等待音频焦点"
    PlaybackUiPhase.ENDED -> "已播完"
    PlaybackUiPhase.ERROR -> "播放失败"
}

/**
 * 移植自 Wholphin `SeekAcceleration.kt` 的长按快进/快退加速曲线。
 */
const val HOLD_TO_SEEK_REPEAT_START_COUNT = 6

fun calculateSeekAccelerationMultiplier(
    repeatCount: Int,
    durationMs: Long,
): Int {
    if (repeatCount <= 0 || durationMs <= 0L) return 1
    val scaledRepeatCount = repeatCount / 3
    if (scaledRepeatCount <= 0) return 1
    val durationMinutes = durationMs / 60_000L
    return when {
        durationMinutes < 30 -> if (scaledRepeatCount < 30) 1 else 2
        durationMinutes < 90 -> when {
            scaledRepeatCount < 13 -> 1
            scaledRepeatCount < 50 -> 2
            scaledRepeatCount < 75 -> 3
            else -> 4
        }
        durationMinutes < 150 -> when {
            scaledRepeatCount < 20 -> 1
            scaledRepeatCount < 40 -> 2
            scaledRepeatCount < 60 -> 4
            else -> 6
        }
        else -> when {
            scaledRepeatCount < 20 -> 1
            scaledRepeatCount < 40 -> 3
            scaledRepeatCount < 60 -> 6
            else -> 10
        }
    }
}

/**
 * Wholphin 式防抖 Seek 状态机（纯 Kotlin，可完整 JVM 单测）。
 */
class DebouncedSeekStateMachine {
    var previewPositionMs: Long? = null
        private set

    var deltaMs: Long = 0L
        private set

    val isScrubbing: Boolean
        get() = previewPositionMs != null

    fun step(
        currentPositionMs: Long,
        durationMs: Long,
        stepDeltaMs: Long,
    ): Long {
        val safeCurrent = currentPositionMs.coerceAtLeast(0L)
        val safeMax = if (durationMs > 0L) durationMs else Long.MAX_VALUE
        val base = previewPositionMs ?: safeCurrent
        val next = (base + stepDeltaMs).coerceIn(0L, safeMax)
        val actualDelta = next - base
        previewPositionMs = next
        deltaMs += actualDelta
        return next
    }

    fun consumeCommit(): Long? {
        val target = previewPositionMs ?: return null
        previewPositionMs = null
        deltaMs = 0L
        return target
    }

    fun cancel(): Boolean {
        if (previewPositionMs == null) return false
        previewPositionMs = null
        deltaMs = 0L
        return true
    }
}

enum class HudFocusTarget {
    NONE,
    PLAY_BUTTON,
    CONTROL_BUTTON,
    DRAWER,
    RETRY_BUTTON,
}

data class PlayerFocusDirective(
    val target: HudFocusTarget,
    val controlButtonId: ControlButtonId? = null,
)

/**
 * 播放器 HUD 焦点落点策略（纯 Kotlin，可完整 JVM 单测）：
 * - 铁律 1：仅在「隐藏 → 首次显示」、进入 ERROR、打开选单抽屉、或从选单关闭返回控制层时请求一次焦点；
 * - 铁律 2：关闭抽屉回到控制层时，焦点精准归还给 `lastDrawerSourceButton`（例如从「倍速」进抽屉，返回仍在「倍速」）；
 * - 铁律 3：HUD 已可见期间任何 `BUFFERING`/`PLAYING`/`PAUSED` 状态变更、点击「统计」原地切换等均返回 `NONE`。
 */
fun resolveHudFocusDirective(
    prevPhase: PlaybackUiPhase,
    nextPhase: PlaybackUiPhase,
    prevHudVisible: Boolean,
    nextHudVisible: Boolean,
    prevDrawer: PlayerDrawerKind,
    nextDrawer: PlayerDrawerKind,
    lastDrawerSourceButton: ControlButtonId? = null,
): PlayerFocusDirective = when {
    nextPhase == PlaybackUiPhase.ERROR && prevPhase != PlaybackUiPhase.ERROR ->
        PlayerFocusDirective(HudFocusTarget.RETRY_BUTTON)
    nextPhase == PlaybackUiPhase.ERROR ->
        PlayerFocusDirective(HudFocusTarget.NONE)
    nextDrawer != PlayerDrawerKind.NONE && nextDrawer != prevDrawer ->
        PlayerFocusDirective(HudFocusTarget.DRAWER)
    nextDrawer != PlayerDrawerKind.NONE ->
        PlayerFocusDirective(HudFocusTarget.NONE)
    !prevHudVisible && nextHudVisible ->
        PlayerFocusDirective(HudFocusTarget.CONTROL_BUTTON, ControlButtonId.PLAY_PAUSE)
    prevDrawer != PlayerDrawerKind.NONE && nextHudVisible ->
        PlayerFocusDirective(
            HudFocusTarget.CONTROL_BUTTON,
            lastDrawerSourceButton ?: ControlButtonId.PLAY_PAUSE,
        )
    else ->
        PlayerFocusDirective(HudFocusTarget.NONE)
}

/** 兼容旧单测入口。 */
fun resolveHudFocusTarget(
    prevPhase: PlaybackUiPhase,
    nextPhase: PlaybackUiPhase,
    prevHudVisible: Boolean,
    nextHudVisible: Boolean,
    prevDrawer: PlayerDrawerKind,
    nextDrawer: PlayerDrawerKind,
): HudFocusTarget {
    val directive = resolveHudFocusDirective(
        prevPhase = prevPhase,
        nextPhase = nextPhase,
        prevHudVisible = prevHudVisible,
        nextHudVisible = nextHudVisible,
        prevDrawer = prevDrawer,
        nextDrawer = nextDrawer,
        lastDrawerSourceButton = null,
    )
    return if (directive.target == HudFocusTarget.CONTROL_BUTTON) {
        HudFocusTarget.PLAY_BUTTON
    } else {
        directive.target
    }
}

/**
 * 播放器返回键行为枚举（纯 Kotlin，可完整 JVM 单测）。
 */
enum class PlayerBackAction {
    EXIT_DIRECT,
    CLOSE_DRAWER,
    CANCEL_SEEK,
    HIDE_HUD,
    SHOW_EXIT_PROMPT,
    EXIT_CONFIRMED,
}

fun resolvePlayerBackAction(
    phase: PlaybackUiPhase,
    drawer: PlayerDrawerKind,
    isScrubbing: Boolean,
    hudVisible: Boolean,
    isSecondBackWithinWindow: Boolean,
): PlayerBackAction = when {
    phase == PlaybackUiPhase.ERROR -> PlayerBackAction.EXIT_DIRECT
    drawer != PlayerDrawerKind.NONE -> PlayerBackAction.CLOSE_DRAWER
    isScrubbing -> PlayerBackAction.CANCEL_SEEK
    hudVisible -> PlayerBackAction.HIDE_HUD
    isSecondBackWithinWindow -> PlayerBackAction.EXIT_CONFIRMED
    else -> PlayerBackAction.SHOW_EXIT_PROMPT
}

/**
 * HUD 自动隐藏判定：拖动进度条、选单展开、报错、非播放态时绝不自动隐藏。
 */
fun shouldScheduleHudAutoHide(
    phase: PlaybackUiPhase,
    drawer: PlayerDrawerKind,
    isScrubbing: Boolean,
    hudVisible: Boolean,
): Boolean = hudVisible &&
    drawer == PlayerDrawerKind.NONE &&
    !isScrubbing &&
    phase == PlaybackUiPhase.PLAYING

fun formatPlayerTime(ms: Long): String {
    val totalSec = ms.coerceAtLeast(0L) / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

fun formatShortCodecBadge(mimeOrCodecs: String?): String? {
    val raw = mimeOrCodecs?.lowercase(Locale.US).orEmpty()
    return when {
        raw.contains("hevc") || raw.contains("h265") || raw.contains("hvc") || raw.contains("hev") -> "HEVC"
        raw.contains("av01") || raw.contains("av1") -> "AV1"
        raw.contains("avc") || raw.contains("h264") -> "H.264"
        raw.contains("vp9") -> "VP9"
        // dvhe/dvh1/dolby-vision 属于 HDR 格式标签，统一由 hdrBadge 展示 "DV"，避免右上角出现双 DV
        raw.contains("dolby-vision") || raw.contains("dvhe") || raw.contains("dvh1") -> null
        else -> null
    }
}

fun formatResolutionBadge(width: Int, height: Int): String? = when {
    width >= 3600 || height >= 2000 -> "4K"
    width >= 2400 || height >= 1350 -> "2K"
    width >= 1800 || height >= 1000 -> "1080P"
    width >= 1200 || height >= 700 -> "720P"
    width > 0 && height > 0 -> "${height}P"
    else -> null
}

fun classifyDecoderLabel(decoderName: String): String {
    val lower = decoderName.trim().lowercase(Locale.US)
    return when {
        lower.isEmpty() -> ""
        lower.contains("ffmpeg") -> "FFmpeg软解"
        lower.contains("c2.android") || lower.contains("omx.google") || lower.contains("sw") -> "系统软解"
        else -> "硬解/直通"
    }
}
