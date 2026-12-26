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
 * 纯 Kotlin 首页与详情页数据编排辅助函数（可完整 JVM 单元测试）。
 */
object CatalogViewHelpers {
    /**
     * 按真实 `rw_catalog.json` 数据组织非空首页海报栏目：
     * - 最新更新（按 `addedAt` 倒序取前 20 条）
     * - 电影 / 剧集 / 动漫（各自非空才展示）
     */
    fun buildHomeSections(catalog: RwCatalog): List<CatalogSection> {
        val all = catalog.items
        if (all.isEmpty()) return emptyList()
        val sections = mutableListOf<CatalogSection>()

        val latest = all.sortedWith(
            compareByDescending<CatalogItem> { it.addedAt.orEmpty() }
                .thenByDescending { it.year ?: 0 },
        ).take(20)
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
     * 挑选首页 Hero 聚光灯默认推荐项（优先有 Backdrop + 高评分）。
     */
    fun pickHeroItem(catalog: RwCatalog): CatalogItem? {
        val all = catalog.items
        if (all.isEmpty()) return null
        return all.maxWithOrNull(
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
                    selectedSeason != null &&
                    season.seasonNumber == selectedSeason.seasonNumber &&
                    slots.none { it.subtitle.startsWith(season.displayName) } &&
                    season.episodes.firstOrNull() == ep
                ) {
                    targetIndex = slots.size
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
}
