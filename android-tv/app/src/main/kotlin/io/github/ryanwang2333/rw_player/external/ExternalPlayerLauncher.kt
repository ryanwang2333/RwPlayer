package io.github.ryanwang2333.rw_player.external

import android.app.Activity
import android.content.Intent
import android.net.Uri
import io.github.ryanwang2333.rw_player.proxy.ProxyKeepAliveService

/**
 * 外部播放器 `ACTION_VIEW` 启动与双协议进度回传解析器。
 * - 铁律：严禁附加 `FLAG_ACTIVITY_NEW_TASK`，防止系统立即返回 `RESULT_CANCELED` 导致丢失进度；
 * - 兼容 MX Player / JustPlayer / JustPlayerDV / Nova (`position`/`duration` Int)
 *   以及 VLC (`extra_position`/`extra_duration` Long, `from_start = false`)。
 */
object ExternalPlayerLauncher {
    const val REQUEST_CODE_EXTERNAL_PLAYER = 0x5257

    data class ExternalPlayerResult(
        val positionMs: Long,
        val durationMs: Long,
        val completed: Boolean,
    )

    fun launch(
        activity: Activity,
        url: String,
        title: String,
        fileName: String,
        startPositionMs: Long,
    ): Boolean {
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) return false

        val mime = resolveMimeType(cleanUrl, fileName)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(cleanUrl), mime)
            // MX / JustPlayer / Nova 协议
            putExtra("title", title)
            if (startPositionMs > 0L) {
                putExtra("position", startPositionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            }
            putExtra("return_result", true)
            // VLC 协议
            putExtra("from_start", false)
            // 严禁 FLAG_ACTIVITY_NEW_TASK
        }

        val resolved = intent.resolveActivity(activity.packageManager) ?: return false
        if (resolved.packageName == activity.packageName) {
            return false
        }

        ProxyKeepAliveService.start(activity)
        return try {
            activity.startActivityForResult(intent, REQUEST_CODE_EXTERNAL_PLAYER)
            true
        } catch (_: Exception) {
            ProxyKeepAliveService.stop(activity)
            false
        }
    }

    /**
     * 解析外部播放器返回 Intent；严格要求 `pos >= 0 && dur > 0` 才视为有效，
     * 防止 Kodi 空回传或 `duration == 0` 误清既有云端/本地进度。
     */
    fun parseExternalPlayerResult(data: Intent?): ExternalPlayerResult? {
        if (data == null) return null

        val endBy = data.getStringExtra("end_by")?.lowercase()
        val completed = endBy == "playback_completion"

        val posPrimary = readNumericExtra(data, "position")
        val durPrimary = readNumericExtra(data, "duration")

        val posFallback = readNumericExtra(data, "extra_position")
        val durFallback = readNumericExtra(data, "extra_duration")

        var positionMs = posPrimary ?: posFallback ?: -1L
        val durationMs = durPrimary ?: durFallback ?: 0L

        if (durationMs <= 0L) return null
        if (completed && positionMs < 0L) {
            positionMs = durationMs
        }
        if (positionMs < 0L) return null

        return ExternalPlayerResult(
            positionMs = positionMs.coerceAtMost(durationMs),
            durationMs = durationMs,
            completed = completed,
        )
    }

    private fun readNumericExtra(data: Intent, key: String): Long? {
        val extras = data.extras ?: return null
        if (!extras.containsKey(key)) return null
        @Suppress("DEPRECATION")
        return when (val v = extras.get(key)) {
            is Int -> v.toLong()
            is Long -> v
            is Double -> v.toLong()
            is Float -> v.toLong()
            is String -> v.trim().toLongOrNull()
            else -> null
        }
    }

    private fun resolveMimeType(url: String, fileName: String): String {
        val target = if (fileName.isNotBlank()) fileName else url
        val clean = target.substringBefore('?').lowercase()
        return when {
            clean.endsWith(".mkv") -> "video/x-matroska"
            clean.endsWith(".mp4") || clean.endsWith(".m4v") -> "video/mp4"
            clean.endsWith(".mov") -> "video/quicktime"
            clean.endsWith(".webm") -> "video/webm"
            clean.endsWith(".ts") || clean.endsWith(".m2ts") -> "video/mp2t"
            clean.endsWith(".avi") -> "video/x-msvideo"
            clean.endsWith(".flv") -> "video/x-flv"
            clean.endsWith(".wmv") -> "video/x-ms-wmv"
            else -> "video/*"
        }
    }
}
