package io.github.ryanwang2333.rw_player.ui.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.audio.AudioBridge
import io.github.ryanwang2333.rw_player.player.PlayerActivity
import io.github.ryanwang2333.rw_player.player.PlayerBridge
import io.github.ryanwang2333.rw_player.player.SubtitleAssController
import io.github.ryanwang2333.rw_player.proxy.CoreProxyNative
import io.github.ryanwang2333.rw_player.ui.components.RwBadgeTone
import io.github.ryanwang2333.rw_player.ui.components.RwMetaBadge
import io.github.ryanwang2333.rw_player.ui.components.RwTvActionButton
import io.github.ryanwang2333.rw_player.ui.components.RwTvTextField
import io.github.ryanwang2333.rw_player.ui.focus.RwTvFocusColumn
import io.github.ryanwang2333.rw_player.ui.focus.RwTvFocusRow
import io.github.ryanwang2333.rw_player.ui.focus.RwTvFocusSlot
import io.github.ryanwang2333.rw_player.ui.focus.RwTvInfoCard
import io.github.ryanwang2333.rw_player.ui.focus.TvRowEntryPolicy
import io.github.ryanwang2333.rw_player.ui.focus.rememberRwTvFocusColumnState
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import io.github.ryanwang2333.rw_player.ui.image.RwImageLoader
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.tabularTextStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 暗黑影院版硬件分档 / Rust JNI / 系统事件诊断页（无衬线 tnum 数字排版）。
 */
@Composable
fun DiagnosticsScreen(
    probeData: Map<String, Any>,
    memoryTier: String,
    proxyState: CoreProxyNative.ProxyState,
    audioState: AudioBridge.AudioStateSnapshot,
    playerState: PlayerBridge.PlayerSnapshot,
    focusSignal: Int,
    onExitLeft: () -> Unit,
    onLaunchDirectPlayer: (url: String, subUrl: String) -> Unit,
    onLaunchExternal: (url: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var videoUrl by remember { mutableStateOf("") }
    var subtitleUrl by remember { mutableStateOf("") }
    var proxyBusy by remember { mutableStateOf(false) }

    val colState = rememberRwTvFocusColumnState(
        "hw_info",
        "proxy_info",
        "proxy_actions",
        "video_url",
        "sub_url",
        "video_actions",
        "player_diag",
        "clear_row",
    )

    LaunchedEffect(focusSignal) {
        withFrameNanos { }
        withFrameNanos { }
        colState.requestRow("proxy_actions")
    }

    val totalMemBytes = (probeData["totalMemBytes"] as? Number)?.toLong() ?: 0L
    val totalMemGb = totalMemBytes / (1024.0 * 1024.0 * 1024.0)
    val poolLimitMb = CoreProxyNative.poolLimitMbForTier(memoryTier)
    val exoBufferMb = PlayerActivity.resolveBufferMb(memoryTier)
    val assCacheMb = SubtitleAssController.cacheSizeMbForTier(memoryTier)
    val imgQuota = RwImageLoader.quota()
    val hdrTypes = (probeData["hdrTypes"] as? List<*>)?.joinToString(", ").orEmpty().ifEmpty { "SDR" }
    val dvP5 = probeData["dvSupportsP5"] == true
    val dvP7 = probeData["dvSupportsP7"] == true
    val dvP8 = probeData["dvSupportsP8"] == true
    val hwAv1 = probeData["hasHwAv1"] == true
    val tunneledHevc = probeData["hasTunneledHevc"] == true
    val uiRes = "${probeData["uiWidthPx"] ?: 0}×${probeData["uiHeightPx"] ?: 0}"
    val refreshRates = (probeData["refreshRates"] as? List<*>)?.joinToString("/") ?: "—"
    @Suppress("UNCHECKED_CAST")
    val passthrough = (probeData["audioPassthrough"] as? Map<String, Boolean>)
        ?.filterValues { it }?.keys?.joinToString(", ")
        .orEmpty()
        .ifEmpty { "PCM / FFmpeg 软解" }

    val pageScroll = rememberScrollState()

    RwTvFocusColumn(
        state = colState,
        modifier = Modifier
            .fillMaxSize()
            .background(RwTvColors.Background)
            .verticalScroll(pageScroll)
            .padding(horizontal = 36.dp, vertical = 24.dp),
        verticalSpacing = 12.dp,
    ) { state ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "系统诊断",
                color = RwTvColors.OnSurface,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
            )
            RwMetaBadge(
                text = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
                tone = RwBadgeTone.ACCENT,
            )
        }

        RwTvFocusSlot(
            state,
            "hw_info",
            modifier = Modifier.onFocusChanged {
                if (it.hasFocus && pageScroll.value > 0) scope.launch { pageScroll.animateScrollTo(0) }
            },
        ) { nav ->
            RwTvInfoCard(
                title = "硬件能力与内存分档",
                rowNav = nav,
                accentColor = RwTvColors.Primary,
                borderColor = RwTvColors.RimBorder,
            ) {
                DiagLine("总 RAM", "${"%.2f".format(Locale.US, totalMemGb)} GB · 档位 $memoryTier")
                DiagLine(
                    "内存硬限",
                    "Rust ${poolLimitMb} MB · Exo ${exoBufferMb} MB · ASS ${assCacheMb} MB · Coil ${(imgQuota.memoryMaxPercent * 100).toInt()}% / ${imgQuota.diskMaxBytes / (1024 * 1024)} MB",
                )
                DiagLine("显示与 HDR", "$uiRes · ${refreshRates} Hz · $hdrTypes · P5=$dvP5 P7=$dvP7 P8=$dvP8")
                DiagLine("解码与直通", "AV1=$hwAv1 · Tunneled HEVC=$tunneledHevc · $passthrough")
            }
        }

        RwTvFocusSlot(state, "proxy_info") { nav ->
            RwTvInfoCard(
                title = "Rust core-proxy JNI 状态",
                rowNav = nav,
                accentColor = RwTvColors.Primary,
                borderColor = if (proxyState.loadError != null || proxyState.lastHealthOk == false) {
                    RwTvColors.ErrorStrong.copy(alpha = 0.6f)
                } else {
                    RwTvColors.RimBorder
                },
            ) {
                Text(
                    text = if (proxyState.running) "运行中 127.0.0.1:${proxyState.port} · 池上限 ${proxyState.poolLimitMb} MB"
                    else "未运行 · ${proxyState.lastMessage}",
                    color = if (proxyState.running) RwTvColors.StatusOnlineLight else RwTvColors.OnSurfaceVariant,
                    fontSize = 13.sp,
                    style = tabularTextStyle(FontWeight.Medium),
                )
                Text(
                    text = "JNI=${proxyState.libraryLoaded} · 探活=${proxyState.lastHealthOk ?: "未检测"} · 音乐=${audioState.state} ${audioState.sampleRate} Hz ${audioState.bitDepth} bit",
                    color = RwTvColors.TextMuted,
                    fontSize = 12.sp,
                    style = tabularTextStyle(FontWeight.Normal),
                )
                proxyState.loadError?.takeIf { it.isNotBlank() }?.let { err ->
                    Text(text = err, color = RwTvColors.Error, fontSize = 12.sp)
                }
            }
        }

        RwTvFocusSlot(state, "proxy_actions") { nav ->
            RwTvFocusRow(rowNav = nav, policy = TvRowEntryPolicy.FirstItem) { firstReq ->
                RwTvActionButton(
                    label = if (proxyBusy) "执行中..." else "启动代理",
                    accent = RwTvColors.Primary,
                    enabled = !proxyBusy,
                    modifier = Modifier
                        .focusRequester(firstReq)
                        .rwHorizontalBoundary(true, false, onExitLeft = onExitLeft),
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
                    accent = RwTvColors.StatusOnline,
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
                    accent = RwTvColors.Tertiary,
                    enabled = !proxyBusy,
                    onClick = { scope.launch(Dispatchers.IO) { CoreProxyNative.resetNetwork() } },
                )
                RwTvActionButton(
                    label = "停止代理",
                    accent = RwTvColors.ErrorStrong,
                    enabled = !proxyBusy,
                    modifier = Modifier.rwHorizontalBoundary(false, true),
                    onClick = { scope.launch(Dispatchers.IO) { CoreProxyNative.stop() } },
                )
            }
        }

        RwTvFocusSlot(state, "video_url") {
            RwTvTextField(
                label = "直链视频地址",
                value = videoUrl,
                focusAccent = RwTvColors.Primary,
                onExitLeft = onExitLeft,
                onValueChange = { videoUrl = it },
            )
        }

        RwTvFocusSlot(state, "sub_url") {
            RwTvTextField(
                label = "外挂字幕地址",
                value = subtitleUrl,
                focusAccent = RwTvColors.Primary,
                onExitLeft = onExitLeft,
                onValueChange = { subtitleUrl = it },
            )
        }

        RwTvFocusSlot(state, "video_actions") { nav ->
            RwTvFocusRow(rowNav = nav, policy = TvRowEntryPolicy.FirstItem) { firstReq ->
                RwTvActionButton(
                    label = "内置播片",
                    accent = RwTvColors.Primary,
                    modifier = Modifier
                        .focusRequester(firstReq)
                        .rwHorizontalBoundary(true, false, onExitLeft = onExitLeft),
                    onClick = { onLaunchDirectPlayer(videoUrl, subtitleUrl) },
                )
                RwTvActionButton(
                    label = "外部播放",
                    accent = RwTvColors.Tertiary,
                    modifier = Modifier.rwHorizontalBoundary(false, true),
                    onClick = { onLaunchExternal(videoUrl) },
                )
            }
        }

        RwTvFocusSlot(state, "player_diag") { nav ->
            RwTvInfoCard(
                title = "最近播放器与系统事件",
                rowNav = nav,
                accentColor = RwTvColors.Primary,
                borderColor = if (playerState.lastErrorMessage != null) RwTvColors.ErrorStrong.copy(alpha = 0.6f) else RwTvColors.RimBorder,
            ) {
                Text(
                    text = playerState.lastEventSummary,
                    color = if (playerState.lastErrorMessage != null) RwTvColors.Error else RwTvColors.OnSurface,
                    fontSize = 13.sp,
                    style = tabularTextStyle(FontWeight.Normal),
                )
                Text(
                    text = "${playerState.codec.ifBlank { "—" }} · ${playerState.width}×${playerState.height} · ${playerState.colorSpace.ifBlank { "—" }} · ${playerState.lastCloseReason ?: "—"}",
                    color = RwTvColors.TextMuted,
                    fontSize = 12.sp,
                    style = tabularTextStyle(FontWeight.Normal),
                )
            }
        }

        RwTvFocusSlot(state, "clear_row") { nav ->
            RwTvFocusRow(rowNav = nav, policy = TvRowEntryPolicy.FirstItem) { firstReq ->
                RwTvActionButton(
                    label = "清空日志",
                    accent = RwTvColors.OnSurfaceVariant,
                    modifier = Modifier
                        .focusRequester(firstReq)
                        .rwHorizontalBoundary(true, true, onExitLeft = onExitLeft),
                    onClick = { PlayerBridge.clearDiagnostics() },
                )
            }
        }
    }
}

@Composable
private fun DiagLine(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = label, color = RwTvColors.TextMuted, fontSize = 12.sp)
        Text(
            text = value,
            color = RwTvColors.OnSurface,
            fontSize = 12.sp,
            style = tabularTextStyle(FontWeight.Normal),
        )
    }
}
