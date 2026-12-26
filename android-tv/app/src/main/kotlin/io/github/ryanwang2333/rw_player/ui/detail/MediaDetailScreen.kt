package io.github.ryanwang2333.rw_player.ui.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.ImageLoader
import io.github.ryanwang2333.rw_player.data.CatalogEpisode
import io.github.ryanwang2333.rw_player.data.CatalogItem
import io.github.ryanwang2333.rw_player.data.CatalogSeason
import io.github.ryanwang2333.rw_player.data.CatalogViewHelpers
import io.github.ryanwang2333.rw_player.data.GridDirection
import io.github.ryanwang2333.rw_player.data.GridNavTarget
import io.github.ryanwang2333.rw_player.data.RwCatalog
import io.github.ryanwang2333.rw_player.ui.components.RwBadgeTone
import io.github.ryanwang2333.rw_player.ui.components.RwMetaBadge
import io.github.ryanwang2333.rw_player.ui.focus.ProvideRwTvPivotScroll
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import io.github.ryanwang2333.rw_player.ui.image.RwBackdropImage
import io.github.ryanwang2333.rw_player.ui.image.RwPosterImage
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.RwTvRadii
import io.github.ryanwang2333.rw_player.ui.theme.tabularTextStyle

private const val EPISODE_GRID_COLUMNS = 8

/**
 * 1:1 复刻 Windows 桌面端 `app/lib/ui/desktop/media_detail_page.dart` 的详情页：
 * - 上半部 `#12141E` 深色影院舞台：右侧 70% 原色剧照 + 左侧 30%->84% 羽化渐隐 + 底部暗角；
 * - 左侧 `180x270` 圆角 `16.dp` 2:3 竖版海报 + 右侧高对比胶囊排、大标题、原名、元信息与纯白「立即播放」胶囊；
 * - 下半部干净「剧情简介」+ 电影只读文件路径条 + B 站风格紧凑数字方格选集区（>30 集自动分段 Tab，方向键零死角）；
 * - 零虚拟返回按钮，纯遥控器返回键关闭覆层退回原位海报卡。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun MediaDetailScreen(
    item: CatalogItem,
    catalog: RwCatalog,
    imageLoader: ImageLoader,
    authToken: String?,
    onPlayMovie: (CatalogItem) -> Unit,
    onPlayEpisode: (CatalogItem, CatalogSeason, CatalogEpisode) -> Unit,
    onOpenExternal: (CatalogItem, CatalogSeason?, CatalogEpisode?) -> Unit,
) {
    val seasons = item.seasons
    var selectedSeasonIdx by remember(item.id) { mutableIntStateOf(0) }
    val safeSeasonIdx = selectedSeasonIdx.coerceIn(0, (seasons.size - 1).coerceAtLeast(0))
    val activeSeason = seasons.getOrNull(safeSeasonIdx)
    val episodes = activeSeason?.episodes.orEmpty()
    val segments = remember(activeSeason?.seasonNumber, episodes.size) {
        if (episodes.size > CatalogViewHelpers.EPISODE_SEGMENT_SIZE) {
            CatalogViewHelpers.buildEpisodeSegments(episodes)
        } else {
            emptyList()
        }
    }
    var selectedSegmentIdx by remember(item.id, safeSeasonIdx) { mutableIntStateOf(0) }
    val safeSegIdx = selectedSegmentIdx.coerceIn(0, (segments.size - 1).coerceAtLeast(0))
    val visibleEpisodes = remember(activeSeason?.seasonNumber, episodes, segments, safeSegIdx) {
        if (segments.isNotEmpty()) {
            val seg = segments[safeSegIdx]
            episodes.subList(seg.start, seg.end)
        } else {
            episodes
        }
    }

    val playBtnFocus = remember { FocusRequester() }
    val firstSeasonFocus = remember { FocusRequester() }
    val firstSegmentFocus = remember { FocusRequester() }
    val epFocusRequesters = remember(activeSeason?.seasonNumber, safeSegIdx, visibleEpisodes.size) {
        List(visibleEpisodes.size) { FocusRequester() }
    }

    val verticalScroll = rememberScrollState()
    val seasonScroll = rememberScrollState()
    val segmentScroll = rememberScrollState()

    LaunchedEffect(item.id) {
        withFrameNanos { }
        withFrameNanos { }
        runCatching { playBtnFocus.requestFocus() }
    }

    val backdropUrl = catalog.resolveImageUrl(item.backdrop ?: item.poster)
    val posterUrl = catalog.resolveImageUrl(item.poster)

    val downFromHero = when {
        !item.isMovie && seasons.size > 1 -> firstSeasonFocus
        !item.isMovie && segments.isNotEmpty() -> firstSegmentFocus
        !item.isMovie && epFocusRequesters.isNotEmpty() -> epFocusRequesters.first()
        else -> null
    }
    val upFromEpisodes = when {
        segments.isNotEmpty() -> firstSegmentFocus
        seasons.size > 1 -> firstSeasonFocus
        else -> playBtnFocus
    }

    ProvideRwTvPivotScroll {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(RwTvColors.Background)
                .verticalScroll(verticalScroll)
                .padding(bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // 上半部：#12141E 影院头图舞台（右侧 70% 原色剧照 + 左侧多段羽化）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(352.dp)
                    .background(RwTvColors.CinemaStageBg),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.70f)
                        .fillMaxHeight()
                        .align(Alignment.CenterEnd),
                ) {
                    RwBackdropImage(
                        url = backdropUrl,
                        contentDescription = item.title,
                        imageLoader = imageLoader,
                        bearerToken = authToken,
                        authOriginUrl = catalog.catalogUrl,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                0.0f to RwTvColors.CinemaStageBg,
                                0.30f to RwTvColors.CinemaStageBg,
                                0.44f to RwTvColors.CinemaStageBg.copy(alpha = 0.82f),
                                0.64f to RwTvColors.CinemaStageBg.copy(alpha = 0.20f),
                                0.84f to Color.Transparent,
                            ),
                        ),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.68f to RwTvColors.CinemaStageBg.copy(alpha = 0.18f),
                                1.0f to RwTvColors.CinemaStageBg.copy(alpha = 0.65f),
                            ),
                        ),
                )

                // 左 2:3 竖版海报 + 右暗底高对比信息与纯白操作胶囊
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = 44.dp, vertical = 26.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Box(
                        modifier = Modifier
                            .width(172.dp)
                            .aspectRatio(2f / 3f)
                            .clip(RoundedCornerShape(RwTvRadii.LG.dp))
                            .border(1.dp, RwTvColors.RimBorderStrong, RoundedCornerShape(RwTvRadii.LG.dp)),
                    ) {
                        RwPosterImage(
                            url = posterUrl,
                            title = item.title,
                            imageLoader = imageLoader,
                            bearerToken = authToken,
                            authOriginUrl = catalog.catalogUrl,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (item.pool == "permanent") {
                                RwMetaBadge("永久珍藏", RwBadgeTone.ONLINE)
                            }
                            item.year?.let { RwMetaBadge(it.toString(), RwBadgeTone.HERO) }
                            CatalogViewHelpers.formatRating(item.rating)?.let {
                                RwMetaBadge(it, RwBadgeTone.HERO)
                            }
                            item.seriesStatusLabel?.let { st ->
                                val tone = when (item.seriesStatus) {
                                    "ongoing" -> RwBadgeTone.ONGOING
                                    "filling" -> RwBadgeTone.FILLING
                                    else -> RwBadgeTone.HERO
                                }
                                RwMetaBadge(st, tone)
                            }
                            item.qualityBadges.take(3).forEach { q ->
                                RwMetaBadge(q, RwBadgeTone.QUALITY)
                            }
                        }

                        Text(
                            text = item.title,
                            color = Color.White,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )

                        if (item.originalTitle.isNotBlank() && item.originalTitle != item.title) {
                            Text(
                                text = item.originalTitle,
                                color = RwTvColors.HeroSubtitle,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        val metaParts = buildList {
                            if (item.region.isNotBlank()) add(item.region)
                            if (item.genres.isNotEmpty()) add(item.genres.take(4).joinToString(" / "))
                            if (!item.isMovie && !item.episodeSummaryBadge.isNullOrBlank()) {
                                val epText = if (seasons.size > 1) {
                                    "${seasons.size} 季 · ${item.episodeSummaryBadge}"
                                } else {
                                    item.episodeSummaryBadge!!
                                }
                                add(epText)
                            }
                            if (item.isMovie && item.sizeBytes > 0L) {
                                add(CatalogViewHelpers.formatFileSize(item.sizeBytes))
                            }
                        }
                        if (metaParts.isNotEmpty()) {
                            Text(
                                text = metaParts.joinToString("  ·  "),
                                color = RwTvColors.HeroMeta,
                                fontSize = 13.sp,
                                style = tabularTextStyle(FontWeight.Normal),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            modifier = Modifier.focusGroup(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            DetailPrimaryButton(
                                label = "立即播放",
                                primary = true,
                                modifier = Modifier
                                    .focusRequester(playBtnFocus)
                                    .focusProperties {
                                        if (downFromHero != null) down = downFromHero
                                    }
                                    .rwHorizontalBoundary(isFirst = true, isLast = false),
                                onClick = {
                                    if (!item.isMovie && activeSeason != null && episodes.isNotEmpty()) {
                                        onPlayEpisode(item, activeSeason, episodes.first())
                                    } else {
                                        onPlayMovie(item)
                                    }
                                },
                            )
                            DetailPrimaryButton(
                                label = "外部播放",
                                primary = false,
                                modifier = Modifier
                                    .focusProperties {
                                        if (downFromHero != null) down = downFromHero
                                    }
                                    .rwHorizontalBoundary(isFirst = false, isLast = true),
                                onClick = {
                                    if (!item.isMovie && activeSeason != null && episodes.isNotEmpty()) {
                                        onOpenExternal(item, activeSeason, episodes.first())
                                    } else {
                                        onOpenExternal(item, null, null)
                                    }
                                },
                            )
                        }
                    }
                }
            }

            // 剧情简介（对齐桌面端干净无多余外框）
            if (item.overview.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 44.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "剧情简介",
                        color = RwTvColors.OnSurface,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = item.overview,
                        color = RwTvColors.OnSurfaceVariant,
                        fontSize = 14.sp,
                        lineHeight = 23.sp,
                        modifier = Modifier.fillMaxWidth(0.86f),
                    )
                }
            }

            // 电影文件路径只读信息条（对齐桌面端）
            if (item.isMovie && !item.filePath.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 44.dp)
                        .clip(RoundedCornerShape(RwTvRadii.LG.dp))
                        .background(RwTvColors.SurfaceLow)
                        .border(1.dp, RwTvColors.RimBorder, RoundedCornerShape(RwTvRadii.LG.dp))
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = item.filePath,
                        color = RwTvColors.OnSurfaceVariant,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (item.sizeBytes > 0L) {
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = CatalogViewHelpers.formatFileSize(item.sizeBytes),
                            color = RwTvColors.TextMuted,
                            fontSize = 12.sp,
                            style = tabularTextStyle(FontWeight.Medium),
                        )
                    }
                }
            }

            // 剧集 / 动漫 分季与紧凑数字方格选集区（1:1 复刻桌面端 B 站风格方格）
            if (!item.isMovie && seasons.isNotEmpty() && activeSeason != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 44.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "选集",
                            color = RwTvColors.OnSurface,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        RwMetaBadge(
                            text = "共 ${activeSeason.episodes.size} 集",
                            tone = RwBadgeTone.NEUTRAL,
                        )
                    }

                    // 多季切换胶囊排（选中态 inverseSurface #E1E2ED）
                    if (seasons.size > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(seasonScroll)
                                .focusGroup(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            seasons.forEachIndexed { idx, season ->
                                val selected = idx == safeSeasonIdx
                                Surface(
                                    onClick = { selectedSeasonIdx = idx },
                                    modifier = Modifier
                                        .height(34.dp)
                                        .let { m -> if (idx == 0) m.focusRequester(firstSeasonFocus) else m }
                                        .focusProperties {
                                            up = playBtnFocus
                                            down = if (segments.isNotEmpty()) firstSegmentFocus
                                            else epFocusRequesters.firstOrNull() ?: FocusRequester.Cancel
                                        }
                                        .rwHorizontalBoundary(
                                            isFirst = idx == 0,
                                            isLast = idx == seasons.lastIndex,
                                        ),
                                    shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(RwTvRadii.PILL.dp)),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = if (selected) RwTvColors.InverseSurface else RwTvColors.SurfaceHigh.copy(alpha = 0.6f),
                                        focusedContainerColor = if (selected) Color.White else RwTvColors.SurfaceHighest,
                                        contentColor = if (selected) RwTvColors.InverseOnSurface else RwTvColors.OnSurfaceVariant,
                                        focusedContentColor = if (selected) RwTvColors.CinemaStageBg else Color.White,
                                    ),
                                    border = ClickableSurfaceDefaults.border(
                                        border = Border(
                                            border = BorderStroke(
                                                1.dp,
                                                if (selected) Color.Transparent else RwTvColors.RimBorder,
                                            ),
                                        ),
                                        focusedBorder = Border(border = BorderStroke(2.dp, RwTvColors.Primary)),
                                    ),
                                ) {
                                    Box(
                                        modifier = Modifier.fillMaxHeight().padding(horizontal = 16.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = season.displayName,
                                            fontSize = 13.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 长剧自动分段 Tab（单季 > 30 集）
                    if (segments.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(segmentScroll)
                                .focusGroup(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            segments.forEachIndexed { idx, seg ->
                                val selected = idx == safeSegIdx
                                Surface(
                                    onClick = { selectedSegmentIdx = idx },
                                    modifier = Modifier
                                        .height(30.dp)
                                        .let { m -> if (idx == 0) m.focusRequester(firstSegmentFocus) else m }
                                        .focusProperties {
                                            up = if (seasons.size > 1) firstSeasonFocus else playBtnFocus
                                            down = epFocusRequesters.firstOrNull() ?: FocusRequester.Cancel
                                        }
                                        .rwHorizontalBoundary(
                                            isFirst = idx == 0,
                                            isLast = idx == segments.lastIndex,
                                        ),
                                    shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(RwTvRadii.PILL.dp)),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = if (selected) RwTvColors.Primary.copy(alpha = 0.18f) else RwTvColors.SurfaceLow,
                                        focusedContainerColor = RwTvColors.SurfaceHigh,
                                        contentColor = if (selected) RwTvColors.Primary else RwTvColors.OnSurfaceVariant,
                                        focusedContentColor = Color.White,
                                    ),
                                    border = ClickableSurfaceDefaults.border(
                                        border = Border(
                                            border = BorderStroke(
                                                1.dp,
                                                if (selected) RwTvColors.Primary.copy(alpha = 0.55f) else RwTvColors.RimBorder,
                                            ),
                                        ),
                                        focusedBorder = Border(border = BorderStroke(2.dp, RwTvColors.CardFocusedBorder)),
                                    ),
                                ) {
                                    Box(
                                        modifier = Modifier.fillMaxHeight().padding(horizontal = 12.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = seg.label,
                                            fontSize = 12.sp,
                                            style = tabularTextStyle(if (selected) FontWeight.SemiBold else FontWeight.Medium),
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 紧凑数字方格网格（确定性 (row, col) D-Pad 导航，零死角）
                    val segOffset = if (segments.isNotEmpty()) segments[safeSegIdx].start else 0
                    val rowCount = (visibleEpisodes.size + EPISODE_GRID_COLUMNS - 1) / EPISODE_GRID_COLUMNS
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        for (rowIdx in 0 until rowCount) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                for (colIdx in 0 until EPISODE_GRID_COLUMNS) {
                                    val idx = rowIdx * EPISODE_GRID_COLUMNS + colIdx
                                    if (idx < visibleEpisodes.size) {
                                        val ep = visibleEpisodes[idx]
                                        val displayNum = ep.episodeNumber.takeIf { it > 0 } ?: (segOffset + idx + 1)
                                        val req = epFocusRequesters[idx]
                                        Box(modifier = Modifier.weight(1f)) {
                                            EpisodeGridTile(
                                                displayNumber = displayNum,
                                                qualityBadge = ep.qualityBadges.firstOrNull(),
                                                modifier = Modifier
                                                    .focusRequester(req)
                                                    .onPreviewKeyEvent { ev ->
                                                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                                        val dir = when (ev.key) {
                                                            Key.DirectionLeft -> GridDirection.LEFT
                                                            Key.DirectionRight -> GridDirection.RIGHT
                                                            Key.DirectionUp -> GridDirection.UP
                                                            Key.DirectionDown -> GridDirection.DOWN
                                                            else -> return@onPreviewKeyEvent false
                                                        }
                                                        when (val target = CatalogViewHelpers.resolveGridNavigation(
                                                            currentIndex = idx,
                                                            itemCount = visibleEpisodes.size,
                                                            columns = EPISODE_GRID_COLUMNS,
                                                            direction = dir,
                                                            hasLoadMore = false,
                                                        )) {
                                                            is GridNavTarget.Cell -> {
                                                                runCatching { epFocusRequesters[target.index].requestFocus() }
                                                                true
                                                            }
                                                            GridNavTarget.CategoryBar -> {
                                                                runCatching { upFromEpisodes.requestFocus() }
                                                                true
                                                            }
                                                            GridNavTarget.ExitSidebar,
                                                            GridNavTarget.LoadMore,
                                                            GridNavTarget.Stay,
                                                            -> true
                                                        }
                                                    },
                                                onClick = { onPlayEpisode(item, activeSeason, ep) },
                                            )
                                        }
                                    } else {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun DetailPrimaryButton(
    label: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        shape = ButtonDefaults.shape(shape = RoundedCornerShape(RwTvRadii.PILL.dp)),
        colors = ButtonDefaults.colors(
            containerColor = if (primary) Color.White else Color(0x661A1E2D),
            contentColor = if (primary) RwTvColors.CinemaStageBg else Color.White,
            focusedContainerColor = if (primary) RwTvColors.Primary else RwTvColors.OnSurface,
            focusedContentColor = RwTvColors.CinemaStageBg,
        ),
        border = ButtonDefaults.border(
            border = Border(
                border = BorderStroke(
                    width = 1.dp,
                    color = if (primary) Color.Transparent else Color(0x47FFFFFF),
                ),
            ),
            focusedBorder = Border(border = BorderStroke(2.dp, Color.White)),
        ),
        scale = ButtonDefaults.scale(focusedScale = 1.04f),
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/**
 * 1:1 复刻桌面端 `_EpisodeGridTile` 紧凑数字方格。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun EpisodeGridTile(
    displayNumber: Int,
    qualityBadge: String?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp),
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(RwTvRadii.BASE.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = RwTvColors.SurfaceHigh.copy(alpha = 0.56f),
            focusedContainerColor = RwTvColors.SurfaceHighest,
            contentColor = RwTvColors.OnSurface,
            focusedContentColor = RwTvColors.Primary,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(border = BorderStroke(1.dp, RwTvColors.RimBorder)),
            focusedBorder = Border(border = BorderStroke(2.dp, RwTvColors.Primary)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Text(
                text = displayNumber.toString(),
                fontSize = 14.sp,
                style = tabularTextStyle(FontWeight.Medium),
                maxLines = 1,
                modifier = Modifier.align(Alignment.Center),
            )
            if (!qualityBadge.isNullOrBlank()) {
                Text(
                    text = qualityBadge,
                    color = RwTvColors.TextMuted,
                    fontSize = 8.sp,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 5.dp, bottom = 3.dp),
                )
            }
        }
    }
}
