package io.github.ryanwang2333.rw_player.ui.files

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.data.AppSettings
import io.github.ryanwang2333.rw_player.data.CatalogRepository
import io.github.ryanwang2333.rw_player.data.CatalogViewHelpers
import io.github.ryanwang2333.rw_player.data.FavoriteRecord
import io.github.ryanwang2333.rw_player.data.MusicTrack
import io.github.ryanwang2333.rw_player.data.OpenListClient
import io.github.ryanwang2333.rw_player.data.OpenListEntry
import io.github.ryanwang2333.rw_player.data.WatchProgressRecord
import io.github.ryanwang2333.rw_player.ui.components.RwBadgeTone
import io.github.ryanwang2333.rw_player.ui.components.RwMetaBadge
import io.github.ryanwang2333.rw_player.ui.components.RwTvButton
import io.github.ryanwang2333.rw_player.ui.components.RwTvButtonStyle
import io.github.ryanwang2333.rw_player.ui.components.RwTvListRowSurface
import io.github.ryanwang2333.rw_player.ui.components.RwTvTextField
import io.github.ryanwang2333.rw_player.ui.focus.ProvideRwTvPivotScroll
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.RwTvRadii
import io.github.ryanwang2333.rw_player.ui.theme.tabularTextStyle
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun FileBrowserScreen(
    settings: AppSettings,
    initialPath: String?,
    openListClient: OpenListClient,
    favorites: List<FavoriteRecord>,
    progressMap: Map<String, WatchProgressRecord>,
    focusSignal: Int,
    onExitLeft: (FocusRequester?) -> Unit,
    onTokenRefreshed: (String) -> Unit,
    onPlayVideo: (title: String, filePath: String, sizeBytes: Long, startPosMs: Long, playlistJson: String, playlistIndex: Int) -> Unit,
    onPlayMusicQueue: (tracks: List<MusicTrack>, startIndex: Int) -> Unit,
    onToggleFavoritePath: (path: String, isDir: Boolean, title: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val rootNorm = remember(settings.rootPath) { AppSettings.normalizePath(settings.rootPath) }
    var currentPath by remember(rootNorm, initialPath) {
        mutableStateOf(AppSettings.normalizePath(initialPath?.takeIf { it.isNotBlank() } ?: rootNorm))
    }
    var entries by remember { mutableStateOf<List<OpenListEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var filterQuery by remember { mutableStateOf("") }
    var reloadSignal by remember { mutableIntStateOf(0) }

    val backBtnFocus = remember { FocusRequester() }
    val favDirFocus = remember { FocusRequester() }
    val refreshBtnFocus = remember { FocusRequester() }
    val filterInputFocus = remember { FocusRequester() }

    LaunchedEffect(currentPath, settings.baseUrl, reloadSignal) {
        if (!settings.isConfigured) {
            entries = emptyList()
            errorMsg = "请先在「设置」配置并连接 OpenList 服务器"
            return@LaunchedEffect
        }
        loading = true
        errorMsg = null
        runCatching {
            openListClient.listDir(settings, currentPath, perPage = 200, refresh = reloadSignal > 0)
        }.onSuccess { res ->
            res.refreshedToken?.takeIf { it.isNotBlank() }?.let(onTokenRefreshed)
            entries = res.entries.sortedWith(
                compareByDescending<OpenListEntry> { it.isDir }
                    .thenComparator { a, b -> CatalogViewHelpers.naturalCompare(a.name, b.name) },
            )
        }.onFailure { err ->
            errorMsg = OpenListClient.formatFriendlyError(err)
        }
        loading = false
    }

    val cleanFilter = filterQuery.trim().lowercase()
    val visibleEntries = remember(entries, cleanFilter) {
        if (cleanFilter.isEmpty()) entries
        else entries.filter { it.name.lowercase().contains(cleanFilter) }
    }
    val subNames = remember(entries) {
        entries.filter { !it.isDir && it.isSubtitle }.map { it.name }
    }
    val entryFocusRequesters = remember(currentPath, visibleEntries.size) {
        List(visibleEntries.size) { FocusRequester() }
    }

    LaunchedEffect(focusSignal) {
        if (focusSignal <= 0) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        runCatching { (entryFocusRequesters.firstOrNull() ?: refreshBtnFocus).requestFocus() }
    }

    val isCurrentDirFav = remember(currentPath, favorites) {
        favorites.any { it.normalizedPath == currentPath }
    }
    val canGoUp = currentPath != "/" && currentPath != rootNorm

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
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "文件浏览",
                    color = RwTvColors.OnSurface,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                RwMetaBadge(text = "${visibleEntries.size} 项", tone = RwBadgeTone.NEUTRAL)
                Text(
                    text = currentPath,
                    color = RwTvColors.TextMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (canGoUp) {
                    RwTvButton(
                        label = "↑ 返回上级",
                        style = RwTvButtonStyle.SECONDARY,
                        modifier = Modifier
                            .focusRequester(backBtnFocus)
                            .focusProperties {
                                up = FocusRequester.Cancel
                                down = filterInputFocus
                            }
                            .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = { onExitLeft(backBtnFocus) }),
                        onClick = {
                            val parent = currentPath.substringBeforeLast('/').ifEmpty { "/" }
                            filterQuery = ""
                            currentPath = parent
                        },
                    )
                }
                RwTvButton(
                    label = if (isCurrentDirFav) "♥ 已收藏目录" else "♡ 收藏目录",
                    style = if (isCurrentDirFav) RwTvButtonStyle.PRIMARY else RwTvButtonStyle.SECONDARY,
                    modifier = Modifier
                        .focusRequester(favDirFocus)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = filterInputFocus
                        }
                        .rwHorizontalBoundary(isFirst = !canGoUp, isLast = false, onExitLeft = { onExitLeft(favDirFocus) }),
                    onClick = {
                        onToggleFavoritePath(
                            currentPath,
                            true,
                            currentPath.substringAfterLast('/').ifBlank { "根目录" },
                        )
                    },
                )
                RwTvButton(
                    label = if (loading) "加载中..." else "刷新目录",
                    style = RwTvButtonStyle.SECONDARY,
                    modifier = Modifier
                        .focusRequester(refreshBtnFocus)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = filterInputFocus
                        }
                        .rwHorizontalBoundary(isFirst = false, isLast = true),
                    onClick = { reloadSignal++ },
                )
            }

            RwTvTextField(
                label = "",
                placeholder = "过滤当前目录文件名...",
                value = filterQuery,
                upTarget = if (canGoUp) backBtnFocus else favDirFocus,
                downTarget = entryFocusRequesters.firstOrNull() ?: FocusRequester.Cancel,
                onExitLeft = { onExitLeft(filterInputFocus) },
                modifier = Modifier.focusRequester(filterInputFocus),
                onValueChange = { filterQuery = it },
            )

            if (!errorMsg.isNullOrBlank()) {
                Text(text = errorMsg.orEmpty(), color = RwTvColors.Error, fontSize = 13.sp)
            } else if (visibleEntries.isEmpty() && !loading) {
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
                        text = if (cleanFilter.isEmpty()) "当前目录为空" else "无匹配文件名",
                        color = RwTvColors.TextMuted,
                        fontSize = 14.sp,
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    visibleEntries.forEachIndexed { idx, entry ->
                        val req = entryFocusRequesters[idx]
                        val fullPath = AppSettings.normalizePath(
                            if (currentPath == "/") "/${entry.name}" else "$currentPath/${entry.name}",
                        )
                        val prog = progressMap[fullPath]
                        val hasSub = !entry.isDir && entry.isVideo && subNames.any {
                            CatalogRepository.isSameNameSubtitle(entry.name, it)
                        }
                        val upTarget = if (idx == 0) filterInputFocus else entryFocusRequesters[idx - 1]
                        val downTarget = if (idx < entryFocusRequesters.lastIndex) entryFocusRequesters[idx + 1] else FocusRequester.Cancel

                        RwTvListRowSurface(
                            onClick = {
                                when {
                                    entry.isDir -> {
                                        filterQuery = ""
                                        currentPath = fullPath
                                    }
                                    entry.isVideo -> {
                                        val dirVideos = entries.filter { !it.isDir && it.isVideo }
                                        val plIdx = dirVideos.indexOfFirst { it.name == entry.name }.coerceAtLeast(0)
                                        val plJson = JSONArray().apply {
                                            dirVideos.forEach { v ->
                                                val vPath = AppSettings.normalizePath(
                                                    if (currentPath == "/") "/${v.name}" else "$currentPath/${v.name}",
                                                )
                                                put(
                                                    JSONObject().apply {
                                                        put("title", v.name.substringBeforeLast('.').ifBlank { v.name })
                                                        put("subtitle", currentPath.substringAfterLast('/'))
                                                        put("filePath", vPath)
                                                        put("sizeBytes", v.size)
                                                    },
                                                )
                                            }
                                        }.toString()
                                        val startPos = if (prog != null && prog.isResumable) prog.positionMs else 0L
                                        onPlayVideo(
                                            entry.name.substringBeforeLast('.').ifBlank { entry.name },
                                            fullPath,
                                            entry.size,
                                            startPos,
                                            plJson,
                                            plIdx,
                                        )
                                    }
                                    entry.isAudio -> {
                                        val dirAudios = entries.filter { !it.isDir && it.isAudio }.map { a ->
                                            val aPath = AppSettings.normalizePath(
                                                if (currentPath == "/") "/${a.name}" else "$currentPath/${a.name}",
                                            )
                                            MusicTrack(
                                                title = a.name.substringBeforeLast('.').ifBlank { a.name },
                                                fileName = a.name,
                                                filePath = aPath,
                                                sizeBytes = a.size,
                                                formatLabel = a.name.substringAfterLast('.', "AUDIO").uppercase(),
                                            )
                                        }
                                        val startIdx = dirAudios.indexOfFirst { it.fileName == entry.name }.coerceAtLeast(0)
                                        onPlayMusicQueue(dirAudios, startIdx)
                                    }
                                }
                            },
                            shape = RoundedCornerShape(RwTvRadii.MD.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .focusRequester(req)
                                .focusProperties {
                                    up = upTarget
                                    down = downTarget
                                }
                                .rwHorizontalBoundary(isFirst = true, isLast = true, onExitLeft = { onExitLeft(req) }),
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    RwMetaBadge(
                                        text = when {
                                            entry.isDir -> "目录"
                                            entry.isVideo -> "视频"
                                            entry.isAudio -> "音频"
                                            entry.isSubtitle -> "字幕"
                                            else -> "文件"
                                        },
                                        tone = when {
                                            entry.isDir -> RwBadgeTone.ACCENT
                                            entry.isVideo -> RwBadgeTone.ONLINE
                                            else -> RwBadgeTone.NEUTRAL
                                        },
                                    )
                                    Text(
                                        text = entry.name,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (entry.isDir) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (hasSub) {
                                        RwMetaBadge(text = "CC", tone = RwBadgeTone.HERO)
                                    }
                                    if (prog != null && prog.isCompleted) {
                                        RwMetaBadge(text = "已看完", tone = RwBadgeTone.ONLINE)
                                    }
                                    val sizeStr = if (entry.isDir) "→" else CatalogViewHelpers.formatFileSize(entry.size)
                                    Box(
                                        modifier = Modifier.width(72.dp),
                                        contentAlignment = Alignment.CenterEnd,
                                    ) {
                                        Text(
                                            text = sizeStr,
                                            fontSize = 12.sp,
                                            style = tabularTextStyle(FontWeight.Normal),
                                        )
                                    }
                                }
                                if (prog != null && prog.isResumable) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(2.5.dp)
                                            .background(Color.White.copy(alpha = 0.08f)),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(prog.ratio.coerceIn(0.03f, 1f))
                                                .fillMaxHeight()
                                                .background(RwTvColors.Primary),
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
}
