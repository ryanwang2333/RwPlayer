package io.github.ryanwang2333.rw_player.player

import android.app.Activity
import android.content.Context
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
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.SubtitleView
import io.github.ryanwang2333.rw_player.device.TvCapabilityProbe
import org.json.JSONArray

/**
 * 同进程纯原生 Kotlin 4K HDR 播放页（M2 完整版）。
 * - 顶层 `try/catch (Throwable)` 防静默闪退：异常通过 `PlayerBridge.emitError` 回传给 Flutter；
 * - ASS 特效字幕与 AFR 均内置安全降级熔断，绝不拖垮主视频播放；
 * - 所有 Intent 数值字段支持 `Number` 安全转换，杜绝 `Integer cannot be cast to Long`。
 */
@OptIn(UnstableApi::class)
class PlayerActivity : Activity() {
    companion object {
        private const val TAG = "PlayerActivity"

        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_MEMORY_TIER = "memoryTier"
        const val EXTRA_START_POSITION_MS = "startPositionMs"
        const val EXTRA_MEDIA_PATH = "mediaPath"
        const val EXTRA_HDR_MODE = "hdrMode"
        const val EXTRA_AFR_MODE = "afrMode"
        const val EXTRA_EXTERNAL_SUBTITLES_JSON = "externalSubtitlesJson"

        private const val PROGRESS_INTERVAL_MS = 1_000L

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

        fun resolveBufferMb(memoryTier: String): Int = resolveTargetBufferBytes(memoryTier) / (1024 * 1024)
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private var exoPlayer: ExoPlayer? = null
    private var assController: SubtitleAssController? = null
    private var afrController: AfrController? = null
    private var osdController: PlayerOsdController? = null

    private lateinit var aspectLayout: AspectRatioFrameLayout
    private lateinit var surfaceView: SurfaceView
    private var standardSubtitleView: SubtitleView? = null

    private var mediaUrl: String = ""
    private var mediaTitle: String = ""
    private var mediaPath: String = ""
    private var memoryTier: String = "standard"
    private var hdrMode: String = "auto"
    private var afrMode: String = AfrController.MODE_SEAMLESS
    private var externalSubtitlesJson: String = ""
    private var startPositionMs: Long = 0L

    private var dvP5Supported: Boolean = false
    private var currentCodec: String = "—"
    private var currentWidth: Int = 0
    private var currentHeight: Int = 0
    private var currentFrameRate: Double = 0.0
    private var currentColorSpace: String = "—"
    private var currentAudioDecoderName: String = ""
    private var hasClosed: Boolean = false

    private val closeAction: () -> Unit = {
        closeAndFinish("remote_close")
    }

    private val progressTickRunnable = object : Runnable {
        override fun run() {
            val player = exoPlayer ?: return
            if (!hasClosed) {
                val pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                PlayerBridge.emitProgress(mediaPath, pos, dur, player.isPlaying)
                osdController?.onProgressTick()
                mainHandler.postDelayed(this, PROGRESS_INTERVAL_MS)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            applyImmersiveFullscreen()

            mediaUrl = readStringExtraSafely(intent, EXTRA_URL).trim()
            mediaTitle = readStringExtraSafely(intent, EXTRA_TITLE).trim()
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
            val cacheMb = resolveBufferMb(memoryTier)
            val osd = PlayerOsdController(
                context = this,
                title = mediaTitle,
                memoryTier = memoryTier,
                cacheMb = cacheMb,
                hdrMode = hdrMode,
                afrMode = afr.normalizedMode(),
            )
            osdController = osd

            buildUi()
            PlayerBridge.registerActivePlayer(closeAction)

            if (mediaUrl.isEmpty()) {
                PlayerBridge.emitError(mediaPath, "EMPTY_URL", "播放地址为空")
                osd.showError("播放地址为空（按返回键退出）")
                return
            }

            initPlayer()
            osd.showTemporarily()
        } catch (t: Throwable) {
            val topFrame = t.stackTrace.firstOrNull()?.let { "${it.className}.${it.methodName}:${it.lineNumber}" }.orEmpty()
            val detail = "${t.javaClass.simpleName}: ${t.message.orEmpty()}" +
                if (topFrame.isNotEmpty()) " @ $topFrame" else ""
            Log.e(TAG, "PlayerActivity onCreate failed: $detail", t)
            PlayerBridge.emitError(mediaPath, t.javaClass.simpleName, detail)
            showFatalFallbackUi(detail, t.stackTraceToString())
        }
    }

    private fun showFatalFallbackUi(summary: String, stackTrace: String) {
        runCatching {
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.parseColor("#FF0B0E14"))
                setPadding(48, 40, 48, 40)
            }
            val title = TextView(this).apply {
                text = "播放器启动异常（已拦截闪退）"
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
            val scroll = ScrollView(this).apply {
                setPadding(0, 16, 0, 0)
            }
            val traceTv = TextView(this).apply {
                text = stackTrace.take(4000)
                setTextColor(Color.parseColor("#FF94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.MONOSPACE
            }
            scroll.addView(traceTv)
            container.addView(title)
            container.addView(desc)
            container.addView(
                closeBtn,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            container.addView(
                scroll,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                ),
            )
            setContentView(container)
            closeBtn.requestFocus()
        }.onFailure { err ->
            Log.e(TAG, "showFatalFallbackUi failed", err)
            if (!isFinishing) {
                finish()
            }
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

        // 1) 标准 Media3 SubtitleView：专责 PGS 图形字幕与常规 SRT/WebVTT（裸 Theme 异常安全降级）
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

        // 2) ass-media AssSubtitleView (OVERLAY_CANVAS)：专责复杂 ASS/SSA 特效字幕（内置熔断）
        val controller = SubtitleAssController(memoryTier = memoryTier)
        assController = controller
        val assView = controller.createSubtitleView(this)
        aspectLayout.addView(
            assView,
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

        osdController?.attachViews(root)
        setContentView(root)
    }

    private fun resolveTargetBufferBytes(tier: String): Int =
        Companion.resolveTargetBufferBytes(tier)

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

    private fun initPlayer() {
        val targetBufferBytes = resolveTargetBufferBytes(memoryTier)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 30_000, 1_500, 3_000)
            .setTargetBufferBytes(targetBufferBytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val hdr10Only = hdrMode == "hdr10_only"
        val controller = assController ?: SubtitleAssController(memoryTier = memoryTier).also {
            assController = it
        }
        val renderersFactory = controller.createRenderersFactory(this, hdr10Only = hdr10Only)
        val mediaSourceFactory = controller.createMediaSourceFactory(this)

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .build()

        controller.attachPlayer(player)
        controller.loadFallbackFontsAsync(this)
        if (controller.isDegraded) {
            val reason = controller.lastDegradeReason.orEmpty()
            osdController?.setEventHint("ASS字幕已安全降级为标准模式")
            PlayerBridge.emitWarning(mediaPath, "ASS 字幕已降级为标准 SubtitleView: $reason")
        }

        osdController?.bindPlayer(player)
        afrController?.attachAudioRouteMonitor(player) { hint ->
            osdController?.setEventHint(hint)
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
                updateAudioSummary(player)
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
                    currentWidth = videoSize.width
                    currentHeight = videoSize.height
                    refreshFormatInfo(player)
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                refreshFormatInfo(player)
                updateAudioSummary(player)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val stateName = when (playbackState) {
                    Player.STATE_IDLE -> "idle"
                    Player.STATE_BUFFERING -> {
                        osdController?.recordBufferingEvent()
                        "buffering"
                    }
                    Player.STATE_READY -> "ready"
                    Player.STATE_ENDED -> "ended"
                    else -> "unknown"
                }
                val pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                PlayerBridge.emitState(mediaPath, stateName, player.isPlaying, pos, dur)
                osdController?.onProgressTick()
                if (playbackState == Player.STATE_READY) {
                    refreshFormatInfo(player)
                    updateAudioSummary(player)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                val stateName = if (isPlaying) "playing" else "paused"
                val pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                PlayerBridge.emitState(mediaPath, stateName, isPlaying, pos, dur)
                osdController?.onProgressTick()
            }

            override fun onPlayerError(error: PlaybackException) {
                val msg = error.message ?: error.errorCodeName
                PlayerBridge.emitError(mediaPath, error.errorCodeName, msg)
                osdController?.showError("播放失败: ${error.errorCodeName} ($msg)")
            }
        })

        val itemBuilder = MediaItem.Builder().setUri(mediaUrl)
        val extSubs = parseExternalSubtitles()
        if (extSubs.isNotEmpty()) {
            itemBuilder.setSubtitleConfigurations(extSubs)
        }
        val item = itemBuilder.build()

        // 严格先 stop() 再 prepare()，规避 Media3 #2941 帧时间基残留
        afrController?.resetTimebaseBeforePrepare(player)
        if (startPositionMs > 0L) {
            player.setMediaItem(item, startPositionMs)
        } else {
            player.setMediaItem(item)
        }
        player.prepare()
        player.playWhenReady = true
        exoPlayer = player

        mainHandler.postDelayed(progressTickRunnable, PROGRESS_INTERVAL_MS)
    }

    private fun refreshFormatInfo(player: ExoPlayer) {
        val vf: Format? = player.videoFormat
        if (vf != null) {
            currentCodec = vf.sampleMimeType ?: vf.codecs ?: currentCodec
            if (vf.width > 0) currentWidth = vf.width
            if (vf.height > 0) currentHeight = vf.height
            if (vf.frameRate > 0f) {
                currentFrameRate = vf.frameRate.toDouble()
                afrController?.applyForFrameRate(vf.frameRate)
            }
            val colorInfo = vf.colorInfo
            currentColorSpace = if (colorInfo != null) {
                val transfer = when (colorInfo.colorTransfer) {
                    C.COLOR_TRANSFER_ST2084 -> "PQ/HDR10"
                    C.COLOR_TRANSFER_HLG -> "HLG"
                    C.COLOR_TRANSFER_SDR -> "SDR"
                    C.COLOR_TRANSFER_LINEAR -> "Linear"
                    else -> "T=${colorInfo.colorTransfer}"
                }
                val space = when (colorInfo.colorSpace) {
                    C.COLOR_SPACE_BT2020 -> "BT.2020"
                    C.COLOR_SPACE_BT709 -> "BT.709"
                    C.COLOR_SPACE_BT601 -> "BT.601"
                    else -> "CS=${colorInfo.colorSpace}"
                }
                "$transfer/$space"
            } else {
                "未知色彩"
            }

            // 杜比视界 Profile 5 不支持告警（防绿紫屏误导）
            val codecsLower = vf.codecs?.lowercase().orEmpty()
            val isDvP5 = codecsLower.contains("dvhe.05") || codecsLower.contains("dvh1.05")
            if (isDvP5 && !dvP5Supported) {
                osdController?.showWarningBanner(
                    "⚠ 检测到 Dolby Vision P5 片源，当前设备/面板不支持 DV P5，画面可能偏绿偏紫；建议返回改用外部播放器兜底。",
                )
            } else {
                osdController?.hideWarningBanner()
            }
        }

        osdController?.updateVideoInfo(
            codec = currentCodec,
            width = currentWidth,
            height = currentHeight,
            frameRate = currentFrameRate,
            colorSpace = currentColorSpace,
        )
        PlayerBridge.emitVideoFormat(
            mediaPath = mediaPath,
            codec = currentCodec,
            width = currentWidth,
            height = currentHeight,
            frameRate = currentFrameRate,
            colorSpace = currentColorSpace,
        )
    }

    private fun updateAudioSummary(player: ExoPlayer) {
        val af = player.audioFormat
        val mime = af?.sampleMimeType?.substringAfter('/') ?: "—"
        val ch = if ((af?.channelCount ?: 0) > 0) "${af!!.channelCount}ch" else ""
        val decLower = currentAudioDecoderName.lowercase()
        val modeTag = when {
            decLower.contains("ffmpeg") -> "FFmpeg软解PCM"
            decLower.isEmpty() -> "直通/系统"
            decLower.contains("c2.android") || decLower.contains("omx.google") -> "软解PCM"
            else -> "硬解/直通"
        }
        osdController?.updateAudioInfo("$mime $ch ($modeTag)".trim())
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val osd = osdController
        if (osd != null && osd.handleKeyEvent(event) { closeAndFinish("back") }) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun closeAndFinish(reason: String) {
        releasePlayer(reason)
        if (!isFinishing) {
            finish()
        }
    }

    private fun releasePlayer(reason: String) {
        if (hasClosed) return
        hasClosed = true

        mainHandler.removeCallbacksAndMessages(null)
        PlayerBridge.unregisterActivePlayer(closeAction)
        runCatching { osdController?.release() }
        osdController = null

        val player = exoPlayer
        exoPlayer = null
        val pos = runCatching { player?.currentPosition?.coerceAtLeast(0L) ?: 0L }.getOrDefault(0L)
        val dur = runCatching { player?.duration?.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L }.getOrDefault(0L)

        if (player != null) {
            runCatching { player.stop() }
            runCatching { player.release() }
        }

        val controller = assController
        assController = null
        runCatching { controller?.release() }

        val afr = afrController
        afrController = null
        runCatching { afr?.restoreOriginalModeAndRelease() }

        PlayerBridge.emitClosed(mediaPath, pos, dur, reason)
    }

    override fun onDestroy() {
        releasePlayer("destroy")
        super.onDestroy()
    }
}
