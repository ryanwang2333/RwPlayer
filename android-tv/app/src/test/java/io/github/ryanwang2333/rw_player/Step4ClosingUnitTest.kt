package io.github.ryanwang2333.rw_player

import io.github.ryanwang2333.rw_player.audio.AudioBridge
import io.github.ryanwang2333.rw_player.data.AppSettings
import io.github.ryanwang2333.rw_player.data.CatalogEpisode
import io.github.ryanwang2333.rw_player.data.CatalogItem
import io.github.ryanwang2333.rw_player.data.CatalogSeason
import io.github.ryanwang2333.rw_player.data.CatalogViewHelpers
import io.github.ryanwang2333.rw_player.data.ConfigTransferCodec
import io.github.ryanwang2333.rw_player.data.FavoriteRecord
import io.github.ryanwang2333.rw_player.data.LanPairingServer
import io.github.ryanwang2333.rw_player.data.LrcParser
import io.github.ryanwang2333.rw_player.data.ProxySessionCoordinator
import io.github.ryanwang2333.rw_player.data.RwCatalog
import io.github.ryanwang2333.rw_player.data.SeriesSubtitlePref
import io.github.ryanwang2333.rw_player.data.SubtitleMatcher
import io.github.ryanwang2333.rw_player.data.SubtitleTrackCandidate
import io.github.ryanwang2333.rw_player.data.UserLibraryLogic
import io.github.ryanwang2333.rw_player.data.WatchProgressRecord
import androidx.media3.common.PlaybackException
import io.github.ryanwang2333.rw_player.player.PlayerActivity
import io.github.ryanwang2333.rw_player.player.SubtitleAssController
import io.github.ryanwang2333.rw_player.player.minRefreshRateScore
import io.github.ryanwang2333.rw_player.ui.player.ControlButtonId
import io.github.ryanwang2333.rw_player.ui.player.HudFocusTarget
import io.github.ryanwang2333.rw_player.ui.player.PlaybackUiPhase
import io.github.ryanwang2333.rw_player.ui.player.PlayerDrawerKind
import io.github.ryanwang2333.rw_player.ui.player.resolveHudFocusDirective
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Step4ClosingUnitTest {
    @Test
    fun configTransferRoundtripAndWrongPassphraseRejected() {
        val src = AppSettings(
            baseUrl = "https://nas.example.com:5244",
            mode = AppSettings.MODE_OPENLIST_API,
            username = "admin",
            password = "secret-password",
            token = "jwt-abc-123",
            rootPath = "/Media",
            catalogUrl = "https://catalog.example.com/rw_catalog.json",
            catalogToken = "cat-tok",
            bypassSystemProxy = true,
        )
        val uri = ConfigTransferCodec.exportConnectionBundle(src, "pass1234")
        assertTrue(uri.startsWith("rwplayer://import?v=2&d="))

        val imported = ConfigTransferCodec.importConnectionBundle(uri, "pass1234")
        assertEquals("https://nas.example.com:5244", imported.settings.baseUrl)
        assertEquals("admin", imported.settings.username)
        assertEquals("secret-password", imported.settings.password)
        assertEquals("jwt-abc-123", imported.settings.token)
        assertEquals("/Media", imported.settings.rootPath)
        assertEquals(true, imported.settings.bypassSystemProxy)
        assertEquals("https://catalog.example.com/rw_catalog.json", imported.catalogUrl)
        assertEquals("cat-tok", imported.catalogToken)

        var rejected = false
        try {
            ConfigTransferCodec.importConnectionBundle(uri, "wrong-pass")
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertTrue(rejected)
    }

    @Test
    fun lanPairingPayloadParsesCorrectly() {
        val body = """
            {
              "mode": "webdav",
              "base_url": "http://192.168.1.10:5244/",
              "username": "tv",
              "password": "123",
              "catalog_url": "http://192.168.1.10:8080/rw_catalog.json",
              "music_root_path": "/HiRes"
            }
        """.trimIndent()
        val parsed = LanPairingServer.parseIncomingPayload(body)
        assertEquals(AppSettings.MODE_WEBDAV, parsed.mode)
        assertEquals("http://192.168.1.10:5244", parsed.baseUrl)
        assertEquals("tv", parsed.username)
        assertEquals("/HiRes", parsed.musicRootPath)
    }

    @Test
    fun userLibraryCompletionThresholdAndHeroResumePriority() {
        assertFalse(UserLibraryLogic.isCompleted(919L, 1000L))
        assertTrue(UserLibraryLogic.isCompleted(920L, 1000L))
        assertTrue(UserLibraryLogic.isResumable(10_000L, 100_000L))
        assertFalse(UserLibraryLogic.isResumable(4_000L, 100_000L))
        assertFalse(UserLibraryLogic.isResumable(95_000L, 100_000L))

        val m1 = CatalogItem(id = "m1", mediaType = "movie", title = "Movie 1", filePath = "/m1.mkv", addedAt = "2026-12-01")
        val m2 = CatalogItem(id = "m2", mediaType = "movie", title = "Movie 2", filePath = "/m2.mkv", addedAt = "2026-11-01")
        val progress = mapOf(
            "/m2.mkv" to WatchProgressRecord(
                filePath = "/m2.mkv",
                title = "Movie 2",
                positionMs = 300_000L,
                durationMs = 1_000_000L,
                updatedAtMs = 9999L,
            ),
        )
        val hero = UserLibraryLogic.pickHeroItem(listOf(m1, m2), progress)
        assertEquals("m2", hero?.id)
    }

    @Test
    fun favoritesPartitionMatchesMovieEpisodeAndDir() {
        val show = CatalogItem(
            id = "s1",
            mediaType = "series",
            title = "Show 1",
            dirPath = "/Series/Show1",
            seasons = listOf(
                CatalogSeason(1, "第 1 季", listOf(CatalogEpisode(1, "E01", "/Series/Show1/S01E01.mkv", "S01E01.mkv"))),
            ),
        )
        val cat = RwCatalog(items = listOf(show))
        val favs = listOf(
            FavoriteRecord(path = "/Series/Show1", isDir = true, title = "Show 1", addedAtMs = 200L),
            FavoriteRecord(path = "/Other/Demo", isDir = true, title = "Demo", addedAtMs = 100L),
        )
        val part = UserLibraryLogic.partitionFavoritesWithCatalog(favs, cat, emptyMap())
        assertEquals(1, part.catalogFavorites.size)
        assertEquals("s1", part.catalogFavorites.first().item.id)
        assertEquals(1, part.fileFavorites.size)
        assertEquals("/Other/Demo", part.fileFavorites.first().normalizedPath)
    }

    @Test
    fun subtitleMatcherScoringAndSeriesPrefWork() {
        val candidates = listOf(
            SubtitleTrackCandidate(id = "s0", language = "en", label = "English Description", mimeType = "application/x-subrip"),
            SubtitleTrackCandidate(id = "s1", language = "zh-Hant", label = "繁体中字", mimeType = "application/x-subrip"),
            SubtitleTrackCandidate(id = "s2", language = "zh-Hans", label = "简体中文特效", mimeType = "text/x-ssa", isExternal = true),
            SubtitleTrackCandidate(id = "s3", language = "zh-Hans", label = "简体强制 Forced", mimeType = "text/x-ssa", isForced = true),
        )
        assertEquals("s2", SubtitleMatcher.pickBestSubtitleId(candidates, "zh", null))

        // 词边界保护：English Description 不应被 sc 误伤为简中
        assertNull(SubtitleMatcher.scoreCandidate(candidates[0], "zh"))

        // 同目录记忆关闭优先
        assertNull(
            SubtitleMatcher.pickBestSubtitleId(
                candidates,
                "zh",
                SeriesSubtitlePref(sourceType = "none"),
            ),
        )

        // 英文偏好
        assertEquals("s0", SubtitleMatcher.pickBestSubtitleId(candidates, "en", null))
    }

    @Test
    fun lrcParserHandlesMultiTimestampBilingualOffsetAndBinarySearch() {
        val raw = """
            [offset:500]
            [00:10.50][00:20.50]First Line
            [00:10.50]第一行译文
        """.trimIndent()
        val parsed = LrcParser.parse(raw)
        assertTrue(parsed.isSynced)
        assertEquals(2, parsed.lines.size)
        assertEquals(10_000L, parsed.lines[0].timeMs)
        assertEquals("First Line", parsed.lines[0].text)
        assertEquals("第一行译文", parsed.lines[0].translation)
        assertEquals(20_000L, parsed.lines[1].timeMs)
        assertEquals(0, LrcParser.findActiveIndex(parsed.lines, 15_000L))
        assertEquals(1, LrcParser.findActiveIndex(parsed.lines, 25_000L))
    }

    @Test
    fun afrPrefers120HzOver60HzFor24Fps() {
        val score120 = minRefreshRateScore(120f, 24f)
        val score60 = minRefreshRateScore(60f, 24f)
        assertTrue("120Hz should be exact 5x24fps ($score120 vs $score60)", score120 < score60)
    }

    @Test
    fun audioBridgeClearsStaleErrorOnReadySnapshot() {
        AudioBridge.onServiceError("TEST_ERR", "boom")
        val errSnap = AudioBridge.state.value
        assertEquals("TEST_ERR", errSnap.lastErrorCode)

        val cleared = AudioBridge.buildSnapshot(
            playbackState = androidx.media3.common.Player.STATE_READY,
            isPlaying = true,
            currentIndex = 0,
            positionMs = 1000L,
            durationMs = 10000L,
            bufferedPositionMs = 5000L,
            repeatMode = androidx.media3.common.Player.REPEAT_MODE_OFF,
            shuffleMode = false,
            volume = 1.0,
            clearError = true,
        )
        assertNull(cleared.lastErrorCode)
        assertNull(cleared.lastErrorMessage)
    }

    @Test
    fun playerDrawerFocusReturnsToEpisodesOrAspectSourceButton() {
        val d1 = resolveHudFocusDirective(
            prevPhase = PlaybackUiPhase.PLAYING,
            nextPhase = PlaybackUiPhase.PLAYING,
            prevHudVisible = true,
            nextHudVisible = true,
            prevDrawer = PlayerDrawerKind.EPISODES,
            nextDrawer = PlayerDrawerKind.NONE,
            lastDrawerSourceButton = ControlButtonId.EPISODES,
        )
        assertEquals(HudFocusTarget.CONTROL_BUTTON, d1.target)
        assertEquals(ControlButtonId.EPISODES, d1.controlButtonId)

        val d2 = resolveHudFocusDirective(
            prevPhase = PlaybackUiPhase.PLAYING,
            nextPhase = PlaybackUiPhase.PLAYING,
            prevHudVisible = true,
            nextHudVisible = true,
            prevDrawer = PlayerDrawerKind.ASPECT,
            nextDrawer = PlayerDrawerKind.NONE,
            lastDrawerSourceButton = ControlButtonId.ASPECT,
        )
        assertEquals(ControlButtonId.ASPECT, d2.controlButtonId)
    }

    @Test
    fun subtitleLanguageInferenceAndNaturalCompareWork() {
        assertEquals("zh", ProxySessionCoordinator.inferSubtitleLanguage("Movie.chs.ass"))
        assertEquals("zh-Hant", ProxySessionCoordinator.inferSubtitleLanguage("Movie.cht.srt"))
        assertEquals("en", ProxySessionCoordinator.inferSubtitleLanguage("Movie.eng.srt"))
        assertEquals("ja", ProxySessionCoordinator.inferSubtitleLanguage("Movie.jpn.ass"))
        assertTrue(CatalogViewHelpers.naturalCompare("Ep2.mkv", "Ep10.mkv") < 0)
        assertNotNull(SubtitleMatcher.extractKeywords("简体中文特效.ass"))
    }

    @Test
    fun localProxyDisablesKeepAliveAndIoErrorsDoNotBypassAss() {
        assertEquals("close", SubtitleAssController.LOCAL_PROXY_HTTP_HEADERS["Connection"])

        assertTrue(PlayerActivity.isIoPlaybackError(PlaybackException.ERROR_CODE_IO_UNSPECIFIED))
        assertTrue(PlayerActivity.isIoPlaybackError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertFalse(PlayerActivity.isIoPlaybackError(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))

        // IO 错误首次只做瞬态重试（保留 ASS 管线）
        assertEquals(
            "retry_io",
            PlayerActivity.resolveErrorRetryAction(
                errorCode = PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                ioRetryCount = 0,
                assBypassed = false,
                forceStandardMode = false,
                assActive = true,
            ),
        )
        // IO 错误重试一次后直接报错，绝不误把 ASS 管线降级为标准模式
        assertEquals(
            "show_error",
            PlayerActivity.resolveErrorRetryAction(
                errorCode = PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                ioRetryCount = 1,
                assBypassed = false,
                forceStandardMode = false,
                assActive = true,
            ),
        )
        // 非 IO 错误才允许触发 ASS 绕过降级
        assertEquals(
            "bypass_ass",
            PlayerActivity.resolveErrorRetryAction(
                errorCode = PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                ioRetryCount = 0,
                assBypassed = false,
                forceStandardMode = false,
                assActive = true,
            ),
        )
        // Dolby Vision 解码失败优先切 HDR10 兼容模式重试一次
        assertEquals(
            "fallback_hdr10",
            PlayerActivity.resolveErrorRetryAction(
                errorCode = PlaybackException.ERROR_CODE_DECODING_FAILED,
                ioRetryCount = 0,
                assBypassed = false,
                forceStandardMode = false,
                assActive = true,
                isDvDecodingError = true,
                dvFallbackAttempted = false,
                hdr10Only = false,
            ),
        )
        // 已经尝试过 HDR10 回退则不再重复触发
        assertEquals(
            "bypass_ass",
            PlayerActivity.resolveErrorRetryAction(
                errorCode = PlaybackException.ERROR_CODE_DECODING_FAILED,
                ioRetryCount = 0,
                assBypassed = false,
                forceStandardMode = false,
                assActive = true,
                isDvDecodingError = true,
                dvFallbackAttempted = true,
                hdr10Only = true,
            ),
        )
    }

    @Test
    fun badgesDeduplicateAndAvoidDoubleDolbyVision() {
        assertEquals(
            null,
            io.github.ryanwang2333.rw_player.ui.player.formatShortCodecBadge("dvhe.08.06"),
        )
        val state = io.github.ryanwang2333.rw_player.ui.player.PlayerOverlayState(
            resolutionBadge = "4K",
            videoCodecBadge = "DV",
            hdrBadge = "DV",
        )
        assertEquals(listOf("4K", "DV"), state.badges)
    }

    @Test
    fun nearEndEofTreatedAsEndedOnlyWhenSafe() {
        val dur = 24 * 60 * 1000L // 24 分钟剧集
        // 片尾 3 秒内 + 根因 EOF + 代理无报错 -> 视为播完
        assertTrue(
            PlayerActivity.isNearEndEof(
                errorCode = PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                isEofCause = true,
                positionMs = dur - 3_000L,
                durationMs = dur,
                proxyHasError = false,
            ),
        )
        assertEquals(
            "treat_as_ended",
            PlayerActivity.resolveErrorRetryAction(
                errorCode = PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                ioRetryCount = 0,
                assBypassed = false,
                forceStandardMode = false,
                assActive = true,
                isNearEndEof = true,
            ),
        )
        // 片尾但代理有真实报错 -> 绝不吞错
        assertFalse(
            PlayerActivity.isNearEndEof(
                errorCode = PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                isEofCause = true,
                positionMs = dur - 3_000L,
                durationMs = dur,
                proxyHasError = true,
            ),
        )
        // 正片中途 EOF -> 绝不误判为播完
        assertFalse(
            PlayerActivity.isNearEndEof(
                errorCode = PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                isEofCause = true,
                positionMs = dur / 2,
                durationMs = dur,
                proxyHasError = false,
            ),
        )
        // 时长过短 (<30s) 或未知 (0) -> 绝不误判
        assertFalse(
            PlayerActivity.isNearEndEof(
                errorCode = PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                isEofCause = true,
                positionMs = 19_000L,
                durationMs = 20_000L,
                proxyHasError = false,
            ),
        )
        assertFalse(
            PlayerActivity.isNearEndEof(
                errorCode = PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                isEofCause = true,
                positionMs = 0L,
                durationMs = 0L,
                proxyHasError = false,
            ),
        )
    }

    @Test
    fun autoAudioSelectorPrefersSourceTrackOverSystemLocaleAndHandlesDualRenderers() {
        // auto 返回空列表以走 SourceFirstTrackSelector，显式语言覆盖完整标签
        assertTrue(PlayerActivity.audioPreferenceLanguages("auto").isEmpty())
        assertTrue(PlayerActivity.audioPreferenceLanguages("zh").contains("zh"))
        assertTrue(PlayerActivity.audioPreferenceLanguages("zh").contains("cmn"))
        assertTrue(PlayerActivity.audioPreferenceLanguages("en").contains("en"))
        assertTrue(PlayerActivity.audioPreferenceLanguages("ja").contains("ja"))

        // 1) 外国电影双音轨均无 default：必须选片源第 1 轨英语，不被中文配音抢走
        val foreignMovie = listOf(
            PlayerActivity.Companion.AudioTrackCandidate("id:2", 2, 0, 0, 0, isSupported = true, isDefault = false, hasMainOrNoRole = true, language = "eng"),
            PlayerActivity.Companion.AudioTrackCandidate("id:3", 3, 0, 1, 0, isSupported = true, isDefault = false, hasMainOrNoRole = true, language = "chi"),
        )
        assertEquals("id:2", PlayerActivity.pickAutoAudioTrackCandidate(foreignMovie)?.trackKey)

        // 2) 片源明确将第 2 轨英语设为 default：尊重 default 标记
        val defaultOnSecond = listOf(
            PlayerActivity.Companion.AudioTrackCandidate("id:2", 2, 0, 0, 0, isSupported = true, isDefault = false, hasMainOrNoRole = true, language = "chi"),
            PlayerActivity.Companion.AudioTrackCandidate("id:3", 3, 0, 1, 0, isSupported = true, isDefault = true, hasMainOrNoRole = true, language = "eng"),
        )
        assertEquals("id:3", PlayerActivity.pickAutoAudioTrackCandidate(defaultOnSecond)?.trackKey)

        // 3) 4K REMUX 双渲染器：TrueHD 英语仅 FFmpeg(r=1) 可解，AC3 国语硬件(r=0)可解
        //    合并逻辑轨后必须选片源首轨 TrueHD 英语（r=1），不能被排在后面的 AC3 国语反杀
        val remuxDualRenderer = listOf(
            PlayerActivity.Companion.AudioTrackCandidate("id:2", 2, 0, 0, 0, isSupported = false, isDefault = false, hasMainOrNoRole = true, language = "eng"),
            PlayerActivity.Companion.AudioTrackCandidate("id:3", 3, 0, 1, 0, isSupported = true, isDefault = false, hasMainOrNoRole = true, language = "chi"),
            PlayerActivity.Companion.AudioTrackCandidate("id:2", 2, 1, 0, 0, isSupported = true, isDefault = false, hasMainOrNoRole = true, language = "eng"),
            PlayerActivity.Companion.AudioTrackCandidate("id:3", 3, 1, 1, 0, isSupported = true, isDefault = false, hasMainOrNoRole = true, language = "chi"),
        )
        val pickedRemux = PlayerActivity.pickAutoAudioTrackCandidate(remuxDualRenderer)
        assertEquals("id:2", pickedRemux?.trackKey)
        assertEquals(1, pickedRemux?.rendererIndex)

        // 4) 同轨双渲染器都支持时优先较靠前渲染器（硬件优先）
        val bothSupportFirst = listOf(
            PlayerActivity.Companion.AudioTrackCandidate("id:2", 2, 1, 0, 0, isSupported = true, isDefault = false, hasMainOrNoRole = true, language = "eng"),
            PlayerActivity.Companion.AudioTrackCandidate("id:2", 2, 0, 0, 0, isSupported = true, isDefault = false, hasMainOrNoRole = true, language = "eng"),
        )
        assertEquals(0, PlayerActivity.pickAutoAudioTrackCandidate(bothSupportFirst)?.rendererIndex)

        // 5) 跳过非主角色评论轨，优先主音轨
        val commentaryFirst = listOf(
            PlayerActivity.Companion.AudioTrackCandidate("id:2", 2, 0, 0, 0, isSupported = true, isDefault = false, hasMainOrNoRole = false, language = "eng"),
            PlayerActivity.Companion.AudioTrackCandidate("id:3", 3, 0, 1, 0, isSupported = true, isDefault = false, hasMainOrNoRole = true, language = "eng"),
        )
        assertEquals("id:3", PlayerActivity.pickAutoAudioTrackCandidate(commentaryFirst)?.trackKey)
    }

    @Test
    fun subtitleMatcherFallsBackToLanguageScoringWhenPrefSourceMissing() {
        val embeddedOnly = listOf(
            SubtitleTrackCandidate(id = "e0", language = "en", label = "English", mimeType = "application/x-subrip", isExternal = false),
            SubtitleTrackCandidate(id = "e1", language = "zh-Hans", label = "简体中文", mimeType = "application/x-subrip", isExternal = false),
        )
        // 记忆为外挂字幕但当前片源只有内嵌字幕时，回落到语言打分选中简体中文（而非跨源误命中第 0 轨）
        val picked = SubtitleMatcher.pickBestSubtitleId(
            candidates = embeddedOnly,
            preferredLang = "zh",
            seriesPref = SeriesSubtitlePref(sourceType = "external", title = "old.srt", trackIndex = 0),
        )
        assertEquals("e1", picked)
    }
}
