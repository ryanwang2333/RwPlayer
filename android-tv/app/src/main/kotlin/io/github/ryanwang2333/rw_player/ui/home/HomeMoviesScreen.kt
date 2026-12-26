package io.github.ryanwang2333.rw_player.ui.home

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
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
 * 1:1 对齐桌面端暗黑影院审美的 Android TV「影视」首页：
 * - 顶部 Hero 聚光灯大横幅（约首屏 46% 高度），跟随首排高亮短防抖平滑淡入；
 * - 下方多行 2:3 电影海报墙（TV Pivot 滚动 + 行内焦点记忆）；
 * - 点击任意海报直达全屏详情页，返回时精确恢复原海报焦点。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun HomeMoviesScreen(
    catalog: RwCatalog,
    imageLoader: ImageLoader,
    authToken: String?,
    isSyncing: Boolean,
    restorePosterKey: String?,
    focusSignal: Int,
    onExitLeft: () -> Unit,
    onQuickPlay: (CatalogItem) -> Unit,
    onOpenDetail: (CatalogItem, String) -> Unit,
    onGoSettings: () -> Unit,
    onRefresh: () -> Unit,
) {
    val sections = remember(catalog) { CatalogViewHelpers.buildHomeSections(catalog) }
    val defaultHero = remember(catalog) { CatalogViewHelpers.pickHeroItem(catalog) }
    var candidateHero by remember(defaultHero?.id) { mutableStateOf(defaultHero) }
    var activeHero by remember(defaultHero?.id) { mutableStateOf(defaultHero) }

    // 跟随高亮短防抖切换 Hero，防止快速按键连扫时画面剧烈闪烁
    LaunchedEffect(candidateHero?.id) {
        if (candidateHero?.id != activeHero?.id) {
            delay(280L)
            activeHero = candidateHero
        }
    }

    val heroPlayFocus = remember { FocusRequester() }
    val heroDetailFocus = remember { FocusRequester() }
    val emptyBtnFocus = remember { FocusRequester() }
    val posterRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val firstSectionKey = sections.firstOrNull()?.let { s ->
        s.items.firstOrNull()?.let { "${s.id}:${it.id}" }
    }

    fun reqFor(key: String): FocusRequester = posterRequesters.getOrPut(key) { FocusRequester() }

    LaunchedEffect(focusSignal, sections.isEmpty(), restorePosterKey) {
        withFrameNanos { }
        withFrameNanos { }
        when {
            sections.isEmpty() -> runCatching { emptyBtnFocus.requestFocus() }
            !restorePosterKey.isNullOrBlank() && posterRequesters.containsKey(restorePosterKey) -> {
                val restored = runCatching {
                    posterRequesters[restorePosterKey]?.requestFocus()
                }.isSuccess
                if (!restored) {
                    runCatching { heroPlayFocus.requestFocus() }
                }
            }
            else -> runCatching { heroPlayFocus.requestFocus() }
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
                            .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = onExitLeft),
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

    val activeHeroPosterKey = remember(activeHero?.id, sections) {
        val heroId = activeHero?.id ?: return@remember ""
        sections.firstOrNull()?.items?.firstOrNull { it.id == heroId }?.let {
            "${sections.first().id}:${it.id}"
        } ?: firstSectionKey.orEmpty()
    }

    ProvideRwTvPivotScroll {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(RwTvColors.Background),
            contentPadding = PaddingValues(bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // 顶部 Hero 聚光灯大横幅（首屏约 46% 高度）
            if (activeHero != null) {
                item(key = "hero_banner") {
                    HeroSpotlightBanner(
                        item = activeHero!!,
                        backdropUrl = catalog.resolveImageUrl(activeHero!!.backdrop ?: activeHero!!.poster),
                        imageLoader = imageLoader,
                        authToken = authToken,
                        authOriginUrl = catalog.catalogUrl,
                        playFocus = heroPlayFocus,
                        detailFocus = heroDetailFocus,
                        onExitLeft = onExitLeft,
                        onPlay = { onQuickPlay(activeHero!!) },
                        onDetail = { onOpenDetail(activeHero!!, activeHeroPosterKey) },
                    )
                }
            }

            // 分类 2:3 电影海报墙
            sections.forEachIndexed { sectionIdx, section ->
                item(key = "section_${section.id}") {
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

                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRestorer()
                                .focusGroup(),
                            contentPadding = PaddingValues(horizontal = 36.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            itemsIndexed(
                                items = section.items,
                                key = { _, it -> "${section.id}:${it.id}" },
                            ) { idx, item ->
                                val posterKey = "${section.id}:${item.id}"
                                val posterUrl = catalog.resolveImageUrl(item.poster)
                                val isFirstInRow = idx == 0
                                val isLastInRow = idx == section.items.lastIndex

                                MoviePosterCard(
                                    item = item,
                                    posterUrl = posterUrl,
                                    imageLoader = imageLoader,
                                    authToken = authToken,
                                    authOriginUrl = catalog.catalogUrl,
                                    modifier = Modifier
                                        .focusRequester(reqFor(posterKey))
                                        .onPreviewKeyEvent { ev ->
                                            if (ev.type == KeyEventType.KeyDown) {
                                                when {
                                                    isFirstInRow && ev.key == Key.DirectionLeft -> {
                                                        onExitLeft()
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
                                    onClick = { onOpenDetail(item, posterKey) },
                                )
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
            animationSpec = tween(durationMillis = 360),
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

        // 左侧深炭黑羽化遮罩（保证文字极度清晰）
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
        // 底部融入页面背景色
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

        // 左侧叠层文案与按钮排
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

            // 不再硬绑 LazyRow 第 0 号子项，避免第 0 项横滑被回收后形成悬空 FocusRequester 导致无法向下滑动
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

                // 克制徽章：右上清晰度，左下剧集集数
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
