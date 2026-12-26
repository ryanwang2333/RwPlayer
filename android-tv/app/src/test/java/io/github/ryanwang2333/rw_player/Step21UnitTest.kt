package io.github.ryanwang2333.rw_player

import io.github.ryanwang2333.rw_player.data.AppSettings
import io.github.ryanwang2333.rw_player.ui.components.resolveEditingOnSubtreeFocusChange
import io.github.ryanwang2333.rw_player.ui.player.PlaybackUiPhase
import io.github.ryanwang2333.rw_player.ui.player.formatPlayerTime
import io.github.ryanwang2333.rw_player.ui.player.formatResolutionBadge
import io.github.ryanwang2333.rw_player.ui.player.formatShortCodecBadge
import io.github.ryanwang2333.rw_player.ui.player.playbackPhaseLabel
import io.github.ryanwang2333.rw_player.ui.player.resolvePlaybackPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Step21UnitTest {
    @Test
    fun textFieldBlurClearsEditingStateToPreventStaleGreenBorder() {
        assertTrue(resolveEditingOnSubtreeFocusChange(currentlyEditing = true, subtreeHasFocus = true))
        assertFalse(resolveEditingOnSubtreeFocusChange(currentlyEditing = true, subtreeHasFocus = false))
        assertFalse(resolveEditingOnSubtreeFocusChange(currentlyEditing = false, subtreeHasFocus = true))
        assertFalse(resolveEditingOnSubtreeFocusChange(currentlyEditing = false, subtreeHasFocus = false))
    }

    @Test
    fun serverUrlPrefillAndBareSchemeValidation() {
        assertEquals("https://", AppSettings.initialServerUrlInput(""))
        assertEquals("https://", AppSettings.initialServerUrlInput("   "))
        assertEquals("http://192.168.1.2:5244", AppSettings.initialServerUrlInput("http://192.168.1.2:5244"))

        assertFalse(AppSettings.isValidServerUrl(""))
        assertFalse(AppSettings.isValidServerUrl("https://"))
        assertFalse(AppSettings.isValidServerUrl("http://"))
        assertFalse(AppSettings.isValidServerUrl("https:///"))
        assertTrue(AppSettings.isValidServerUrl("https://drive.rwgeek.com"))
        assertTrue(AppSettings.isValidServerUrl("http://192.168.1.2:5244"))
    }

    @Test
    fun playbackPhaseNeverMasksErrorOrIdleAsPaused() {
        // 有真实错误时无论 ExoPlayer 退到什么状态都必须是 ERROR
        assertEquals(
            PlaybackUiPhase.ERROR,
            resolvePlaybackPhase(playbackState = 1, playWhenReady = true, isPlaying = false, playbackSuppressionReason = 0, hasError = true),
        )
        assertEquals(
            PlaybackUiPhase.ERROR,
            resolvePlaybackPhase(playbackState = 3, playWhenReady = false, isPlaying = false, playbackSuppressionReason = 0, hasError = true),
        )
        assertEquals("播放失败", playbackPhaseLabel(PlaybackUiPhase.ERROR))

        // STATE_IDLE 无错误时是 PREPARING，而非 PAUSED
        assertEquals(
            PlaybackUiPhase.PREPARING,
            resolvePlaybackPhase(playbackState = 1, playWhenReady = true, isPlaying = false, playbackSuppressionReason = 0, hasError = false),
        )
        assertEquals(
            PlaybackUiPhase.BUFFERING,
            resolvePlaybackPhase(playbackState = 2, playWhenReady = true, isPlaying = false, playbackSuppressionReason = 0, hasError = false),
        )
        assertEquals(
            PlaybackUiPhase.PLAYING,
            resolvePlaybackPhase(playbackState = 3, playWhenReady = true, isPlaying = true, playbackSuppressionReason = 0, hasError = false),
        )
        assertEquals(
            PlaybackUiPhase.PAUSED,
            resolvePlaybackPhase(playbackState = 3, playWhenReady = false, isPlaying = false, playbackSuppressionReason = 0, hasError = false),
        )
        assertEquals(
            PlaybackUiPhase.SUPPRESSED,
            resolvePlaybackPhase(playbackState = 3, playWhenReady = true, isPlaying = false, playbackSuppressionReason = 1, hasError = false),
        )
        assertEquals(
            PlaybackUiPhase.ENDED,
            resolvePlaybackPhase(playbackState = 4, playWhenReady = false, isPlaying = false, playbackSuppressionReason = 0, hasError = false),
        )

        assertEquals("1:04:26", formatPlayerTime(3_866_000L))
        assertEquals("00:00", formatPlayerTime(0L))
        assertEquals("4K", formatResolutionBadge(3840, 2160))
        assertEquals("HEVC", formatShortCodecBadge("video/hevc"))
    }
}
