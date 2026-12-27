package io.github.ryanwang2333.rw_player.device

import android.app.ActivityManager
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.view.Display
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities

/**
 * Android TV 启动期硬件体检工具：
 * 探测内存档位、UI 分辨率/密度、HDR/Dolby Vision Profile、AV1/HEVC 硬解能力、刷新率与音频直通能力。
 */
object TvCapabilityProbe {
    private const val ONE_GB_BYTES = 1024L * 1024L * 1024L
    private const val LOW_MEM_THRESHOLD_BYTES = (3.2 * ONE_GB_BYTES).toLong()
    private const val HIGH_MEM_THRESHOLD_BYTES = (5.5 * ONE_GB_BYTES).toLong()

    fun probe(context: Context): Map<String, Any> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalMemBytes = memInfo.totalMem
        val isLowRam = am?.isLowRamDevice ?: false
        val memoryTier = when {
            isLowRam || totalMemBytes <= LOW_MEM_THRESHOLD_BYTES -> "low"
            totalMemBytes < HIGH_MEM_THRESHOLD_BYTES -> "standard"
            else -> "high"
        }

        val (uiWidthPx, uiHeightPx, density) = readDisplayMetrics(context)
        val display = resolveDisplay(context)
        val hdrTypes = readHdrTypes(display)
        val refreshRates = readRefreshRates(display)

        val codecCaps = inspectVideoCodecs()
        val audioPassthrough = inspectAudioPassthrough(context)

        return mapOf(
            "totalMemBytes" to totalMemBytes,
            "isLowRam" to isLowRam,
            "memoryTier" to memoryTier,
            "uiWidthPx" to uiWidthPx,
            "uiHeightPx" to uiHeightPx,
            "density" to density.toDouble(),
            "hdrTypes" to hdrTypes,
            "dvSupportsP5" to codecCaps.dvSupportsP5,
            "dvSupportsP7" to codecCaps.dvSupportsP7,
            "dvSupportsP8" to codecCaps.dvSupportsP8,
            "hasHwAv1" to codecCaps.hasHwAv1,
            "hasTunneledHevc" to codecCaps.hasTunneledHevc,
            "refreshRates" to refreshRates,
            "audioPassthrough" to audioPassthrough,
        )
    }

    @Suppress("DEPRECATION")
    internal fun resolveDisplay(context: Context): Display? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.display
            } else {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                wm?.defaultDisplay
            }
        } catch (_: Exception) {
            try {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                wm?.defaultDisplay
            } catch (_: Exception) {
                null
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun readDisplayMetrics(context: Context): Triple<Int, Int, Float> {
        val density = context.resources.displayMetrics.density
        return try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
                val bounds = wm.currentWindowMetrics.bounds
                Triple(bounds.width(), bounds.height(), density)
            } else {
                val display = wm?.defaultDisplay
                if (display != null) {
                    val metrics = android.util.DisplayMetrics()
                    display.getRealMetrics(metrics)
                    Triple(metrics.widthPixels, metrics.heightPixels, metrics.density)
                } else {
                    val dm = context.resources.displayMetrics
                    Triple(dm.widthPixels, dm.heightPixels, dm.density)
                }
            }
        } catch (_: Exception) {
            val dm = context.resources.displayMetrics
            Triple(dm.widthPixels, dm.heightPixels, dm.density)
        }
    }

    @Suppress("DEPRECATION")
    private fun readHdrTypes(display: Display?): List<String> {
        if (display == null) return emptyList()
        val rawTypes: IntArray = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                display.mode?.supportedHdrTypes ?: IntArray(0)
            } else {
                display.hdrCapabilities?.supportedHdrTypes ?: IntArray(0)
            }
        } catch (_: Exception) {
            IntArray(0)
        }

        return rawTypes.toList().mapNotNull { type ->
            when (type) {
                Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "dolby_vision"
                Display.HdrCapabilities.HDR_TYPE_HDR10 -> "hdr10"
                Display.HdrCapabilities.HDR_TYPE_HLG -> "hlg"
                Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "hdr10_plus"
                else -> null
            }
        }.distinct()
    }

    private fun readRefreshRates(display: Display?): List<Double> {
        if (display == null) return emptyList()
        return try {
            display.supportedModes
                .map { Math.round(it.refreshRate * 100.0) / 100.0 }
                .distinct()
                .sorted()
        } catch (_: Exception) {
            try {
                listOf(Math.round(display.refreshRate * 100.0) / 100.0)
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    private data class VideoCodecCaps(
        val dvSupportsP5: Boolean,
        val dvSupportsP7: Boolean,
        val dvSupportsP8: Boolean,
        val hasHwAv1: Boolean,
        val hasTunneledHevc: Boolean,
    )

    private fun isHardwareDecoder(info: MediaCodecInfo): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return info.isHardwareAccelerated && !info.isSoftwareOnly
        }
        val name = info.name.lowercase()
        return !name.startsWith("omx.google.") &&
            !name.startsWith("c2.android.") &&
            !name.startsWith("omx.ffmpeg.") &&
            !name.contains(".sw.")
    }

    private fun inspectVideoCodecs(): VideoCodecCaps {
        var dvP5 = false
        var dvP7 = false
        var dvP8 = false
        var hwAv1 = false
        var tunneledHevc = false

        val codecs = try {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
        } catch (_: Exception) {
            return VideoCodecCaps(false, false, false, false, false)
        }

        for (info in codecs) {
            if (info.isEncoder) continue
            val isHw = isHardwareDecoder(info)

            for (type in info.supportedTypes) {
                when {
                    type.equals(MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION, ignoreCase = true) -> {
                        if (!isHw) continue
                        val caps = try {
                            info.getCapabilitiesForType(type)
                        } catch (_: Exception) {
                            continue
                        }
                        for (pl in caps.profileLevels) {
                            when (pl.profile) {
                                MediaCodecInfo.CodecProfileLevel.DolbyVisionProfileDvheStn -> dvP5 = true
                                MediaCodecInfo.CodecProfileLevel.DolbyVisionProfileDvheDtb -> dvP7 = true
                                MediaCodecInfo.CodecProfileLevel.DolbyVisionProfileDvheSt -> dvP8 = true
                            }
                        }
                    }

                    type.equals("video/av01", ignoreCase = true) -> {
                        if (isHw) hwAv1 = true
                    }

                    type.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true) -> {
                        if (!isHw) continue
                        val caps = try {
                            info.getCapabilitiesForType(type)
                        } catch (_: Exception) {
                            continue
                        }
                        if (caps.isFeatureSupported(
                                MediaCodecInfo.CodecCapabilities.FEATURE_TunneledPlayback
                            )
                        ) {
                            tunneledHevc = true
                        }
                    }
                }
            }
        }

        return VideoCodecCaps(
            dvSupportsP5 = dvP5,
            dvSupportsP7 = dvP7,
            dvSupportsP8 = dvP8,
            hasHwAv1 = hwAv1,
            hasTunneledHevc = tunneledHevc,
        )
    }

    @OptIn(UnstableApi::class)
    @Suppress("DEPRECATION")
    private fun inspectAudioPassthrough(context: Context): Map<String, Boolean> {
        val result = linkedMapOf(
            "ac3" to false,
            "eac3" to false,
            "eac3_joc" to false,
            "dts" to false,
            "dts_hd" to false,
            "truehd" to false,
        )

        val caps = try {
            AudioCapabilities.getCapabilities(context, AudioAttributes.DEFAULT, null)
        } catch (_: Exception) {
            return result
        }

        result["ac3"] = caps.supportsEncoding(AudioFormat.ENCODING_AC3)
        result["eac3"] = caps.supportsEncoding(AudioFormat.ENCODING_E_AC3)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            result["eac3_joc"] = caps.supportsEncoding(AudioFormat.ENCODING_E_AC3_JOC)
        }
        result["dts"] = caps.supportsEncoding(AudioFormat.ENCODING_DTS)
        result["dts_hd"] = caps.supportsEncoding(AudioFormat.ENCODING_DTS_HD)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            result["truehd"] = caps.supportsEncoding(AudioFormat.ENCODING_DOLBY_TRUEHD)
        }

        return result
    }
}
