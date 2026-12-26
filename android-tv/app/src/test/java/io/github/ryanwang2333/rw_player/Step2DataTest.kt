package io.github.ryanwang2333.rw_player

import io.github.ryanwang2333.rw_player.data.AppSettings
import io.github.ryanwang2333.rw_player.data.CatalogRepository
import io.github.ryanwang2333.rw_player.data.OpenListClient
import io.github.ryanwang2333.rw_player.data.ProxySessionCoordinator
import io.github.ryanwang2333.rw_player.ui.components.TvEditKey
import io.github.ryanwang2333.rw_player.ui.components.planTvEditExit
import io.github.ryanwang2333.rw_player.ui.components.resolveTvEditKeyAction
import io.github.ryanwang2333.rw_player.ui.focus.TvRowTopology
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Step2DataTest {
    @Test
    fun tvRowTopologyStepsStrictlyWithoutSkipping() {
        val topology = TvRowTopology(listOf("tabs", "status", "url", "pass", "actions", "tabs"))
        assertEquals(5, topology.rowIds.size)
        assertEquals("tabs", topology.firstRowId())
        assertEquals("actions", topology.lastRowId())

        assertNull(topology.prevRowId("tabs"))
        assertEquals("status", topology.nextRowId("tabs"))
        assertEquals("tabs", topology.prevRowId("status"))
        assertEquals("url", topology.nextRowId("status"))
        assertEquals("pass", topology.prevRowId("actions"))
        assertNull(topology.nextRowId("actions"))
        assertNull(topology.nextRowId("missing"))
    }

    @Test
    fun tvEditExitPlanDistinguishesDirectionalVsInPlaceExit() {
        val upPlan = planTvEditExit(resolveTvEditKeyAction(TvEditKey.DIRECTION_UP, true))
        assertTrue(upPlan.shouldExit)
        assertFalse(upPlan.returnFocusToSelf)
        assertEquals(-1, upPlan.moveDirection)

        val downPlan = planTvEditExit(resolveTvEditKeyAction(TvEditKey.DIRECTION_DOWN, true))
        assertTrue(downPlan.shouldExit)
        assertFalse(downPlan.returnFocusToSelf)
        assertEquals(1, downPlan.moveDirection)

        val backPlan = planTvEditExit(resolveTvEditKeyAction(TvEditKey.BACK, true))
        assertTrue(backPlan.shouldExit)
        assertTrue(backPlan.returnFocusToSelf)
        assertEquals(0, backPlan.moveDirection)

        val donePlan = planTvEditExit(resolveTvEditKeyAction(TvEditKey.ENTER, true))
        assertTrue(donePlan.shouldExit)
        assertTrue(donePlan.returnFocusToSelf)
        assertEquals(0, donePlan.moveDirection)
    }

    @Test
    fun openListResponseParsersMatchDesktopProtocol() {
        val loginJson = """{"code":200,"message":"success","data":{"token":"jwt-abc-123"}}"""
        assertEquals("jwt-abc-123", OpenListClient.parseLoginResponse(loginJson))

        val listJson = """
            {
              "code": 200,
              "message": "success",
              "data": {
                "content": [
                  {"name": "b.mkv", "size": 1024, "is_dir": false, "modified": "", "type": 0},
                  {"name": "音乐", "size": 0, "is_dir": true, "modified": "", "type": 1},
                  {"name": "a.flac", "size": 2048, "is_dir": false, "modified": "", "type": 0}
                ]
              }
            }
        """.trimIndent()
        val entries = OpenListClient.parseListResponse(listJson)
        assertEquals(3, entries.size)
        assertTrue(entries[0].isDir)
        assertEquals("音乐", entries[0].name)
        assertEquals("a.flac", entries[1].name)
        assertTrue(entries[1].isAudio)
        assertTrue(entries[2].isVideo)
    }

    @Test
    fun catalogParserHandlesSeriesStatusTotalEpisodesAndBadItems() {
        val raw = """
            {
              "version": 1,
              "generated_at": "2026-12-26T00:00:00Z",
              "image_base_url": "/images/",
              "items": [
                {"bad": true},
                {
                  "id": "tv-1",
                  "media_type": "series",
                  "title": "测试剧集",
                  "series_status": "ongoing",
                  "total_episodes": 24,
                  "episode_badge": "更至 12 集",
                  "tmdb_season_counts": {"1": 24},
                  "seasons": [
                    {
                      "season_number": 1,
                      "name": "第一季",
                      "episodes": [
                        {"episode_number": 2, "title": "第二集", "file_path": "/TV/E02.mkv", "file_name": "E02.mkv", "size_bytes": 200},
                        {"episode_number": 1, "title": "第一集", "file_path": "/TV/E01.mkv", "file_name": "E01.mkv", "size_bytes": 100}
                      ]
                    }
                  ]
                },
                {
                  "id": "mov-1",
                  "media_type": "movie",
                  "title": "测试电影",
                  "file_path": "/Movies/Demo.4K.mkv",
                  "size_bytes": 500000,
                  "quality_badges": ["4K DV"]
                }
              ]
            }
        """.trimIndent()
        val catalog = CatalogRepository.parseCatalogJson(raw, requireV1 = true)
        assertEquals(2, catalog.items.size)
        val series = catalog.items[0]
        assertEquals("ongoing", series.seriesStatus)
        assertEquals("连载中", series.seriesStatusLabel)
        assertEquals(24, series.remoteTotalEpisodes)
        assertEquals("更至 12 集", series.episodeSummaryBadge)
        assertEquals(24, series.tmdbSeasonCounts[1])
        assertEquals(1, series.seasons[0].episodes[0].episodeNumber)
        assertEquals(2, series.seasons[0].episodes[1].episodeNumber)

        val movie = catalog.items[1]
        assertTrue(movie.isMovie)
        assertEquals("4K DV", movie.episodeSummaryBadge)
    }

    @Test
    fun siblingCatalogUrlAndProxyPayloadMatchDesktop() {
        assertEquals(
            "https://catalog.example.com/rw_catalog.json",
            CatalogRepository.deriveSiblingCatalogUrl("https://drive.example.com/"),
        )
        assertNull(CatalogRepository.deriveSiblingCatalogUrl("http://192.168.1.2:5244"))
        assertNull(CatalogRepository.deriveSiblingCatalogUrl("http://localhost:5244"))

        assertTrue(CatalogRepository.isSameNameSubtitle("Ep01.mkv", "Ep01.chs.ass"))
        assertFalse(CatalogRepository.isSameNameSubtitle("Ep01.mkv", "Ep02.chs.ass"))

        val settings = AppSettings(
            baseUrl = "https://drive.example.com/",
            mode = AppSettings.MODE_OPENLIST_API,
            username = "admin",
            password = "secret",
            token = "jwt-xyz",
        )
        val meta = ProxySessionCoordinator.buildRegisterMediaJson(
            settings = settings,
            filePath = "Movies//Demo.mkv/",
            knownSize = 999L,
        )
        assertTrue(meta.contains(""""mode":"openlist_api""""))
        assertTrue(meta.contains(""""base_url":"https://drive.example.com""""))
        assertTrue(meta.contains(""""file_path":"/Movies/Demo.mkv""""))
        assertTrue(meta.contains(""""file_name":"Demo.mkv""""))
        assertTrue(meta.contains(""""token":"jwt-xyz""""))

        val okUrl = ProxySessionCoordinator.parseRegisterResponse(
            """{"ok":true,"stream_url":"http://127.0.0.1:18888/stream/tok/id/Demo.mkv"}""",
        )
        assertEquals("http://127.0.0.1:18888/stream/tok/id/Demo.mkv", okUrl.getOrThrow())
        assertTrue(
            ProxySessionCoordinator.parseRegisterResponse("""{"ok":false,"error":"bad"}""").isFailure,
        )
    }
}
