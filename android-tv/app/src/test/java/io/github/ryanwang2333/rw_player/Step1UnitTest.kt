package io.github.ryanwang2333.rw_player

import io.github.ryanwang2333.rw_player.data.AppSettings
import io.github.ryanwang2333.rw_player.player.PlayerActivity
import io.github.ryanwang2333.rw_player.player.PlayerBridge
import io.github.ryanwang2333.rw_player.player.SubtitleAssController
import io.github.ryanwang2333.rw_player.proxy.CoreProxyNative
import io.github.ryanwang2333.rw_player.ui.components.DoubleBackExitTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Step1UnitTest {
    @Test
    fun memoryTierLimitsMatchUpdatedDefaults() {
        assertEquals(128, CoreProxyNative.poolLimitMbForTier("low"))
        assertEquals(192, CoreProxyNative.poolLimitMbForTier("standard"))
        assertEquals(256, CoreProxyNative.poolLimitMbForTier("high"))

        assertEquals(16L * 1024L * 1024L, CoreProxyNative.CHUNK_SIZE_BYTES)
        assertEquals(2, CoreProxyNative.prefetchConcurrencyForTier("low"))
        assertEquals(3, CoreProxyNative.prefetchConcurrencyForTier("standard"))
        assertEquals(3, CoreProxyNative.prefetchConcurrencyForTier("high"))

        assertEquals(64, PlayerActivity.resolveBufferMb("low"))
        assertEquals(96, PlayerActivity.resolveBufferMb("standard"))
        assertEquals(128, PlayerActivity.resolveBufferMb("high"))

        assertEquals(64, SubtitleAssController.cacheSizeMbForTier("low"))
        assertEquals(96, SubtitleAssController.cacheSizeMbForTier("standard"))
        assertEquals(128, SubtitleAssController.cacheSizeMbForTier("high"))

        assertEquals(
            io.github.peerless2012.ass.media.type.AssRenderType.OVERLAY_CANVAS,
            SubtitleAssController.resolvePreferredRenderType(sdkInt = 28),
        )
        assertEquals(
            io.github.peerless2012.ass.media.type.AssRenderType.OVERLAY_OPEN_GL,
            SubtitleAssController.resolvePreferredRenderType(sdkInt = 29),
        )

        assertEquals(true, SubtitleAssController.isFontAttachment("a.ttf", "font/ttf"))
        assertEquals(true, SubtitleAssController.isFontAttachment("a.otf", "application/x-font-otf"))
        assertEquals(true, SubtitleAssController.isFontAttachment("a.ttc", "font/collection"))
        assertEquals(true, SubtitleAssController.isFontAttachment("a.ttf", "Font/TTF"))
        assertEquals(true, SubtitleAssController.isFontAttachment("CJK.ttc", "application/octet-stream"))
        assertEquals(false, SubtitleAssController.isFontAttachment("cover.jpg", "image/jpeg"))

        // Transcoded Media3 cues keep real ASS/SSA MIME in codecs field
        assertEquals(true, SubtitleAssController.isAssSubtitleFormat("text/x-ssa", null, null))
        assertEquals(
            true,
            SubtitleAssController.isAssSubtitleFormat("application/x-media3-cues", "text/x-ssa", "简英双语"),
        )
        assertEquals(true, SubtitleAssController.isAssSubtitleFormat("application/x-subrip", null, "movie.zh.ass"))
        assertEquals(false, SubtitleAssController.isAssSubtitleFormat("application/x-media3-cues", "text/vtt", "en"))
        assertEquals(false, SubtitleAssController.isAssSubtitleFormat("application/x-subrip", "", "zh.srt"))

        assertEquals(true, SubtitleAssController.isPgsSubtitleFormat("application/pgs", null))
        assertEquals(true, SubtitleAssController.isPgsSubtitleFormat("application/x-media3-cues", "application/pgs"))
        assertEquals(false, SubtitleAssController.isPgsSubtitleFormat("application/x-media3-cues", "application/x-subrip"))
    }

    @Test
    fun cacheTierOverrideResolvesProperly() {
        assertEquals("auto", AppSettings.normalizeCacheTierOverride(""))
        assertEquals("low", AppSettings.normalizeCacheTierOverride("LOW"))
        assertEquals("high", AppSettings.normalizeCacheTierOverride(" high "))
        assertEquals("auto", AppSettings.normalizeCacheTierOverride("unknown"))

        assertEquals("low", AppSettings.resolveEffectiveMemoryTier("low", "auto"))
        assertEquals("high", AppSettings.resolveEffectiveMemoryTier("low", "high"))
        assertEquals("standard", AppSettings.resolveEffectiveMemoryTier("low", "standard"))
        assertEquals("low", AppSettings.resolveEffectiveMemoryTier("high", "low"))
        assertEquals("standard", AppSettings.resolveEffectiveMemoryTier("weird", "auto"))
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
    fun doubleBackExitTrackerRespectsWindow() {
        val tracker = DoubleBackExitTracker(windowMs = 2_000L)

        assertEquals(DoubleBackExitTracker.Result.SHOW_PROMPT, tracker.onBackPressed(10_000L))
        assertEquals(DoubleBackExitTracker.Result.EXIT, tracker.onBackPressed(11_800L))

        assertEquals(DoubleBackExitTracker.Result.SHOW_PROMPT, tracker.onBackPressed(12_000L))
        assertEquals(DoubleBackExitTracker.Result.EXIT, tracker.onBackPressed(14_000L))

        assertEquals(DoubleBackExitTracker.Result.SHOW_PROMPT, tracker.onBackPressed(20_000L))
        assertEquals(DoubleBackExitTracker.Result.SHOW_PROMPT, tracker.onBackPressed(22_001L))
        assertEquals(DoubleBackExitTracker.Result.EXIT, tracker.onBackPressed(23_500L))
    }
}
