package io.github.ryanwang2333.rw_player.ui.detail

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.ImageLoader
import io.github.ryanwang2333.rw_player.data.CatalogEpisode
import io.github.ryanwang2333.rw_player.data.CatalogItem
import io.github.ryanwang2333.rw_player.data.CatalogSeason
import io.github.ryanwang2333.rw_player.data.CatalogViewHelpers
import io.github.ryanwang2333.rw_player.data.GridDirection
import io.github.ryanwang2333.rw_player.data.GridNavTarget
import io.github.ryanwang2333.rw_player.data.RwCatalog
import io.github.ryanwang2333.rw_player.data.UserLibraryLogic
import io.github.ryanwang2333.rw_player.data.WatchProgressRecord
import io.github.ryanwang2333.rw_player.ui.components.RwBadgeTone
import io.github.ryanwang2333.rw_player.ui.components.RwMetaBadge
import io.github.ryanwang2333.rw_player.ui.components.RwTvButton
import io.github.ryanwang2333.rw_player.ui.components.RwTvButtonStyle
import io.github.ryanwang2333.rw_player.ui.components.RwTvCardSurface
import io.github.ryanwang2333.rw_player.ui.components.RwTvChip
import io.github.ryanwang2333.rw_player.ui.components.RwTvFocusTokens
import io.github.ryanwang2333.rw_player.ui.focus.ProvideRwTvPivotScroll
import io.github.ryanwang2333.rw_player.ui.focus.RwTvInfoCard
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import io.github.ryanwang2333.rw_player.ui.image.RwBackdropImage
import io.github.ryanwang2333.rw_player.ui.image.RwPosterImage
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.RwTvRadii
import io.github.ryanwang2333.rw_player.ui.theme.tabularTextStyle
import kotlinx.coroutines.launch

private const val EPISODE_GRID_COLUMNS = 8

/**
 * 1:1 对齐 Windows 桌面端 `media_detail_page.dart` 的详情页：
 * - 上半部 `#12141E` 深色影院舞台：右侧 70% 原色剧照 + 左侧羽化 + 2:3 海报 + 高对比操作胶囊；
 * - 智能续播按钮（`继续观看 第 X 集` / `继续观看` + 进度条）+ `本地收藏/已收藏` + `定位目录` + `外部播放`；
 * - 电影长剧情简介/文件条均可聚焦滚动查看（零不可达）；
 * - 剧集/动漫支持自动定位最近观看季与分段、正/倒序切换、`tmdbSeasonCounts`、分集已完成绿点与进度条。
 */
@Composable
fun MediaDetailScreen(
    item: CatalogItem,
    catalog: RwCatalog,
    imageLoader: ImageLoader,
    authToken: String?,
    progressMap: Map<String, WatchProgressRecord>,
    isFavorite: Boolean,
    onPlayMovie: (CatalogItem, Long) -> Unit,
    onPlayEpisode: (CatalogItem, CatalogSeason, CatalogEpisode, Long) -> Unit,
    onOpenExternal: (CatalogItem, CatalogSeason?, CatalogEpisode?) -> Unit,
    onToggleFavorite: (CatalogItem) -> Unit,
    onLocateDir: (String) -> Unit,
) {
    val seasons = item.seasons
    val resumeInfo = remember(item.id, progressMap) {
        UserLibraryLogic.resolveResumeForItem(item, progressMap)
    }

    var selectedSeasonIdx by remember(item.id) {
        mutableIntStateOf(resumeInfo?.seasonIndex?.coerceIn(0, (seasons.size - 1).coerceAtLeast(0)) ?: 0)
    }
    var reverseOrder by remember(item.id) { mutableStateOf(false) }

    val safeSeasonIdx = selectedSeasonIdx.coerceIn(0, (seasons.size - 1).coerceAtLeast(0))
    val activeSeason = seasons.getOrNull(safeSeasonIdx)
    val baseEpisodes = activeSeason?.episodes.orEmpty()
    val orderedEpisodes = remember(activeSeason?.seasonNumber, baseEpisodes, reverseOrder) {
        if (reverseOrder) baseEpisodes.reversed() else baseEpisodes
    }
    val segments = remember(activeSeason?.seasonNumber, orderedEpisodes.size, reverseOrder) {
        if (orderedEpisodes.size > CatalogViewHelpers.EPISODE_SEGMENT_SIZE) {
            CatalogViewHelpers.buildEpisodeSegments(orderedEpisodes)
        } else {
            emptyList()
        }
    }

    var selectedSegmentIdx by remember(item.id, safeSeasonIdx, reverseOrder) {
        val targetSeg = if (
            !reverseOrder &&
            resumeInfo != null &&
            resumeInfo.seasonIndex == safeSeasonIdx &&
            segments.isNotEmpty()
        ) {
            (resumeInfo.episodeIndex / CatalogViewHelpers.EPISODE_SEGMENT_SIZE).coerceIn(0, segments.lastIndex)
        } else {
            0
        }
        mutableIntStateOf(targetSeg)
    }
    val safeSegIdx = selectedSegmentIdx.coerceIn(0, (segments.size - 1).coerceAtLeast(0))
    val visibleEpisodes = remember(activeSeason?.seasonNumber, orderedEpisodes, segments, safeSegIdx) {
        if (segments.isNotEmpty()) {
            val seg = segments[safeSegIdx]
            orderedEpisodes.subList(seg.start, seg.end)
        } else {
            orderedEpisodes
        }
    }

    val playBtnFocus = remember { FocusRequester() }
    val overviewFocus = remember { FocusRequester() }
    val fileInfoFocus = remember { FocusRequester() }
    val sortToggleFocus = remember { FocusRequester() }
    val seasonFocusList = remember(item.id, seasons.size) { List(seasons.size) { FocusRequester() } }
    val segmentFocusList = remember(activeSeason?.seasonNumber, segments.size) {
        List(segments.size) { FocusRequester() }
    }
    val epFocusRequesters = remember(activeSeason?.seasonNumber, safeSegIdx, visibleEpisodes.size) {
        List(visibleEpisodes.size) { FocusRequester() }
    }

    val verticalScroll = rememberScrollState()
    val seasonScroll = rememberScrollState()
    val segmentScroll = rememberScrollState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(item.id) {
        withFrameNanos { }
        withFrameNanos { }
        runCatching { playBtnFocus.requestFocus() }
        withFrameNanos { }
        withFrameNanos { }
        if (verticalScroll.value > 0) {
            verticalScroll.scrollTo(0)
        }
    }

    val backdropUrl = catalog.resolveImageUrl(item.backdrop ?: item.poster)
    val posterUrl = catalog.resolveImageUrl(item.poster)
    val canPlayNow = if (item.isMovie) !item.filePath.isNullOrBlank() else (activeSeason != null && baseEpisodes.isNotEmpty())

    val activeSeasonFocus = seasonFocusList.getOrNull(safeSeasonIdx)
    val activeSegmentFocus = segmentFocusList.getOrNull(safeSegIdx)

    val downFromHero = when {
        item.overview.isNotBlank() -> overviewFocus
        item.isMovie && !item.filePath.isNullOrBlank() -> fileInfoFocus
        !item.isMovie && seasons.size > 1 -> activeSeasonFocus ?: sortToggleFocus
        !item.isMovie && segments.isNotEmpty() -> activeSegmentFocus ?: sortToggleFocus
        !item.isMovie && epFocusRequesters.isNotEmpty() -> epFocusRequesters.first()
        else -> null
    }
    val downFromOverview = when {
        item.isMovie && !item.filePath.isNullOrBlank() -> fileInfoFocus
        !item.isMovie && seasons.size > 1 -> activeSeasonFocus ?: sortToggleFocus
        !item.isMovie && segments.isNotEmpty() -> activeSegmentFocus ?: sortToggleFocus
        !item.isMovie && epFocusRequesters.isNotEmpty() -> epFocusRequesters.first()
        else -> null
    }
    val upFromEpisodes = when {
        segments.isNotEmpty() -> activeSegmentFocus ?: sortToggleFocus
        seasons.size > 1 -> activeSeasonFocus ?: sortToggleFocus
        item.overview.isNotBlank() -> overviewFocus
        else -> playBtnFocus
    }

    val playButtonLabel = when {
        !canPlayNow -> "暂无可播文件"
        resumeInfo != null && resumeInfo.isResumable && !item.isMovie && resumeInfo.episode != null -> {
            val epNum = resumeInfo.episode.episodeNumber
            if (epNum > 0) "继续观看 第 $epNum 集" else "继续观看"
        }
        resumeInfo != null && resumeInfo.isResumable -> "继续观看"
        else -> "立即播放"
    }

    ProvideRwTvPivotScroll {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(RwTvColors.Background)
                .verticalScroll(verticalScroll)
                .padding(bottom = 44.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            // 上半部：#12141E 影院头图舞台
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

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = 44.dp, vertical = 24.dp),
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
                        verticalArrangement = Arrangement.spacedBy(9.dp),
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
                            item.qualityBadges.take(4).forEach { q ->
                                RwMetaBadge(q, RwBadgeTone.QUALITY)
                            }
                        }

                        Text(
                            text = item.title,
                            color = Color.White,
                            fontSize = 31.sp,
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

                        val normGenres = remember(item.genres) { CatalogViewHelpers.normalizeGenres(item.genres) }
                        val metaParts = buildList {
                            if (item.region.isNotBlank()) add(item.region)
                            if (normGenres.isNotEmpty()) add(normGenres.take(4).joinToString(" / "))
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

                        if (resumeInfo != null && resumeInfo.isResumable) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Canvas(
                                    modifier = Modifier
                                        .width(200.dp)
                                        .height(4.dp),
                                ) {
                                    val y = size.height / 2f
                                    val h = 3.dp.toPx()
                                    drawLine(
                                        color = Color.White.copy(alpha = 0.22f),
                                        start = Offset(0f, y),
                                        end = Offset(size.width, y),
                                        strokeWidth = h,
                                        cap = StrokeCap.Round,
                                    )
                                    drawLine(
                                        color = RwTvColors.Primary,
                                        start = Offset(0f, y),
                                        end = Offset(size.width * resumeInfo.progressRatio, y),
                                        strokeWidth = h,
                                        cap = StrokeCap.Round,
                                    )
                                }
                                Text(
                                    text = "剩余 ${resumeInfo.remainingMinutes} 分钟",
                                    color = RwTvColors.Primary,
                                    fontSize = 12.sp,
                                    style = tabularTextStyle(FontWeight.Medium),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(2.dp))

                        val hasDir = !item.dirPath.isNullOrBlank()
                        Row(
                            modifier = Modifier.focusGroup(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RwTvButton(
                                label = playButtonLabel,
                                style = RwTvButtonStyle.PRIMARY,
                                enabled = canPlayNow,
                                modifier = Modifier
                                    .focusRequester(playBtnFocus)
                                    .onFocusChanged {
                                        if (it.isFocused) {
                                            scope.launch {
                                                withFrameNanos { }
                                                if (verticalScroll.value > 0) verticalScroll.animateScrollTo(0)
                                            }
                                        }
                                    }
                                    .focusProperties {
                                        up = FocusRequester.Cancel
                                        down = downFromHero ?: FocusRequester.Cancel
                                    }
                                    .rwHorizontalBoundary(isFirst = true, isLast = false),
                                onClick = {
                                    if (!item.isMovie) {
                                        val targetSeason = resumeInfo?.season ?: activeSeason
                                        val targetEp = resumeInfo?.episode ?: baseEpisodes.firstOrNull()
                                        if (targetSeason != null && targetEp != null) {
                                            val startPos = if (resumeInfo != null && resumeInfo.isResumable) resumeInfo.positionMs else 0L
                                            onPlayEpisode(item, targetSeason, targetEp, startPos)
                                        }
                                    } else if (!item.filePath.isNullOrBlank()) {
                                        val startPos = if (resumeInfo != null && resumeInfo.isResumable) resumeInfo.positionMs else 0L
                                        onPlayMovie(item, startPos)
                                    }
                                },
                            )
                            RwTvButton(
                                label = if (isFavorite) "♥ 已收藏" else "♡ 本地收藏",
                                style = if (isFavorite) RwTvButtonStyle.PRIMARY else RwTvButtonStyle.SECONDARY,
                                modifier = Modifier
                                    .onFocusChanged {
                                        if (it.isFocused) {
                                            scope.launch {
                                                withFrameNanos { }
                                                if (verticalScroll.value > 0) verticalScroll.animateScrollTo(0)
                                            }
                                        }
                                    }
                                    .focusProperties {
                                        up = FocusRequester.Cancel
                                        down = downFromHero ?: FocusRequester.Cancel
                                    },
                                onClick = { onToggleFavorite(item) },
                            )
                            if (hasDir) {
                                RwTvButton(
                                    label = "定位目录",
                                    style = RwTvButtonStyle.SECONDARY,
                                    modifier = Modifier
                                        .onFocusChanged {
                                            if (it.isFocused) {
                                                scope.launch {
                                                    withFrameNanos { }
                                                    if (verticalScroll.value > 0) verticalScroll.animateScrollTo(0)
                                                }
                                            }
                                        }
                                        .focusProperties {
                                            up = FocusRequester.Cancel
                                            down = downFromHero ?: FocusRequester.Cancel
                                        },
                                    onClick = { item.dirPath.let(onLocateDir) },
                                )
                            }
                            RwTvButton(
                                label = "外部播放",
                                style = RwTvButtonStyle.SECONDARY,
                                enabled = canPlayNow,
                                modifier = Modifier
                                    .onFocusChanged {
                                        if (it.isFocused) {
                                            scope.launch {
                                                withFrameNanos { }
                                                if (verticalScroll.value > 0) verticalScroll.animateScrollTo(0)
                                            }
                                        }
                                    }
                                    .focusProperties {
                                        up = FocusRequester.Cancel
                                        down = downFromHero ?: FocusRequester.Cancel
                                    }
                                    .rwHorizontalBoundary(isFirst = false, isLast = true),
                                onClick = {
                                    if (!item.isMovie && activeSeason != null && baseEpisodes.isNotEmpty()) {
                                        onOpenExternal(item, resumeInfo?.season ?: activeSeason, resumeInfo?.episode ?: baseEpisodes.first())
                                    } else if (item.isMovie && !item.filePath.isNullOrBlank()) {
                                        onOpenExternal(item, null, null)
                                    }
                                },
                            )
                        }
                    }
                }
            }

            // 剧情简介（可聚焦卡片，确保电影长简介可用遥控器向下滚动查看）
            if (item.overview.isNotBlank()) {
                Box(modifier = Modifier.padding(horizontal = 44.dp)) {
                    RwTvInfoCard(
                        title = "剧情简介",
                        accentColor = RwTvColors.OnSurface,
                        borderColor = RwTvColors.RimBorder,
                        modifier = Modifier
                            .focusRequester(overviewFocus)
                            .focusProperties {
                                up = playBtnFocus
                                down = downFromOverview ?: FocusRequester.Cancel
                            },
                    ) {
                        Text(
                            text = item.overview,
                            color = RwTvColors.OnSurfaceVariant,
                            fontSize = 14.sp,
                            lineHeight = 23.sp,
                        )
                    }
                }
            }

            // 电影文件路径只读信息条（可聚焦）
            if (item.isMovie && !item.filePath.isNullOrBlank()) {
                Box(modifier = Modifier.padding(horizontal = 44.dp)) {
                    RwTvInfoCard(
                        title = "片源路径",
                        accentColor = RwTvColors.OnSurfaceVariant,
                        borderColor = RwTvColors.RimBorder,
                        modifier = Modifier
                            .focusRequester(fileInfoFocus)
                            .focusProperties {
                                up = if (item.overview.isNotBlank()) overviewFocus else playBtnFocus
                                down = FocusRequester.Cancel
                            },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = item.filePath,
                                color = RwTvColors.OnSurfaceVariant,
                                fontSize = 12.sp,
                                maxLines = 2,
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
                }
            }

            // 剧集 / 动漫 分季与紧凑数字方格选集区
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
                        val tmdbCount = item.tmdbSeasonCounts[activeSeason.seasonNumber]
                        val countBadge = if (tmdbCount != null && tmdbCount > activeSeason.episodes.size) {
                            "更至 ${activeSeason.episodes.size} / $tmdbCount 集"
                        } else {
                            "共 ${activeSeason.episodes.size} 集"
                        }
                        RwMetaBadge(text = countBadge, tone = RwBadgeTone.NEUTRAL)
                        Spacer(modifier = Modifier.weight(1f))
                        RwTvChip(
                            label = if (reverseOrder) "倒序 N→1" else "正序 1→N",
                            selected = reverseOrder,
                            modifier = Modifier
                                .focusRequester(sortToggleFocus)
                                .focusProperties {
                                    up = if (item.overview.isNotBlank()) overviewFocus else playBtnFocus
                                    down = activeSegmentFocus ?: epFocusRequesters.firstOrNull() ?: FocusRequester.Cancel
                                },
                            onClick = { reverseOrder = !reverseOrder },
                        )
                    }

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
                                RwTvChip(
                                    label = season.displayName,
                                    selected = selected,
                                    modifier = Modifier
                                        .focusRequester(seasonFocusList[idx])
                                        .focusProperties {
                                            up = if (item.overview.isNotBlank()) overviewFocus else playBtnFocus
                                            down = activeSegmentFocus ?: epFocusRequesters.firstOrNull() ?: FocusRequester.Cancel
                                        }
                                        .rwHorizontalBoundary(
                                            isFirst = idx == 0,
                                            isLast = idx == seasons.lastIndex,
                                        ),
                                    onClick = { selectedSeasonIdx = idx },
                                )
                            }
                        }
                    }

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
                                RwTvChip(
                                    label = seg.label,
                                    selected = selected,
                                    modifier = Modifier
                                        .focusRequester(segmentFocusList[idx])
                                        .focusProperties {
                                            up = if (seasons.size > 1) {
                                                activeSeasonFocus ?: sortToggleFocus
                                            } else if (item.overview.isNotBlank()) {
                                                overviewFocus
                                            } else {
                                                playBtnFocus
                                            }
                                            down = epFocusRequesters.firstOrNull() ?: FocusRequester.Cancel
                                        }
                                        .rwHorizontalBoundary(
                                            isFirst = idx == 0,
                                            isLast = idx == segments.lastIndex,
                                        ),
                                    onClick = { selectedSegmentIdx = idx },
                                )
                            }
                        }
                    }

                    val epGridAlpha = remember { Animatable(1f) }
                    LaunchedEffect(activeSeason.seasonNumber, safeSegIdx, reverseOrder) {
                        epGridAlpha.snapTo(0.84f)
                        epGridAlpha.animateTo(1f, tween(durationMillis = 160))
                    }
                    val segOffset = if (segments.isNotEmpty()) segments[safeSegIdx].start else 0
                    val rowCount = (visibleEpisodes.size + EPISODE_GRID_COLUMNS - 1) / EPISODE_GRID_COLUMNS
                    Column(
                        modifier = Modifier.fillMaxWidth().alpha(epGridAlpha.value),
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
                                        val epRec = progressMap[ep.normalizedPath]
                                        val epCompleted = epRec?.isCompleted == true
                                        val epRatio = epRec?.takeIf { it.isResumable }?.ratio
                                        Box(modifier = Modifier.weight(1f)) {
                                            EpisodeGridTile(
                                                displayNumber = displayNum,
                                                qualityBadge = ep.qualityBadges.firstOrNull(),
                                                isCompleted = epCompleted,
                                                progressRatio = epRatio,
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
                                                onClick = {
                                                    val startPos = if (epRec != null && epRec.isResumable) epRec.positionMs else 0L
                                                    onPlayEpisode(item, activeSeason, ep, startPos)
                                                },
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

/**
 * 1:1 复刻桌面端 `_EpisodeGridTile` 紧凑数字方格（复用全站唯一 `RwTvCardSurface`，支持进度条与已完成绿点）。
 */
@Composable
private fun EpisodeGridTile(
    displayNumber: Int,
    qualityBadge: String?,
    isCompleted: Boolean,
    progressRatio: Float?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val containerColor = when {
        progressRatio != null && progressRatio > 0f -> RwTvColors.Primary.copy(alpha = 0.16f)
        else -> RwTvFocusTokens.REST_BG
    }
    RwTvCardSurface(
        onClick = onClick,
        shape = RoundedCornerShape(RwTvRadii.BASE.dp),
        containerColor = containerColor,
        invertOnFocus = true,
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Text(
                text = displayNumber.toString(),
                fontSize = 14.sp,
                style = tabularTextStyle(if (progressRatio != null) FontWeight.SemiBold else FontWeight.Medium),
                maxLines = 1,
                modifier = Modifier.align(Alignment.Center),
            )
            if (isCompleted) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 5.dp, end = 5.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(RwTvColors.StatusOnline),
                )
            }
            if (!qualityBadge.isNullOrBlank()) {
                Text(
                    text = qualityBadge,
                    fontSize = 8.sp,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 5.dp, bottom = 3.dp),
                )
            }
            if (progressRatio != null && progressRatio > 0f && !isCompleted) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.Black.copy(alpha = 0.35f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progressRatio.coerceIn(0.05f, 1f))
                            .fillMaxHeight()
                            .background(RwTvColors.Primary),
                    )
                }
            }
        }
    }
}
