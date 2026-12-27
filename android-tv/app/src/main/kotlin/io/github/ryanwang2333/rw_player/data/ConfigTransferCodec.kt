package io.github.ryanwang2333.rw_player.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 100% 互通 Windows 桌面端 `app/lib/core/crypto_store.dart` 的离线加密配置编解码器：
 * - 链路：`JSON -> zlib -> PBKDF2-HMAC-SHA256 (100,000 次, 16B salt, 256bit) -> AES-256-GCM -> Base64Url`
 * - 布局：`[salt(16)] + [nonce(12)] + [mac(16)] + [ciphertext]`
 * - URI：`rwplayer://import?v=2&d=<encoded>`（导入兼容旧版 `v=1` 的 `sources.first`）
 */
object ConfigTransferCodec {
    private const val PBKDF2_ITERATIONS = 100_000
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val MAC_BYTES = 16
    private const val KEY_BITS = 256

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    data class ImportedConfigBundle(
        val settings: AppSettings,
        val catalogUrl: String = "",
        val catalogToken: String = "",
    )

    fun exportConnectionBundle(
        settings: AppSettings,
        passphrase: String,
    ): String {
        val cleanPass = passphrase.trim()
        require(cleanPass.length >= 4) { "加密口令至少需要 4 位字符" }
        val norm = settings.normalized()
        require(AppSettings.isValidServerUrl(norm.baseUrl)) { "请先填写有效的服务器地址" }

        val connObj = buildJsonObject {
            put("id", JsonPrimitive("default"))
            put("name", JsonPrimitive("OpenList"))
            put("mode", JsonPrimitive(norm.mode))
            put("base_url", JsonPrimitive(norm.baseUrl))
            if (norm.token.isNotBlank()) put("token", JsonPrimitive(norm.token))
            if (norm.username.isNotBlank()) put("username", JsonPrimitive(norm.username))
            if (norm.password.isNotEmpty()) put("password", JsonPrimitive(norm.password))
            put("root_path", JsonPrimitive(norm.rootPath))
            norm.bypassSystemProxy?.let { put("bypass_system_proxy", JsonPrimitive(it)) }
        }
        val payloadObj = buildJsonObject {
            put("v", JsonPrimitive(2))
            put("connection", connObj)
            if (norm.catalogUrl.isNotBlank()) put("catalog_url", JsonPrimitive(norm.catalogUrl))
            if (norm.catalogToken.isNotBlank()) put("catalog_token", JsonPrimitive(norm.catalogToken))
        }

        val compressed = zlibCompress(payloadObj.toString().toByteArray(Charsets.UTF_8))
        val rng = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { rng.nextBytes(it) }
        val nonce = ByteArray(NONCE_BYTES).also { rng.nextBytes(it) }
        val key = deriveAesKey(cleanPass, salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(MAC_BYTES * 8, nonce))
        val encryptedWithTag = cipher.doFinal(compressed)
        val cipherLen = encryptedWithTag.size - MAC_BYTES
        val cipherText = encryptedWithTag.copyOfRange(0, cipherLen)
        val macBytes = encryptedWithTag.copyOfRange(cipherLen, encryptedWithTag.size)

        // 与 Dart CryptoStore 精确一致：[salt(16)] + [nonce(12)] + [mac(16)] + [ciphertext]
        val packed = ByteArray(SALT_BYTES + NONCE_BYTES + MAC_BYTES + cipherText.size)
        System.arraycopy(salt, 0, packed, 0, SALT_BYTES)
        System.arraycopy(nonce, 0, packed, SALT_BYTES, NONCE_BYTES)
        System.arraycopy(macBytes, 0, packed, SALT_BYTES + NONCE_BYTES, MAC_BYTES)
        System.arraycopy(cipherText, 0, packed, SALT_BYTES + NONCE_BYTES + MAC_BYTES, cipherText.size)

        val b64 = encodeBase64Url(packed)
        return "rwplayer://import?v=2&d=${URLEncoder.encode(b64, "UTF-8")}"
    }

    fun importConnectionBundle(
        bundleUri: String,
        passphrase: String,
        baseSettings: AppSettings = AppSettings(),
    ): ImportedConfigBundle {
        val trimmed = bundleUri.trim()
        val uri = runCatching { URI(trimmed) }.getOrElse {
            throw IllegalArgumentException("配置码格式无效")
        }
        if (!uri.scheme.equals("rwplayer", ignoreCase = true) ||
            !uri.host.equals("import", ignoreCase = true)
        ) {
            throw IllegalArgumentException("不是有效的 RW Player 配置码（需以 rwplayer://import 开头）")
        }

        val dataParam = parseQueryParam(uri.rawQuery.orEmpty(), "d")
            ?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("配置码缺少加密数据字段")

        val raw = runCatching { decodeBase64UrlFlexible(dataParam) }.getOrElse {
            throw IllegalArgumentException("配置码 Base64 解码失败")
        }

        val headerLen = SALT_BYTES + NONCE_BYTES + MAC_BYTES
        if (raw.size <= headerLen) {
            throw IllegalArgumentException("配置码内容已损坏")
        }

        val salt = raw.copyOfRange(0, SALT_BYTES)
        val nonce = raw.copyOfRange(SALT_BYTES, SALT_BYTES + NONCE_BYTES)
        val macBytes = raw.copyOfRange(SALT_BYTES + NONCE_BYTES, headerLen)
        val cipherText = raw.copyOfRange(headerLen, raw.size)

        // Java GCM 要求输入 [ciphertext + tag]
        val javaCipherInput = ByteArray(cipherText.size + MAC_BYTES)
        System.arraycopy(cipherText, 0, javaCipherInput, 0, cipherText.size)
        System.arraycopy(macBytes, 0, javaCipherInput, cipherText.size, MAC_BYTES)

        val key = deriveAesKey(passphrase.trim(), salt)
        val compressed = runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(MAC_BYTES * 8, nonce))
            cipher.doFinal(javaCipherInput)
        }.getOrElse {
            throw IllegalArgumentException("解密失败：口令错误或配置码已损坏")
        }

        val jsonText = String(zlibDecompress(compressed), Charsets.UTF_8)
        val root = json.parseToJsonElement(jsonText).jsonObject
        val catalogUrl = root["catalog_url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val catalogToken = root["catalog_token"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

        val connObj: JsonObject = (root["connection"] as? JsonObject)
            ?: ((root["sources"] as? JsonArray)?.firstOrNull() as? JsonObject)
            ?: throw IllegalArgumentException("配置码中未包含有效的 OpenList 连接信息")

        val mode = if (connObj["mode"]?.jsonPrimitive?.contentOrNull == AppSettings.MODE_WEBDAV) {
            AppSettings.MODE_WEBDAV
        } else {
            AppSettings.MODE_OPENLIST_API
        }
        val baseUrl = connObj["base_url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val token = connObj["token"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val username = connObj["username"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val password = connObj["password"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val rootPath = connObj["root_path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            .ifEmpty { AppSettings.DEFAULT_ROOT_PATH }
        val bypassProxy = connObj["bypass_system_proxy"]?.jsonPrimitive?.booleanOrNull

        val merged = baseSettings.copy(
            baseUrl = baseUrl,
            mode = mode,
            username = username,
            password = password,
            token = token,
            rootPath = rootPath,
            bypassSystemProxy = bypassProxy,
            catalogUrl = catalogUrl.ifEmpty { baseSettings.catalogUrl },
            catalogToken = catalogToken.ifEmpty { baseSettings.catalogToken },
        ).normalized()

        return ImportedConfigBundle(
            settings = merged,
            catalogUrl = catalogUrl,
            catalogToken = catalogToken,
        )
    }

    private fun deriveAesKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_BITS)
        val rawKey = factory.generateSecret(spec).encoded
        return SecretKeySpec(rawKey, "AES")
    }

    private fun zlibCompress(input: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(input)
        deflater.finish()
        val out = ByteArrayOutputStream(input.size)
        val buf = ByteArray(4096)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) out.write(buf, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }

    private fun zlibDecompress(input: ByteArray): ByteArray {
        val inflater = Inflater()
        inflater.setInput(input)
        val out = ByteArrayOutputStream(input.size * 2)
        val buf = ByteArray(4096)
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n == 0) {
                if (inflater.needsInput() || inflater.needsDictionary()) break
            } else {
                out.write(buf, 0, n)
            }
        }
        inflater.end()
        return out.toByteArray()
    }

    private fun parseQueryParam(rawQuery: String, key: String): String? {
        if (rawQuery.isEmpty()) return null
        for (pair in rawQuery.split('&')) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
            if (k == key) {
                return URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
            }
        }
        return null
    }

    private fun encodeBase64Url(bytes: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val out = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i++].toInt() and 0xFF
            val hasB1 = i < bytes.size
            val b1 = if (hasB1) bytes[i++].toInt() and 0xFF else 0
            val hasB2 = i < bytes.size
            val b2 = if (hasB2) bytes[i++].toInt() and 0xFF else 0

            val triple = (b0 shl 16) or (b1 shl 8) or b2
            out.append(alphabet[(triple ushr 18) and 0x3F])
            out.append(alphabet[(triple ushr 12) and 0x3F])
            out.append(if (hasB1) alphabet[(triple ushr 6) and 0x3F] else '=')
            out.append(if (hasB2) alphabet[triple and 0x3F] else '=')
        }
        return out.toString()
    }

    private fun decodeBase64UrlFlexible(raw: String): ByteArray {
        val clean = raw.trim().replace('-', '+').replace('_', '/').filterNot { it.isWhitespace() }
        require(clean.isNotEmpty()) { "Empty Base64 input" }
        val table = IntArray(128) { -1 }
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        for (idx in chars.indices) table[chars[idx].code] = idx

        val out = ByteArrayOutputStream((clean.length * 3) / 4)
        var buffer = 0
        var bits = 0
        for (ch in clean) {
            if (ch == '=') break
            val code = ch.code
            val val6 = if (code in 0..127) table[code] else -1
            require(val6 >= 0) { "Invalid Base64 char: $ch" }
            buffer = (buffer shl 6) or val6
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((buffer ushr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }
}
