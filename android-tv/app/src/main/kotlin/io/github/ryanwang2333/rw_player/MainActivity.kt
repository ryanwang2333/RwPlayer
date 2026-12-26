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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme
import io.github.ryanwang2333.rw_player.audio.AudioBridge
import io.github.ryanwang2333.rw_player.device.TvCapabilityProbe
import io.github.ryanwang2333.rw_player.external.ExternalPlayerLauncher
import io.github.ryanwang2333.rw_player.player.AfrController
import io.github.ryanwang2333.rw_player.player.PlayerActivity
import io.github.ryanwang2333.rw_player.player.PlayerBridge
import io.github.ryanwang2333.rw_player.player.SubtitleAssController
import io.github.ryanwang2333.rw_player.proxy.CoreProxyNative
import io.github.ryanwang2333.rw_player.ui.components.DoubleBackExitTracker
import io.github.ryanwang2333.rw_player.ui.components.RwFloatingHintPill
import io.github.ryanwang2333.rw_player.ui.components.RwTvTextField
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
private val CardSurfaceElevated = Color(0xFF1A2232)
private val AccentBlue = Color(0xFF38BDF8)
private val AccentGreen = Color(0xFF34D399)
private val AccentAmber = Color(0xFFFBBF24)
private val AccentRed = Color(0xFFF87171)
private val TextPrimary = Color(0xFFF1F5F9)
private val TextSecondary = Color(0xFF94A3B8)
private val BorderSubtle = Color(0xFF253046)

class MainActivity : ComponentActivity() {
    private val notificationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AudioBridge.attachContext(this)
        requestNotificationPermissionIfNeeded()

        val probeData = runCatching { TvCapabilityProbe.probe(this) }.getOrDefault(emptyMap())
        val memoryTier = (probeData["memoryTier"] as? String)?.lowercase().orEmpty()
            .ifEmpty { "standard" }

        setContent {
            RwPlayerTvTheme {
                Step1SmokeTestScreen(
                    probeData = probeData,
                    memoryTier = memoryTier,
                    onLaunchPlayer = { videoUrl, subUrl, afrMode ->
                        launchNativePlayer(videoUrl, subUrl, memoryTier, afrMode)
                    },
                    onLaunchExternal = { videoUrl ->
                        val ok = ExternalPlayerLauncher.launch(
                            activity = this,
                            url = videoUrl,
                            title = "RwPlayer 烟雾测试",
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
        subtitleUrl: String,
        memoryTier: String,
        afrMode: String,
    ) {
        val cleanUrl = videoUrl.trim()
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_URL, cleanUrl)
            putExtra(PlayerActivity.EXTRA_TITLE, "Step 1.1 烟雾验证")
            putExtra(PlayerActivity.EXTRA_MEDIA_PATH, cleanUrl)
            putExtra(PlayerActivity.EXTRA_MEMORY_TIER, memoryTier)
            putExtra(PlayerActivity.EXTRA_HDR_MODE, "auto")
            putExtra(PlayerActivity.EXTRA_AFR_MODE, afrMode)
            putExtra(PlayerActivity.EXTRA_START_POSITION_MS, 0L)
            val cleanSub = subtitleUrl.trim()
            if (cleanSub.isNotEmpty()) {
                val arr = JSONArray().put(
                    JSONObject().apply {
                        put("url", cleanSub)
                        put("mimeType", inferSubtitleMime(cleanSub))
                        put("language", "zh")
                        put("label", "外挂测试字幕")
                    },
                )
                putExtra(PlayerActivity.EXTRA_EXTERNAL_SUBTITLES_JSON, arr.toString())
            }
        }
        runCatching { startActivity(intent) }.onFailure { err ->
            PlayerBridge.emitError(
                cleanUrl,
                err.javaClass.simpleName,
                "启动 PlayerActivity 失败: ${err.message.orEmpty()}",
            )
        }
    }

    private fun inferSubtitleMime(url: String): String {
        val clean = url.substringBefore('?').lowercase(Locale.US)
        return when {
            clean.endsWith(".ass") || clean.endsWith(".ssa") -> "text/x-ssa"
            clean.endsWith(".vtt") -> "text/vtt"
            else -> "application/x-subrip"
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

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun Step1SmokeTestScreen(
    probeData: Map<String, Any>,
    memoryTier: String,
    onLaunchPlayer: (videoUrl: String, subtitleUrl: String, afrMode: String) -> Unit,
    onLaunchExternal: (videoUrl: String) -> Unit,
    onExitApp: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val proxyState by CoreProxyNative.state.collectAsState()
    val audioState by AudioBridge.state.collectAsState()
    val playerState by PlayerBridge.state.collectAsState()

    var videoUrl by remember { mutableStateOf("") }
    var subtitleUrl by remember { mutableStateOf("") }
    var audioUrl by remember { mutableStateOf("") }
    var afrMode by remember { mutableStateOf(AfrController.MODE_SEAMLESS) }
    var proxyBusy by remember { mutableStateOf(false) }

    // 记录当前是否有输入框处于编辑态，避免返回键冲突
    var activeEditCount by remember { mutableIntStateOf(0) }
    val onFieldEditingChange: (Boolean) -> Unit = { editing ->
        activeEditCount = (activeEditCount + if (editing) 1 else -1).coerceAtLeast(0)
    }

    // 首屏默认焦点显式落在「启动代理」按钮上
    val startProxyFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        runCatching { startProxyFocusRequester.requestFocus() }
    }

    // 首页双击返回防误退提示状态机（2s 时间窗）
    val exitTracker = remember { DoubleBackExitTracker(windowMs = 2_000L) }
    var showExitPrompt by remember { mutableStateOf(false) }
    var hidePromptJob by remember { mutableStateOf<Job?>(null) }

    BackHandler(enabled = activeEditCount == 0) {
        when (exitTracker.onBackPressed(SystemClock.elapsedRealtime())) {
            DoubleBackExitTracker.Result.SHOW_PROMPT -> {
                showExitPrompt = true
                hidePromptJob?.cancel()
                hidePromptJob = scope.launch {
                    delay(exitTracker.windowMs)
                    showExitPrompt = false
                }
            }
            DoubleBackExitTracker.Result.EXIT -> {
                hidePromptJob?.cancel()
                showExitPrompt = false
                onExitApp()
            }
        }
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgCinema),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 36.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 顶部标题栏
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "RwPlayer TV · Step 1.1 原生验证壳",
                        color = TextPrimary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Jetpack Compose for TV + Rust JNI + Media3 FFmpeg (ON) + libass (OVERLAY_CANVAS)",
                        color = TextSecondary,
                        fontSize = 13.sp,
                    )
                }
                Text(
                    text = "ABI: ${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"}",
                    color = AccentBlue,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }

            // 1. 设备硬件与内存分档卡片
            CinemaCard(title = "1. 设备硬件与内存分档（TvCapabilityProbe）") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        InfoLine("实测总 RAM", "${"%.2f".format(Locale.US, totalMemGb)} GB  (档位: $memoryTier)")
                        InfoLine("Rust 分片池上限", "$poolLimitMb MB  (按档位 64 / 80 / 96 MB)")
                        InfoLine("ExoPlayer 缓冲硬上限", "$exoBufferMb MB  (按档位 24 / 32 / 48 MB)")
                        InfoLine("ASS 字形缓存上限", "$assCacheMb MB  (OVERLAY_CANVAS ≤1080p)")
                    }
                    Column(modifier = Modifier.weight(1.2f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        InfoLine("UI / 刷新率", "$uiRes · ${refreshRates}Hz")
                        InfoLine("HDR / DV", "$hdrTypes | P5=$dvP5 P7=$dvP7 P8=$dvP8")
                        InfoLine("视频硬解", "AV1=$hwAv1 · Tunneled HEVC=$tunneledHevc")
                        InfoLine("音频直通", passthrough)
                    }
                }
            }

            // 2. Rust core-proxy JNI 状态面板
            CinemaCard(
                title = "2. Rust core-proxy JNI 直连面板",
                borderColor = if (proxyState.loadError != null || proxyState.lastHealthOk == false) {
                    AccentRed
                } else {
                    BorderSubtle
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val statusColor = when {
                            proxyState.running && proxyState.lastHealthOk == true -> AccentGreen
                            proxyState.running -> AccentAmber
                            proxyState.loadError != null || proxyState.lastHealthOk == false -> AccentRed
                            else -> TextSecondary
                        }
                        Text(
                            text = if (proxyState.running) "● 运行中 127.0.0.1:${proxyState.port}（池上限 ${proxyState.poolLimitMb} MB）"
                            else "○ 未运行（${proxyState.lastMessage}）",
                            color = statusColor,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "JNI 加载=${proxyState.libraryLoaded} · 健康探活=${proxyState.lastHealthOk ?: "未检测"}",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                        proxyState.loadError?.takeIf { it.isNotBlank() }?.let { err ->
                            Text(
                                text = "JNI 异常详情: $err",
                                color = AccentRed,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvActionButton(
                            label = if (proxyBusy) "执行中..." else "启动代理",
                            accent = AccentBlue,
                            enabled = !proxyBusy,
                            modifier = Modifier.focusRequester(startProxyFocusRequester),
                            onClick = {
                                proxyBusy = true
                                scope.launch {
                                    try {
                                        val res = withContext(Dispatchers.IO) {
                                            CoreProxyNative.startForMemoryTier(memoryTier)
                                        }
                                        if (!res.ok) {
                                            PlayerBridge.emitError(
                                                "core-proxy",
                                                "PROXY_START_FAILED",
                                                res.error ?: "Rust 代理启动失败",
                                            )
                                        } else {
                                            PlayerBridge.emitWarning(
                                                "core-proxy",
                                                "Rust 代理已启动 127.0.0.1:${res.port}（${res.poolLimitMb} MB）",
                                            )
                                        }
                                    } catch (t: Throwable) {
                                        CoreProxyNative.reportFailure("启动代理", t)
                                        PlayerBridge.emitError(
                                            "core-proxy",
                                            t.javaClass.simpleName,
                                            t.message ?: "启动代理发生未预期异常",
                                        )
                                    } finally {
                                        proxyBusy = false
                                    }
                                }
                            },
                        )
                        TvActionButton(
                            label = "健康探活",
                            accent = AccentGreen,
                            enabled = !proxyBusy,
                            onClick = {
                                proxyBusy = true
                                scope.launch {
                                    try {
                                        val health = withContext(Dispatchers.IO) {
                                            CoreProxyNative.healthCheck()
                                        }
                                        if (!health.ok) {
                                            PlayerBridge.emitError(
                                                "core-proxy",
                                                "PROXY_HEALTH_FAILED",
                                                health.error ?: "健康探活失败 (port=${health.port}, tcp=${health.tcpReachable})",
                                            )
                                        } else {
                                            PlayerBridge.emitWarning(
                                                "core-proxy",
                                                "健康探活通过 127.0.0.1:${health.port}",
                                            )
                                        }
                                    } catch (t: Throwable) {
                                        CoreProxyNative.reportFailure("健康探活", t)
                                        PlayerBridge.emitError(
                                            "core-proxy",
                                            t.javaClass.simpleName,
                                            t.message ?: "健康探活发生未预期异常",
                                        )
                                    } finally {
                                        proxyBusy = false
                                    }
                                }
                            },
                        )
                        TvActionButton(
                            label = "停止代理",
                            accent = AccentRed,
                            enabled = !proxyBusy,
                            onClick = {
                                proxyBusy = true
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            CoreProxyNative.stop()
                                        }
                                        PlayerBridge.emitWarning("core-proxy", "Rust 代理已停止")
                                    } catch (t: Throwable) {
                                        CoreProxyNative.reportFailure("停止代理", t)
                                        PlayerBridge.emitError(
                                            "core-proxy",
                                            t.javaClass.simpleName,
                                            t.message ?: "停止代理发生未预期异常",
                                        )
                                    } finally {
                                        proxyBusy = false
                                    }
                                }
                            },
                        )
                    }
                }
            }

            // 3. 视频播放烟雾测试区
            CinemaCard(title = "3. 视频播放烟雾测试区（PlayerActivity · 支持 4K HDR / ASS / PGS）") {
                RwTvTextField(
                    label = "视频直链 URL（HTTPS 或本地 http://127.0.0.1 代理地址）",
                    value = videoUrl,
                    placeholder = "https://example.com/demo-4k-hdr.mkv",
                    onValueChange = { videoUrl = it },
                    onEditingChange = onFieldEditingChange,
                )
                RwTvTextField(
                    label = "外挂字幕 URL（可选，支持 .ass / .ssa / .srt / .vtt）",
                    value = subtitleUrl,
                    placeholder = "https://example.com/demo.ass",
                    onValueChange = { subtitleUrl = it },
                    onEditingChange = onFieldEditingChange,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvActionButton(
                        label = "启动 PlayerActivity",
                        accent = AccentBlue,
                        onClick = { onLaunchPlayer(videoUrl, subtitleUrl, afrMode) },
                    )
                    TvActionButton(
                        label = "外部播放器打开",
                        accent = AccentAmber,
                        onClick = { onLaunchExternal(videoUrl) },
                    )
                    TvActionButton(
                        label = "AFR: $afrMode",
                        accent = TextSecondary,
                        onClick = {
                            afrMode = when (afrMode) {
                                AfrController.MODE_SEAMLESS -> AfrController.MODE_FORCE
                                AfrController.MODE_FORCE -> AfrController.MODE_OFF
                                else -> AfrController.MODE_SEAMLESS
                            }
                        },
                    )
                    TvActionButton(
                        label = "填入本地代理占位",
                        accent = TextSecondary,
                        onClick = {
                            val port = if (proxyState.port > 0) proxyState.port else 0
                            val token = proxyState.token.ifEmpty { "<token>" }
                            videoUrl = if (port > 0) "http://127.0.0.1:$port/stream/$token/<media_id>.mkv"
                            else "http://127.0.0.1:<port>/stream/<token>/<media_id>.mkv"
                        },
                    )
                }
            }

            // 4. 无损后台音乐烟雾测试区
            CinemaCard(title = "4. 无损后台音乐烟雾测试区（RwAudioService · mediaPlayback）") {
                RwTvTextField(
                    label = "音频直链 URL（FLAC / ALAC / WAV / MP3 等，切回桌面验证持续播音）",
                    value = audioUrl,
                    placeholder = "https://example.com/lossless.flac",
                    onValueChange = { audioUrl = it },
                    onEditingChange = onFieldEditingChange,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvActionButton(
                            label = "启动播音",
                            accent = AccentGreen,
                            onClick = { AudioBridge.playSingle(audioUrl) },
                        )
                        TvActionButton(
                            label = if (audioState.isPlaying) "暂停" else "继续",
                            accent = AccentBlue,
                            onClick = { AudioBridge.togglePlayPause() },
                        )
                        TvActionButton(
                            label = "停止",
                            accent = AccentRed,
                            onClick = { AudioBridge.stop() },
                        )
                    }
                    Text(
                        text = "状态=${audioState.state} | playing=${audioState.isPlaying} | " +
                            "${audioState.positionMs / 1000}s/${audioState.durationMs / 1000}s | " +
                            "${audioState.codec.ifEmpty { "—" }} ${audioState.sampleRate}Hz ${audioState.bitDepth}bit" +
                            (audioState.lastErrorMessage?.let { " | ERR: $it" }.orEmpty()),
                        color = if (audioState.lastErrorMessage != null) AccentRed else TextSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            // 5. 最近一次播放器事件/错误诊断条
            CinemaCard(
                title = "5. 最近播放器 / JNI 事件与错误诊断（PlayerBridge StateFlow）",
                borderColor = if (playerState.lastErrorMessage != null) AccentRed else BorderSubtle,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = playerState.lastEventSummary,
                            color = if (playerState.lastErrorMessage != null) AccentRed else TextPrimary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                        Text(
                            text = "codec=${playerState.codec} · ${playerState.width}x${playerState.height} · " +
                                "${playerState.colorSpace} · closeReason=${playerState.lastCloseReason ?: "—"}",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    TvActionButton(
                        label = "清空诊断",
                        accent = TextSecondary,
                        onClick = { PlayerBridge.clearDiagnostics() },
                    )
                }
            }
        }

        // 底部双击返回防误退浮动胶囊（不抢占焦点）
        RwFloatingHintPill(
            visible = showExitPrompt,
            message = "再按一次返回键退出 RwPlayer",
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 28.dp),
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun CinemaCard(
    title: String,
    borderColor: Color = BorderSubtle,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = SurfaceDefaults.colors(containerColor = CardSurface),
        border = Border(border = BorderStroke(1.dp, borderColor)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                color = AccentBlue,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            content()
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row {
        Text(
            text = "$label：",
            color = TextSecondary,
            fontSize = 12.sp,
        )
        Text(
            text = value,
            color = TextPrimary,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun TvActionButton(
    label: String,
    accent: Color,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = ButtonDefaults.colors(
            containerColor = CardSurfaceElevated,
            contentColor = TextPrimary,
            focusedContainerColor = accent,
            focusedContentColor = Color(0xFF04111D),
        ),
        border = ButtonDefaults.border(
            border = Border(border = BorderStroke(1.dp, accent.copy(alpha = 0.55f))),
            focusedBorder = Border(border = BorderStroke(2.5.dp, Color.White)),
        ),
        scale = ButtonDefaults.scale(focusedScale = 1.06f),
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
