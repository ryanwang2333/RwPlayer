package io.github.ryanwang2333.rw_player.player

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.MappingTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import io.github.ryanwang2333.rw_player.data.AppSettings
import io.github.ryanwang2333.rw_player.data.OpenListClient
import io.github.ryanwang2333.rw_player.data.ProxySessionCoordinator
import io.github.ryanwang2333.rw_player.data.SettingsRepository
import io.github.ryanwang2333.rw_player.data.SubtitleMatcher
import io.github.ryanwang2333.rw_player.data.SubtitleTrackCandidate
import io.github.ryanwang2333.rw_player.data.UserLibraryLogic
import io.github.ryanwang2333.rw_player.data.UserLibraryRepository
import io.github.ryanwang2333.rw_player.device.TvCapabilityProbe
import io.github.ryanwang2333.rw_player.external.ExternalPlayerLauncher
import io.github.ryanwang2333.rw_player.proxy.CoreProxyNative
import io.github.ryanwang2333.rw_player.proxy.ProxyKeepAliveService
import io.github.ryanwang2333.rw_player.ui.components.DoubleBackExitTracker
import io.github.ryanwang2333.rw_player.ui.player.ControlButtonId
import io.github.ryanwang2333.rw_player.ui.player.DebouncedSeekStateMachine
import io.github.ryanwang2333.rw_player.ui.player.HOLD_TO_SEEK_REPEAT_START_COUNT
import io.github.ryanwang2333.rw_player.ui.player.PlaybackOverlay
import io.github.ryanwang2333.rw_player.ui.player.PlaybackUiPhase
import io.github.ryanwang2333.rw_player.ui.player.PlayerBackAction
import io.github.ryanwang2333.rw_player.ui.player.PlayerDrawerKind
import io.github.ryanwang2333.rw_player.ui.player.PlayerEpisodeSlot
import io.github.ryanwang2333.rw_player.ui.player.PlayerOverlayState
import io.github.ryanwang2333.rw_player.ui.player.TrackOption
import io.github.ryanwang2333.rw_player.ui.player.calculateSeekAccelerationMultiplier
import io.github.ryanwang2333.rw_player.ui.player.classifyDecoderLabel
import io.github.ryanwang2333.rw_player.ui.player.formatResolutionBadge
import io.github.ryanwang2333.rw_player.ui.player.formatShortCodecBadge
import io.github.ryanwang2333.rw_player.ui.player.resolvePlaybackPhase
import io.github.ryanwang2333.rw_player.ui.player.resolvePlayerBackAction
import io.github.ryanwang2333.rw_player.ui.player.shouldScheduleHudAutoHide
import io.github.ryanwang2333.rw_player.ui.theme.RwPlayerCinemaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * 现代纯原生 TV 4K HDR 播放页（全量收尾版）：
 * - 统一 `RwPlayerCinemaTheme`（`#B4C5FF` 主色 + `RwTvFocusTokens` 焦点体系）；
 * - 选集抽屉、画面比例切换（自动/16:9/4:3/21:9/铺满）、5 秒自动连播下一集倒计时；
 * - 智能音轨/字幕打分匹配与同目录记忆（`SubtitleMatcher`）、字幕缩放；
 * - 外部播放器 `ActivityResultLauncher` 完整回传进度与保活服务释放；
 * - `PREVIOUS_SYNC` 关键帧防抖寻址、一次自动 ASS 绕过降级、统计面板实时遥测。
 */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    companion object {
        private const val TAG = "PlayerActivity"

        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_SUBTITLE = "subtitle"
        const val EXTRA_MEMORY_TIER = "memoryTier"
        const val EXTRA_START_POSITION_MS = "startPositionMs"
        const val EXTRA_MEDIA_PATH = "mediaPath"
        const val EXTRA_HDR_MODE = "hdrMode"
        const val EXTRA_AFR_MODE = "afrMode"
        const val EXTRA_EXTERNAL_SUBTITLES_JSON = "externalSubtitlesJson"
        const val EXTRA_PLAYLIST_JSON = "playlistJson"
        const val EXTRA_PLAYLIST_INDEX = "playlistIndex"

        private const val PROGRESS_INTERVAL_MS = 500L
        private const val HUD_AUTO_HIDE_MS = 4_000L
        private const val PULSE_HIDE_MS = 850L
        private const val SEEK_COMMIT_DEBOUNCE_MS = 400L
        private const val EXIT_HINT_HIDE_MS = 2_000L
        private const val SEEK_MODE_LABEL = "PREVIOUS_SYNC"

        private const val LOW_MEM_BUFFER_BYTES = 64 * 1024 * 1024
        private const val STD_MEM_BUFFER_BYTES = 96 * 1024 * 1024
        private const val HIGH_MEM_BUFFER_BYTES = 160 * 1024 * 1024
        private const val CINEMA_SUBTITLE_BOTTOM_PADDING_FRACTION = 0.06f

        /**
         * 现代影院风文本字幕样式（仅作用于文本字幕，不影响 PGS 位图字幕）：
         * 白字、全透明背景、全透明窗口、清晰黑色描边，不跟随系统 CaptioningManager 黑底默认值。
         * 采用工厂函数而非伴生对象静态字段，避免纯 JVM 单测加载 `PlayerActivity` 时触发 Android `CaptionStyleCompat`/`Typeface` 桩异常。
         */
        fun createCinemaCaptionStyle(): CaptionStyleCompat = CaptionStyleCompat(
            Color.WHITE,
            Color.TRANSPARENT,
            Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_OUTLINE,
            Color.BLACK,
            Typeface.SANS_SERIF,
        )

        @Suppress("DEPRECATION")
        fun readLongExtraSafely(intent: Intent?, key: String, defaultValue: Long = 0L): Long {
            val raw = runCatching { intent?.extras?.get(key) }.getOrNull() ?: return defaultValue
            return when (raw) {
                is Number -> raw.toLong()
                is String -> raw.trim().toLongOrNull() ?: defaultValue
                else -> defaultValue
            }.coerceAtLeast(0L)
        }

        @Suppress("DEPRECATION")
        fun readStringExtraSafely(intent: Intent?, key: String, defaultValue: String = ""): String {
            val raw = runCatching { intent?.extras?.get(key) }.getOrNull() ?: return defaultValue
            return when (raw) {
                is String -> raw
                is CharSequence -> raw.toString()
                else -> defaultValue
            }
        }

        fun resolveTargetBufferBytes(memoryTier: String): Int = when (memoryTier.trim().lowercase()) {
            "low" -> LOW_MEM_BUFFER_BYTES
            "high" -> HIGH_MEM_BUFFER_BYTES
            else -> STD_MEM_BUFFER_BYTES
        }

        fun resolveBufferMb(memoryTier: String): Int =
            resolveTargetBufferBytes(memoryTier) / (1024 * 1024)

        /** 判定是否为网络/IO 类播放错误（此类错误不应盲目触发 ASS 管线永久降级）。 */
        fun isIoPlaybackError(errorCode: Int): Boolean = errorCode in setOf(
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
        )

        private const val NEAR_END_EOF_MIN_DURATION_MS = 30_000L
        private const val NEAR_END_EOF_WINDOW_MS = 15_000L

        /**
         * 判断是否为片尾容器 `EOFException`（如部分 MKV 末尾元素长度/对齐略超文件尾时，
         * Media3 `DefaultExtractorInput.skipFully` 会抛出 `EOFException` 而非正常返回 `STATE_ENDED`）。
         * 严格条件：仅 `ERROR_CODE_IO_UNSPECIFIED` + 根因 `EOFException` + 代理无报错 +
         * 时长 ≥ 30 秒且进度已处于最后 `min(15s, duration/20)` 内，绝不掩盖正片/中途断流。
         */
        fun isNearEndEof(
            errorCode: Int,
            isEofCause: Boolean,
            positionMs: Long,
            durationMs: Long,
            proxyHasError: Boolean,
        ): Boolean {
            if (errorCode != PlaybackException.ERROR_CODE_IO_UNSPECIFIED) return false
            if (!isEofCause || proxyHasError) return false
            if (durationMs < NEAR_END_EOF_MIN_DURATION_MS || positionMs < 0L) return false
            val toleranceMs = minOf(NEAR_END_EOF_WINDOW_MS, durationMs / 20L)
            return positionMs >= (durationMs - toleranceMs).coerceAtLeast(0L)
        }

        /**
         * 播放错误自动恢复策略（纯 JVM 可测）：
         * - 片尾无代理报错的 `EOFException`：按正常播完处理（返回 `"treat_as_ended"`），放行 5s 自动连播；
         * - IO 错误：优先保留当前字幕管线做最多 1 次瞬态重试（返回 `"retry_io"`），避免把正常的 ASS 误降级；
         * - 非 IO 错误且 ASS 管线仍处于启用态：触发一次标准模式绕过降级（返回 `"bypass_ass"`）；
         * - 其余情况直接透出错误界面（返回 `"show_error"`）。
         */
        fun resolveErrorRetryAction(
            errorCode: Int,
            ioRetryCount: Int,
            assBypassed: Boolean,
            forceStandardMode: Boolean,
            assActive: Boolean,
            isNearEndEof: Boolean = false,
            isDvDecodingError: Boolean = false,
            dvFallbackAttempted: Boolean = false,
            hdr10Only: Boolean = false,
        ): String = when {
            isNearEndEof -> "treat_as_ended"
            isIoPlaybackError(errorCode) && ioRetryCount < 1 -> "retry_io"
            isDvDecodingError && !dvFallbackAttempted && !hdr10Only -> "fallback_hdr10"
            !isIoPlaybackError(errorCode) && !assBypassed && !forceStandardMode && assActive -> "bypass_ass"
            else -> "show_error"
        }

        /**
         * 音轨候选信息（纯 JVM 可测），用于在 `preferred_audio_lang = "auto"` 时
         * 绕开 Media3 `DefaultTrackSelector` 的系统语言回退，严格跟随片源默认/首条音轨。
         */
        data class AudioTrackCandidate(
            val trackKey: String,
            val order: Int,
            val rendererIndex: Int,
            val groupIndex: Int,
            val trackIndex: Int,
            val isSupported: Boolean,
            val isDefault: Boolean,
            val hasMainOrNoRole: Boolean,
            val language: String = "",
        )

        /**
         * 与桌面端 `MpvKitBackend._alangForPreference` 对齐的音轨偏好语言列表。
         * `"auto"` 返回空列表，由 [SourceFirstTrackSelector] 按片源顺序选轨而不匹配系统语言。
         */
        fun audioPreferenceLanguages(preferredAudioLang: String): List<String> =
            when (preferredAudioLang.trim().lowercase(Locale.US)) {
                "zh" -> listOf("zh", "zh-Hans", "zh-CN", "zh-Hant", "zh-TW", "cmn", "yue")
                "en" -> listOf("en", "eng")
                "ja" -> listOf("ja", "jpn")
                else -> emptyList()
            }

        /**
         * 纯 JVM 可测：从多渲染器汇总的音轨候选中选出“跟随片源”的最佳音轨。
         * 1. 先按 `trackKey` 合并同一条音轨在不同渲染器（如 MediaCodec 与 FFmpeg 软解）上的状态，
         *    确保某条原声轨（如 TrueHD/DTS）只要任一渲染器可解就保留可解态，且同轨优先较靠前渲染器（硬件优先）；
         * 2. 按 `order`（MKV track ID 数字序或首次出现序）排序，完全不依赖系统 Locale；
         * 3. 优先级：可解池（空则退回全池）内 `isDefault && hasMainOrNoRole` → `isDefault` → `hasMainOrNoRole` → 首轨。
         */
        fun pickAutoAudioTrackCandidate(candidates: List<AudioTrackCandidate>): AudioTrackCandidate? {
            if (candidates.isEmpty()) return null
            val merged = LinkedHashMap<String, AudioTrackCandidate>()
            for (c in candidates) {
                val existing = merged[c.trackKey]
                if (existing == null) {
                    merged[c.trackKey] = c
                } else {
                    val preferNew = when {
                        c.isSupported && !existing.isSupported -> true
                        c.isSupported == existing.isSupported && c.rendererIndex < existing.rendererIndex -> true
                        else -> false
                    }
                    if (preferNew) {
                        merged[c.trackKey] = c.copy(order = minOf(existing.order, c.order))
                    } else if (c.order < existing.order) {
                        merged[c.trackKey] = existing.copy(order = c.order)
                    }
                }
            }
            val ordered = merged.values.sortedWith(
                compareBy<AudioTrackCandidate> { it.order }
                    .thenBy { it.groupIndex }
                    .thenBy { it.trackIndex },
            )
            val pool = ordered.filter { it.isSupported }.ifEmpty { ordered }
            return pool.firstOrNull { it.isDefault && it.hasMainOrNoRole }
                ?: pool.firstOrNull { it.isDefault }
                ?: pool.firstOrNull { it.hasMainOrNoRole }
                ?: pool.firstOrNull()
        }
    }

    /**
     * 自定义音轨选择器：
     * - 当用户显式设置音轨语言（`zh` / `en` / `ja`）时，沿用 Media3 默认评分逻辑；
     * - 当用户保持 `"auto"`（跟随片源）且未手动 override 时，接管 `selectAudioTrack`，
     *   避免 Media3 `AudioTrackInfo.compareTo` 回退到 `Util.getSystemLanguageCodes()`
     *   在中文电视上把外国电影误切到中文配音轨。
     */
    private class SourceFirstTrackSelector(context: android.content.Context) : DefaultTrackSelector(context) {
        override fun selectAudioTrack(
            mappedTrackInfo: MappingTrackSelector.MappedTrackInfo,
            rendererFormatSupports: Array<Array<IntArray>>,
            rendererMixedMimeTypeAdaptationSupports: IntArray,
            params: Parameters,
        ): android.util.Pair<ExoTrackSelection.Definition, Int>? {
            if (params.preferredAudioLanguages.isNotEmpty()) {
                return super.selectAudioTrack(
                    mappedTrackInfo,
                    rendererFormatSupports,
                    rendererMixedMimeTypeAdaptationSupports,
                    params,
                )
            }
            val candidates = mutableListOf<AudioTrackCandidate>()
            var fallbackOrder = 0
            for (r in 0 until mappedTrackInfo.rendererCount) {
                if (mappedTrackInfo.getRendererType(r) != C.TRACK_TYPE_AUDIO) continue
                val groups = mappedTrackInfo.getTrackGroups(r)
                for (g in 0 until groups.length) {
                    val group = groups.get(g)
                    for (t in 0 until group.length) {
                        val fmt = group.getFormat(t)
                        val rawId = fmt.id?.trim().orEmpty()
                        val trackKey = if (rawId.isNotEmpty()) {
                            "id:$rawId"
                        } else {
                            "meta:${fmt.language.orEmpty()}|${fmt.sampleMimeType.orEmpty()}|${fmt.channelCount}|${fmt.sampleRate}|${fmt.label.orEmpty()}|$g|$t"
                        }
                        val order = rawId.toIntOrNull() ?: (100_000 + fallbackOrder++)
                        val isSupported = RendererCapabilities.isFormatSupported(
                            rendererFormatSupports[r][g][t],
                            /* allowExceedsCapabilities= */ false,
                        )
                        val isDefault = (fmt.selectionFlags and C.SELECTION_FLAG_DEFAULT) != 0
                        val hasMainOrNoRole = fmt.roleFlags == 0 || (fmt.roleFlags and C.ROLE_FLAG_MAIN) != 0
                        candidates.add(
                            AudioTrackCandidate(
                                trackKey = trackKey,
                                order = order,
                                rendererIndex = r,
                                groupIndex = g,
                                trackIndex = t,
                                isSupported = isSupported,
                                isDefault = isDefault,
                                hasMainOrNoRole = hasMainOrNoRole,
                                language = fmt.language.orEmpty(),
                            ),
                        )
                    }
                }
            }
            val picked = pickAutoAudioTrackCandidate(candidates)
                ?: return super.selectAudioTrack(
                    mappedTrackInfo,
                    rendererFormatSupports,
                    rendererMixedMimeTypeAdaptationSupports,
                    params,
                )
            val pickedGroup = mappedTrackInfo.getTrackGroups(picked.rendererIndex).get(picked.groupIndex)
            return android.util.Pair.create(
                ExoTrackSelection.Definition(pickedGroup, picked.trackIndex),
                picked.rendererIndex,
            )
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val uiState = MutableStateFlow(PlayerOverlayState())
    private val seekStateMachine = DebouncedSeekStateMachine()
    private val exitTracker = DoubleBackExitTracker(windowMs = EXIT_HINT_HIDE_MS)

    private data class PlaylistEpisodeEntry(
        val title: String,
        val subtitle: String,
        val filePath: String,
        val sizeBytes: Long,
    )

    private var playlistEntries: List<PlaylistEpisodeEntry> = emptyList()
    private var playlistIndex: Int = -1
    private var switchingEpisode: Boolean = false
    private var settingsSnapshot: AppSettings? = null
    private var userLibraryRepo: UserLibraryRepository? = null
    private var openListClient: OpenListClient? = null
    private var proxyCoordinator: ProxySessionCoordinator? = null

    private var exoPlayer: ExoPlayer? = null
    private var assController: SubtitleAssController? = null
    private var afrController: AfrController? = null

    private lateinit var aspectLayout: AspectRatioFrameLayout
    private lateinit var surfaceView: SurfaceView
    private var standardSubtitleView: SubtitleView? = null
    private var assViewContainer: FrameLayout? = null

    private var mediaUrl: String = ""
    private var mediaTitle: String = ""
    private var mediaSubtitle: String = ""
    private var mediaPath: String = ""
    private var memoryTier: String = "standard"
    private var hdrMode: String = "auto"
    private var afrMode: String = AfrController.MODE_SEAMLESS
    private var externalSubtitlesJson: String = ""
    private var startPositionMs: Long = 0L

    private var naturalVideoRatio: Float = 16f / 9f
    private var dvP5Supported: Boolean = false
    private var currentVideoDecoderName: String = ""
    private var currentAudioDecoderName: String = ""
    private var totalDroppedFrames: Int = 0
    private var currentErrorCode: String? = null
    private var currentErrorMessage: String? = null
    private var assBypassed: Boolean = false
    private var dvFallbackAttempted: Boolean = false
    private var ioRetryCount: Int = 0
    private var hasClosed: Boolean = false
    private var endedByNearEndEof: Boolean = false
    private var wasPlayingBeforePause: Boolean = false
    private var externalPlayerActive: Boolean = false
    private var externalPlayerSavedPosMs: Long = 0L
    private var externalPlayerWasPlaying: Boolean = false
    private var isCurrentSubtitleAss: Boolean = false
    private var currentSubSampleMime: String = ""
    private var currentSubCodecs: String = ""
    private var currentSubLabel: String = ""
    private var lastEvaluatedSubtitleSignature: String = ""
    private var userSelectedSubtitle: Boolean = false
    private var autoNextCountdownJob: Job? = null
    private var statsPollJob: Job? = null

    private val trackIdToAudioSelection = mutableMapOf<String, Pair<Tracks.Group, Int>>()
    private val trackIdToSubtitleSelection = mutableMapOf<String, Pair<Tracks.Group, Int>>()
    private val subtitleCandidatesById = mutableMapOf<String, SubtitleTrackCandidate>()

    private val closeAction: () -> Unit = { closeAndFinish("remote_close") }

    private val externalPlayerResultLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { res ->
        ProxyKeepAliveService.stop(this)
        val savedPos = externalPlayerSavedPosMs
        externalPlayerActive = false
        val parsed = ExternalPlayerLauncher.parseExternalPlayerResult(res.data)
        if (parsed != null) {
            userLibraryRepo?.saveWatchProgress(
                filePath = mediaPath,
                title = mediaTitle,
                subtitle = mediaSubtitle,
                positionMs = parsed.positionMs,
                durationMs = parsed.durationMs,
                forceCompleted = parsed.completed,
            )
            PlayerBridge.emitClosed(
                mediaPath = mediaPath,
                positionMs = parsed.positionMs,
                durationMs = parsed.durationMs,
                reason = if (parsed.completed) "external_completed" else "external_return",
            )
            if (parsed.completed) {
                closeAndFinish("external_completed")
                return@registerForActivityResult
            }
            if (!hasClosed) {
                val resumeAt = parsed.positionMs.coerceAtLeast(0L)
                initPlayer(forceStandardMode = assBypassed, resumePositionMs = resumeAt)
            }
        } else if (!hasClosed) {
            // 外部播放器未回传有效进度时，重建播放器回到切走前位置，避免后台释放后黑屏或残留报错
            initPlayer(forceStandardMode = assBypassed, resumePositionMs = savedPos)
        }
    }

    private val hideHudRunnable = Runnable {
        val st = uiState.value
        if (shouldScheduleHudAutoHide(st.phase, st.drawer, seekStateMachine.isScrubbing, st.hudVisible)) {
            uiState.update { it.copy(hudVisible = false) }
        }
    }

    private val hidePulseRunnable = Runnable {
        uiState.update { it.copy(centerPulseIcon = null) }
    }

    private val hideExitHintRunnable = Runnable {
        uiState.update { it.copy(exitHintVisible = false) }
    }

    private val seekCommitRunnable = Runnable {
        commitPendingSeek()
    }

    private val progressTickRunnable = object : Runnable {
        override fun run() {
            val player = exoPlayer ?: return
            if (hasClosed) return
            syncStateFromPlayer(player)
            val pos = player.currentPosition.coerceAtLeast(0L)
            val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
            if (currentErrorCode == null) {
                PlayerBridge.emitProgress(mediaPath, pos, dur, player.isPlaying)
            }
            mainHandler.postDelayed(this, PROGRESS_INTERVAL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            applyImmersiveFullscreen()

            mediaUrl = readStringExtraSafely(intent, EXTRA_URL).trim()
            mediaTitle = readStringExtraSafely(intent, EXTRA_TITLE).trim()
            mediaSubtitle = readStringExtraSafely(intent, EXTRA_SUBTITLE).trim()
            mediaPath = readStringExtraSafely(intent, EXTRA_MEDIA_PATH).trim()
            memoryTier = readStringExtraSafely(intent, EXTRA_MEMORY_TIER).trim().lowercase()
                .ifEmpty { "standard" }
            hdrMode = readStringExtraSafely(intent, EXTRA_HDR_MODE).trim().lowercase()
                .ifEmpty { "auto" }
            afrMode = readStringExtraSafely(intent, EXTRA_AFR_MODE).trim().lowercase()
                .ifEmpty { AfrController.MODE_SEAMLESS }
            externalSubtitlesJson = readStringExtraSafely(intent, EXTRA_EXTERNAL_SUBTITLES_JSON)
            startPositionMs = readLongExtraSafely(intent, EXTRA_START_POSITION_MS, 0L)
            playlistEntries = parsePlaylistEntries(readStringExtraSafely(intent, EXTRA_PLAYLIST_JSON))
            playlistIndex = readLongExtraSafely(intent, EXTRA_PLAYLIST_INDEX, 0L).toInt()
                .let { idx -> if (playlistEntries.isNotEmpty()) idx.coerceIn(0, playlistEntries.lastIndex) else -1 }

            val afr = AfrController(this, afrMode)
            afrController = afr

            uiState.value = PlayerOverlayState(
                title = mediaTitle.ifBlank { mediaPath.substringAfterLast('/').ifBlank { "RwPlayer" } },
                subtitle = mediaSubtitle,
                phase = PlaybackUiPhase.PREPARING,
                showPlayButton = false,
                memoryTier = memoryTier,
                cacheMb = resolveBufferMb(memoryTier),
                hdrMode = hdrMode,
                afrMode = afr.normalizedMode(),
                seekModeLabel = SEEK_MODE_LABEL,
                episodes = buildEpisodeSlots(),
                hasPrevEpisode = playlistIndex > 0,
                hasNextEpisode = playlistIndex >= 0 && playlistIndex < playlistEntries.lastIndex,
                hudVisible = true,
            )

            buildUi()
            registerBackCallback()
            PlayerBridge.registerActivePlayer(closeAction)

            if (mediaUrl.isEmpty()) {
                currentErrorCode = "EMPTY_URL"
                currentErrorMessage = "播放地址为空，请返回重新选择片源"
                PlayerBridge.emitError(mediaPath, "EMPTY_URL", currentErrorMessage.orEmpty())
                uiState.update {
                    it.copy(
                        phase = PlaybackUiPhase.ERROR,
                        showPlayButton = true,
                        errorCode = currentErrorCode,
                        errorMessage = currentErrorMessage,
                    )
                }
                return
            }

            // 独立异步探测硬件 HDR/DV 能力，不阻塞起播
            activityScope.launch {
                val probe = withContext(Dispatchers.IO) {
                    runCatching { TvCapabilityProbe.probe(this@PlayerActivity) }.getOrDefault(emptyMap())
                }
                dvP5Supported = runCatching {
                    val hdrs = probe["hdrTypes"] as? List<*>
                    probe["dvSupportsP5"] == true && hdrs?.contains("dolby_vision") == true
                }.getOrDefault(false)
            }

            // 在 IO 线程读取加密配置与个人字幕记忆后再启动播放器，
            // 既避免主线程 Keystore 阻塞，又消除冷启动音轨/字幕偏好失效竞态。
            activityScope.launch {
                val (loadedSettings, libRepo) = withContext(Dispatchers.IO) {
                    val s = runCatching { SettingsRepository(this@PlayerActivity).load() }.getOrNull()
                    val repo = runCatching { UserLibraryRepository(this@PlayerActivity) }.getOrNull()
                    s to repo
                }
                if (hasClosed || isFinishing || isDestroyed) return@launch
                settingsSnapshot = loadedSettings
                userLibraryRepo = libRepo
                if (playlistEntries.size > 1 && openListClient == null) {
                    val client = OpenListClient()
                    openListClient = client
                    proxyCoordinator = ProxySessionCoordinator(client)
                }
                loadedSettings?.let { s ->
                    applyAspectRatioMode(s.aspectRatioMode)
                    applySubtitleScale(s.subtitleScale)
                }
                initPlayer(forceStandardMode = false, resumePositionMs = startPositionMs)
                scheduleHudAutoHide()
            }
        } catch (t: Throwable) {
            val topFrame = t.stackTrace.firstOrNull()
                ?.let { "${it.className}.${it.methodName}:${it.lineNumber}" }.orEmpty()
            val detail = "${t.javaClass.simpleName}: ${t.message.orEmpty()}" +
                if (topFrame.isNotEmpty()) " @ $topFrame" else ""
            Log.e(TAG, "PlayerActivity onCreate failed: $detail", t)
            PlayerBridge.emitError(mediaPath, t.javaClass.simpleName, detail)
            showFatalFallbackUi(detail, t.stackTraceToString())
        }
    }

    override fun onPause() {
        super.onPause()
        val p = exoPlayer
        if (p != null && !hasClosed) {
            wasPlayingBeforePause = p.playWhenReady
            p.pause()
        }
    }

    override fun onResume() {
        super.onResume()
        runCatching { applyImmersiveFullscreen() }
        if (externalPlayerActive) return
        val p = exoPlayer
        if (p != null && !hasClosed && wasPlayingBeforePause && currentErrorCode == null) {
            p.play()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            runCatching { applyImmersiveFullscreen() }
        }
    }

    @Suppress("DEPRECATION")
    private fun applyImmersiveFullscreen() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(false)
                window.insetsController?.let { controller ->
                    controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    controller.systemBarsBehavior =
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    )
            }
        }.onFailure { err ->
            Log.w(TAG, "applyImmersiveFullscreen ignored: ${err.message}")
        }
    }

    private fun buildUi() {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            keepScreenOn = true
        }

        aspectLayout = AspectRatioFrameLayout(this).apply {
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        surfaceView = SurfaceView(this)
        aspectLayout.addView(
            surfaceView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        val stdSubView = runCatching {
            SubtitleView(this).apply {
                setStyle(createCinemaCaptionStyle())
                setApplyEmbeddedStyles(true)
                setApplyEmbeddedFontSizes(true)
                setBottomPaddingFraction(CINEMA_SUBTITLE_BOTTOM_PADDING_FRACTION)
                setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION)
            }
        }.onFailure { err ->
            Log.w(TAG, "SubtitleView init failed, degraded: ${err.message}", err)
        }.getOrNull()
        standardSubtitleView = stdSubView
        if (stdSubView != null) {
            aspectLayout.addView(
                stdSubView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }

        val assHolder = FrameLayout(this)
        assViewContainer = assHolder
        aspectLayout.addView(
            assHolder,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        root.addView(
            aspectLayout,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER,
            ),
        )

        val composeOverlay = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RwPlayerCinemaTheme {
                    val state by uiState.collectAsState()
                    PlaybackOverlay(
                        state = state,
                        onUserInteraction = { scheduleHudAutoHide() },
                        onTogglePlayPause = { togglePlayPause() },
                        onSeekStep = { deltaMs -> accumulateSeek(deltaMs) },
                        onSeekCommit = {
                            mainHandler.removeCallbacks(seekCommitRunnable)
                            commitPendingSeek()
                        },
                        onSeekCancel = { cancelPendingSeek() },
                        onSelectEpisode = { idx -> jumpToEpisodeIndex(idx) },
                        onSelectAudioTrack = { id -> selectAudioTrack(id) },
                        onSelectSubtitleTrack = { id -> selectSubtitleTrack(id) },
                        onSelectSpeed = { speed -> setPlaybackSpeed(speed) },
                        onSelectAspect = { mode -> applyAspectRatioMode(mode) },
                        onOpenDrawer = { kind, sourceButton ->
                            mainHandler.removeCallbacks(hideHudRunnable)
                            uiState.update {
                                it.copy(
                                    hudVisible = true,
                                    drawer = kind,
                                    lastDrawerSourceButton = sourceButton,
                                )
                            }
                        },
                        onCloseDrawer = {
                            uiState.update { it.copy(drawer = PlayerDrawerKind.NONE) }
                            scheduleHudAutoHide()
                        },
                        onToggleStats = {
                            val nextShow = !uiState.value.showStats
                            uiState.update { it.copy(showStats = nextShow) }
                            updateStatsPolling(nextShow)
                            scheduleHudAutoHide()
                        },
                        onPrevEpisode = { switchEpisodeByOffset(-1) },
                        onNextEpisode = {
                            cancelAutoNextCountdown()
                            switchEpisodeByOffset(1)
                        },
                        onCancelAutoPlayNext = { cancelAutoNextCountdown() },
                        onOpenExternal = { openInExternalPlayer() },
                        onRetry = {
                            ioRetryCount = 0
                            val resumeAt = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: startPositionMs
                            initPlayer(forceStandardMode = assBypassed, resumePositionMs = resumeAt)
                        },
                        onExit = { closeAndFinish("overlay_exit") },
                    )
                }
            }
        }
        root.addView(
            composeOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        setContentView(root)
    }

    private fun buildEpisodeSlots(): List<PlayerEpisodeSlot> =
        playlistEntries.mapIndexed { idx, entry ->
            PlayerEpisodeSlot(
                index = idx,
                label = entry.subtitle.ifBlank { entry.title.ifBlank { "第 ${idx + 1} 集" } },
                subLabel = if (idx == playlistIndex) "正在播放" else "",
                isCurrent = idx == playlistIndex,
            )
        }

    private fun applySubtitleScale(scale: Float) {
        val safe = scale.coerceIn(0.7f, 1.8f)
        standardSubtitleView?.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * safe)
    }

    private fun updateSubtitleLayerVisibility() {
        val useAssLayer = isCurrentSubtitleAss && assController?.isDegraded == false
        if (useAssLayer) {
            standardSubtitleView?.setCues(emptyList())
            standardSubtitleView?.visibility = View.GONE
            assViewContainer?.visibility = View.VISIBLE
        } else {
            standardSubtitleView?.visibility = View.VISIBLE
            assViewContainer?.visibility = View.GONE
        }
    }

    private fun applyAspectRatioMode(mode: String) {
        if (!::aspectLayout.isInitialized) return
        when (mode.lowercase(Locale.US)) {
            "16:9" -> {
                aspectLayout.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                aspectLayout.setAspectRatio(16f / 9f)
            }
            "4:3" -> {
                aspectLayout.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                aspectLayout.setAspectRatio(4f / 3f)
            }
            "21:9" -> {
                aspectLayout.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                aspectLayout.setAspectRatio(21f / 9f)
            }
            "zoom" -> {
                aspectLayout.setAspectRatio(naturalVideoRatio)
                aspectLayout.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            }
            else -> {
                aspectLayout.setAspectRatio(naturalVideoRatio)
                aspectLayout.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        }
        uiState.update { it.copy(aspectRatioMode = mode) }
    }

    private fun updateStatsPolling(enabled: Boolean) {
        statsPollJob?.cancel()
        if (!enabled) {
            uiState.update { it.copy(proxyTelemetrySummary = "") }
            return
        }
        statsPollJob = activityScope.launch {
            while (true) {
                val raw = withContext(Dispatchers.IO) { CoreProxyNative.getDiagnosticsJson() }
                val summary = runCatching {
                    val obj = JSONObject(raw)
                    val host = obj.optString("active_host").ifBlank { "—" }
                    val speedMb = obj.optLong("download_speed_bps", 0L) / (1024.0 * 1024.0)
                    val hitPct = obj.optDouble("cache_hit_ratio", 0.0) * 100.0
                    val chunks = obj.optInt("cached_chunks", 0)
                    String.format(Locale.US, "%s · %.2f MB/s · 命中 %.0f%% (%d片)", host, speedMb, hitPct, chunks)
                }.getOrDefault("")
                val ctrl = assController
                val engineLabel = when {
                    isCurrentSubtitleAss && ctrl?.isDegraded == false -> ctrl.activePipelineLabel
                    SubtitleAssController.isPgsSubtitleFormat(currentSubSampleMime, currentSubCodecs) ->
                        "RwPGS(多对象)"
                    else -> "标准(SubtitleView)"
                }
                val libassSummary = ctrl?.buildLibassStatsSummary().orEmpty()
                uiState.update {
                    it.copy(
                        proxyTelemetrySummary = summary,
                        subtitleEngineLabel = engineLabel,
                        subtitleLibassSummary = libassSummary,
                    )
                }
                delay(1_200L)
            }
        }
    }

    private fun parsePlaylistEntries(rawJson: String): List<PlaylistEpisodeEntry> {
        if (rawJson.isBlank()) return emptyList()
        val list = mutableListOf<PlaylistEpisodeEntry>()
        runCatching {
            val arr = JSONArray(rawJson)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val path = obj.optString("filePath").trim()
                if (path.isEmpty()) continue
                list.add(
                    PlaylistEpisodeEntry(
                        title = obj.optString("title").trim(),
                        subtitle = obj.optString("subtitle").trim(),
                        filePath = path,
                        sizeBytes = obj.optLong("sizeBytes", 0L).coerceAtLeast(0L),
                    ),
                )
            }
        }
        return list
    }

    private fun switchEpisodeByOffset(delta: Int) {
        if (playlistEntries.isEmpty() || playlistIndex < 0) return
        jumpToEpisodeIndex(playlistIndex + delta)
    }

    private fun jumpToEpisodeIndex(nextIdx: Int) {
        if (switchingEpisode || playlistEntries.isEmpty()) return
        if (nextIdx !in playlistEntries.indices || nextIdx == playlistIndex) return
        cancelAutoNextCountdown()

        if (openListClient == null) {
            val client = OpenListClient()
            openListClient = client
            proxyCoordinator = ProxySessionCoordinator(client)
        }
        val coordinator = proxyCoordinator ?: return
        val settings = settingsSnapshot ?: return
        val target = playlistEntries[nextIdx]

        // 切集前先保存当前集观看进度
        exoPlayer?.let { curPlayer ->
            val curPos = curPlayer.currentPosition.coerceAtLeast(0L)
            val curDur = curPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
            if (curDur > 0L) {
                userLibraryRepo?.saveWatchProgress(
                    filePath = mediaPath,
                    title = mediaTitle,
                    subtitle = mediaSubtitle,
                    positionMs = curPos,
                    durationMs = curDur,
                    forceCompleted = UserLibraryLogic.isCompleted(curPos, curDur),
                )
            }
        }

        switchingEpisode = true
        uiState.update { it.copy(statusHint = "正在切换分集...") }
        activityScope.launch {
            try {
                // 先解析同目录字幕并触发必要的 Token 刷新，确保后续注册主视频流时使用最新有效 Token
                val subRes = coordinator.resolveMatchingSubtitlesWithToken(
                    memoryTier = memoryTier,
                    settings = settings,
                    videoFilePath = target.filePath,
                )
                val effectiveSettings = subRes.refreshedToken?.takeIf { it.isNotBlank() }?.let { tok ->
                    val updated = settings.copy(token = tok)
                    settingsSnapshot = updated
                    runCatching { SettingsRepository(this@PlayerActivity).save(updated) }
                    updated
                } ?: settings
                val streamRes = coordinator.registerStreamUrl(
                    memoryTier = memoryTier,
                    settings = effectiveSettings,
                    filePath = target.filePath,
                    knownSize = target.sizeBytes,
                )
                val streamUrl = streamRes.getOrElse { err ->
                    uiState.update { it.copy(statusHint = "切集失败：${err.message.orEmpty()}") }
                    return@launch
                }
                if (hasClosed) return@launch
                playlistIndex = nextIdx
                mediaUrl = streamUrl
                mediaTitle = target.title.ifBlank { mediaTitle }
                mediaSubtitle = target.subtitle
                mediaPath = target.filePath
                externalSubtitlesJson = subRes.subtitlesJson
                // 切集重置 ASS 绕过、DV 回退与 IO 重试计数，恢复高规格字幕与 DV 优先尝试
                assBypassed = false
                dvFallbackAttempted = false
                ioRetryCount = 0
                val savedRec = userLibraryRepo?.getProgress(target.filePath)
                startPositionMs = if (savedRec != null && savedRec.isResumable) savedRec.positionMs else 0L

                uiState.update {
                    it.copy(
                        title = mediaTitle,
                        subtitle = mediaSubtitle,
                        statusHint = null,
                        episodes = buildEpisodeSlots(),
                        hasPrevEpisode = playlistIndex > 0,
                        hasNextEpisode = playlistIndex < playlistEntries.lastIndex,
                    )
                }
                initPlayer(forceStandardMode = false, resumePositionMs = startPositionMs)
            } finally {
                switchingEpisode = false
            }
        }
    }

    private fun startAutoNextCountdownIfEligible() {
        val autoNextEnabled = settingsSnapshot?.autoPlayNextEpisode ?: true
        if (!autoNextEnabled || playlistIndex < 0 || playlistIndex >= playlistEntries.lastIndex) return
        if (autoNextCountdownJob?.isActive == true) return
        autoNextCountdownJob = activityScope.launch {
            for (sec in 5 downTo 1) {
                uiState.update { it.copy(autoPlayCountdownSec = sec) }
                delay(1_000L)
            }
            uiState.update { it.copy(autoPlayCountdownSec = null) }
            // 先清空自身引用，避免 jumpToEpisodeIndex() 内调用 cancelAutoNextCountdown() 触发自取消
            autoNextCountdownJob = null
            switchEpisodeByOffset(1)
        }
    }

    private fun cancelAutoNextCountdown() {
        autoNextCountdownJob?.cancel()
        autoNextCountdownJob = null
        if (uiState.value.autoPlayCountdownSec != null) {
            uiState.update { it.copy(autoPlayCountdownSec = null) }
        }
    }

    private fun parseExternalSubtitles(): List<MediaItem.SubtitleConfiguration> {
        if (externalSubtitlesJson.isBlank()) return emptyList()
        val list = mutableListOf<MediaItem.SubtitleConfiguration>()
        runCatching {
            val arr = JSONArray(externalSubtitlesJson)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val url = obj.optString("url").trim()
                if (url.isEmpty()) continue
                val mime = obj.optString("mimeType").trim().ifEmpty { "application/x-subrip" }
                val lang = obj.optString("language").trim().ifEmpty { "und" }
                val label = obj.optString("label").trim().ifEmpty { lang }
                val cfg = MediaItem.SubtitleConfiguration.Builder(Uri.parse(url))
                    .setMimeType(mime)
                    .setLanguage(lang)
                    .setLabel(label)
                    .build()
                list.add(cfg)
            }
        }
        return list
    }

    private fun initPlayer(forceStandardMode: Boolean, resumePositionMs: Long) {
        mainHandler.removeCallbacks(progressTickRunnable)
        mainHandler.removeCallbacks(seekCommitRunnable)
        cancelAutoNextCountdown()
        seekStateMachine.cancel()
        currentErrorCode = null
        currentErrorMessage = null
        endedByNearEndEof = false
        currentVideoDecoderName = ""
        currentAudioDecoderName = ""
        totalDroppedFrames = 0
        isCurrentSubtitleAss = false
        currentSubSampleMime = ""
        currentSubCodecs = ""
        currentSubLabel = ""
        lastEvaluatedSubtitleSignature = ""
        userSelectedSubtitle = false

        val hadExistingPlayer = exoPlayer != null
        exoPlayer?.let { old ->
            runCatching { old.clearVideoSurfaceView(surfaceView) }
            runCatching { old.stop() }
            runCatching { old.release() }
        }
        exoPlayer = null

        // 先移除视图触发 SurfaceTexture/View detach，再延迟释放 native libass 指针，避免与 AssRenderThread 竞态
        val oldAssController = assController
        assController = null
        assViewContainer?.removeAllViews()
        oldAssController?.let { old ->
            mainHandler.post { runCatching { old.release() } }
        }

        // 原地切集/重试时重建底层 SurfaceView，规避部分 TV SoC 复用同一 Surface 导致 MediaCodec 初始化报错
        if (hadExistingPlayer && ::aspectLayout.isInitialized) {
            val oldSurface = surfaceView
            val idx = aspectLayout.indexOfChild(oldSurface)
            if (idx >= 0) {
                aspectLayout.removeViewAt(idx)
                surfaceView = SurfaceView(this)
                aspectLayout.addView(
                    surfaceView,
                    idx,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
        }

        val controller = SubtitleAssController(
            memoryTier = memoryTier,
            forceStandardMode = forceStandardMode,
        )
        assController = controller
        val assView = controller.createSubtitleView(this)
        assViewContainer?.addView(
            assView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        val targetBufferBytes = resolveTargetBufferBytes(memoryTier)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(20_000, 45_000, 1_500, 4_000)
            .setTargetBufferBytes(targetBufferBytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val trackSelector = SourceFirstTrackSelector(this)
        val trackSelectorBuilder = trackSelector.buildUponParameters()
            .setExceedRendererCapabilitiesIfNecessary(true)
            .setExceedVideoConstraintsIfNecessary(true)
        val prefAudioLangs = audioPreferenceLanguages(settingsSnapshot?.preferredAudioLang.orEmpty())
        if (prefAudioLangs.isNotEmpty()) {
            trackSelectorBuilder.setPreferredAudioLanguages(*prefAudioLangs.toTypedArray())
        }
        trackSelector.parameters = trackSelectorBuilder.build()

        val hdr10Only = hdrMode == "hdr10_only"
        val renderersFactory = controller.createRenderersFactory(this, hdr10Only = hdr10Only)
        val mediaSourceFactory = controller.createMediaSourceFactory(this)
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setTrackSelector(trackSelector)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setSeekParameters(SeekParameters.PREVIOUS_SYNC)
            .setAudioAttributes(audioAttributes, true)
            .build()

        controller.attachPlayer(player)
        controller.loadFallbackFontsAsync(this)
        updateSubtitleLayerVisibility()
        if (controller.isDegraded && !forceStandardMode) {
            val reason = controller.lastDegradeReason.orEmpty()
            uiState.update { it.copy(statusHint = "已切换标准字幕模式") }
            PlayerBridge.emitWarning(mediaPath, "ASS 字幕已降级为标准 SubtitleView: $reason")
        } else if (forceStandardMode) {
            uiState.update { it.copy(statusHint = "标准解码模式") }
        }

        afrController?.attachAudioRouteMonitor(player) { hint ->
            uiState.update { it.copy(statusHint = hint) }
        }

        player.setVideoSurfaceView(surfaceView)
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                currentVideoDecoderName = decoderName
                updateTrackMetadata(player)
            }

            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                currentAudioDecoderName = decoderName
                updateTrackMetadata(player)
            }

            override fun onDroppedVideoFrames(
                eventTime: AnalyticsListener.EventTime,
                droppedFrames: Int,
                elapsedMs: Long,
            ) {
                totalDroppedFrames += droppedFrames
                uiState.update { it.copy(droppedFrames = totalDroppedFrames) }
            }
        })
        player.addListener(object : Player.Listener {
            override fun onCues(cueGroup: CueGroup) {
                val useAssLayer = isCurrentSubtitleAss && assController?.isDegraded == false
                if (!useAssLayer) {
                    standardSubtitleView?.setCues(cueGroup.cues)
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val ratio =
                        (videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio) / videoSize.height.toFloat()
                    naturalVideoRatio = ratio
                    if (uiState.value.aspectRatioMode == "fit" || uiState.value.aspectRatioMode == "zoom") {
                        aspectLayout.setAspectRatio(ratio)
                    }
                    assController?.syncVideoSize(videoSize.width, videoSize.height)
                    updateTrackMetadata(player)
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                rebuildTrackOptions(tracks)
                if (!userSelectedSubtitle && subtitleCandidatesById.isNotEmpty()) {
                    val sig = buildSubtitleSignature()
                    if (sig != lastEvaluatedSubtitleSignature) {
                        lastEvaluatedSubtitleSignature = sig
                        applySmartSubtitleSelection(player)
                    }
                }
                updateTrackMetadata(player)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                syncStateFromPlayer(player)
                val stateName = when (playbackState) {
                    Player.STATE_IDLE -> "idle"
                    Player.STATE_BUFFERING -> "buffering"
                    Player.STATE_READY -> "ready"
                    Player.STATE_ENDED -> "ended"
                    else -> "unknown"
                }
                val pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                if (currentErrorCode == null) {
                    PlayerBridge.emitState(mediaPath, stateName, player.isPlaying, pos, dur)
                }
                if (playbackState == Player.STATE_READY) {
                    updateTrackMetadata(player)
                    scheduleHudAutoHide()
                } else if (playbackState == Player.STATE_ENDED) {
                    if (dur > 0L) {
                        userLibraryRepo?.saveWatchProgress(
                            filePath = mediaPath,
                            title = mediaTitle,
                            subtitle = mediaSubtitle,
                            positionMs = dur,
                            durationMs = dur,
                            forceCompleted = true,
                        )
                    }
                    startAutoNextCountdownIfEligible()
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                syncStateFromPlayer(player)
            }

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                syncStateFromPlayer(player)
                if (playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                    Log.w(TAG, "Playback suppressed: reason=$playbackSuppressionReason")
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                syncStateFromPlayer(player)
                val pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                if (currentErrorCode == null) {
                    PlayerBridge.emitState(mediaPath, if (isPlaying) "playing" else "paused", isPlaying, pos, dur)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val causeChain = generateSequence<Throwable>(error) { it.cause }.toList()
                val rootCause = causeChain.lastOrNull()
                val isEofCause = causeChain.any { it is java.io.EOFException }
                val topFrames = (rootCause ?: error).stackTrace
                    .take(6)
                    .joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
                val detail = buildString {
                    append(error.message ?: error.errorCodeName)
                    if (rootCause != null && rootCause !== error) {
                        append(" · ${rootCause.javaClass.simpleName}: ${rootCause.message.orEmpty()}")
                    }
                    if (topFrames.isNotBlank()) {
                        append("\n@ $topFrames")
                    }
                }
                val durMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                val posMs = player.currentPosition.coerceAtLeast(0L)
                val proxyLastError = runCatching {
                    JSONObject(CoreProxyNative.getDiagnosticsJson()).optString("last_stream_error").trim()
                }.getOrDefault("")
                val nearEndEof = isNearEndEof(
                    errorCode = error.errorCode,
                    isEofCause = isEofCause,
                    positionMs = posMs,
                    durationMs = durMs,
                    proxyHasError = proxyLastError.isNotEmpty(),
                )
                Log.e(
                    TAG,
                    "onPlayerError code=${error.errorCodeName} pos=$posMs/$durMs nearEndEof=$nearEndEof proxyErr='$proxyLastError': $detail",
                    error,
                )

                val vf = player.videoFormat
                val isDvTrack = vf?.sampleMimeType.equals(MimeTypes.VIDEO_DOLBY_VISION, ignoreCase = true) ||
                    vf?.codecs?.lowercase(Locale.US)?.contains("dvhe") == true ||
                    vf?.codecs?.lowercase(Locale.US)?.contains("dvh1") == true
                val isDvDecodingError = error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED && isDvTrack

                val action = resolveErrorRetryAction(
                    errorCode = error.errorCode,
                    ioRetryCount = ioRetryCount,
                    assBypassed = assBypassed,
                    forceStandardMode = forceStandardMode,
                    assActive = assController?.isDegraded == false,
                    isNearEndEof = nearEndEof,
                    isDvDecodingError = isDvDecodingError,
                    dvFallbackAttempted = dvFallbackAttempted,
                    hdr10Only = hdrMode == "hdr10_only",
                )
                val retryPos = if (durMs > 0L) posMs else startPositionMs
                when (action) {
                    "fallback_hdr10" -> {
                        dvFallbackAttempted = true
                        hdrMode = "hdr10_only"
                        PlayerBridge.emitWarning(
                            mediaPath,
                            "Dolby Vision 硬解异常（${error.errorCodeName}），已自动切换 HDR10 兼容模式重试",
                        )
                        uiState.update {
                            it.copy(
                                hdrMode = hdrMode,
                                statusHint = "DV 硬解异常，已切换 HDR10 兼容模式重试...",
                            )
                        }
                        mainHandler.post {
                            if (!hasClosed) {
                                initPlayer(forceStandardMode = forceStandardMode, resumePositionMs = retryPos)
                            }
                        }
                        return
                    }
                    "treat_as_ended" -> {
                        endedByNearEndEof = true
                        Log.w(TAG, "Treating near-end EOF ($posMs/$durMs ms) as playback ended for auto-next")
                        PlayerBridge.emitWarning(
                            mediaPath,
                            "检测到片尾容器 EOF（$posMs/$durMs ms），已按播完处理",
                        )
                        if (durMs > 0L) {
                            userLibraryRepo?.saveWatchProgress(
                                filePath = mediaPath,
                                title = mediaTitle,
                                subtitle = mediaSubtitle,
                                positionMs = durMs,
                                durationMs = durMs,
                                forceCompleted = true,
                            )
                        }
                        runCatching { player.stop() }
                        uiState.update {
                            it.copy(
                                phase = PlaybackUiPhase.ENDED,
                                showPlayButton = true,
                                isPlaying = false,
                                positionMs = if (durMs > 0L) durMs else posMs,
                                errorCode = null,
                                errorMessage = null,
                            )
                        }
                        PlayerBridge.emitState(mediaPath, "ended", false, durMs, durMs)
                        startAutoNextCountdownIfEligible()
                        return
                    }
                    "retry_io" -> {
                        ioRetryCount++
                        PlayerBridge.emitWarning(
                            mediaPath,
                            "流读取异常（${error.errorCodeName}），正在保留字幕管线自动重试（$ioRetryCount/1）",
                        )
                        uiState.update { it.copy(statusHint = "连接中断，正在重试...") }
                        mainHandler.postDelayed({
                            if (!hasClosed) {
                                initPlayer(forceStandardMode = forceStandardMode, resumePositionMs = retryPos)
                            }
                        }, 300L)
                        return
                    }
                    "bypass_ass" -> {
                        assBypassed = true
                        PlayerBridge.emitWarning(
                            mediaPath,
                            "ASS 管线异常（${error.errorCodeName}），已自动切换标准模式重试",
                        )
                        mainHandler.post {
                            if (!hasClosed) {
                                initPlayer(forceStandardMode = true, resumePositionMs = retryPos)
                            }
                        }
                        return
                    }
                }

                currentErrorCode = error.errorCodeName
                currentErrorMessage = detail
                val supportSummary = buildTrackSupportSummary(player.currentTracks)
                PlayerBridge.emitError(mediaPath, error.errorCodeName, detail)
                uiState.update {
                    it.copy(
                        phase = PlaybackUiPhase.ERROR,
                        showPlayButton = true,
                        isPlaying = false,
                        errorCode = error.errorCodeName,
                        errorMessage = detail,
                        trackSupportSummary = supportSummary,
                        hudVisible = false,
                        drawer = PlayerDrawerKind.NONE,
                    )
                }
            }
        })

        val currentSpeed = uiState.value.playbackSpeed
        if (kotlin.math.abs(currentSpeed - 1.0f) > 0.01f) {
            player.playbackParameters = PlaybackParameters(currentSpeed)
        }

        uiState.update {
            it.copy(
                phase = PlaybackUiPhase.PREPARING,
                showPlayButton = false,
                errorCode = null,
                errorMessage = null,
                trackSupportSummary = "",
                videoDecoderName = "",
                audioDecoderName = "",
                droppedFrames = 0,
                seekModeLabel = SEEK_MODE_LABEL,
                seekPreviewMs = null,
                seekDeltaMs = 0L,
                isScrubbing = false,
                hudVisible = true,
            )
        }

        val itemBuilder = MediaItem.Builder().setUri(mediaUrl)
        val extSubs = parseExternalSubtitles()
        if (extSubs.isNotEmpty()) {
            itemBuilder.setSubtitleConfigurations(extSubs)
        }
        val item = itemBuilder.build()

        afrController?.resetTimebaseBeforePrepare(player)
        if (resumePositionMs > 0L) {
            player.setMediaItem(item, resumePositionMs)
        } else {
            player.setMediaItem(item)
        }
        player.playWhenReady = true
        player.prepare()
        exoPlayer = player

        mainHandler.postDelayed(progressTickRunnable, PROGRESS_INTERVAL_MS)
    }

    private fun buildSubtitleSignature(): String =
        subtitleCandidatesById.values
            .sortedBy { it.id }
            .joinToString(";;") { c ->
                "${c.id}|${c.language}|${c.label}|${c.mimeType}|${c.isExternal}|${c.isForced}|${c.isHearingImpaired}"
            }

    private fun applySmartSubtitleSelection(player: ExoPlayer) {
        val candidates = subtitleCandidatesById.values.toList()
        if (candidates.isEmpty()) return
        val prefLang = settingsSnapshot?.preferredSubtitleLang ?: "zh"
        val seriesPref = userLibraryRepo?.getSeriesSubtitlePref(mediaPath)
        val pickedId = SubtitleMatcher.pickBestSubtitleId(candidates, prefLang, seriesPref)
        if (pickedId == null) {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        } else {
            val (group, idx) = trackIdToSubtitleSelection[pickedId] ?: return
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, idx))
                .build()
        }
    }

    private fun syncStateFromPlayer(player: ExoPlayer) {
        if (endedByNearEndEof && currentErrorCode == null) {
            return
        }
        val phase = resolvePlaybackPhase(
            playbackState = player.playbackState,
            playWhenReady = player.playWhenReady,
            isPlaying = player.isPlaying,
            playbackSuppressionReason = player.playbackSuppressionReason,
            hasError = currentErrorCode != null,
        )
        val showPlay = if (currentErrorCode != null) {
            true
        } else {
            Util.shouldShowPlayButton(player)
        }
        val pos = player.currentPosition.coerceAtLeast(0L)
        val buffered = player.bufferedPosition.coerceAtLeast(0L)
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        uiState.update {
            it.copy(
                phase = phase,
                showPlayButton = showPlay,
                isPlaying = player.isPlaying,
                positionMs = pos,
                bufferedPositionMs = buffered,
                durationMs = dur,
                errorCode = currentErrorCode,
                errorMessage = currentErrorMessage,
            )
        }
    }

    private fun updateTrackMetadata(player: ExoPlayer) {
        val vf: Format? = player.videoFormat
        val af: Format? = player.audioFormat

        val codecFull = vf?.sampleMimeType ?: vf?.codecs.orEmpty()
        val shortCodec = formatShortCodecBadge(vf?.codecs ?: vf?.sampleMimeType)
        val w = vf?.width?.takeIf { it > 0 } ?: uiState.value.videoWidth
        val h = vf?.height?.takeIf { it > 0 } ?: uiState.value.videoHeight
        val resBadge = formatResolutionBadge(w, h)
        val fps = vf?.frameRate?.takeIf { it > 0f }?.toDouble() ?: uiState.value.frameRate
        if (vf != null && vf.frameRate > 0f) {
            afrController?.applyForFrameRate(vf.frameRate)
        }

        val isDolbyVision = vf?.sampleMimeType.equals(MimeTypes.VIDEO_DOLBY_VISION, ignoreCase = true) ||
            vf?.codecs?.lowercase()?.contains("dvhe") == true ||
            vf?.codecs?.lowercase()?.contains("dvh1") == true

        val hdrBadge = when {
            isDolbyVision -> "DV"
            vf?.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10"
            vf?.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
            else -> null
        }

        val colorSpace = vf?.colorInfo?.let { ci ->
            val transfer = when (ci.colorTransfer) {
                C.COLOR_TRANSFER_ST2084 -> "PQ/HDR10"
                C.COLOR_TRANSFER_HLG -> "HLG"
                C.COLOR_TRANSFER_SDR -> "SDR"
                else -> ""
            }
            val space = when (ci.colorSpace) {
                C.COLOR_SPACE_BT2020 -> "BT.2020"
                C.COLOR_SPACE_BT709 -> "BT.709"
                C.COLOR_SPACE_BT601 -> "BT.601"
                else -> ""
            }
            listOf(transfer, space).filter { it.isNotEmpty() }.joinToString(" / ")
        }.orEmpty()

        val codecsLower = vf?.codecs?.lowercase().orEmpty()
        val isDvP5 = codecsLower.contains("dvhe.05") || codecsLower.contains("dvh1.05")
        val warn = if (isDvP5 && !dvP5Supported) {
            "检测到 Dolby Vision P5 片源，当前设备不支持 DV P5，建议返回改用外部播放器。"
        } else {
            null
        }

        val audioMime = af?.sampleMimeType?.substringAfter('/').orEmpty()
        val audioCh = if ((af?.channelCount ?: 0) > 0) "${af!!.channelCount}ch" else ""
        val decMode = classifyDecoderLabel(currentAudioDecoderName)
        val audioSummary = listOf(audioMime, audioCh, decMode).filter { it.isNotBlank() }.joinToString(" · ")

        val activeSubIsAss = SubtitleAssController.isAssSubtitleFormat(
            sampleMimeType = currentSubSampleMime,
            codecs = currentSubCodecs,
            label = currentSubLabel,
        )
        isCurrentSubtitleAss = activeSubIsAss
        updateSubtitleLayerVisibility()
        if (w > 0 && h > 0) {
            assController?.syncVideoSize(w, h)
        }
        val ctrl = assController
        val isPgsTrack = SubtitleAssController.isPgsSubtitleFormat(currentSubSampleMime, currentSubCodecs)
        val engineLabel = when {
            activeSubIsAss && ctrl?.isDegraded == false -> ctrl.activePipelineLabel
            isPgsTrack -> "RwPGS(多对象)"
            else -> "标准(SubtitleView)"
        }
        val pipelineBadge = if (activeSubIsAss) {
            ctrl?.activePipelineLabel ?: "标准(SubtitleView)"
        } else {
            null
        }
        val subTrackFormatSummary = if (currentSubSampleMime.isBlank() && currentSubCodecs.isBlank()) {
            "未选择"
        } else {
            val sMime = currentSubSampleMime.ifBlank { "—" }
            val sCodec = currentSubCodecs.ifBlank { "—" }
            "$sMime / codecs=$sCodec"
        }
        val libassSummary = ctrl?.buildLibassStatsSummary().orEmpty()

        uiState.update {
            it.copy(
                videoWidth = w,
                videoHeight = h,
                frameRate = fps,
                videoCodecFull = codecFull,
                videoDecoderName = currentVideoDecoderName,
                audioDecoderName = currentAudioDecoderName,
                resolutionBadge = resBadge,
                videoCodecBadge = shortCodec,
                hdrBadge = hdrBadge,
                subtitleBadge = pipelineBadge,
                subtitleEngineLabel = engineLabel,
                subtitleTrackFormatSummary = subTrackFormatSummary,
                subtitleLibassSummary = libassSummary,
                colorSpace = colorSpace,
                audioCodecSummary = audioSummary,
                warningBanner = warn,
            )
        }

        if (w > 0 && h > 0) {
            PlayerBridge.emitVideoFormat(mediaPath, codecFull, w, h, fps, colorSpace)
        }
    }

    private fun rebuildTrackOptions(tracks: Tracks) {
        trackIdToAudioSelection.clear()
        trackIdToSubtitleSelection.clear()
        subtitleCandidatesById.clear()

        val audioOpts = mutableListOf<TrackOption>()
        var aIdx = 0
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until group.length) {
                val fmt = group.getTrackFormat(i)
                val id = "a_${aIdx++}"
                val name = fmt.label?.takeIf { it.isNotBlank() } ?: "音轨 $aIdx"
                val lang = fmt.language?.takeIf { it.isNotBlank() } ?: ""
                val codec = fmt.sampleMimeType?.substringAfter('/').orEmpty()
                val ch = if (fmt.channelCount > 0) "${fmt.channelCount}ch" else ""
                val meta = listOf(lang, codec, ch).filter { it.isNotBlank() }.joinToString(" · ")
                trackIdToAudioSelection[id] = group to i
                audioOpts.add(TrackOption(id = id, label = name, meta = meta, selected = group.isTrackSelected(i)))
            }
        }

        val textDisabled = exoPlayer?.trackSelectionParameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_TEXT) == true
        val rawSubOpts = mutableListOf<TrackOption>()
        var sIdx = 0
        var anySubSelected = false
        var pickedSampleMime = ""
        var pickedCodecs = ""
        var pickedLabel = ""
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until group.length) {
                val fmt = group.getTrackFormat(i)
                val id = "s_${sIdx++}"
                val name = fmt.label?.takeIf { it.isNotBlank() } ?: "字幕 $sIdx"
                val lang = fmt.language?.takeIf { it.isNotBlank() } ?: ""
                val mime = fmt.sampleMimeType.orEmpty()
                val rawCodecs = fmt.codecs.orEmpty()
                val isAssTrack = SubtitleAssController.isAssSubtitleFormat(mime, rawCodecs, name)
                val displayCodec = when {
                    isAssTrack && mime.equals(MimeTypes.APPLICATION_MEDIA3_CUES, ignoreCase = true) ->
                        rawCodecs.substringAfter('/').ifBlank { "ass" }
                    else -> mime.substringAfter('/')
                }
                val meta = listOf(lang, displayCodec).filter { it.isNotBlank() }.joinToString(" · ")
                val isSelected = !textDisabled && group.isTrackSelected(i)
                if (isSelected) {
                    anySubSelected = true
                    pickedSampleMime = mime
                    pickedCodecs = rawCodecs
                    pickedLabel = name
                }
                trackIdToSubtitleSelection[id] = group to i
                subtitleCandidatesById[id] = SubtitleTrackCandidate(
                    id = id,
                    language = lang,
                    label = name,
                    mimeType = if (isAssTrack) MimeTypes.TEXT_SSA else mime,
                    isExternal = fmt.id?.contains("external", true) == true ||
                        name.endsWith(".ass", true) || name.endsWith(".srt", true) ||
                        name.endsWith(".vtt", true) || name.endsWith(".ssa", true),
                    isForced = (fmt.selectionFlags and C.SELECTION_FLAG_FORCED) != 0,
                    isHearingImpaired = (fmt.roleFlags and C.ROLE_FLAG_CAPTION) != 0 ||
                        (fmt.roleFlags and C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND) != 0,
                )
                rawSubOpts.add(
                    TrackOption(
                        id = id,
                        label = name,
                        meta = meta,
                        selected = isSelected,
                    ),
                )
            }
        }
        currentSubSampleMime = pickedSampleMime
        currentSubCodecs = pickedCodecs
        currentSubLabel = pickedLabel

        val subOpts = listOf(
            TrackOption(id = "off", label = "关闭字幕", selected = textDisabled || !anySubSelected),
        ) + rawSubOpts

        uiState.update { it.copy(audioTracks = audioOpts, subtitleTracks = subOpts) }
    }

    private fun buildTrackSupportSummary(tracks: Tracks): String {
        var videoCount = 0
        var audioCount = 0
        var supportedVideo = 0
        for (group in tracks.groups) {
            when (group.type) {
                C.TRACK_TYPE_VIDEO -> {
                    videoCount += group.length
                    for (i in 0 until group.length) {
                        if (group.isTrackSupported(i)) supportedVideo++
                    }
                }
                C.TRACK_TYPE_AUDIO -> audioCount += group.length
            }
        }
        val proxyErr = runCatching {
            val raw = CoreProxyNative.getDiagnosticsJson()
            val obj = JSONObject(raw)
            val lastErr = obj.optString("last_stream_error").trim()
            val host = obj.optString("active_host").trim()
            val chunks = obj.optInt("cached_chunks", 0)
            buildString {
                if (lastErr.isNotEmpty()) {
                    append("\n代理错误：$lastErr")
                } else {
                    append("\n代理无报错")
                }
                if (host.isNotEmpty()) append(" · $host")
                append(" · 分片=$chunks")
            }
        }.getOrDefault("")
        val appVersion = runCatching {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        }.getOrDefault("").ifBlank { "unknown" }
        val posLabel = exoPlayer?.let { p ->
            val pos = p.currentPosition.coerceAtLeast(0L)
            val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
            if (dur > 0L) " · 进度 ${io.github.ryanwang2333.rw_player.ui.player.formatPlayerTime(pos)}/${io.github.ryanwang2333.rw_player.ui.player.formatPlayerTime(dur)}" else ""
        }.orEmpty()
        return "v$appVersion · 档位=$memoryTier · 视频轨 $videoCount（支持 $supportedVideo） · 音轨 $audioCount · ASS绕过=$assBypassed · IO重试=$ioRetryCount$posLabel$proxyErr"
    }

    private fun selectAudioTrack(id: String) {
        val player = exoPlayer ?: return
        val (group, idx) = trackIdToAudioSelection[id] ?: return
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, idx))
            .build()
    }

    private fun selectSubtitleTrack(id: String) {
        val player = exoPlayer ?: return
        userSelectedSubtitle = true
        val allCandidates = subtitleCandidatesById.values.toList()
        if (id == "off") {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            userLibraryRepo?.saveSeriesSubtitlePref(
                mediaPath,
                SubtitleMatcher.buildPrefForCandidate(null, allCandidates),
            )
            return
        }
        val (group, idx) = trackIdToSubtitleSelection[id] ?: return
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, idx))
            .build()
        val chosen = subtitleCandidatesById[id]
        userLibraryRepo?.saveSeriesSubtitlePref(
            mediaPath,
            SubtitleMatcher.buildPrefForCandidate(chosen, allCandidates),
        )
    }

    private fun setPlaybackSpeed(speed: Float) {
        val player = exoPlayer ?: return
        player.playbackParameters = PlaybackParameters(speed)
        uiState.update { it.copy(playbackSpeed = speed) }
    }

    private fun togglePlayPause() {
        val player = exoPlayer ?: return
        cancelAutoNextCountdown()
        val wasShowingPlay = Util.shouldShowPlayButton(player)
        Util.handlePlayPauseButtonAction(player)
        showCenterPulse(if (wasShowingPlay) "play" else "pause")
        syncStateFromPlayer(player)
        scheduleHudAutoHide()
    }

    private fun showCenterPulse(icon: String) {
        uiState.update { it.copy(centerPulseIcon = icon) }
        mainHandler.removeCallbacks(hidePulseRunnable)
        mainHandler.postDelayed(hidePulseRunnable, PULSE_HIDE_MS)
    }

    private fun accumulateSeek(deltaMs: Long) {
        val player = exoPlayer ?: return
        cancelAutoNextCountdown()
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val target = seekStateMachine.step(
            currentPositionMs = player.currentPosition.coerceAtLeast(0L),
            durationMs = dur,
            stepDeltaMs = deltaMs,
        )
        uiState.update {
            it.copy(
                seekPreviewMs = target,
                seekDeltaMs = seekStateMachine.deltaMs,
                isScrubbing = true,
            )
        }
        mainHandler.removeCallbacks(hideHudRunnable)
        mainHandler.removeCallbacks(seekCommitRunnable)
        mainHandler.postDelayed(seekCommitRunnable, SEEK_COMMIT_DEBOUNCE_MS)
    }

    private fun commitPendingSeek() {
        val target = seekStateMachine.consumeCommit() ?: return
        val player = exoPlayer
        uiState.update {
            it.copy(
                positionMs = target,
                seekPreviewMs = null,
                seekDeltaMs = 0L,
                isScrubbing = false,
            )
        }
        player?.seekTo(target)
        scheduleHudAutoHide()
    }

    private fun cancelPendingSeek(): Boolean {
        mainHandler.removeCallbacks(seekCommitRunnable)
        val cancelled = seekStateMachine.cancel()
        if (cancelled) {
            uiState.update {
                it.copy(
                    seekPreviewMs = null,
                    seekDeltaMs = 0L,
                    isScrubbing = false,
                )
            }
            scheduleHudAutoHide()
        }
        return cancelled
    }

    private fun scheduleHudAutoHide() {
        mainHandler.removeCallbacks(hideHudRunnable)
        val st = uiState.value
        if (shouldScheduleHudAutoHide(st.phase, st.drawer, seekStateMachine.isScrubbing, st.hudVisible)) {
            mainHandler.postDelayed(hideHudRunnable, HUD_AUTO_HIDE_MS)
        }
    }

    private fun releasePlayerInstanceOnly() {
        mainHandler.removeCallbacks(progressTickRunnable)
        mainHandler.removeCallbacks(seekCommitRunnable)
        cancelAutoNextCountdown()
        seekStateMachine.cancel()

        val oldPlayer = exoPlayer
        exoPlayer = null
        if (oldPlayer != null) {
            runCatching { oldPlayer.clearVideoSurfaceView(surfaceView) }
            runCatching { oldPlayer.stop() }
            runCatching { oldPlayer.release() }
        }

        val oldAss = assController
        assController = null
        assViewContainer?.removeAllViews()
        oldAss?.let { old ->
            mainHandler.post { runCatching { old.release() } }
        }
    }

    private fun openInExternalPlayer() {
        val pos = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: externalPlayerSavedPosMs
        val intent = ExternalPlayerLauncher.prepareLaunchIntent(
            context = this,
            url = mediaUrl,
            title = mediaTitle.ifBlank { "RwPlayer" },
            fileName = mediaPath.substringAfterLast('/'),
            startPositionMs = pos,
            preferredPackage = settingsSnapshot?.externalPlayerPackage,
        )
        if (intent == null) {
            uiState.update {
                it.copy(statusHint = "未检测到外部播放器，可安装 VLC / Nova / MX / JustPlayer / Kodi")
            }
            return
        }
        // 启动外部播放器前彻底释放 ExoPlayer 与硬件解码器（避免与外部播放器抢占 4K DV 硬解通道）
        externalPlayerSavedPosMs = pos
        externalPlayerWasPlaying = exoPlayer?.playWhenReady == true
        externalPlayerActive = true
        currentErrorCode = null
        currentErrorMessage = null
        releasePlayerInstanceOnly()

        ProxyKeepAliveService.start(this)
        runCatching {
            externalPlayerResultLauncher.launch(intent)
        }.onFailure {
            externalPlayerActive = false
            ProxyKeepAliveService.stop(this)
            uiState.update { it.copy(statusHint = "拉起外部播放器失败") }
            if (!hasClosed) {
                initPlayer(forceStandardMode = assBypassed, resumePositionMs = pos)
            }
        }
    }

    private fun registerBackCallback() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (uiState.value.autoPlayCountdownSec != null) {
                        cancelAutoNextCountdown()
                        return
                    }
                    val st = uiState.value
                    val isSecondBack = if (
                        st.phase != PlaybackUiPhase.ERROR &&
                        st.drawer == PlayerDrawerKind.NONE &&
                        !seekStateMachine.isScrubbing &&
                        !st.hudVisible
                    ) {
                        exitTracker.onBackPressed(SystemClock.elapsedRealtime()) ==
                            DoubleBackExitTracker.Result.EXIT
                    } else {
                        exitTracker.reset()
                        false
                    }
                    when (
                        resolvePlayerBackAction(
                            phase = st.phase,
                            drawer = st.drawer,
                            isScrubbing = seekStateMachine.isScrubbing,
                            hudVisible = st.hudVisible,
                            isSecondBackWithinWindow = isSecondBack,
                        )
                    ) {
                        PlayerBackAction.EXIT_DIRECT -> closeAndFinish("error_back")
                        PlayerBackAction.CLOSE_DRAWER -> {
                            uiState.update { it.copy(drawer = PlayerDrawerKind.NONE) }
                            scheduleHudAutoHide()
                        }
                        PlayerBackAction.CANCEL_SEEK -> {
                            cancelPendingSeek()
                        }
                        PlayerBackAction.HIDE_HUD -> {
                            mainHandler.removeCallbacks(hideHudRunnable)
                            uiState.update { it.copy(hudVisible = false) }
                        }
                        PlayerBackAction.SHOW_EXIT_PROMPT -> {
                            uiState.update {
                                it.copy(
                                    exitHintVisible = true,
                                    exitHintMessage = "再按一次返回键退出播放",
                                )
                            }
                            mainHandler.removeCallbacks(hideExitHintRunnable)
                            mainHandler.postDelayed(hideExitHintRunnable, EXIT_HINT_HIDE_MS)
                        }
                        PlayerBackAction.EXIT_CONFIRMED -> {
                            mainHandler.removeCallbacks(hideExitHintRunnable)
                            uiState.update { it.copy(exitHintVisible = false) }
                            closeAndFinish("back")
                        }
                    }
                }
            },
        )
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val st = uiState.value

        if (st.phase == PlaybackUiPhase.ERROR) {
            return super.onKeyDown(keyCode, event)
        }

        if (st.drawer != PlayerDrawerKind.NONE) {
            if (keyCode == KeyEvent.KEYCODE_MENU && event.repeatCount == 0) {
                uiState.update { it.copy(drawer = PlayerDrawerKind.NONE) }
                scheduleHudAutoHide()
                return true
            }
            return super.onKeyDown(keyCode, event)
        }

        if (st.hudVisible) {
            when (keyCode) {
                KeyEvent.KEYCODE_INFO -> {
                    if (event.repeatCount == 0) {
                        val nextShow = !uiState.value.showStats
                        uiState.update { it.copy(showStats = nextShow) }
                        updateStatsPolling(nextShow)
                    }
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_MEDIA_PLAY,
                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    if (event.repeatCount == 0) togglePlayPause()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    accumulateSeek(10_000L)
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    accumulateSeek(-10_000L)
                    return true
                }
                else -> {
                    if (!seekStateMachine.isScrubbing) {
                        scheduleHudAutoHide()
                    }
                }
            }
            return super.onKeyDown(keyCode, event)
        }

        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (event.repeatCount == 0) {
                    if (seekStateMachine.isScrubbing) {
                        mainHandler.removeCallbacks(seekCommitRunnable)
                        commitPendingSeek()
                    } else {
                        togglePlayPause()
                    }
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (event.repeatCount == 0) togglePlayPause()
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                val dur = exoPlayer?.duration?.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                val mult = if (event.repeatCount > 0) {
                    calculateSeekAccelerationMultiplier(
                        repeatCount = (event.repeatCount - HOLD_TO_SEEK_REPEAT_START_COUNT).coerceAtLeast(0),
                        durationMs = dur,
                    )
                } else {
                    1
                }
                accumulateSeek(-10_000L * mult)
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                val dur = exoPlayer?.duration?.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                val mult = if (event.repeatCount > 0) {
                    calculateSeekAccelerationMultiplier(
                        repeatCount = (event.repeatCount - HOLD_TO_SEEK_REPEAT_START_COUNT).coerceAtLeast(0),
                        durationMs = dur,
                    )
                } else {
                    1
                }
                accumulateSeek(10_000L * mult)
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_MENU -> {
                if (event.repeatCount == 0) {
                    uiState.update { it.copy(hudVisible = true) }
                    scheduleHudAutoHide()
                }
                return true
            }
            KeyEvent.KEYCODE_INFO -> {
                if (event.repeatCount == 0) {
                    val nextShow = !uiState.value.showStats
                    uiState.update { it.copy(showStats = nextShow) }
                    updateStatsPolling(nextShow)
                }
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val st = uiState.value
        if (!st.hudVisible &&
            st.drawer == PlayerDrawerKind.NONE &&
            st.phase != PlaybackUiPhase.ERROR &&
            (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
                keyCode == KeyEvent.KEYCODE_MEDIA_REWIND || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
        ) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun showFatalFallbackUi(summary: String, stackTrace: String) {
        runCatching {
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.parseColor("#FF11131B"))
                setPadding(48, 40, 48, 40)
            }
            val title = TextView(this).apply {
                text = "播放器启动异常"
                setTextColor(Color.parseColor("#FFF87171"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val desc = TextView(this).apply {
                text = summary
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setPadding(0, 16, 0, 16)
            }
            val closeBtn = Button(this).apply {
                text = "返回"
                isFocusable = true
                setOnClickListener { closeAndFinish("fatal_fallback_close") }
            }
            val scroll = ScrollView(this).apply { setPadding(0, 16, 0, 0) }
            val traceTv = TextView(this).apply {
                text = stackTrace.take(4000)
                setTextColor(Color.parseColor("#FF94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            }
            scroll.addView(traceTv)
            container.addView(title)
            container.addView(desc)
            container.addView(closeBtn)
            container.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            setContentView(container)
            closeBtn.requestFocus()
        }.onFailure {
            if (!isFinishing) finish()
        }
    }

    private fun closeAndFinish(reason: String) {
        releasePlayer(reason)
        if (!isFinishing) finish()
    }

    private fun releasePlayer(reason: String) {
        if (hasClosed) return
        hasClosed = true

        cancelAutoNextCountdown()
        statsPollJob?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        activityScope.cancel()
        seekStateMachine.cancel()
        PlayerBridge.unregisterActivePlayer(closeAction)

        val player = exoPlayer
        exoPlayer = null
        val pos = runCatching { player?.currentPosition?.coerceAtLeast(0L) ?: 0L }.getOrDefault(0L)
        val dur = runCatching { player?.duration?.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L }.getOrDefault(0L)
        if (player != null) {
            runCatching { player.stop() }
            runCatching { player.release() }
        }

        openListClient?.httpClient?.let { hc ->
            runCatching { hc.connectionPool.evictAll() }
            runCatching { hc.dispatcher.executorService.shutdown() }
        }
        openListClient = null
        proxyCoordinator = null

        assController?.let { runCatching { it.release() } }
        assController = null

        afrController?.let { runCatching { it.restoreOriginalModeAndRelease() } }
        afrController = null

        if (dur > 0L && mediaPath.isNotBlank()) {
            userLibraryRepo?.saveWatchProgress(
                filePath = mediaPath,
                title = mediaTitle,
                subtitle = mediaSubtitle,
                positionMs = pos,
                durationMs = dur,
                forceCompleted = UserLibraryLogic.isCompleted(pos, dur),
            )
        }
        PlayerBridge.emitClosed(mediaPath, pos, dur, reason)
    }

    override fun onDestroy() {
        releasePlayer("destroy")
        super.onDestroy()
    }
}
