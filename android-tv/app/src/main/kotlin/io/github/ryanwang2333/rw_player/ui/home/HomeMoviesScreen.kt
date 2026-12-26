package io.github.ryanwang2333.rw_player.ui.home

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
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
import io.github.ryanwang2333.rw_player.data.CatalogItem
import io.github.ryanwang2333.rw_player.data.CatalogViewHelpers
import io.github.ryanwang2333.rw_player.data.RwCatalog
import io.github.ryanwang2333.rw_player.ui.components.RwBadgeTone
import io.github.ryanwang2333.rw_player.ui.components.RwMetaBadge
import io.github.ryanwang2333.rw_player.ui.focus.ProvideRwTvPivotScroll
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import io.github.ryanwang2333.rw_player.ui.image.RwBackdropImage
import io.github.ryanwang2333.rw_player.ui.image.RwPosterImage
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.tabularTextStyle
import kotlinx.coroutines.delay

/**
 * 暗黑影院 Android TV「影视」首页：
 * - **彻底取消 `LazyColumn`/`LazyRow` 懒加载**，改用常驻 `Column(verticalScroll)` + `Row(horizontalScroll)`，
 *   所有节点永不回收销毁，彻底根治 D-Pad 悬空失焦与滑到底部卡死问题；
 * - **彻底移除旧的「记住上次点开的视频并强制弹回」割裂逻辑**：方向键纯正遵循 2D 空间就近寻焦；
 * - 图片仍由 Coil 按 RAM 分档限额（10%/14%/18%，80MB 磁盘，300x450 / 1280x720 显式尺寸）安全解码缓存。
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
    val sections = remember(catalog) { CatalogViewHelpers.buildHomeSections(catalog) }
    val defaultHero = remember(catalog) { CatalogViewHelpers.pickHeroItem(catalog) }
    var candidateHero by remember(defaultHero?.id) { mutableStateOf(defaultHero) }
    var activeHero by remember(defaultHero?.id) { mutableStateOf(defaultHero) }

    // 跟随高亮短防抖切换 Hero，避免连按闪烁
    LaunchedEffect(candidateHero?.id) {
        if (candidateHero?.id != activeHero?.id) {
            delay(260L)
            activeHero = candidateHero
        }
    }

    val heroPlayFocus = remember { FocusRequester() }
    val heroDetailFocus = remember { FocusRequester() }
    val emptyBtnFocus = remember { FocusRequester() }
    val verticalScrollState = rememberScrollState()
    var hasInitialFocused by remember { mutableStateOf(false) }
    var transientDetailReturnReq by remember { mutableStateOf<FocusRequester?>(null) }

    // 冷启动片库首次就绪时做一次初始落焦（彻底杜绝冷启动 FOCUSED=NONE）
    LaunchedEffect(sections.isNotEmpty()) {
        if (sections.isNotEmpty() && !hasInitialFocused) {
            hasInitialFocused = true
            withFrameNanos { }
            withFrameNanos { }
            runCatching { heroPlayFocus.requestFocus() }
        }
    }

    // 仅在显式切换 Tab 或从侧边栏按 → 无记录回退时落焦一次主入口
    LaunchedEffect(focusSignal) {
        if (focusSignal <= 0) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        if (sections.isEmpty()) {
            runCatching { emptyBtnFocus.requestFocus() }
        } else {
            runCatching { heroPlayFocus.requestFocus() }
        }
    }

    // 关闭详情页覆层时仅消费一次即时焦点归还，并立刻清零（绝不残留弹去旧视频）
    LaunchedEffect(detailCloseSignal) {
        if (detailCloseSignal <= 0) return@LaunchedEffect
        val target = transientDetailReturnReq
        transientDetailReturnReq = null
        withFrameNanos { }
        withFrameNanos { }
        val ok = target != null && runCatching { target.requestFocus() }.isSuccess
        if (!ok) {
            runCatching { heroPlayFocus.requestFocus() }
        }
    }

    if (sections.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(RwTvColors.Background)
                .padding(horizontal = 48.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.width(520.dp),
            ) {
                RwMetaBadge(
                    text = if (isSyncing) "正在同步" else "rw_catalog.json",
                    tone = if (isSyncing) RwBadgeTone.ONLINE else RwBadgeTone.ACCENT,
                )
                Text(
                    text = if (isSyncing) "正在加载影院片库..." else "尚未加载影视索引",
                    color = RwTvColors.OnSurface,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "请在设置中配置 OpenList 服务器或片库索引地址，连接后将自动生成海报墙。",
                    color = RwTvColors.OnSurfaceVariant,
                    fontSize = 14.sp,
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
                            .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = { onExitLeft(emptyBtnFocus) }),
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

    ProvideRwTvPivotScroll {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(RwTvColors.Background)
                .verticalScroll(verticalScrollState)
                .padding(bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // 顶部 Hero 聚光灯大横幅（常驻，绝不随滚动销毁）
            activeHero?.let { hero ->
                HeroSpotlightBanner(
                    item = hero,
                    backdropUrl = catalog.resolveImageUrl(hero.backdrop ?: hero.poster),
                    imageLoader = imageLoader,
                    authToken = authToken,
                    authOriginUrl = catalog.catalogUrl,
                    playFocus = heroPlayFocus,
                    detailFocus = heroDetailFocus,
                    onExitLeft = { onExitLeft(heroPlayFocus) },
                    onPlay = { onQuickPlay(hero) },
                    onDetail = {
                        transientDetailReturnReq = heroDetailFocus
                        onOpenDetail(hero)
                    },
                )
            }

            // 全常驻分类 2:3 电影海报墙（横向 horizontalScroll，零回收、零卡死）
            sections.forEachIndexed { sectionIdx, section ->
                val rowScrollState = rememberScrollState()
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 36.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = section.title,
                            color = RwTvColors.OnSurface,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = section.items.size.toString(),
                            color = RwTvColors.TextMuted,
                            fontSize = 13.sp,
                            style = tabularTextStyle(FontWeight.Medium),
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rowScrollState)
                            .padding(horizontal = 36.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        section.items.forEachIndexed { idx, item ->
                            val posterUrl = catalog.resolveImageUrl(item.poster)
                            val isFirstInRow = idx == 0
                            val isLastInRow = idx == section.items.lastIndex
                            val cardFocus = remember(section.id, item.id) { FocusRequester() }

                            MoviePosterCard(
                                item = item,
                                posterUrl = posterUrl,
                                imageLoader = imageLoader,
                                authToken = authToken,
                                authOriginUrl = catalog.catalogUrl,
                                modifier = Modifier
                                    .focusRequester(cardFocus)
                                    .onPreviewKeyEvent { ev ->
                                        if (ev.type == KeyEventType.KeyDown) {
                                            when {
                                                isFirstInRow && ev.key == Key.DirectionLeft -> {
                                                    onExitLeft(cardFocus)
                                                    true
                                                }
                                                isLastInRow && ev.key == Key.DirectionRight -> true
                                                else -> false
                                            }
                                        } else {
                                            false
                                        }
                                    }
                                    .onFocusChanged { fs ->
                                        if (fs.isFocused && sectionIdx == 0) {
                                            candidateHero = item
                                        }
                                    },
                                onClick = {
                                    transientDetailReturnReq = cardFocus
                                    onOpenDetail(item)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HeroSpotlightBanner(
    item: CatalogItem,
    backdropUrl: String?,
    imageLoader: ImageLoader,
    authToken: String?,
    authOriginUrl: String?,
    playFocus: FocusRequester,
    detailFocus: FocusRequester,
    onExitLeft: () -> Unit,
    onPlay: () -> Unit,
    onDetail: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(292.dp)
            .background(RwTvColors.SurfaceLowest),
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

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.0f to RwTvColors.Background,
                        0.32f to RwTvColors.Background.copy(alpha = 0.90f),
                        0.62f to RwTvColors.Background.copy(alpha = 0.36f),
                        1.0f to Color.Transparent,
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.55f to RwTvColors.Background.copy(alpha = 0.25f),
                        1.0f to RwTvColors.Background,
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(0.60f)
                .padding(start = 36.dp, bottom = 22.dp, top = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = item.title,
                color = RwTvColors.OnSurface,
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item.year?.let { RwMetaBadge(text = it.toString(), tone = RwBadgeTone.NEUTRAL) }
                CatalogViewHelpers.formatRating(item.rating)?.let {
                    RwMetaBadge(text = it, tone = RwBadgeTone.RATING)
                }
                item.qualityBadges.firstOrNull()?.let {
                    RwMetaBadge(text = it, tone = RwBadgeTone.QUALITY)
                }
                item.episodeSummaryBadge?.takeIf { !item.isMovie }?.let {
                    RwMetaBadge(text = it, tone = RwBadgeTone.ACCENT)
                }
            }

            if (item.overview.isNotBlank()) {
                Text(
                    text = item.overview,
                    color = RwTvColors.OnSurfaceVariant,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HeroActionButton(
                    label = "立即播放",
                    primary = true,
                    modifier = Modifier
                        .focusRequester(playFocus)
                        .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = onExitLeft),
                    onClick = onPlay,
                )
                HeroActionButton(
                    label = "查看详情",
                    primary = false,
                    modifier = Modifier
                        .focusRequester(detailFocus)
                        .rwHorizontalBoundary(isFirst = false, isLast = true),
                    onClick = onDetail,
                )
            }
        }
    }
}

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
        colors = ButtonDefaults.colors(
            containerColor = if (primary) RwTvColors.Accent else Color(0x99191B23),
            contentColor = if (primary) RwTvColors.OnAccent else RwTvColors.OnSurface,
            focusedContainerColor = if (primary) RwTvColors.Primary else RwTvColors.OnSurface,
            focusedContentColor = RwTvColors.SurfaceLowest,
        ),
        border = ButtonDefaults.border(
            border = Border(
                border = BorderStroke(
                    width = 1.dp,
                    color = if (primary) RwTvColors.Primary.copy(alpha = 0.4f) else RwTvColors.RimBorderStrong,
                ),
            ),
            focusedBorder = Border(border = BorderStroke(2.dp, Color.White)),
        ),
        scale = ButtonDefaults.scale(focusedScale = 1.05f),
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MoviePosterCard(
    item: CatalogItem,
    posterUrl: String?,
    imageLoader: ImageLoader,
    authToken: String?,
    authOriginUrl: String?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val cardWidth = 142.dp
    Column(
        modifier = Modifier.width(cardWidth),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Surface(
            onClick = onClick,
            modifier = modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f),
            shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(12.dp)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = RwTvColors.Surface,
                focusedContainerColor = RwTvColors.SurfaceHigh,
            ),
            border = ClickableSurfaceDefaults.border(
                border = Border(border = BorderStroke(1.dp, RwTvColors.RimBorder)),
                focusedBorder = Border(border = BorderStroke(2.5.dp, RwTvColors.CardFocusedBorder)),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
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

                item.qualityBadges.firstOrNull()?.let { q ->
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

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = item.title,
                color = RwTvColors.OnSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = listOfNotNull(
                item.year?.toString(),
                CatalogViewHelpers.formatRating(item.rating),
            ).joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    color = RwTvColors.TextMuted,
                    fontSize = 11.sp,
                    style = tabularTextStyle(FontWeight.Normal),
                    maxLines = 1,
                )
            }
        }
    }
}
