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
import io.github.ryanwang2333.rw_player.data.MusicTrack
import io.github.ryanwang2333.rw_player.data.OpenListClient
import io.github.ryanwang2333.rw_player.data.ProxySessionCoordinator
import io.github.ryanwang2333.rw_player.data.RwCatalog
import io.github.ryanwang2333.rw_player.data.SettingsRepository
import io.github.ryanwang2333.rw_player.device.TvCapabilityProbe
import io.github.ryanwang2333.rw_player.external.ExternalPlayerLauncher
import io.github.ryanwang2333.rw_player.player.AfrController
import io.github.ryanwang2333.rw_player.player.PlayerActivity
import io.github.ryanwang2333.rw_player.player.PlayerBridge
import io.github.ryanwang2333.rw_player.proxy.CoreProxyNative
import io.github.ryanwang2333.rw_player.ui.components.DoubleBackExitTracker
import io.github.ryanwang2333.rw_player.ui.components.RwFloatingHintPill
import io.github.ryanwang2333.rw_player.ui.detail.MediaDetailScreen
import io.github.ryanwang2333.rw_player.ui.home.HomeMoviesScreen
import io.github.ryanwang2333.rw_player.ui.image.RwImageLoader
import io.github.ryanwang2333.rw_player.ui.music.MusicScreen
import io.github.ryanwang2333.rw_player.ui.navigation.RwTvSidebar
import io.github.ryanwang2333.rw_player.ui.navigation.TvNavTab
import io.github.ryanwang2333.rw_player.ui.settings.DiagnosticsScreen
import io.github.ryanwang2333.rw_player.ui.settings.SettingsScreen
import io.github.ryanwang2333.rw_player.ui.theme.RwPlayerCinemaTheme
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private val notificationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var openListClient: OpenListClient
    private lateinit var catalogRepository: CatalogRepository
    private lateinit var proxyCoordinator: ProxySessionCoordinator
    private lateinit var imageLoader: ImageLoader

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hideSystemBars()
        AudioBridge.attachContext(this)
        requestNotificationPermissionIfNeeded()

        val probeData = runCatching { TvCapabilityProbe.probe(this) }.getOrDefault(emptyMap())
        val memoryTier = (probeData["memoryTier"] as? String)?.lowercase().orEmpty()
            .ifEmpty { "standard" }

        settingsRepository = SettingsRepository(this)
        openListClient = OpenListClient()
        catalogRepository = CatalogRepository(openListClient)
        proxyCoordinator = ProxySessionCoordinator(openListClient)
        imageLoader = RwImageLoader.getOrCreate(
            context = this,
            memoryTier = memoryTier,
            okHttpClient = openListClient.httpClient,
        )

        val initialSettings = settingsRepository.load()

        setContent {
            RwPlayerCinemaTheme {
                RwTvAppShell(
                    initialSettings = initialSettings,
                    probeData = probeData,
                    memoryTier = memoryTier,
                    settingsRepository = settingsRepository,
                    openListClient = openListClient,
                    catalogRepository = catalogRepository,
                    proxyCoordinator = proxyCoordinator,
                    imageLoader = imageLoader,
                    onLaunchPlayer = { videoUrl, title, subtitle, mediaPath, subJson, afrMode, hdrMode, playlistJson, playlistIndex ->
                        // 点播视频时自动暂停后台音乐，避免音画串音
                        if (AudioBridge.state.value.isPlaying) {
                            AudioBridge.pause()
                        }
                        launchNativePlayer(
                            videoUrl = videoUrl,
                            title = title,
                            subtitle = subtitle,
                            mediaPath = mediaPath,
                            externalSubtitlesJson = subJson,
                            memoryTier = memoryTier,
                            afrMode = afrMode,
                            hdrMode = hdrMode,
                            playlistJson = playlistJson,
                            playlistIndex = playlistIndex,
                        )
                    },
                    onLaunchExternal = { videoUrl, title, fileName ->
                        val ok = ExternalPlayerLauncher.launch(
                            activity = this,
                            url = videoUrl,
                            title = title,
                            fileName = fileName,
                            startPositionMs = 0L,
                        )
                        ok
                    },
                    onExitApp = { finish() },
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == ExternalPlayerLauncher.REQUEST_CODE_EXTERNAL_PLAYER) {
            val result = ExternalPlayerLauncher.parseExternalPlayerResult(data)
            if (result != null) {
                PlayerBridge.emitClosed(
                    mediaPath = "external",
                    positionMs = result.positionMs,
                    durationMs = result.durationMs,
                    reason = if (result.completed) "external_completed" else "external_return",
                )
            } else {
                PlayerBridge.emitWarning("external", "外部播放器返回（resultCode=$resultCode，无有效进度）")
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
            putExtra(PlayerActivity.EXTRA_START_POSITION_MS, 0L)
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
    probeData: Map<String, Any>,
    memoryTier: String,
    settingsRepository: SettingsRepository,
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
        afrMode: String,
        hdrMode: String,
        playlistJson: String,
        playlistIndex: Int,
    ) -> Unit,
    onLaunchExternal: (url: String, title: String, fileName: String) -> Boolean,
    onExitApp: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val proxyState by CoreProxyNative.state.collectAsState()
    val audioState by AudioBridge.state.collectAsState()
    val playerState by PlayerBridge.state.collectAsState()

    var currentTab by remember {
        mutableStateOf(if (initialSettings.isConfigured) TvNavTab.MOVIES else TvNavTab.SETTINGS)
    }
    var savedSettings by remember { mutableStateOf(initialSettings) }
    var catalog by remember { mutableStateOf(RwCatalog()) }
    var musicTracks by remember { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var activeMusicIndex by remember { mutableIntStateOf(-1) }
    var detailItem by remember { mutableStateOf<CatalogItem?>(null) }

    var connectStatusMsg by remember { mutableStateOf("尚未连接服务器") }
    var connectStatusOk by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var contentFocusSignal by remember { mutableIntStateOf(0) }
    var detailCloseSignal by remember { mutableIntStateOf(0) }
    // 仅记录当前页本次「按 ← 进侧边栏 → 立刻按 → 返回」的临时往返锚点，切 Tab 立即清空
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
            if (syncRes.ok) {
                catalog = syncRes.catalog
            }

            val musicRes = catalogRepository.loadMusicTracks(savedSettings)
            musicRes.getOrNull()?.let { (tracks, refreshed) ->
                musicTracks = tracks
                refreshed?.takeIf { it.isNotBlank() }?.let { tok ->
                    savedSettings = settingsRepository.save(savedSettings.copy(token = tok)).getOrDefault(savedSettings)
                }
            }

            val catSummary = when {
                syncRes.ok && syncRes.catalog.items.isNotEmpty() ->
                    "片库 ${syncRes.catalog.items.size} 部（${catalogKindLabel(syncRes.sourceKind)}）"
                syncRes.silentNotFound -> "未检测到 rw_catalog.json"
                else -> syncRes.errorMessage.orEmpty()
            }
            val musicSummary = musicRes.getOrNull()?.first?.let { "音乐 ${it.size} 首" } ?: "音乐读取失败"
            connectStatusOk = true
            connectStatusMsg = "已连接 · 127.0.0.1:${proxyRes.port} · $catSummary · $musicSummary"
            if (switchHomeOnSuccess && syncRes.ok && syncRes.catalog.items.isNotEmpty()) {
                currentTab = TvNavTab.MOVIES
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
                val subJson = proxyCoordinator.resolveMatchingSubtitlesJson(
                    memoryTier = memoryTier,
                    settings = savedSettings,
                    videoFilePath = filePath,
                )
                onLaunchPlayer(
                    streamUrl,
                    title,
                    subtitle,
                    filePath,
                    subJson,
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
                val ok = onLaunchExternal(streamUrl, targetTitle, targetPath.substringAfterLast('/'))
                if (!ok) {
                    displayHint("未检测到外部播放器，可安装 VLC / Nova / MX / JustPlayer / Kodi", 3_200L)
                }
            } finally {
                busy = false
            }
        }
    }

    fun playMusicAt(index: Int) {
        if (index !in musicTracks.indices) return
        val track = musicTracks[index]
        scope.launch {
            busy = true
            try {
                val streamUrl = proxyCoordinator.registerStreamUrl(
                    memoryTier = memoryTier,
                    settings = savedSettings,
                    filePath = track.filePath,
                    fileName = track.fileName,
                    knownSize = track.sizeBytes,
                ).getOrElse { err ->
                    displayHint("音频代理失败：${err.message.orEmpty()}", 3_000L)
                    return@launch
                }
                activeMusicIndex = index
                AudioBridge.playSingle(streamUrl, track.title)
            } finally {
                busy = false
            }
        }
    }

    // 启动时已配置则自动静默拉起 Rust core-proxy 与片库/音乐目录，直达「影视」首页
    LaunchedEffect(Unit) {
        if (initialSettings.isConfigured) {
            performConnectAndSync(initialSettings, switchHomeOnSuccess = false)
        }
    }

    // 全局返回键闭环：
    // 1. 详情页 -> 退回「影视」首页并精准恢复原海报焦点
    // 2. 其他一级页 -> 回到「影视」首页
    // 3. 「影视」首页 -> 2 秒双击返回提示胶囊退出应用
    BackHandler(enabled = true) {
        when {
            detailItem != null -> {
                detailItem = null
                detailCloseSignal++
            }
            currentTab != TvNavTab.MOVIES -> {
                currentTab = TvNavTab.MOVIES
                focusCurrentContent(clearReturnAnchor = true)
            }
            else -> when (exitTracker.onBackPressed(SystemClock.elapsedRealtime())) {
                DoubleBackExitTracker.Result.SHOW_PROMPT -> {
                    displayHint("再按一次返回键退出 RwPlayer", exitTracker.windowMs)
                }
                DoubleBackExitTracker.Result.EXIT -> {
                    hideHintJob?.cancel()
                    showHint = false
                    onExitApp()
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(RwTvColors.Background),
    ) {
        // 1:1 复刻 Windows 桌面端 Row 并排结构：左侧固定常驻侧边栏 + 右侧主内容区（零遮挡、零叠加切字）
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
                onSelectTab = { tab ->
                    val changed = tab != currentTab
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
                when (currentTab) {
                    TvNavTab.MOVIES, TvNavTab.SERIES, TvNavTab.ANIME -> {
                        val activeMediaType = when (currentTab) {
                            TvNavTab.SERIES -> "series"
                            TvNavTab.ANIME -> "anime"
                            else -> "movie"
                        }
                        HomeMoviesScreen(
                            mediaType = activeMediaType,
                            catalog = catalog,
                            imageLoader = imageLoader,
                            authToken = savedSettings.catalogToken.ifBlank { savedSettings.token }.ifBlank { null },
                            isSyncing = busy,
                            focusSignal = contentFocusSignal,
                            detailCloseSignal = detailCloseSignal,
                            onExitLeft = { req -> focusSidebarCurrent(req) },
                            onQuickPlay = { item ->
                                if (item.isMovie && !item.filePath.isNullOrBlank()) {
                                    playVideoFile(item.title, "", item.filePath, item.sizeBytes)
                                } else {
                                    val pl = CatalogViewHelpers.buildEpisodePlaylist(item)
                                    val slot = pl.current
                                    if (slot != null) {
                                        val plJson = JSONArray().apply {
                                            pl.slots.forEach { s ->
                                                put(
                                                    JSONObject().apply {
                                                        put("title", s.title)
                                                        put("subtitle", s.subtitle)
                                                        put("filePath", s.filePath)
                                                        put("sizeBytes", s.sizeBytes)
                                                    },
                                                )
                                            }
                                        }.toString()
                                        playVideoFile(
                                            title = slot.title,
                                            subtitle = slot.subtitle,
                                            filePath = slot.filePath,
                                            sizeBytes = slot.sizeBytes,
                                            playlistJson = plJson,
                                            playlistIndex = pl.startIndex,
                                        )
                                    } else {
                                        detailItem = item
                                    }
                                }
                            },
                            onOpenDetail = { item ->
                                detailItem = item
                            },
                            onGoSettings = {
                                currentTab = TvNavTab.SETTINGS
                                focusCurrentContent()
                            },
                            onRefresh = {
                                scope.launch { performConnectAndSync(savedSettings) }
                            },
                        )
                    }

                    TvNavTab.MUSIC -> MusicScreen(
                        musicRootPath = savedSettings.musicRootPath,
                        tracks = musicTracks,
                        audioState = audioState,
                        currentTrackIndex = activeMusicIndex,
                        busy = busy,
                        focusSignal = contentFocusSignal,
                        onExitLeft = { req -> focusSidebarCurrent(req) },
                        onPlayTrackAt = { idx -> playMusicAt(idx) },
                        onTogglePlayPause = { AudioBridge.togglePlayPause() },
                        onPrevTrack = {
                            if (musicTracks.isNotEmpty()) {
                                val next = if (activeMusicIndex > 0) activeMusicIndex - 1 else musicTracks.lastIndex
                                playMusicAt(next)
                            }
                        },
                        onNextTrack = {
                            if (musicTracks.isNotEmpty()) {
                                val next = if (activeMusicIndex in 0 until musicTracks.lastIndex) activeMusicIndex + 1 else 0
                                playMusicAt(next)
                            }
                        },
                        onStop = { AudioBridge.stop() },
                        onRefresh = {
                            scope.launch { performConnectAndSync(savedSettings) }
                        },
                    )

                    TvNavTab.SETTINGS -> SettingsScreen(
                        savedSettings = savedSettings,
                        catalogItemCount = catalog.items.size,
                        proxyRunning = proxyState.running,
                        proxyPort = proxyState.port,
                        statusMessage = connectStatusMsg,
                        statusOk = connectStatusOk,
                        busy = busy,
                        focusSignal = contentFocusSignal,
                        onExitLeft = { focusSidebarCurrent() },
                        onSaveOnly = { draft ->
                            if (!AppSettings.isValidServerUrl(draft.baseUrl)) {
                                connectStatusOk = false
                                connectStatusMsg = "请输入完整的服务器地址"
                                return@SettingsScreen
                            }
                            settingsRepository.save(draft).onSuccess {
                                savedSettings = it
                                connectStatusOk = true
                                connectStatusMsg = "配置已加密保存"
                                displayHint("配置已保存")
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
                            activeMusicIndex = -1
                            detailItem = null
                            connectStatusOk = null
                            connectStatusMsg = "已清空本地配置"
                            displayHint("已清空配置")
                        },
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
                                savedSettings.afrMode,
                                savedSettings.hdrMode,
                                "",
                                0,
                            )
                        },
                        onLaunchExternal = { url ->
                            val ok = onLaunchExternal(url, "RwPlayer 诊断", url.substringAfterLast('/'))
                            if (!ok) {
                                displayHint("未检测到外部播放器，可安装 VLC / Nova / MX / JustPlayer / Kodi", 3_200L)
                            }
                        },
                    )
                }
            }
        }

        // 全屏二级详情页覆层（关闭时底层原位保留，焦点即时归还）
        detailItem?.let { activeDetail ->
            MediaDetailScreen(
                item = activeDetail,
                catalog = catalog,
                imageLoader = imageLoader,
                authToken = savedSettings.catalogToken.ifBlank { savedSettings.token }.ifBlank { null },
                onPlayMovie = { movie ->
                    val path = movie.filePath ?: return@MediaDetailScreen
                    playVideoFile(movie.title, "", path, movie.sizeBytes)
                },
                onPlayEpisode = { show, season, ep ->
                    val pl = CatalogViewHelpers.buildEpisodePlaylist(show, season, ep)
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
                    val currentSlot = pl.current ?: return@MediaDetailScreen
                    playVideoFile(
                        title = currentSlot.title,
                        subtitle = currentSlot.subtitle,
                        filePath = currentSlot.filePath,
                        sizeBytes = currentSlot.sizeBytes,
                        playlistJson = plJson,
                        playlistIndex = pl.startIndex,
                    )
                },
                onOpenExternal = { show, season, ep ->
                    openExternalForItem(show, season, ep)
                },
            )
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
