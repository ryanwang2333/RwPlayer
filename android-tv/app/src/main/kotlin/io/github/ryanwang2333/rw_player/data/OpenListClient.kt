package io.github.ryanwang2333.rw_player.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import java.util.concurrent.TimeUnit

@Serializable
data class OpenListEntry(
    @SerialName("name")
    val name: String = "",
    @SerialName("size")
    val size: Long = 0L,
    @SerialName("is_dir")
    val isDir: Boolean = false,
    @SerialName("modified")
    val modified: String = "",
    @SerialName("type")
    val type: Int = 0,
    @SerialName("parent")
    val parent: String = "",
) {
    fun resolveFullPath(currentDir: String): String {
        val base = if (parent.isNotBlank()) AppSettings.normalizePath(parent) else AppSettings.normalizePath(currentDir)
        return AppSettings.normalizePath(if (base == "/") "/$name" else "$base/$name")
    }
    val isVideo: Boolean
        get() {
            if (isDir) return false
            val lower = name.lowercase()
            return lower.endsWith(".mkv") || lower.endsWith(".mp4") || lower.endsWith(".avi") ||
                lower.endsWith(".mov") || lower.endsWith(".ts") || lower.endsWith(".m2ts") ||
                lower.endsWith(".flv") || lower.endsWith(".webm") || lower.endsWith(".rmvb") ||
                lower.endsWith(".iso")
        }

    val isSubtitle: Boolean
        get() {
            if (isDir) return false
            val lower = name.lowercase()
            return lower.endsWith(".ass") || lower.endsWith(".ssa") ||
                lower.endsWith(".srt") || lower.endsWith(".vtt") || lower.endsWith(".sub")
        }

    val isAudio: Boolean
        get() {
            if (isDir) return false
            val ext = name.substringAfterLast('.', "").lowercase()
            return ext in SUPPORTED_AUDIO_EXTENSIONS
        }

    companion object {
        val SUPPORTED_AUDIO_EXTENSIONS = setOf(
            "flac", "alac", "wav", "dsf", "dff", "ape",
            "mp3", "m4a", "aac", "ogg", "opus", "wv",
        )
    }
}

data class OpenListListResult(
    val entries: List<OpenListEntry>,
    val refreshedToken: String? = null,
)

data class OpenListFileInfo(
    val rawUrl: String,
    val size: Long,
    val name: String,
)

class OpenListApiException(val code: Int, message: String) : IOException(message)

@Serializable
private data class OpenListListContentDto(
    @SerialName("content")
    val content: List<OpenListEntry>? = null,
)

@Serializable
private data class OpenListListEnvelopeDto(
    @SerialName("code")
    val code: Int = 200,
    @SerialName("message")
    val message: String = "",
    @SerialName("data")
    val data: OpenListListContentDto? = null,
)

@Serializable
private data class OpenListFileGetDto(
    @SerialName("raw_url")
    val rawUrl: String = "",
    @SerialName("size")
    val size: Long = 0L,
    @SerialName("name")
    val name: String = "",
)

@Serializable
private data class OpenListFileGetEnvelopeDto(
    @SerialName("code")
    val code: Int = 200,
    @SerialName("message")
    val message: String = "",
    @SerialName("data")
    val data: OpenListFileGetDto? = null,
)

/**
 * 纯原生 OpenList API 客户端，与桌面端 `openlist_api.dart` 100% 协议对齐：
 * - `POST /api/auth/login`（可选 `otp_code`）
 * - `POST /api/fs/list`（`Authorization: <token>`，遇 401/403 自动重登一次）
 * - `POST /api/fs/get`（获取直链元数据，遇 401/403 自动重登一次）
 * - `POST /api/fs/search`（基础目录搜索）
 * - 严禁自动重定向，防止鉴权 Header 泄露至第三方 CDN。
 */
class OpenListClient(
    val httpClient: OkHttpClient = defaultHttpClient(),
) {
    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
        }

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        /** 纯 JVM 可测：解析 `/api/auth/login` 响应体。 */
        fun parseLoginResponse(body: String, httpCode: Int = 200): String {
            val root = json.parseToJsonElement(body).jsonObject
            val code = root["code"]?.jsonPrimitive?.intOrNull ?: httpCode
            val message = root["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (code != 200) {
                throw OpenListApiException(code, message.ifBlank { "OpenList 登录失败 ($code)" })
            }
            val dataObj = root["data"] as? JsonObject
            val token = dataObj?.get("token")?.jsonPrimitive?.contentOrNull.orEmpty()
            if (token.isEmpty()) {
                throw OpenListApiException(500, "OpenList 登录未返回有效 Token")
            }
            return token
        }

        /** 纯 JVM 可测：解析 `/api/fs/list` 响应体并按目录优先、文件名排序。 */
        fun parseListResponse(body: String, httpCode: Int = 200): List<OpenListEntry> {
            val env = json.decodeFromString<OpenListListEnvelopeDto>(body)
            val code = if (env.code != 0) env.code else httpCode
            if (code != 200) {
                throw OpenListApiException(code, env.message.ifBlank { "OpenList 目录读取失败 ($code)" })
            }
            return env.data?.content.orEmpty().sortedWith(
                compareByDescending<OpenListEntry> { it.isDir }
                    .thenBy { it.name.lowercase() },
            )
        }

        /** 纯 JVM 可测：解析 `/api/fs/get` 响应体。 */
        fun parseFileGetResponse(body: String, httpCode: Int = 200): OpenListFileInfo {
            val env = json.decodeFromString<OpenListFileGetEnvelopeDto>(body)
            val code = if (env.code != 0) env.code else httpCode
            if (code != 200) {
                throw OpenListApiException(code, env.message.ifBlank { "OpenList 文件详情失败 ($code)" })
            }
            val data = env.data
            return OpenListFileInfo(
                rawUrl = data?.rawUrl.orEmpty(),
                size = data?.size ?: 0L,
                name = data?.name.orEmpty(),
            )
        }

        fun formatFriendlyError(err: Throwable): String = when (err) {
            is OpenListApiException -> err.message ?: "OpenList 接口错误 (${err.code})"
            is UnknownServiceException -> "明文 HTTP 被系统安全策略拦截，请优先使用 https:// 地址"
            is UnknownHostException -> "无法解析服务器域名，请检查地址与网络"
            is java.net.SocketTimeoutException -> "连接超时，请检查服务器是否可达"
            is javax.net.ssl.SSLException -> "HTTPS 证书校验或握手失败: ${err.message.orEmpty()}"
            else -> err.message?.takeIf { it.isNotBlank() } ?: err.javaClass.simpleName
        }
    }

    suspend fun login(
        baseUrl: String,
        username: String,
        password: String,
        otpCode: String? = null,
    ): String = withContext(Dispatchers.IO) {
        val base = AppSettings.normalizeBaseUrl(baseUrl)
        val payload = buildJsonObject {
            put("username", JsonPrimitive(username.trim()))
            put("password", JsonPrimitive(password))
            val otp = otpCode?.trim().orEmpty()
            if (otp.isNotEmpty()) {
                put("otp_code", JsonPrimitive(otp))
            }
        }.toString()
        val (code, body) = postJson("$base/api/auth/login", payload, token = null)
        parseLoginResponse(body, code)
    }

    suspend fun listDir(
        settings: AppSettings,
        path: String,
        page: Int = 1,
        perPage: Int = 200,
        refresh: Boolean = false,
        otpCode: String? = null,
    ): OpenListListResult = withContext(Dispatchers.IO) {
        val base = AppSettings.normalizeBaseUrl(settings.baseUrl)
        val normPath = AppSettings.normalizePath(path)
        var activeToken = settings.token.trim()
        var refreshedToken: String? = null

        if (activeToken.isEmpty() && settings.canLoginOpenList) {
            activeToken = login(base, settings.username, settings.password, otpCode)
            refreshedToken = activeToken
        }

        val payload = buildJsonObject {
            put("path", JsonPrimitive(normPath))
            put("password", JsonPrimitive(""))
            put("page", JsonPrimitive(page))
            put("per_page", JsonPrimitive(perPage))
            put("refresh", JsonPrimitive(refresh))
        }.toString()

        val (code, body) = try {
            val res = postJson("$base/api/fs/list", payload, activeToken.ifEmpty { null })
            // 校验业务码 401/403
            val rootCode = runCatching {
                json.parseToJsonElement(res.second).jsonObject["code"]?.jsonPrimitive?.intOrNull
            }.getOrNull()
            if ((rootCode == 401 || rootCode == 403) && settings.canLoginOpenList) {
                activeToken = login(base, settings.username, settings.password, otpCode)
                refreshedToken = activeToken
                postJson("$base/api/fs/list", payload, activeToken)
            } else {
                res
            }
        } catch (e: OpenListApiException) {
            if ((e.code == 401 || e.code == 403) && settings.canLoginOpenList) {
                activeToken = login(base, settings.username, settings.password, otpCode)
                refreshedToken = activeToken
                postJson("$base/api/fs/list", payload, activeToken)
            } else {
                throw e
            }
        }

        OpenListListResult(
            entries = parseListResponse(body, code),
            refreshedToken = refreshedToken,
        )
    }

    suspend fun getFileInfo(
        settings: AppSettings,
        path: String,
    ): Pair<OpenListFileInfo, String?> = withContext(Dispatchers.IO) {
        val base = AppSettings.normalizeBaseUrl(settings.baseUrl)
        val normPath = AppSettings.normalizePath(path)
        var activeToken = settings.token.trim()
        var refreshedToken: String? = null

        if (activeToken.isEmpty() && settings.canLoginOpenList) {
            activeToken = login(base, settings.username, settings.password)
            refreshedToken = activeToken
        }

        val payload = buildJsonObject {
            put("path", JsonPrimitive(normPath))
            put("password", JsonPrimitive(""))
        }.toString()

        val (code, body) = try {
            val res = postJson("$base/api/fs/get", payload, activeToken.ifEmpty { null })
            val rootCode = runCatching {
                json.parseToJsonElement(res.second).jsonObject["code"]?.jsonPrimitive?.intOrNull
            }.getOrNull()
            if ((rootCode == 401 || rootCode == 403) && settings.canLoginOpenList) {
                activeToken = login(base, settings.username, settings.password)
                refreshedToken = activeToken
                postJson("$base/api/fs/get", payload, activeToken)
            } else {
                res
            }
        } catch (e: OpenListApiException) {
            if ((e.code == 401 || e.code == 403) && settings.canLoginOpenList) {
                activeToken = login(base, settings.username, settings.password)
                refreshedToken = activeToken
                postJson("$base/api/fs/get", payload, activeToken)
            } else {
                throw e
            }
        }

        parseFileGetResponse(body, code) to refreshedToken
    }

    suspend fun searchDir(
        settings: AppSettings,
        parent: String,
        keywords: String,
        page: Int = 1,
        perPage: Int = 50,
    ): OpenListListResult = withContext(Dispatchers.IO) {
        val base = AppSettings.normalizeBaseUrl(settings.baseUrl)
        var activeToken = settings.token.trim()
        var refreshedToken: String? = null

        if (activeToken.isEmpty() && settings.canLoginOpenList) {
            activeToken = login(base, settings.username, settings.password)
            refreshedToken = activeToken
        }

        val payload = buildJsonObject {
            put("parent", JsonPrimitive(AppSettings.normalizePath(parent)))
            put("keywords", JsonPrimitive(keywords.trim()))
            put("scope", JsonPrimitive(0))
            put("page", JsonPrimitive(page))
            put("per_page", JsonPrimitive(perPage))
            put("password", JsonPrimitive(""))
        }.toString()

        val (code, body) = try {
            val res = postJson("$base/api/fs/search", payload, activeToken.ifEmpty { null })
            val rootCode = runCatching {
                json.parseToJsonElement(res.second).jsonObject["code"]?.jsonPrimitive?.intOrNull
            }.getOrNull()
            if ((rootCode == 401 || rootCode == 403) && settings.canLoginOpenList) {
                activeToken = login(base, settings.username, settings.password)
                refreshedToken = activeToken
                postJson("$base/api/fs/search", payload, activeToken)
            } else {
                res
            }
        } catch (e: OpenListApiException) {
            if ((e.code == 401 || e.code == 403) && settings.canLoginOpenList) {
                activeToken = login(base, settings.username, settings.password)
                refreshedToken = activeToken
                postJson("$base/api/fs/search", payload, activeToken)
            } else {
                throw e
            }
        }
        OpenListListResult(
            entries = parseListResponse(body, code),
            refreshedToken = refreshedToken,
        )
    }

    private fun postJson(url: String, jsonBody: String, token: String?): Pair<Int, String> {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Content-Type", "application/json")
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
        if (!token.isNullOrBlank()) {
            reqBuilder.header("Authorization", token.trim())
        }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw OpenListApiException(resp.code, "HTTP ${resp.code}: ${body.take(180)}")
            }
            return resp.code to body
        }
    }
}
