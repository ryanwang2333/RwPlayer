package io.github.ryanwang2333.rw_player

import io.github.ryanwang2333.rw_player.data.AppSettings
import io.github.ryanwang2333.rw_player.ui.components.createModalEditDraft
import io.github.ryanwang2333.rw_player.ui.components.formatMaskedPassword
import io.github.ryanwang2333.rw_player.ui.components.resolveModalEditCommit
import io.github.ryanwang2333.rw_player.ui.components.shouldIgnoreModalConfirmKey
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
    fun modalEditDraftCursorConfirmCancelAndGuard() {
        val initial = createModalEditDraft("https://")
        assertEquals("https://", initial.original)
        assertEquals("https://", initial.draft)
        assertEquals(8, initial.cursorIndex)

        val edited = initial.copy(draft = "https://drive.rwgeek.com")
        assertEquals("https://drive.rwgeek.com", resolveModalEditCommit(edited, confirmed = true))
        assertEquals("https://", resolveModalEditCommit(edited, confirmed = false))

        assertTrue(shouldIgnoreModalConfirmKey(openedAtMs = 1_000L, nowMs = 1_100L))
        assertTrue(shouldIgnoreModalConfirmKey(openedAtMs = 1_000L, nowMs = 1_349L))
        assertFalse(shouldIgnoreModalConfirmKey(openedAtMs = 1_000L, nowMs = 1_350L))
        assertFalse(shouldIgnoreModalConfirmKey(openedAtMs = 1_000L, nowMs = 2_000L))
    }

    @Test
    fun passwordMaskingFormatsCleanly() {
        assertEquals("", formatMaskedPassword("", isPassword = true))
        assertEquals("••••••", formatMaskedPassword("secret", isPassword = true))
        assertEquals("•".repeat(24), formatMaskedPassword("x".repeat(40), isPassword = true))
        assertEquals("plain", formatMaskedPassword("plain", isPassword = false))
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
        assertEquals(
            PlaybackUiPhase.ERROR,
            resolvePlaybackPhase(playbackState = 1, playWhenReady = true, isPlaying = false, playbackSuppressionReason = 0, hasError = true),
        )
        assertEquals(
            PlaybackUiPhase.ERROR,
            resolvePlaybackPhase(playbackState = 3, playWhenReady = false, isPlaying = false, playbackSuppressionReason = 0, hasError = true),
        )
        assertEquals("播放失败", playbackPhaseLabel(PlaybackUiPhase.ERROR))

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
