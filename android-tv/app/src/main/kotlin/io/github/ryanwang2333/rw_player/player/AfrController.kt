package io.github.ryanwang2333.rw_player.player

import android.app.Activity
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import io.github.ryanwang2333.rw_player.device.TvCapabilityProbe
import kotlin.math.abs

/**
 * AFR（自动帧率匹配）与 HDMI 音频路由稳定控制器。
 * - `seamless`（默认）：依赖 Android 11+ Media3 原生 `Surface.setFrameRate()` 无缝适配；
 * - `force`：匹配最接近片源帧率（或整数倍）的 `Display.Mode` 并设置 `preferredDisplayModeId`，
 *   退出播放或释放时自动恢复原始模式；
 * - `off`：不做额外模式切换。
 * - 全部外部系统 API 调用包裹 `runCatching`，异常仅记录日志并安全降级，绝不拖垮播放页。
 */
@OptIn(UnstableApi::class)
class AfrController(
    private val activity: Activity,
    private val mode: String = MODE_SEAMLESS,
) {
    companion object {
        private const val TAG = "AfrController"
        const val MODE_SEAMLESS = "seamless"
        const val MODE_FORCE = "force"
        const val MODE_OFF = "off"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var originalModeId: Int? = null
    private var currentAppliedModeId: Int? = null
    private var audioManager: AudioManager? = null
    private var audioDeviceCallback: AudioDeviceCallback? = null
    private var boundPlayer: ExoPlayer? = null
    private var onRouteEvent: ((String) -> Unit)? = null

    fun normalizedMode(): String = when (mode.lowercase()) {
        MODE_FORCE -> MODE_FORCE
        MODE_OFF -> MODE_OFF
        else -> MODE_SEAMLESS
    }

    fun attachAudioRouteMonitor(player: ExoPlayer, onEvent: (String) -> Unit) {
        boundPlayer = player
        onRouteEvent = onEvent
        if (audioDeviceCallback != null) return

        runCatching {
            val am = activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val callback = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                    runCatching {
                        val hasHdmi = addedDevices?.any {
                            it.type == AudioDeviceInfo.TYPE_HDMI ||
                                it.type == AudioDeviceInfo.TYPE_HDMI_ARC ||
                                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                    it.type == AudioDeviceInfo.TYPE_HDMI_EARC)
                        } == true
                        if (hasHdmi) {
                            resyncAudioAfterRouteChange("HDMI 音频设备已恢复")
                        }
                    }.onFailure { err ->
                        Log.w(TAG, "onAudioDevicesAdded failed: ${err.message}")
                    }
                }

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                    runCatching {
                        val hasHdmi = removedDevices?.any {
                            it.type == AudioDeviceInfo.TYPE_HDMI ||
                                it.type == AudioDeviceInfo.TYPE_HDMI_ARC ||
                                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                    it.type == AudioDeviceInfo.TYPE_HDMI_EARC)
                        } == true
                        if (hasHdmi) {
                            onRouteEvent?.invoke("检测到 HDMI 音频瞬断")
                        }
                    }.onFailure { err ->
                        Log.w(TAG, "onAudioDevicesRemoved failed: ${err.message}")
                    }
                }
            }
            am.registerAudioDeviceCallback(callback, mainHandler)
            audioManager = am
            audioDeviceCallback = callback
        }.onFailure { err ->
            Log.w(TAG, "attachAudioRouteMonitor degraded: ${err.message}", err)
        }
    }

    private fun resyncAudioAfterRouteChange(reason: String) {
        mainHandler.post {
            val player = boundPlayer ?: return@post
            runCatching {
                val currentVol = player.volume
                if (currentVol > 0.02f) {
                    player.volume = (currentVol - 0.01f).coerceAtLeast(0f)
                    player.volume = currentVol
                }
                if (player.playbackState == ExoPlayer.STATE_READY && player.playWhenReady && !player.isPlaying) {
                    player.play()
                }
                onRouteEvent?.invoke(reason)
            }.onFailure { err ->
                Log.w(TAG, "resyncAudioAfterRouteChange failed: ${err.message}")
            }
        }
    }

    fun applyForFrameRate(videoFrameRate: Float) {
        if (videoFrameRate <= 1f) return
        if (normalizedMode() != MODE_FORCE) return

        runCatching {
            val display = TvCapabilityProbe.resolveDisplay(activity) ?: return
            val currentMode = display.mode ?: return
            if (originalModeId == null) {
                originalModeId = currentMode.modeId
            }

            val candidates = display.supportedModes.filter {
                it.physicalWidth == currentMode.physicalWidth &&
                    it.physicalHeight == currentMode.physicalHeight
            }.ifEmpty { display.supportedModes.toList() }

            val best = pickBestRefreshRateMode(candidates, videoFrameRate) ?: return

            if (best.modeId == currentAppliedModeId || best.modeId == currentMode.modeId) return
            val lp = activity.window.attributes
            lp.preferredDisplayModeId = best.modeId
            activity.window.attributes = lp
            currentAppliedModeId = best.modeId
            onRouteEvent?.invoke("AFR 强制切刷: ${"%.2f".format(best.refreshRate)} Hz")
        }.onFailure { err ->
            Log.w(TAG, "applyForFrameRate degraded: ${err.message}", err)
        }
    }

    /**
     * 安全切源辅助：严格先 `stop()` 再 `prepare()`，规避 Media3 #2941 帧时间基残留掉帧。
     */
    fun resetTimebaseBeforePrepare(player: ExoPlayer) {
        runCatching {
            if (player.playbackState != ExoPlayer.STATE_IDLE) {
                player.stop()
            }
        }.onFailure { err ->
            Log.w(TAG, "resetTimebaseBeforePrepare ignored: ${err.message}")
        }
    }

    fun restoreOriginalModeAndRelease() {
        val orig = originalModeId
        if (orig != null && currentAppliedModeId != null) {
            runCatching {
                val lp = activity.window.attributes
                lp.preferredDisplayModeId = orig
                activity.window.attributes = lp
            }.onFailure { err ->
                Log.w(TAG, "restoreOriginalMode ignored: ${err.message}")
            }
        }
        originalModeId = null
        currentAppliedModeId = null

        val am = audioManager
        val cb = audioDeviceCallback
        if (am != null && cb != null) {
            runCatching {
                am.unregisterAudioDeviceCallback(cb)
            }.onFailure { err ->
                Log.w(TAG, "unregisterAudioDeviceCallback ignored: ${err.message}")
            }
        }
        audioDeviceCallback = null
        audioManager = null
        boundPlayer = null
        onRouteEvent = null
    }

    /**
     * 选择最接近片源帧率 1x..5x 整数倍的刷新率模式（支持 120Hz 面板完美匹配 23.976/24fps）。
     */
    private fun pickBestRefreshRateMode(
        candidates: List<android.view.Display.Mode>,
        videoFrameRate: Float,
    ): android.view.Display.Mode? = candidates.minByOrNull { mode ->
        minRefreshRateScore(mode.refreshRate, videoFrameRate)
    }
}

/** 纯 JVM 可测：计算刷新率与片源帧率 1x..5x 整数倍的最优偏离度（优先精确整数倍）。 */
internal fun minRefreshRateScore(refreshRate: Float, videoFrameRate: Float): Float {
    if (videoFrameRate <= 1f || refreshRate <= 1f) return Float.MAX_VALUE
    var bestDiff = Float.MAX_VALUE
    for (mult in 1..5) {
        val target = videoFrameRate * mult
        val diff = abs(refreshRate - target)
        if (diff < bestDiff) bestDiff = diff
    }
    return bestDiff
}
