package io.github.ryanwang2333.rw_player.data

import io.github.ryanwang2333.rw_player.proxy.CoreProxyNative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 本地 Rust `core-proxy` 会话协同器：
 * - 按 `TvCapabilityProbe` 内存分档（64 / 80 / 96 MB）自动启动或复用代理；
 * - 将 OpenList 凭据与路径注册到代理，生成供 `PlayerActivity` 与 `RwAudioService` 使用的
 *   `http://127.0.0.1:<port>/stream/<token>/<media_id>/<filename>` 本地流地址；
 * - 自动匹配同目录同名外挂字幕（`.ass` / `.ssa` / `.srt` / `.vtt`）并注册代理流。
 */
class ProxySessionCoordinator(
    private val openListClient: OpenListClient,
) {
    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        /**
         * 纯 JVM 可测：严格对齐桌面端 `proxy_bridge.dart` 的 `rw_proxy_register_media` 请求体。
         */
        fun buildRegisterMediaJson(
            settings: AppSettings,
            filePath: String,
            fileName: String? = null,
            knownSize: Long? = null,
            contentType: String? = null,
        ): String {
            val normPath = AppSettings.normalizePath(filePath)
            val resolvedName = fileName?.trim()?.takeIf { it.isNotEmpty() }
                ?: normPath.substringAfterLast('/').takeIf { it.isNotEmpty() }
            val base = AppSettings.normalizeBaseUrl(settings.baseUrl)

            val sourceObj = buildJsonObject {
                if (settings.mode == AppSettings.MODE_WEBDAV) {
                    put("mode", JsonPrimitive("webdav"))
                    put("url", JsonPrimitive("$base$normPath"))
                    if (settings.username.isNotBlank()) put("username", JsonPrimitive(settings.username))
                    if (settings.password.isNotEmpty()) put("password", JsonPrimitive(settings.password))
                } else {
                    put("mode", JsonPrimitive("openlist_api"))
                    put("base_url", JsonPrimitive(base))
                    put("file_path", JsonPrimitive(normPath))
                    if (settings.token.isNotBlank()) put("token", JsonPrimitive(settings.token))
                    if (settings.username.isNotBlank()) put("username", JsonPrimitive(settings.username))
                    if (settings.password.isNotEmpty()) put("password", JsonPrimitive(settings.password))
                }
            }

            return buildJsonObject {
                put("source", sourceObj)
                if (!resolvedName.isNullOrBlank()) put("file_name", JsonPrimitive(resolvedName))
                if (knownSize != null && knownSize > 0L) put("known_size", JsonPrimitive(knownSize))
                if (!contentType.isNullOrBlank()) put("content_type", JsonPrimitive(contentType))
                if (settings.bypassSystemProxy != null) {
                    put("bypass_system_proxy", JsonPrimitive(settings.bypassSystemProxy))
                }
            }.toString()
        }

        /**
         * 纯 JVM 可测：将 `rw_proxy_register_media` 返回 JSON 转为本地流 URL。
         */
        fun parseRegisterResponse(rawJson: String): Result<String> = runCatching {
            val obj = json.parseToJsonElement(rawJson).jsonObject
            val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull ?: false
            if (!ok) {
                val err = obj["error"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: "代理注册媒体失败"
                throw IllegalStateException(err)
            }
            val url = obj["stream_url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (url.isEmpty()) {
                throw IllegalStateException("代理未返回有效 stream_url")
            }
            url
        }
    }

    suspend fun ensureStarted(memoryTier: String): CoreProxyNative.ProxyStartResult =
        withContext(Dispatchers.IO) {
            if (CoreProxyNative.isRunning()) {
                val port = CoreProxyNative.getPort()
                val status = CoreProxyNative.refreshStatus()
                if (status.running && port > 0) {
                    return@withContext CoreProxyNative.ProxyStartResult(
                        ok = true,
                        port = port,
                        token = status.token,
                        poolLimitMb = CoreProxyNative.poolLimitMbForTier(memoryTier),
                    )
                }
            }
            CoreProxyNative.startForMemoryTier(memoryTier)
        }

    suspend fun registerStreamUrl(
        memoryTier: String,
        settings: AppSettings,
        filePath: String,
        fileName: String? = null,
        knownSize: Long? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        val started = ensureStarted(memoryTier)
        if (!started.ok) {
            return@withContext Result.failure(
                IllegalStateException(started.error ?: "本地代理启动失败"),
            )
        }
        val metaJson = buildRegisterMediaJson(
            settings = settings,
            filePath = filePath,
            fileName = fileName,
            knownSize = knownSize,
        )
        val raw = CoreProxyNative.registerMediaJson(metaJson)
        parseRegisterResponse(raw)
    }

    /**
     * 匹配同目录同名外挂字幕（失败静默返回空字符串，绝不阻断主视频起播）。
     */
    suspend fun resolveMatchingSubtitlesJson(
        memoryTier: String,
        settings: AppSettings,
        videoFilePath: String,
    ): String = withContext(Dispatchers.IO) {
        val normVideo = AppSettings.normalizePath(videoFilePath)
        val videoName = normVideo.substringAfterLast('/')
        val parentDir = normVideo.substringBeforeLast('/').ifEmpty { "/" }

        runCatching {
            val listing = openListClient.listDir(settings, parentDir, perPage = 200)
            val matchedSubs = listing.entries.filter {
                !it.isDir && it.isSubtitle && CatalogRepository.isSameNameSubtitle(videoName, it.name)
            }
            if (matchedSubs.isEmpty()) return@withContext ""

            val arr = buildJsonArray {
                for (sub in matchedSubs) {
                    val subPath = AppSettings.normalizePath(
                        if (parentDir == "/") "/${sub.name}" else "$parentDir/${sub.name}",
                    )
                    val subUrl = registerStreamUrl(memoryTier, settings, subPath, sub.name, sub.size)
                        .getOrNull() ?: continue
                    add(
                        buildJsonObject {
                            put("url", JsonPrimitive(subUrl))
                            put("mimeType", JsonPrimitive(CatalogRepository.subtitleMimeType(sub.name)))
                            put("language", JsonPrimitive("zh"))
                            put("label", JsonPrimitive(sub.name))
                        },
                    )
                }
            }
            if (arr.isNotEmpty()) arr.toString() else ""
        }.getOrDefault("")
    }
}
