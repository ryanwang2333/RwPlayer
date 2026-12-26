package io.github.ryanwang2333.rw_player.audio

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import io.flutter.plugin.common.EventChannel

/**
 * 同进程音频桥接单例：
 * - 通过 Media3 `MediaController` 安全绑定并操控 `RwAudioService`；
 * - 汇总播放状态、进度心跳、音频编码/采样率/位深与错误事件推送至 `EventChannel("rwplayer/audio_events")`。
 */
@OptIn(UnstableApi::class)
object AudioBridge {
    private const val PROGRESS_INTERVAL_MS = 250L

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var eventSink: EventChannel.EventSink? = null

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val pendingActions = mutableListOf<(MediaController) -> Unit>()

    @Volatile
    private var lastCodec: String = ""

    @Volatile
    private var lastSampleRate: Int = 0

    @Volatile
    private var lastBitrate: Int = 0

    @Volatile
    private var lastChannelCount: Int = 0

    @Volatile
    private var lastPcmEncoding: Int = FormatBitDepth.UNKNOWN

    @Volatile
    private var lastIsPlaying: Boolean = false

    private object FormatBitDepth {
        const val UNKNOWN = 0

        fun fromPcmEncoding(pcmEncoding: Int): Int = when (pcmEncoding) {
            C.ENCODING_PCM_8BIT -> 8
            C.ENCODING_PCM_16BIT -> 16
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32
            else -> 0
        }
    }

    private val progressRunnable = object : Runnable {
        override fun run() {
            val ctrl = controller
            if (ctrl != null && eventSink != null) {
                if (ctrl.isPlaying) {
                    emitProgress(ctrl)
                    mainHandler.postDelayed(this, PROGRESS_INTERVAL_MS)
                    return
                }
            }
            mainHandler.removeCallbacks(this)
        }
    }

    fun attachContext(context: Context) {
        appContext = context.applicationContext
    }

    fun attachEventSink(sink: EventChannel.EventSink?) {
        eventSink = sink
        mainHandler.post {
            if (sink != null) {
                controller?.let {
                    emitStateFromController(it)
                    if (lastCodec.isNotEmpty() || lastSampleRate > 0 || lastBitrate > 0) {
                        emitAudioFormatEvent()
                    }
                    if (it.isPlaying) {
                        startProgressTicker()
                    }
                }
            } else {
                stopProgressTicker()
            }
        }
    }

    private fun withController(action: (MediaController) -> Unit) {
        mainHandler.post {
            val existing = controller
            if (existing != null && existing.isConnected) {
                action(existing)
                return@post
            }
            pendingActions.add(action)
            ensureConnecting()
        }
    }

    private fun ensureConnecting() {
        if (controllerFuture != null) return
        val ctx = appContext ?: return
        val token = SessionToken(ctx, ComponentName(ctx, RwAudioService::class.java))
        val future = MediaController.Builder(ctx, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                try {
                    val built = future.get()
                    controller = built
                    val queued = ArrayList(pendingActions)
                    pendingActions.clear()
                    queued.forEach { it.invoke(built) }
                } catch (e: Exception) {
                    pendingActions.clear()
                    controllerFuture = null
                    emitError(
                        code = "CONNECT_FAILED",
                        message = e.message ?: "无法连接到后台音乐服务",
                    )
                }
            },
            ContextCompat.getMainExecutor(ctx),
        )
    }

    fun setQueue(
        rawItems: List<*>,
        startIndex: Int,
        startPositionMs: Long,
        autoPlay: Boolean,
    ) {
        val items = ArrayList<MediaItem>(rawItems.size)
        for (entry in rawItems) {
            val map = entry as? Map<*, *> ?: continue
            val url = (map["url"] as? String)?.trim().orEmpty()
            if (url.isEmpty()) continue
            val title = (map["title"] as? String)?.trim().orEmpty()
            val artist = (map["artist"] as? String)?.trim().orEmpty()
            val album = (map["album"] as? String)?.trim().orEmpty()
            val artworkUrl = (map["artworkUrl"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val clipStartMs = (map["clipStartMs"] as? Number)?.toLong() ?: 0L
            val clipEndMs = (map["clipEndMs"] as? Number)?.toLong()
            val durationMs = (map["durationMs"] as? Number)?.toLong()
            items.add(
                RwAudioService.buildMediaItem(
                    url = url,
                    title = title,
                    artist = artist,
                    album = album,
                    artworkUrl = artworkUrl,
                    clipStartMs = clipStartMs,
                    clipEndMs = clipEndMs,
                    durationMs = durationMs,
                ),
            )
        }
        if (items.isEmpty()) return

        val safeStartIndex = startIndex.coerceIn(0, items.lastIndex)
        val safeStartPos = startPositionMs.coerceAtLeast(0L)
        onAudioFormatReset()

        withController { ctrl ->
            ctrl.setMediaItems(items, safeStartIndex, safeStartPos)
            ctrl.prepare()
            if (autoPlay) {
                ctrl.play()
                startProgressTicker()
            } else {
                ctrl.pause()
            }
            emitStateFromController(ctrl)
        }
    }

    fun play() {
        withController { ctrl ->
            ctrl.play()
            startProgressTicker()
        }
    }

    fun pause() {
        withController { ctrl ->
            ctrl.pause()
            stopProgressTicker()
        }
    }

    fun seek(positionMs: Long) {
        val target = positionMs.coerceAtLeast(0L)
        withController { ctrl ->
            ctrl.seekTo(target)
            emitProgress(ctrl)
        }
    }

    fun skipToNext() {
        withController { ctrl ->
            if (ctrl.hasNextMediaItem()) {
                ctrl.seekToNextMediaItem()
            } else if (ctrl.mediaItemCount > 0) {
                ctrl.seekToDefaultPosition(0)
            }
            emitStateFromController(ctrl)
        }
    }

    fun skipToPrevious() {
        withController { ctrl ->
            if (ctrl.currentPosition > 3_000L) {
                ctrl.seekTo(0L)
            } else if (ctrl.hasPreviousMediaItem()) {
                ctrl.seekToPreviousMediaItem()
            } else if (ctrl.mediaItemCount > 0) {
                ctrl.seekToDefaultPosition(ctrl.mediaItemCount - 1)
            }
            emitStateFromController(ctrl)
        }
    }

    fun skipToIndex(index: Int, positionMs: Long = 0L) {
        withController { ctrl ->
            if (ctrl.mediaItemCount <= 0) return@withController
            val safeIdx = index.coerceIn(0, ctrl.mediaItemCount - 1)
            ctrl.seekTo(safeIdx, positionMs.coerceAtLeast(0L))
            emitStateFromController(ctrl)
        }
    }

    fun setRepeatMode(mode: String) {
        val exoMode = when (mode.lowercase()) {
            "one" -> Player.REPEAT_MODE_ONE
            "all" -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }
        withController { ctrl ->
            ctrl.repeatMode = exoMode
            emitStateFromController(ctrl)
        }
    }

    fun setShuffleMode(enabled: Boolean) {
        withController { ctrl ->
            ctrl.shuffleModeEnabled = enabled
            emitStateFromController(ctrl)
        }
    }

    fun setVolume(volume: Double) {
        val clamped = volume.coerceIn(0.0, 1.0).toFloat()
        withController { ctrl ->
            ctrl.volume = clamped
            emitStateFromController(ctrl)
        }
    }

    fun stop() {
        withController { ctrl ->
            stopProgressTicker()
            ctrl.stop()
            emitStateFromController(ctrl)
        }
    }

    fun getStateSnapshot(): Map<String, Any?> {
        val ctrl = controller
        if (ctrl == null || !ctrl.isConnected) {
            return mapOf(
                "state" to "idle",
                "isPlaying" to false,
                "isBuffering" to false,
                "currentIndex" to -1,
                "positionMs" to 0L,
                "durationMs" to 0L,
                "bufferedPositionMs" to 0L,
                "repeatMode" to "off",
                "shuffleMode" to false,
                "volume" to 1.0,
                "codec" to lastCodec,
                "sampleRate" to lastSampleRate,
                "bitrate" to lastBitrate,
                "channelCount" to lastChannelCount,
                "bitDepth" to FormatBitDepth.fromPcmEncoding(lastPcmEncoding),
            )
        }
        return buildStateMap(
            playbackState = ctrl.playbackState,
            isPlaying = ctrl.isPlaying,
            currentIndex = ctrl.currentMediaItemIndex,
            positionMs = ctrl.currentPosition,
            durationMs = ctrl.duration,
            bufferedPositionMs = ctrl.bufferedPosition,
            repeatMode = ctrl.repeatMode,
            shuffleMode = ctrl.shuffleModeEnabled,
            volume = ctrl.volume.toDouble(),
        )
    }

    fun release() {
        mainHandler.post {
            stopProgressTicker()
            pendingActions.clear()
            controllerFuture?.let { MediaController.releaseFuture(it) }
            controllerFuture = null
            controller = null
            eventSink = null
            appContext = null
        }
    }

    internal fun onAudioFormatReset() {
        lastCodec = ""
        lastSampleRate = 0
        lastBitrate = 0
        lastChannelCount = 0
        lastPcmEncoding = FormatBitDepth.UNKNOWN
    }

    internal fun onAudioFormatChanged(
        codec: String,
        sampleRate: Int,
        bitrate: Int,
        channelCount: Int,
        pcmEncoding: Int,
    ) {
        lastCodec = codec
        lastSampleRate = sampleRate
        lastBitrate = bitrate
        lastChannelCount = channelCount
        lastPcmEncoding = pcmEncoding
        emitAudioFormatEvent()
    }

    internal fun onServiceStateSnapshot(
        playbackState: Int,
        isPlaying: Boolean,
        currentIndex: Int,
        positionMs: Long,
        durationMs: Long,
        bufferedPositionMs: Long,
        repeatMode: Int,
        shuffleMode: Boolean,
        volume: Double,
    ) {
        lastIsPlaying = isPlaying
        val map = buildStateMap(
            playbackState = playbackState,
            isPlaying = isPlaying,
            currentIndex = currentIndex,
            positionMs = positionMs,
            durationMs = durationMs,
            bufferedPositionMs = bufferedPositionMs,
            repeatMode = repeatMode,
            shuffleMode = shuffleMode,
            volume = volume,
        )
        mainHandler.post {
            eventSink?.success(map)
            if (isPlaying) {
                startProgressTicker()
            } else {
                stopProgressTicker()
            }
        }
    }

    internal fun onServiceError(code: String, message: String) {
        emitError(code = code, message = message)
    }

    private fun startProgressTicker() {
        mainHandler.removeCallbacks(progressRunnable)
        if (eventSink != null) {
            mainHandler.postDelayed(progressRunnable, PROGRESS_INTERVAL_MS)
        }
    }

    private fun stopProgressTicker() {
        mainHandler.removeCallbacks(progressRunnable)
    }

    private fun emitStateFromController(ctrl: MediaController) {
        onServiceStateSnapshot(
            playbackState = ctrl.playbackState,
            isPlaying = ctrl.isPlaying,
            currentIndex = ctrl.currentMediaItemIndex,
            positionMs = ctrl.currentPosition,
            durationMs = ctrl.duration,
            bufferedPositionMs = ctrl.bufferedPosition,
            repeatMode = ctrl.repeatMode,
            shuffleMode = ctrl.shuffleModeEnabled,
            volume = ctrl.volume.toDouble(),
        )
    }

    private fun emitProgress(ctrl: MediaController) {
        val duration = if (ctrl.duration == C.TIME_UNSET) 0L else ctrl.duration.coerceAtLeast(0L)
        val payload = mapOf(
            "type" to "progress",
            "isPlaying" to ctrl.isPlaying,
            "currentIndex" to ctrl.currentMediaItemIndex,
            "positionMs" to ctrl.currentPosition.coerceAtLeast(0L),
            "durationMs" to duration,
            "bufferedPositionMs" to ctrl.bufferedPosition.coerceAtLeast(0L),
        )
        eventSink?.success(payload)
    }

    private fun emitAudioFormatEvent() {
        val payload = mapOf(
            "type" to "audio_format",
            "codec" to lastCodec,
            "sampleRate" to lastSampleRate,
            "bitrate" to lastBitrate,
            "channelCount" to lastChannelCount,
            "bitDepth" to FormatBitDepth.fromPcmEncoding(lastPcmEncoding),
        )
        mainHandler.post {
            eventSink?.success(payload)
        }
    }

    private fun emitError(code: String, message: String) {
        val payload = mapOf(
            "type" to "error",
            "errorCode" to code,
            "errorMessage" to message,
        )
        mainHandler.post {
            eventSink?.success(payload)
        }
    }

    private fun buildStateMap(
        playbackState: Int,
        isPlaying: Boolean,
        currentIndex: Int,
        positionMs: Long,
        durationMs: Long,
        bufferedPositionMs: Long,
        repeatMode: Int,
        shuffleMode: Boolean,
        volume: Double,
    ): Map<String, Any?> {
        val stateName = when (playbackState) {
            Player.STATE_BUFFERING -> "buffering"
            Player.STATE_READY -> "ready"
            Player.STATE_ENDED -> "ended"
            else -> "idle"
        }
        val repeatName = when (repeatMode) {
            Player.REPEAT_MODE_ONE -> "one"
            Player.REPEAT_MODE_ALL -> "all"
            else -> "off"
        }
        val safeDuration = if (durationMs == C.TIME_UNSET) 0L else durationMs.coerceAtLeast(0L)
        return mapOf(
            "type" to "state",
            "state" to stateName,
            "isPlaying" to isPlaying,
            "isBuffering" to (playbackState == Player.STATE_BUFFERING),
            "currentIndex" to currentIndex,
            "positionMs" to positionMs.coerceAtLeast(0L),
            "durationMs" to safeDuration,
            "bufferedPositionMs" to bufferedPositionMs.coerceAtLeast(0L),
            "repeatMode" to repeatName,
            "shuffleMode" to shuffleMode,
            "volume" to volume,
            "codec" to lastCodec,
            "sampleRate" to lastSampleRate,
            "bitrate" to lastBitrate,
            "channelCount" to lastChannelCount,
            "bitDepth" to FormatBitDepth.fromPcmEncoding(lastPcmEncoding),
        )
    }
}
