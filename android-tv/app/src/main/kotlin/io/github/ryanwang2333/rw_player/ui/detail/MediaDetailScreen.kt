package io.github.ryanwang2333.rw_player.ui.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import io.github.ryanwang2333.rw_player.data.RwCatalog
import io.github.ryanwang2333.rw_player.ui.components.RwBadgeTone
import io.github.ryanwang2333.rw_player.ui.components.RwMetaBadge
import io.github.ryanwang2333.rw_player.ui.focus.ProvideRwTvPivotScroll
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import io.github.ryanwang2333.rw_player.ui.image.RwBackdropImage
import io.github.ryanwang2333.rw_player.ui.image.RwPosterImage
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.tabularTextStyle

/**
 * 全屏二级详情页（Step 3）：
 * - 零虚拟返回按钮，纯遥控器返回键退回首页并精准恢复原海报焦点；
 * - 沉浸式全屏 Backdrop + 深炭黑渐变遮罩 + 左侧 2:3 精致海报 + 右侧元数据与简介卡片；
 * - 电影支持「立即播放」「外部播放」；剧集额外提供多季切换胶囊排与横向分集卡片排，并传入完整跨季队列支持播放器内切集。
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
    val activeSeason = seasons.getOrNull(selectedSeasonIdx.coerceIn(0, (seasons.size - 1).coerceAtLeast(0)))

    val playBtnFocus = remember { FocusRequester() }
    val extBtnFocus = remember { FocusRequester() }
    val firstSeasonFocus = remember { FocusRequester() }
    val firstEpisodeFocus = remember { FocusRequester() }

    LaunchedEffect(item.id) {
        withFrameNanos { }
        withFrameNanos { }
        runCatching { playBtnFocus.requestFocus() }
    }

    val backdropUrl = catalog.resolveImageUrl(item.backdrop ?: item.poster)
    val posterUrl = catalog.resolveImageUrl(item.poster)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(RwTvColors.Background),
    ) {
        // 沉浸式全屏 Backdrop 背景
        RwBackdropImage(
            url = backdropUrl,
            contentDescription = item.title,
            imageLoader = imageLoader,
            bearerToken = authToken,
            authOriginUrl = catalog.catalogUrl,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.0f to RwTvColors.Background.copy(alpha = 0.96f),
                        0.45f to RwTvColors.Background.copy(alpha = 0.86f),
                        0.85f to RwTvColors.Background.copy(alpha = 0.50f),
                        1.0f to RwTvColors.Background.copy(alpha = 0.35f),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to RwTvColors.Background.copy(alpha = 0.28f),
                        0.55f to RwTvColors.Background.copy(alpha = 0.72f),
                        1.0f to RwTvColors.Background,
                    ),
                ),
        )

        ProvideRwTvPivotScroll {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 48.dp, vertical = 42.dp),
                verticalArrangement = Arrangement.spacedBy(26.dp),
            ) {
                // 上半部：左 2:3 海报 + 右元数据与主操作排
                item(key = "detail_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(32.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(210.dp)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.dp, RwTvColors.RimBorderStrong, RoundedCornerShape(14.dp)),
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
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Text(
                                text = item.title,
                                color = RwTvColors.OnSurface,
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )

                            if (item.originalTitle.isNotBlank() && item.originalTitle != item.title) {
                                Text(
                                    text = item.originalTitle,
                                    color = RwTvColors.TextMuted,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            // 统一 RwMetaBadge 胶囊排
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                item.year?.let { RwMetaBadge(it.toString(), RwBadgeTone.NEUTRAL) }
                                CatalogViewHelpers.formatRating(item.rating)?.let {
                                    RwMetaBadge(it, RwBadgeTone.RATING)
                                }
                                item.qualityBadges.take(2).forEach { q ->
                                    RwMetaBadge(q, RwBadgeTone.QUALITY)
                                }
                                item.seriesStatusLabel?.let { st ->
                                    RwMetaBadge(st, RwBadgeTone.ONLINE)
                                }
                                item.episodeSummaryBadge?.takeIf { !item.isMovie }?.let { ep ->
                                    RwMetaBadge(ep, RwBadgeTone.ACCENT)
                                }
                            }

                            if (item.genres.isNotEmpty() || item.region.isNotBlank()) {
                                val metaLine = listOfNotNull(
                                    item.region.takeIf { it.isNotBlank() },
                                    item.genres.take(4).joinToString(" / ").takeIf { it.isNotBlank() },
                                ).joinToString(" · ")
                                Text(
                                    text = metaLine,
                                    color = RwTvColors.OnSurfaceVariant,
                                    fontSize = 13.sp,
                                )
                            }

                            // 精炼简介卡片
                            if (item.overview.isNotBlank()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color(0x99191B23))
                                        .border(1.dp, RwTvColors.RimBorder, RoundedCornerShape(12.dp))
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                ) {
                                    Text(
                                        text = item.overview,
                                        color = RwTvColors.OnSurfaceVariant,
                                        fontSize = 14.sp,
                                        lineHeight = 22.sp,
                                        maxLines = 5,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(2.dp))

                            // 主操作排（进入详情页自动聚焦「立即播放」）
                            Row(
                                modifier = Modifier
                                    .focusGroup()
                                    .focusProperties {
                                        down = when {
                                            seasons.size > 1 -> firstSeasonFocus
                                            activeSeason != null && activeSeason.episodes.isNotEmpty() -> firstEpisodeFocus
                                            else -> FocusRequester.Cancel
                                        }
                                    },
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                DetailPrimaryButton(
                                    label = "立即播放",
                                    primary = true,
                                    modifier = Modifier
                                        .focusRequester(playBtnFocus)
                                        .rwHorizontalBoundary(isFirst = true, isLast = false),
                                    onClick = {
                                        if (!item.isMovie && activeSeason != null && activeSeason.episodes.isNotEmpty()) {
                                            onPlayEpisode(item, activeSeason, activeSeason.episodes.first())
                                        } else {
                                            onPlayMovie(item)
                                        }
                                    },
                                )
                                DetailPrimaryButton(
                                    label = "外部播放",
                                    primary = false,
                                    modifier = Modifier
                                        .focusRequester(extBtnFocus)
                                        .rwHorizontalBoundary(isFirst = false, isLast = true),
                                    onClick = {
                                        if (!item.isMovie && activeSeason != null && activeSeason.episodes.isNotEmpty()) {
                                            onOpenExternal(item, activeSeason, activeSeason.episodes.first())
                                        } else {
                                            onOpenExternal(item, null, null)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                // 多季选择胶囊排（仅多季剧集展示）
                if (!item.isMovie && seasons.size > 1) {
                    item(key = "detail_seasons") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = "选季",
                                color = RwTvColors.OnSurface,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            LazyRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusGroup()
                                    .focusProperties {
                                        up = playBtnFocus
                                        if (activeSeason != null && activeSeason.episodes.isNotEmpty()) {
                                            down = firstEpisodeFocus
                                        }
                                    },
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                itemsIndexed(seasons) { idx, season ->
                                    val selected = idx == selectedSeasonIdx
                                    Surface(
                                        onClick = { selectedSeasonIdx = idx },
                                        modifier = Modifier
                                            .let { m -> if (idx == 0) m.focusRequester(firstSeasonFocus) else m }
                                            .rwHorizontalBoundary(
                                                isFirst = idx == 0,
                                                isLast = idx == seasons.lastIndex,
                                            ),
                                        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(999.dp)),
                                        colors = ClickableSurfaceDefaults.colors(
                                            containerColor = if (selected) RwTvColors.Accent else RwTvColors.SurfaceLow,
                                            focusedContainerColor = RwTvColors.Primary,
                                            contentColor = if (selected) RwTvColors.OnAccent else RwTvColors.OnSurface,
                                            focusedContentColor = RwTvColors.SurfaceLowest,
                                        ),
                                        border = ClickableSurfaceDefaults.border(
                                            border = Border(
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (selected) RwTvColors.Primary.copy(alpha = 0.5f) else RwTvColors.RimBorderStrong,
                                                ),
                                            ),
                                            focusedBorder = Border(border = BorderStroke(2.dp, Color.White)),
                                        ),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = season.displayName,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Text(
                                                text = "${season.episodes.size}",
                                                fontSize = 12.sp,
                                                style = tabularTextStyle(FontWeight.Medium),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 横向分集卡片排（剧集专属）
                if (!item.isMovie && activeSeason != null && activeSeason.episodes.isNotEmpty()) {
                    item(key = "detail_episodes_${activeSeason.seasonNumber}") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = "分集",
                                    color = RwTvColors.OnSurface,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                RwMetaBadge(
                                    text = "共 ${activeSeason.episodes.size} 集",
                                    tone = RwBadgeTone.NEUTRAL,
                                )
                            }

                            LazyRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusGroup()
                                    .focusProperties {
                                        up = if (seasons.size > 1) firstSeasonFocus else playBtnFocus
                                    },
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                itemsIndexed(
                                    items = activeSeason.episodes,
                                    key = { _, ep -> ep.normalizedPath },
                                ) { idx, ep ->
                                    EpisodeCard(
                                        episode = ep,
                                        modifier = Modifier
                                            .let { m -> if (idx == 0) m.focusRequester(firstEpisodeFocus) else m }
                                            .rwHorizontalBoundary(
                                                isFirst = idx == 0,
                                                isLast = idx == activeSeason.episodes.lastIndex,
                                            ),
                                        onClick = { onPlayEpisode(item, activeSeason, ep) },
                                    )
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
                    color = if (primary) RwTvColors.Primary.copy(alpha = 0.45f) else RwTvColors.RimBorderStrong,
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
private fun EpisodeCard(
    episode: CatalogEpisode,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val epCode = if (episode.episodeNumber > 0) {
        "E${episode.episodeNumber.toString().padStart(2, '0')}"
    } else {
        "EP"
    }

    Surface(
        onClick = onClick,
        modifier = modifier
            .width(210.dp)
            .height(92.dp),
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = RwTvColors.SurfaceLow,
            focusedContainerColor = RwTvColors.SurfaceHigh,
            contentColor = RwTvColors.OnSurface,
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(border = BorderStroke(1.dp, RwTvColors.RimBorder)),
            focusedBorder = Border(border = BorderStroke(2.dp, RwTvColors.CardFocusedBorder)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = epCode,
                    color = RwTvColors.Primary,
                    fontSize = 13.sp,
                    style = tabularTextStyle(FontWeight.Bold),
                )
                episode.qualityBadges.firstOrNull()?.let { q ->
                    RwMetaBadge(text = q, tone = RwBadgeTone.QUALITY)
                }
            }

            Text(
                text = episode.title.ifBlank { episode.fileName.substringBeforeLast('.') },
                color = RwTvColors.OnSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
