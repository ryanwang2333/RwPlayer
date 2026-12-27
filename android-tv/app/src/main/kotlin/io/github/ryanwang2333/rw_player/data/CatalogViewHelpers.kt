package io.github.ryanwang2333.rw_player.data

import java.util.Locale

data class CatalogSection(
    val id: String,
    val title: String,
    val items: List<CatalogItem>,
)

data class ResolvedPlaylistSlot(
    val title: String,
    val subtitle: String,
    val filePath: String,
    val sizeBytes: Long,
)

data class ResolvedEpisodePlaylist(
    val slots: List<ResolvedPlaylistSlot>,
    val startIndex: Int,
) {
    val hasPrevious: Boolean get() = startIndex > 0
    val hasNext: Boolean get() = startIndex >= 0 && startIndex < slots.lastIndex
    val current: ResolvedPlaylistSlot? get() = slots.getOrNull(startIndex)
    val previous: ResolvedPlaylistSlot? get() = slots.getOrNull(startIndex - 1)
    val next: ResolvedPlaylistSlot? get() = slots.getOrNull(startIndex + 1)
}

/**
 * 首页分类胶囊枚举（1:1 对齐 Windows 桌面端影视分类：全部 / 电影 / 剧集 / 动漫）。
 */
enum class CatalogCategoryFilter(val id: String, val label: String) {
    ALL("all", "全部"),
    MOVIE("movie", "电影"),
    SERIES("series", "剧集"),
    ANIME("anime", "动漫"),
}

/**
 * 大片库/长歌单轻量分页裁剪结果（防止 TV 内存爆炸）。
 */
data class PagedSlice<T>(
    val items: List<T>,
    val totalCount: Int,
    val hasMore: Boolean,
    val remainingCount: Int,
)

enum class GridDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

sealed class GridNavTarget {
    data class Cell(val index: Int) : GridNavTarget()
    data object CategoryBar : GridNavTarget()
    data object ExitSidebar : GridNavTarget()
    data object LoadMore : GridNavTarget()
    data object Stay : GridNavTarget()
}

data class EpisodeSegment(
    val index: Int,
    val start: Int,
    val end: Int,
    val label: String,
)

/**
 * 纯 Kotlin 首页、网格焦点拓扑与详情页数据编排辅助函数（可完整 JVM 单元测试）。
 */
object CatalogViewHelpers {
    const val POSTER_GRID_COLUMNS = 5
    const val POSTER_GRID_PAGE_SIZE = 60
    const val MUSIC_LIST_BATCH_SIZE = 50
    const val EPISODE_SEGMENT_SIZE = 30

    /**
     * 按真实 `rw_catalog.json` 数据组织非空首页海报栏目（保留兼容既有单测）：
     * - 最新更新（按 `addedAt` 倒序取前 20 条）
     * - 电影 / 剧集 / 动漫（各自非空才展示）
     */
    fun buildHomeSections(catalog: RwCatalog): List<CatalogSection> {
        val all = catalog.items
        if (all.isEmpty()) return emptyList()
        val sections = mutableListOf<CatalogSection>()

        val latest = sortByNewest(all).take(20)
        if (latest.isNotEmpty()) {
            sections.add(CatalogSection(id = "latest", title = "最新更新", items = latest))
        }

        val movies = all.filter { it.mediaType == "movie" }
        if (movies.isNotEmpty()) {
            sections.add(CatalogSection(id = "movies", title = "电影", items = movies))
        }

        val series = all.filter { it.mediaType == "series" }
        if (series.isNotEmpty()) {
            sections.add(CatalogSection(id = "series", title = "剧集", items = series))
        }

        val anime = all.filter { it.mediaType == "anime" }
        if (anime.isNotEmpty()) {
            sections.add(CatalogSection(id = "anime", title = "动漫", items = anime))
        }

        return sections
    }

    /**
     * 返回片库中实际存在内容的分类筛选胶囊列表（非空时首项固定为「全部」）。
     */
    fun buildAvailableCategories(catalog: RwCatalog): List<CatalogCategoryFilter> {
        val all = catalog.items
        if (all.isEmpty()) return emptyList()
        val result = mutableListOf(CatalogCategoryFilter.ALL)
        if (all.any { it.mediaType == "movie" }) result.add(CatalogCategoryFilter.MOVIE)
        if (all.any { it.mediaType == "series" }) result.add(CatalogCategoryFilter.SERIES)
        if (all.any { it.mediaType == "anime" }) result.add(CatalogCategoryFilter.ANIME)
        return result
    }

    /**
     * 按分类筛选并统一按最新入库时间倒序 + 年份倒序排列（对齐桌面端片库墙）。
     */
    fun filterAndSortItems(
        catalog: RwCatalog,
        category: CatalogCategoryFilter,
    ): List<CatalogItem> {
        val filtered = when (category) {
            CatalogCategoryFilter.ALL -> catalog.items
            CatalogCategoryFilter.MOVIE -> catalog.items.filter { it.mediaType == "movie" }
            CatalogCategoryFilter.SERIES -> catalog.items.filter { it.mediaType == "series" }
            CatalogCategoryFilter.ANIME -> catalog.items.filter { it.mediaType == "anime" }
        }
        return sortByNewest(filtered)
    }

    /**
     * 按 `media_type` 筛选并统一按最新入库时间倒序 + 年份倒序排列（对齐桌面端 `itemsForType`）。
     */
    fun itemsForMediaType(
        catalog: RwCatalog,
        mediaType: String,
    ): List<CatalogItem> {
        val target = mediaType.trim().lowercase(Locale.US)
        return sortByNewest(catalog.items.filter { it.mediaType.lowercase(Locale.US) == target })
    }

    private val genreEnToZh: Map<String, String> = mapOf(
        "sci-fi & fantasy" to "科幻",
        "science fiction" to "科幻",
        "sci-fi" to "科幻",
        "action & adventure" to "动作",
        "war & politics" to "历史",
        "action" to "动作",
        "adventure" to "冒险",
        "animation" to "动画",
        "comedy" to "喜剧",
        "crime" to "犯罪",
        "documentary" to "纪录片",
        "drama" to "剧情",
        "family" to "家庭",
        "fantasy" to "奇幻",
        "history" to "历史",
        "horror" to "恐怖",
        "music" to "音乐",
        "mystery" to "悬疑",
        "romance" to "爱情",
        "thriller" to "惊悚",
        "war" to "战争",
        "western" to "西部",
        "kids" to "儿童",
        "reality" to "真人秀",
        "news" to "新闻",
        "soap" to "肥皂剧",
        "talk" to "脱口秀",
        "tv movie" to "电视电影",
    )

    /** 1:1 对齐桌面端 `RwCatalog.normalizeGenre`：纯中文题材归一化兜底。 */
    fun normalizeGenre(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return genreEnToZh[trimmed.lowercase(Locale.US)] ?: trimmed
    }

    fun normalizeGenres(rawGenres: Iterable<String>): List<String> {
        val out = mutableListOf<String>()
        val seen = linkedSetOf<String>()
        for (g in rawGenres) {
            val norm = normalizeGenre(g)
            if (norm.isNotEmpty() && seen.add(norm)) out.add(norm)
        }
        return out
    }

    /** 1:1 对齐桌面端 `RwCatalog.collectGenres`：按影片数量降序提取高频中文题材胶囊。 */
    fun collectGenres(
        items: Iterable<CatalogItem>,
        maxCount: Int = 7,
    ): List<String> {
        val counts = linkedMapOf<String, Int>()
        for (item in items) {
            for (g in normalizeGenres(item.genres)) {
                counts[g] = (counts[g] ?: 0) + 1
            }
        }
        val sorted = counts.entries.sortedWith(
            compareByDescending<Map.Entry<String, Int>> { it.value }
                .thenBy { it.key },
        )
        return (if (maxCount > 0 && sorted.size > maxCount) sorted.subList(0, maxCount) else sorted)
            .map { it.key }
    }

    /** 1:1 对齐桌面端 `RwCatalog.collectRegions`：按常用顺序排列地区。 */
    fun collectRegions(items: Iterable<CatalogItem>): List<String> {
        val preferredOrder = listOf("国产", "欧美", "日韩")
        val counts = linkedMapOf<String, Int>()
        for (item in items) {
            val r = item.region.trim()
            if (r.isNotEmpty()) counts[r] = (counts[r] ?: 0) + 1
        }
        if (counts.isEmpty()) return emptyList()
        return counts.keys.sortedWith { a, b ->
            val ia = preferredOrder.indexOf(a)
            val ib = preferredOrder.indexOf(b)
            when {
                ia >= 0 && ib >= 0 -> ia.compareTo(ib)
                ia >= 0 -> -1
                ib >= 0 -> 1
                else -> {
                    val c = (counts[b] ?: 0).compareTo(counts[a] ?: 0)
                    if (c != 0) c else a.compareTo(b)
                }
            }
        }
    }

    /** 1:1 对齐桌面端 `RwCatalog.filterItems`：按类型/地区筛选并按最新排序。 */
    fun filterItemsByGenreAndRegion(
        items: List<CatalogItem>,
        genre: String? = null,
        region: String? = null,
    ): List<CatalogItem> {
        val targetGenre = normalizeGenre(genre.orEmpty())
        val targetRegion = region?.trim().orEmpty()
        return sortByNewest(
            items.filter { item ->
                val genreOk = targetGenre.isEmpty() ||
                    targetGenre == "全部" ||
                    normalizeGenres(item.genres).contains(targetGenre)
                val regionOk = targetRegion.isEmpty() ||
                    targetRegion == "全部" ||
                    targetRegion == "全部地区" ||
                    item.region.trim() == targetRegion
                genreOk && regionOk
            },
        )
    }

    fun sortByNewest(items: List<CatalogItem>): List<CatalogItem> = items.sortedWith(
        compareByDescending<CatalogItem> { it.addedAt.orEmpty() }
            .thenByDescending { it.year ?: 0 }
            .thenByDescending { it.rating ?: 0.0 },
    )

    /**
     * 轻量分页/分批裁剪（海报墙默认 60 部/批，音乐列表默认 50 首/批），严禁无限制全量展开。
     */
    fun <T> slicePagedItems(
        items: List<T>,
        loadedLimit: Int,
        minBatchSize: Int = POSTER_GRID_PAGE_SIZE,
    ): PagedSlice<T> {
        val safeLimit = loadedLimit.coerceAtLeast(minBatchSize)
        val total = items.size
        val end = safeLimit.coerceAtMost(total)
        val remaining = (total - end).coerceAtLeast(0)
        return PagedSlice(
            items = if (end == total) items else items.subList(0, end),
            totalCount = total,
            hasMore = remaining > 0,
            remainingCount = remaining,
        )
    }

    /**
     * 切换分类时计算重置后的默认安全分页上限与聚焦目标（网格回顶，焦点落在当前分类胶囊）。
     */
    fun nextLimitAfterCategoryChange(pageSize: Int = POSTER_GRID_PAGE_SIZE): Int =
        pageSize.coerceAtLeast(1)

    /**
     * 单层网格确定性 `(row, col)` D-Pad 焦点拓扑：
     * - 第 0 列按 ← 平滑进入左侧悬浮侧边栏；其余列按 ← 到 `index - 1`；
     * - 行尾（包含未排满的末行末尾卡片）按 → 锁定不越界、不串行；
     * - 第 0 行按 ↑ 回到上方分类胶囊排；
     * - 按 ↓ 时若末行下方还有「加载更多」按钮则落到 `LoadMore`，否则若下一行未排满则 clamp 到最后一张卡片。
     */
    fun resolveGridNavigation(
        currentIndex: Int,
        itemCount: Int,
        columns: Int,
        direction: GridDirection,
        hasLoadMore: Boolean,
    ): GridNavTarget {
        if (itemCount <= 0 || columns <= 0 || currentIndex !in 0 until itemCount) {
            return GridNavTarget.Stay
        }
        val row = currentIndex / columns
        val col = currentIndex % columns
        val lastRow = (itemCount - 1) / columns

        return when (direction) {
            GridDirection.LEFT -> {
                if (col == 0) GridNavTarget.ExitSidebar else GridNavTarget.Cell(currentIndex - 1)
            }
            GridDirection.RIGHT -> {
                if (col == columns - 1 || currentIndex == itemCount - 1) {
                    GridNavTarget.Stay
                } else {
                    GridNavTarget.Cell(currentIndex + 1)
                }
            }
            GridDirection.UP -> {
                if (row == 0) GridNavTarget.CategoryBar else GridNavTarget.Cell((row - 1) * columns + col)
            }
            GridDirection.DOWN -> {
                if (row == lastRow) {
                    if (hasLoadMore) GridNavTarget.LoadMore else GridNavTarget.Stay
                } else {
                    val candidate = (row + 1) * columns + col
                    GridNavTarget.Cell(candidate.coerceAtMost(itemCount - 1))
                }
            }
        }
    }

    /**
     * 1:1 对齐桌面端海报卡右上角微胶囊：优先主画质徽标，无则回退评分。
     */
    fun pickPosterTopRightBadge(item: CatalogItem): String? =
        item.qualityBadges.firstOrNull() ?: formatRating(item.rating)

    /**
     * 1:1 对齐桌面端海报卡第二行副标题：`年份 · 类型` / `年份 · 集数` / `年份 · ★ 评分`。
     */
    fun formatPosterSubtitle(item: CatalogItem): String {
        val parts = mutableListOf<String>()
        item.year?.let { parts.add(it.toString()) }
        val firstGenre = normalizeGenres(item.genres).firstOrNull()
        when {
            firstGenre != null -> parts.add(firstGenre)
            !item.isMovie && !item.episodeSummaryBadge.isNullOrBlank() -> parts.add(item.episodeSummaryBadge!!)
            else -> formatRating(item.rating)?.let { parts.add(it) }
        }
        return parts.joinToString(" · ")
    }

    /**
     * 1:1 对齐桌面端长剧分集自动分段（单季 > 30 集）。
     */
    fun buildEpisodeSegments(
        episodes: List<CatalogEpisode>,
        segmentSize: Int = EPISODE_SEGMENT_SIZE,
    ): List<EpisodeSegment> {
        if (episodes.isEmpty() || segmentSize <= 0) return emptyList()
        val count = episodes.size
        val segCount = (count + segmentSize - 1) / segmentSize
        return List(segCount) { s ->
            val start = s * segmentSize
            val end = (start + segmentSize).coerceAtMost(count)
            val startNum = episodes[start].episodeNumber.takeIf { it > 0 } ?: (start + 1)
            val endNum = episodes[end - 1].episodeNumber.takeIf { it > 0 } ?: end
            val label = if (startNum == endNum) "$startNum" else "$startNum-$endNum"
            EpisodeSegment(index = s, start = start, end = end, label = label)
        }
    }

    /**
     * 挑选首页 Hero 聚光灯默认推荐项（优先有 Backdrop + 高评分）。
     */
    fun pickHeroItem(catalog: RwCatalog): CatalogItem? = pickHeroItemFromList(catalog.items)

    fun pickHeroItemFromList(items: List<CatalogItem>): CatalogItem? {
        if (items.isEmpty()) return null
        return items.maxWithOrNull(
            compareBy<CatalogItem> { !it.backdrop.isNullOrBlank() }
                .thenBy { !it.poster.isNullOrBlank() }
                .thenBy { it.addedAt.orEmpty() }
                .thenBy { it.rating ?: 0.0 },
        )
    }

    /**
     * 为详情页某部剧集构建完整跨季播放队列并精准定位当前选集索引（支撑播放器内上一集 / 下一集）。
     */
    fun buildEpisodePlaylist(
        item: CatalogItem,
        selectedSeason: CatalogSeason? = null,
        selectedEpisode: CatalogEpisode? = null,
    ): ResolvedEpisodePlaylist {
        val slots = mutableListOf<ResolvedPlaylistSlot>()
        var targetIndex = 0
        val targetPath = selectedEpisode?.normalizedPath

        var seasonMatched = false
        for (season in item.seasons) {
            for (ep in season.episodes) {
                val epLabel = if (item.seasons.size > 1) {
                    "${season.displayName} · ${ep.displayName}"
                } else {
                    ep.displayName
                }
                if (targetPath != null && ep.normalizedPath == targetPath) {
                    targetIndex = slots.size
                } else if (targetPath == null &&
                    !seasonMatched &&
                    selectedSeason != null &&
                    season.seasonNumber == selectedSeason.seasonNumber &&
                    season.episodes.firstOrNull() == ep
                ) {
                    targetIndex = slots.size
                    seasonMatched = true
                }
                slots.add(
                    ResolvedPlaylistSlot(
                        title = item.title,
                        subtitle = epLabel,
                        filePath = ep.filePath,
                        sizeBytes = ep.sizeBytes,
                    ),
                )
            }
        }

        if (slots.isEmpty() && !item.filePath.isNullOrBlank()) {
            slots.add(
                ResolvedPlaylistSlot(
                    title = item.title,
                    subtitle = "",
                    filePath = item.filePath,
                    sizeBytes = item.sizeBytes,
                ),
            )
            targetIndex = 0
        }

        return ResolvedEpisodePlaylist(
            slots = slots,
            startIndex = if (slots.isEmpty()) -1 else targetIndex.coerceIn(0, slots.lastIndex),
        )
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return when {
            mb >= 1024.0 -> String.format(Locale.US, "%.1f GB", mb / 1024.0)
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            else -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        }
    }

    fun formatRating(rating: Double?): String? {
        if (rating == null || rating <= 0.0) return null
        return String.format(Locale.US, "★ %.1f", rating)
    }

    /** 与桌面端 `MediaUtils.naturalCompare` 对齐的自然排序比较器（数字段按数值比较）。 */
    fun naturalCompare(a: String, b: String): Int {
        val la = a.lowercase(Locale.US)
        val lb = b.lowercase(Locale.US)
        var ia = 0
        var ib = 0
        while (ia < la.length && ib < lb.length) {
            val ca = la[ia]
            val cb = lb[ib]
            if (ca.isDigit() && cb.isDigit()) {
                var ea = ia
                while (ea < la.length && la[ea].isDigit()) ea++
                var eb = ib
                while (eb < lb.length && lb[eb].isDigit()) eb++
                val na = la.substring(ia, ea).trimStart('0').ifEmpty { "0" }
                val nb = lb.substring(ib, eb).trimStart('0').ifEmpty { "0" }
                val lenCmp = na.length.compareTo(nb.length)
                if (lenCmp != 0) return lenCmp
                val strCmp = na.compareTo(nb)
                if (strCmp != 0) return strCmp
                ia = ea
                ib = eb
            } else {
                val cmp = ca.compareTo(cb)
                if (cmp != 0) return cmp
                ia++
                ib++
            }
        }
        return la.length.compareTo(lb.length)
    }
}
