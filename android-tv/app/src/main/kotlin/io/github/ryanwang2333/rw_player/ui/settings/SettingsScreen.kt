package io.github.ryanwang2333.rw_player.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.data.AppSettings
import io.github.ryanwang2333.rw_player.data.CatalogViewHelpers
import io.github.ryanwang2333.rw_player.data.ConfigTransferCodec
import io.github.ryanwang2333.rw_player.data.LanPairingServer
import io.github.ryanwang2333.rw_player.external.ExternalPlayerLauncher
import io.github.ryanwang2333.rw_player.player.AfrController
import io.github.ryanwang2333.rw_player.ui.components.RwBadgeTone
import io.github.ryanwang2333.rw_player.ui.components.RwMetaBadge
import io.github.ryanwang2333.rw_player.ui.components.RwQrCodeImage
import io.github.ryanwang2333.rw_player.ui.components.RwTvButton
import io.github.ryanwang2333.rw_player.ui.components.RwTvButtonStyle
import io.github.ryanwang2333.rw_player.ui.components.RwTvConfirmDialog
import io.github.ryanwang2333.rw_player.ui.components.RwTvTextField
import io.github.ryanwang2333.rw_player.ui.focus.ProvideRwTvPivotScroll
import io.github.ryanwang2333.rw_player.ui.focus.RwTvInfoCard
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.tabularTextStyle
import io.github.ryanwang2333.rw_player.update.TvSelfUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 1:1 对齐 Windows 桌面端 `settings_page.dart` + `sources_page.dart` 的 4 分组设置页：
 * 1. OpenList 连接（明面 3 框 + 扫码配对 + 离线导入导出 + 可折叠高级设置）；
 * 2. 播放与字幕（音轨/字幕语言、缩放、画面比例、连播开关、AFR、HDR、首选外部播放器）；
 * 3. 存储与数据（音乐根目录、缓存占用统计与清理、清空历史、重置全部数据）；
 * 4. 关于与更新（版本信息、应用内自更新检测、跳转诊断）。
 */
@Composable
fun SettingsScreen(
    savedSettings: AppSettings,
    probedMemoryTier: String = "standard",
    catalogItemCount: Int,
    proxyRunning: Boolean,
    proxyPort: Int,
    cacheBytes: Long,
    historyCount: Int,
    statusMessage: String,
    statusOk: Boolean?,
    busy: Boolean,
    focusSignal: Int,
    onExitLeft: () -> Unit,
    onSaveOnly: (AppSettings) -> Unit,
    onSaveAndTest: (AppSettings) -> Unit,
    onClearSettings: () -> Unit,
    onClearCaches: () -> Unit,
    onClearHistory: () -> Unit,
    onResetAllData: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onHint: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    var baseUrl by remember(savedSettings.baseUrl) {
        mutableStateOf(AppSettings.initialServerUrlInput(savedSettings.baseUrl))
    }
    var username by remember(savedSettings.username) { mutableStateOf(savedSettings.username) }
    var password by remember(savedSettings.password) { mutableStateOf(savedSettings.password) }
    var token by remember(savedSettings.token) { mutableStateOf(savedSettings.token) }
    var catalogUrl by remember(savedSettings.catalogUrl) { mutableStateOf(savedSettings.catalogUrl) }
    var catalogToken by remember(savedSettings.catalogToken) { mutableStateOf(savedSettings.catalogToken) }
    var musicRoot by remember(savedSettings.musicRootPath) { mutableStateOf(savedSettings.musicRootPath) }
    var rootPath by remember(savedSettings.rootPath) { mutableStateOf(savedSettings.rootPath) }
    var mode by remember(savedSettings.mode) { mutableStateOf(savedSettings.mode) }
    var bypassProxy by remember(savedSettings.bypassSystemProxy) { mutableStateOf(savedSettings.bypassSystemProxy) }
    var afrMode by remember(savedSettings.afrMode) { mutableStateOf(savedSettings.afrMode) }
    var hdrMode by remember(savedSettings.hdrMode) { mutableStateOf(savedSettings.hdrMode) }
    var externalPkg by remember(savedSettings.externalPlayerPackage) { mutableStateOf(savedSettings.externalPlayerPackage) }
    var prefAudioLang by remember(savedSettings.preferredAudioLang) { mutableStateOf(savedSettings.preferredAudioLang) }
    var prefSubLang by remember(savedSettings.preferredSubtitleLang) { mutableStateOf(savedSettings.preferredSubtitleLang) }
    var subScale by remember(savedSettings.subtitleScale) { mutableFloatStateOf(savedSettings.subtitleScale) }
    var autoPlayNext by remember(savedSettings.autoPlayNextEpisode) { mutableStateOf(savedSettings.autoPlayNextEpisode) }
    var aspectMode by remember(savedSettings.aspectRatioMode) { mutableStateOf(savedSettings.aspectRatioMode) }
    var cacheTierOverride by remember(savedSettings.cacheTierOverride) { mutableStateOf(savedSettings.cacheTierOverride) }

    var showAdvanced by remember { mutableStateOf(false) }
    var showLanPairingDialog by remember { mutableStateOf(false) }
    var showConfigTransferDialog by remember { mutableStateOf(false) }
    var showClearConnConfirm by remember { mutableStateOf(false) }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }
    var showResetAllConfirm by remember { mutableStateOf(false) }

    var updateStatus by remember { mutableStateOf<String?>(null) }
    var updateUrl by remember { mutableStateOf<String?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }

    val installedPlayers = remember {
        runCatching { ExternalPlayerLauncher.listInstalledExternalPlayers(context) }.getOrDefault(emptyList())
    }
    val versionInfo = remember { runCatching { TvSelfUpdater.getAppVersionInfo(context) }.getOrDefault(emptyMap()) }
    val versionName = (versionInfo["versionName"] as? String).orEmpty().ifEmpty { "0.3.0-tv" }

    fun buildDraft(): AppSettings = savedSettings.copy(
        baseUrl = baseUrl,
        username = username,
        password = password,
        token = token,
        catalogUrl = catalogUrl,
        catalogToken = catalogToken,
        musicRootPath = musicRoot,
        rootPath = rootPath,
        mode = mode,
        bypassSystemProxy = bypassProxy,
        afrMode = afrMode,
        hdrMode = hdrMode,
        externalPlayerPackage = externalPkg,
        preferredAudioLang = prefAudioLang,
        preferredSubtitleLang = prefSubLang,
        subtitleScale = subScale,
        autoPlayNextEpisode = autoPlayNext,
        aspectRatioMode = aspectMode,
        cacheTierOverride = cacheTierOverride,
    )

    val statusFocus = remember { FocusRequester() }
    val baseUrlFocus = remember { FocusRequester() }
    val usernameFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val connectBtnFocus = remember { FocusRequester() }
    val advToggleFocus = remember { FocusRequester() }
    val rootPathFocus = remember { FocusRequester() }
    val tokenFocus = remember { FocusRequester() }
    val catalogUrlFocus = remember { FocusRequester() }
    val catalogTokenFocus = remember { FocusRequester() }
    val advModeFocus = remember { FocusRequester() }
    val playRow1Focus = remember { FocusRequester() }
    val playRow2Focus = remember { FocusRequester() }
    val playRow3Focus = remember { FocusRequester() }
    val musicRootFocus = remember { FocusRequester() }
    val storageRowFocus = remember { FocusRequester() }
    val aboutRowFocus = remember { FocusRequester() }

    val pageScroll = rememberScrollState()

    LaunchedEffect(focusSignal) {
        withFrameNanos { }
        withFrameNanos { }
        val target = if (savedSettings.isConfigured) statusFocus else baseUrlFocus
        runCatching { target.requestFocus() }
        withFrameNanos { }
        withFrameNanos { }
        if (pageScroll.value > 0) {
            pageScroll.scrollTo(0)
        }
    }

    ProvideRwTvPivotScroll {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(RwTvColors.Background)
                .verticalScroll(pageScroll)
                .padding(horizontal = 36.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "设置与连接",
                    color = RwTvColors.OnSurface,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                )
                val badgeText = when {
                    statusOk == true && catalogItemCount > 0 -> "已连接 · 片库 $catalogItemCount 部"
                    proxyRunning -> "代理 :$proxyPort"
                    else -> "未连接"
                }
                RwMetaBadge(
                    text = badgeText,
                    tone = if (statusOk == true) RwBadgeTone.ONLINE else RwBadgeTone.NEUTRAL,
                )
            }

            // ========== 分组 1：OpenList 连接 ==========
            SectionTitle("OpenList 连接")

            RwTvInfoCard(
                title = "连接状态",
                accentColor = RwTvColors.Primary,
                borderColor = when (statusOk) {
                    true -> RwTvColors.StatusOnline.copy(alpha = 0.55f)
                    false -> RwTvColors.ErrorStrong.copy(alpha = 0.55f)
                    null -> RwTvColors.RimBorder
                },
                onExitLeft = onExitLeft,
                modifier = Modifier
                    .focusRequester(statusFocus)
                    .onFocusChanged {
                        if (it.hasFocus) {
                            scope.launch {
                                withFrameNanos { }
                                if (pageScroll.value > 0) pageScroll.animateScrollTo(0)
                            }
                        }
                    }
                    .focusProperties {
                        up = FocusRequester.Cancel
                        down = baseUrlFocus
                    },
            ) {
                Text(
                    text = statusMessage,
                    color = when (statusOk) {
                        true -> RwTvColors.StatusOnlineLight
                        false -> RwTvColors.Error
                        null -> RwTvColors.OnSurfaceVariant
                    },
                    fontSize = 13.sp,
                    style = tabularTextStyle(FontWeight.Normal),
                )
            }

            RwTvTextField(
                label = "服务器地址",
                value = baseUrl,
                upTarget = statusFocus,
                downTarget = usernameFocus,
                onExitLeft = onExitLeft,
                modifier = Modifier.focusRequester(baseUrlFocus),
                onValueChange = { baseUrl = it },
            )

            RwTvTextField(
                label = "用户名",
                value = username,
                upTarget = baseUrlFocus,
                downTarget = passwordFocus,
                onExitLeft = onExitLeft,
                modifier = Modifier.focusRequester(usernameFocus),
                onValueChange = { username = it },
            )

            RwTvTextField(
                label = "密码",
                value = password,
                isPassword = true,
                upTarget = usernameFocus,
                downTarget = connectBtnFocus,
                onExitLeft = onExitLeft,
                modifier = Modifier.focusRequester(passwordFocus),
                onValueChange = { password = it },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup()
                    .focusProperties {
                        up = passwordFocus
                        down = advToggleFocus
                    },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RwTvButton(
                    label = if (busy) "正在连接..." else "保存并测试连接",
                    style = RwTvButtonStyle.PRIMARY,
                    enabled = !busy,
                    modifier = Modifier
                        .focusRequester(connectBtnFocus)
                        .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = onExitLeft),
                    onClick = { onSaveAndTest(buildDraft()) },
                )
                RwTvButton(
                    label = "手机扫码配对",
                    style = RwTvButtonStyle.SECONDARY,
                    onClick = { showLanPairingDialog = true },
                )
                RwTvButton(
                    label = "离线导入/导出",
                    style = RwTvButtonStyle.SECONDARY,
                    onClick = { showConfigTransferDialog = true },
                )
                RwTvButton(
                    label = "仅保存",
                    style = RwTvButtonStyle.SECONDARY,
                    enabled = !busy,
                    onClick = { onSaveOnly(buildDraft()) },
                )
                if (savedSettings.isConfigured) {
                    RwTvButton(
                        label = "清除配置",
                        style = RwTvButtonStyle.DESTRUCTIVE,
                        enabled = !busy,
                        modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                        onClick = { showClearConnConfirm = true },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RwTvButton(
                    label = if (showAdvanced) "▾ 收起高级连接与索引设置" else "▸ 展开高级连接与索引设置",
                    style = RwTvButtonStyle.SECONDARY,
                    modifier = Modifier
                        .focusRequester(advToggleFocus)
                        .focusProperties {
                            up = connectBtnFocus
                            down = if (showAdvanced) advModeFocus else playRow1Focus
                        }
                        .rwHorizontalBoundary(isFirst = true, isLast = true, onExitLeft = onExitLeft),
                    onClick = { showAdvanced = !showAdvanced },
                )
            }

            AnimatedVisibility(
                visible = showAdvanced,
                enter = fadeIn(tween(180)) + expandVertically(tween(200)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(160)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(RwTvColors.SurfaceLow)
                        .border(1.dp, RwTvColors.RimBorder, RoundedCornerShape(14.dp))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusGroup()
                            .focusProperties {
                                up = advToggleFocus
                                down = rootPathFocus
                            },
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        RwTvButton(
                            label = if (mode == AppSettings.MODE_WEBDAV) "协议: WebDAV" else "协议: OpenList API",
                            style = RwTvButtonStyle.SECONDARY,
                            modifier = Modifier
                                .focusRequester(advModeFocus)
                                .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = onExitLeft),
                            onClick = {
                                mode = if (mode == AppSettings.MODE_WEBDAV) AppSettings.MODE_OPENLIST_API else AppSettings.MODE_WEBDAV
                            },
                        )
                        val proxyLabel = when (bypassProxy) {
                            null -> "代理分流: 自动"
                            true -> "代理分流: 强制直连"
                            false -> "代理分流: 允许系统代理"
                        }
                        RwTvButton(
                            label = proxyLabel,
                            style = RwTvButtonStyle.SECONDARY,
                            modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                            onClick = {
                                bypassProxy = when (bypassProxy) {
                                    null -> true
                                    true -> false
                                    false -> null
                                }
                            },
                        )
                    }

                    RwTvTextField(
                        label = "根目录路径",
                        value = rootPath,
                        upTarget = advModeFocus,
                        downTarget = tokenFocus,
                        onExitLeft = onExitLeft,
                        modifier = Modifier.focusRequester(rootPathFocus),
                        onValueChange = { rootPath = it },
                    )
                    RwTvTextField(
                        label = "手动 JWT Token（留空自动登录获取）",
                        value = token,
                        isPassword = true,
                        upTarget = rootPathFocus,
                        downTarget = catalogUrlFocus,
                        onExitLeft = onExitLeft,
                        modifier = Modifier.focusRequester(tokenFocus),
                        onValueChange = { token = it },
                    )
                    RwTvTextField(
                        label = "自定义片库索引 JSON 地址（留空即自动发现）",
                        value = catalogUrl,
                        upTarget = tokenFocus,
                        downTarget = catalogTokenFocus,
                        onExitLeft = onExitLeft,
                        modifier = Modifier.focusRequester(catalogUrlFocus),
                        onValueChange = { catalogUrl = it },
                    )
                    RwTvTextField(
                        label = "片库独立 Bearer Token（留空即复用 OpenList JWT）",
                        value = catalogToken,
                        isPassword = true,
                        upTarget = catalogUrlFocus,
                        downTarget = playRow1Focus,
                        onExitLeft = onExitLeft,
                        modifier = Modifier.focusRequester(catalogTokenFocus),
                        onValueChange = { catalogToken = it },
                    )
                }
            }

            // ========== 分组 2：播放与字幕 ==========
            SectionTitle("播放与字幕")

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup()
                    .focusProperties {
                        up = if (showAdvanced) catalogTokenFocus else advToggleFocus
                        down = playRow2Focus
                    },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val audioLangLabel = when (prefAudioLang) {
                    "zh" -> "优先音轨: 中文"
                    "en" -> "优先音轨: 英文"
                    "ja" -> "优先音轨: 日文"
                    else -> "优先音轨: 跟随片源"
                }
                RwTvButton(
                    label = audioLangLabel,
                    style = RwTvButtonStyle.SECONDARY,
                    modifier = Modifier
                        .focusRequester(playRow1Focus)
                        .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = onExitLeft),
                    onClick = {
                        prefAudioLang = when (prefAudioLang) {
                            "auto" -> "zh"
                            "zh" -> "en"
                            "en" -> "ja"
                            else -> "auto"
                        }
                        onSaveOnly(buildDraft())
                    },
                )

                val subLangLabel = when (prefSubLang) {
                    "zh" -> "优先字幕: 中文"
                    "en" -> "优先字幕: 英文"
                    "ja" -> "优先字幕: 日文"
                    "auto" -> "优先字幕: 默认"
                    else -> "优先字幕: 关闭"
                }
                RwTvButton(
                    label = subLangLabel,
                    style = RwTvButtonStyle.SECONDARY,
                    onClick = {
                        prefSubLang = when (prefSubLang) {
                            "zh" -> "en"
                            "en" -> "ja"
                            "ja" -> "auto"
                            "auto" -> "off"
                            else -> "zh"
                        }
                        onSaveOnly(buildDraft())
                    },
                )

                RwTvButton(
                    label = "字幕缩放: ${subScale}x",
                    style = RwTvButtonStyle.SECONDARY,
                    onClick = {
                        subScale = when {
                            subScale < 0.9f -> 1.0f
                            subScale < 1.1f -> 1.2f
                            subScale < 1.3f -> 1.4f
                            else -> 0.85f
                        }
                        onSaveOnly(buildDraft())
                    },
                )

                val aspectLabel = when (aspectMode) {
                    "16:9" -> "画面: 16:9"
                    "4:3" -> "画面: 4:3"
                    "21:9" -> "画面: 21:9"
                    "zoom" -> "画面: 铺满裁剪"
                    else -> "画面: 自动适应"
                }
                RwTvButton(
                    label = aspectLabel,
                    style = RwTvButtonStyle.SECONDARY,
                    modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                    onClick = {
                        aspectMode = when (aspectMode) {
                            "fit" -> "16:9"
                            "16:9" -> "4:3"
                            "4:3" -> "21:9"
                            "21:9" -> "zoom"
                            else -> "fit"
                        }
                        onSaveOnly(buildDraft())
                    },
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup()
                    .focusProperties {
                        up = playRow1Focus
                        down = playRow3Focus
                    },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RwTvButton(
                    label = if (autoPlayNext) "自动连播下集: 开" else "自动连播下集: 关",
                    style = if (autoPlayNext) RwTvButtonStyle.PRIMARY else RwTvButtonStyle.SECONDARY,
                    modifier = Modifier
                        .focusRequester(playRow2Focus)
                        .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = onExitLeft),
                    onClick = {
                        autoPlayNext = !autoPlayNext
                        onSaveOnly(buildDraft())
                    },
                )
                RwTvButton(
                    label = "AFR: $afrMode",
                    style = RwTvButtonStyle.SECONDARY,
                    onClick = {
                        afrMode = when (afrMode) {
                            AfrController.MODE_SEAMLESS -> AfrController.MODE_FORCE
                            AfrController.MODE_FORCE -> AfrController.MODE_OFF
                            else -> AfrController.MODE_SEAMLESS
                        }
                        onSaveOnly(buildDraft())
                    },
                )
                RwTvButton(
                    label = if (hdrMode == "hdr10_only") "HDR: 仅 HDR10" else "HDR: 自动",
                    style = RwTvButtonStyle.SECONDARY,
                    onClick = {
                        hdrMode = if (hdrMode == "auto") "hdr10_only" else "auto"
                        onSaveOnly(buildDraft())
                    },
                )
                val extLabel = installedPlayers.firstOrNull { it.packageName == externalPkg }?.label
                    ?: if (externalPkg.isNotBlank()) externalPkg else "系统选择"
                RwTvButton(
                    label = "外播: $extLabel",
                    style = RwTvButtonStyle.SECONDARY,
                    modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                    onClick = {
                        if (installedPlayers.isEmpty()) {
                            externalPkg = ""
                            onHint("未检测到兼容的第三方播放器")
                        } else {
                            val idx = installedPlayers.indexOfFirst { it.packageName == externalPkg }
                            externalPkg = if (idx < 0) installedPlayers.first().packageName
                            else if (idx == installedPlayers.lastIndex) ""
                            else installedPlayers[idx + 1].packageName
                            onSaveOnly(buildDraft())
                        }
                    },
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup()
                    .focusProperties {
                        up = playRow2Focus
                        down = musicRootFocus
                    },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val effectiveTier = AppSettings.resolveEffectiveMemoryTier(probedMemoryTier, cacheTierOverride)
                val tierLabel = when (cacheTierOverride) {
                    AppSettings.CACHE_TIER_LOW -> "缓存分级: 省内存 (low)"
                    AppSettings.CACHE_TIER_STANDARD -> "缓存分级: 标准 (standard)"
                    AppSettings.CACHE_TIER_HIGH -> "缓存分级: 高性能 (high)"
                    else -> "缓存分级: 自动 ($probedMemoryTier)"
                }
                RwTvButton(
                    label = tierLabel,
                    style = if (cacheTierOverride == AppSettings.CACHE_TIER_AUTO) {
                        RwTvButtonStyle.SECONDARY
                    } else {
                        RwTvButtonStyle.PRIMARY
                    },
                    modifier = Modifier
                        .focusRequester(playRow3Focus)
                        .rwHorizontalBoundary(isFirst = true, isLast = true, onExitLeft = onExitLeft),
                    onClick = {
                        cacheTierOverride = when (cacheTierOverride) {
                            AppSettings.CACHE_TIER_AUTO -> AppSettings.CACHE_TIER_STANDARD
                            AppSettings.CACHE_TIER_STANDARD -> AppSettings.CACHE_TIER_HIGH
                            AppSettings.CACHE_TIER_HIGH -> AppSettings.CACHE_TIER_LOW
                            else -> AppSettings.CACHE_TIER_AUTO
                        }
                        onSaveOnly(buildDraft())
                    },
                )
                val poolMb = io.github.ryanwang2333.rw_player.proxy.CoreProxyNative.poolLimitMbForTier(effectiveTier)
                val exoMb = io.github.ryanwang2333.rw_player.player.PlayerActivity.resolveBufferMb(effectiveTier)
                val chunkMb = io.github.ryanwang2333.rw_player.proxy.CoreProxyNative.CHUNK_SIZE_BYTES / (1024L * 1024L)
                RwMetaBadge(
                    text = "代理池 ${poolMb}MB · 播放缓冲 ${exoMb}MB · 分片 ${chunkMb}MB",
                    tone = RwBadgeTone.NEUTRAL,
                )
            }

            // ========== 分组 3：存储与数据 ==========
            SectionTitle("存储与数据")

            RwTvTextField(
                label = "音乐库根目录",
                value = musicRoot,
                upTarget = playRow3Focus,
                downTarget = storageRowFocus,
                onExitLeft = onExitLeft,
                modifier = Modifier.focusRequester(musicRootFocus),
                onValueChange = {
                    musicRoot = it
                    onSaveOnly(buildDraft())
                },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup()
                    .focusProperties {
                        up = musicRootFocus
                        down = aboutRowFocus
                    },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val cacheStr = CatalogViewHelpers.formatFileSize(cacheBytes).ifEmpty { "0 KB" }
                RwTvButton(
                    label = "清空缓存 ($cacheStr)",
                    style = RwTvButtonStyle.SECONDARY,
                    modifier = Modifier
                        .focusRequester(storageRowFocus)
                        .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = onExitLeft),
                    onClick = {
                        onClearCaches()
                        onHint("已清空海报图片与索引缓存")
                    },
                )
                RwTvButton(
                    label = "清空观看历史 ($historyCount)",
                    style = RwTvButtonStyle.SECONDARY,
                    onClick = { showClearHistoryConfirm = true },
                )
                RwTvButton(
                    label = "重置全部本地数据",
                    style = RwTvButtonStyle.DESTRUCTIVE,
                    modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                    onClick = { showResetAllConfirm = true },
                )
            }

            // ========== 分组 4：关于与更新 ==========
            SectionTitle("关于与更新")

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup()
                    .focusProperties {
                        up = storageRowFocus
                        down = FocusRequester.Cancel
                    },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RwTvButton(
                    label = if (checkingUpdate) "检查中..." else "检查更新 (v$versionName)",
                    style = RwTvButtonStyle.SECONDARY,
                    modifier = Modifier
                        .focusRequester(aboutRowFocus)
                        .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = onExitLeft),
                    onClick = {
                        if (!checkingUpdate) {
                            checkingUpdate = true
                            TvSelfUpdater.checkLatestRelease(context) { res ->
                                checkingUpdate = false
                                updateStatus = res.message
                                updateUrl = res.downloadUrl.takeIf { res.hasUpdate && it.isNotBlank() }
                                onHint(res.message)
                            }
                        }
                    },
                )
                if (!updateUrl.isNullOrBlank()) {
                    RwTvButton(
                        label = "立即下载更新",
                        style = RwTvButtonStyle.PRIMARY,
                        onClick = {
                            val target = updateUrl ?: return@RwTvButton
                            TvSelfUpdater.downloadAndInstallUpdate(
                                context = context,
                                rawUrl = target,
                                onProgress = { dl, total ->
                                    updateStatus = if (total > 0L) "下载中 ${(dl * 100 / total)}%" else "已下载 ${dl / 1024} KB"
                                },
                                onComplete = { result ->
                                    val msg = result["message"] as? String ?: "更新完成"
                                    updateStatus = msg
                                    onHint(msg)
                                },
                            )
                        },
                    )
                }
                RwTvButton(
                    label = "打开系统诊断",
                    style = RwTvButtonStyle.SECONDARY,
                    modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                    onClick = onOpenDiagnostics,
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = updateStatus ?: if (proxyRunning) "core-proxy :$proxyPort · 本地加密隔离" else "本地加密隔离",
                    color = RwTvColors.TextMuted,
                    fontSize = 12.sp,
                    style = tabularTextStyle(FontWeight.Normal),
                )
            }
        }
    }

    if (showLanPairingDialog) {
        LanPairingDialog(
            baseSettings = buildDraft(),
            onReceived = { paired ->
                showLanPairingDialog = false
                onSaveAndTest(paired)
                onHint("已接收手机推送的配置，正在连接...")
            },
            onClose = { showLanPairingDialog = false },
        )
    }

    if (showConfigTransferDialog) {
        ConfigTransferDialog(
            currentSettings = buildDraft(),
            onImported = { imported ->
                showConfigTransferDialog = false
                onSaveAndTest(imported)
                onHint("配置导入成功，正在同步片库...")
            },
            onClose = { showConfigTransferDialog = false },
            onHint = onHint,
        )
    }

    if (showClearConnConfirm) {
        RwTvConfirmDialog(
            title = "清除 OpenList 连接配置",
            message = "将清除服务器地址、账号、密码与 Token（本机观看历史与收藏夹不受影响）。",
            confirmLabel = "确认清除",
            onConfirm = {
                showClearConnConfirm = false
                onClearSettings()
            },
            onCancel = { showClearConnConfirm = false },
        )
    }

    if (showClearHistoryConfirm) {
        RwTvConfirmDialog(
            title = "清空观看历史",
            message = "将清除本机全部播放进度与续播记录。",
            confirmLabel = "确认清空",
            onConfirm = {
                showClearHistoryConfirm = false
                onClearHistory()
            },
            onCancel = { showClearHistoryConfirm = false },
        )
    }

    if (showResetAllConfirm) {
        RwTvConfirmDialog(
            title = "重置全部本地数据",
            message = "将彻底清除 OpenList 连接凭据、观看历史、收藏夹、红心歌单、字幕偏好与全部本地缓存，此操作不可撤销。",
            confirmLabel = "彻底重置",
            onConfirm = {
                showResetAllConfirm = false
                onResetAllData()
            },
            onCancel = { showResetAllConfirm = false },
        )
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title,
        color = RwTvColors.Primary,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 6.dp),
    )
}

@Composable
private fun LanPairingDialog(
    baseSettings: AppSettings,
    onReceived: (AppSettings) -> Unit,
    onClose: () -> Unit,
) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val server = remember { LanPairingServer() }
    var sessionInfo by remember { mutableStateOf<LanPairingServer.PairingSessionInfo?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var remainingSec by remember { mutableIntStateOf(180) }
    val closeFocus = remember { FocusRequester() }

    DisposableEffect(Unit) {
        val started = runCatching {
            server.start(
                baseSettings = baseSettings,
                onReceived = { parsed -> scope.launch(Dispatchers.Main) { onReceived(parsed) } },
                onTimeout = { scope.launch(Dispatchers.Main) { errorMsg = "配对窗口已超时关闭，请重新打开" } },
                onError = { err -> scope.launch(Dispatchers.Main) { errorMsg = err } },
            )
        }.getOrElse { err ->
            errorMsg = "启动局域网配对失败：${err.message.orEmpty()}"
            null
        }
        sessionInfo = started
        onDispose { server.stop() }
    }

    LaunchedEffect(sessionInfo) {
        withFrameNanos { }
        runCatching { closeFocus.requestFocus() }
        val expiresAt = sessionInfo?.expiresAtMs ?: return@LaunchedEffect
        while (true) {
            val left = ((expiresAt - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
            remainingSec = left
            if (left <= 0) break
            delay(1_000L)
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xAD05070B)),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .width(660.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(RwTvColors.SurfaceLow)
                    .border(1.dp, RwTvColors.RimBorderStrong, RoundedCornerShape(16.dp))
                    .padding(28.dp),
                horizontalArrangement = Arrangement.spacedBy(26.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                sessionInfo?.let { info ->
                    RwQrCodeImage(
                        content = info.qrUrl,
                        modifier = Modifier.size(210.dp),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "手机扫码配对",
                        color = RwTvColors.OnSurface,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "请确保手机与电视处于同一局域网，使用手机浏览器或微信扫码打开配置页并推送。",
                        color = RwTvColors.OnSurfaceVariant,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                    )
                    sessionInfo?.let { info ->
                        RwMetaBadge(
                            text = "PIN ${info.pin} · 剩余 ${remainingSec}s",
                            tone = RwBadgeTone.ACCENT,
                        )
                        Text(
                            text = info.qrUrl,
                            color = RwTvColors.TextMuted,
                            fontSize = 11.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = tabularTextStyle(FontWeight.Normal),
                        )
                    }
                    errorMsg?.let { err ->
                        Text(text = err, color = RwTvColors.Error, fontSize = 12.5.sp)
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    RwTvButton(
                        label = "取消配对",
                        style = RwTvButtonStyle.SECONDARY,
                        modifier = Modifier.focusRequester(closeFocus),
                        onClick = onClose,
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfigTransferDialog(
    currentSettings: AppSettings,
    onImported: (AppSettings) -> Unit,
    onClose: () -> Unit,
    onHint: (String) -> Unit,
) {
    var tab by remember { mutableStateOf("import") }
    var importUri by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var exportedUri by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val importTabFocus = remember { FocusRequester() }
    val exportTabFocus = remember { FocusRequester() }
    val uriInputFocus = remember { FocusRequester() }
    val passInputFocus = remember { FocusRequester() }
    val actionBtnFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { passInputFocus.requestFocus() }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xAD05070B)),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .width(680.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(RwTvColors.SurfaceLow)
                    .border(1.dp, RwTvColors.RimBorderStrong, RoundedCornerShape(16.dp))
                    .padding(26.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "离线加密配置迁移（互通桌面端）",
                        color = RwTvColors.OnSurface,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(
                        modifier = Modifier.focusGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RwTvButton(
                            label = "导入配置",
                            style = if (tab == "import") RwTvButtonStyle.PRIMARY else RwTvButtonStyle.SECONDARY,
                            modifier = Modifier
                                .focusRequester(importTabFocus)
                                .focusProperties { down = if (tab == "import") uriInputFocus else passInputFocus }
                                .rwHorizontalBoundary(isFirst = true, isLast = false),
                            onClick = { tab = "import"; errorMsg = null },
                        )
                        RwTvButton(
                            label = "导出配置",
                            style = if (tab == "export") RwTvButtonStyle.PRIMARY else RwTvButtonStyle.SECONDARY,
                            modifier = Modifier
                                .focusRequester(exportTabFocus)
                                .focusProperties { down = if (tab == "import") uriInputFocus else passInputFocus }
                                .rwHorizontalBoundary(isFirst = false, isLast = true),
                            onClick = { tab = "export"; errorMsg = null },
                        )
                    }
                }

                if (tab == "import") {
                    RwTvTextField(
                        label = "配置短串 (rwplayer://import?v=2&d=...)",
                        placeholder = "粘贴来自 Windows 桌面端导出的短串",
                        value = importUri,
                        upTarget = importTabFocus,
                        downTarget = passInputFocus,
                        modifier = Modifier.focusRequester(uriInputFocus),
                        onValueChange = { importUri = it },
                    )
                }

                RwTvTextField(
                    label = "加密口令（至少 4 位）",
                    placeholder = "输入导入/导出共享口令",
                    value = passphrase,
                    isPassword = true,
                    upTarget = if (tab == "import") uriInputFocus else exportTabFocus,
                    downTarget = actionBtnFocus,
                    modifier = Modifier.focusRequester(passInputFocus),
                    onValueChange = { passphrase = it },
                )

                if (tab == "export" && exportedUri.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RwQrCodeImage(content = exportedUri, modifier = Modifier.size(148.dp))
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("扫描二维码或复制下方短串：", color = RwTvColors.StatusOnlineLight, fontSize = 13.sp)
                            Text(
                                text = exportedUri,
                                color = RwTvColors.TextMuted,
                                fontSize = 11.sp,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                errorMsg?.let { err ->
                    Text(text = err, color = RwTvColors.Error, fontSize = 12.5.sp)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    RwTvButton(
                        label = if (tab == "import") "解密并导入" else "生成加密配置码",
                        style = RwTvButtonStyle.PRIMARY,
                        modifier = Modifier
                            .focusRequester(actionBtnFocus)
                            .focusProperties { up = passInputFocus }
                            .rwHorizontalBoundary(isFirst = true, isLast = false),
                        onClick = {
                            errorMsg = null
                            if (tab == "import") {
                                runCatching {
                                    ConfigTransferCodec.importConnectionBundle(importUri, passphrase, currentSettings)
                                }.onSuccess { bundle ->
                                    onImported(bundle.settings)
                                }.onFailure { err ->
                                    errorMsg = err.message ?: "导入失败"
                                }
                            } else {
                                runCatching {
                                    ConfigTransferCodec.exportConnectionBundle(currentSettings, passphrase)
                                }.onSuccess { uri ->
                                    exportedUri = uri
                                    onHint("已生成加密配置码")
                                }.onFailure { err ->
                                    errorMsg = err.message ?: "导出失败"
                                }
                            }
                        },
                    )
                    RwTvButton(
                        label = "关闭",
                        style = RwTvButtonStyle.SECONDARY,
                        modifier = Modifier
                            .focusProperties { up = passInputFocus }
                            .rwHorizontalBoundary(isFirst = false, isLast = true),
                        onClick = onClose,
                    )
                }
            }
        }
    }
}
