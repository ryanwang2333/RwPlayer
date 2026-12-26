package io.github.ryanwang2333.rw_player

import io.github.ryanwang2333.rw_player.ui.player.DebouncedSeekStateMachine
import io.github.ryanwang2333.rw_player.ui.player.HudFocusTarget
import io.github.ryanwang2333.rw_player.ui.player.PlaybackUiPhase
import io.github.ryanwang2333.rw_player.ui.player.PlayerDrawerKind
import io.github.ryanwang2333.rw_player.ui.player.calculateSeekAccelerationMultiplier
import io.github.ryanwang2333.rw_player.ui.player.classifyDecoderLabel
import io.github.ryanwang2333.rw_player.ui.player.resolveHudFocusTarget
import io.github.ryanwang2333.rw_player.ui.player.resolveShouldShowPlayButton
import io.github.ryanwang2333.rw_player.ui.player.shouldScheduleHudAutoHide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Step23UnitTest {
    @Test
    fun showPlayButtonFollowsUserIntentAcrossBuffering() {
        // 核心修复：缓冲期间 playWhenReady=true 必须保持「暂停」图标（showPlayButton == false）
        assertFalse(
            resolveShouldShowPlayButton(
                playbackState = 2, // STATE_BUFFERING
                playWhenReady = true,
                playbackSuppressionReason = 0,
                hasError = false,
            ),
        )
        // 准备阶段 playWhenReady=true 同样保持「暂停」图标
        assertFalse(
            resolveShouldShowPlayButton(
                playbackState = 1, // STATE_IDLE
                playWhenReady = true,
                playbackSuppressionReason = 0,
                hasError = false,
            ),
        )
        // 正常播放
        assertFalse(
            resolveShouldShowPlayButton(
                playbackState = 3, // STATE_READY
                playWhenReady = true,
                playbackSuppressionReason = 0,
                hasError = false,
            ),
        )
        // 用户主动暂停
        assertTrue(
            resolveShouldShowPlayButton(
                playbackState = 3,
                playWhenReady = false,
                playbackSuppressionReason = 0,
                hasError = false,
            ),
        )
        // 缓冲期间用户主动暂停 -> 显示播放图标
        assertTrue(
            resolveShouldShowPlayButton(
                playbackState = 2,
                playWhenReady = false,
                playbackSuppressionReason = 0,
                hasError = false,
            ),
        )
        // 结束 / 报错 / 音频焦点抑制 -> 显示播放图标
        assertTrue(resolveShouldShowPlayButton(playbackState = 4, playWhenReady = true, playbackSuppressionReason = 0, hasError = false))
        assertTrue(resolveShouldShowPlayButton(playbackState = 3, playWhenReady = true, playbackSuppressionReason = 0, hasError = true))
        assertTrue(resolveShouldShowPlayButton(playbackState = 3, playWhenReady = true, playbackSuppressionReason = 1, hasError = false))
    }

    @Test
    fun debouncedSeekStateMachineAccumulatesCancelsAndCommitsOnce() {
        val sm = DebouncedSeekStateMachine()
        assertFalse(sm.isScrubbing)
        assertNull(sm.consumeCommit())

        // 连按三次右方向键（每次 +10s），不发出高频 seek，只累加预览值
        assertEquals(70_000L, sm.step(currentPositionMs = 60_000L, durationMs = 300_000L, stepDeltaMs = 10_000L))
        assertEquals(80_000L, sm.step(currentPositionMs = 60_000L, durationMs = 300_000L, stepDeltaMs = 10_000L))
        assertEquals(90_000L, sm.step(currentPositionMs = 60_000L, durationMs = 300_000L, stepDeltaMs = 10_000L))
        assertTrue(sm.isScrubbing)
        assertEquals(90_000L, sm.previewPositionMs)
        assertEquals(30_000L, sm.deltaMs)

        // 再回退 10s
        assertEquals(80_000L, sm.step(currentPositionMs = 60_000L, durationMs = 300_000L, stepDeltaMs = -10_000L))
        assertEquals(20_000L, sm.deltaMs)

        // 提交仅发出 1 次精准目标点，并清空状态
        assertEquals(80_000L, sm.consumeCommit())
        assertFalse(sm.isScrubbing)
        assertNull(sm.previewPositionMs)
        assertEquals(0L, sm.deltaMs)
        assertNull(sm.consumeCommit())

        // 取消恢复
        sm.step(currentPositionMs = 5_000L, durationMs = 100_000L, stepDeltaMs = -10_000L)
        assertEquals(0L, sm.previewPositionMs)
        assertEquals(-5_000L, sm.deltaMs)
        assertTrue(sm.cancel())
        assertFalse(sm.isScrubbing)
        assertFalse(sm.cancel())
        assertNull(sm.consumeCommit())

        // 上边界钳制
        sm.step(currentPositionMs = 95_000L, durationMs = 100_000L, stepDeltaMs = 20_000L)
        assertEquals(100_000L, sm.previewPositionMs)
        assertEquals(5_000L, sm.deltaMs)
    }

    @Test
    fun hudFocusPolicyNeverStealsFocusWhileVisible() {
        // 核心修复：HUD 已可见时，发生 BUFFERING / PLAYING / PAUSED 切换绝不重新抢焦
        assertEquals(
            HudFocusTarget.NONE,
            resolveHudFocusTarget(
                prevPhase = PlaybackUiPhase.PLAYING,
                nextPhase = PlaybackUiPhase.BUFFERING,
                prevHudVisible = true,
                nextHudVisible = true,
                prevDrawer = PlayerDrawerKind.NONE,
                nextDrawer = PlayerDrawerKind.NONE,
            ),
        )
        assertEquals(
            HudFocusTarget.NONE,
            resolveHudFocusTarget(
                prevPhase = PlaybackUiPhase.BUFFERING,
                nextPhase = PlaybackUiPhase.PLAYING,
                prevHudVisible = true,
                nextHudVisible = true,
                prevDrawer = PlayerDrawerKind.NONE,
                nextDrawer = PlayerDrawerKind.NONE,
            ),
        )
        assertEquals(
            HudFocusTarget.NONE,
            resolveHudFocusTarget(
                prevPhase = PlaybackUiPhase.PLAYING,
                nextPhase = PlaybackUiPhase.PAUSED,
                prevHudVisible = true,
                nextHudVisible = true,
                prevDrawer = PlayerDrawerKind.NONE,
                nextDrawer = PlayerDrawerKind.NONE,
            ),
        )

        // 仅在隐藏 -> 首次显示时落焦播放按钮
        assertEquals(
            HudFocusTarget.PLAY_BUTTON,
            resolveHudFocusTarget(
                prevPhase = PlaybackUiPhase.PLAYING,
                nextPhase = PlaybackUiPhase.PLAYING,
                prevHudVisible = false,
                nextHudVisible = true,
                prevDrawer = PlayerDrawerKind.NONE,
                nextDrawer = PlayerDrawerKind.NONE,
            ),
        )

        // 打开抽屉落焦抽屉首项；抽屉内 phase 变化不抢焦；关闭抽屉回到播放按钮
        assertEquals(
            HudFocusTarget.DRAWER,
            resolveHudFocusTarget(
                prevPhase = PlaybackUiPhase.PLAYING,
                nextPhase = PlaybackUiPhase.PLAYING,
                prevHudVisible = true,
                nextHudVisible = true,
                prevDrawer = PlayerDrawerKind.NONE,
                nextDrawer = PlayerDrawerKind.AUDIO,
            ),
        )
        assertEquals(
            HudFocusTarget.NONE,
            resolveHudFocusTarget(
                prevPhase = PlaybackUiPhase.PLAYING,
                nextPhase = PlaybackUiPhase.BUFFERING,
                prevHudVisible = true,
                nextHudVisible = true,
                prevDrawer = PlayerDrawerKind.AUDIO,
                nextDrawer = PlayerDrawerKind.AUDIO,
            ),
        )
        assertEquals(
            HudFocusTarget.PLAY_BUTTON,
            resolveHudFocusTarget(
                prevPhase = PlaybackUiPhase.PLAYING,
                nextPhase = PlaybackUiPhase.PLAYING,
                prevHudVisible = true,
                nextHudVisible = true,
                prevDrawer = PlayerDrawerKind.AUDIO,
                nextDrawer = PlayerDrawerKind.NONE,
            ),
        )

        // 进入错误态落焦重试按钮；停留在错误态不重复抢焦
        assertEquals(
            HudFocusTarget.RETRY_BUTTON,
            resolveHudFocusTarget(
                prevPhase = PlaybackUiPhase.PLAYING,
                nextPhase = PlaybackUiPhase.ERROR,
                prevHudVisible = true,
                nextHudVisible = false,
                prevDrawer = PlayerDrawerKind.NONE,
                nextDrawer = PlayerDrawerKind.NONE,
            ),
        )
        assertEquals(
            HudFocusTarget.NONE,
            resolveHudFocusTarget(
                prevPhase = PlaybackUiPhase.ERROR,
                nextPhase = PlaybackUiPhase.ERROR,
                prevHudVisible = false,
                nextHudVisible = false,
                prevDrawer = PlayerDrawerKind.NONE,
                nextDrawer = PlayerDrawerKind.NONE,
            ),
        )
    }

    @Test
    fun hudAutoHidePausesDuringScrubbingDrawerAndBuffering() {
        assertTrue(shouldScheduleHudAutoHide(PlaybackUiPhase.PLAYING, PlayerDrawerKind.NONE, isScrubbing = false, hudVisible = true))
        assertFalse(shouldScheduleHudAutoHide(PlaybackUiPhase.PLAYING, PlayerDrawerKind.NONE, isScrubbing = true, hudVisible = true))
        assertFalse(shouldScheduleHudAutoHide(PlaybackUiPhase.PLAYING, PlayerDrawerKind.SUBTITLE, isScrubbing = false, hudVisible = true))
        assertFalse(shouldScheduleHudAutoHide(PlaybackUiPhase.BUFFERING, PlayerDrawerKind.NONE, isScrubbing = false, hudVisible = true))
        assertFalse(shouldScheduleHudAutoHide(PlaybackUiPhase.PAUSED, PlayerDrawerKind.NONE, isScrubbing = false, hudVisible = true))
        assertFalse(shouldScheduleHudAutoHide(PlaybackUiPhase.PLAYING, PlayerDrawerKind.NONE, isScrubbing = false, hudVisible = false))
    }

    @Test
    fun seekAccelerationAndDecoderClassifier() {
        assertEquals(1, calculateSeekAccelerationMultiplier(repeatCount = 0, durationMs = 7_200_000L))
        assertTrue(calculateSeekAccelerationMultiplier(repeatCount = 120, durationMs = 7_200_000L) >= 4)
        assertEquals("FFmpeg软解", classifyDecoderLabel("c2.ffmpeg.ac3.decoder"))
        assertEquals("系统软解", classifyDecoderLabel("c2.android.avc.decoder"))
        assertEquals("系统软解", classifyDecoderLabel("OMX.google.h264.decoder"))
        assertEquals("硬解/直通", classifyDecoderLabel("c2.amlogic.hevc.decoder"))
        assertEquals("", classifyDecoderLabel(""))
    }
}
