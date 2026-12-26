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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme
import io.github.ryanwang2333.rw_player.audio.AudioBridge
import io.github.ryanwang2333.rw_player.data.AppSettings
import io.github.ryanwang2333.rw_player.data.CatalogEpisode
import io.github.ryanwang2333.rw_player.data.CatalogItem
import io.github.ryanwang2333.rw_player.data.CatalogRepository
import io.github.ryanwang2333.rw_player.data.CatalogSourceKind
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
import io.github.ryanwang2333.rw_player.player.SubtitleAssController
import io.github.ryanwang2333.rw_player.proxy.CoreProxyNative
import io.github.ryanwang2333.rw_player.ui.components.DoubleBackExitTracker
import io.github.ryanwang2333.rw_player.ui.components.RwFloatingHintPill
import io.github.ryanwang2333.rw_player.ui.components.RwTvActionButton
import io.github.ryanwang2333.rw_player.ui.components.RwTvTextField
import io.github.ryanwang2333.rw_player.ui.focus.RwTvFocusColumn
import io.github.ryanwang2333.rw_player.ui.focus.RwTvFocusRow
import io.github.ryanwang2333.rw_player.ui.focus.RwTvFocusSlot
import io.github.ryanwang2333.rw_player.ui.focus.RwTvInfoCard
import io.github.ryanwang2333.rw_player.ui.focus.RwTvRowNav
import io.github.ryanwang2333.rw_player.ui.focus.TvRowEntryPolicy
import io.github.ryanwang2333.rw_player.ui.focus.rememberRwTvFocusColumnState
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

private val BgCinema = Color(0xFF0B0E14)
private val CardSurface = Color(0xFF131823)
private val CardSurfaceFocused = Color(0xFF1E293B)
private val AccentBlue = Color(0xFF38BDF8)
private val AccentGreen = Color(0xFF34D399)
private val AccentAmber = Color(0xFFFBBF24)
private val AccentRed = Color(0xFFF87171)
private val TextPrimary = Color(0xFFF1F5F9)
private val TextSecondary = Color(0xFF94A3B8)
private val BorderSubtle = Color(0xFF253046)

private enum class Step2Tab(val title: String) {
    CONNECT("连接与设置"),
    LIBRARY("真库验播"),
    DIAGNOSTICS("系统诊断"),
}

class MainActivity : ComponentActivity() {
    private val notificationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var openListClient: OpenListClient
    private lateinit var catalogRepository: CatalogRepository
    private lateinit var proxyCoordinator: ProxySessionCoordinator

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AudioBridge.attachContext(this)
        requestNotificationPermissionIfNeeded()

        settingsRepository = SettingsRepository(this)
        openListClient = OpenListClient()
        catalogRepository = CatalogRepository(openListClient)
        proxyCoordinator = ProxySessionCoordinator(openListClient)

        val initialSettings = settingsRepository.load()
        val probeData = runCatching { TvCapabilityProbe.probe(this) }.getOrDefault(emptyMap())
        val memoryTier = (probeData["memoryTier"] as? String)?.lowercase().orEmpty()
            .ifEmpty { "standard" }

        setContent {
            RwPlayerTvTheme {
                Step2AppShell(
                    initialSettings = initialSettings,
                    probeData = probeData,
                    memoryTier = memoryTier,
                    settingsRepository = settingsRepository,
                    openListClient = openListClient,
                    catalogRepository = catalogRepository,
                    proxyCoordinator = proxyCoordinator,
                    onLaunchPlayer = { videoUrl, title, mediaPath, subJson, afrMode, hdrMode ->
                        launchNativePlayer(videoUrl, title, mediaPath, subJson, memoryTier, afrMode, hdrMode)
                    },
                    onLaunchExternal = { videoUrl, title ->
                        val ok = ExternalPlayerLauncher.launch(
                            activity = this,
                            url = videoUrl,
                            title = title,
                            fileName = videoUrl.substringAfterLast('/'),
                            startPositionMs = 0L,
                        )
                        if (!ok) {
                            PlayerBridge.emitWarning(videoUrl, "未找到可用的外部视频播放器")
                        }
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
        mediaPath: String,
        externalSubtitlesJson: String,
        memoryTier: String,
        afrMode: String,
        hdrMode: String,
    ) {
        val cleanUrl = videoUrl.trim()
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_URL, cleanUrl)
            putExtra(PlayerActivity.EXTRA_TITLE, title.ifBlank { "RwPlayer TV" })
            putExtra(PlayerActivity.EXTRA_MEDIA_PATH, mediaPath.ifBlank { cleanUrl })
            putExtra(PlayerActivity.EXTRA_MEMORY_TIER, memoryTier)
            putExtra(PlayerActivity.EXTRA_HDR_MODE, hdrMode.ifBlank { "auto" })
            putExtra(PlayerActivity.EXTRA_AFR_MODE, afrMode.ifBlank { AfrController.MODE_SEAMLESS })
            putExtra(PlayerActivity.EXTRA_START_POSITION_MS, 0L)
            if (externalSubtitlesJson.isNotBlank()) {
                putExtra(PlayerActivity.EXTRA_EXTERNAL_SUBTITLES_JSON, externalSubtitlesJson)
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

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RwPlayerTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = AccentBlue,
            onPrimary = Color(0xFF04111D),
            background = BgCinema,
            surface = CardSurface,
            onBackground = TextPrimary,
            onSurface = TextPrimary,
            error = AccentRed,
        ),
        content = content,
    )
}

@Composable
private fun Step2AppShell(
    initialSettings: AppSettings,
    probeData: Map<String, Any>,
    memoryTier: String,
    settingsRepository: SettingsRepository,
    openListClient: OpenListClient,
    catalogRepository: CatalogRepository,
    proxyCoordinator: ProxySessionCoordinator,
    onLaunchPlayer: (url: String, title: String, mediaPath: String, subJson: String, afrMode: String, hdrMode: String) -> Unit,
    onLaunchExternal: (url: String, title: String) -> Unit,
    onExitApp: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val proxyState by CoreProxyNative.state.collectAsState()
    val audioState by AudioBridge.state.collectAsState()
    val playerState by PlayerBridge.state.collectAsState()

    var currentTab by remember { mutableStateOf(Step2Tab.CONNECT) }
    var savedSettings by remember { mutableStateOf(initialSettings) }
    var catalog by remember { mutableStateOf(RwCatalog()) }
    var catalogSourceKind by remember { mutableStateOf(CatalogSourceKind.NONE) }
    var musicTracks by remember { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var selectedSeries by remember { mutableStateOf<CatalogItem?>(null) }
    var connectStatusMsg by remember { mutableStateOf("尚未连接 OpenList") }
    var connectStatusOk by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }

    // 编辑态计数：保证输入框编辑态优先拦截返回键
    var activeEditCount by remember { mutableIntStateOf(0) }
    val onFieldEditingChange: (Boolean) -> Unit = { editing ->
        activeEditCount = (activeEditCount + if (editing) 1 else -1).coerceAtLeast(0)
    }

    // 底部浮动提示胶囊（双击退出 & 操作反馈）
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

    // 分级返回：编辑态 -> 剧集子页 -> 非首页切回首页 -> 首页双击退出
    BackHandler(enabled = activeEditCount == 0) {
        when {
            currentTab == Step2Tab.LIBRARY && selectedSeries != null -> {
                selectedSeries = null
            }
            currentTab != Step2Tab.CONNECT -> {
                currentTab = Step2Tab.CONNECT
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

    suspend fun performConnectAndSync(candidate: AppSettings) {
        busy = true
        try {
            val normalized = candidate.normalized()
            if (!normalized.isConfigured) {
                connectStatusOk = false
                connectStatusMsg = "请先填写 OpenList 服务器地址（如 https://drive.example.com）"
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
                connectStatusMsg = "加密保存配置失败：${err.message.orEmpty()}"
                return
            }
            savedSettings = saved

            connectStatusMsg = "正在启动本地 Rust core-proxy..."
            val proxyRes = proxyCoordinator.ensureStarted(memoryTier)
            if (!proxyRes.ok) {
                connectStatusOk = false
                val msg = "OpenList 登录成功，但 Rust 代理启动失败：${proxyRes.error ?: "未知错误"}"
                connectStatusMsg = msg
                PlayerBridge.emitError("core-proxy", "PROXY_START_FAILED", msg)
                return
            }

            connectStatusMsg = "正在同步 rw_catalog.json 与音乐目录..."
            val syncRes = catalogRepository.syncCatalog(saved)
            syncRes.refreshedToken?.takeIf { it.isNotBlank() }?.let { tok ->
                savedSettings = settingsRepository.save(savedSettings.copy(token = tok)).getOrDefault(savedSettings)
            }
            catalogSourceKind = syncRes.sourceKind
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
                syncRes.silentNotFound -> "未部署 rw_catalog.json（可直接使用音乐或直链测试）"
                else -> "索引提示：${syncRes.errorMessage.orEmpty()}"
            }
            val musicSummary = musicRes.getOrNull()?.first?.let { "音乐 ${it.size} 首" }
                ?: "音乐目录读取失败"
            connectStatusOk = true
            connectStatusMsg = "已连接 · 代理 127.0.0.1:${proxyRes.port} · $catSummary · $musicSummary"
            PlayerBridge.emitWarning("openlist", connectStatusMsg)
        } catch (t: Throwable) {
            val detail = OpenListClient.formatFriendlyError(t)
            connectStatusOk = false
            connectStatusMsg = "连接失败：$detail"
            PlayerBridge.emitError("openlist", t.javaClass.simpleName, detail)
        } finally {
            busy = false
        }
    }

    // 首次进入且已配置时静默同步片库与代理状态
    LaunchedEffect(Unit) {
        if (initialSettings.isConfigured) {
            performConnectAndSync(initialSettings)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgCinema),
    ) {
        when (currentTab) {
            Step2Tab.CONNECT -> ConnectSettingsTab(
                currentTab = currentTab,
                onSelectTab = {
                    selectedSeries = null
                    currentTab = it
                },
                savedSettings = savedSettings,
                catalogItemCount = catalog.items.size,
                proxyRunning = proxyState.running,
                proxyPort = proxyState.port,
                statusMessage = connectStatusMsg,
                statusOk = connectStatusOk,
                busy = busy,
                onFieldEditingChange = onFieldEditingChange,
                onSaveOnly = { draft ->
                    settingsRepository.save(draft).onSuccess {
                        savedSettings = it
                        connectStatusOk = true
                        connectStatusMsg = "配置已加密保存（未发起联网校验）"
                        displayHint("配置已加密保存")
                    }.onFailure { err ->
                        connectStatusOk = false
                        connectStatusMsg = "保存失败：${err.message.orEmpty()}"
                    }
                },
                onSaveAndTest = { draft ->
                    scope.launch { performConnectAndSync(draft) }
                },
                onClearSettings = {
                    settingsRepository.clear()
                    savedSettings = AppSettings()
                    catalog = RwCatalog()
                    musicTracks = emptyList()
                    selectedSeries = null
                    connectStatusOk = null
                    connectStatusMsg = "已清空本地加密配置"
                    displayHint("已清空本地配置")
                },
                onShowHint = { displayHint(it) },
            )

            Step2Tab.LIBRARY -> LibraryVerifyTab(
                currentTab = currentTab,
                onSelectTab = {
                    selectedSeries = null
                    currentTab = it
                },
                settings = savedSettings,
                catalog = catalog,
                musicTracks = musicTracks,
                selectedSeries = selectedSeries,
                audioState = audioState,
                busy = busy,
                onSelectSeries = { selectedSeries = it },
                onRefreshLibrary = {
                    scope.launch { performConnectAndSync(savedSettings) }
                },
                onPlayVideo = { title, filePath, sizeBytes ->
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
                                filePath,
                                subJson,
                                savedSettings.afrMode,
                                savedSettings.hdrMode,
                            )
                        } finally {
                            busy = false
                        }
                    }
                },
                onPlayMusic = { track ->
                    scope.launch {
                        busy = true
                        try {
                            val streamRes = proxyCoordinator.registerStreamUrl(
                                memoryTier = memoryTier,
                                settings = savedSettings,
                                filePath = track.filePath,
                                fileName = track.fileName,
                                knownSize = track.sizeBytes,
                            )
                            val streamUrl = streamRes.getOrElse { err ->
                                val msg = "音频代理注册失败：${err.message.orEmpty()}"
                                PlayerBridge.emitError(track.filePath, "AUDIO_PROXY_FAILED", msg)
                                displayHint(msg, 3_000L)
                                return@launch
                            }
                            AudioBridge.playSingle(streamUrl, track.title)
                            displayHint("正在播放：${track.title}")
                        } finally {
                            busy = false
                        }
                    }
                },
                onToggleAudio = { AudioBridge.togglePlayPause() },
                onStopAudio = { AudioBridge.stop() },
            )

            Step2Tab.DIAGNOSTICS -> DiagnosticsTab(
                currentTab = currentTab,
                onSelectTab = {
                    selectedSeries = null
                    currentTab = it
                },
                probeData = probeData,
                memoryTier = memoryTier,
                proxyState = proxyState,
                audioState = audioState,
                playerState = playerState,
                afrMode = savedSettings.afrMode,
                hdrMode = savedSettings.hdrMode,
                onFieldEditingChange = onFieldEditingChange,
                onLaunchPlayer = { url, subUrl ->
                    val subJson = if (subUrl.isNotBlank()) {
                        JSONArray().put(
                            JSONObject().apply {
                                put("url", subUrl.trim())
                                put("mimeType", CatalogRepository.subtitleMimeType(subUrl))
                                put("language", "zh")
                                put("label", "外挂测试字幕")
                            },
                        ).toString()
                    } else {
                        ""
                    }
                    onLaunchPlayer(url, "直链诊断验证", url, subJson, savedSettings.afrMode, savedSettings.hdrMode)
                },
                onLaunchExternal = { url -> onLaunchExternal(url, "RwPlayer 诊断测试") },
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

@Composable
private fun TopTabHeader(
    rowNav: RwTvRowNav,
    currentTab: Step2Tab,
    badgeText: String,
    badgeColor: Color,
    onSelectTab: (Step2Tab) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                text = "RwPlayer TV",
                color = TextPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
            )
            RwTvFocusRow(
                rowNav = rowNav,
                modifier = Modifier.width(420.dp),
                policy = TvRowEntryPolicy.FirstItem,
                horizontalSpacing = 8.dp,
            ) { firstReq ->
                val tabs = Step2Tab.entries
                tabs.forEachIndexed { idx, tab ->
                    RwTvActionButton(
                        label = tab.title,
                        accent = AccentBlue,
                        selected = tab == currentTab,
                        modifier = Modifier
                            .let { m -> if (idx == 0) m.focusRequester(firstReq) else m }
                            .rwHorizontalBoundary(
                                isFirst = idx == 0,
                                isLast = idx == tabs.lastIndex,
                            ),
                        onClick = { onSelectTab(tab) },
                    )
                }
            }
        }
        Text(
            text = badgeText,
            color = badgeColor,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun ConnectSettingsTab(
    currentTab: Step2Tab,
    onSelectTab: (Step2Tab) -> Unit,
    savedSettings: AppSettings,
    catalogItemCount: Int,
    proxyRunning: Boolean,
    proxyPort: Int,
    statusMessage: String,
    statusOk: Boolean?,
    busy: Boolean,
    onFieldEditingChange: (Boolean) -> Unit,
    onSaveOnly: (AppSettings) -> Unit,
    onSaveAndTest: (AppSettings) -> Unit,
    onClearSettings: () -> Unit,
    onShowHint: (String) -> Unit,
) {
    var baseUrl by remember(savedSettings.baseUrl) { mutableStateOf(savedSettings.baseUrl) }
    var username by remember(savedSettings.username) { mutableStateOf(savedSettings.username) }
    var password by remember(savedSettings.password) { mutableStateOf(savedSettings.password) }
    var catalogUrl by remember(savedSettings.catalogUrl) { mutableStateOf(savedSettings.catalogUrl) }
    var musicRoot by remember(savedSettings.musicRootPath) { mutableStateOf(savedSettings.musicRootPath) }
    var rootPath by remember(savedSettings.rootPath) { mutableStateOf(savedSettings.rootPath) }
    var mode by remember(savedSettings.mode) { mutableStateOf(savedSettings.mode) }
    var afrMode by remember(savedSettings.afrMode) { mutableStateOf(savedSettings.afrMode) }
    var hdrMode by remember(savedSettings.hdrMode) { mutableStateOf(savedSettings.hdrMode) }

    fun buildDraft(): AppSettings = savedSettings.copy(
        baseUrl = baseUrl,
        username = username,
        password = password,
        catalogUrl = catalogUrl,
        musicRootPath = musicRoot,
        rootPath = rootPath,
        mode = mode,
        afrMode = afrMode,
        hdrMode = hdrMode,
    )

    val colState = rememberRwTvFocusColumnState(
        "tabs",
        "status",
        "base_url",
        "username",
        "password",
        "catalog_url",
        "music_root",
        "root_path",
        "prefs",
        "actions",
        "result",
    )

    // 首屏默认聚焦「保存并测试连接」主按钮（绝不默认落入输入框）
    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        colState.requestRow("actions")
    }

    val badgeText = when {
        statusOk == true && catalogItemCount > 0 -> "已连接 · 片库 $catalogItemCount 部"
        proxyRunning -> "代理就绪 :$proxyPort"
        else -> "未连接"
    }
    val badgeColor = if (statusOk == true) AccentGreen else TextSecondary

    RwTvFocusColumn(
        state = colState,
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 36.dp, vertical = 22.dp),
        verticalSpacing = 12.dp,
    ) { state ->
        RwTvFocusSlot(state, "tabs") { nav ->
            TopTabHeader(nav, currentTab, badgeText, badgeColor, onSelectTab)
        }

        RwTvFocusSlot(state, "status") { nav ->
            RwTvInfoCard(
                title = "OpenList 直接连接与偏好设置（Android Keystore AES-256-GCM 加密存储）",
                rowNav = nav,
                borderColor = when (statusOk) {
                    true -> AccentGreen.copy(alpha = 0.6f)
                    false -> AccentRed.copy(alpha = 0.6f)
                    null -> BorderSubtle
                },
            ) {
                Text(
                    text = statusMessage,
                    color = when (statusOk) {
                        true -> AccentGreen
                        false -> AccentRed
                        null -> TextSecondary
                    },
                    fontSize = 13.sp,
                )
            }
        }

        RwTvFocusSlot(state, "base_url") {
            RwTvTextField(
                label = "OpenList 服务器地址（优先 https://，如 https://drive.example.com）",
                value = baseUrl,
                placeholder = "https://drive.example.com",
                onValueChange = { baseUrl = it },
                onEditingChange = onFieldEditingChange,
            )
        }

        RwTvFocusSlot(state, "username") {
            RwTvTextField(
                label = "用户名",
                value = username,
                placeholder = "admin",
                onValueChange = { username = it },
                onEditingChange = onFieldEditingChange,
            )
        }

        RwTvFocusSlot(state, "password") {
            RwTvTextField(
                label = "密码（加密落盘，浏览态自动掩码）",
                value = password,
                placeholder = "输入 OpenList 密码",
                isPassword = true,
                onValueChange = { password = it },
                onEditingChange = onFieldEditingChange,
            )
        }

        RwTvFocusSlot(state, "catalog_url") {
            RwTvTextField(
                label = "rw_catalog.json 索引地址（可选，留空按桌面端规则自动发现）",
                value = catalogUrl,
                placeholder = "留空自动探测 .well-known / catalog 子域 / 根目录",
                onValueChange = { catalogUrl = it },
                onEditingChange = onFieldEditingChange,
            )
        }

        RwTvFocusSlot(state, "music_root") {
            RwTvTextField(
                label = "音乐目录路径",
                value = musicRoot,
                placeholder = "/音乐",
                onValueChange = { musicRoot = it },
                onEditingChange = onFieldEditingChange,
            )
        }

        RwTvFocusSlot(state, "root_path") {
            RwTvTextField(
                label = "影视 / 网盘根目录路径",
                value = rootPath,
                placeholder = "/",
                onValueChange = { rootPath = it },
                onEditingChange = onFieldEditingChange,
            )
        }

        RwTvFocusSlot(state, "prefs") { nav ->
            RwTvFocusRow(
                rowNav = nav,
                policy = TvRowEntryPolicy.FirstItem,
                horizontalSpacing = 10.dp,
            ) { firstReq ->
                RwTvActionButton(
                    label = "AFR: $afrMode",
                    accent = AccentBlue,
                    modifier = Modifier
                        .focusRequester(firstReq)
                        .rwHorizontalBoundary(isFirst = true, isLast = false),
                    onClick = {
                        afrMode = when (afrMode) {
                            AfrController.MODE_SEAMLESS -> AfrController.MODE_FORCE
                            AfrController.MODE_FORCE -> AfrController.MODE_OFF
                            else -> AfrController.MODE_SEAMLESS
                        }
                    },
                )
                RwTvActionButton(
                    label = "HDR: $hdrMode",
                    accent = AccentBlue,
                    onClick = {
                        hdrMode = if (hdrMode == "auto") "hdr10_only" else "auto"
                    },
                )
                RwTvActionButton(
                    label = "协议: ${if (mode == AppSettings.MODE_WEBDAV) "WebDAV" else "OpenList API"}",
                    accent = TextSecondary,
                    modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                    onClick = {
                        mode = if (mode == AppSettings.MODE_WEBDAV) {
                            AppSettings.MODE_OPENLIST_API
                        } else {
                            AppSettings.MODE_WEBDAV
                        }
                    },
                )
            }
        }

        RwTvFocusSlot(state, "actions") { nav ->
            RwTvFocusRow(
                rowNav = nav,
                policy = TvRowEntryPolicy.FirstItem,
                horizontalSpacing = 10.dp,
            ) { firstReq ->
                RwTvActionButton(
                    label = if (busy) "正在连接..." else "保存并测试连接",
                    accent = AccentGreen,
                    enabled = !busy,
                    modifier = Modifier
                        .focusRequester(firstReq)
                        .rwHorizontalBoundary(isFirst = true, isLast = false),
                    onClick = { onSaveAndTest(buildDraft()) },
                )
                RwTvActionButton(
                    label = "仅保存设置",
                    accent = AccentBlue,
                    enabled = !busy,
                    onClick = { onSaveOnly(buildDraft()) },
                )
                RwTvActionButton(
                    label = "局域网扫码导入",
                    accent = TextSecondary,
                    onClick = { onShowHint("扫码导入将在 Step 3 作为可选辅助入口接入") },
                )
                RwTvActionButton(
                    label = "清空配置",
                    accent = AccentRed,
                    enabled = !busy,
                    modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                    onClick = onClearSettings,
                )
            }
        }

        RwTvFocusSlot(state, "result") { nav ->
            RwTvInfoCard(
                title = "协议与代理状态",
                rowNav = nav,
            ) {
                Text(
                    text = "Rust core-proxy: ${if (proxyRunning) "运行中 127.0.0.1:$proxyPort" else "未启动"} | " +
                        "片库条数: $catalogItemCount | 音乐根目录: ${musicRoot.ifBlank { "/音乐" }}",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LibraryVerifyTab(
    currentTab: Step2Tab,
    onSelectTab: (Step2Tab) -> Unit,
    settings: AppSettings,
    catalog: RwCatalog,
    musicTracks: List<MusicTrack>,
    selectedSeries: CatalogItem?,
    audioState: AudioBridge.AudioStateSnapshot,
    busy: Boolean,
    onSelectSeries: (CatalogItem?) -> Unit,
    onRefreshLibrary: () -> Unit,
    onPlayVideo: (title: String, filePath: String, sizeBytes: Long) -> Unit,
    onPlayMusic: (MusicTrack) -> Unit,
    onToggleAudio: () -> Unit,
    onStopAudio: () -> Unit,
) {
    val videoItems = catalog.items
    val episodeRows = selectedSeries?.seasons?.flatMap { season ->
        season.episodes.map { ep -> season.displayName to ep }
    }.orEmpty()

    val rowIds = buildList {
        add("tabs")
        add("toolbar")
        if (selectedSeries != null) {
            add("series_info")
            episodeRows.indices.forEach { add("ep_$it") }
        } else {
            add("video_header")
            if (videoItems.isEmpty()) add("video_empty")
            else videoItems.indices.forEach { add("vid_$it") }
            add("music_header")
            if (musicTracks.isEmpty()) add("music_empty")
            else musicTracks.indices.forEach { add("mus_$it") }
        }
    }
    val colState = remember(rowIds) {
        io.github.ryanwang2333.rw_player.ui.focus.RwTvFocusColumnState(rowIds)
    }

    LaunchedEffect(selectedSeries?.id) {
        withFrameNanos { }
        withFrameNanos { }
        colState.requestRow("toolbar")
    }

    val badgeText = "影视 ${videoItems.size} · 音乐 ${musicTracks.size}"
    val badgeColor = if (videoItems.isNotEmpty() || musicTracks.isNotEmpty()) AccentGreen else TextSecondary

    RwTvFocusColumn(
        state = colState,
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 36.dp, vertical = 22.dp),
        verticalSpacing = 10.dp,
    ) { state ->
        RwTvFocusSlot(state, "tabs") { nav ->
            TopTabHeader(nav, currentTab, badgeText, badgeColor, onSelectTab)
        }

        RwTvFocusSlot(state, "toolbar") { nav ->
            RwTvFocusRow(
                rowNav = nav,
                policy = TvRowEntryPolicy.FirstItem,
                horizontalSpacing = 10.dp,
            ) { firstReq ->
                if (selectedSeries != null) {
                    RwTvActionButton(
                        label = "← 返回片库",
                        accent = AccentBlue,
                        modifier = Modifier
                            .focusRequester(firstReq)
                            .rwHorizontalBoundary(isFirst = true, isLast = false),
                        onClick = { onSelectSeries(null) },
                    )
                } else {
                    RwTvActionButton(
                        label = if (busy) "刷新中..." else "刷新真库",
                        accent = AccentBlue,
                        enabled = !busy && settings.isConfigured,
                        modifier = Modifier
                            .focusRequester(firstReq)
                            .rwHorizontalBoundary(isFirst = true, isLast = false),
                        onClick = onRefreshLibrary,
                    )
                }
                RwTvActionButton(
                    label = if (audioState.isPlaying) "暂停音乐" else "继续音乐",
                    accent = AccentGreen,
                    onClick = onToggleAudio,
                )
                RwTvActionButton(
                    label = "停止音乐",
                    accent = AccentRed,
                    modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                    onClick = onStopAudio,
                )
                Text(
                    text = "音乐=${audioState.state} · ${audioState.codec.ifEmpty { "—" }} " +
                        "${audioState.positionMs / 1000}s/${audioState.durationMs / 1000}s",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }

        if (selectedSeries != null) {
            RwTvFocusSlot(state, "series_info") { nav ->
                RwTvInfoCard(
                    title = selectedSeries.title,
                    rowNav = nav,
                ) {
                    val meta = listOfNotNull(
                        selectedSeries.year?.toString(),
                        selectedSeries.seriesStatusLabel,
                        selectedSeries.episodeSummaryBadge,
                    ).joinToString(" · ")
                    Text(text = meta.ifBlank { "剧集分集列表" }, color = AccentAmber, fontSize = 12.sp)
                    if (selectedSeries.overview.isNotBlank()) {
                        Text(
                            text = selectedSeries.overview,
                            color = TextSecondary,
                            fontSize = 12.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            episodeRows.forEachIndexed { idx, (seasonName, ep) ->
                RwTvFocusSlot(state, "ep_$idx") { nav ->
                    LibraryItemRowCard(
                        title = "$seasonName · ${ep.displayName}",
                        subtitle = ep.normalizedPath,
                        badge = ep.qualityBadges.firstOrNull() ?: "播放",
                        accent = AccentBlue,
                        rowNav = nav,
                        onClick = {
                            onPlayVideo("${selectedSeries.title} ${ep.displayName}", ep.filePath, ep.sizeBytes)
                        },
                    )
                }
            }
        } else {
            RwTvFocusSlot(state, "video_header") { nav ->
                RwTvInfoCard(title = "影视库（rw_catalog.json · 确定键通过本地 Rust 代理起播）", rowNav = nav) {
                    Text(
                        text = if (settings.isConfigured) "当前源：${settings.baseUrl}" else "请先前往「连接与设置」配置并连接 OpenList",
                        color = TextSecondary,
                        fontSize = 12.sp,
                    )
                }
            }

            if (videoItems.isEmpty()) {
                RwTvFocusSlot(state, "video_empty") { nav ->
                    RwTvInfoCard(title = "暂无影视索引条目", rowNav = nav) {
                        Text(text = "确认服务已部署 rw_catalog.json 或在设置页手动填入索引地址。", color = TextSecondary, fontSize = 12.sp)
                    }
                }
            } else {
                videoItems.forEachIndexed { idx, item ->
                    RwTvFocusSlot(state, "vid_$idx") { nav ->
                        val badge = listOfNotNull(
                            item.seriesStatusLabel,
                            item.episodeSummaryBadge,
                            item.qualityBadges.firstOrNull(),
                        ).distinct().joinToString(" · ")
                        val sub = if (item.isMovie) {
                            item.filePath.orEmpty()
                        } else {
                            "剧集/动漫 · ${item.seasons.size} 季 · 确定键展开选集"
                        }
                        LibraryItemRowCard(
                            title = item.title,
                            subtitle = sub,
                            badge = badge.ifBlank { if (item.isMovie) "电影" else "剧集" },
                            accent = AccentBlue,
                            rowNav = nav,
                            onClick = {
                                if (item.isMovie && !item.filePath.isNullOrBlank()) {
                                    onPlayVideo(item.title, item.filePath, item.sizeBytes)
                                } else if (item.allEpisodes.isNotEmpty()) {
                                    onSelectSeries(item)
                                }
                            },
                        )
                    }
                }
            }

            RwTvFocusSlot(state, "music_header") { nav ->
                RwTvInfoCard(
                    title = "无损音乐目录（${settings.musicRootPath} · 确定键经 RwAudioService 后台播放）",
                    rowNav = nav,
                    accentColor = AccentGreen,
                ) {
                    Text(text = "共 ${musicTracks.size} 首支持音频文件", color = TextSecondary, fontSize = 12.sp)
                }
            }

            if (musicTracks.isEmpty()) {
                RwTvFocusSlot(state, "music_empty") { nav ->
                    RwTvInfoCard(title = "音乐目录为空或未读取", rowNav = nav, accentColor = AccentGreen) {
                        Text(text = "可在「连接与设置」核对音乐目录路径后点击「刷新真库」。", color = TextSecondary, fontSize = 12.sp)
                    }
                }
            } else {
                musicTracks.forEachIndexed { idx, track ->
                    RwTvFocusSlot(state, "mus_$idx") { nav ->
                        LibraryItemRowCard(
                            title = track.title,
                            subtitle = track.filePath,
                            badge = track.formatLabel,
                            accent = AccentGreen,
                            rowNav = nav,
                            onClick = { onPlayMusic(track) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LibraryItemRowCard(
    title: String,
    subtitle: String,
    badge: String,
    accent: Color,
    rowNav: RwTvRowNav,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(rowNav.self)
            .rwHorizontalBoundary(isFirst = true, isLast = true),
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = CardSurface,
            focusedContainerColor = CardSurfaceFocused,
            contentColor = TextPrimary,
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(border = BorderStroke(1.dp, BorderSubtle)),
            focusedBorder = Border(border = BorderStroke(2.dp, accent)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.01f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = badge,
                color = accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun DiagnosticsTab(
    currentTab: Step2Tab,
    onSelectTab: (Step2Tab) -> Unit,
    probeData: Map<String, Any>,
    memoryTier: String,
    proxyState: CoreProxyNative.ProxyState,
    audioState: AudioBridge.AudioStateSnapshot,
    playerState: PlayerBridge.PlayerSnapshot,
    afrMode: String,
    hdrMode: String,
    onFieldEditingChange: (Boolean) -> Unit,
    onLaunchPlayer: (url: String, subUrl: String) -> Unit,
    onLaunchExternal: (url: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var videoUrl by remember { mutableStateOf("") }
    var subtitleUrl by remember { mutableStateOf("") }
    var audioUrl by remember { mutableStateOf("") }
    var proxyBusy by remember { mutableStateOf(false) }

    val colState = rememberRwTvFocusColumnState(
        "tabs",
        "hw_info",
        "proxy_info",
        "proxy_actions",
        "video_url",
        "sub_url",
        "video_actions",
        "audio_url",
        "audio_actions",
        "player_diag",
        "clear_row",
    )

    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        colState.requestRow("proxy_actions")
    }

    val totalMemBytes = (probeData["totalMemBytes"] as? Number)?.toLong() ?: 0L
    val totalMemGb = totalMemBytes / (1024.0 * 1024.0 * 1024.0)
    val poolLimitMb = CoreProxyNative.poolLimitMbForTier(memoryTier)
    val exoBufferMb = PlayerActivity.resolveBufferMb(memoryTier)
    val assCacheMb = SubtitleAssController.cacheSizeMbForTier(memoryTier)
    val hdrTypes = (probeData["hdrTypes"] as? List<*>)?.joinToString(", ").orEmpty().ifEmpty { "SDR" }
    val dvP5 = probeData["dvSupportsP5"] == true
    val dvP7 = probeData["dvSupportsP7"] == true
    val dvP8 = probeData["dvSupportsP8"] == true
    val hwAv1 = probeData["hasHwAv1"] == true
    val tunneledHevc = probeData["hasTunneledHevc"] == true
    val uiRes = "${probeData["uiWidthPx"] ?: 0}x${probeData["uiHeightPx"] ?: 0}"
    val refreshRates = (probeData["refreshRates"] as? List<*>)?.joinToString("/") ?: "—"
    @Suppress("UNCHECKED_CAST")
    val passthrough = (probeData["audioPassthrough"] as? Map<String, Boolean>)
        ?.filterValues { it }?.keys?.joinToString(", ")
        .orEmpty()
        .ifEmpty { "仅 PCM / FFmpeg 软解" }

    RwTvFocusColumn(
        state = colState,
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 36.dp, vertical = 22.dp),
        verticalSpacing = 11.dp,
    ) { state ->
        RwTvFocusSlot(state, "tabs") { nav ->
            TopTabHeader(
                rowNav = nav,
                currentTab = currentTab,
                badgeText = "ABI: ${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"}",
                badgeColor = AccentBlue,
                onSelectTab = onSelectTab,
            )
        }

        RwTvFocusSlot(state, "hw_info") { nav ->
            RwTvInfoCard(title = "硬件与内存分档（TvCapabilityProbe）", rowNav = nav) {
                InfoLine("实测总 RAM", "${"%.2f".format(Locale.US, totalMemGb)} GB (档位: $memoryTier)")
                InfoLine("缓冲与缓存上限", "Rust=${poolLimitMb}MB · Exo=${exoBufferMb}MB · ASS=${assCacheMb}MB (OVERLAY_CANVAS ≤1080p)")
                InfoLine("显示与 HDR", "$uiRes · ${refreshRates}Hz | $hdrTypes | P5=$dvP5 P7=$dvP7 P8=$dvP8")
                InfoLine("硬解与直通", "AV1=$hwAv1 · Tunneled HEVC=$tunneledHevc | 音频直通: $passthrough")
            }
        }

        RwTvFocusSlot(state, "proxy_info") { nav ->
            RwTvInfoCard(
                title = "Rust core-proxy JNI 状态",
                rowNav = nav,
                borderColor = if (proxyState.loadError != null || proxyState.lastHealthOk == false) AccentRed else BorderSubtle,
            ) {
                Text(
                    text = if (proxyState.running) "● 运行中 127.0.0.1:${proxyState.port}（池上限 ${proxyState.poolLimitMb} MB）"
                    else "○ 未运行（${proxyState.lastMessage}）",
                    color = if (proxyState.running) AccentGreen else TextSecondary,
                    fontSize = 13.sp,
                )
                Text(
                    text = "JNI 加载=${proxyState.libraryLoaded} · 健康探活=${proxyState.lastHealthOk ?: "未检测"}",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                )
                proxyState.loadError?.takeIf { it.isNotBlank() }?.let { err ->
                    Text(text = "异常详情: $err", color = AccentRed, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }

        RwTvFocusSlot(state, "proxy_actions") { nav ->
            RwTvFocusRow(rowNav = nav, policy = TvRowEntryPolicy.FirstItem) { firstReq ->
                RwTvActionButton(
                    label = if (proxyBusy) "执行中..." else "启动代理",
                    accent = AccentBlue,
                    enabled = !proxyBusy,
                    modifier = Modifier.focusRequester(firstReq).rwHorizontalBoundary(true, false),
                    onClick = {
                        proxyBusy = true
                        scope.launch {
                            try {
                                val res = withContext(Dispatchers.IO) { CoreProxyNative.startForMemoryTier(memoryTier) }
                                if (!res.ok) PlayerBridge.emitError("core-proxy", "PROXY_START_FAILED", res.error ?: "启动失败")
                            } catch (t: Throwable) {
                                CoreProxyNative.reportFailure("启动代理", t)
                                PlayerBridge.emitError("core-proxy", t.javaClass.simpleName, t.message.orEmpty())
                            } finally { proxyBusy = false }
                        }
                    },
                )
                RwTvActionButton(
                    label = "健康探活",
                    accent = AccentGreen,
                    enabled = !proxyBusy,
                    onClick = {
                        proxyBusy = true
                        scope.launch {
                            try {
                                val h = withContext(Dispatchers.IO) { CoreProxyNative.healthCheck() }
                                if (!h.ok) PlayerBridge.emitError("core-proxy", "HEALTH_FAIL", h.error ?: "探活失败")
                            } catch (t: Throwable) {
                                CoreProxyNative.reportFailure("健康探活", t)
                            } finally { proxyBusy = false }
                        }
                    },
                )
                RwTvActionButton(
                    label = "重建连接池",
                    accent = AccentAmber,
                    enabled = !proxyBusy,
                    onClick = { scope.launch(Dispatchers.IO) { CoreProxyNative.resetNetwork() } },
                )
                RwTvActionButton(
                    label = "停止代理",
                    accent = AccentRed,
                    enabled = !proxyBusy,
                    modifier = Modifier.rwHorizontalBoundary(false, true),
                    onClick = { scope.launch(Dispatchers.IO) { CoreProxyNative.stop() } },
                )
            }
        }

        RwTvFocusSlot(state, "video_url") {
            RwTvTextField(
                label = "临时视频直链 URL（HTTPS 或 127.0.0.1 本地代理）",
                value = videoUrl,
                placeholder = "https://example.com/demo.mkv",
                onValueChange = { videoUrl = it },
                onEditingChange = onFieldEditingChange,
            )
        }

        RwTvFocusSlot(state, "sub_url") {
            RwTvTextField(
                label = "临时外挂字幕 URL（可选）",
                value = subtitleUrl,
                placeholder = "https://example.com/demo.ass",
                onValueChange = { subtitleUrl = it },
                onEditingChange = onFieldEditingChange,
            )
        }

        RwTvFocusSlot(state, "video_actions") { nav ->
            RwTvFocusRow(rowNav = nav, policy = TvRowEntryPolicy.FirstItem) { firstReq ->
                RwTvActionButton(
                    label = "启动 PlayerActivity",
                    accent = AccentBlue,
                    modifier = Modifier.focusRequester(firstReq).rwHorizontalBoundary(true, false),
                    onClick = { onLaunchPlayer(videoUrl, subtitleUrl) },
                )
                RwTvActionButton(
                    label = "外部播放器打开",
                    accent = AccentAmber,
                    onClick = { onLaunchExternal(videoUrl) },
                )
                RwTvActionButton(
                    label = "AFR:$afrMode / HDR:$hdrMode",
                    accent = TextSecondary,
                    modifier = Modifier.rwHorizontalBoundary(false, true),
                    onClick = { },
                )
            }
        }

        RwTvFocusSlot(state, "audio_url") {
            RwTvTextField(
                label = "临时无损音频 URL",
                value = audioUrl,
                placeholder = "https://example.com/lossless.flac",
                onValueChange = { audioUrl = it },
                onEditingChange = onFieldEditingChange,
            )
        }

        RwTvFocusSlot(state, "audio_actions") { nav ->
            RwTvFocusRow(rowNav = nav, policy = TvRowEntryPolicy.FirstItem) { firstReq ->
                RwTvActionButton(
                    label = "启动播音",
                    accent = AccentGreen,
                    modifier = Modifier.focusRequester(firstReq).rwHorizontalBoundary(true, false),
                    onClick = { AudioBridge.playSingle(audioUrl) },
                )
                RwTvActionButton(
                    label = if (audioState.isPlaying) "暂停" else "继续",
                    accent = AccentBlue,
                    onClick = { AudioBridge.togglePlayPause() },
                )
                RwTvActionButton(
                    label = "停止",
                    accent = AccentRed,
                    modifier = Modifier.rwHorizontalBoundary(false, true),
                    onClick = { AudioBridge.stop() },
                )
                Text(
                    text = "${audioState.state} · ${audioState.codec.ifEmpty { "—" }} ${audioState.sampleRate}Hz ${audioState.bitDepth}bit",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }

        RwTvFocusSlot(state, "player_diag") { nav ->
            RwTvInfoCard(
                title = "最近播放器 / JNI 事件与错误诊断",
                rowNav = nav,
                borderColor = if (playerState.lastErrorMessage != null) AccentRed else BorderSubtle,
            ) {
                Text(
                    text = playerState.lastEventSummary,
                    color = if (playerState.lastErrorMessage != null) AccentRed else TextPrimary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                )
                Text(
                    text = "codec=${playerState.codec} · ${playerState.width}x${playerState.height} · ${playerState.colorSpace} · closeReason=${playerState.lastCloseReason ?: "—"}",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }

        RwTvFocusSlot(state, "clear_row") { nav ->
            RwTvFocusRow(rowNav = nav, policy = TvRowEntryPolicy.FirstItem) { firstReq ->
                RwTvActionButton(
                    label = "清空诊断日志",
                    accent = TextSecondary,
                    modifier = Modifier.focusRequester(firstReq).rwHorizontalBoundary(true, true),
                    onClick = { PlayerBridge.clearDiagnostics() },
                )
            }
        }
    }
}

private fun catalogKindLabel(kind: CatalogSourceKind): String = when (kind) {
    CatalogSourceKind.CUSTOM_URL -> "自定义索引"
    CatalogSourceKind.AUTO_DISCOVERED -> "自动发现"
    CatalogSourceKind.OPENLIST_ROOT -> "网盘根目录"
    CatalogSourceKind.NONE -> "未索引"
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row {
        Text(text = "$label：", color = TextSecondary, fontSize = 12.sp)
        Text(text = value, color = TextPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
}
