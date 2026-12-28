package io.github.ryanwang2333.rw_player

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.ImageLoader
import io.github.ryanwang2333.rw_player.audio.AudioBridge
import io.github.ryanwang2333.rw_player.data.AppSettings
import io.github.ryanwang2333.rw_player.data.CatalogEpisode
import io.github.ryanwang2333.rw_player.data.CatalogItem
import io.github.ryanwang2333.rw_player.data.CatalogRepository
import io.github.ryanwang2333.rw_player.data.CatalogSeason
import io.github.ryanwang2333.rw_player.data.CatalogSourceKind
import io.github.ryanwang2333.rw_player.data.CatalogViewHelpers
import io.github.ryanwang2333.rw_player.data.LrcParser
import io.github.ryanwang2333.rw_player.data.MusicSubFolder
import io.github.ryanwang2333.rw_player.data.MusicTrack
import io.github.ryanwang2333.rw_player.data.OpenListClient
import io.github.ryanwang2333.rw_player.data.ParsedLyrics
import io.github.ryanwang2333.rw_player.data.ProxySessionCoordinator
import io.github.ryanwang2333.rw_player.data.RwCatalog
import io.github.ryanwang2333.rw_player.data.SettingsRepository
import io.github.ryanwang2333.rw_player.data.UserLibraryLogic
import io.github.ryanwang2333.rw_player.data.UserLibraryRepository
import io.github.ryanwang2333.rw_player.data.UserLibraryState
import io.github.ryanwang2333.rw_player.device.TvCapabilityProbe
import io.github.ryanwang2333.rw_player.external.ExternalPlayerLauncher
import io.github.ryanwang2333.rw_player.player.AfrController
import io.github.ryanwang2333.rw_player.player.PlayerActivity
import io.github.ryanwang2333.rw_player.player.PlayerBridge
import io.github.ryanwang2333.rw_player.proxy.CoreProxyNative
import io.github.ryanwang2333.rw_player.proxy.ProxyKeepAliveService
import io.github.ryanwang2333.rw_player.ui.components.DoubleBackExitTracker
import io.github.ryanwang2333.rw_player.ui.components.RwFloatingHintPill
import io.github.ryanwang2333.rw_player.ui.detail.MediaDetailScreen
import io.github.ryanwang2333.rw_player.ui.favorites.FavoritesScreen
import io.github.ryanwang2333.rw_player.ui.files.FileBrowserScreen
import io.github.ryanwang2333.rw_player.ui.history.HistoryScreen
import io.github.ryanwang2333.rw_player.ui.home.HomeMoviesScreen
import io.github.ryanwang2333.rw_player.ui.image.RwImageLoader
import io.github.ryanwang2333.rw_player.ui.music.MusicScreen
import io.github.ryanwang2333.rw_player.ui.navigation.RwTvSidebar
import io.github.ryanwang2333.rw_player.ui.navigation.TvNavTab
import io.github.ryanwang2333.rw_player.ui.search.SearchScreen
import io.github.ryanwang2333.rw_player.ui.settings.DiagnosticsScreen
import io.github.ryanwang2333.rw_player.ui.settings.SettingsScreen
import io.github.ryanwang2333.rw_player.ui.theme.RwPlayerCinemaTheme
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private data class PendingExternalSession(
        val mediaPath: String,
        val title: String,
        val subtitle: String,
    )

    private var pendingExternal: PendingExternalSession? = null

    private val notificationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    private val externalPlayerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { res ->
        ProxyKeepAliveService.stop(this)
        val pending = pendingExternal
        pendingExternal = null
        val parsed = ExternalPlayerLauncher.parseExternalPlayerResult(res.data)
        if (parsed != null) {
            val mediaPath = pending?.mediaPath ?: "external"
            if (pending != null) {
                userLibraryRepository.saveWatchProgress(
                    filePath = pending.mediaPath,
                    title = pending.title,
                    subtitle = pending.subtitle,
                    positionMs = parsed.positionMs,
                    durationMs = parsed.durationMs,
                    forceCompleted = parsed.completed,
                )
            }
            PlayerBridge.emitClosed(
                mediaPath = mediaPath,
                positionMs = parsed.positionMs,
                durationMs = parsed.durationMs,
                reason = if (parsed.completed) "external_completed" else "external_return",
            )
        } else {
            PlayerBridge.emitWarning(
                pending?.mediaPath ?: "external",
                "外部播放器返回（resultCode=${res.resultCode}，无有效进度）",
            )
        }
    }

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var userLibraryRepository: UserLibraryRepository
    private lateinit var openListClient: OpenListClient
    private lateinit var catalogRepository: CatalogRepository
    private lateinit var proxyCoordinator: ProxySessionCoordinator
    private lateinit var imageLoader: ImageLoader

    @Volatile
    private var currentCacheTierOverride: String = AppSettings.CACHE_TIER_AUTO

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hideSystemBars()
        AudioBridge.attachContext(this)
        requestNotificationPermissionIfNeeded()

        val probeData = runCatching { TvCapabilityProbe.probe(this) }.getOrDefault(emptyMap())
        val memoryTier = (probeData["memoryTier"] as? String)?.lowercase().orEmpty()
            .ifEmpty { "standard" }

        settingsRepository = SettingsRepository(this)
        userLibraryRepository = UserLibraryRepository(this)
        openListClient = OpenListClient()
        catalogRepository = CatalogRepository(openListClient, context = this)
        proxyCoordinator = ProxySessionCoordinator(openListClient)
        imageLoader = RwImageLoader.getOrCreate(
            context = this,
            memoryTier = memoryTier,
            okHttpClient = openListClient.httpClient,
        )

        val initialSettings = settingsRepository.load()
        val initialCachedCatalog = catalogRepository.loadCachedCatalog()
        currentCacheTierOverride = initialSettings.cacheTierOverride
        io.github.ryanwang2333.rw_player.player.SubtitleAssController.prewarmFontsAsync(
            this,
            AppSettings.resolveEffectiveMemoryTier(memoryTier, currentCacheTierOverride),
        )

        setContent {
            RwPlayerCinemaTheme {
                RwTvAppShell(
                    initialSettings = initialSettings,
                    initialCachedCatalog = initialCachedCatalog?.catalog ?: RwCatalog(),
                    probeData = probeData,
                    probedMemoryTier = memoryTier,
                    onCacheTierOverrideChanged = { nextOverride ->
                        currentCacheTierOverride = nextOverride
                    },
                    settingsRepository = settingsRepository,
                    userLibraryRepository = userLibraryRepository,
                    openListClient = openListClient,
                    catalogRepository = catalogRepository,
                    proxyCoordinator = proxyCoordinator,
                    imageLoader = imageLoader,
                    onLaunchPlayer = { videoUrl, title, subtitle, mediaPath, subJson, startPosMs, afrMode, hdrMode, playlistJson, playlistIndex ->
                        if (AudioBridge.state.value.isPlaying) {
                            AudioBridge.pause()
                        }
                        val effectiveTier = AppSettings.resolveEffectiveMemoryTier(
                            memoryTier,
                            currentCacheTierOverride,
                        )
                        launchNativePlayer(
                            videoUrl = videoUrl,
                            title = title,
                            subtitle = subtitle,
                            mediaPath = mediaPath,
                            externalSubtitlesJson = subJson,
                            startPositionMs = startPosMs,
                            memoryTier = effectiveTier,
                            afrMode = afrMode,
                            hdrMode = hdrMode,
                            playlistJson = playlistJson,
                            playlistIndex = playlistIndex,
                        )
                    },
                    onLaunchExternal = { videoUrl, title, fileName, mediaPath, subtitle, startPosMs, preferredPkg ->
                        if (AudioBridge.state.value.isPlaying) {
                            AudioBridge.pause()
                        }
                        val intent = ExternalPlayerLauncher.prepareLaunchIntent(
                            context = this,
                            url = videoUrl,
                            title = title,
                            fileName = fileName,
                            startPositionMs = startPosMs,
                            preferredPackage = preferredPkg,
                        ) ?: return@RwTvAppShell false

                        pendingExternal = PendingExternalSession(
                            mediaPath = mediaPath,
                            title = title,
                            subtitle = subtitle,
                        )
                        ProxyKeepAliveService.start(this)
                        runCatching {
                            externalPlayerLauncher.launch(intent)
                            true
                        }.getOrElse {
                            pendingExternal = null
                            ProxyKeepAliveService.stop(this)
                            false
                        }
                    },
                    onExitApp = { finish() },
                )
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                runCatching { notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            }
        }
    }

    private fun launchNativePlayer(
        videoUrl: String,
        title: String,
        subtitle: String,
        mediaPath: String,
        externalSubtitlesJson: String,
        startPositionMs: Long,
        memoryTier: String,
        afrMode: String,
        hdrMode: String,
        playlistJson: String,
        playlistIndex: Int,
    ) {
        val cleanUrl = videoUrl.trim()
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_URL, cleanUrl)
            putExtra(PlayerActivity.EXTRA_TITLE, title.ifBlank { "RwPlayer TV" })
            if (subtitle.isNotBlank()) putExtra(PlayerActivity.EXTRA_SUBTITLE, subtitle)
            putExtra(PlayerActivity.EXTRA_MEDIA_PATH, mediaPath.ifBlank { cleanUrl })
            putExtra(PlayerActivity.EXTRA_MEMORY_TIER, memoryTier)
            putExtra(PlayerActivity.EXTRA_HDR_MODE, hdrMode.ifBlank { "auto" })
            putExtra(PlayerActivity.EXTRA_AFR_MODE, afrMode.ifBlank { AfrController.MODE_SEAMLESS })
            putExtra(PlayerActivity.EXTRA_START_POSITION_MS, startPositionMs.coerceAtLeast(0L))
            if (externalSubtitlesJson.isNotBlank()) {
                putExtra(PlayerActivity.EXTRA_EXTERNAL_SUBTITLES_JSON, externalSubtitlesJson)
            }
            if (playlistJson.isNotBlank()) {
                putExtra(PlayerActivity.EXTRA_PLAYLIST_JSON, playlistJson)
                putExtra(PlayerActivity.EXTRA_PLAYLIST_INDEX, playlistIndex)
            }
        }
        runCatching { startActivity(intent) }.onFailure { err ->
            PlayerBridge.emitError(
                mediaPath.ifBlank { cleanUrl },
                err.javaClass.simpleName,
                "启动 PlayerActivity 失败: ${err.message.orEmpty()}",
            )
        }
    }
}

@Composable
private fun RwTvAppShell(
    initialSettings: AppSettings,
    initialCachedCatalog: RwCatalog,
    probeData: Map<String, Any>,
    probedMemoryTier: String,
    onCacheTierOverrideChanged: (String) -> Unit,
    settingsRepository: SettingsRepository,
    userLibraryRepository: UserLibraryRepository,
    openListClient: OpenListClient,
    catalogRepository: CatalogRepository,
    proxyCoordinator: ProxySessionCoordinator,
    imageLoader: ImageLoader,
    onLaunchPlayer: (
        url: String,
        title: String,
        subtitle: String,
        mediaPath: String,
        subJson: String,
        startPosMs: Long,
        afrMode: String,
        hdrMode: String,
        playlistJson: String,
        playlistIndex: Int,
    ) -> Unit,
    onLaunchExternal: (
        url: String,
        title: String,
        fileName: String,
        mediaPath: String,
        subtitle: String,
        startPosMs: Long,
        preferredPkg: String,
    ) -> Boolean,
    onExitApp: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val proxyState by CoreProxyNative.state.collectAsState()
    val audioState by AudioBridge.state.collectAsState()
    val playerState by PlayerBridge.state.collectAsState()
    val userLibrary by userLibraryRepository.state.collectAsState()

    var currentTab by remember {
        mutableStateOf(
            when {
                initialCachedCatalog.items.isNotEmpty() -> TvNavTab.SERIES
                initialSettings.isConfigured -> TvNavTab.SERIES
                else -> TvNavTab.SETTINGS
            },
        )
    }
    var savedSettings by remember { mutableStateOf(initialSettings) }
    val memoryTier = AppSettings.resolveEffectiveMemoryTier(probedMemoryTier, savedSettings.cacheTierOverride)
    LaunchedEffect(savedSettings.cacheTierOverride) {
        onCacheTierOverrideChanged(savedSettings.cacheTierOverride)
    }
    var catalog by remember { mutableStateOf(initialCachedCatalog) }

    var musicCurrentDir by remember { mutableStateOf(initialSettings.musicRootPath) }
    var musicFolders by remember { mutableStateOf<List<MusicSubFolder>>(emptyList()) }
    var musicTracks by remember { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var musicFolderCoverUrl by remember { mutableStateOf<String?>(null) }
    var activeMusicQueue by remember { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var activeMusicLyrics by remember { mutableStateOf(ParsedLyrics.EMPTY) }

    var detailItem by remember { mutableStateOf<CatalogItem?>(null) }
    var fileBrowserTargetDir by remember { mutableStateOf<String?>(null) }
    var cacheSizeBytes by remember { mutableLongStateOf(0L) }

    var connectStatusMsg by remember { mutableStateOf("尚未连接服务器") }
    var connectStatusOk by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var contentFocusSignal by remember { mutableIntStateOf(0) }
    var detailCloseSignal by remember { mutableIntStateOf(0) }
    var exitHintFocusRestoreSignal by remember { mutableIntStateOf(0) }
    var sidebarReturnRequester by remember { mutableStateOf<FocusRequester?>(null) }

    val sidebarRequesters = remember { TvNavTab.entries.associateWith { FocusRequester() } }
    val refreshFocusRequester = remember { FocusRequester() }
    val exitTracker = remember { DoubleBackExitTracker(windowMs = 2_000L) }
    var hintMessage by remember { mutableStateOf("") }
    var showHint by remember { mutableStateOf(false) }
    var hideHintJob by remember { mutableStateOf<Job?>(null) }

    fun displayHint(msg: String, durationMs: Long = 2_000L) {
        hintMessage = msg
        showHint = true
        hideHintJob?.cancel()
        hideHintJob = scope.launch {
            delay(durationMs)
            showHint = false
        }
    }

    fun refreshCacheSize() {
        scope.launch(Dispatchers.IO) {
            val total = RwImageLoader.calculateDiskCacheSizeBytes(context) + catalogRepository.diskCacheSizeBytes()
            withContext(Dispatchers.Main) { cacheSizeBytes = total }
        }
    }

    fun focusSidebarCurrent(fromRequester: FocusRequester? = null) {
        sidebarReturnRequester = fromRequester
        runCatching { sidebarRequesters[currentTab]?.requestFocus() }
    }

    fun focusCurrentContent(clearReturnAnchor: Boolean = true) {
        if (clearReturnAnchor) {
            sidebarReturnRequester = null
            contentFocusSignal++
        } else {
            val anchor = sidebarReturnRequester
            sidebarReturnRequester = null
            val restored = anchor != null && runCatching { anchor.requestFocus() }.isSuccess
            if (!restored) {
                contentFocusSignal++
            }
        }
    }

    // 同步音乐播放模式到 AudioBridge
    LaunchedEffect(userLibrary.musicPlayMode) {
        when (userLibrary.musicPlayMode) {
            UserLibraryState.MUSIC_MODE_REPEAT_ONE -> {
                AudioBridge.setShuffleMode(false)
                AudioBridge.setRepeatMode("one")
            }
            UserLibraryState.MUSIC_MODE_SHUFFLE -> {
                AudioBridge.setRepeatMode("all")
                AudioBridge.setShuffleMode(true)
            }
            else -> {
                AudioBridge.setShuffleMode(false)
                AudioBridge.setRepeatMode("all")
            }
        }
    }

    // 监听播放器事件：自动记录进度（节流：仅 closed/ended 或每 ~5s 落盘）
    LaunchedEffect(Unit) {
        var lastSavedTickMs = 0L
        PlayerBridge.events.collect { ev ->
            val path = ev.mediaPath.trim()
            if (path.isBlank() || path == "core-proxy" || path == "openlist" || path == "external") return@collect
            when (ev.type) {
                "closed" -> {
                    if (ev.durationMs > 0L) {
                        val matchedItem = catalog.items.firstOrNull { item ->
                            item.filePath?.let(AppSettings::normalizePath) == AppSettings.normalizePath(path) ||
                                item.allEpisodes.any { it.normalizedPath == AppSettings.normalizePath(path) }
                        }
                        userLibraryRepository.saveWatchProgress(
                            filePath = path,
                            title = matchedItem?.title ?: path.substringAfterLast('/'),
                            mediaType = matchedItem?.mediaType ?: "movie",
                            catalogItemId = matchedItem?.id,
                            positionMs = ev.positionMs,
                            durationMs = ev.durationMs,
                            forceCompleted = UserLibraryLogic.isCompleted(ev.positionMs, ev.durationMs),
                        )
                    }
                }
                "state" -> {
                    if (ev.state == "ended" && ev.durationMs > 0L) {
                        userLibraryRepository.saveWatchProgress(
                            filePath = path,
                            title = path.substringAfterLast('/'),
                            positionMs = ev.durationMs,
                            durationMs = ev.durationMs,
                            forceCompleted = true,
                        )
                    }
                }
                "progress" -> {
                    val now = SystemClock.elapsedRealtime()
                    if (ev.durationMs > 0L && now - lastSavedTickMs >= 5_000L) {
                        lastSavedTickMs = now
                        userLibraryRepository.saveWatchProgress(
                            filePath = path,
                            title = path.substringAfterLast('/'),
                            positionMs = ev.positionMs,
                            durationMs = ev.durationMs,
                        )
                    }
                }
            }
        }
    }

    // 当切歌时异步加载同目录 .lrc 歌词
    LaunchedEffect(audioState.currentIndex, activeMusicQueue) {
        val track = activeMusicQueue.getOrNull(audioState.currentIndex)
        val lrcPath = track?.lrcPath
        if (lrcPath.isNullOrBlank()) {
            activeMusicLyrics = ParsedLyrics.EMPTY
        } else {
            val lrcUrl = proxyCoordinator.registerStreamUrl(
                memoryTier = memoryTier,
                settings = savedSettings,
                filePath = lrcPath,
                fileName = lrcPath.substringAfterLast('/'),
            ).getOrNull()
            val text = if (lrcUrl != null) catalogRepository.fetchTextFromProxyUrl(lrcUrl) else null
            activeMusicLyrics = if (!text.isNullOrBlank()) LrcParser.parse(text) else ParsedLyrics.EMPTY
        }
    }

    suspend fun loadMusicDirectory(dirPath: String) {
        val musicRes = catalogRepository.loadMusicDirectory(savedSettings, dirPath)
        musicRes.getOrNull()?.let { listing ->
            musicCurrentDir = listing.currentPath
            musicFolders = listing.folders
            musicTracks = listing.tracks
            listing.refreshedToken?.takeIf { it.isNotBlank() }?.let { tok ->
                savedSettings = settingsRepository.save(savedSettings.copy(token = tok)).getOrDefault(savedSettings)
            }
            musicFolderCoverUrl = if (!listing.coverPath.isNullOrBlank()) {
                proxyCoordinator.registerStreamUrl(
                    memoryTier = memoryTier,
                    settings = savedSettings,
                    filePath = listing.coverPath,
                    fileName = listing.coverPath.substringAfterLast('/'),
                ).getOrNull()
            } else {
                null
            }
        }
    }

    suspend fun performConnectAndSync(candidate: AppSettings, switchHomeOnSuccess: Boolean = false) {
        busy = true
        try {
            val normalized = candidate.normalized()
            if (!AppSettings.isValidServerUrl(normalized.baseUrl)) {
                connectStatusOk = false
                connectStatusMsg = "请输入完整的服务器地址"
                return
            }

            var active = normalized
            if (active.canLoginOpenList) {
                connectStatusMsg = "正在登录 OpenList..."
                val token = openListClient.login(active.baseUrl, active.username, active.password)
                active = active.copy(token = token)
            }

            val saved = settingsRepository.save(active).getOrElse { err ->
                connectStatusOk = false
                connectStatusMsg = "保存配置失败：${err.message.orEmpty()}"
                return
            }
            savedSettings = saved

            connectStatusMsg = "正在启动本地 Rust core-proxy..."
            val proxyRes = proxyCoordinator.ensureStarted(memoryTier)
            if (!proxyRes.ok) {
                connectStatusOk = false
                val msg = "代理启动失败：${proxyRes.error ?: "未知错误"}"
                connectStatusMsg = msg
                PlayerBridge.emitError("core-proxy", "PROXY_START_FAILED", msg)
                return
            }

            connectStatusMsg = "正在同步片库与音乐目录..."
            val syncRes = catalogRepository.syncCatalog(saved)
            syncRes.refreshedToken?.takeIf { it.isNotBlank() }?.let { tok ->
                savedSettings = settingsRepository.save(savedSettings.copy(token = tok)).getOrDefault(savedSettings)
            }
            if (syncRes.ok && syncRes.catalog.items.isNotEmpty()) {
                catalog = syncRes.catalog
            }

            loadMusicDirectory(savedSettings.musicRootPath)
            refreshCacheSize()

            val catSummary = when {
                syncRes.ok && catalog.items.isNotEmpty() ->
                    "片库 ${catalog.items.size} 部（${catalogKindLabel(syncRes.sourceKind)}）"
                syncRes.silentNotFound -> "未检测到 rw_catalog.json"
                else -> syncRes.errorMessage.orEmpty()
            }
            val musicSummary = "音乐 ${musicTracks.size} 首"
            connectStatusOk = true
            connectStatusMsg = "已连接 · 127.0.0.1:${proxyRes.port} · $catSummary · $musicSummary"
            if (switchHomeOnSuccess && catalog.items.isNotEmpty()) {
                currentTab = TvNavTab.SERIES
                focusCurrentContent()
            }
        } catch (t: Throwable) {
            val detail = OpenListClient.formatFriendlyError(t)
            connectStatusOk = false
            connectStatusMsg = "连接失败：$detail"
            PlayerBridge.emitError("openlist", t.javaClass.simpleName, detail)
        } finally {
            busy = false
        }
    }

    fun playVideoFile(
        title: String,
        subtitle: String,
        filePath: String,
        sizeBytes: Long,
        startPosMs: Long = 0L,
        playlistJson: String = "",
        playlistIndex: Int = 0,
    ) {
        scope.launch {
            busy = true
            try {
                val streamRes = proxyCoordinator.registerStreamUrl(
                    memoryTier = memoryTier,
                    settings = savedSettings,
                    filePath = filePath,
                    knownSize = sizeBytes,
                )
                val streamUrl = streamRes.getOrElse { err ->
                    val msg = "代理注册失败：${err.message.orEmpty()}"
                    PlayerBridge.emitError(filePath, "PROXY_REGISTER_FAILED", msg)
                    displayHint(msg, 3_000L)
                    return@launch
                }
                val subRes = proxyCoordinator.resolveMatchingSubtitlesWithToken(
                    memoryTier = memoryTier,
                    settings = savedSettings,
                    videoFilePath = filePath,
                )
                subRes.refreshedToken?.takeIf { it.isNotBlank() }?.let { tok ->
                    savedSettings = settingsRepository.save(savedSettings.copy(token = tok)).getOrDefault(savedSettings)
                }
                val savedProg = userLibraryRepository.getProgress(filePath)
                val effectiveStart = if (startPosMs > 0L) startPosMs
                else if (savedProg != null && savedProg.isResumable) savedProg.positionMs else 0L

                onLaunchPlayer(
                    streamUrl,
                    title,
                    subtitle,
                    filePath,
                    subRes.subtitlesJson,
                    effectiveStart,
                    savedSettings.afrMode,
                    savedSettings.hdrMode,
                    playlistJson,
                    playlistIndex,
                )
            } finally {
                busy = false
            }
        }
    }

    fun openExternalForItem(item: CatalogItem, season: CatalogSeason?, ep: CatalogEpisode?) {
        val targetPath = ep?.filePath ?: item.filePath.orEmpty()
        val targetSize = ep?.sizeBytes ?: item.sizeBytes
        val targetTitle = if (ep != null) "${item.title} ${ep.displayName}" else item.title
        val targetSub = if (ep != null) ep.displayName else ""
        if (targetPath.isBlank()) {
            displayHint("未找到可播文件路径")
            return
        }
        scope.launch {
            busy = true
            try {
                val streamUrl = proxyCoordinator.registerStreamUrl(
                    memoryTier = memoryTier,
                    settings = savedSettings,
                    filePath = targetPath,
                    knownSize = targetSize,
                ).getOrElse { err ->
                    displayHint("外部播放代理注册失败：${err.message.orEmpty()}", 3_000L)
                    return@launch
                }
                val savedProg = userLibraryRepository.getProgress(targetPath)
                val startPos = if (savedProg != null && savedProg.isResumable) savedProg.positionMs else 0L
                val ok = onLaunchExternal(
                    streamUrl,
                    targetTitle,
                    targetPath.substringAfterLast('/'),
                    targetPath,
                    targetSub,
                    startPos,
                    savedSettings.externalPlayerPackage,
                )
                if (!ok) {
                    displayHint("未检测到外部播放器，可安装 VLC / Nova / MX / JustPlayer / Kodi", 3_200L)
                }
            } finally {
                busy = false
            }
        }
    }

    fun playMusicQueue(tracksList: List<MusicTrack>, startIndex: Int) {
        if (tracksList.isEmpty() || startIndex !in tracksList.indices) return
        scope.launch {
            busy = true
            try {
                val queueItems = mutableListOf<AudioBridge.AudioTrackItem>()
                val resolvedTracks = mutableListOf<MusicTrack>()
                var mappedStartIdx = 0
                for ((idx, track) in tracksList.withIndex()) {
                    val streamUrl = proxyCoordinator.registerStreamUrl(
                        memoryTier = memoryTier,
                        settings = savedSettings,
                        filePath = track.filePath,
                        fileName = track.fileName,
                        knownSize = track.sizeBytes,
                    ).getOrNull() ?: continue
                    if (idx == startIndex) mappedStartIdx = queueItems.size
                    resolvedTracks.add(track)
                    queueItems.add(
                        AudioBridge.AudioTrackItem(
                            url = streamUrl,
                            title = track.title,
                        ),
                    )
                }
                if (queueItems.isEmpty()) {
                    displayHint("音频代理注册失败", 2_500L)
                    return@launch
                }
                activeMusicQueue = resolvedTracks
                AudioBridge.setQueue(queueItems, startIndex = mappedStartIdx, startPositionMs = 0L, autoPlay = true)
            } finally {
                busy = false
            }
        }
    }

    fun buildPlaylistJsonForItem(item: CatalogItem, season: CatalogSeason? = null, ep: CatalogEpisode? = null): Pair<String, Int> {
        val pl = CatalogViewHelpers.buildEpisodePlaylist(item, season, ep)
        val plJson = JSONArray().apply {
            pl.slots.forEach { slot ->
                put(
                    JSONObject().apply {
                        put("title", slot.title)
                        put("subtitle", slot.subtitle)
                        put("filePath", slot.filePath)
                        put("sizeBytes", slot.sizeBytes)
                    },
                )
            }
        }.toString()
        return plJson to pl.startIndex
    }

    // 启动初始化与 30 分钟空闲静默自动同步
    LaunchedEffect(Unit) {
        refreshCacheSize()
        if (initialSettings.isConfigured) {
            performConnectAndSync(initialSettings, switchHomeOnSuccess = false)
        }
        while (true) {
            delay(30 * 60 * 1000L)
            if (savedSettings.isConfigured && !busy && detailItem == null) {
                performConnectAndSync(savedSettings, switchHomeOnSuccess = false)
            }
        }
    }

    BackHandler(enabled = true) {
        when {
            detailItem != null -> {
                detailItem = null
                detailCloseSignal++
            }
            currentTab != TvNavTab.SERIES -> {
                currentTab = TvNavTab.SERIES
                focusCurrentContent(clearReturnAnchor = true)
            }
            else -> when (exitTracker.onBackPressed(SystemClock.elapsedRealtime())) {
                DoubleBackExitTracker.Result.SHOW_PROMPT -> {
                    displayHint("再按一次返回键退出 RwPlayer", exitTracker.windowMs)
                    exitHintFocusRestoreSignal++
                }
                DoubleBackExitTracker.Result.EXIT -> {
                    hideHintJob?.cancel()
                    showHint = false
                    onExitApp()
                }
            }
        }
    }

    val likedSet = remember(userLibrary.likedMusicPaths) { userLibrary.likedMusicPaths.toSet() }
    val likedTracksList = remember(userLibrary.likedMusicPaths, userLibrary.likedMusicTracks) {
        userLibrary.likedMusicPaths.mapNotNull { p -> userLibrary.likedMusicTracks[p]?.toMusicTrack() }
    }
    val nowPlayingMusicTitle = activeMusicQueue.getOrNull(audioState.currentIndex)?.title
        ?.takeIf { audioState.isPlaying || audioState.isBuffering }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(RwTvColors.Background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .focusProperties { canFocus = (detailItem == null) },
        ) {
            RwTvSidebar(
                currentTab = currentTab,
                tabFocusRequesters = sidebarRequesters,
                refreshFocusRequester = refreshFocusRequester,
                isSyncing = busy,
                isConnected = connectStatusOk == true && proxyState.running,
                nowPlayingTitle = nowPlayingMusicTitle,
                onSelectTab = { tab ->
                    val changed = tab != currentTab
                    if (changed && tab == TvNavTab.FILES && fileBrowserTargetDir == null) {
                        fileBrowserTargetDir = savedSettings.rootPath
                    }
                    currentTab = tab
                    focusCurrentContent(clearReturnAnchor = changed)
                },
                onRefresh = {
                    scope.launch { performConnectAndSync(savedSettings) }
                    displayHint("正在同步片库与音乐目录", 1_600L)
                },
                onExitRight = { focusCurrentContent(clearReturnAnchor = false) },
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
            ) {
                AnimatedContent(
                    targetState = currentTab,
                    transitionSpec = {
                        fadeIn(tween(180)) togetherWith fadeOut(tween(130))
                    },
                    label = "mainTabCrossfade",
                ) { tab ->
                    when (tab) {
                        TvNavTab.SEARCH -> SearchScreen(
                            catalog = catalog,
                            musicTracks = musicTracks,
                            settings = savedSettings,
                            openListClient = openListClient,
                            imageLoader = imageLoader,
                            authToken = savedSettings.catalogToken.ifBlank { savedSettings.token }.ifBlank { null },
                            progressMap = userLibrary.progressMap,
                            focusSignal = contentFocusSignal,
                            onExitLeft = { req -> focusSidebarCurrent(req) },
                            onOpenDetail = { item -> detailItem = item },
                            onPlayMusicTrack = { track -> playMusicQueue(listOf(track), 0) },
                            onOpenRemoteVideo = { title, filePath, sizeBytes ->
                                playVideoFile(title, "", filePath, sizeBytes)
                            },
                            onOpenRemoteDir = { dirPath ->
                                fileBrowserTargetDir = dirPath
                                currentTab = TvNavTab.FILES
                                focusCurrentContent()
                            },
                        )

                        TvNavTab.SERIES, TvNavTab.MOVIES, TvNavTab.ANIME -> {
                            val activeMediaType = when (tab) {
                                TvNavTab.SERIES -> "series"
                                TvNavTab.ANIME -> "anime"
                                else -> "movie"
                            }
                            HomeMoviesScreen(
                                mediaType = activeMediaType,
                                catalog = catalog,
                                imageLoader = imageLoader,
                                authToken = savedSettings.catalogToken.ifBlank { savedSettings.token }.ifBlank { null },
                                progressMap = userLibrary.progressMap,
                                isSyncing = busy,
                                focusSignal = contentFocusSignal,
                                detailCloseSignal = detailCloseSignal,
                                restoreFocusSignal = exitHintFocusRestoreSignal,
                                onExitLeft = { req -> focusSidebarCurrent(req) },
                                onQuickPlay = { item ->
                                    if (item.isMovie && !item.filePath.isNullOrBlank()) {
                                        playVideoFile(item.title, "", item.filePath, item.sizeBytes)
                                    } else {
                                        val resume = UserLibraryLogic.resolveResumeForItem(item, userLibrary.progressMap)
                                        val (plJson, startIdx) = buildPlaylistJsonForItem(
                                            item,
                                            resume?.season,
                                            resume?.episode,
                                        )
                                        val pl = CatalogViewHelpers.buildEpisodePlaylist(item, resume?.season, resume?.episode)
                                        val slot = pl.current
                                        if (slot != null) {
                                            val startPos = if (resume != null && resume.isResumable) resume.positionMs else 0L
                                            playVideoFile(
                                                title = slot.title,
                                                subtitle = slot.subtitle,
                                                filePath = slot.filePath,
                                                sizeBytes = slot.sizeBytes,
                                                startPosMs = startPos,
                                                playlistJson = plJson,
                                                playlistIndex = startIdx,
                                            )
                                        } else {
                                            detailItem = item
                                        }
                                    }
                                },
                                onOpenDetail = { item -> detailItem = item },
                                onGoSettings = {
                                    currentTab = TvNavTab.SETTINGS
                                    focusCurrentContent()
                                },
                                onRefresh = { scope.launch { performConnectAndSync(savedSettings) } },
                            )
                        }

                        TvNavTab.MUSIC -> MusicScreen(
                            musicRootPath = savedSettings.musicRootPath,
                            currentDirPath = musicCurrentDir,
                            folders = musicFolders,
                            tracks = musicTracks,
                            likedTracks = likedTracksList,
                            likedPaths = likedSet,
                            playMode = userLibrary.musicPlayMode,
                            activeQueue = activeMusicQueue,
                            activeTrackIndex = audioState.currentIndex,
                            folderCoverUrl = musicFolderCoverUrl,
                            activeLyrics = activeMusicLyrics,
                            imageLoader = imageLoader,
                            audioState = audioState,
                            busy = busy,
                            focusSignal = contentFocusSignal,
                            onExitLeft = { req -> focusSidebarCurrent(req) },
                            onNavigateDir = { dir -> scope.launch { loadMusicDirectory(dir) } },
                            onPlayTrackFromList = { list, idx -> playMusicQueue(list, idx) },
                            onTogglePlayPause = { AudioBridge.togglePlayPause() },
                            onPrevTrack = { AudioBridge.skipToPrevious() },
                            onNextTrack = { AudioBridge.skipToNext() },
                            onSeekMs = { pos -> AudioBridge.seek(pos) },
                            onStop = { AudioBridge.stop() },
                            onCyclePlayMode = {
                                val next = userLibraryRepository.cycleMusicPlayMode()
                                val label = when (next) {
                                    UserLibraryState.MUSIC_MODE_REPEAT_ONE -> "单曲循环"
                                    UserLibraryState.MUSIC_MODE_SHUFFLE -> "随机播放"
                                    else -> "列表循环"
                                }
                                displayHint("播放模式：$label")
                            },
                            onToggleLikeTrack = { track ->
                                val liked = userLibraryRepository.toggleLikedMusic(track)
                                displayHint(if (liked) "已加入我喜欢的音乐" else "已取消喜欢")
                            },
                            onRefresh = { scope.launch { loadMusicDirectory(musicCurrentDir) } },
                        )

                        TvNavTab.FAVORITES -> FavoritesScreen(
                            favorites = userLibrary.favorites,
                            catalog = catalog,
                            imageLoader = imageLoader,
                            authToken = savedSettings.catalogToken.ifBlank { savedSettings.token }.ifBlank { null },
                            progressMap = userLibrary.progressMap,
                            focusSignal = contentFocusSignal,
                            onExitLeft = { req -> focusSidebarCurrent(req) },
                            onOpenDetail = { item -> detailItem = item },
                            onOpenDir = { dirPath ->
                                fileBrowserTargetDir = dirPath
                                currentTab = TvNavTab.FILES
                                focusCurrentContent()
                            },
                            onPlayFile = { title, filePath ->
                                playVideoFile(title, "", filePath, 0L)
                            },
                            onRemoveFavorite = { fav ->
                                userLibraryRepository.toggleFavoritePath(fav.normalizedPath, fav.isDir, fav.title, fav.catalogItemId)
                                displayHint("已取消收藏")
                            },
                        )

                        TvNavTab.HISTORY -> HistoryScreen(
                            progressMap = userLibrary.progressMap,
                            focusSignal = contentFocusSignal,
                            onExitLeft = { req -> focusSidebarCurrent(req) },
                            onResumePlay = { rec ->
                                val matched = rec.catalogItemId?.let { id -> catalog.items.firstOrNull { it.id == id } }
                                val startPos = if (rec.isResumable) rec.positionMs else 0L
                                if (matched != null && !matched.isMovie) {
                                    val ep = matched.allEpisodes.firstOrNull { it.normalizedPath == rec.normalizedPath }
                                    val season = matched.seasons.firstOrNull { s -> s.episodes.any { it.normalizedPath == rec.normalizedPath } }
                                    val (plJson, startIdx) = buildPlaylistJsonForItem(matched, season, ep)
                                    playVideoFile(
                                        title = matched.title,
                                        subtitle = ep?.displayName ?: rec.subtitle,
                                        filePath = rec.normalizedPath,
                                        sizeBytes = ep?.sizeBytes ?: 0L,
                                        startPosMs = startPos,
                                        playlistJson = plJson,
                                        playlistIndex = startIdx,
                                    )
                                } else {
                                    playVideoFile(
                                        title = rec.title.ifBlank { rec.normalizedPath.substringAfterLast('/') },
                                        subtitle = rec.subtitle,
                                        filePath = rec.normalizedPath,
                                        sizeBytes = 0L,
                                        startPosMs = startPos,
                                    )
                                }
                            },
                            onRemoveRecord = { path ->
                                userLibraryRepository.removeProgress(path)
                                displayHint("已移除该条观看记录")
                            },
                            onClearHistory = {
                                userLibraryRepository.clearWatchHistory()
                                displayHint("已清空观看历史")
                            },
                        )

                        TvNavTab.FILES -> FileBrowserScreen(
                            settings = savedSettings,
                            initialPath = fileBrowserTargetDir,
                            openListClient = openListClient,
                            favorites = userLibrary.favorites,
                            progressMap = userLibrary.progressMap,
                            focusSignal = contentFocusSignal,
                            onExitLeft = { req -> focusSidebarCurrent(req) },
                            onTokenRefreshed = { tok ->
                                savedSettings = settingsRepository.save(savedSettings.copy(token = tok)).getOrDefault(savedSettings)
                            },
                            onPlayVideo = { title, filePath, sizeBytes, startPosMs, plJson, plIdx ->
                                playVideoFile(title, "", filePath, sizeBytes, startPosMs, plJson, plIdx)
                            },
                            onPlayMusicQueue = { list, startIdx ->
                                playMusicQueue(list, startIdx)
                            },
                            onToggleFavoritePath = { path, isDir, title ->
                                val added = userLibraryRepository.toggleFavoritePath(path, isDir, title)
                                displayHint(if (added) "已收藏该目录" else "已取消收藏")
                            },
                        )

                        TvNavTab.SETTINGS -> SettingsScreen(
                            savedSettings = savedSettings,
                            probedMemoryTier = probedMemoryTier,
                            catalogItemCount = catalog.items.size,
                            proxyRunning = proxyState.running,
                            proxyPort = proxyState.port,
                            cacheBytes = cacheSizeBytes,
                            historyCount = userLibrary.progressMap.size,
                            statusMessage = connectStatusMsg,
                            statusOk = connectStatusOk,
                            busy = busy,
                            focusSignal = contentFocusSignal,
                            onExitLeft = { focusSidebarCurrent() },
                            onSaveOnly = { draft ->
                                val prevTier = AppSettings.resolveEffectiveMemoryTier(
                                    probedMemoryTier,
                                    savedSettings.cacheTierOverride,
                                )
                                val norm = draft.normalized()
                                settingsRepository.save(norm).onSuccess {
                                    savedSettings = it
                                    val nextTier = AppSettings.resolveEffectiveMemoryTier(
                                        probedMemoryTier,
                                        it.cacheTierOverride,
                                    )
                                    if (nextTier != prevTier && proxyState.running) {
                                        scope.launch(Dispatchers.IO) {
                                            CoreProxyNative.startForMemoryTier(nextTier)
                                        }
                                        displayHint("性能分级已切换，代理池将在下次播片按新挡位生效")
                                    } else {
                                        displayHint("设置已保存")
                                    }
                                }.onFailure { err ->
                                    connectStatusOk = false
                                    connectStatusMsg = "保存失败：${err.message.orEmpty()}"
                                }
                            },
                            onSaveAndTest = { draft ->
                                scope.launch { performConnectAndSync(draft, switchHomeOnSuccess = true) }
                            },
                            onClearSettings = {
                                settingsRepository.clear()
                                savedSettings = AppSettings()
                                catalog = RwCatalog()
                                musicTracks = emptyList()
                                musicFolders = emptyList()
                                activeMusicQueue = emptyList()
                                detailItem = null
                                connectStatusOk = null
                                connectStatusMsg = "已清空连接配置"
                                displayHint("已清除连接配置")
                            },
                            onClearCaches = {
                                scope.launch(Dispatchers.IO) {
                                    RwImageLoader.clearAllCaches(context, imageLoader)
                                    catalogRepository.clearDiskCache()
                                    refreshCacheSize()
                                }
                            },
                            onClearHistory = {
                                userLibraryRepository.clearWatchHistory()
                                displayHint("已清空观看历史")
                            },
                            onResetAllData = {
                                AudioBridge.stop()
                                settingsRepository.clear()
                                userLibraryRepository.clearAll()
                                scope.launch(Dispatchers.IO) {
                                    RwImageLoader.clearAllCaches(context, imageLoader)
                                    catalogRepository.clearDiskCache()
                                    refreshCacheSize()
                                }
                                savedSettings = AppSettings()
                                catalog = RwCatalog()
                                musicTracks = emptyList()
                                musicFolders = emptyList()
                                activeMusicQueue = emptyList()
                                detailItem = null
                                connectStatusOk = null
                                connectStatusMsg = "已重置全部本地数据"
                                displayHint("已重置全部本地数据")
                            },
                            onOpenDiagnostics = {
                                currentTab = TvNavTab.DIAGNOSTICS
                                focusCurrentContent()
                            },
                            onHint = { msg -> displayHint(msg) },
                        )

                        TvNavTab.DIAGNOSTICS -> DiagnosticsScreen(
                            probeData = probeData,
                            memoryTier = memoryTier,
                            proxyState = proxyState,
                            audioState = audioState,
                            playerState = playerState,
                            focusSignal = contentFocusSignal,
                            onExitLeft = { focusSidebarCurrent() },
                            onLaunchDirectPlayer = { url, subUrl ->
                                val subJson = if (subUrl.isNotBlank()) {
                                    JSONArray().put(
                                        JSONObject().apply {
                                            put("url", subUrl.trim())
                                            put("mimeType", CatalogRepository.subtitleMimeType(subUrl))
                                            put("language", "zh")
                                            put("label", "外挂字幕")
                                        },
                                    ).toString()
                                } else {
                                    ""
                                }
                                onLaunchPlayer(
                                    url,
                                    "直链诊断",
                                    "",
                                    url,
                                    subJson,
                                    0L,
                                    savedSettings.afrMode,
                                    savedSettings.hdrMode,
                                    "",
                                    0,
                                )
                            },
                            onLaunchExternal = { url ->
                                val ok = onLaunchExternal(
                                    url,
                                    "RwPlayer 诊断",
                                    url.substringAfterLast('/'),
                                    url,
                                    "",
                                    0L,
                                    savedSettings.externalPlayerPackage,
                                )
                                if (!ok) {
                                    displayHint("未检测到外部播放器，可安装 VLC / Nova / MX / JustPlayer / Kodi", 3_200L)
                                }
                            },
                            onHint = { msg -> displayHint(msg) },
                        )
                    }
                }
            }
        }

        // 全屏二级详情页覆层（平滑淡入微缩放，关闭时底层原位保留、焦点即时归还）
        AnimatedVisibility(
            visible = detailItem != null,
            enter = fadeIn(tween(210)) + scaleIn(tween(210), initialScale = 0.97f),
            exit = fadeOut(tween(160)) + scaleOut(tween(160), targetScale = 0.97f),
            modifier = Modifier.fillMaxSize(),
        ) {
            detailItem?.let { activeDetail ->
                MediaDetailScreen(
                    item = activeDetail,
                    catalog = catalog,
                    imageLoader = imageLoader,
                    authToken = savedSettings.catalogToken.ifBlank { savedSettings.token }.ifBlank { null },
                    progressMap = userLibrary.progressMap,
                    isFavorite = UserLibraryLogic.isCatalogItemFavorite(activeDetail, userLibrary.favorites),
                    onPlayMovie = { movie, startPos ->
                        val path = movie.filePath ?: return@MediaDetailScreen
                        playVideoFile(movie.title, "", path, movie.sizeBytes, startPosMs = startPos)
                    },
                    onPlayEpisode = { show, season, ep, startPos ->
                        val (plJson, startIdx) = buildPlaylistJsonForItem(show, season, ep)
                        val pl = CatalogViewHelpers.buildEpisodePlaylist(show, season, ep)
                        val currentSlot = pl.current ?: return@MediaDetailScreen
                        playVideoFile(
                            title = currentSlot.title,
                            subtitle = currentSlot.subtitle,
                            filePath = currentSlot.filePath,
                            sizeBytes = currentSlot.sizeBytes,
                            startPosMs = startPos,
                            playlistJson = plJson,
                            playlistIndex = startIdx,
                        )
                    },
                    onOpenExternal = { show, season, ep ->
                        openExternalForItem(show, season, ep)
                    },
                    onToggleFavorite = { favItem ->
                        val added = userLibraryRepository.toggleFavoriteCatalogItem(favItem)
                        displayHint(if (added) "已加入本地收藏" else "已取消收藏")
                    },
                    onLocateDir = { dirPath ->
                        detailItem = null
                        fileBrowserTargetDir = dirPath
                        currentTab = TvNavTab.FILES
                        focusCurrentContent()
                    },
                )
            }
        }

        RwFloatingHintPill(
            visible = showHint,
            message = hintMessage,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 26.dp),
        )
    }
}

private fun catalogKindLabel(kind: CatalogSourceKind): String = when (kind) {
    CatalogSourceKind.CUSTOM_URL -> "自定义索引"
    CatalogSourceKind.AUTO_DISCOVERED -> "自动发现"
    CatalogSourceKind.OPENLIST_ROOT -> "网盘根目录"
    CatalogSourceKind.NONE -> "未索引"
}
