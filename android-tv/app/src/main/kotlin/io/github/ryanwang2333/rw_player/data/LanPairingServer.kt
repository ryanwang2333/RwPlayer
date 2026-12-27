package io.github.ryanwang2333.rw_player.data

import android.util.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 局域网扫码配对临时 HTTP 服务端（对齐桌面端 `lan_pairing.dart`）：
 * - 随机空闲端口 + 6 位一次性安全 PIN 码 + 默认 3 分钟自动关闭；
 * - 手机浏览器访问 `GET /pair?pin=XXXXXX` 即可直接填入连接与海报墙配置并推送到电视；
 * - 同时也兼容直接提交 JSON payload。
 */
class LanPairingServer {
    companion object {
        private const val TAG = "LanPairingServer"
        const val DEFAULT_TTL_MS = 3 * 60 * 1000L
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun parseIncomingPayload(
            body: String,
            baseSettings: AppSettings = AppSettings(),
        ): AppSettings {
            val obj = json.parseToJsonElement(body).jsonObject
            val mode = if (obj["mode"]?.jsonPrimitive?.contentOrNull == AppSettings.MODE_WEBDAV) {
                AppSettings.MODE_WEBDAV
            } else {
                AppSettings.MODE_OPENLIST_API
            }
            val baseUrl = obj["base_url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            require(AppSettings.isValidServerUrl(baseUrl)) { "服务器地址无效，需以 http:// 或 https:// 开头" }
            val username = obj["username"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val password = obj["password"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val token = obj["token"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val rootPath = obj["root_path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                .ifEmpty { AppSettings.DEFAULT_ROOT_PATH }
            val catalogUrl = obj["catalog_url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val catalogToken = obj["catalog_token"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val musicRoot = obj["music_root_path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                .ifEmpty { baseSettings.musicRootPath }
            val bypass = obj["bypass_system_proxy"]?.jsonPrimitive?.booleanOrNull

            return baseSettings.copy(
                baseUrl = baseUrl,
                mode = mode,
                username = username,
                password = password,
                token = token,
                rootPath = rootPath,
                catalogUrl = catalogUrl,
                catalogToken = catalogToken,
                musicRootPath = musicRoot,
                bypassSystemProxy = bypass,
            ).normalized()
        }
    }

    data class PairingSessionInfo(
        val pin: String,
        val port: Int,
        val localIp: String,
        val qrUrl: String,
        val expiresAtMs: Long,
    )

    private var serverSocket: ServerSocket? = null
    private val closed = AtomicBoolean(false)

    fun start(
        baseSettings: AppSettings,
        ttlMs: Long = DEFAULT_TTL_MS,
        onReceived: (AppSettings) -> Unit,
        onTimeout: () -> Unit,
        onError: (String) -> Unit,
    ): PairingSessionInfo {
        stop()
        closed.set(false)

        val pin = generatePin()
        val localIp = detectLanIpv4()
        val ss = ServerSocket(0)
        serverSocket = ss
        val port = ss.localPort
        val expiresAt = System.currentTimeMillis() + ttlMs

        // 超时守卫线程
        Thread({
            try {
                Thread.sleep(ttlMs)
                if (!closed.getAndSet(true)) {
                    runCatching { ss.close() }
                    onTimeout()
                }
            } catch (_: InterruptedException) {
            }
        }, "RwLanPairTimer").apply {
            isDaemon = true
            start()
        }

        // HTTP 接收循环
        Thread({
            while (!closed.get()) {
                val client = try {
                    ss.accept()
                } catch (_: Exception) {
                    break
                }
                handleClient(client, pin, baseSettings, onReceived, onError)
            }
        }, "RwLanPairAccept").apply {
            isDaemon = true
            start()
        }

        return PairingSessionInfo(
            pin = pin,
            port = port,
            localIp = localIp,
            qrUrl = "http://$localIp:$port/pair?pin=$pin",
            expiresAtMs = expiresAt,
        )
    }

    fun stop() {
        closed.set(true)
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun handleClient(
        socket: Socket,
        pin: String,
        baseSettings: AppSettings,
        onReceived: (AppSettings) -> Unit,
        onError: (String) -> Unit,
    ) {
        try {
            socket.soTimeout = 10_000
            val input = BufferedInputStream(socket.getInputStream())
            val headerBytes = ByteArrayOutputStream()
            var prev = 0
            var cur: Int
            var headerEnded = false
            while (headerBytes.size() < 16 * 1024) {
                cur = input.read()
                if (cur == -1) break
                headerBytes.write(cur)
                val arr = headerBytes.toByteArray()
                val n = arr.size
                if (n >= 4 && arr[n - 4] == '\r'.code.toByte() && arr[n - 3] == '\n'.code.toByte() &&
                    arr[n - 2] == '\r'.code.toByte() && arr[n - 1] == '\n'.code.toByte()
                ) {
                    headerEnded = true
                    break
                }
                prev = cur
            }
            if (!headerEnded) {
                writeHttp(socket, 400, "text/plain; charset=utf-8", "Bad Request")
                return
            }

            val headerText = headerBytes.toString("UTF-8")
            val lines = headerText.split("\r\n")
            val requestLine = lines.firstOrNull().orEmpty().split(' ')
            val method = requestLine.getOrNull(0)?.uppercase().orEmpty()
            val target = requestLine.getOrNull(1).orEmpty()
            val path = target.substringBefore('?')
            val query = target.substringAfter('?', "")

            if (path != "/pair") {
                writeHttp(socket, 404, "text/plain; charset=utf-8", "Not Found")
                return
            }

            val reqPin = parsePin(query)
            if (reqPin != pin) {
                writeHttp(socket, 403, "text/plain; charset=utf-8", "Invalid PIN")
                return
            }

            if (method == "GET") {
                writeHttp(socket, 200, "text/html; charset=utf-8", buildMobileHtml(pin))
                return
            }

            if (method == "POST") {
                var contentLength = 0
                for (line in lines.drop(1)) {
                    val colon = line.indexOf(':')
                    if (colon > 0 && line.substring(0, colon).trim().equals("Content-Length", true)) {
                        contentLength = line.substring(colon + 1).trim().toIntOrNull()?.coerceIn(0, 256 * 1024) ?: 0
                    }
                }
                val bodyBuf = ByteArray(contentLength)
                var offset = 0
                while (offset < contentLength) {
                    val read = input.read(bodyBuf, offset, contentLength - offset)
                    if (read <= 0) break
                    offset += read
                }
                val bodyStr = String(bodyBuf, 0, offset, Charsets.UTF_8)
                val parsed = runCatching { parseIncomingPayload(bodyStr, baseSettings) }
                    .getOrElse { err ->
                        writeHttp(socket, 400, "text/plain; charset=utf-8", err.message ?: "参数解析失败")
                        onError(err.message ?: "推送参数无效")
                        return
                    }
                writeHttp(socket, 200, "text/plain; charset=utf-8", "OK")
                stop()
                onReceived(parsed)
                return
            }

            writeHttp(socket, 405, "text/plain; charset=utf-8", "Method Not Allowed")
        } catch (e: Exception) {
            Log.w(TAG, "LAN pairing request error: ${e.message}")
            runCatching { writeHttp(socket, 500, "text/plain; charset=utf-8", "Error") }
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun writeHttp(socket: Socket, code: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val statusText = when (code) {
            200 -> "OK"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            else -> "Error"
        }
        val headers = buildString {
            append("HTTP/1.1 $code $statusText\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }.toByteArray(Charsets.US_ASCII)
        socket.getOutputStream().apply {
            write(headers)
            write(bytes)
            flush()
        }
    }

    private fun parsePin(query: String): String? {
        for (pair in query.split('&')) {
            val idx = pair.indexOf('=')
            if (idx > 0 && pair.substring(0, idx) == "pin") {
                return pair.substring(idx + 1)
            }
        }
        return null
    }

    private fun generatePin(): String {
        val rng = SecureRandom()
        return (0 until 6).joinToString("") { rng.nextInt(10).toString() }
    }

    private fun detectLanIpv4(): String {
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val host = addr.hostAddress.orEmpty()
                        if (host.isNotBlank()) return host
                    }
                }
            }
        }
        return "127.0.0.1"
    }

    private fun buildMobileHtml(pin: String): String = """
<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>RW Player TV 扫码配对</title>
  <style>
    body { font-family: system-ui, -apple-system, sans-serif; max-width: 520px; margin: 24px auto; padding: 0 16px; background: #11131B; color: #E1E2ED; }
    h2 { font-size: 20px; margin-bottom: 14px; }
    label { display: block; font-size: 13px; color: #C3C6D7; margin-top: 10px; }
    input, select, button { width: 100%; padding: 11px 12px; margin: 6px 0 6px; border-radius: 10px; border: 1px solid rgba(255,255,255,0.14); background: #191B23; color: #E1E2ED; box-sizing: border-box; font-size: 15px; }
    button { background: #2563EB; border: none; font-weight: 600; cursor: pointer; margin-top: 14px; color: #fff; }
    #status { margin-top: 12px; font-size: 14px; color: #6EE7B7; }
  </style>
</head>
<body>
  <h2>推送 OpenList 配置到电视</h2>
  <label>协议模式</label>
  <select id="mode"><option value="openlist_api">OpenList 原生 API（推荐）</option><option value="webdav">WebDAV 302</option></select>
  <label>服务器地址</label><input id="baseUrl" placeholder="https://your-openlist.example" value="https://" />
  <label>用户名（可选）</label><input id="user" />
  <label>密码（可选）</label><input id="pass" type="password" />
  <label>Token（可选）</label><input id="token" />
  <label>片库索引 JSON 地址（可选）</label><input id="catalogUrl" placeholder="留空则自动发现" />
  <label>音乐目录</label><input id="musicRoot" value="/音乐" />
  <button onclick="send()">发送到电视</button>
  <p id="status"></p>
  <script>
    async function send() {
      const st = document.getElementById('status');
      st.style.color = '#C3C6D7';
      st.innerText = '正在发送...';
      const payload = {
        mode: document.getElementById('mode').value,
        base_url: document.getElementById('baseUrl').value.trim(),
        username: document.getElementById('user').value.trim(),
        password: document.getElementById('pass').value,
        token: document.getElementById('token').value.trim(),
        catalog_url: document.getElementById('catalogUrl').value.trim(),
        music_root_path: document.getElementById('musicRoot').value.trim() || '/音乐',
        root_path: '/'
      };
      try {
        const resp = await fetch('/pair?pin=$pin', { method: 'POST', headers: {'Content-Type':'application/json'}, body: JSON.stringify(payload) });
        if (resp.ok) {
          st.style.color = '#6EE7B7';
          st.innerText = '已成功推送到电视！电视端正在自动连接。';
        } else {
          st.style.color = '#FFB4AB';
          st.innerText = '发送失败: ' + await resp.text();
        }
      } catch (e) {
        st.style.color = '#FFB4AB';
        st.innerText = '网络错误: ' + e;
      }
    }
  </script>
</body>
</html>
""".trimIndent()
}
