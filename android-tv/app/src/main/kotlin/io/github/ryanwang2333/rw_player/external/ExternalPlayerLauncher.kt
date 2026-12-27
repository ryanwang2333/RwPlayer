package io.github.ryanwang2333.rw_player.external

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import io.github.ryanwang2333.rw_player.proxy.ProxyKeepAliveService

/**
 * 外部播放器 `ACTION_VIEW` 启动与双协议进度回传解析器。
 * - 铁律：严禁附加 `FLAG_ACTIVITY_NEW_TASK`，防止系统立即返回 `RESULT_CANCELED` 导致丢失进度；
 * - 兼容 MX Player / JustPlayer / JustPlayerDV / Nova (`position`/`duration` Int)
 *   以及 VLC (`extra_position`/`extra_duration` Long, `from_start = false`)。
 */
object ExternalPlayerLauncher {
    const val REQUEST_CODE_EXTERNAL_PLAYER = 0x5257

    data class ExternalPlayerOption(
        val packageName: String,
        val label: String,
    )

    data class ExternalPlayerResult(
        val positionMs: Long,
        val durationMs: Long,
        val completed: Boolean,
    )

    /**
     * 列出设备上已安装的兼容外部视频播放器，供设置页选择首选外部播放器。
     */
    @Suppress("DEPRECATION")
    fun listInstalledExternalPlayers(context: Context): List<ExternalPlayerOption> {
        val pm = context.packageManager
        val probeIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse("http://127.0.0.1/probe.mkv"), "video/*")
        }
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                probeIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
            )
        } else {
            pm.queryIntentActivities(probeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        return resolved
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName?.trim().orEmpty()
                if (pkg.isEmpty() || pkg == context.packageName) return@mapNotNull null
                val label = runCatching { info.loadLabel(pm).toString().trim() }
                    .getOrDefault("")
                    .ifEmpty { pkg }
                ExternalPlayerOption(packageName = pkg, label = label)
            }
            .distinctBy { it.packageName }
    }

    /**
     * 构造外部播放器启动 Intent（供 `ActivityResultLauncher` 使用）；返回 `null` 表示未检测到可用播放器。
     */
    fun prepareLaunchIntent(
        context: Context,
        url: String,
        title: String,
        fileName: String,
        startPositionMs: Long,
        preferredPackage: String? = null,
        subtitleUrl: String? = null,
    ): Intent? {
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) return null

        val mime = resolveMimeType(cleanUrl, fileName)
        val baseIntent = buildViewIntent(cleanUrl, mime, title, startPositionMs, subtitleUrl)
        var candidates = queryExternalCandidates(context.packageManager, baseIntent, context.packageName)

        if (candidates.isEmpty() && mime != "video/*") {
            val fallbackIntent = buildViewIntent(cleanUrl, "video/*", title, startPositionMs, subtitleUrl)
            candidates = queryExternalCandidates(context.packageManager, fallbackIntent, context.packageName)
            if (candidates.isNotEmpty()) {
                return resolveTargetIntent(fallbackIntent, candidates, preferredPackage)
            }
        }

        if (candidates.isEmpty()) return null
        return resolveTargetIntent(baseIntent, candidates, preferredPackage)
    }

    @Suppress("DEPRECATION")
    fun launch(
        activity: Activity,
        url: String,
        title: String,
        fileName: String,
        startPositionMs: Long,
        preferredPackage: String? = null,
        subtitleUrl: String? = null,
    ): Boolean {
        val targetIntent = prepareLaunchIntent(
            context = activity,
            url = url,
            title = title,
            fileName = fileName,
            startPositionMs = startPositionMs,
            preferredPackage = preferredPackage,
            subtitleUrl = subtitleUrl,
        ) ?: return false

        ProxyKeepAliveService.start(activity)
        return try {
            activity.startActivityForResult(targetIntent, REQUEST_CODE_EXTERNAL_PLAYER)
            true
        } catch (_: Exception) {
            ProxyKeepAliveService.stop(activity)
            false
        }
    }

    private fun buildViewIntent(
        cleanUrl: String,
        mime: String,
        title: String,
        startPositionMs: Long,
        subtitleUrl: String?,
    ): Intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(Uri.parse(cleanUrl), mime)
        // MX / JustPlayer / Nova 协议
        putExtra("title", title)
        if (startPositionMs > 0L) {
            putExtra("position", startPositionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            // VLC Long 起始位置协议
            putExtra("extra_position", startPositionMs)
        }
        putExtra("return_result", true)
        // VLC 协议
        putExtra("from_start", false)
        val cleanSub = subtitleUrl?.trim().orEmpty()
        if (cleanSub.isNotEmpty()) {
            val subUri = Uri.parse(cleanSub)
            putExtra("subtitles_location", subUri)
            putExtra("subs", arrayOf(subUri))
        }
        // 严禁 FLAG_ACTIVITY_NEW_TASK
    }

    @Suppress("DEPRECATION")
    private fun queryExternalCandidates(
        pm: PackageManager,
        intent: Intent,
        ownPackage: String,
    ): List<String> {
        val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
            )
        } else {
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        return list
            .mapNotNull { it.activityInfo?.packageName }
            .filter { it.isNotBlank() && it != ownPackage }
            .distinct()
    }

    private fun resolveTargetIntent(
        intent: Intent,
        candidates: List<String>,
        preferredPackage: String?,
    ): Intent {
        val pref = preferredPackage?.trim().orEmpty()
        return when {
            pref.isNotEmpty() && candidates.contains(pref) -> {
                intent.apply { setPackage(pref) }
            }
            candidates.size == 1 -> {
                intent.apply { setPackage(candidates.first()) }
            }
            else -> {
                // 严禁对 chooser 或子 intent 附加 FLAG_ACTIVITY_NEW_TASK
                Intent.createChooser(intent, "选择外部播放器")
            }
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
