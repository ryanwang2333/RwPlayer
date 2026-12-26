package io.github.ryanwang2333.rw_player

import io.github.ryanwang2333.rw_player.data.CatalogCategoryFilter
import io.github.ryanwang2333.rw_player.data.CatalogEpisode
import io.github.ryanwang2333.rw_player.data.CatalogItem
import io.github.ryanwang2333.rw_player.data.CatalogViewHelpers
import io.github.ryanwang2333.rw_player.data.GridDirection
import io.github.ryanwang2333.rw_player.data.GridNavTarget
import io.github.ryanwang2333.rw_player.data.RwCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Step33UnitTest {
    @Test
    fun categoryFilteringOnlyShowsNonEmptyTabsAndSortsByNewest() {
        val m1 = CatalogItem(id = "m1", mediaType = "movie", title = "旧电影", year = 2020, addedAt = "2026-01-01")
        val m2 = CatalogItem(id = "m2", mediaType = "movie", title = "新电影", year = 2025, addedAt = "2026-12-01")
        val s1 = CatalogItem(id = "s1", mediaType = "series", title = "剧集", year = 2024, addedAt = "2026-06-01")
        val catalog = RwCatalog(items = listOf(m1, m2, s1))

        val categories = CatalogViewHelpers.buildAvailableCategories(catalog)
        assertEquals(
            listOf(CatalogCategoryFilter.ALL, CatalogCategoryFilter.MOVIE, CatalogCategoryFilter.SERIES),
            categories,
        )

        val allSorted = CatalogViewHelpers.filterAndSortItems(catalog, CatalogCategoryFilter.ALL)
        assertEquals(listOf("m2", "s1", "m1"), allSorted.map { it.id })

        val moviesOnly = CatalogViewHelpers.filterAndSortItems(catalog, CatalogCategoryFilter.MOVIE)
        assertEquals(listOf("m2", "m1"), moviesOnly.map { it.id })

        val animeEmpty = CatalogViewHelpers.filterAndSortItems(catalog, CatalogCategoryFilter.ANIME)
        assertTrue(animeEmpty.isEmpty())
    }

    @Test
    fun pagingBatchSliceProtectsLargeLibrariesAndResetsOnCategorySwitch() {
        val items = (1..125).map { idx -> CatalogItem(id = "id_$idx", title = "影片 $idx") }
        val firstBatch = CatalogViewHelpers.slicePagedItems(items, loadedLimit = 60, minBatchSize = 60)
        assertEquals(60, firstBatch.items.size)
        assertEquals(125, firstBatch.totalCount)
        assertTrue(firstBatch.hasMore)
        assertEquals(65, firstBatch.remainingCount)

        val secondBatch = CatalogViewHelpers.slicePagedItems(items, loadedLimit = 120, minBatchSize = 60)
        assertEquals(120, secondBatch.items.size)
        assertTrue(secondBatch.hasMore)
        assertEquals(5, secondBatch.remainingCount)

        val fullBatch = CatalogViewHelpers.slicePagedItems(items, loadedLimit = 180, minBatchSize = 60)
        assertEquals(125, fullBatch.items.size)
        assertFalse(fullBatch.hasMore)
        assertEquals(0, fullBatch.remainingCount)

        assertEquals(60, CatalogViewHelpers.nextLimitAfterCategoryChange())
        val musicBatch = CatalogViewHelpers.slicePagedItems(items, loadedLimit = 10, minBatchSize = 50)
        assertEquals(50, musicBatch.items.size)
        assertTrue(musicBatch.hasMore)
    }

    @Test
    fun deterministicGridNavigationHandlesEdgesPartialLastRowAndLoadMore() {
        // 5 列 × 12 项 => 第 0 行 [0..4]，第 1 行 [5..9]，末行未排满 [10, 11]
        val itemCount = 12
        val cols = 5

        // 第 0 列按 ← 进侧边栏；其余列 ← 回到左侧相邻卡片
        assertEquals(GridNavTarget.ExitSidebar, CatalogViewHelpers.resolveGridNavigation(0, itemCount, cols, GridDirection.LEFT, false))
        assertEquals(GridNavTarget.ExitSidebar, CatalogViewHelpers.resolveGridNavigation(5, itemCount, cols, GridDirection.LEFT, false))
        assertEquals(GridNavTarget.ExitSidebar, CatalogViewHelpers.resolveGridNavigation(10, itemCount, cols, GridDirection.LEFT, false))
        assertEquals(GridNavTarget.Cell(6), CatalogViewHelpers.resolveGridNavigation(7, itemCount, cols, GridDirection.LEFT, false))

        // 行尾（含未排满末行末尾）按 → 锁定不越界不串行
        assertEquals(GridNavTarget.Stay, CatalogViewHelpers.resolveGridNavigation(4, itemCount, cols, GridDirection.RIGHT, false))
        assertEquals(GridNavTarget.Stay, CatalogViewHelpers.resolveGridNavigation(9, itemCount, cols, GridDirection.RIGHT, false))
        assertEquals(GridNavTarget.Stay, CatalogViewHelpers.resolveGridNavigation(11, itemCount, cols, GridDirection.RIGHT, false))
        assertEquals(GridNavTarget.Cell(3), CatalogViewHelpers.resolveGridNavigation(2, itemCount, cols, GridDirection.RIGHT, false))

        // 顶行按 ↑ 回分类胶囊排；非顶行精确上移一行
        assertEquals(GridNavTarget.CategoryBar, CatalogViewHelpers.resolveGridNavigation(0, itemCount, cols, GridDirection.UP, false))
        assertEquals(GridNavTarget.CategoryBar, CatalogViewHelpers.resolveGridNavigation(4, itemCount, cols, GridDirection.UP, false))
        assertEquals(GridNavTarget.Cell(2), CatalogViewHelpers.resolveGridNavigation(7, itemCount, cols, GridDirection.UP, false))

        // 按 ↓ 到未排满末行时精确 clamp 到末尾卡片 (11)
        assertEquals(GridNavTarget.Cell(11), CatalogViewHelpers.resolveGridNavigation(8, itemCount, cols, GridDirection.DOWN, false))
        assertEquals(GridNavTarget.Cell(11), CatalogViewHelpers.resolveGridNavigation(9, itemCount, cols, GridDirection.DOWN, false))
        assertEquals(GridNavTarget.Cell(10), CatalogViewHelpers.resolveGridNavigation(5, itemCount, cols, GridDirection.DOWN, false))

        // 末行按 ↓：有加载更多则落到 LoadMore，否则 Stay
        assertEquals(GridNavTarget.LoadMore, CatalogViewHelpers.resolveGridNavigation(10, itemCount, cols, GridDirection.DOWN, true))
        assertEquals(GridNavTarget.Stay, CatalogViewHelpers.resolveGridNavigation(11, itemCount, cols, GridDirection.DOWN, false))
    }

    @Test
    fun posterMetaBadgeAndEpisodeSegmentsMatchDesktopRules() {
        val movieWithQuality = CatalogItem(
            id = "m1",
            mediaType = "movie",
            title = "测试电影",
            year = 2025,
            rating = 8.6,
            genres = listOf("科幻", "动作"),
            qualityBadges = listOf("4K", "HDR"),
        )
        assertEquals("4K", CatalogViewHelpers.pickPosterTopRightBadge(movieWithQuality))
        assertEquals("2025 · 科幻", CatalogViewHelpers.formatPosterSubtitle(movieWithQuality))

        val movieNoQuality = CatalogItem(
            id = "m2",
            mediaType = "movie",
            title = "评分电影",
            year = 2023,
            rating = 7.9,
        )
        assertEquals("★ 7.9", CatalogViewHelpers.pickPosterTopRightBadge(movieNoQuality))
        assertEquals("2023 · ★ 7.9", CatalogViewHelpers.formatPosterSubtitle(movieNoQuality))

        val blankMovie = CatalogItem(id = "m3", mediaType = "movie", title = "空白")
        assertNull(CatalogViewHelpers.pickPosterTopRightBadge(blankMovie))
        assertEquals("", CatalogViewHelpers.formatPosterSubtitle(blankMovie))

        val episodes = (1..65).map { CatalogEpisode(episodeNumber = it, title = "E$it", filePath = "/s/e$it.mkv") }
        val segments = CatalogViewHelpers.buildEpisodeSegments(episodes, segmentSize = 30)
        assertEquals(listOf("1-30", "31-60", "61-65"), segments.map { it.label })
        assertEquals(0, segments[0].start)
        assertEquals(30, segments[0].end)
        assertEquals(60, segments[2].start)
        assertEquals(65, segments[2].end)
    }

    @Test
    fun genreNormalizationAndRegionOrderingMatchDesktop() {
        val m1 = CatalogItem(id = "1", mediaType = "movie", title = "A", genres = listOf("Science Fiction", "科幻", "Action"), region = "欧美", addedAt = "2026-11-01")
        val m2 = CatalogItem(id = "2", mediaType = "movie", title = "B", genres = listOf("Sci-Fi", "剧情"), region = "国产", addedAt = "2026-12-01")
        val m3 = CatalogItem(id = "3", mediaType = "movie", title = "C", genres = listOf("Drama"), region = "日韩", addedAt = "2026-10-01")
        val catalog = RwCatalog(items = listOf(m1, m2, m3))

        val movies = CatalogViewHelpers.itemsForMediaType(catalog, "movie")
        assertEquals(listOf("2", "1", "3"), movies.map { it.id })

        assertEquals(listOf("剧情", "科幻", "动作"), CatalogViewHelpers.collectGenres(movies, maxCount = 7))
        assertEquals(listOf("国产", "欧美", "日韩"), CatalogViewHelpers.collectRegions(movies))

        assertEquals(listOf("2"), CatalogViewHelpers.filterItemsByGenreAndRegion(movies, genre = "科幻", region = "国产").map { it.id })
        assertEquals(listOf("2", "1"), CatalogViewHelpers.filterItemsByGenreAndRegion(movies, genre = "sci-fi", region = "全部地区").map { it.id })
    }
}
