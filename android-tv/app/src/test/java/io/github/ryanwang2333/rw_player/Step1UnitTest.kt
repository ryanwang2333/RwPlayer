package io.github.ryanwang2333.rw_player

import io.github.ryanwang2333.rw_player.player.PlayerActivity
import io.github.ryanwang2333.rw_player.player.PlayerBridge
import io.github.ryanwang2333.rw_player.player.SubtitleAssController
import io.github.ryanwang2333.rw_player.proxy.CoreProxyNative
import io.github.ryanwang2333.rw_player.ui.components.DoubleBackExitTracker
import io.github.ryanwang2333.rw_player.ui.components.TvEditKey
import io.github.ryanwang2333.rw_player.ui.components.TvEditKeyAction
import io.github.ryanwang2333.rw_player.ui.components.resolveTvEditKeyAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Step1UnitTest {
    @Test
    fun memoryTierLimitsMatchRedLines() {
        assertEquals(64, CoreProxyNative.poolLimitMbForTier("low"))
        assertEquals(80, CoreProxyNative.poolLimitMbForTier("standard"))
        assertEquals(96, CoreProxyNative.poolLimitMbForTier("high"))

        assertEquals(24, PlayerActivity.resolveBufferMb("low"))
        assertEquals(32, PlayerActivity.resolveBufferMb("standard"))
        assertEquals(48, PlayerActivity.resolveBufferMb("high"))

        assertEquals(20, SubtitleAssController.cacheSizeMbForTier("low"))
        assertEquals(24, SubtitleAssController.cacheSizeMbForTier("standard"))
        assertEquals(32, SubtitleAssController.cacheSizeMbForTier("high"))
    }

    @Test
    fun playerBridgeStateFlowUpdatesSafely() {
        PlayerBridge.clearDiagnostics()
        PlayerBridge.emitState(
            mediaPath = "demo.mkv",
            playbackState = "ready",
            isPlaying = true,
            positionMs = -50L,
            durationMs = 120_000L,
        )
        val ready = PlayerBridge.state.value
        assertEquals("ready", ready.playbackState)
        assertEquals(0L, ready.positionMs)
        assertEquals(120_000L, ready.durationMs)
        assertTrue(ready.isPlaying)

        PlayerBridge.emitError("demo.mkv", "DECODE_ERR", "test failure")
        val err = PlayerBridge.state.value
        assertEquals("error", err.playbackState)
        assertEquals("DECODE_ERR", err.lastErrorCode)
        assertEquals("test failure", err.lastErrorMessage)
    }

    @Test
    fun tvEditKeyActionHandlesExitAndNavigation() {
        assertEquals(TvEditKeyAction.EXIT_STAY, resolveTvEditKeyAction(TvEditKey.BACK, true))
        assertEquals(TvEditKeyAction.EXIT_STAY, resolveTvEditKeyAction(TvEditKey.ESCAPE, true))
        assertEquals(TvEditKeyAction.EXIT_MOVE_UP, resolveTvEditKeyAction(TvEditKey.DIRECTION_UP, true))
        assertEquals(TvEditKeyAction.EXIT_MOVE_DOWN, resolveTvEditKeyAction(TvEditKey.DIRECTION_DOWN, true))
        assertEquals(TvEditKeyAction.EXIT_CONFIRM, resolveTvEditKeyAction(TvEditKey.ENTER, true))
        assertEquals(TvEditKeyAction.EXIT_CONFIRM, resolveTvEditKeyAction(TvEditKey.DPAD_CENTER, true))
        assertEquals(TvEditKeyAction.NONE, resolveTvEditKeyAction(TvEditKey.OTHER, true))

        // KeyUp 阶段不触发退出动作，避免误消费
        assertEquals(TvEditKeyAction.NONE, resolveTvEditKeyAction(TvEditKey.BACK, false))
        assertEquals(TvEditKeyAction.NONE, resolveTvEditKeyAction(TvEditKey.DIRECTION_DOWN, false))
        assertEquals(TvEditKeyAction.NONE, resolveTvEditKeyAction(TvEditKey.ENTER, false))
    }

    @Test
    fun doubleBackExitTrackerRespectsWindow() {
        val tracker = DoubleBackExitTracker(windowMs = 2_000L)

        // 首次返回 -> 提示
        assertEquals(DoubleBackExitTracker.Result.SHOW_PROMPT, tracker.onBackPressed(10_000L))
        // 2s 内二次返回 -> 退出
        assertEquals(DoubleBackExitTracker.Result.EXIT, tracker.onBackPressed(11_800L))

        // 退出后重置：再次按下视为首次
        assertEquals(DoubleBackExitTracker.Result.SHOW_PROMPT, tracker.onBackPressed(12_000L))
        // 恰好边界 2000ms -> 仍退出
        assertEquals(DoubleBackExitTracker.Result.EXIT, tracker.onBackPressed(14_000L))

        // 超时后重新计次
        assertEquals(DoubleBackExitTracker.Result.SHOW_PROMPT, tracker.onBackPressed(20_000L))
        assertEquals(DoubleBackExitTracker.Result.SHOW_PROMPT, tracker.onBackPressed(22_001L))
        assertEquals(DoubleBackExitTracker.Result.EXIT, tracker.onBackPressed(23_500L))
    }
}
