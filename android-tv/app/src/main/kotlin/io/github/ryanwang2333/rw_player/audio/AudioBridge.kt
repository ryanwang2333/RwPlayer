package io.github.ryanwang2333.rw_player.audio

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 同进程纯 Kotlin 音频桥接单例（基于 `StateFlow` / `SharedFlow`）：
 * - 已完全解耦为纯原生 Kotlin 响应式流；
 * - 通过 Media3 `MediaController` 安全绑定并操控 `RwAudioService`；
 * - 实时暴露播放状态、进度心跳、编码/采样率/位深与错误事件。
 */
@OptIn(UnstableApi::class)
object AudioBridge {
    private const val TAG = "AudioBridge"
    private const val PROGRESS_INTERVAL_MS = 250L

    data class AudioTrackItem(
        val url: String,
        val title: String = "",
        val artist: String = "",
        val album: String = "",
        val artworkUrl: String? = null,
        val clipStartMs: Long = 0L,
        val clipEndMs: Long? = null,
        val durationMs: Long? = null,
    )

    data class AudioStateSnapshot(
        val state: String = "idle",
        val isPlaying: Boolean = false,
        val isBuffering: Boolean = false,
        val currentIndex: Int = -1,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val bufferedPositionMs: Long = 0L,
        val repeatMode: String = "off",
        val shuffleMode: Boolean = false,
        val volume: Double = 1.0,
        val codec: String = "",
        val sampleRate: Int = 0,
        val bitrate: Int = 0,
        val channelCount: Int = 0,
        val bitDepth: Int = 0,
        val lastErrorCode: String? = null,
        val lastErrorMessage: String? = null,
    )

    data class AudioEvent(
        val type: String,
        val snapshot: AudioStateSnapshot? = null,
        val errorCode: String? = null,
        val errorMessage: String? = null,
        val timestampMs: Long = System.currentTimeMillis(),
    )

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private val _state = MutableStateFlow(AudioStateSnapshot())
    val state: StateFlow<AudioStateSnapshot> = _state.asStateFlow()

    private val _events = MutableSharedFlow<AudioEvent>(
        replay = 1,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<AudioEvent> = _events.asSharedFlow()

    @Volatile
    private var appContext: Context? = null

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val pendingActions = mutableListOf<(MediaController) -> Unit>()

    private val controllerListener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            mainHandler.post {
                stopProgressTicker()
                this@AudioBridge.controller = null
                controllerFuture = null
                _state.update { it.copy(isPlaying = false, isBuffering = false, state = "idle") }
            }
        }
    }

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
            if (ctrl != null && ctrl.isConnected && ctrl.isPlaying) {
                emitProgress(ctrl)
                mainHandler.postDelayed(this, PROGRESS_INTERVAL_MS)
                return
            }
            mainHandler.removeCallbacks(this)
        }
    }

    fun attachContext(context: Context) {
        appContext = context.applicationContext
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
        val ctx = appContext ?: run {
            emitError("NO_CONTEXT", "AudioBridge 尚未绑定 Context")
            return
        }
        runCatching {
            val token = SessionToken(ctx, ComponentName(ctx, RwAudioService::class.java))
            val future = MediaController.Builder(ctx, token)
                .setListener(controllerListener)
                .buildAsync()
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
                        Log.e(TAG, "Failed to connect RwAudioService", e)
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
        }.onFailure { err ->
            Log.e(TAG, "ensureConnecting error", err)
            pendingActions.clear()
            controllerFuture = null
            emitError("CONNECT_FAILED", err.message ?: "无法创建 MediaController")
        }
    }

    fun setQueue(
        rawItems: List<AudioTrackItem>,
        startIndex: Int = 0,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true,
    ) {
        val items = ArrayList<MediaItem>(rawItems.size)
        for (entry in rawItems) {
            val url = entry.url.trim()
            if (url.isEmpty()) continue
            items.add(
                RwAudioService.buildMediaItem(
                    url = url,
                    title = entry.title.trim(),
                    artist = entry.artist.trim(),
                    album = entry.album.trim(),
                    artworkUrl = entry.artworkUrl?.trim()?.takeIf { it.isNotEmpty() },
                    clipStartMs = entry.clipStartMs,
                    clipEndMs = entry.clipEndMs,
                    durationMs = entry.durationMs,
                ),
            )
        }
        if (items.isEmpty()) {
            emitError("EMPTY_QUEUE", "音频地址为空")
            return
        }

        val safeStartIndex = startIndex.coerceIn(0, items.lastIndex)
        val safeStartPos = startPositionMs.coerceAtLeast(0L)
        onAudioFormatReset()
        _state.update { it.copy(lastErrorCode = null, lastErrorMessage = null) }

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

    fun playSingle(url: String, title: String = "RwPlayer 音频验证") {
        setQueue(
            rawItems = listOf(AudioTrackItem(url = url, title = title)),
            startIndex = 0,
            startPositionMs = 0L,
            autoPlay = true,
        )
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

    fun togglePlayPause() {
        withController { ctrl ->
            if (ctrl.isPlaying) {
                ctrl.pause()
                stopProgressTicker()
            } else {
                ctrl.play()
                startProgressTicker()
            }
            emitStateFromController(ctrl)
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

    fun getStateSnapshot(): AudioStateSnapshot {
        val ctrl = controller
        if (ctrl == null || !ctrl.isConnected) {
            return _state.value
        }
        return buildSnapshot(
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
            appContext = null
        }
    }

    internal fun onAudioFormatReset() {
        lastCodec = ""
        lastSampleRate = 0
        lastBitrate = 0
        lastChannelCount = 0
        lastPcmEncoding = FormatBitDepth.UNKNOWN
        _state.update {
            it.copy(
                codec = "",
                sampleRate = 0,
                bitrate = 0,
                channelCount = 0,
                bitDepth = 0,
            )
        }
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
        val depth = FormatBitDepth.fromPcmEncoding(pcmEncoding)
        _state.update {
            it.copy(
                codec = codec,
                sampleRate = sampleRate,
                bitrate = bitrate,
                channelCount = channelCount,
                bitDepth = depth,
            )
        }
        _events.tryEmit(AudioEvent(type = "audio_format", snapshot = _state.value))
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
        val snap = buildSnapshot(
            playbackState = playbackState,
            isPlaying = isPlaying,
            currentIndex = currentIndex,
            positionMs = positionMs,
            durationMs = durationMs,
            bufferedPositionMs = bufferedPositionMs,
            repeatMode = repeatMode,
            shuffleMode = shuffleMode,
            volume = volume,
            clearError = (playbackState == Player.STATE_READY || isPlaying),
        )
        _state.value = snap
        _events.tryEmit(AudioEvent(type = "state", snapshot = snap))
        mainHandler.post {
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
        mainHandler.postDelayed(progressRunnable, PROGRESS_INTERVAL_MS)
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
        val pos = ctrl.currentPosition.coerceAtLeast(0L)
        val buf = ctrl.bufferedPosition.coerceAtLeast(0L)
        val pbState = ctrl.playbackState
        val stateName = when (pbState) {
            Player.STATE_BUFFERING -> "buffering"
            Player.STATE_READY -> "ready"
            Player.STATE_ENDED -> "ended"
            else -> "idle"
        }
        _state.update {
            it.copy(
                state = stateName,
                isPlaying = ctrl.isPlaying,
                isBuffering = pbState == Player.STATE_BUFFERING,
                currentIndex = ctrl.currentMediaItemIndex,
                positionMs = pos,
                durationMs = duration,
                bufferedPositionMs = buf,
            )
        }
        _events.tryEmit(AudioEvent(type = "progress", snapshot = _state.value))
    }

    private fun emitError(code: String, message: String) {
        _state.update {
            it.copy(
                state = "error",
                isPlaying = false,
                lastErrorCode = code,
                lastErrorMessage = message,
            )
        }
        _events.tryEmit(
            AudioEvent(
                type = "error",
                snapshot = _state.value,
                errorCode = code,
                errorMessage = message,
            ),
        )
    }

    internal fun buildSnapshot(
        playbackState: Int,
        isPlaying: Boolean,
        currentIndex: Int,
        positionMs: Long,
        durationMs: Long,
        bufferedPositionMs: Long,
        repeatMode: Int,
        shuffleMode: Boolean,
        volume: Double,
        clearError: Boolean = false,
    ): AudioStateSnapshot {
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
        return AudioStateSnapshot(
            state = stateName,
            isPlaying = isPlaying,
            isBuffering = playbackState == Player.STATE_BUFFERING,
            currentIndex = currentIndex,
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = safeDuration,
            bufferedPositionMs = bufferedPositionMs.coerceAtLeast(0L),
            repeatMode = repeatName,
            shuffleMode = shuffleMode,
            volume = volume,
            codec = lastCodec,
            sampleRate = lastSampleRate,
            bitrate = lastBitrate,
            channelCount = lastChannelCount,
            bitDepth = FormatBitDepth.fromPcmEncoding(lastPcmEncoding),
            lastErrorCode = if (clearError) null else _state.value.lastErrorCode,
            lastErrorMessage = if (clearError) null else _state.value.lastErrorMessage,
        )
    }
}
