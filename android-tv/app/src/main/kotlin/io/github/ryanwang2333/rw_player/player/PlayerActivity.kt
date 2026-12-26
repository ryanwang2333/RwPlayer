package io.github.ryanwang2333.rw_player.player

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import androidx.annotation.OptIn
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.SubtitleView
import io.github.ryanwang2333.rw_player.device.TvCapabilityProbe
import io.github.ryanwang2333.rw_player.external.ExternalPlayerLauncher
import io.github.ryanwang2333.rw_player.ui.player.PlaybackUiPhase
import io.github.ryanwang2333.rw_player.ui.player.PlayerDrawerKind
import io.github.ryanwang2333.rw_player.ui.player.PlayerOverlayState
import io.github.ryanwang2333.rw_player.ui.player.RwPlayerOverlay
import io.github.ryanwang2333.rw_player.ui.player.TrackOption
import io.github.ryanwang2333.rw_player.ui.player.formatResolutionBadge
import io.github.ryanwang2333.rw_player.ui.player.formatShortCodecBadge
import io.github.ryanwang2333.rw_player.ui.player.resolvePlaybackPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import org.json.JSONArray

/**
 * 现代纯原生 TV 4K HDR 播放页（Step 2.1）：
 * - 底层硬件图层（`SurfaceView` + 标准 `SubtitleView` + `AssSubtitleView(OVERLAY_CANVAS)`）完全独立零遮挡；
 * - 顶层挂载 Compose for TV `RwPlayerOverlay` 渐变影院 HUD、右侧选单抽屉与透明错误重试卡片；
 * - 完整区分 `IDLE` / `BUFFERING` / `PLAYING` / `PAUSED` / `SUPPRESSED` / `ENDED` / `ERROR`，
 *   杜绝真实 `PlaybackException` 被 `onProgressTick` 覆盖伪装为「已暂停」；
 * - 内置一次自动 ASS 绕过重试降级与 `DefaultTrackSelector` 能力越界容错。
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

        private const val PROGRESS_INTERVAL_MS = 500L
        private const val HUD_AUTO_HIDE_MS = 4_000L
        private const val PULSE_HIDE_MS = 900L
        private const val SEEK_COMMIT_DEBOUNCE_MS = 350L

        private const val LOW_MEM_BUFFER_BYTES = 24 * 1024 * 1024
        private const val STD_MEM_BUFFER_BYTES = 32 * 1024 * 1024
        private const val HIGH_MEM_BUFFER_BYTES = 48 * 1024 * 1024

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
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val uiState = MutableStateFlow(PlayerOverlayState())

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

    private var dvP5Supported: Boolean = false
    private var currentAudioDecoderName: String = ""
    private var currentErrorCode: String? = null
    private var currentErrorMessage: String? = null
    private var assBypassed: Boolean = false
    private var hasClosed: Boolean = false
    private var wasPlayingBeforePause: Boolean = false

    private var pendingSeekTargetMs: Long? = null
    private var pendingSeekDeltaMs: Long = 0L

    private val trackIdToAudioSelection = mutableMapOf<String, Pair<Tracks.Group, Int>>()
    private val trackIdToSubtitleSelection = mutableMapOf<String, Pair<Tracks.Group, Int>>()

    private val closeAction: () -> Unit = { closeAndFinish("remote_close") }

    private val hideHudRunnable = Runnable {
        val st = uiState.value
        if (st.drawer == PlayerDrawerKind.NONE &&
            st.phase == PlaybackUiPhase.PLAYING &&
            pendingSeekTargetMs == null
        ) {
            uiState.update { it.copy(hudVisible = false) }
        }
    }

    private val hidePulseRunnable = Runnable {
        uiState.update { it.copy(centerPulseIcon = null) }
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
            val probe = runCatching { TvCapabilityProbe.probe(this) }.getOrDefault(emptyMap())
            val probedTier = (probe["memoryTier"] as? String)?.trim()?.lowercase().orEmpty()
                .ifEmpty { "standard" }
            memoryTier = readStringExtraSafely(intent, EXTRA_MEMORY_TIER).trim().lowercase()
                .ifEmpty { probedTier }
            hdrMode = readStringExtraSafely(intent, EXTRA_HDR_MODE).trim().lowercase()
                .ifEmpty { "auto" }
            afrMode = readStringExtraSafely(intent, EXTRA_AFR_MODE).trim().lowercase()
                .ifEmpty { AfrController.MODE_SEAMLESS }
            externalSubtitlesJson = readStringExtraSafely(intent, EXTRA_EXTERNAL_SUBTITLES_JSON)
            startPositionMs = readLongExtraSafely(intent, EXTRA_START_POSITION_MS, 0L)

            dvP5Supported = runCatching {
                val hdrs = probe["hdrTypes"] as? List<*>
                probe["dvSupportsP5"] == true && hdrs?.contains("dolby_vision") == true
            }.getOrDefault(false)

            val afr = AfrController(this, afrMode)
            afrController = afr

            uiState.value = PlayerOverlayState(
                title = mediaTitle.ifBlank { mediaPath.substringAfterLast('/').ifBlank { "RwPlayer" } },
                subtitle = mediaSubtitle,
                phase = PlaybackUiPhase.PREPARING,
                memoryTier = memoryTier,
                cacheMb = resolveBufferMb(memoryTier),
                hdrMode = hdrMode,
                afrMode = afr.normalizedMode(),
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
                        errorCode = currentErrorCode,
                        errorMessage = currentErrorMessage,
                    )
                }
                return
            }

            initPlayer(forceStandardMode = false, resumePositionMs = startPositionMs)
            scheduleHudAutoHide()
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

    @kotlin.OptIn(ExperimentalTvMaterial3Api::class)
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
                setApplyEmbeddedStyles(true)
                setApplyEmbeddedFontSizes(true)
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
                MaterialTheme(
                    colorScheme = darkColorScheme(background = androidx.compose.ui.graphics.Color.Transparent),
                ) {
                    val state by uiState.collectAsState()
                    RwPlayerOverlay(
                        state = state,
                        onUserInteraction = { scheduleHudAutoHide() },
                        onTogglePlayPause = { togglePlayPause() },
                        onSeekStep = { deltaMs, commit ->
                            if (commit) {
                                mainHandler.removeCallbacks(seekCommitRunnable)
                                commitPendingSeek()
                            } else {
                                accumulateSeek(deltaMs)
                            }
                        },
                        onSelectAudioTrack = { id -> selectAudioTrack(id) },
                        onSelectSubtitleTrack = { id -> selectSubtitleTrack(id) },
                        onSelectSpeed = { speed -> setPlaybackSpeed(speed) },
                        onOpenDrawer = { kind ->
                            mainHandler.removeCallbacks(hideHudRunnable)
                            uiState.update { it.copy(hudVisible = true, drawer = kind) }
                        },
                        onCloseDrawer = {
                            uiState.update { it.copy(drawer = PlayerDrawerKind.NONE) }
                            scheduleHudAutoHide()
                        },
                        onToggleStats = {
                            uiState.update { it.copy(showStats = !it.showStats) }
                            scheduleHudAutoHide()
                        },
                        onPrevEpisode = {},
                        onNextEpisode = {},
                        onOpenExternal = { openInExternalPlayer() },
                        onRetry = {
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
        currentErrorCode = null
        currentErrorMessage = null
        currentAudioDecoderName = ""

        exoPlayer?.let { old ->
            runCatching { old.stop() }
            runCatching { old.release() }
        }
        exoPlayer = null

        assController?.let { old -> runCatching { old.release() } }
        assController = null
        assViewContainer?.removeAllViews()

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
            .setBufferDurationsMs(15_000, 30_000, 1_500, 3_000)
            .setTargetBufferBytes(targetBufferBytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        // 允许能力越界回退，避免部分 TV/模拟器将高规格 HEVC 10bit / HDR 直接判定不支持而黑屏
        val trackSelector = DefaultTrackSelector(this).apply {
            parameters = buildUponParameters()
                .setExceedRendererCapabilitiesIfNecessary(true)
                .setExceedVideoConstraintsIfNecessary(true)
                .build()
        }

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
            .setAudioAttributes(audioAttributes, true)
            .build()

        controller.attachPlayer(player)
        controller.loadFallbackFontsAsync(this)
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
            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                currentAudioDecoderName = decoderName
                updateTrackMetadata(player)
            }
        })
        player.addListener(object : Player.Listener {
            override fun onCues(cueGroup: CueGroup) {
                standardSubtitleView?.setCues(cueGroup.cues)
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val ratio =
                        (videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio) / videoSize.height.toFloat()
                    aspectLayout.setAspectRatio(ratio)
                    updateTrackMetadata(player)
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                rebuildTrackOptions(tracks)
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
                }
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
                val rootCause = generateSequence<Throwable>(error) { it.cause }.lastOrNull()
                val detail = buildString {
                    append(error.message ?: error.errorCodeName)
                    if (rootCause != null && rootCause !== error) {
                        append(" · ${rootCause.javaClass.simpleName}: ${rootCause.message.orEmpty()}")
                    }
                }
                Log.e(TAG, "onPlayerError code=${error.errorCodeName}: $detail", error)

                // 自动一次 ASS 绕过重试：防 AssMatroskaExtractor 与特定容器/Media3 版本不兼容导致黑屏卡住
                if (!assBypassed && !forceStandardMode && assController?.isDegraded == false) {
                    assBypassed = true
                    PlayerBridge.emitWarning(
                        mediaPath,
                        "ASS 管线异常（${error.errorCodeName}），已自动切换标准模式重试",
                    )
                    val retryPos = player.currentPosition.coerceAtLeast(0L)
                    mainHandler.post {
                        if (!hasClosed) {
                            initPlayer(forceStandardMode = true, resumePositionMs = retryPos)
                        }
                    }
                    return
                }

                currentErrorCode = error.errorCodeName
                currentErrorMessage = detail
                val supportSummary = buildTrackSupportSummary(player.currentTracks)
                PlayerBridge.emitError(mediaPath, error.errorCodeName, detail)
                uiState.update {
                    it.copy(
                        phase = PlaybackUiPhase.ERROR,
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

        uiState.update {
            it.copy(
                phase = PlaybackUiPhase.PREPARING,
                errorCode = null,
                errorMessage = null,
                trackSupportSummary = "",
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

    private fun syncStateFromPlayer(player: ExoPlayer) {
        val phase = resolvePlaybackPhase(
            playbackState = player.playbackState,
            playWhenReady = player.playWhenReady,
            isPlaying = player.isPlaying,
            playbackSuppressionReason = player.playbackSuppressionReason,
            hasError = currentErrorCode != null,
        )
        val pos = player.currentPosition.coerceAtLeast(0L)
        val buffered = player.bufferedPosition.coerceAtLeast(0L)
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        uiState.update {
            it.copy(
                phase = phase,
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

        val hdrBadge = when {
            vf?.codecs?.lowercase()?.contains("dvhe") == true ||
                vf?.codecs?.lowercase()?.contains("dvh1") == true -> "DV"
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
        val decLower = currentAudioDecoderName.lowercase()
        val decMode = when {
            decLower.contains("ffmpeg") -> "FFmpeg软解"
            decLower.isEmpty() -> ""
            decLower.contains("c2.android") || decLower.contains("omx.google") -> "系统软解"
            else -> "硬解/直通"
        }
        val audioSummary = listOf(audioMime, audioCh, decMode).filter { it.isNotBlank() }.joinToString(" · ")

        val activeSubIsAss = uiState.value.subtitleTracks.any {
            it.selected && (it.meta.contains("ssa", true) || it.meta.contains("ass", true))
        }

        uiState.update {
            it.copy(
                videoWidth = w,
                videoHeight = h,
                frameRate = fps,
                videoCodecFull = codecFull,
                resolutionBadge = resBadge,
                videoCodecBadge = shortCodec,
                hdrBadge = hdrBadge,
                subtitleBadge = if (activeSubIsAss) "ASS" else null,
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
        val subOpts = mutableListOf(
            TrackOption(id = "off", label = "关闭字幕", selected = textDisabled),
        )
        var sIdx = 0
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until group.length) {
                val fmt = group.getTrackFormat(i)
                val id = "s_${sIdx++}"
                val name = fmt.label?.takeIf { it.isNotBlank() } ?: "字幕 $sIdx"
                val lang = fmt.language?.takeIf { it.isNotBlank() } ?: ""
                val codec = fmt.sampleMimeType?.substringAfter('/').orEmpty()
                val meta = listOf(lang, codec).filter { it.isNotBlank() }.joinToString(" · ")
                trackIdToSubtitleSelection[id] = group to i
                subOpts.add(
                    TrackOption(
                        id = id,
                        label = name,
                        meta = meta,
                        selected = !textDisabled && group.isTrackSelected(i),
                    ),
                )
            }
        }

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
        return "轨道探测：视频轨 $videoCount（硬/软解支持 $supportedVideo） · 音轨 $audioCount · ASS绕过=$assBypassed"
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
        if (id == "off") {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            return
        }
        val (group, idx) = trackIdToSubtitleSelection[id] ?: return
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, idx))
            .build()
    }

    private fun setPlaybackSpeed(speed: Float) {
        val player = exoPlayer ?: return
        player.playbackParameters = PlaybackParameters(speed)
        uiState.update { it.copy(playbackSpeed = speed) }
    }

    private fun togglePlayPause() {
        val player = exoPlayer ?: return
        if (player.isPlaying) {
            player.pause()
            showCenterPulse("⏸")
        } else {
            player.play()
            showCenterPulse("▶")
        }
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
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: Long.MAX_VALUE
        val base = pendingSeekTargetMs ?: player.currentPosition.coerceAtLeast(0L)
        val target = (base + deltaMs).coerceIn(0L, dur)
        pendingSeekTargetMs = target
        pendingSeekDeltaMs += deltaMs
        uiState.update { it.copy(seekPreviewMs = target, seekDeltaMs = pendingSeekDeltaMs) }
        mainHandler.removeCallbacks(seekCommitRunnable)
        mainHandler.postDelayed(seekCommitRunnable, SEEK_COMMIT_DEBOUNCE_MS)
    }

    private fun commitPendingSeek() {
        val target = pendingSeekTargetMs ?: return
        pendingSeekTargetMs = null
        pendingSeekDeltaMs = 0L
        exoPlayer?.seekTo(target)
        uiState.update { it.copy(seekPreviewMs = null, seekDeltaMs = 0L) }
        scheduleHudAutoHide()
    }

    private fun scheduleHudAutoHide() {
        mainHandler.removeCallbacks(hideHudRunnable)
        if (uiState.value.drawer == PlayerDrawerKind.NONE &&
            uiState.value.phase == PlaybackUiPhase.PLAYING
        ) {
            mainHandler.postDelayed(hideHudRunnable, HUD_AUTO_HIDE_MS)
        }
    }

    private fun openInExternalPlayer() {
        val pos = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
        val ok = ExternalPlayerLauncher.launch(
            activity = this,
            url = mediaUrl,
            title = mediaTitle.ifBlank { "RwPlayer" },
            fileName = mediaPath.substringAfterLast('/'),
            startPositionMs = pos,
        )
        if (!ok) {
            uiState.update { it.copy(statusHint = "未检测到可用的外部视频播放器") }
        }
    }

    private fun registerBackCallback() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val st = uiState.value
                    when {
                        st.phase == PlaybackUiPhase.ERROR -> closeAndFinish("error_back")
                        st.drawer != PlayerDrawerKind.NONE -> {
                            uiState.update { it.copy(drawer = PlayerDrawerKind.NONE) }
                            scheduleHudAutoHide()
                        }
                        st.hudVisible -> {
                            mainHandler.removeCallbacks(hideHudRunnable)
                            uiState.update { it.copy(hudVisible = false) }
                        }
                        else -> closeAndFinish("back")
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
                        uiState.update { it.copy(showStats = !it.showStats) }
                    }
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    if (event.repeatCount == 0) togglePlayPause()
                    return true
                }
                else -> scheduleHudAutoHide()
            }
            return super.onKeyDown(keyCode, event)
        }

        // HUD 隐藏时的纯遥控器快捷键
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (event.repeatCount == 0) togglePlayPause()
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                accumulateSeek(-10_000L)
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                accumulateSeek(10_000L)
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
                    uiState.update { it.copy(showStats = !it.showStats) }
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
            (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
        ) {
            mainHandler.removeCallbacks(seekCommitRunnable)
            commitPendingSeek()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun showFatalFallbackUi(summary: String, stackTrace: String) {
        runCatching {
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.parseColor("#FF0B0E14"))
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

        mainHandler.removeCallbacksAndMessages(null)
        PlayerBridge.unregisterActivePlayer(closeAction)

        val player = exoPlayer
        exoPlayer = null
        val pos = runCatching { player?.currentPosition?.coerceAtLeast(0L) ?: 0L }.getOrDefault(0L)
        val dur = runCatching { player?.duration?.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L }.getOrDefault(0L)
        if (player != null) {
            runCatching { player.stop() }
            runCatching { player.release() }
        }

        assController?.let { runCatching { it.release() } }
        assController = null

        afrController?.let { runCatching { it.restoreOriginalModeAndRelease() } }
        afrController = null

        PlayerBridge.emitClosed(mediaPath, pos, dur, reason)
    }

    override fun onDestroy() {
        releasePlayer("destroy")
        super.onDestroy()
    }
}
