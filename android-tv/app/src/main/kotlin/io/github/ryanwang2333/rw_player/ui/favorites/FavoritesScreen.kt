package io.github.ryanwang2333.rw_player.ui.favorites

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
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
import io.github.ryanwang2333.rw_player.data.CatalogItem
import io.github.ryanwang2333.rw_player.data.CatalogViewHelpers
import io.github.ryanwang2333.rw_player.data.FavoriteRecord
import io.github.ryanwang2333.rw_player.data.GridDirection
import io.github.ryanwang2333.rw_player.data.GridNavTarget
import io.github.ryanwang2333.rw_player.data.RwCatalog
import io.github.ryanwang2333.rw_player.data.UserLibraryLogic
import io.github.ryanwang2333.rw_player.data.WatchProgressRecord
import io.github.ryanwang2333.rw_player.ui.components.RwBadgeTone
import io.github.ryanwang2333.rw_player.ui.components.RwMetaBadge
import io.github.ryanwang2333.rw_player.ui.components.RwTvButton
import io.github.ryanwang2333.rw_player.ui.components.RwTvButtonStyle
import io.github.ryanwang2333.rw_player.ui.components.RwTvChip
import io.github.ryanwang2333.rw_player.ui.components.RwTvListRowSurface
import io.github.ryanwang2333.rw_player.ui.focus.ProvideRwTvPivotScroll
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import io.github.ryanwang2333.rw_player.ui.home.DesktopPosterCard
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.RwTvRadii

private enum class FavoriteFilter(val label: String) {
    ALL("全部"),
    CATALOG("影视"),
    FILES("文件与目录"),
}

@Composable
fun FavoritesScreen(
    favorites: List<FavoriteRecord>,
    catalog: RwCatalog,
    imageLoader: ImageLoader,
    authToken: String?,
    progressMap: Map<String, WatchProgressRecord>,
    focusSignal: Int,
    onExitLeft: (FocusRequester?) -> Unit,
    onOpenDetail: (CatalogItem) -> Unit,
    onOpenDir: (String) -> Unit,
    onPlayFile: (title: String, filePath: String) -> Unit,
    onRemoveFavorite: (FavoriteRecord) -> Unit,
) {
    var filter by remember { mutableStateOf(FavoriteFilter.ALL) }
    val partitioned = remember(favorites, catalog, progressMap) {
        UserLibraryLogic.partitionFavoritesWithCatalog(favorites, catalog, progressMap)
    }

    val showCatalog = filter == FavoriteFilter.ALL || filter == FavoriteFilter.CATALOG
    val showFiles = filter == FavoriteFilter.ALL || filter == FavoriteFilter.FILES
    val catalogList = if (showCatalog) partitioned.catalogFavorites else emptyList()
    val fileList = if (showFiles) partitioned.fileFavorites else emptyList()

    val filterRequesters = remember { FavoriteFilter.entries.associateWith { FocusRequester() } }
    val catalogRequesters = remember(catalogList.size) { List(catalogList.size) { FocusRequester() } }
    val fileOpenRequesters = remember(fileList.size) { List(fileList.size) { FocusRequester() } }

    LaunchedEffect(focusSignal) {
        if (focusSignal <= 0) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        val first = catalogRequesters.firstOrNull()
            ?: fileOpenRequesters.firstOrNull()
            ?: filterRequesters.getValue(filter)
        runCatching { first.requestFocus() }
    }

    val activeFilterFocus = filterRequesters.getValue(filter)
    val firstContentFocus = catalogRequesters.firstOrNull() ?: fileOpenRequesters.firstOrNull()
    val columns = CatalogViewHelpers.POSTER_GRID_COLUMNS

    ProvideRwTvPivotScroll {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(RwTvColors.Background)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "我的收藏",
                    color = RwTvColors.OnSurface,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                RwMetaBadge(text = favorites.size.toString(), tone = RwBadgeTone.NEUTRAL)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FavoriteFilter.entries.forEachIndexed { idx, f ->
                    val req = filterRequesters.getValue(f)
                    RwTvChip(
                        label = f.label,
                        selected = filter == f,
                        modifier = Modifier
                            .focusRequester(req)
                            .focusProperties {
                                up = FocusRequester.Cancel
                                down = firstContentFocus ?: FocusRequester.Cancel
                            }
                            .rwHorizontalBoundary(
                                isFirst = idx == 0,
                                isLast = idx == FavoriteFilter.entries.lastIndex,
                                onExitLeft = { onExitLeft(req) },
                            ),
                        onClick = { filter = f },
                    )
                }
            }

            if (catalogList.isEmpty() && fileList.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .clip(RoundedCornerShape(RwTvRadii.LG.dp))
                        .background(RwTvColors.SurfaceLow)
                        .border(1.dp, RwTvColors.RimBorder, RoundedCornerShape(RwTvRadii.LG.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "暂无本机收藏（可在详情页或文件浏览中收藏影片与目录）",
                        color = RwTvColors.TextMuted,
                        fontSize = 14.sp,
                    )
                }
            }

            if (catalogList.isNotEmpty()) {
                val rowCount = (catalogList.size + columns - 1) / columns
                Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    for (rowIdx in 0 until rowCount) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            for (colIdx in 0 until columns) {
                                val idx = rowIdx * columns + colIdx
                                if (idx < catalogList.size) {
                                    val entry = catalogList[idx]
                                    val item = entry.item
                                    val req = catalogRequesters[idx]
                                    Box(modifier = Modifier.weight(1f)) {
                                        DesktopPosterCard(
                                            item = item,
                                            posterUrl = catalog.resolveImageUrl(item.poster),
                                            backdropUrl = catalog.resolveImageUrl(item.backdrop ?: item.poster),
                                            imageLoader = imageLoader,
                                            authToken = authToken,
                                            authOriginUrl = catalog.catalogUrl,
                                            progressRatio = entry.resume?.takeIf { it.isResumable }?.progressRatio,
                                            isCompleted = entry.resume?.isCompleted == true,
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
                                                        itemCount = catalogList.size,
                                                        columns = columns,
                                                        direction = dir,
                                                        hasLoadMore = fileOpenRequesters.isNotEmpty(),
                                                    )) {
                                                        is GridNavTarget.Cell -> {
                                                            runCatching { catalogRequesters[target.index].requestFocus() }
                                                            true
                                                        }
                                                        GridNavTarget.CategoryBar -> {
                                                            runCatching { activeFilterFocus.requestFocus() }
                                                            true
                                                        }
                                                        GridNavTarget.ExitSidebar -> {
                                                            onExitLeft(req)
                                                            true
                                                        }
                                                        GridNavTarget.LoadMore -> {
                                                            fileOpenRequesters.firstOrNull()?.let { runCatching { it.requestFocus() } }
                                                            true
                                                        }
                                                        GridNavTarget.Stay -> true
                                                    }
                                                },
                                            onClick = { onOpenDetail(item) },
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

            if (fileList.isNotEmpty()) {
                Text(
                    text = "文件与目录（${fileList.size}）",
                    color = RwTvColors.OnSurface,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    fileList.forEachIndexed { idx, fav ->
                        val openReq = fileOpenRequesters[idx]
                        val upTarget = when {
                            idx > 0 -> fileOpenRequesters[idx - 1]
                            catalogRequesters.isNotEmpty() -> catalogRequesters.last()
                            else -> activeFilterFocus
                        }
                        val downTarget = if (idx < fileOpenRequesters.lastIndex) fileOpenRequesters[idx + 1] else FocusRequester.Cancel
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusGroup(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RwTvListRowSurface(
                                onClick = {
                                    if (fav.isDir) onOpenDir(fav.normalizedPath)
                                    else onPlayFile(fav.title, fav.normalizedPath)
                                },
                                shape = RoundedCornerShape(RwTvRadii.MD.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                                    .focusRequester(openReq)
                                    .focusProperties {
                                        up = upTarget
                                        down = downTarget
                                    }
                                    .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = { onExitLeft(openReq) }),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    RwMetaBadge(
                                        text = if (fav.isDir) "目录" else "文件",
                                        tone = if (fav.isDir) RwBadgeTone.ACCENT else RwBadgeTone.NEUTRAL,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = fav.title.ifBlank { fav.normalizedPath.substringAfterLast('/') },
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = fav.normalizedPath,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            RwTvButton(
                                label = "取消收藏",
                                style = RwTvButtonStyle.DESTRUCTIVE,
                                modifier = Modifier
                                    .focusProperties {
                                        up = upTarget
                                        down = downTarget
                                    }
                                    .rwHorizontalBoundary(isFirst = false, isLast = true),
                                onClick = { onRemoveFavorite(fav) },
                            )
                        }
                    }
                }
            }
        }
    }
}
