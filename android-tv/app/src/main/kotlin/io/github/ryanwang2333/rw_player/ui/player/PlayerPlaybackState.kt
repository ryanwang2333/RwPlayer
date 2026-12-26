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
    AUDIO,
    SUBTITLE,
    SPEED,
}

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
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val seekPreviewMs: Long? = null,
    val seekDeltaMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val resolutionBadge: String? = null,
    val videoCodecBadge: String? = null,
    val hdrBadge: String? = null,
    val subtitleBadge: String? = null,
    val audioCodecSummary: String = "",
    val videoCodecFull: String = "",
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
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val trackSupportSummary: String = "",
    val audioTracks: List<TrackOption> = emptyList(),
    val subtitleTracks: List<TrackOption> = emptyList(),
    val hasPrevEpisode: Boolean = false,
    val hasNextEpisode: Boolean = false,
    val hudVisible: Boolean = true,
    val drawer: PlayerDrawerKind = PlayerDrawerKind.NONE,
    val showStats: Boolean = false,
    val centerPulseIcon: String? = null,
) {
    val badges: List<String>
        get() = listOfNotNull(resolutionBadge, videoCodecBadge, hdrBadge, subtitleBadge)
            .filter { it.isNotBlank() }

    val displayPositionMs: Long
        get() = (seekPreviewMs ?: positionMs).coerceAtLeast(0L)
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
        raw.contains("dolby-vision") || raw.contains("dvhe") || raw.contains("dvh1") -> "DV"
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
