package io.github.ryanwang2333.rw_player.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android TV 私有侧载容错自更新器。
 *
 * - 后台下载 HTTPS APK 至 `cacheDir/updates/rwplayer-update.apk`（30s 超时，失败自动清理残缺文件）；
 * - 经 `FileProvider` 安全唤起系统安装器；
 * - 针对删除原生 `com.android.settings` 的国产精简 TV ROM，所有跳转均以
 *   `try/catch (ActivityNotFoundException / SecurityException)` 兜底并返回清晰中文指引。
 */
object TvSelfUpdater {
    private const val UPDATE_DIR_NAME = "updates"
    private const val UPDATE_APK_NAME = "rwplayer-update.apk"
    private const val CONNECT_TIMEOUT_MS = 30_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val MAX_REDIRECTS = 5
    private const val MAX_APK_BYTES = 300L * 1024L * 1024L

    data class ReleaseCheckResult(
        val ok: Boolean,
        val hasUpdate: Boolean = false,
        val latestVersion: String = "",
        val downloadUrl: String = "",
        val releaseNotes: String = "",
        val message: String = "",
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val downloading = AtomicBoolean(false)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun checkLatestRelease(
        context: Context,
        repoOwner: String = "ryanwang2333",
        repoName: String = "RwPlayer",
        onComplete: (ReleaseCheckResult) -> Unit,
    ) {
        val currentVersion = (getAppVersionInfo(context)["versionName"] as? String).orEmpty()
        Thread {
            val res = runCatching {
                val apiUrl = "https://api.github.com/repos/$repoOwner/$repoName/releases/latest"
                val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 15_000
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "RwPlayer-TV-Updater")
                }
                try {
                    val code = conn.responseCode
                    if (code == 404) {
                        return@runCatching ReleaseCheckResult(
                            ok = true,
                            hasUpdate = false,
                            latestVersion = currentVersion,
                            message = "当前已为最新版本 ($currentVersion)",
                        )
                    }
                    if (code !in 200..299) {
                        return@runCatching ReleaseCheckResult(
                            ok = false,
                            message = "检查更新失败 (HTTP $code)",
                        )
                    }
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val obj = json.parseToJsonElement(body).jsonObject
                    val tagName = obj["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    val notes = obj["body"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    val assets = obj["assets"] as? JsonArray
                    val apkAsset = assets?.firstOrNull { el ->
                        val name = el.jsonObject["name"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
                        name.endsWith(".apk") && (name.contains("tv") || name.contains("android"))
                    } ?: assets?.firstOrNull { el ->
                        el.jsonObject["name"]?.jsonPrimitive?.contentOrNull?.lowercase()?.endsWith(".apk") == true
                    }
                    val apkUrl = apkAsset?.jsonObject?.get("browser_download_url")
                        ?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    val cleanTag = tagName.removePrefix("v")
                    val cleanCurr = currentVersion.removePrefix("v")
                    val hasNew = cleanTag.isNotEmpty() && cleanTag != cleanCurr && apkUrl.startsWith("https://")
                    ReleaseCheckResult(
                        ok = true,
                        hasUpdate = hasNew,
                        latestVersion = tagName.ifEmpty { currentVersion },
                        downloadUrl = apkUrl,
                        releaseNotes = notes,
                        message = if (hasNew) "发现新版本 $tagName" else "当前已是最新版本 ($currentVersion)",
                    )
                } finally {
                    conn.disconnect()
                }
            }.getOrElse { err ->
                ReleaseCheckResult(
                    ok = false,
                    message = "检查更新失败：${err.message ?: "网络不可达"}",
                )
            }
            mainHandler.post { onComplete(res) }
        }.apply {
            name = "RwUpdateCheck"
            isDaemon = true
            start()
        }
    }

    @Suppress("DEPRECATION")
    fun getAppVersionInfo(context: Context): Map<String, Any> {
        val pm = context.packageManager
        val pkgName = context.packageName
        var versionName = "0.0.0"
        var versionCode = 0L
        try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkgName, PackageManager.PackageInfoFlags.of(0))
            } else {
                pm.getPackageInfo(pkgName, 0)
            }
            versionName = info.versionName.orEmpty().ifEmpty { "0.0.0" }
            versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                info.versionCode.toLong()
            }
        } catch (_: Exception) {
        }

        val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        val primaryAbi = abis.firstOrNull { it == "arm64-v8a" || it == "armeabi-v7a" }
            ?: abis.firstOrNull()
            ?: "arm64-v8a"

        return mapOf(
            "packageName" to pkgName,
            "versionName" to versionName,
            "versionCode" to versionCode,
            "primaryAbi" to primaryAbi,
            "supportedAbis" to abis,
        )
    }

    fun openUnknownSourcesSettings(context: Context): Map<String, Any> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return mapOf(
                "status" to "already_allowed",
                "message" to "当前 Android 版本无需单独授权未知来源安装",
            )
        }
        if (context.packageManager.canRequestPackageInstalls()) {
            return mapOf(
                "status" to "already_allowed",
                "message" to "已获得安装未知应用权限",
            )
        }

        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return try {
            context.startActivity(intent)
            mapOf(
                "status" to "permission_settings_opened",
                "message" to "已打开系统授权页，请允许 RwPlayer 安装未知应用后返回重试安装",
            )
        } catch (_: ActivityNotFoundException) {
            mapOf(
                "status" to "manual_permission_required",
                "message" to "当前电视系统缺少原生授权页，请在系统设置/安全中心中手动允许 RwPlayer「安装未知应用」，或通过电视卫士/U盘覆盖安装",
            )
        } catch (_: SecurityException) {
            mapOf(
                "status" to "manual_permission_required",
                "message" to "系统拒绝跳转安装授权页，请手动前往设置开启 RwPlayer「安装未知应用」权限",
            )
        } catch (e: Exception) {
            mapOf(
                "status" to "manual_permission_required",
                "message" to "无法自动打开授权页（${e.message ?: "未知异常"}），请手动前往系统设置开启安装权限",
            )
        }
    }

    fun downloadAndInstallUpdate(
        context: Context,
        rawUrl: String,
        onProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)? = null,
        onComplete: (Map<String, Any>) -> Unit,
    ) {
        val urlText = rawUrl.trim()
        if (!urlText.startsWith("https://", ignoreCase = true)) {
            mainHandler.post {
                onComplete(
                    mapOf(
                        "status" to "download_failed",
                        "message" to "仅支持 HTTPS 更新地址",
                    ),
                )
            }
            return
        }

        if (!downloading.compareAndSet(false, true)) {
            mainHandler.post {
                onComplete(
                    mapOf(
                        "status" to "busy",
                        "message" to "更新包正在下载中，请稍候",
                    ),
                )
            }
            return
        }

        val appCtx = context.applicationContext
        Thread {
            val updateDir = File(appCtx.cacheDir, UPDATE_DIR_NAME)
            val apkFile = File(updateDir, UPDATE_APK_NAME)
            try {
                if (!updateDir.exists()) {
                    updateDir.mkdirs()
                }
                if (apkFile.exists()) {
                    apkFile.delete()
                }

                downloadHttpsFile(urlText, apkFile, onProgress)

                if (!apkFile.exists() || apkFile.length() <= 0L) {
                    apkFile.delete()
                    postResult(
                        onComplete,
                        mapOf(
                            "status" to "download_failed",
                            "message" to "下载的更新包为空，已自动清理",
                        ),
                    )
                    return@Thread
                }

                mainHandler.post {
                    onComplete(launchInstaller(appCtx, apkFile))
                }
            } catch (e: Exception) {
                try {
                    if (apkFile.exists()) apkFile.delete()
                } catch (_: Exception) {
                }
                postResult(
                    onComplete,
                    mapOf(
                        "status" to "download_failed",
                        "message" to "下载更新失败：${e.message ?: "网络超时或连接中断"}",
                    ),
                )
            } finally {
                downloading.set(false)
            }
        }.apply {
            name = "RwSelfUpdater"
            isDaemon = true
            start()
        }
    }

    private fun downloadHttpsFile(
        initialUrl: String,
        targetFile: File,
        onProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)? = null,
    ) {
        var currentUrl = initialUrl
        var redirects = 0

        while (true) {
            if (!currentUrl.startsWith("https://", ignoreCase = true)) {
                throw IllegalStateException("重定向目标非 HTTPS，已拒绝下载")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", "RwPlayer-TV-Updater")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (location.isEmpty() || redirects >= MAX_REDIRECTS) {
                        throw IllegalStateException("下载重定向异常 (HTTP $code)")
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    throw IllegalStateException("服务器返回 HTTP $code")
                }

                val declaredLen = conn.contentLengthLong
                if (declaredLen > MAX_APK_BYTES) {
                    throw IllegalStateException("更新包体积异常，超出安全上限")
                }

                conn.inputStream.use { input ->
                    FileOutputStream(targetFile).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            total += read
                            if (total > MAX_APK_BYTES) {
                                throw IllegalStateException("更新包体积超出安全上限")
                            }
                            output.write(buffer, 0, read)
                            if (onProgress != null) {
                                val capturedTotal = total
                                mainHandler.post { onProgress(capturedTotal, declaredLen) }
                            }
                        }
                        output.flush()
                        if (declaredLen > 0L && total != declaredLen) {
                            throw IllegalStateException("更新包下载不完整 ($total / $declaredLen 字节)")
                        }
                    }
                }
                return
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun launchInstaller(context: Context, apkFile: File): Map<String, Any> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val permRes = openUnknownSourcesSettings(context)
            return mapOf(
                "status" to (permRes["status"] ?: "manual_permission_required"),
                "message" to "安装包已下载完成，但尚未授权安装未知应用。${permRes["message"] ?: ""}",
                "apkPath" to apkFile.absolutePath,
            )
        }

        return try {
            val authority = "${context.packageName}.fileprovider"
            val apkUri = FileProvider.getUriForFile(context, authority, apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            mapOf(
                "status" to "installer_launched",
                "message" to "已唤起系统安装器，请按电视屏幕提示确认覆盖安装",
                "apkPath" to apkFile.absolutePath,
            )
        } catch (_: ActivityNotFoundException) {
            mapOf(
                "status" to "manual_permission_required",
                "message" to "未找到系统 APK 安装器，安装包已缓存在应用目录，请使用电视卫士/文件管理器侧载升级",
                "apkPath" to apkFile.absolutePath,
            )
        } catch (_: SecurityException) {
            mapOf(
                "status" to "manual_permission_required",
                "message" to "系统拒绝唤起安装器，请手动检查「安装未知应用」权限",
                "apkPath" to apkFile.absolutePath,
            )
        } catch (e: Exception) {
            mapOf(
                "status" to "install_failed",
                "message" to "唤起安装器失败：${e.message ?: "未知异常"}",
                "apkPath" to apkFile.absolutePath,
            )
        }
    }

    private fun postResult(
        onComplete: (Map<String, Any>) -> Unit,
        payload: Map<String, Any>,
    ) {
        mainHandler.post { onComplete(payload) }
    }
}
