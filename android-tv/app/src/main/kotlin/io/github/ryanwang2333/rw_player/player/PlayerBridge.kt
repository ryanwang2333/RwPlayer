package io.github.ryanwang2333.rw_player.player

import android.os.Handler
import android.os.Looper
import io.flutter.plugin.common.EventChannel
import java.lang.ref.WeakReference

/**
 * 同进程内存桥接单例：
 * 供 MainActivity（Flutter 端 MethodChannel / EventChannel）与纯原生 PlayerActivity
 * 零拷贝同步状态、分发播放事件并下发关闭指令。
 */
object PlayerBridge {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var eventSink: EventChannel.EventSink? = null

    @Volatile
    private var activeCloseRef: WeakReference<() -> Unit>? = null

    fun attachEventSink(sink: EventChannel.EventSink?) {
        eventSink = sink
    }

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

    fun emitEvent(event: Map<String, Any?>) {
        mainHandler.post {
            eventSink?.success(event)
        }
    }

    fun emitState(
        mediaPath: String,
        playbackState: String,
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long,
    ) {
        emitEvent(
            mapOf(
                "type" to "state",
                "mediaPath" to mediaPath,
                "state" to playbackState,
                "isPlaying" to isPlaying,
                "positionMs" to positionMs.coerceAtLeast(0L),
                "durationMs" to durationMs.coerceAtLeast(0L),
            ),
        )
    }

    fun emitProgress(
        mediaPath: String,
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
    ) {
        emitEvent(
            mapOf(
                "type" to "progress",
                "mediaPath" to mediaPath,
                "positionMs" to positionMs.coerceAtLeast(0L),
                "durationMs" to durationMs.coerceAtLeast(0L),
                "isPlaying" to isPlaying,
            ),
        )
    }

    fun emitVideoFormat(
        mediaPath: String,
        codec: String,
        width: Int,
        height: Int,
        frameRate: Double,
        colorSpace: String,
    ) {
        emitEvent(
            mapOf(
                "type" to "video_format",
                "mediaPath" to mediaPath,
                "codec" to codec,
                "width" to width,
                "height" to height,
                "frameRate" to frameRate,
                "colorSpace" to colorSpace,
            ),
        )
    }

    fun emitError(
        mediaPath: String,
        code: String,
        message: String,
    ) {
        emitEvent(
            mapOf(
                "type" to "error",
                "mediaPath" to mediaPath,
                "errorCode" to code,
                "errorMessage" to message,
            ),
        )
    }

    fun emitClosed(
        mediaPath: String,
        positionMs: Long,
        durationMs: Long,
        reason: String,
    ) {
        emitEvent(
            mapOf(
                "type" to "closed",
                "mediaPath" to mediaPath,
                "positionMs" to positionMs.coerceAtLeast(0L),
                "durationMs" to durationMs.coerceAtLeast(0L),
                "reason" to reason,
            ),
        )
    }
}
