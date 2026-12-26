package io.github.ryanwang2333.rw_player.ui.home

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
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
import io.github.ryanwang2333.rw_player.data.CatalogCategoryFilter
import io.github.ryanwang2333.rw_player.data.CatalogItem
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Step 3.3：1:1 复刻 Windows 桌面端 `app/lib/ui/desktop/library_wall_page.dart` 的影视海报墙。
 *
 * - 彻底废除多横排（最新更新 / 电影 / 剧集 / 动漫横向滚动）布局；
 * - 严格还原桌面端结构：圆角 20.dp 右 70% 原色剧照 + 左 30%->84% 羽化融合 Hero 聚光灯（#12141E）
 *   + 标题/计数胶囊与 `inverseSurface` 选中态分类筛选胶囊排
 *   + 单层纵向 **5 列等宽 2:3 竖版海报网格**；
 * - **内存安全阀**：默认最多渲染 60 张海报节点，超出通过底部「加载更多」胶囊分批展开，杜绝爆内存；
 * - **确定性 `(row, col)` D-Pad 焦点拓扑**：零跳行、零越界、零 `FOCUSED=NONE`，仅第 0 列/分类最左按 ← 进侧边栏。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun HomeMoviesScreen(
    catalog: RwCatalog,
    imageLoader: ImageLoader,
    authToken: String?,
    isSyncing: Boolean,
    focusSignal: Int,
    detailCloseSignal: Int,
    onExitLeft: (FocusRequester?) -> Unit,
    onQuickPlay: (CatalogItem) -> Unit,
    onOpenDetail: (CatalogItem) -> Unit,
    onGoSettings: () -> Unit,
    onRefresh: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val categories = remember(catalog) { CatalogViewHelpers.buildAvailableCategories(catalog) }
    var selectedCategory by remember { mutableStateOf(CatalogCategoryFilter.ALL) }
    var loadedLimit by remember { mutableIntStateOf(CatalogViewHelpers.POSTER_GRID_PAGE_SIZE) }

    // 片库变更导致当前分类消失时自动回退「全部」
    LaunchedEffect(categories) {
        if (categories.isNotEmpty() && selectedCategory !in categories) {
            selectedCategory = CatalogCategoryFilter.ALL
            loadedLimit = CatalogViewHelpers.nextLimitAfterCategoryChange()
        }
    }

    val filteredItems = remember(catalog, selectedCategory) {
        CatalogViewHelpers.filterAndSortItems(catalog, selectedCategory)
    }
    val pagedSlice = remember(filteredItems, loadedLimit) {
        CatalogViewHelpers.slicePagedItems(
            items = filteredItems,
            loadedLimit = loadedLimit,
            minBatchSize = CatalogViewHelpers.POSTER_GRID_PAGE_SIZE,
        )
    }

    val defaultHero = remember(filteredItems) { CatalogViewHelpers.pickHeroItemFromList(filteredItems) }
    var candidateHero by remember(defaultHero?.id) { mutableStateOf(defaultHero) }
    var activeHero by remember(defaultHero?.id) { mutableStateOf(defaultHero) }

    LaunchedEffect(candidateHero?.id) {
        if (candidateHero?.id != activeHero?.id) {
            delay(260L)
            activeHero = candidateHero
        }
    }

    val verticalScrollState = rememberScrollState()
    val heroPlayFocus = remember { FocusRequester() }
    val heroDetailFocus = remember { FocusRequester() }
    val emptyBtnFocus = remember { FocusRequester() }
    val loadMoreFocus = remember { FocusRequester() }
    val categoryFocusMap = remember(categories) { categories.associateWith { FocusRequester() } }
    val cellFocusRequesters = remember(selectedCategory, pagedSlice.items.size) {
        List(pagedSlice.items.size) { FocusRequester() }
    }

    var hasInitialFocused by remember { mutableStateOf(false) }
    var transientDetailReturnItemId by remember { mutableStateOf<String?>(null) }

    // 冷启动片库首次就绪时做一次初始落焦
    LaunchedEffect(catalog.items.isNotEmpty()) {
        if (catalog.items.isNotEmpty() && !hasInitialFocused) {
            hasInitialFocused = true
            withFrameNanos { }
            withFrameNanos { }
            runCatching { heroPlayFocus.requestFocus() }
        }
    }

    // 显式切 Tab / 侧边栏按 → 无锚点回退时，干净落在顶部主入口
    LaunchedEffect(focusSignal) {
        if (focusSignal <= 0) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        if (catalog.items.isEmpty()) {
            runCatching { emptyBtnFocus.requestFocus() }
        } else {
            runCatching { heroPlayFocus.requestFocus() }
        }
    }

    // 关闭详情页覆层时精准归还焦点到刚才点开的那张海报卡（归还后立刻清零）
    LaunchedEffect(detailCloseSignal) {
        if (detailCloseSignal <= 0) return@LaunchedEffect
        val targetId = transientDetailReturnItemId
        transientDetailReturnItemId = null
        withFrameNanos { }
        withFrameNanos { }
        val targetIndex = targetId?.let { id -> pagedSlice.items.indexOfFirst { it.id == id } } ?: -1
        val ok = when {
            targetIndex in cellFocusRequesters.indices ->
                runCatching { cellFocusRequesters[targetIndex].requestFocus() }.isSuccess
            activeHero != null && activeHero?.id == targetId ->
                runCatching { heroDetailFocus.requestFocus() }.isSuccess
            else -> false
        }
        if (!ok) {
            runCatching { heroPlayFocus.requestFocus() }
        }
    }

    fun selectCategory(cat: CatalogCategoryFilter) {
        if (selectedCategory == cat) return
        selectedCategory = cat
        loadedLimit = CatalogViewHelpers.nextLimitAfterCategoryChange()
        scope.launch {
            verticalScrollState.scrollTo(0)
            withFrameNanos { }
            withFrameNanos { }
            runCatching { categoryFocusMap[cat]?.requestFocus() }
        }
    }

    if (catalog.items.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(RwTvColors.Background)
                .padding(horizontal = 48.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Column(
                modifier = Modifier
                    .width(520.dp)
                    .clip(RoundedCornerShape(RwTvRadii.LG.dp))
                    .background(RwTvColors.SurfaceLow)
                    .border(1.dp, RwTvColors.RimBorder, RoundedCornerShape(RwTvRadii.LG.dp))
                    .padding(horizontal = 32.dp, vertical = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RwMetaBadge(
                    text = if (isSyncing) "正在同步索引..." else "rw_catalog.json v1",
                    tone = if (isSyncing) RwBadgeTone.ONLINE else RwBadgeTone.ACCENT,
                )
                Text(
                    text = if (isSyncing) "正在加载影院片库..." else "海报墙暂无索引内容",
                    color = RwTvColors.OnSurface,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "请在「设置」中配置 OpenList 服务器地址或片库索引地址，连接后自动生成海报墙。",
                    color = RwTvColors.OnSurfaceVariant,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HeroActionButton(
                        label = "前往设置",
                        primary = true,
                        modifier = Modifier
                            .focusRequester(emptyBtnFocus)
                            .rwHorizontalBoundary(
                                isFirst = true,
                                isLast = false,
                                onExitLeft = { onExitLeft(emptyBtnFocus) },
                            ),
                        onClick = onGoSettings,
                    )
                    HeroActionButton(
                        label = "重新同步",
                        primary = false,
                        modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                        onClick = onRefresh,
                    )
                }
            }
        }
        return
    }

    val activeCatFocus = categoryFocusMap[selectedCategory] ?: categoryFocusMap[categories.first()] ?: heroPlayFocus
    val firstCellFocus = cellFocusRequesters.firstOrNull()
    val columns = CatalogViewHelpers.POSTER_GRID_COLUMNS
    val visibleItems = pagedSlice.items
    val rowCount = (visibleItems.size + columns - 1) / columns

    ProvideRwTvPivotScroll {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(RwTvColors.Background)
                .verticalScroll(verticalScrollState)
                .padding(start = 28.dp, end = 28.dp, top = 16.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // 1. 顶部圆角 20.dp 桌面端同款右图左文融合 Hero 聚光灯
            activeHero?.let { hero ->
                DesktopStyleHeroBanner(
                    item = hero,
                    backdropUrl = catalog.resolveImageUrl(hero.backdrop ?: hero.poster),
                    imageLoader = imageLoader,
                    authToken = authToken,
                    authOriginUrl = catalog.catalogUrl,
                    playFocus = heroPlayFocus,
                    detailFocus = heroDetailFocus,
                    downTarget = activeCatFocus,
                    onExitLeft = { onExitLeft(heroPlayFocus) },
                    onPlay = { onQuickPlay(hero) },
                    onDetail = {
                        transientDetailReturnItemId = hero.id
                        onOpenDetail(hero)
                    },
                )
            }

            // 2. 桌面端同款分类标题 + 计数胶囊 + 筛选胶囊排（选中态 inverseSurface #E1E2ED）
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = when (selectedCategory) {
                            CatalogCategoryFilter.ALL -> "影视库"
                            CatalogCategoryFilter.MOVIE -> "电影库"
                            CatalogCategoryFilter.SERIES -> "剧集库"
                            CatalogCategoryFilter.ANIME -> "动漫库"
                        },
                        color = RwTvColors.OnSurface,
                        fontSize = 22.sp,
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

                if (categories.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        categories.forEachIndexed { idx, cat ->
                            val req = categoryFocusMap[cat] ?: FocusRequester.Default
                            val isSelected = cat == selectedCategory
                            val isFirst = idx == 0
                            val isLast = idx == categories.lastIndex
                            val prevReq = if (idx > 0) categoryFocusMap[categories[idx - 1]] else null
                            val nextReq = if (idx < categories.lastIndex) categoryFocusMap[categories[idx + 1]] else null

                            DesktopFilterPill(
                                label = cat.label,
                                selected = isSelected,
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
                                                isLast && ev.key == Key.DirectionRight -> true
                                                ev.key == Key.DirectionUp -> {
                                                    runCatching { heroPlayFocus.requestFocus() }
                                                    true
                                                }
                                                ev.key == Key.DirectionDown -> {
                                                    if (firstCellFocus != null) {
                                                        runCatching { firstCellFocus.requestFocus() }
                                                    }
                                                    true
                                                }
                                                else -> false
                                            }
                                        } else {
                                            false
                                        }
                                    },
                                onClick = { selectCategory(cat) },
                            )
                        }
                    }
                }
            }

            // 3. 单层纵向 5 列 2:3 竖版海报网格（无横向嵌套，确定性 (row, col) 焦点拓扑）
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                for (rowIdx in 0 until rowCount) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        for (colIdx in 0 until columns) {
                            val itemIdx = rowIdx * columns + colIdx
                            if (itemIdx < visibleItems.size) {
                                val item = visibleItems[itemIdx]
                                val cellReq = cellFocusRequesters[itemIdx]
                                val posterUrl = catalog.resolveImageUrl(item.poster)

                                Box(modifier = Modifier.weight(1f)) {
                                    DesktopPosterCard(
                                        item = item,
                                        posterUrl = posterUrl,
                                        imageLoader = imageLoader,
                                        authToken = authToken,
                                        authOriginUrl = catalog.catalogUrl,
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
                                                val target = CatalogViewHelpers.resolveGridNavigation(
                                                    currentIndex = itemIdx,
                                                    itemCount = visibleItems.size,
                                                    columns = columns,
                                                    direction = dir,
                                                    hasLoadMore = pagedSlice.hasMore,
                                                )
                                                when (target) {
                                                    is GridNavTarget.Cell -> {
                                                        runCatching { cellFocusRequesters[target.index].requestFocus() }
                                                        true
                                                    }
                                                    GridNavTarget.CategoryBar -> {
                                                        runCatching { activeCatFocus.requestFocus() }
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
                                            transientDetailReturnItemId = item.id
                                            onOpenDetail(item)
                                        },
                                    )
                                }
                            } else {
                                // 未排满的末行使用等宽空白占位，严禁拉伸最后一张海报
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            // 4. 大片库内存安全阀：超过 60 部时展示底部「加载更多」胶囊
            if (pagedSlice.hasMore) {
                val lastRowStart = (rowCount - 1).coerceAtLeast(0) * columns
                val upFromLoadMore = cellFocusRequesters.getOrNull(lastRowStart) ?: activeCatFocus
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    DesktopFilterPill(
                        label = "加载更多（剩余 ${pagedSlice.remainingCount} 部）",
                        selected = false,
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
                            loadedLimit += CatalogViewHelpers.POSTER_GRID_PAGE_SIZE
                            scope.launch {
                                withFrameNanos { }
                                withFrameNanos { }
                                cellFocusRequesters.getOrNull(previousCount)?.let { req ->
                                    runCatching { req.requestFocus() }
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

/**
 * 1:1 对齐 Windows 桌面端 `_HeroBanner`：
 * `#12141E` 深色影院底 + 圆角 20.dp + 右侧 70% 原色剧照 + 左侧多段羽化渐变 + 纯白「立即播放」胶囊。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun DesktopStyleHeroBanner(
    item: CatalogItem,
    backdropUrl: String?,
    imageLoader: ImageLoader,
    authToken: String?,
    authOriginUrl: String?,
    playFocus: FocusRequester,
    detailFocus: FocusRequester,
    downTarget: FocusRequester,
    onExitLeft: () -> Unit,
    onPlay: () -> Unit,
    onDetail: () -> Unit,
) {
    val shape = RoundedCornerShape(RwTvRadii.HERO.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(272.dp)
            .clip(shape)
            .background(RwTvColors.CinemaStageBg)
            .border(1.dp, RwTvColors.RimBorder, shape),
    ) {
        // 右侧 70% 宽高清剧照（对齐桌面端 FractionallySizedBox(widthFactor: 0.70, alignment: centerRight)）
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

        // 左侧纯净 #12141E 向右侧平滑羽化至全透明（保留右侧 100% 原色剧照）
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

        // 底边极轻暗角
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

        // 左侧高对比前景信息区
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(0.58f)
                .padding(start = 28.dp, bottom = 22.dp, top = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val statusLabel = when {
                    item.pool == "permanent" -> "永久珍藏"
                    item.seriesStatusLabel != null -> item.seriesStatusLabel!!
                    else -> "最新入库"
                }
                RwMetaBadge(text = statusLabel, tone = RwBadgeTone.HERO)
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
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (item.overview.isNotBlank()) {
                Text(
                    text = item.overview,
                    color = RwTvColors.HeroSubtitle,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.height(2.dp))

            Row(
                modifier = Modifier.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HeroActionButton(
                    label = "立即播放",
                    primary = true,
                    modifier = Modifier
                        .focusRequester(playFocus)
                        .focusProperties { down = downTarget }
                        .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = onExitLeft),
                    onClick = onPlay,
                )
                HeroActionButton(
                    label = "影片详情",
                    primary = false,
                    modifier = Modifier
                        .focusRequester(detailFocus)
                        .focusProperties { down = downTarget }
                        .rwHorizontalBoundary(isFirst = false, isLast = true),
                    onClick = onDetail,
                )
            }
        }
    }
}

/**
 * 1:1 对齐桌面端 Hero 按钮：主按钮纯白实心胶囊 + 深炭黑字；次按钮半透明磨砂描边胶囊。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HeroActionButton(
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
 * 1:1 对齐桌面端 `RwFilterPill` 分类筛选胶囊：
 * 选中态采用 `inverseSurface` (#E1E2ED) 底 + `inverseOnSurface` (#2E3039) 字。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun DesktopFilterPill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(34.dp),
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(RwTvRadii.PILL.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) RwTvColors.InverseSurface else RwTvColors.SurfaceHigh.copy(alpha = 0.60f),
            focusedContainerColor = if (selected) Color.White else RwTvColors.SurfaceHighest,
            contentColor = if (selected) RwTvColors.InverseOnSurface else RwTvColors.OnSurfaceVariant,
            focusedContentColor = if (selected) RwTvColors.CinemaStageBg else Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                border = BorderStroke(
                    width = 1.dp,
                    color = if (selected) Color.Transparent else RwTvColors.RimBorder,
                ),
            ),
            focusedBorder = Border(border = BorderStroke(2.dp, RwTvColors.Primary)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

/**
 * 1:1 对齐 Windows 桌面端 `_PosterCard`：
 * - 无多余底框卡片背景，纯圆角 `16.dp` 2:3 竖版海报浮于深炭黑画布；
 * - 左上连载/补齐徽标，右上画质（或评分）徽标，左下剧集集数徽标；
 * - 下方干净 2 行文字：片名（聚焦高亮 `Primary #B4C5FF`）+ `年份 · 类型`（`tnum` 等宽数字）。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun DesktopPosterCard(
    item: CatalogItem,
    posterUrl: String?,
    imageLoader: ImageLoader,
    authToken: String?,
    authOriginUrl: String?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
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
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            onClick = onClick,
            modifier = modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .onFocusChanged { focused = it.isFocused },
            shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(RwTvRadii.LG.dp)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = RwTvColors.SurfaceLow,
                focusedContainerColor = RwTvColors.SurfaceHigh,
            ),
            border = ClickableSurfaceDefaults.border(
                border = Border(border = BorderStroke(1.dp, RwTvColors.RimBorder)),
                focusedBorder = Border(border = BorderStroke(2.dp, RwTvColors.CardFocusedBorder)),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.045f),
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
                            .padding(8.dp),
                    )
                }

                topRightBadge?.let { q ->
                    RwMetaBadge(
                        text = q,
                        tone = RwBadgeTone.QUALITY,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                    )
                }

                if (!item.isMovie) {
                    item.episodeSummaryBadge?.let { epBadge ->
                        RwMetaBadge(
                            text = epBadge,
                            tone = RwBadgeTone.NEUTRAL,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(8.dp),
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
                color = if (focused) RwTvColors.Primary else RwTvColors.OnSurface,
                fontSize = 13.sp,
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
