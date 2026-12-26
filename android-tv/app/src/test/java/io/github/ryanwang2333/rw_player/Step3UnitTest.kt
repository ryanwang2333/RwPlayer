package io.github.ryanwang2333.rw_player

import io.github.ryanwang2333.rw_player.data.CatalogEpisode
import io.github.ryanwang2333.rw_player.data.CatalogItem
import io.github.ryanwang2333.rw_player.data.CatalogSeason
import io.github.ryanwang2333.rw_player.data.CatalogViewHelpers
import io.github.ryanwang2333.rw_player.data.RwCatalog
import io.github.ryanwang2333.rw_player.ui.components.DoubleBackExitTracker
import io.github.ryanwang2333.rw_player.ui.image.resolveImageCacheQuota
import io.github.ryanwang2333.rw_player.ui.player.ControlButtonId
import io.github.ryanwang2333.rw_player.ui.player.HudFocusTarget
import io.github.ryanwang2333.rw_player.ui.player.PlaybackUiPhase
import io.github.ryanwang2333.rw_player.ui.player.PlayerBackAction
import io.github.ryanwang2333.rw_player.ui.player.PlayerDrawerKind
import io.github.ryanwang2333.rw_player.ui.player.resolveHudFocusDirective
import io.github.ryanwang2333.rw_player.ui.player.resolvePlayerBackAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Step3UnitTest {
    @Test
    fun closingDrawerRestoresFocusToSourceButtonAndStatsNeverStealsFocus() {
        for ((drawer, sourceBtn) in listOf(
            PlayerDrawerKind.AUDIO to ControlButtonId.AUDIO,
            PlayerDrawerKind.SUBTITLE to ControlButtonId.SUBTITLE,
            PlayerDrawerKind.SPEED to ControlButtonId.SPEED,
        )) {
            val directive = resolveHudFocusDirective(
                prevPhase = PlaybackUiPhase.PLAYING,
                nextPhase = PlaybackUiPhase.PLAYING,
                prevHudVisible = true,
                nextHudVisible = true,
                prevDrawer = drawer,
                nextDrawer = PlayerDrawerKind.NONE,
                lastDrawerSourceButton = sourceBtn,
            )
            assertEquals(HudFocusTarget.CONTROL_BUTTON, directive.target)
            assertEquals(sourceBtn, directive.controlButtonId)
        }

        // 原地点击「统计」开关（phase / hudVisible / drawer 均未切换）严禁触发焦点重置
        val statsStay = resolveHudFocusDirective(
            prevPhase = PlaybackUiPhase.PLAYING,
            nextPhase = PlaybackUiPhase.PLAYING,
            prevHudVisible = true,
            nextHudVisible = true,
            prevDrawer = PlayerDrawerKind.NONE,
            nextDrawer = PlayerDrawerKind.NONE,
            lastDrawerSourceButton = ControlButtonId.STATS,
        )
        assertEquals(HudFocusTarget.NONE, statsStay.target)
    }

    @Test
    fun playerBackActionSupportsDoubleBackExitAndDirectErrorExit() {
        // ERROR 状态直接退出，不要求二次确认
        assertEquals(
            PlayerBackAction.EXIT_DIRECT,
            resolvePlayerBackAction(PlaybackUiPhase.ERROR, PlayerDrawerKind.NONE, isScrubbing = false, hudVisible = false, isSecondBackWithinWindow = false),
        )
        // 分层关闭：抽屉 -> 取消 seek -> 隐藏 HUD
        assertEquals(
            PlayerBackAction.CLOSE_DRAWER,
            resolvePlayerBackAction(PlaybackUiPhase.PLAYING, PlayerDrawerKind.AUDIO, isScrubbing = true, hudVisible = true, isSecondBackWithinWindow = true),
        )
        assertEquals(
            PlayerBackAction.CANCEL_SEEK,
            resolvePlayerBackAction(PlaybackUiPhase.PLAYING, PlayerDrawerKind.NONE, isScrubbing = true, hudVisible = true, isSecondBackWithinWindow = true),
        )
        assertEquals(
            PlayerBackAction.HIDE_HUD,
            resolvePlayerBackAction(PlaybackUiPhase.PLAYING, PlayerDrawerKind.NONE, isScrubbing = false, hudVisible = true, isSecondBackWithinWindow = true),
        )

        // 干净播放画面配合 DoubleBackExitTracker（2000ms 时间窗）
        val tracker = DoubleBackExitTracker(windowMs = 2_000L)
        val first = tracker.onBackPressed(1_000L) == DoubleBackExitTracker.Result.EXIT
        assertFalse(first)
        assertEquals(
            PlayerBackAction.SHOW_EXIT_PROMPT,
            resolvePlayerBackAction(PlaybackUiPhase.PLAYING, PlayerDrawerKind.NONE, isScrubbing = false, hudVisible = false, isSecondBackWithinWindow = first),
        )
        val second = tracker.onBackPressed(2_500L) == DoubleBackExitTracker.Result.EXIT
        assertTrue(second)
        assertEquals(
            PlayerBackAction.EXIT_CONFIRMED,
            resolvePlayerBackAction(PlaybackUiPhase.PLAYING, PlayerDrawerKind.NONE, isScrubbing = false, hudVisible = false, isSecondBackWithinWindow = second),
        )
    }

    @Test
    fun coilCacheQuotaMatchesMemoryTiers() {
        val low = resolveImageCacheQuota("low")
        val std = resolveImageCacheQuota("standard")
        val high = resolveImageCacheQuota("high")

        assertEquals(0.10, low.memoryMaxPercent, 0.0001)
        assertEquals(0.14, std.memoryMaxPercent, 0.0001)
        assertEquals(0.18, high.memoryMaxPercent, 0.0001)
        assertEquals(80L * 1024L * 1024L, std.diskMaxBytes)
        assertEquals(300, std.posterWidthPx)
        assertEquals(450, std.posterHeightPx)
        assertEquals(1280, std.backdropWidthPx)
        assertEquals(720, std.backdropHeightPx)
    }

    @Test
    fun homeSectionsHeroSelectionAndImageUrlResolution() {
        val m1 = CatalogItem(
            id = "m1",
            mediaType = "movie",
            title = "电影一",
            year = 2024,
            rating = 8.4,
            poster = "posters/m1.jpg",
            backdrop = "backdrops/m1.jpg",
            addedAt = "2026-12-01",
        )
        val s1 = CatalogItem(
            id = "s1",
            mediaType = "series",
            title = "剧集一",
            year = 2025,
            rating = 9.0,
            poster = "https://cdn.example.com/s1.jpg",
            addedAt = "2026-12-02",
        )
        val catalog = RwCatalog(
            imageBaseUrl = "https://img.example.com/assets",
            catalogUrl = "https://catalog.example.com/rw_catalog.json",
            items = listOf(m1, s1),
        )

        val sections = CatalogViewHelpers.buildHomeSections(catalog)
        assertEquals(listOf("latest", "movies", "series"), sections.map { it.id })
        assertEquals("s1", sections.first().items.first().id)

        val hero = CatalogViewHelpers.pickHeroItem(catalog)
        assertNotNull(hero)
        assertEquals("m1", hero?.id) // 优先包含 backdrop

        assertEquals("https://img.example.com/assets/posters/m1.jpg", catalog.resolveImageUrl("posters/m1.jpg"))
        assertEquals("https://cdn.example.com/s1.jpg", catalog.resolveImageUrl("https://cdn.example.com/s1.jpg"))
    }

    @Test
    fun episodePlaylistLinksPrevAndNextAcrossSeasons() {
        val s1e1 = CatalogEpisode(episodeNumber = 1, title = "序章", filePath = "/剧集/S1E1.mkv")
        val s1e2 = CatalogEpisode(episodeNumber = 2, title = "启程", filePath = "/剧集/S1E2.mkv")
        val s2e1 = CatalogEpisode(episodeNumber = 1, title = "重逢", filePath = "/剧集/S2E1.mkv")
        val show = CatalogItem(
            id = "show1",
            mediaType = "series",
            title = "测试剧集",
            seasons = listOf(
                CatalogSeason(seasonNumber = 1, name = "第 1 季", episodes = listOf(s1e1, s1e2)),
                CatalogSeason(seasonNumber = 2, name = "第 2 季", episodes = listOf(s2e1)),
            ),
        )

        val playlist = CatalogViewHelpers.buildEpisodePlaylist(show, show.seasons[0], s1e2)
        assertEquals(3, playlist.slots.size)
        assertEquals(1, playlist.startIndex)
        assertTrue(playlist.hasPrevious)
        assertTrue(playlist.hasNext)
        assertEquals("/剧集/S1E1.mkv", playlist.previous?.filePath)
        assertEquals("/剧集/S1E2.mkv", playlist.current?.filePath)
        assertEquals("/剧集/S2E1.mkv", playlist.next?.filePath)
    }
}
