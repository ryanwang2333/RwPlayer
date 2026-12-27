package io.github.ryanwang2333.rw_player.proxy

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Rust `core-proxy` Android JNI 直连桥。
 * - 按有效性能分档配置分片池上限：`low = 128 MB`、`standard = 192 MB`、`high = 256 MB`；
 * - 维持 `16 MB` 分片（减少上游请求数），显式下发 `prefetch_concurrency`（`low = 2`，`standard/high = 3`）；
 * - 加载失败或调用异常均通过返回值与 `StateFlow` 诊断字段暴露，绝不抛未捕获异常闪退；
 * - R8 必须全量保留本类及全部 `native` 方法（见 `proguard-rules.pro`）。
 */
object CoreProxyNative {
    private const val TAG = "CoreProxyNative"

    const val POOL_LOW_MB = 128
    const val POOL_STD_MB = 192
    const val POOL_HIGH_MB = 256

    const val CHUNK_SIZE_BYTES = 16L * 1024L * 1024L

    data class ProxyState(
        val libraryLoaded: Boolean = false,
        val loadError: String? = null,
        val running: Boolean = false,
        val port: Int = 0,
        val token: String = "",
        val poolLimitMb: Int = POOL_STD_MB,
        val lastHealthOk: Boolean? = null,
        val lastMessage: String = "尚未启动",
    )

    data class ProxyStartResult(
        val ok: Boolean,
        val port: Int = 0,
        val token: String = "",
        val poolLimitMb: Int = POOL_STD_MB,
        val error: String? = null,
    )

    data class HealthCheckResult(
        val ok: Boolean,
        val running: Boolean,
        val port: Int,
        val tcpReachable: Boolean,
        val rawJson: String,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(ProxyState())
    val state: StateFlow<ProxyState> = _state.asStateFlow()

    @Volatile
    private var libLoaded: Boolean = false

    @Volatile
    private var libLoadError: String? = null

    private val loadLock = Any()
    private val stateLock = Any()

    fun poolLimitMbForTier(memoryTier: String): Int = when (memoryTier.trim().lowercase()) {
        "low" -> POOL_LOW_MB
        "high" -> POOL_HIGH_MB
        else -> POOL_STD_MB
    }

    fun prefetchConcurrencyForTier(memoryTier: String): Int = when (memoryTier.trim().lowercase()) {
        "low" -> 2
        else -> 3
    }

    fun ensureLoaded(): Boolean {
        if (libLoaded) return true
        synchronized(loadLock) {
            if (libLoaded) return true
            return runCatching {
                System.loadLibrary("core_proxy")
                libLoaded = true
                libLoadError = null
                _state.value = _state.value.copy(
                    libraryLoaded = true,
                    loadError = null,
                    lastMessage = "JNI 库已加载",
                )
                true
            }.getOrElse { err ->
                val detail = "${err.javaClass.simpleName}: ${err.message.orEmpty()}"
                libLoadError = detail
                Log.e(TAG, "Failed to load libcore_proxy.so: $detail", err)
                _state.value = _state.value.copy(
                    libraryLoaded = false,
                    loadError = detail,
                    lastMessage = "JNI 加载失败: $detail",
                )
                false
            }
        }
    }

    fun startForMemoryTier(
        memoryTier: String,
        context: Context? = null,
        keepAlive: Boolean = false,
    ): ProxyStartResult = synchronized(stateLock) {
        val poolMb = poolLimitMbForTier(memoryTier)
        if (!ensureLoaded()) {
            return@synchronized ProxyStartResult(
                ok = false,
                poolLimitMb = poolMb,
                error = libLoadError ?: "libcore_proxy.so 未加载",
            )
        }

        val prefetchConcurrency = prefetchConcurrencyForTier(memoryTier)
        val configJson = JSONObject().apply {
            put("chunk_size_bytes", CHUNK_SIZE_BYTES)
            put("max_cache_bytes", poolMb.toLong() * 1024L * 1024L)
            put("prefetch_concurrency", prefetchConcurrency)
            put("ipv4_only", true)
        }.toString()

        return@synchronized runCatching {
            val raw = nativeStart(configJson).orEmpty()
            val json = JSONObject(raw)
            val ok = json.optBoolean("ok", false)
            if (ok) {
                val port = json.optInt("port", 0)
                val token = json.optString("token", "")
                _state.value = _state.value.copy(
                    libraryLoaded = true,
                    loadError = null,
                    running = true,
                    port = port,
                    token = token,
                    poolLimitMb = poolMb,
                    lastHealthOk = null,
                    lastMessage = "已启动 127.0.0.1:$port（池上限 ${poolMb} MB）",
                )
                if (keepAlive && context != null) {
                    ProxyKeepAliveService.start(context)
                }
                ProxyStartResult(ok = true, port = port, token = token, poolLimitMb = poolMb)
            } else {
                val errMsg = json.optString("error", "未知启动错误")
                _state.value = _state.value.copy(
                    running = false,
                    port = 0,
                    token = "",
                    poolLimitMb = poolMb,
                    lastMessage = "启动失败: $errMsg",
                )
                ProxyStartResult(ok = false, poolLimitMb = poolMb, error = errMsg)
            }
        }.getOrElse { err ->
            val detail = "${err.javaClass.simpleName}: ${err.message.orEmpty()}"
            Log.e(TAG, "nativeStart failed: $detail", err)
            _state.value = _state.value.copy(
                running = false,
                port = 0,
                token = "",
                poolLimitMb = poolMb,
                lastMessage = "启动异常: $detail",
            )
            ProxyStartResult(ok = false, poolLimitMb = poolMb, error = detail)
        }
    }

    fun stop(context: Context? = null, stopKeepAlive: Boolean = false) = synchronized(stateLock) {
        var stopError: String? = null
        if (libLoaded) {
            runCatching { nativeStop() }
                .onFailure { err ->
                    val detail = "${err.javaClass.simpleName}: ${err.message.orEmpty()}"
                    stopError = detail
                    Log.e(TAG, "nativeStop failed: $detail", err)
                }
        }
        if (stopKeepAlive && context != null) {
            runCatching { ProxyKeepAliveService.stop(context) }
                .onFailure { err ->
                    Log.w(TAG, "ProxyKeepAliveService.stop failed: ${err.message}")
                }
        }
        _state.value = _state.value.copy(
            running = false,
            port = 0,
            token = "",
            loadError = stopError,
            lastHealthOk = null,
            lastMessage = if (stopError != null) "停止异常: $stopError" else "已停止",
        )
    }

    fun isRunning(): Boolean {
        if (!libLoaded) return false
        return runCatching { nativeIsRunning() }.getOrDefault(false)
    }

    fun getPort(): Int {
        if (!libLoaded) return 0
        return runCatching { nativeGetPort() }.getOrDefault(0)
    }

    fun refreshStatus(): ProxyState = synchronized(stateLock) {
        if (!ensureLoaded()) return@synchronized _state.value
        runCatching {
            val raw = nativeGetStatusJson().orEmpty()
            val json = JSONObject(raw)
            val running = json.optBoolean("running", false)
            val port = json.optInt("port", 0)
            val token = json.optString("token", "")
            _state.value = _state.value.copy(
                libraryLoaded = true,
                running = running,
                port = port,
                token = token,
                lastMessage = if (running) "运行中 127.0.0.1:$port" else "未运行",
            )
        }.onFailure { err ->
            Log.w(TAG, "refreshStatus failed: ${err.message}")
        }
        _state.value
    }

    fun getStatusJson(): String {
        if (!ensureLoaded()) return """{"running":false,"port":0,"error":"lib_not_loaded"}"""
        return runCatching { nativeGetStatusJson().orEmpty() }.getOrDefault("{}")
    }

    fun getDiagnosticsJson(): String {
        if (!ensureLoaded()) return "{}"
        return runCatching { nativeGetDiagnosticsJson().orEmpty() }.getOrDefault("{}")
    }

    fun registerMediaJson(metaJson: String): String {
        if (!ensureLoaded()) return """{"ok":false,"error":"lib_not_loaded"}"""
        return runCatching { nativeRegisterMediaJson(metaJson).orEmpty() }
            .getOrElse { err ->
                JSONObject().apply {
                    put("ok", false)
                    put("error", "${err.javaClass.simpleName}: ${err.message.orEmpty()}")
                }.toString()
            }
    }

    fun healthCheck(): HealthCheckResult {
        if (!ensureLoaded()) {
            val err = libLoadError ?: "libcore_proxy.so 未加载"
            return HealthCheckResult(
                ok = false,
                running = false,
                port = 0,
                tcpReachable = false,
                rawJson = "{}",
                error = err,
            )
        }
        return runCatching {
            val raw = nativeHealthCheckJson().orEmpty()
            val json = JSONObject(raw)
            val ok = json.optBoolean("ok", false)
            val running = json.optBoolean("running", false)
            val port = json.optInt("port", 0)
            val tcpReachable = json.optBoolean("tcpReachable", false)
            val error = json.optString("error").takeIf { it.isNotBlank() }
            _state.value = _state.value.copy(
                running = running,
                port = port,
                lastHealthOk = ok,
                lastMessage = if (ok) "健康探活 OK (127.0.0.1:$port)" else "健康探活失败: ${error ?: "未就绪"}",
            )
            HealthCheckResult(
                ok = ok,
                running = running,
                port = port,
                tcpReachable = tcpReachable,
                rawJson = raw,
                error = error,
            )
        }.getOrElse { err ->
            val detail = "${err.javaClass.simpleName}: ${err.message.orEmpty()}"
            _state.value = _state.value.copy(
                lastHealthOk = false,
                lastMessage = "健康探活异常: $detail",
            )
            HealthCheckResult(
                ok = false,
                running = false,
                port = 0,
                tcpReachable = false,
                rawJson = "{}",
                error = detail,
            )
        }
    }

    fun resetNetwork() {
        if (!libLoaded) return
        runCatching { nativeResetNetwork() }
            .onFailure { err ->
                val detail = "${err.javaClass.simpleName}: ${err.message.orEmpty()}"
                Log.e(TAG, "nativeResetNetwork failed: $detail", err)
                _state.value = _state.value.copy(
                    loadError = detail,
                    lastMessage = "重建连接池异常: $detail",
                )
            }
    }

    fun reportFailure(action: String, error: Throwable) {
        val detail = "${error.javaClass.simpleName}: ${error.message.orEmpty()}"
        Log.e(TAG, "$action failed: $detail", error)
        _state.value = _state.value.copy(
            loadError = detail,
            lastHealthOk = false,
            lastMessage = "$action 异常: $detail",
        )
    }

    @JvmStatic
    private external fun nativeStart(configJson: String): String?

    @JvmStatic
    private external fun nativeStop()

    @JvmStatic
    private external fun nativeIsRunning(): Boolean

    @JvmStatic
    private external fun nativeGetPort(): Int

    @JvmStatic
    private external fun nativeGetStatusJson(): String?

    @JvmStatic
    private external fun nativeGetDiagnosticsJson(): String?

    @JvmStatic
    private external fun nativeHealthCheckJson(): String?

    @JvmStatic
    private external fun nativeRegisterMediaJson(metaJson: String): String?

    @JvmStatic
    private external fun nativeResetNetwork()
}
