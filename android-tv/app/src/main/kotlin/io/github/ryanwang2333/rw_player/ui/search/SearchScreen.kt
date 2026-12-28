package io.github.ryanwang2333.rw_player.ui.search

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
import androidx.compose.runtime.rememberCoroutineScope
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
import io.github.ryanwang2333.rw_player.data.AppSettings
import io.github.ryanwang2333.rw_player.data.CatalogItem
import io.github.ryanwang2333.rw_player.data.CatalogViewHelpers
import io.github.ryanwang2333.rw_player.data.GridDirection
import io.github.ryanwang2333.rw_player.data.GridNavTarget
import io.github.ryanwang2333.rw_player.data.MusicTrack
import io.github.ryanwang2333.rw_player.data.OpenListClient
import io.github.ryanwang2333.rw_player.data.OpenListEntry
import io.github.ryanwang2333.rw_player.data.RwCatalog
import io.github.ryanwang2333.rw_player.data.UserLibraryLogic
import io.github.ryanwang2333.rw_player.data.WatchProgressRecord
import io.github.ryanwang2333.rw_player.ui.components.RwBadgeTone
import io.github.ryanwang2333.rw_player.ui.components.RwMetaBadge
import io.github.ryanwang2333.rw_player.ui.components.RwTvButton
import io.github.ryanwang2333.rw_player.ui.components.RwTvButtonStyle
import io.github.ryanwang2333.rw_player.ui.components.RwTvChip
import io.github.ryanwang2333.rw_player.ui.components.RwTvListRowSurface
import io.github.ryanwang2333.rw_player.ui.components.RwTvTextField
import io.github.ryanwang2333.rw_player.ui.focus.ProvideRwTvPivotScroll
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import io.github.ryanwang2333.rw_player.ui.home.DesktopPosterCard
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.RwTvRadii
import kotlinx.coroutines.launch

private enum class SearchScope(val label: String) {
    ALL("全部"),
    SERIES("剧集"),
    MOVIE("电影"),
    ANIME("动漫"),
    MUSIC("音乐"),
    REMOTE("网盘搜索"),
}

@Composable
fun SearchScreen(
    catalog: RwCatalog,
    musicTracks: List<MusicTrack>,
    settings: AppSettings,
    openListClient: OpenListClient,
    imageLoader: ImageLoader,
    authToken: String?,
    progressMap: Map<String, WatchProgressRecord>,
    focusSignal: Int,
    onExitLeft: (FocusRequester?) -> Unit,
    onOpenDetail: (CatalogItem) -> Unit,
    onPlayMusicTrack: (MusicTrack) -> Unit,
    onOpenRemoteVideo: (title: String, filePath: String, sizeBytes: Long) -> Unit,
    onOpenRemoteDir: (dirPath: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var activeScope by remember { mutableStateOf(SearchScope.ALL) }
    var remoteEntries by remember { mutableStateOf<List<OpenListEntry>>(emptyList()) }
    var remoteBusy by remember { mutableStateOf(false) }
    var remoteError by remember { mutableStateOf<String?>(null) }

    val searchInputFocus = remember { FocusRequester() }
    val remoteSearchBtnFocus = remember { FocusRequester() }
    val scopeRequesters = remember { SearchScope.entries.associateWith { FocusRequester() } }

    LaunchedEffect(focusSignal) {
        if (focusSignal <= 0) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        runCatching { searchInputFocus.requestFocus() }
    }

    fun triggerRemoteSearch() {
        val kw = query.trim()
        if (kw.isEmpty() || !settings.isConfigured || remoteBusy) return
        remoteBusy = true
        remoteError = null
        scope.launch {
            runCatching {
                openListClient.searchDir(settings, settings.rootPath, kw, perPage = 80)
            }.onSuccess { res ->
                remoteEntries = res.entries
            }.onFailure { err ->
                remoteError = OpenListClient.formatFriendlyError(err)
            }
            remoteBusy = false
        }
    }

    val cleanQuery = query.trim().lowercase()
    val matchedCatalog = remember(catalog, cleanQuery, activeScope) {
        if (activeScope == SearchScope.MUSIC || activeScope == SearchScope.REMOTE) {
            emptyList()
        } else {
            catalog.items.filter { item ->
                val typeOk = when (activeScope) {
                    SearchScope.MOVIE -> item.mediaType == "movie"
                    SearchScope.SERIES -> item.mediaType == "series"
                    SearchScope.ANIME -> item.mediaType == "anime"
                    else -> true
                }
                if (!typeOk) return@filter false
                if (cleanQuery.isEmpty()) return@filter true
                item.title.lowercase().contains(cleanQuery) ||
                    item.originalTitle.lowercase().contains(cleanQuery) ||
                    item.region.lowercase().contains(cleanQuery) ||
                    CatalogViewHelpers.normalizeGenres(item.genres).any { it.lowercase().contains(cleanQuery) }
            }.take(40)
        }
    }

    val matchedMusic = remember(musicTracks, cleanQuery, activeScope) {
        if (activeScope != SearchScope.ALL && activeScope != SearchScope.MUSIC) {
            emptyList()
        } else {
            musicTracks.filter { t ->
                cleanQuery.isEmpty() ||
                    t.title.lowercase().contains(cleanQuery) ||
                    t.fileName.lowercase().contains(cleanQuery)
            }.take(25)
        }
    }

    val columns = CatalogViewHelpers.POSTER_GRID_COLUMNS
    val posterRequesters = remember(matchedCatalog.size) { List(matchedCatalog.size) { FocusRequester() } }
    val musicRequesters = remember(matchedMusic.size) { List(matchedMusic.size) { FocusRequester() } }
    val remoteRequesters = remember(remoteEntries.size) { List(remoteEntries.size) { FocusRequester() } }

    val firstResultFocus = when (activeScope) {
        SearchScope.REMOTE -> remoteRequesters.firstOrNull()
        SearchScope.MUSIC -> musicRequesters.firstOrNull()
        else -> posterRequesters.firstOrNull() ?: musicRequesters.firstOrNull()
    }
    val activeScopeFocus = scopeRequesters[activeScope] ?: scopeRequesters.getValue(SearchScope.ALL)

    ProvideRwTvPivotScroll {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(RwTvColors.Background)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "全局搜索",
                    color = RwTvColors.OnSurface,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                RwMetaBadge(
                    text = if (activeScope == SearchScope.REMOTE) "网盘 ${remoteEntries.size} 项"
                    else "命中 ${matchedCatalog.size + matchedMusic.size} 项",
                    tone = RwBadgeTone.NEUTRAL,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                RwTvTextField(
                    label = "",
                    placeholder = "输入片名、原名、题材、地区或歌曲关键词...",
                    value = query,
                    upTarget = FocusRequester.Cancel,
                    downTarget = activeScopeFocus,
                    onExitLeft = { onExitLeft(searchInputFocus) },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(searchInputFocus),
                    onValueChange = {
                        query = it
                        if (activeScope == SearchScope.REMOTE && it.isNotBlank()) {
                            triggerRemoteSearch()
                        }
                    },
                )
                if (query.isNotBlank()) {
                    RwTvButton(
                        label = "搜网盘",
                        style = RwTvButtonStyle.PRIMARY,
                        modifier = Modifier
                            .focusRequester(remoteSearchBtnFocus)
                            .focusProperties {
                                up = FocusRequester.Cancel
                                down = activeScopeFocus
                            }
                            .rwHorizontalBoundary(isFirst = false, isLast = true),
                        onClick = {
                            activeScope = SearchScope.REMOTE
                            triggerRemoteSearch()
                        },
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SearchScope.entries.forEachIndexed { idx, sc ->
                    val req = scopeRequesters.getValue(sc)
                    RwTvChip(
                        label = sc.label,
                        selected = activeScope == sc,
                        modifier = Modifier
                            .focusRequester(req)
                            .focusProperties {
                                up = searchInputFocus
                                down = firstResultFocus ?: FocusRequester.Cancel
                            }
                            .rwHorizontalBoundary(
                                isFirst = idx == 0,
                                isLast = idx == SearchScope.entries.lastIndex,
                                onExitLeft = { onExitLeft(req) },
                            ),
                        onClick = {
                            activeScope = sc
                            if (sc == SearchScope.REMOTE && query.isNotBlank()) {
                                triggerRemoteSearch()
                            }
                        },
                    )
                }
            }

            if (activeScope == SearchScope.REMOTE) {
                if (remoteBusy) {
                    Text("正在搜索 OpenList 网盘目录...", color = RwTvColors.OnSurfaceVariant, fontSize = 14.sp)
                } else if (!remoteError.isNullOrBlank()) {
                    Text("搜索失败：${remoteError.orEmpty()}", color = RwTvColors.Error, fontSize = 14.sp)
                } else if (remoteEntries.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp)
                            .clip(RoundedCornerShape(RwTvRadii.LG.dp))
                            .background(RwTvColors.SurfaceLow)
                            .border(1.dp, RwTvColors.RimBorder, RoundedCornerShape(RwTvRadii.LG.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (query.isBlank()) "输入关键词后点击「搜网盘」检索全盘文件" else "网盘未搜索到匹配项",
                            color = RwTvColors.TextMuted,
                            fontSize = 14.sp,
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        remoteEntries.forEachIndexed { idx, entry ->
                            val req = remoteRequesters[idx]
                            val fullPath = entry.resolveFullPath(settings.rootPath)
                            RwTvListRowSurface(
                                onClick = {
                                    when {
                                        entry.isDir -> onOpenRemoteDir(fullPath)
                                        entry.isVideo -> onOpenRemoteVideo(entry.name, fullPath, entry.size)
                                        entry.isAudio -> onPlayMusicTrack(
                                            MusicTrack(
                                                title = entry.name.substringBeforeLast('.'),
                                                fileName = entry.name,
                                                filePath = fullPath,
                                                sizeBytes = entry.size,
                                                formatLabel = entry.name.substringAfterLast('.', "AUDIO").uppercase(),
                                            ),
                                        )
                                    }
                                },
                                shape = RoundedCornerShape(RwTvRadii.MD.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .focusRequester(req)
                                    .focusProperties {
                                        up = if (idx == 0) activeScopeFocus else remoteRequesters[idx - 1]
                                        down = if (idx < remoteRequesters.lastIndex) remoteRequesters[idx + 1] else FocusRequester.Cancel
                                    }
                                    .rwHorizontalBoundary(isFirst = true, isLast = true, onExitLeft = { onExitLeft(req) }),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    RwMetaBadge(
                                        text = when {
                                            entry.isDir -> "目录"
                                            entry.isVideo -> "视频"
                                            entry.isAudio -> "音频"
                                            else -> "文件"
                                        },
                                        tone = if (entry.isDir) RwBadgeTone.ACCENT else RwBadgeTone.NEUTRAL,
                                    )
                                    Text(
                                        text = fullPath,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    val sizeStr = CatalogViewHelpers.formatFileSize(entry.size)
                                    if (sizeStr.isNotEmpty()) {
                                        Text(text = sizeStr, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                if (matchedCatalog.isEmpty() && matchedMusic.isEmpty()) {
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
                            text = if (cleanQuery.isEmpty()) "输入关键词开始搜索本地片库与音乐" else "未找到匹配「$query」的本地资源",
                            color = RwTvColors.TextMuted,
                            fontSize = 14.sp,
                        )
                    }
                }

                if (matchedCatalog.isNotEmpty()) {
                    val rowCount = (matchedCatalog.size + columns - 1) / columns
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        for (rowIdx in 0 until rowCount) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                for (colIdx in 0 until columns) {
                                    val idx = rowIdx * columns + colIdx
                                    if (idx < matchedCatalog.size) {
                                        val item = matchedCatalog[idx]
                                        val req = posterRequesters[idx]
                                        val resume = UserLibraryLogic.resolveResumeForItem(item, progressMap)
                                        Box(modifier = Modifier.weight(1f)) {
                                            DesktopPosterCard(
                                                item = item,
                                                posterUrl = catalog.resolveImageUrl(item.poster),
                                                backdropUrl = catalog.resolveImageUrl(item.backdrop ?: item.poster),
                                                imageLoader = imageLoader,
                                                authToken = authToken,
                                                authOriginUrl = catalog.catalogUrl,
                                                progressRatio = resume?.takeIf { it.isResumable }?.progressRatio,
                                                isCompleted = resume?.isCompleted == true,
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
                                                            itemCount = matchedCatalog.size,
                                                            columns = columns,
                                                            direction = dir,
                                                            hasLoadMore = musicRequesters.isNotEmpty(),
                                                        )) {
                                                            is GridNavTarget.Cell -> {
                                                                runCatching { posterRequesters[target.index].requestFocus() }
                                                                true
                                                            }
                                                            GridNavTarget.CategoryBar -> {
                                                                runCatching { activeScopeFocus.requestFocus() }
                                                                true
                                                            }
                                                            GridNavTarget.ExitSidebar -> {
                                                                onExitLeft(req)
                                                                true
                                                            }
                                                            GridNavTarget.LoadMore -> {
                                                                musicRequesters.firstOrNull()?.let { runCatching { it.requestFocus() } }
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

                if (matchedMusic.isNotEmpty()) {
                    Text(
                        text = "音乐匹配（${matchedMusic.size}）",
                        color = RwTvColors.OnSurface,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        matchedMusic.forEachIndexed { idx, track ->
                            val req = musicRequesters[idx]
                            RwTvListRowSurface(
                                onClick = { onPlayMusicTrack(track) },
                                shape = RoundedCornerShape(RwTvRadii.MD.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .focusRequester(req)
                                    .focusProperties {
                                        up = when {
                                            idx > 0 -> musicRequesters[idx - 1]
                                            posterRequesters.isNotEmpty() -> posterRequesters.last()
                                            else -> activeScopeFocus
                                        }
                                        down = if (idx < musicRequesters.lastIndex) musicRequesters[idx + 1] else FocusRequester.Cancel
                                    }
                                    .rwHorizontalBoundary(isFirst = true, isLast = true, onExitLeft = { onExitLeft(req) }),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    RwMetaBadge(text = track.formatLabel, tone = RwBadgeTone.ACCENT)
                                    Text(
                                        text = track.title,
                                        fontSize = 13.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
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
