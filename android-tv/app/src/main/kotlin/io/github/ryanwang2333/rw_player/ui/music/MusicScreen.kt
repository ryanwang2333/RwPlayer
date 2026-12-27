package io.github.ryanwang2333.rw_player.ui.music

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import io.github.ryanwang2333.rw_player.audio.AudioBridge
import io.github.ryanwang2333.rw_player.data.AppSettings
import io.github.ryanwang2333.rw_player.data.CatalogViewHelpers
import io.github.ryanwang2333.rw_player.data.LrcParser
import io.github.ryanwang2333.rw_player.data.MusicSubFolder
import io.github.ryanwang2333.rw_player.data.MusicTrack
import io.github.ryanwang2333.rw_player.data.ParsedLyrics
import io.github.ryanwang2333.rw_player.data.UserLibraryState
import io.github.ryanwang2333.rw_player.ui.components.RwBadgeTone
import io.github.ryanwang2333.rw_player.ui.components.RwMetaBadge
import io.github.ryanwang2333.rw_player.ui.components.RwTvButton
import io.github.ryanwang2333.rw_player.ui.components.RwTvButtonStyle
import io.github.ryanwang2333.rw_player.ui.components.RwTvChip
import io.github.ryanwang2333.rw_player.ui.components.RwTvListRowSurface
import io.github.ryanwang2333.rw_player.ui.focus.ProvideRwTvPivotScroll
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import io.github.ryanwang2333.rw_player.ui.image.RwPosterImage
import io.github.ryanwang2333.rw_player.ui.player.formatPlayerTime
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.RwTvRadii
import io.github.ryanwang2333.rw_player.ui.theme.tabularTextStyle

private enum class MusicViewTab {
    DIRECTORY,
    LIKED,
}

/**
 * 1:1 对齐 Windows 桌面端 `music_page.dart` + `music_player_page.dart` 的无损音乐体验：
 * - 双视图：「网盘目录」（支持子目录懒加载进入与返回上级、识别目录封面）与「我喜欢的音乐」；
 * - 可聚焦拖动进度条（←/→ ±10s）、播控排、播放模式循环（列表/单曲/随机）、红心收藏；
 * - 沉浸歌词与封面详情展开态（LRC 双语高亮自动跟随），播中曲目带 3 柱跳动均衡器动画。
 */
@Composable
fun MusicScreen(
    musicRootPath: String,
    currentDirPath: String,
    folders: List<MusicSubFolder>,
    tracks: List<MusicTrack>,
    likedTracks: List<MusicTrack>,
    likedPaths: Set<String>,
    playMode: String,
    activeQueue: List<MusicTrack>,
    activeTrackIndex: Int,
    folderCoverUrl: String?,
    activeLyrics: ParsedLyrics,
    imageLoader: ImageLoader,
    audioState: AudioBridge.AudioStateSnapshot,
    busy: Boolean,
    focusSignal: Int,
    onExitLeft: (FocusRequester?) -> Unit,
    onNavigateDir: (String) -> Unit,
    onPlayTrackFromList: (tracks: List<MusicTrack>, index: Int) -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevTrack: () -> Unit,
    onNextTrack: () -> Unit,
    onSeekMs: (Long) -> Unit,
    onStop: () -> Unit,
    onCyclePlayMode: () -> Unit,
    onToggleLikeTrack: (MusicTrack) -> Unit,
    onRefresh: () -> Unit,
) {
    var viewTab by remember { mutableStateOf(MusicViewTab.DIRECTORY) }
    var showLyricsPanel by remember { mutableStateOf(false) }

    val displayedTracks = if (viewTab == MusicViewTab.LIKED) likedTracks else tracks
    var loadedLimit by remember(viewTab, currentDirPath, displayedTracks.size) {
        mutableIntStateOf(CatalogViewHelpers.MUSIC_LIST_BATCH_SIZE)
    }
    var pendingFocusIndex by remember { mutableIntStateOf(-1) }

    val pagedSlice = remember(displayedTracks, loadedLimit) {
        CatalogViewHelpers.slicePagedItems(
            items = displayedTracks,
            loadedLimit = loadedLimit,
            minBatchSize = CatalogViewHelpers.MUSIC_LIST_BATCH_SIZE,
        )
    }

    val dirTabFocus = remember { FocusRequester() }
    val likedTabFocus = remember { FocusRequester() }
    val upDirFocus = remember { FocusRequester() }
    val seekBarFocus = remember { FocusRequester() }
    val toggleFocus = remember { FocusRequester() }
    val loadMoreFocus = remember { FocusRequester() }
    val folderRequesters = remember(currentDirPath, folders.size) { List(folders.size) { FocusRequester() } }
    val trackRequesters = remember(viewTab, currentDirPath, pagedSlice.items.size) {
        List(pagedSlice.items.size) { FocusRequester() }
    }
    val pageScroll = rememberScrollState()

    // 根治「加载更多」陈旧闭包丢焦
    LaunchedEffect(pagedSlice.items.size, pendingFocusIndex) {
        if (pendingFocusIndex in trackRequesters.indices) {
            val idx = pendingFocusIndex
            pendingFocusIndex = -1
            withFrameNanos { }
            withFrameNanos { }
            runCatching { trackRequesters[idx].requestFocus() }
        }
    }

    LaunchedEffect(focusSignal) {
        if (focusSignal <= 0) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        runCatching { toggleFocus.requestFocus() }
    }

    val activeTrack = activeQueue.getOrNull(activeTrackIndex)
    val activeNormPath = activeTrack?.let { AppSettings.normalizePath(it.filePath) }
    val activeLiked = activeNormPath != null && activeNormPath in likedPaths
    val progressRatio = if (audioState.durationMs > 0L) {
        (audioState.positionMs.toFloat() / audioState.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    val rootNorm = remember(musicRootPath) {
        AppSettings.normalizePath(musicRootPath.ifBlank { AppSettings.DEFAULT_MUSIC_ROOT_PATH })
    }
    val curNorm = AppSettings.normalizePath(currentDirPath.ifBlank { rootNorm })
    val canGoUp = viewTab == MusicViewTab.DIRECTORY && curNorm != "/" && curNorm != rootNorm

    val modeLabel = when (playMode) {
        UserLibraryState.MUSIC_MODE_REPEAT_ONE -> "单曲循环"
        UserLibraryState.MUSIC_MODE_SHUFFLE -> "随机播放"
        else -> "列表循环"
    }

    ProvideRwTvPivotScroll {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(RwTvColors.Background)
                .verticalScroll(pageScroll)
                .padding(horizontal = 32.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 顶部标题与双视图切换胶囊
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "音乐",
                    color = RwTvColors.OnSurface,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                RwMetaBadge(
                    text = "${displayedTracks.size} 首",
                    tone = RwBadgeTone.NEUTRAL,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Row(
                    modifier = Modifier.focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RwTvChip(
                        label = "网盘目录",
                        selected = viewTab == MusicViewTab.DIRECTORY,
                        modifier = Modifier
                            .focusRequester(dirTabFocus)
                            .focusProperties {
                                up = FocusRequester.Cancel
                                down = seekBarFocus
                            }
                            .rwHorizontalBoundary(
                                isFirst = true,
                                isLast = false,
                                onExitLeft = { onExitLeft(dirTabFocus) },
                            ),
                        onClick = { viewTab = MusicViewTab.DIRECTORY },
                    )
                    RwTvChip(
                        label = "我喜欢的音乐 (${likedTracks.size})",
                        selected = viewTab == MusicViewTab.LIKED,
                        modifier = Modifier
                            .focusRequester(likedTabFocus)
                            .focusProperties {
                                up = FocusRequester.Cancel
                                down = seekBarFocus
                            }
                            .rwHorizontalBoundary(isFirst = false, isLast = !canGoUp),
                        onClick = { viewTab = MusicViewTab.LIKED },
                    )
                    if (canGoUp) {
                        RwTvChip(
                            label = "↑ 返回上级",
                            selected = false,
                            modifier = Modifier
                                .focusRequester(upDirFocus)
                                .focusProperties {
                                    up = FocusRequester.Cancel
                                    down = seekBarFocus
                                }
                                .rwHorizontalBoundary(isFirst = false, isLast = true),
                            onClick = {
                                val parent = curNorm.substringBeforeLast('/').ifEmpty { rootNorm }
                                onNavigateDir(parent)
                            },
                        )
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = if (viewTab == MusicViewTab.LIKED) "红心歌单" else curNorm,
                    color = RwTvColors.TextMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // 错误提示横幅
            if (!audioState.lastErrorMessage.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(RwTvColors.ErrorStrong.copy(alpha = 0.16f))
                        .border(1.dp, RwTvColors.ErrorStrong.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "播放异常：${audioState.lastErrorMessage}",
                        color = RwTvColors.Error,
                        fontSize = 12.5.sp,
                    )
                }
            }

            // 顶部极简播控台（含专辑封面 + 可聚焦拖动进度条 + 播放模式/红心/歌词切换）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(RwTvRadii.LG.dp))
                    .background(RwTvColors.SurfaceLow)
                    .border(1.dp, RwTvColors.RimBorder, RoundedCornerShape(RwTvRadii.LG.dp))
                    .padding(horizontal = 22.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!folderCoverUrl.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, RwTvColors.RimBorderStrong, RoundedCornerShape(10.dp)),
                        ) {
                            RwPosterImage(
                                url = folderCoverUrl,
                                title = activeTrack?.title ?: curNorm.substringAfterLast('/'),
                                imageLoader = imageLoader,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = activeTrack?.title ?: "选择曲目开始无损播放",
                            color = RwTvColors.OnSurface,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (audioState.isBuffering) {
                                RwMetaBadge("缓冲中", RwBadgeTone.FILLING)
                            }
                            val fmtText = activeTrack?.formatLabel
                                ?: audioState.codec.substringAfter('/').uppercase().takeIf { it.isNotBlank() }
                            if (!fmtText.isNullOrBlank()) {
                                RwMetaBadge(fmtText, RwBadgeTone.ACCENT)
                            }
                            if (audioState.sampleRate > 0) {
                                val khz = if (audioState.sampleRate % 1000 == 0) {
                                    "${audioState.sampleRate / 1000} kHz"
                                } else {
                                    "${"%.1f".format(audioState.sampleRate / 1000.0)} kHz"
                                }
                                RwMetaBadge(khz, RwBadgeTone.NEUTRAL)
                            }
                            if (audioState.bitDepth > 0) {
                                RwMetaBadge("${audioState.bitDepth}-bit", RwBadgeTone.ONLINE)
                            }
                        }
                    }

                    Text(
                        text = "${formatPlayerTime(audioState.positionMs)} / ${formatPlayerTime(audioState.durationMs)}",
                        color = RwTvColors.OnSurfaceVariant,
                        fontSize = 13.sp,
                        style = tabularTextStyle(FontWeight.Medium),
                    )
                }

                // 可聚焦进度条（←/→ 快退/快进 10 秒）
                var seekFocused by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .focusRequester(seekBarFocus)
                        .onFocusChanged { seekFocused = it.isFocused }
                        .focusProperties {
                            up = dirTabFocus
                            down = toggleFocus
                            right = FocusRequester.Cancel
                        }
                        .onPreviewKeyEvent { ev ->
                            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (ev.key) {
                                Key.DirectionLeft -> {
                                    if (audioState.durationMs > 0L) {
                                        onSeekMs((audioState.positionMs - 10_000L).coerceAtLeast(0L))
                                    } else {
                                        onExitLeft(seekBarFocus)
                                    }
                                    true
                                }
                                Key.DirectionRight -> {
                                    if (audioState.durationMs > 0L) {
                                        onSeekMs((audioState.positionMs + 10_000L).coerceAtMost(audioState.durationMs))
                                    }
                                    true
                                }
                                else -> false
                            }
                        }
                        .focusable(),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp),
                    ) {
                        val y = size.height / 2f
                        val h = if (seekFocused) 5.dp.toPx() else 3.dp.toPx()
                        drawLine(
                            color = Color.White.copy(alpha = 0.14f),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = h,
                            cap = StrokeCap.Round,
                        )
                        drawLine(
                            color = if (seekFocused) Color.White else RwTvColors.Primary,
                            start = Offset(0f, y),
                            end = Offset(size.width * progressRatio, y),
                            strokeWidth = h,
                            cap = StrokeCap.Round,
                        )
                        if (seekFocused) {
                            drawCircle(
                                color = Color.White,
                                radius = 6.dp.toPx(),
                                center = Offset(size.width * progressRatio, y),
                            )
                        }
                    }
                }

                val firstListFocus = when {
                    viewTab == MusicViewTab.DIRECTORY && folderRequesters.isNotEmpty() -> folderRequesters.first()
                    trackRequesters.isNotEmpty() -> trackRequesters.first()
                    else -> FocusRequester.Cancel
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusGroup()
                        .focusProperties { down = firstListFocus },
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RwTvButton(
                        label = if (audioState.isPlaying) "暂停" else "播放",
                        style = RwTvButtonStyle.PRIMARY,
                        modifier = Modifier
                            .focusRequester(toggleFocus)
                            .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = { onExitLeft(toggleFocus) }),
                        onClick = {
                            if (activeTrack == null && displayedTracks.isNotEmpty()) {
                                onPlayTrackFromList(displayedTracks, 0)
                            } else {
                                onTogglePlayPause()
                            }
                        },
                    )
                    RwTvButton(label = "上一首", style = RwTvButtonStyle.SECONDARY, onClick = onPrevTrack)
                    RwTvButton(label = "下一首", style = RwTvButtonStyle.SECONDARY, onClick = onNextTrack)
                    RwTvButton(label = "停止", style = RwTvButtonStyle.SECONDARY, onClick = onStop)
                    RwTvButton(label = modeLabel, style = RwTvButtonStyle.SECONDARY, onClick = onCyclePlayMode)
                    if (activeTrack != null) {
                        RwTvButton(
                            label = if (activeLiked) "♥ 已喜欢" else "♡ 喜欢",
                            style = if (activeLiked) RwTvButtonStyle.PRIMARY else RwTvButtonStyle.SECONDARY,
                            onClick = { onToggleLikeTrack(activeTrack) },
                        )
                    }
                    RwTvButton(
                        label = if (showLyricsPanel) "收起歌词" else "歌词",
                        style = if (showLyricsPanel) RwTvButtonStyle.PRIMARY else RwTvButtonStyle.SECONDARY,
                        onClick = { showLyricsPanel = !showLyricsPanel },
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    RwTvButton(
                        label = if (busy) "刷新中..." else "刷新",
                        style = RwTvButtonStyle.SECONDARY,
                        modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                        onClick = onRefresh,
                    )
                }
            }

            // 展开歌词与专辑氛围面板（对标桌面端 music_player_page.dart）
            AnimatedVisibility(
                visible = showLyricsPanel,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(150)),
            ) {
                LyricsDetailPanel(
                    activeTrack = activeTrack,
                    coverUrl = folderCoverUrl,
                    imageLoader = imageLoader,
                    lyrics = activeLyrics,
                    positionMs = audioState.positionMs,
                )
            }

            // 子目录列表（仅网盘目录视图）
            if (viewTab == MusicViewTab.DIRECTORY && folders.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "子目录（${folders.size}）",
                        color = RwTvColors.OnSurfaceVariant,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    folders.forEachIndexed { idx, folder ->
                        val req = folderRequesters[idx]
                        val upTarget = if (idx == 0) toggleFocus else folderRequesters[idx - 1]
                        val downTarget = when {
                            idx < folderRequesters.lastIndex -> folderRequesters[idx + 1]
                            trackRequesters.isNotEmpty() -> trackRequesters.first()
                            else -> FocusRequester.Cancel
                        }
                        RwTvListRowSurface(
                            onClick = { onNavigateDir(folder.fullPath) },
                            shape = RoundedCornerShape(RwTvRadii.MD.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .focusRequester(req)
                                .focusProperties {
                                    up = upTarget
                                    down = downTarget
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
                                RwMetaBadge(text = "文件夹", tone = RwBadgeTone.ACCENT)
                                Text(
                                    text = folder.name,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(text = "→", fontSize = 13.sp)
                            }
                        }
                    }
                }
            }

            if (displayedTracks.isEmpty() && (viewTab == MusicViewTab.LIKED || folders.isEmpty())) {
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
                        text = if (viewTab == MusicViewTab.LIKED) "暂无红心喜欢的歌曲" else "当前目录暂无可播音频文件",
                        color = RwTvColors.TextMuted,
                        fontSize = 14.sp,
                    )
                }
            } else if (pagedSlice.items.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    pagedSlice.items.forEachIndexed { idx, track ->
                        val trackNorm = AppSettings.normalizePath(track.filePath)
                        val isCurrent = activeNormPath != null && trackNorm == activeNormPath
                        val isLiked = trackNorm in likedPaths
                        val trackFocus = trackRequesters[idx]
                        val upTarget = when {
                            idx > 0 -> trackRequesters[idx - 1]
                            viewTab == MusicViewTab.DIRECTORY && folderRequesters.isNotEmpty() -> folderRequesters.last()
                            else -> toggleFocus
                        }
                        val downTarget = when {
                            idx < trackRequesters.lastIndex -> trackRequesters[idx + 1]
                            pagedSlice.hasMore -> loadMoreFocus
                            else -> FocusRequester.Cancel
                        }

                        RwTvListRowSurface(
                            onClick = { onPlayTrackFromList(displayedTracks, idx) },
                            selected = isCurrent,
                            shape = RoundedCornerShape(RwTvRadii.MD.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .focusRequester(trackFocus)
                                .focusProperties {
                                    up = upTarget
                                    down = downTarget
                                }
                                .rwHorizontalBoundary(isFirst = true, isLast = true, onExitLeft = { onExitLeft(trackFocus) }),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier.width(28.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (isCurrent && audioState.isPlaying) {
                                        PlayingEqualizerBars()
                                    } else {
                                        Text(
                                            text = (idx + 1).toString().padStart(2, '0'),
                                            fontSize = 12.sp,
                                            style = tabularTextStyle(if (isCurrent) FontWeight.SemiBold else FontWeight.Normal),
                                        )
                                    }
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = track.title,
                                        fontSize = 14.sp,
                                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val parent = track.filePath.substringBeforeLast('/').ifBlank { "/" }
                                    Text(
                                        text = parent,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                if (isLiked) {
                                    Text(text = "♥", color = RwTvColors.ErrorStrong, fontSize = 13.sp)
                                }
                                if (!track.lrcPath.isNullOrBlank()) {
                                    RwMetaBadge(text = "LRC", tone = RwBadgeTone.HERO)
                                }
                                RwMetaBadge(
                                    text = track.formatLabel,
                                    tone = if (isCurrent) RwBadgeTone.ACCENT else RwBadgeTone.NEUTRAL,
                                )

                                val sizeStr = CatalogViewHelpers.formatFileSize(track.sizeBytes)
                                Box(
                                    modifier = Modifier.width(68.dp),
                                    contentAlignment = Alignment.CenterEnd,
                                ) {
                                    Text(
                                        text = sizeStr.ifEmpty { "-" },
                                        fontSize = 12.sp,
                                        style = tabularTextStyle(FontWeight.Normal),
                                    )
                                }
                            }
                        }
                    }
                }

                if (pagedSlice.hasMore) {
                    val lastTrackReq = trackRequesters.lastOrNull() ?: toggleFocus
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, bottom = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        RwTvButton(
                            label = "加载更多（剩余 ${pagedSlice.remainingCount} 首）",
                            style = RwTvButtonStyle.SECONDARY,
                            modifier = Modifier
                                .focusRequester(loadMoreFocus)
                                .focusProperties { up = lastTrackReq }
                                .onPreviewKeyEvent { ev ->
                                    if (ev.type == KeyEventType.KeyDown) {
                                        when (ev.key) {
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
                                pendingFocusIndex = pagedSlice.items.size
                                loadedLimit += CatalogViewHelpers.MUSIC_LIST_BATCH_SIZE
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsDetailPanel(
    activeTrack: MusicTrack?,
    coverUrl: String?,
    imageLoader: ImageLoader,
    lyrics: ParsedLyrics,
    positionMs: Long,
) {
    val activeIdx = remember(lyrics, positionMs) {
        if (lyrics.isSynced) LrcParser.findActiveIndex(lyrics.lines, positionMs) else -1
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(230.dp)
            .clip(RoundedCornerShape(RwTvRadii.LG.dp))
            .background(RwTvColors.CinemaStageBg)
            .border(1.dp, RwTvColors.RimBorder, RoundedCornerShape(RwTvRadii.LG.dp))
            .padding(20.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, RwTvColors.RimBorderStrong, RoundedCornerShape(12.dp)),
        ) {
            RwPosterImage(
                url = coverUrl,
                title = activeTrack?.title ?: "RwPlayer 音乐",
                imageLoader = imageLoader,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.Center,
        ) {
            if (lyrics.isEmpty) {
                Text(
                    text = if (activeTrack == null) "尚未播放曲目" else "未检测到同目录 .lrc 同步歌词",
                    color = RwTvColors.TextMuted,
                    fontSize = 15.sp,
                )
            } else {
                val startIdx = (activeIdx - 2).coerceAtLeast(0)
                val endIdx = (startIdx + 5).coerceAtMost(lyrics.lines.size)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (i in startIdx until endIdx) {
                        val line = lyrics.lines[i]
                        val isCur = i == activeIdx
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = line.text,
                                color = if (isCur) Color.White else RwTvColors.TextMuted,
                                fontSize = if (isCur) 18.sp else 14.sp,
                                fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!line.translation.isNullOrBlank()) {
                                Text(
                                    text = line.translation,
                                    color = if (isCur) RwTvColors.Primary else RwTvColors.TextMuted.copy(alpha = 0.7f),
                                    fontSize = if (isCur) 13.sp else 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayingEqualizerBars() {
    val inf = rememberInfiniteTransition(label = "eqBars")
    val b1 by inf.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(tween(380, easing = LinearEasing), RepeatMode.Reverse),
        label = "b1",
    )
    val b2 by inf.animateFloat(
        initialValue = 0.85f,
        targetValue = 0.20f,
        animationSpec = infiniteRepeatable(tween(460, easing = LinearEasing), RepeatMode.Reverse),
        label = "b2",
    )
    val b3 by inf.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.90f,
        animationSpec = infiniteRepeatable(tween(320, easing = LinearEasing), RepeatMode.Reverse),
        label = "b3",
    )
    Canvas(modifier = Modifier.size(16.dp)) {
        val barW = size.width * 0.22f
        val gap = (size.width - barW * 3) / 2f
        val ratios = listOf(b1, b2, b3)
        ratios.forEachIndexed { idx, r ->
            val bh = size.height * r
            val x = idx * (barW + gap)
            drawRoundRect(
                color = RwTvColors.Primary,
                topLeft = Offset(x, size.height - bh),
                size = Size(barW, bh),
                cornerRadius = CornerRadius(2f, 2f),
            )
        }
    }
}
