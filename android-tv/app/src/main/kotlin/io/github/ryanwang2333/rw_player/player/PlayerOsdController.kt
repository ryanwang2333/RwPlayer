package io.github.ryanwang2333.rw_player.player

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import java.util.Locale

/**
 * 原生播放器 OSD、两段式 Scrubbing 进度条、遥控器音轨/字幕浮层与诊断条控制器。
 */
@OptIn(UnstableApi::class)
class PlayerOsdController(
    private val context: Context,
    private val title: String,
    private val memoryTier: String,
    private val cacheMb: Int,
    private val hdrMode: String,
    private val afrMode: String,
) {
    companion object {
        private const val SEEK_STEP_SHORT_MS = 10_000L
        private const val SEEK_STEP_MID_MS = 30_000L
        private const val SEEK_STEP_FAST_MS = 60_000L
        private const val HOLD_MID_THRESHOLD_MS = 1_500L
        private const val HOLD_FAST_THRESHOLD_MS = 3_500L
        private const val SEEK_DEBOUNCE_MS = 250L
        private const val OSD_AUTO_HIDE_MS = 4_000L
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var warningBanner: TextView
    private lateinit var osdContainer: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var timeStatusView: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var diagView: TextView
    private lateinit var trackPanelOverlay: LinearLayout
    private lateinit var trackPanelList: LinearLayout

    private var player: ExoPlayer? = null
    private var showDiagnostics: Boolean = true
    private var bufferingCount: Int = 0
    private var lastEventHint: String = ""

    private var videoCodec: String = "—"
    private var videoWidth: Int = 0
    private var videoHeight: Int = 0
    private var videoFrameRate: Double = 0.0
    private var videoColorSpace: String = "—"
    private var audioCodecSummary: String = "—"

    private var pendingSeekTargetMs: Long? = null
    private var pendingSeekDeltaMs: Long = 0L
    private var seekHoldStartMs: Long = 0L
    private var isScrubbingActive: Boolean = false

    private val hideOsdRunnable = Runnable {
        if (pendingSeekTargetMs == null && !isTrackPanelVisible) {
            osdContainer.visibility = View.GONE
        }
    }

    private val seekCommitRunnable = Runnable {
        commitPendingSeek()
    }

    val isTrackPanelVisible: Boolean
        get() = ::trackPanelOverlay.isInitialized && trackPanelOverlay.visibility == View.VISIBLE

    fun attachViews(root: FrameLayout) {
        warningBanner = TextView(context).apply {
            setBackgroundColor(Color.parseColor("#D9B45309"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(20), dp(10), dp(20), dp(10))
            visibility = View.GONE
        }
        root.addView(
            warningBanner,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP,
            ),
        )

        osdContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#CC0E1117"))
            setPadding(dp(28), dp(14), dp(28), dp(16))
            visibility = View.GONE
        }

        titleView = TextView(context).apply {
            text = if (title.isNotEmpty()) title else "RwPlayer"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
        }
        osdContainer.addView(titleView)

        timeStatusView = TextView(context).apply {
            text = "00:00 / 00:00"
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(6), 0, dp(6))
        }
        osdContainer.addView(timeStatusView)

        progressBar = runCatching {
            ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000
                progress = 0
            }
        }.getOrElse {
            ProgressBar(context).apply {
                max = 1000
                progress = 0
            }
        }
        osdContainer.addView(
            progressBar,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)),
        )

        diagView = TextView(context).apply {
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(8), 0, 0)
        }
        osdContainer.addView(diagView)

        root.addView(
            osdContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )

        // 右侧轻量原生音轨/字幕选择浮层
        trackPanelOverlay = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#E6161B26"))
            setPadding(dp(20), dp(18), dp(20), dp(18))
            visibility = View.GONE
        }
        val panelTitle = TextView(context).apply {
            text = "音轨与字幕（返回键关闭）"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(10))
        }
        trackPanelOverlay.addView(panelTitle)

        val scroll = ScrollView(context).apply {
            isFocusable = false
        }
        trackPanelList = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(
            trackPanelList,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        trackPanelOverlay.addView(
            scroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        root.addView(
            trackPanelOverlay,
            FrameLayout.LayoutParams(
                dp(360),
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.END,
            ),
        )
    }

    fun bindPlayer(exoPlayer: ExoPlayer) {
        player = exoPlayer
    }

    fun updateVideoInfo(
        codec: String,
        width: Int,
        height: Int,
        frameRate: Double,
        colorSpace: String,
    ) {
        videoCodec = codec
        videoWidth = width
        videoHeight = height
        videoFrameRate = frameRate
        videoColorSpace = colorSpace
        if (::osdContainer.isInitialized && osdContainer.visibility == View.VISIBLE) {
            updateOsdContent()
        }
    }

    fun updateAudioInfo(summary: String) {
        audioCodecSummary = summary
        if (::osdContainer.isInitialized && osdContainer.visibility == View.VISIBLE) {
            updateOsdContent()
        }
    }

    fun recordBufferingEvent() {
        bufferingCount++
        if (::osdContainer.isInitialized && osdContainer.visibility == View.VISIBLE) {
            updateOsdContent()
        }
    }

    fun setEventHint(hint: String) {
        lastEventHint = hint
        if (::osdContainer.isInitialized && osdContainer.visibility == View.VISIBLE) {
            updateOsdContent()
        }
    }

    fun showWarningBanner(message: String) {
        if (!::warningBanner.isInitialized) return
        warningBanner.text = message
        warningBanner.visibility = View.VISIBLE
    }

    fun hideWarningBanner() {
        if (!::warningBanner.isInitialized) return
        warningBanner.visibility = View.GONE
    }

    fun showError(message: String) {
        mainHandler.removeCallbacks(hideOsdRunnable)
        if (!::osdContainer.isInitialized || !::timeStatusView.isInitialized) return
        timeStatusView.text = message
        osdContainer.visibility = View.VISIBLE
    }

    fun showTemporarily() {
        if (!::osdContainer.isInitialized) return
        updateOsdContent()
        osdContainer.visibility = View.VISIBLE
        mainHandler.removeCallbacks(hideOsdRunnable)
        if (!isTrackPanelVisible) {
            mainHandler.postDelayed(hideOsdRunnable, OSD_AUTO_HIDE_MS)
        }
    }

    fun toggleDiagnostics() {
        showDiagnostics = !showDiagnostics
        diagView.visibility = if (showDiagnostics) View.VISIBLE else View.GONE
        showTemporarily()
    }

    fun openTrackPanel() {
        val exo = player ?: return
        rebuildTrackPanel(exo)
        mainHandler.removeCallbacks(hideOsdRunnable)
        trackPanelOverlay.visibility = View.VISIBLE
        trackPanelList.getChildAt(0)?.requestFocus()
    }

    fun closeTrackPanel() {
        if (!isTrackPanelVisible) return
        trackPanelOverlay.visibility = View.GONE
        showTemporarily()
    }

    fun onProgressTick() {
        if (::osdContainer.isInitialized && osdContainer.visibility == View.VISIBLE && pendingSeekTargetMs == null) {
            updateOsdContent()
        }
    }

    fun handleKeyEvent(event: KeyEvent, onExit: () -> Unit): Boolean {
        val keyCode = event.keyCode
        // 浮层打开时，方向键交由 Android 焦点系统在选项间移动，返回键仅关闭浮层
        if (isTrackPanelVisible) {
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.repeatCount == 0) {
                    closeTrackPanel()
                }
                return true
            }
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_MENU) {
                if (event.repeatCount == 0) {
                    closeTrackPanel()
                }
                return true
            }
            return false
        }

        when (event.action) {
            KeyEvent.ACTION_DOWN -> when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    if (event.repeatCount == 0) {
                        val exo = player ?: return true
                        if (exo.isPlaying) exo.pause() else exo.play()
                        showTemporarily()
                    }
                    return true
                }

                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    onSeekKeyDown(-1, event.repeatCount)
                    return true
                }

                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    onSeekKeyDown(1, event.repeatCount)
                    return true
                }

                KeyEvent.KEYCODE_MENU,
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (event.repeatCount == 0) {
                        openTrackPanel()
                    }
                    return true
                }

                KeyEvent.KEYCODE_INFO -> {
                    if (event.repeatCount == 0) {
                        toggleDiagnostics()
                    }
                    return true
                }

                KeyEvent.KEYCODE_BACK -> {
                    if (event.repeatCount == 0) {
                        onExit()
                    }
                    return true
                }
            }

            KeyEvent.ACTION_UP -> when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (pendingSeekTargetMs != null) {
                        mainHandler.removeCallbacks(seekCommitRunnable)
                        commitPendingSeek()
                    }
                    seekHoldStartMs = 0L
                    return true
                }
            }
        }
        return false
    }

    private fun onSeekKeyDown(direction: Int, repeatCount: Int) {
        val exo = player ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        if (repeatCount == 0) {
            seekHoldStartMs = now
        } else if (!isScrubbingActive) {
            isScrubbingActive = true
            try {
                exo.setScrubbingModeEnabled(true)
            } catch (_: Exception) {
            }
        }

        val heldMs = if (seekHoldStartMs > 0L) now - seekHoldStartMs else 0L
        val stepMs = when {
            heldMs >= HOLD_FAST_THRESHOLD_MS -> SEEK_STEP_FAST_MS
            heldMs >= HOLD_MID_THRESHOLD_MS -> SEEK_STEP_MID_MS
            else -> SEEK_STEP_SHORT_MS
        } * direction

        val dur = exo.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: Long.MAX_VALUE
        val base = pendingSeekTargetMs ?: exo.currentPosition.coerceAtLeast(0L)
        val target = (base + stepMs).coerceIn(0L, dur)
        pendingSeekTargetMs = target
        pendingSeekDeltaMs += stepMs

        mainHandler.removeCallbacks(hideOsdRunnable)
        osdContainer.visibility = View.VISIBLE
        updateOsdContent()

        mainHandler.removeCallbacks(seekCommitRunnable)
        mainHandler.postDelayed(seekCommitRunnable, SEEK_DEBOUNCE_MS)
    }

    private fun commitPendingSeek() {
        val target = pendingSeekTargetMs ?: return
        pendingSeekTargetMs = null
        pendingSeekDeltaMs = 0L
        seekHoldStartMs = 0L

        val exo = player
        if (exo != null) {
            exo.seekTo(target)
            if (isScrubbingActive) {
                isScrubbingActive = false
                try {
                    exo.setScrubbingModeEnabled(false)
                } catch (_: Exception) {
                }
            }
        }
        showTemporarily()
    }

    private fun rebuildTrackPanel(exo: ExoPlayer) {
        trackPanelList.removeAllViews()
        val tracks = exo.currentTracks

        addSectionHeader("音轨")
        val audioItems = mutableListOf<Pair<String, () -> Unit>>()
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until group.length) {
                val fmt = group.getTrackFormat(i)
                val selected = group.isTrackSelected(i)
                val label = buildTrackLabel(fmt, i + 1, selected)
                audioItems.add(
                    label to {
                        val params = exo.trackSelectionParameters
                            .buildUpon()
                            .setOverrideForType(
                                TrackSelectionOverride(group.mediaTrackGroup, i),
                            )
                            .build()
                        exo.trackSelectionParameters = params
                        closeTrackPanel()
                    },
                )
            }
        }
        if (audioItems.isEmpty()) {
            addMutedRow("无可选音轨")
        } else {
            audioItems.forEach { (label, action) -> addOptionRow(label, action) }
        }

        addSectionHeader("字幕")
        val textDisabled = exo.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        addOptionRow(if (textDisabled) "✓ 关闭字幕" else "   关闭字幕") {
            val params = exo.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            exo.trackSelectionParameters = params
            closeTrackPanel()
        }

        var subCount = 0
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until group.length) {
                subCount++
                val fmt = group.getTrackFormat(i)
                val selected = !textDisabled && group.isTrackSelected(i)
                val label = buildTrackLabel(fmt, subCount, selected)
                addOptionRow(label) {
                    val params = exo.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .setOverrideForType(
                            TrackSelectionOverride(group.mediaTrackGroup, i),
                        )
                        .build()
                    exo.trackSelectionParameters = params
                    closeTrackPanel()
                }
            }
        }
    }

    private fun buildTrackLabel(fmt: Format, index: Int, selected: Boolean): String {
        val mark = if (selected) "✓ " else "   "
        val name = fmt.label?.takeIf { it.isNotBlank() } ?: "轨道 $index"
        val lang = fmt.language?.takeIf { it.isNotBlank() } ?: "und"
        val codec = fmt.sampleMimeType?.substringAfter('/') ?: "unknown"
        val ch = if (fmt.channelCount > 0) " · ${fmt.channelCount}ch" else ""
        return "$mark$name [$lang] · $codec$ch"
    }

    private fun addSectionHeader(text: String) {
        val tv = TextView(context).apply {
            this.text = text
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), dp(12), dp(4), dp(6))
        }
        trackPanelList.addView(tv)
    }

    private fun addMutedRow(text: String) {
        val tv = TextView(context).apply {
            this.text = text
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        trackPanelList.addView(tv)
    }

    private fun addOptionRow(label: String, onClick: () -> Unit) {
        val tv = TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isFocusable = true
            isClickable = true
            setBackgroundColor(Color.parseColor("#FF1E293B"))
            setOnFocusChangeListener { v, hasFocus ->
                v.setBackgroundColor(
                    if (hasFocus) Color.parseColor("#FF0284C7")
                    else Color.parseColor("#FF1E293B"),
                )
            }
            setOnClickListener { onClick() }
        }
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            bottomMargin = dp(6)
        }
        trackPanelList.addView(tv, lp)
    }

    private fun isEthernetConnected(): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } catch (_: Exception) {
            false
        }
    }

    private fun updateOsdContent() {
        if (!::timeStatusView.isInitialized || !::progressBar.isInitialized || !::diagView.isInitialized) return
        val exo = player
        val pos = pendingSeekTargetMs ?: (exo?.currentPosition?.coerceAtLeast(0L) ?: 0L)
        val dur = exo?.duration?.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L

        val statusTag = when {
            pendingSeekTargetMs != null -> {
                val sign = if (pendingSeekDeltaMs >= 0) "+" else ""
                val scrub = if (isScrubbingActive) " Scrubbing" else ""
                "  [${sign}${pendingSeekDeltaMs / 1000}s 预览$scrub]"
            }
            exo == null -> "  [未初始化]"
            exo.playbackState == Player.STATE_BUFFERING -> "  [缓冲中]"
            exo.playbackState == Player.STATE_ENDED -> "  [已播完]"
            exo.isPlaying -> "  [播放中]"
            else -> "  [已暂停]"
        }

        timeStatusView.text = "${formatTime(pos)} / ${formatTime(dur)}$statusTag"
        progressBar.progress =
            if (dur > 0L) ((pos * 1000L) / dur).toInt().coerceIn(0, 1000) else 0

        if (showDiagnostics) {
            val res = if (videoWidth > 0 && videoHeight > 0) "${videoWidth}x${videoHeight}" else "—"
            val fps = if (videoFrameRate > 0.0) String.format(Locale.US, "%.3f fps", videoFrameRate) else "—"
            val ethHint = if (bufferingCount >= 3 && isEthernetConnected()) {
                " · ⚠ 有线网频繁缓冲，留意百兆网口带宽"
            } else {
                ""
            }
            val eventPart = if (lastEventHint.isNotEmpty()) " · $lastEventHint" else ""
            diagView.text =
                "$videoCodec · $res · $fps · $videoColorSpace | 音频: $audioCodecSummary | " +
                "档位 $memoryTier (${cacheMb}MB) · HDR:$hdrMode · AFR:$afrMode$eventPart$ethHint"
            diagView.visibility = View.VISIBLE
        }
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L)) / 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics,
        ).toInt()
    }

    fun release() {
        mainHandler.removeCallbacksAndMessages(null)
        if (isScrubbingActive) {
            isScrubbingActive = false
            try {
                player?.setScrubbingModeEnabled(false)
            } catch (_: Exception) {
            }
        }
        player = null
    }
}
