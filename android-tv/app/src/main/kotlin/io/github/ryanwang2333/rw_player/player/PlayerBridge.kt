package io.github.ryanwang2333.rw_player.player

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.lang.ref.WeakReference

/**
 * 同进程纯 Kotlin 播放器状态桥接单例（基于 `StateFlow` / `SharedFlow`）。
 * 纯原生响应式桥接，支持 Compose for TV 页面无阻塞实时观测状态、进度、格式与诊断错误。
 */
object PlayerBridge {
    data class PlayerEvent(
        val type: String,
        val mediaPath: String = "",
        val state: String? = null,
        val isPlaying: Boolean? = null,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val codec: String? = null,
        val width: Int = 0,
        val height: Int = 0,
        val frameRate: Double = 0.0,
        val colorSpace: String? = null,
        val errorCode: String? = null,
        val errorMessage: String? = null,
        val reason: String? = null,
        val timestampMs: Long = System.currentTimeMillis(),
    ) {
        fun toDisplaySummary(): String = when (type) {
            "state" -> "状态: ${state ?: "unknown"} | playing=$isPlaying | ${positionMs}ms / ${durationMs}ms"
            "progress" -> "进度: ${positionMs}ms / ${durationMs}ms | playing=$isPlaying"
            "video_format" -> "视频格式: ${codec ?: "—"} ${width}x$height @ ${"%.2f".format(frameRate)}fps (${colorSpace ?: "—"})"
            "error" -> "错误 [${errorCode ?: "ERR"}]: ${errorMessage.orEmpty()}"
            "closed" -> "已退出: reason=${reason ?: "unknown"} | ${positionMs}ms / ${durationMs}ms"
            "warning" -> "告警: ${errorMessage.orEmpty()}"
            else -> "$type: ${errorMessage ?: state ?: reason.orEmpty()}"
        }
    }

    data class PlayerSnapshot(
        val mediaPath: String = "",
        val playbackState: String = "idle",
        val isPlaying: Boolean = false,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val codec: String = "—",
        val width: Int = 0,
        val height: Int = 0,
        val frameRate: Double = 0.0,
        val colorSpace: String = "—",
        val lastErrorCode: String? = null,
        val lastErrorMessage: String? = null,
        val lastCloseReason: String? = null,
        val lastEventSummary: String = "暂无播放器事件",
        val updatedAtMs: Long = 0L,
    )

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private val _state = MutableStateFlow(PlayerSnapshot())
    val state: StateFlow<PlayerSnapshot> = _state.asStateFlow()

    private val _events = MutableSharedFlow<PlayerEvent>(
        replay = 1,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<PlayerEvent> = _events.asSharedFlow()

    @Volatile
    private var activeCloseRef: WeakReference<() -> Unit>? = null

    fun registerActivePlayer(closeAction: () -> Unit) {
        activeCloseRef = WeakReference(closeAction)
    }

    fun unregisterActivePlayer(closeAction: () -> Unit) {
        val current = activeCloseRef?.get()
        if (current === closeAction) {
            activeCloseRef = null
        }
    }

    fun requestCloseActivePlayer(): Boolean {
        val action = activeCloseRef?.get() ?: return false
        mainHandler.post { action.invoke() }
        return true
    }

    fun emitEvent(event: PlayerEvent) {
        _events.tryEmit(event)
    }

    fun emitState(
        mediaPath: String,
        playbackState: String,
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long,
    ) {
        val safePos = positionMs.coerceAtLeast(0L)
        val safeDur = durationMs.coerceAtLeast(0L)
        val event = PlayerEvent(
            type = "state",
            mediaPath = mediaPath,
            state = playbackState,
            isPlaying = isPlaying,
            positionMs = safePos,
            durationMs = safeDur,
        )
        _state.update {
            it.copy(
                mediaPath = mediaPath,
                playbackState = playbackState,
                isPlaying = isPlaying,
                positionMs = safePos,
                durationMs = safeDur,
                lastEventSummary = event.toDisplaySummary(),
                updatedAtMs = event.timestampMs,
            )
        }
        _events.tryEmit(event)
    }

    fun emitProgress(
        mediaPath: String,
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
    ) {
        val safePos = positionMs.coerceAtLeast(0L)
        val safeDur = durationMs.coerceAtLeast(0L)
        val event = PlayerEvent(
            type = "progress",
            mediaPath = mediaPath,
            positionMs = safePos,
            durationMs = safeDur,
            isPlaying = isPlaying,
        )
        _state.update {
            it.copy(
                mediaPath = mediaPath,
                isPlaying = isPlaying,
                positionMs = safePos,
                durationMs = safeDur,
                updatedAtMs = event.timestampMs,
            )
        }
        _events.tryEmit(event)
    }

    fun emitVideoFormat(
        mediaPath: String,
        codec: String,
        width: Int,
        height: Int,
        frameRate: Double,
        colorSpace: String,
    ) {
        val event = PlayerEvent(
            type = "video_format",
            mediaPath = mediaPath,
            codec = codec,
            width = width,
            height = height,
            frameRate = frameRate,
            colorSpace = colorSpace,
        )
        _state.update {
            it.copy(
                mediaPath = mediaPath,
                codec = codec,
                width = width,
                height = height,
                frameRate = frameRate,
                colorSpace = colorSpace,
                lastEventSummary = event.toDisplaySummary(),
                updatedAtMs = event.timestampMs,
            )
        }
        _events.tryEmit(event)
    }

    fun emitWarning(mediaPath: String, message: String) {
        val event = PlayerEvent(
            type = "warning",
            mediaPath = mediaPath,
            errorMessage = message,
        )
        _state.update {
            it.copy(
                mediaPath = mediaPath,
                lastEventSummary = event.toDisplaySummary(),
                updatedAtMs = event.timestampMs,
            )
        }
        _events.tryEmit(event)
    }

    fun emitError(
        mediaPath: String,
        code: String,
        message: String,
    ) {
        val event = PlayerEvent(
            type = "error",
            mediaPath = mediaPath,
            errorCode = code,
            errorMessage = message,
        )
        _state.update {
            it.copy(
                mediaPath = mediaPath,
                playbackState = "error",
                isPlaying = false,
                lastErrorCode = code,
                lastErrorMessage = message,
                lastEventSummary = event.toDisplaySummary(),
                updatedAtMs = event.timestampMs,
            )
        }
        _events.tryEmit(event)
    }

    fun emitClosed(
        mediaPath: String,
        positionMs: Long,
        durationMs: Long,
        reason: String,
    ) {
        val safePos = positionMs.coerceAtLeast(0L)
        val safeDur = durationMs.coerceAtLeast(0L)
        val event = PlayerEvent(
            type = "closed",
            mediaPath = mediaPath,
            positionMs = safePos,
            durationMs = safeDur,
            reason = reason,
        )
        _state.update {
            it.copy(
                mediaPath = mediaPath,
                playbackState = "closed",
                isPlaying = false,
                positionMs = safePos,
                durationMs = safeDur,
                lastCloseReason = reason,
                lastEventSummary = event.toDisplaySummary(),
                updatedAtMs = event.timestampMs,
            )
        }
        _events.tryEmit(event)
    }

    fun clearDiagnostics() {
        _state.value = PlayerSnapshot()
    }
}
