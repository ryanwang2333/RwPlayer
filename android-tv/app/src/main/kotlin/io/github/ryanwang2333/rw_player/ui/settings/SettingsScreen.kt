package io.github.ryanwang2333.rw_player.ui.settings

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
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.data.AppSettings
import io.github.ryanwang2333.rw_player.player.AfrController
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
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.tabularTextStyle

/**
 * 暗黑影院版极简连接与设置页（保留 Step 2.2 弹窗原生 EditText 体验）：
 * 预填 `https://`、按 ← 平滑进入侧边栏、一键保存并测试连接。
 */
@Composable
fun SettingsScreen(
    savedSettings: AppSettings,
    catalogItemCount: Int,
    proxyRunning: Boolean,
    proxyPort: Int,
    statusMessage: String,
    statusOk: Boolean?,
    busy: Boolean,
    focusSignal: Int,
    onExitLeft: () -> Unit,
    onSaveOnly: (AppSettings) -> Unit,
    onSaveAndTest: (AppSettings) -> Unit,
    onClearSettings: () -> Unit,
) {
    var baseUrl by remember(savedSettings.baseUrl) {
        mutableStateOf(AppSettings.initialServerUrlInput(savedSettings.baseUrl))
    }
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

    LaunchedEffect(focusSignal) {
        withFrameNanos { }
        withFrameNanos { }
        colState.requestRow("actions")
    }

    val pageScroll = rememberScrollState()
    val scope = rememberCoroutineScope()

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
                text = "连接与设置",
                color = RwTvColors.OnSurface,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
            )
            val badgeText = when {
                statusOk == true && catalogItemCount > 0 -> "片库 $catalogItemCount 部"
                proxyRunning -> "代理 :$proxyPort"
                else -> "未连接"
            }
            RwMetaBadge(
                text = badgeText,
                tone = if (statusOk == true) RwBadgeTone.ONLINE else RwBadgeTone.NEUTRAL,
            )
        }

        RwTvFocusSlot(
            state,
            "status",
            modifier = Modifier.onFocusChanged {
                if (it.hasFocus && pageScroll.value > 0) scope.launch { pageScroll.animateScrollTo(0) }
            },
        ) { nav ->
            RwTvInfoCard(
                title = "连接状态",
                rowNav = nav,
                accentColor = RwTvColors.Primary,
                borderColor = when (statusOk) {
                    true -> RwTvColors.StatusOnline.copy(alpha = 0.55f)
                    false -> RwTvColors.ErrorStrong.copy(alpha = 0.55f)
                    null -> RwTvColors.RimBorder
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
        }

        RwTvFocusSlot(state, "base_url") {
            RwTvTextField(
                label = "服务器地址",
                value = baseUrl,
                focusAccent = RwTvColors.Primary,
                onExitLeft = onExitLeft,
                onValueChange = { baseUrl = it },
            )
        }

        RwTvFocusSlot(state, "username") {
            RwTvTextField(
                label = "用户名",
                value = username,
                focusAccent = RwTvColors.Primary,
                onExitLeft = onExitLeft,
                onValueChange = { username = it },
            )
        }

        RwTvFocusSlot(state, "password") {
            RwTvTextField(
                label = "密码",
                value = password,
                isPassword = true,
                focusAccent = RwTvColors.Primary,
                onExitLeft = onExitLeft,
                onValueChange = { password = it },
            )
        }

        RwTvFocusSlot(state, "catalog_url") {
            RwTvTextField(
                label = "片库索引地址",
                value = catalogUrl,
                focusAccent = RwTvColors.Primary,
                onExitLeft = onExitLeft,
                onValueChange = { catalogUrl = it },
            )
        }

        RwTvFocusSlot(state, "music_root") {
            RwTvTextField(
                label = "音乐目录",
                value = musicRoot,
                focusAccent = RwTvColors.Primary,
                onExitLeft = onExitLeft,
                onValueChange = { musicRoot = it },
            )
        }

        RwTvFocusSlot(state, "root_path") {
            RwTvTextField(
                label = "影视目录",
                value = rootPath,
                focusAccent = RwTvColors.Primary,
                onExitLeft = onExitLeft,
                onValueChange = { rootPath = it },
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
                    accent = RwTvColors.Primary,
                    modifier = Modifier
                        .focusRequester(firstReq)
                        .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = onExitLeft),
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
                    accent = RwTvColors.Primary,
                    onClick = { hdrMode = if (hdrMode == "auto") "hdr10_only" else "auto" },
                )
                RwTvActionButton(
                    label = if (mode == AppSettings.MODE_WEBDAV) "协议: WebDAV" else "协议: OpenList API",
                    accent = RwTvColors.OnSurfaceVariant,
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
                    accent = RwTvColors.StatusOnline,
                    enabled = !busy,
                    modifier = Modifier
                        .focusRequester(firstReq)
                        .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = onExitLeft),
                    onClick = { onSaveAndTest(buildDraft()) },
                )
                RwTvActionButton(
                    label = "仅保存",
                    accent = RwTvColors.Primary,
                    enabled = !busy,
                    onClick = { onSaveOnly(buildDraft()) },
                )
                RwTvActionButton(
                    label = "清空配置",
                    accent = RwTvColors.ErrorStrong,
                    enabled = !busy,
                    modifier = Modifier.rwHorizontalBoundary(isFirst = false, isLast = true),
                    onClick = onClearSettings,
                )
            }
        }

        RwTvFocusSlot(state, "result") { nav ->
            RwTvInfoCard(
                title = "代理与目录摘要",
                rowNav = nav,
                accentColor = RwTvColors.Primary,
                borderColor = RwTvColors.RimBorder,
            ) {
                Text(
                    text = "Rust core-proxy: ${if (proxyRunning) "127.0.0.1:$proxyPort" else "未启动"} · 片库 $catalogItemCount 部 · 音乐 ${musicRoot.ifBlank { "/音乐" }}",
                    color = RwTvColors.OnSurfaceVariant,
                    fontSize = 12.sp,
                    style = tabularTextStyle(FontWeight.Normal),
                )
            }
        }
    }
}
