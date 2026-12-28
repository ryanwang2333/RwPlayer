package io.github.ryanwang2333.rw_player.ui.home

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.ImageLoader
import io.github.ryanwang2333.rw_player.data.CatalogItem
import io.github.ryanwang2333.rw_player.data.CatalogResumeInfo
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
import io.github.ryanwang2333.rw_player.ui.focus.ProvideRwTvPivotScroll
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import io.github.ryanwang2333.rw_player.ui.image.RwBackdropImage
import io.github.ryanwang2333.rw_player.ui.image.RwPosterImage
import io.github.ryanwang2333.rw_player.ui.image.RwShimmerBox
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.RwTvRadii
import io.github.ryanwang2333.rw_player.ui.theme.tabularTextStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 1:1 对齐 Windows 桌面端 `library_wall_page.dart` 的影视海报墙：
 * - 顶部圆角 `20.dp` 右 70% 原色剧照 + 左羽化融合 Hero 聚光灯（优先展示最近观看续播）；
 * - 标题 + 数量胶囊 + 真实类型（Genre）与地区（Region）筛选胶囊排；
 * - 单层纵向 5 列等宽 2:3 竖版海报网格 + 60 部内存安全阀 + 确定性 `(row, col)` D-Pad 焦点拓扑；
 * - 同步期展示 5 列 Shimmer 骨架屏，筛选切换与 Hero 切图均带流畅动效。
 */
@Composable
fun HomeMoviesScreen(
    mediaType: String,
    catalog: RwCatalog,
    imageLoader: ImageLoader,
    authToken: String?,
    progressMap: Map<String, WatchProgressRecord>,
    isSyncing: Boolean,
    focusSignal: Int,
    detailCloseSignal: Int,
    restoreFocusSignal: Int = 0,
    onExitLeft: (FocusRequester?) -> Unit,
    onQuickPlay: (CatalogItem) -> Unit,
    onOpenDetail: (CatalogItem) -> Unit,
    onGoSettings: () -> Unit,
    onRefresh: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sectionTitle = when (mediaType) {
        "series" -> "剧集库"
        "anime" -> "动漫库"
        else -> "影视库"
    }
    val emptyTitle = when (mediaType) {
        "series" -> "剧集海报墙暂无索引内容"
        "anime" -> "动漫海报墙暂无索引内容"
        else -> "电影海报墙暂无索引内容"
    }

    val categoryItems = remember(catalog, mediaType) {
        CatalogViewHelpers.itemsForMediaType(catalog, mediaType)
    }
    val genres = remember(categoryItems) {
        CatalogViewHelpers.collectGenres(categoryItems, maxCount = 7)
    }
    val regions = remember(categoryItems) {
        CatalogViewHelpers.collectRegions(categoryItems)
    }

    var selectedGenre by remember(mediaType) { mutableStateOf("全部") }
    var selectedRegion by remember(mediaType) { mutableStateOf("全部地区") }
    var loadedLimit by remember(mediaType) { mutableIntStateOf(CatalogViewHelpers.POSTER_GRID_PAGE_SIZE) }
    var pendingFocusIndex by remember { mutableIntStateOf(-1) }

    LaunchedEffect(genres, regions) {
        if (selectedGenre != "全部" && selectedGenre !in genres) selectedGenre = "全部"
        if (selectedRegion != "全部地区" && selectedRegion !in regions) selectedRegion = "全部地区"
    }

    val filteredItems = remember(categoryItems, selectedGenre, selectedRegion) {
        CatalogViewHelpers.filterItemsByGenreAndRegion(
            items = categoryItems,
            genre = if (selectedGenre == "全部") null else selectedGenre,
            region = if (selectedRegion == "全部地区") null else selectedRegion,
        )
    }
    val pagedSlice = remember(filteredItems, loadedLimit) {
        CatalogViewHelpers.slicePagedItems(
            items = filteredItems,
            loadedLimit = loadedLimit,
            minBatchSize = CatalogViewHelpers.POSTER_GRID_PAGE_SIZE,
        )
    }

    val defaultHero = remember(categoryItems, progressMap) {
        UserLibraryLogic.pickHeroItem(categoryItems, progressMap)
    }
    var candidateHero by remember(mediaType, defaultHero?.id) { mutableStateOf(defaultHero) }
    var activeHero by remember(mediaType, defaultHero?.id) { mutableStateOf(defaultHero) }

    var lastPrefetchSignature by remember(mediaType) { mutableStateOf<String?>(null) }
    val homeContext = LocalContext.current

    // 1:1 对齐 Windows 端：首屏稳定 900ms 后低并发后台静默预取当前分类全部影片的 backdrop
    LaunchedEffect(mediaType, categoryItems, authToken, catalog.catalogUrl) {
        if (categoryItems.isEmpty()) {
            lastPrefetchSignature = null
            return@LaunchedEffect
        }
        val sig = "$mediaType:${categoryItems.size}:${categoryItems.first().id}:${categoryItems.last().id}:${authToken.orEmpty()}"
        if (sig == lastPrefetchSignature) return@LaunchedEffect
        lastPrefetchSignature = sig
        delay(900L)
        val urls = categoryItems.mapNotNull { item ->
            catalog.resolveImageUrl(item.backdrop ?: item.poster)?.takeIf { it.isNotBlank() }
        }
        if (urls.isNotEmpty()) {
            io.github.ryanwang2333.rw_player.ui.image.RwImageLoader.prefetchBackdrops(
                context = homeContext,
                urls = urls,
                imageLoader = imageLoader,
                bearerToken = authToken,
                authOriginUrl = catalog.catalogUrl,
                prioritize = false,
            )
        }
    }

    LaunchedEffect(candidateHero?.id) {
        if (candidateHero?.id != activeHero?.id) {
            delay(260L)
            activeHero = candidateHero
        }
    }

    val genreOptions = remember(genres) { if (genres.isEmpty()) emptyList() else listOf("全部") + genres }
    val regionOptions = remember(regions) { if (regions.isEmpty()) emptyList() else listOf("全部地区") + regions }

    val verticalScrollState = rememberScrollState()
    val pillScrollState = rememberScrollState()
    val heroPlayFocus = remember { FocusRequester() }
    val heroDetailFocus = remember { FocusRequester() }
    val emptyBtnFocus = remember { FocusRequester() }
    val loadMoreFocus = remember { FocusRequester() }
    val genreFocusMap = remember(mediaType, genreOptions) { genreOptions.associateWith { FocusRequester() } }
    val regionFocusMap = remember(mediaType, regionOptions) { regionOptions.associateWith { FocusRequester() } }
    val cellFocusRequesters = remember(mediaType, selectedGenre, selectedRegion, pagedSlice.items.size) {
        List(pagedSlice.items.size) { FocusRequester() }
    }

    var hasInitialFocused by remember(mediaType) { mutableStateOf(false) }
    var transientDetailReturnItemId by remember { mutableStateOf<String?>(null) }
    var detailReturnFromHero by remember { mutableStateOf(false) }
    var lastFocusedGridItemId by remember(mediaType) { mutableStateOf<String?>(null) }
    var lastFocusedFromHero by remember(mediaType) { mutableStateOf(true) }

    LaunchedEffect(restoreFocusSignal) {
        if (restoreFocusSignal <= 0) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        val ok = if (lastFocusedFromHero) {
            runCatching { heroPlayFocus.requestFocus() }.isSuccess
        } else {
            val targetIndex = lastFocusedGridItemId?.let { id -> pagedSlice.items.indexOfFirst { it.id == id } } ?: -1
            if (targetIndex in cellFocusRequesters.indices) {
                runCatching { cellFocusRequesters[targetIndex].requestFocus() }.isSuccess
            } else {
                false
            }
        }
        if (!ok) {
            runCatching { heroPlayFocus.requestFocus() }
        }
    }

    // 根治「加载更多」陈旧闭包丢焦：扩容重建 cellFocusRequesters 后再落焦目标新条目
    LaunchedEffect(pagedSlice.items.size, pendingFocusIndex) {
        if (pendingFocusIndex in cellFocusRequesters.indices) {
            val target = pendingFocusIndex
            pendingFocusIndex = -1
            withFrameNanos { }
            withFrameNanos { }
            runCatching { cellFocusRequesters[target].requestFocus() }
        }
    }

    LaunchedEffect(mediaType) {
        verticalScrollState.scrollTo(0)
    }

    LaunchedEffect(categoryItems.isNotEmpty(), mediaType) {
        if (categoryItems.isNotEmpty() && !hasInitialFocused) {
            hasInitialFocused = true
            withFrameNanos { }
            withFrameNanos { }
            runCatching { heroPlayFocus.requestFocus() }
        }
    }

    LaunchedEffect(focusSignal) {
        if (focusSignal <= 0) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        if (categoryItems.isEmpty()) {
            runCatching { emptyBtnFocus.requestFocus() }
        } else {
            runCatching { heroPlayFocus.requestFocus() }
        }
    }

    LaunchedEffect(detailCloseSignal) {
        if (detailCloseSignal <= 0) return@LaunchedEffect
        val targetId = transientDetailReturnItemId
        val fromHero = detailReturnFromHero
        transientDetailReturnItemId = null
        detailReturnFromHero = false
        withFrameNanos { }
        withFrameNanos { }
        val ok = if (fromHero) {
            runCatching { heroDetailFocus.requestFocus() }.isSuccess
        } else {
            val targetIndex = targetId?.let { id -> pagedSlice.items.indexOfFirst { it.id == id } } ?: -1
            if (targetIndex in cellFocusRequesters.indices) {
                runCatching { cellFocusRequesters[targetIndex].requestFocus() }.isSuccess
            } else {
                false
            }
        }
        if (!ok) {
            runCatching { heroPlayFocus.requestFocus() }
        }
    }

    fun selectGenre(g: String) {
        if (selectedGenre == g) return
        selectedGenre = g
        loadedLimit = CatalogViewHelpers.nextLimitAfterCategoryChange()
        scope.launch {
            withFrameNanos { }
            withFrameNanos { }
            runCatching { genreFocusMap[g]?.requestFocus() }
        }
    }

    fun selectRegion(r: String) {
        if (selectedRegion == r) return
        selectedRegion = r
        loadedLimit = CatalogViewHelpers.nextLimitAfterCategoryChange()
        scope.launch {
            withFrameNanos { }
            withFrameNanos { }
            runCatching { regionFocusMap[r]?.requestFocus() }
        }
    }

    if (categoryItems.isEmpty() && isSyncing) {
        LibrarySkeletonLoading(sectionTitle = sectionTitle)
        return
    }

    if (categoryItems.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(RwTvColors.Background)
                .padding(horizontal = 40.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Column(
                modifier = Modifier
                    .width(480.dp)
                    .clip(RoundedCornerShape(RwTvRadii.LG.dp))
                    .background(RwTvColors.SurfaceLow)
                    .border(1.dp, RwTvColors.RimBorder, RoundedCornerShape(RwTvRadii.LG.dp))
                    .padding(horizontal = 28.dp, vertical = 26.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RwMetaBadge(text = "rw_catalog.json v1", tone = RwBadgeTone.ACCENT)
                Text(
                    text = emptyTitle,
                    color = RwTvColors.OnSurface,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "请在「设置」中配置 OpenList 服务器地址或片库索引地址，连接后自动生成海报墙。",
                    color = RwTvColors.OnSurfaceVariant,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RwTvButton(
                        label = "前往设置",
                        style = RwTvButtonStyle.PRIMARY,
                        modifier = Modifier
                            .focusRequester(emptyBtnFocus)
                            .rwHorizontalBoundary(
                                isFirst = true,
                                isLast = false,
                                onExitLeft = { onExitLeft(emptyBtnFocus) },
                            ),
                        onClick = onGoSettings,
                    )
                    RwTvButton(
                        label = "重新同步",
                        style = RwTvButtonStyle.SECONDARY,
                        modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                        onClick = onRefresh,
                    )
                }
            }
        }
        return
    }

    val hasPillsRow = genreOptions.isNotEmpty() || regionOptions.isNotEmpty()
    val firstCellFocus = cellFocusRequesters.firstOrNull()
    val activeFilterFocus = genreFocusMap[selectedGenre]
        ?: genreFocusMap[genreOptions.firstOrNull()]
        ?: regionFocusMap[selectedRegion]
        ?: regionFocusMap[regionOptions.firstOrNull()]
        ?: heroPlayFocus
    val downFromHero = if (hasPillsRow) activeFilterFocus else (firstCellFocus ?: heroPlayFocus)
    val upFromGrid = if (hasPillsRow) activeFilterFocus else heroPlayFocus

    val columns = CatalogViewHelpers.POSTER_GRID_COLUMNS
    val visibleItems = pagedSlice.items
    val rowCount = (visibleItems.size + columns - 1) / columns

    ProvideRwTvPivotScroll {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(RwTvColors.Background)
                .verticalScroll(verticalScrollState)
                .padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. 顶部圆角 20.dp 桌面端同款右图左文融合 Hero 聚光灯（支持续播进度条与提示）
            activeHero?.let { hero ->
                val heroResume = remember(hero.id, progressMap) {
                    UserLibraryLogic.resolveResumeForItem(hero, progressMap)
                }
                DesktopStyleHeroBanner(
                    item = hero,
                    resumeInfo = heroResume,
                    backdropUrl = catalog.resolveImageUrl(hero.backdrop ?: hero.poster),
                    imageLoader = imageLoader,
                    authToken = authToken,
                    authOriginUrl = catalog.catalogUrl,
                    playFocus = heroPlayFocus,
                    detailFocus = heroDetailFocus,
                    downTarget = downFromHero,
                    onHeroFocused = {
                        scope.launch {
                            withFrameNanos { }
                            if (verticalScrollState.value > 0) {
                                verticalScrollState.animateScrollTo(0)
                            }
                        }
                    },
                    onExitLeft = { onExitLeft(heroPlayFocus) },
                    onPlay = { onQuickPlay(hero) },
                    onDetail = {
                        detailReturnFromHero = true
                        transientDetailReturnItemId = hero.id
                        onOpenDetail(hero)
                    },
                )
            }

            // 2. 分类标题 + 数量胶囊 + 类型/地区筛选胶囊排
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = sectionTitle,
                        color = RwTvColors.OnSurface,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    RwMetaBadge(
                        text = filteredItems.size.toString(),
                        tone = RwBadgeTone.NEUTRAL,
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    if (isSyncing) {
                        Text(
                            text = "同步中...",
                            color = RwTvColors.TextMuted,
                            fontSize = 12.sp,
                        )
                    }
                }

                if (hasPillsRow) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusGroup(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (genreOptions.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(pillScrollState),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                genreOptions.forEachIndexed { idx, g ->
                                    val req = genreFocusMap[g] ?: FocusRequester.Default
                                    val isFirst = idx == 0
                                    val isLastGenre = idx == genreOptions.lastIndex
                                    val prevReq = if (idx > 0) genreFocusMap[genreOptions[idx - 1]] else null
                                    val nextReq = when {
                                        !isLastGenre -> genreFocusMap[genreOptions[idx + 1]]
                                        regionOptions.isNotEmpty() -> regionFocusMap[regionOptions.first()]
                                        else -> null
                                    }
                                    RwTvChip(
                                        label = g,
                                        selected = selectedGenre == g,
                                        modifier = Modifier
                                            .focusRequester(req)
                                            .focusProperties {
                                                up = heroPlayFocus
                                                down = firstCellFocus ?: FocusRequester.Cancel
                                                left = prevReq ?: FocusRequester.Default
                                                right = nextReq ?: FocusRequester.Cancel
                                            }
                                            .onPreviewKeyEvent { ev ->
                                                if (ev.type == KeyEventType.KeyDown) {
                                                    when {
                                                        isFirst && ev.key == Key.DirectionLeft -> {
                                                            onExitLeft(req)
                                                            true
                                                        }
                                                        isLastGenre && regionOptions.isEmpty() && ev.key == Key.DirectionRight -> true
                                                        ev.key == Key.DirectionUp -> {
                                                            runCatching { heroPlayFocus.requestFocus() }
                                                            true
                                                        }
                                                        ev.key == Key.DirectionDown -> {
                                                            firstCellFocus?.let { runCatching { it.requestFocus() } }
                                                            true
                                                        }
                                                        else -> false
                                                    }
                                                } else {
                                                    false
                                                }
                                            },
                                        onClick = { selectGenre(g) },
                                    )
                                }
                            }
                        } else {
                            Spacer(modifier = Modifier.weight(1f))
                        }

                        if (regionOptions.isNotEmpty()) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                regionOptions.forEachIndexed { idx, r ->
                                    val req = regionFocusMap[r] ?: FocusRequester.Default
                                    val isFirstRegion = idx == 0
                                    val isLastRegion = idx == regionOptions.lastIndex
                                    val prevReq = when {
                                        !isFirstRegion -> regionFocusMap[regionOptions[idx - 1]]
                                        genreOptions.isNotEmpty() -> genreFocusMap[genreOptions.last()]
                                        else -> null
                                    }
                                    val nextReq = if (!isLastRegion) regionFocusMap[regionOptions[idx + 1]] else null
                                    RwTvChip(
                                        label = r,
                                        selected = selectedRegion == r,
                                        modifier = Modifier
                                            .focusRequester(req)
                                            .focusProperties {
                                                up = heroPlayFocus
                                                down = firstCellFocus ?: FocusRequester.Cancel
                                                left = prevReq ?: FocusRequester.Default
                                                right = nextReq ?: FocusRequester.Cancel
                                            }
                                            .onPreviewKeyEvent { ev ->
                                                if (ev.type == KeyEventType.KeyDown) {
                                                    when {
                                                        isFirstRegion && genreOptions.isEmpty() && ev.key == Key.DirectionLeft -> {
                                                            onExitLeft(req)
                                                            true
                                                        }
                                                        isLastRegion && ev.key == Key.DirectionRight -> true
                                                        ev.key == Key.DirectionUp -> {
                                                            runCatching { heroPlayFocus.requestFocus() }
                                                            true
                                                        }
                                                        ev.key == Key.DirectionDown -> {
                                                            firstCellFocus?.let { runCatching { it.requestFocus() } }
                                                            true
                                                        }
                                                        else -> false
                                                    }
                                                } else {
                                                    false
                                                }
                                            },
                                        onClick = { selectRegion(r) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. 单层纵向 5 列 2:3 竖版海报网格（筛选切换带 180ms 淡入过渡，保持 FocusRequester 稳定）
            val gridFadeAlpha = remember { Animatable(1f) }
            LaunchedEffect(selectedGenre, selectedRegion, visibleItems.size) {
                gridFadeAlpha.snapTo(0.84f)
                gridFadeAlpha.animateTo(1f, tween(durationMillis = 180))
            }
            Box(modifier = Modifier.fillMaxWidth().alpha(gridFadeAlpha.value)) {
                if (visibleItems.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .clip(RoundedCornerShape(RwTvRadii.LG.dp))
                            .background(RwTvColors.SurfaceLow)
                            .border(1.dp, RwTvColors.RimBorder, RoundedCornerShape(RwTvRadii.LG.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "当前筛选条件下没有匹配的影片",
                            color = RwTvColors.OnSurfaceVariant,
                            fontSize = 14.sp,
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        for (rowIdx in 0 until rowCount) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                for (colIdx in 0 until columns) {
                                    val itemIdx = rowIdx * columns + colIdx
                                    if (itemIdx < visibleItems.size) {
                                        val item = visibleItems[itemIdx]
                                        val cellReq = cellFocusRequesters[itemIdx]
                                        val posterUrl = catalog.resolveImageUrl(item.poster)
                                        val resume = remember(item.id, progressMap) {
                                            UserLibraryLogic.resolveResumeForItem(item, progressMap)
                                        }
                                        val bottomLeftOverride = when {
                                            !item.isMovie && resume?.episode != null && resume.episode.episodeNumber > 0 ->
                                                "已看至第 ${resume.episode.episodeNumber} 集"
                                            !item.isMovie -> item.episodeSummaryBadge
                                            else -> null
                                        }

                                        Box(modifier = Modifier.weight(1f)) {
                                            DesktopPosterCard(
                                                item = item,
                                                posterUrl = posterUrl,
                                                backdropUrl = catalog.resolveImageUrl(item.backdrop ?: item.poster),
                                                imageLoader = imageLoader,
                                                authToken = authToken,
                                                authOriginUrl = catalog.catalogUrl,
                                                bottomLeftBadge = bottomLeftOverride,
                                                progressRatio = resume?.takeIf { it.isResumable }?.progressRatio,
                                                isCompleted = resume?.isCompleted == true,
                                                onFocused = {
                                                    lastFocusedGridItemId = item.id
                                                    lastFocusedFromHero = false
                                                },
                                                modifier = Modifier
                                                    .focusRequester(cellReq)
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
                                                            currentIndex = itemIdx,
                                                            itemCount = visibleItems.size,
                                                            columns = columns,
                                                            direction = dir,
                                                            hasLoadMore = pagedSlice.hasMore,
                                                        )) {
                                                            is GridNavTarget.Cell -> {
                                                                runCatching { cellFocusRequesters[target.index].requestFocus() }
                                                                true
                                                            }
                                                            GridNavTarget.CategoryBar -> {
                                                                runCatching { upFromGrid.requestFocus() }
                                                                true
                                                            }
                                                            GridNavTarget.ExitSidebar -> {
                                                                onExitLeft(cellReq)
                                                                true
                                                            }
                                                            GridNavTarget.LoadMore -> {
                                                                runCatching { loadMoreFocus.requestFocus() }
                                                                true
                                                            }
                                                            GridNavTarget.Stay -> true
                                                        }
                                                    }
                                                    .onFocusChanged { fs ->
                                                        if (fs.isFocused && rowIdx == 0) {
                                                            candidateHero = item
                                                        }
                                                    },
                                                onClick = {
                                                    detailReturnFromHero = false
                                                    transientDetailReturnItemId = item.id
                                                    onOpenDetail(item)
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

            // 4. 大片库内存安全阀：超过 60 部时底部「加载更多」胶囊
            if (pagedSlice.hasMore) {
                val lastRowStart = (rowCount - 1).coerceAtLeast(0) * columns
                val upFromLoadMore = cellFocusRequesters.getOrNull(lastRowStart) ?: upFromGrid
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    RwTvButton(
                        label = "加载更多（剩余 ${pagedSlice.remainingCount} 部）",
                        style = RwTvButtonStyle.SECONDARY,
                        modifier = Modifier
                            .focusRequester(loadMoreFocus)
                            .onPreviewKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown) {
                                    when (ev.key) {
                                        Key.DirectionUp -> {
                                            runCatching { upFromLoadMore.requestFocus() }
                                            true
                                        }
                                        Key.DirectionLeft -> {
                                            onExitLeft(loadMoreFocus)
                                            true
                                        }
                                        Key.DirectionRight, Key.DirectionDown -> true
                                        else -> false
                                    }
                                } else {
                                    false
                                }
                            },
                        onClick = {
                            val previousCount = visibleItems.size
                            pendingFocusIndex = previousCount
                            loadedLimit += CatalogViewHelpers.POSTER_GRID_PAGE_SIZE
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun LibrarySkeletonLoading(sectionTitle: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(RwTvColors.Background)
            .padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RwShimmerBox(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .clip(RoundedCornerShape(RwTvRadii.HERO.dp)),
        )
        Text(
            text = "$sectionTitle · 正在同步片库...",
            color = RwTvColors.OnSurfaceVariant,
            fontSize = 18.sp,
            fontWeight = FontWeight.Medium,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            repeat(CatalogViewHelpers.POSTER_GRID_COLUMNS) {
                RwShimmerBox(
                    modifier = Modifier
                        .weight(1f)
                        .aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(RwTvRadii.LG.dp)),
                )
            }
        }
    }
}

@Composable
private fun DesktopStyleHeroBanner(
    item: CatalogItem,
    resumeInfo: CatalogResumeInfo?,
    backdropUrl: String?,
    imageLoader: ImageLoader,
    authToken: String?,
    authOriginUrl: String?,
    playFocus: FocusRequester,
    detailFocus: FocusRequester,
    downTarget: FocusRequester,
    onHeroFocused: () -> Unit,
    onExitLeft: () -> Unit,
    onPlay: () -> Unit,
    onDetail: () -> Unit,
) {
    val shape = RoundedCornerShape(RwTvRadii.HERO.dp)
    val hasResume = resumeInfo != null && resumeInfo.isResumable
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(214.dp)
            .clip(shape)
            .background(RwTvColors.CinemaStageBg)
            .border(1.dp, RwTvColors.RimBorder, shape),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.70f)
                .fillMaxHeight()
                .align(Alignment.CenterEnd),
        ) {
            Crossfade(
                targetState = backdropUrl,
                animationSpec = tween(durationMillis = 320),
                label = "heroBackdrop",
                modifier = Modifier.fillMaxSize(),
            ) { targetUrl ->
                RwBackdropImage(
                    url = targetUrl,
                    contentDescription = item.title,
                    imageLoader = imageLoader,
                    bearerToken = authToken,
                    authOriginUrl = authOriginUrl,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.0f to RwTvColors.CinemaStageBg,
                        0.30f to RwTvColors.CinemaStageBg,
                        0.46f to RwTvColors.CinemaStageBg.copy(alpha = 0.82f),
                        0.66f to RwTvColors.CinemaStageBg.copy(alpha = 0.20f),
                        0.86f to Color.Transparent,
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.70f to RwTvColors.CinemaStageBg.copy(alpha = 0.14f),
                        1.0f to RwTvColors.CinemaStageBg.copy(alpha = 0.50f),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(0.60f)
                .padding(start = 26.dp, bottom = 18.dp, top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val statusLabel = when {
                    hasResume && resumeInfo.episode != null && resumeInfo.episode.episodeNumber > 0 ->
                        "继续观看 第 ${resumeInfo.episode.episodeNumber} 集 · 剩余 ${resumeInfo.remainingMinutes} 分钟"
                    hasResume ->
                        "继续观看 · 剩余 ${resumeInfo.remainingMinutes} 分钟"
                    item.pool == "permanent" -> "永久珍藏"
                    item.seriesStatusLabel != null -> item.seriesStatusLabel!!
                    else -> "最新入库"
                }
                RwMetaBadge(
                    text = statusLabel,
                    tone = if (hasResume) RwBadgeTone.ACCENT else RwBadgeTone.HERO,
                )
                item.year?.let { RwMetaBadge(text = it.toString(), tone = RwBadgeTone.HERO) }
                CatalogViewHelpers.formatRating(item.rating)?.let {
                    RwMetaBadge(text = it, tone = RwBadgeTone.HERO)
                }
                item.qualityBadges.firstOrNull()?.let {
                    RwMetaBadge(text = it, tone = RwBadgeTone.QUALITY)
                }
            }

            Text(
                text = item.title,
                color = Color.White,
                fontSize = 27.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (item.overview.isNotBlank()) {
                Text(
                    text = item.overview,
                    color = RwTvColors.HeroSubtitle,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (hasResume) {
                Canvas(
                    modifier = Modifier
                        .width(240.dp)
                        .height(4.dp),
                ) {
                    val y = size.height / 2f
                    val h = 3.dp.toPx()
                    drawLine(
                        color = Color.White.copy(alpha = 0.20f),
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
            }

            Row(
                modifier = Modifier.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RwTvButton(
                    label = if (hasResume) "继续播放" else "立即播放",
                    style = RwTvButtonStyle.PRIMARY,
                    modifier = Modifier
                        .focusRequester(playFocus)
                        .onFocusChanged { if (it.isFocused) onHeroFocused() }
                        .focusProperties { down = downTarget }
                        .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = onExitLeft),
                    onClick = onPlay,
                )
                RwTvButton(
                    label = "影片详情",
                    style = RwTvButtonStyle.SECONDARY,
                    modifier = Modifier
                        .focusRequester(detailFocus)
                        .onFocusChanged { if (it.isFocused) onHeroFocused() }
                        .focusProperties { down = downTarget }
                        .rwHorizontalBoundary(isFirst = false, isLast = true),
                    onClick = onDetail,
                )
            }
        }
    }
}

/**
 * 全站通用 2:3 竖版海报卡（影视墙 / 搜索页 / 收藏页共用）。
 */
@Composable
fun DesktopPosterCard(
    item: CatalogItem,
    posterUrl: String?,
    imageLoader: ImageLoader,
    authToken: String?,
    authOriginUrl: String?,
    modifier: Modifier = Modifier,
    backdropUrl: String? = posterUrl,
    bottomLeftBadge: String? = if (!item.isMovie) item.episodeSummaryBadge else null,
    progressRatio: Float? = null,
    isCompleted: Boolean = false,
    onFocused: () -> Unit = {},
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused, backdropUrl, authToken, authOriginUrl) {
        if (focused && !backdropUrl.isNullOrBlank()) {
            // 1:1 对齐 Windows 端：聚焦时 0 延迟插队到预取队列头部
            io.github.ryanwang2333.rw_player.ui.image.RwImageLoader.prefetchBackdrop(
                context = context,
                url = backdropUrl,
                imageLoader = imageLoader,
                bearerToken = authToken,
                authOriginUrl = authOriginUrl,
                prioritize = true,
            )
        }
    }
    val titleColor by animateColorAsState(
        targetValue = if (focused) Color.White else RwTvColors.OnSurface,
        animationSpec = tween(durationMillis = 130),
        label = "posterTitleColor",
    )
    val topRightBadge = CatalogViewHelpers.pickPosterTopRightBadge(item)
    val subtitle = CatalogViewHelpers.formatPosterSubtitle(item)
    val topLeftTone = when (item.seriesStatus) {
        "ongoing" -> RwBadgeTone.ONGOING
        "filling" -> RwBadgeTone.FILLING
        else -> null
    }
    val topLeftLabel = when (item.seriesStatus) {
        "ongoing" -> "连载中"
        "filling" -> "补齐中"
        else -> null
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RwTvCardSurface(
            onClick = onClick,
            shape = RoundedCornerShape(RwTvRadii.LG.dp),
            containerColor = RwTvColors.SurfaceLow,
            modifier = modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onFocused()
                },
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                RwPosterImage(
                    url = posterUrl,
                    title = item.title,
                    imageLoader = imageLoader,
                    bearerToken = authToken,
                    authOriginUrl = authOriginUrl,
                    modifier = Modifier.fillMaxSize(),
                )

                if (topLeftLabel != null && topLeftTone != null && !item.isMovie) {
                    RwMetaBadge(
                        text = topLeftLabel,
                        tone = topLeftTone,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(7.dp),
                    )
                }

                topRightBadge?.let { q ->
                    RwMetaBadge(
                        text = q,
                        tone = RwBadgeTone.QUALITY,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(7.dp),
                    )
                }

                if (!bottomLeftBadge.isNullOrBlank()) {
                    RwMetaBadge(
                        text = bottomLeftBadge,
                        tone = RwBadgeTone.NEUTRAL,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(7.dp),
                    )
                }

                if (isCompleted) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(RwTvColors.StatusOnline),
                    )
                }

                if (progressRatio != null && progressRatio > 0f && !isCompleted) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(3.5.dp)
                            .background(Color.Black.copy(alpha = 0.45f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progressRatio.coerceIn(0.03f, 1f))
                                .fillMaxHeight()
                                .background(RwTvColors.Primary),
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = item.title,
                color = titleColor,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val fallbackSub = subtitle.ifBlank { item.originalTitle }
            if (fallbackSub.isNotBlank()) {
                Text(
                    text = fallbackSub,
                    color = RwTvColors.OnSurfaceVariant.copy(alpha = 0.85f),
                    fontSize = 11.sp,
                    style = tabularTextStyle(FontWeight.Normal),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
