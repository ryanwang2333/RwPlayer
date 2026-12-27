package io.github.ryanwang2333.rw_player.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import io.github.ryanwang2333.rw_player.player.AfrController
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 与桌面端 `LocalAppState` / `OpenListSource` 1:1 对齐的原生配置模型。
 */
@Serializable
data class AppSettings(
    @SerialName("base_url")
    val baseUrl: String = "",
    @SerialName("mode")
    val mode: String = MODE_OPENLIST_API,
    @SerialName("username")
    val username: String = "",
    @SerialName("password")
    val password: String = "",
    @SerialName("token")
    val token: String = "",
    @SerialName("root_path")
    val rootPath: String = DEFAULT_ROOT_PATH,
    @SerialName("catalog_url")
    val catalogUrl: String = "",
    @SerialName("catalog_token")
    val catalogToken: String = "",
    @SerialName("music_root_path")
    val musicRootPath: String = DEFAULT_MUSIC_ROOT_PATH,
    @SerialName("bypass_system_proxy")
    val bypassSystemProxy: Boolean? = null,
    @SerialName("afr_mode")
    val afrMode: String = AfrController.MODE_SEAMLESS,
    @SerialName("hdr_mode")
    val hdrMode: String = "auto",
    @SerialName("external_player_package")
    val externalPlayerPackage: String = "",
    @SerialName("preferred_audio_lang")
    val preferredAudioLang: String = "auto",
    @SerialName("preferred_subtitle_lang")
    val preferredSubtitleLang: String = "zh",
    @SerialName("subtitle_scale")
    val subtitleScale: Float = 1.0f,
    @SerialName("auto_play_next_episode")
    val autoPlayNextEpisode: Boolean = true,
    @SerialName("aspect_ratio_mode")
    val aspectRatioMode: String = "fit",
    @SerialName("cache_tier_override")
    val cacheTierOverride: String = CACHE_TIER_AUTO,
) {
    companion object {
        const val MODE_OPENLIST_API = "openlist_api"
        const val MODE_WEBDAV = "webdav"
        const val DEFAULT_ROOT_PATH = "/"
        const val DEFAULT_MUSIC_ROOT_PATH = "/音乐"
        const val DEFAULT_SERVER_PREFIX = "https://"

        const val CACHE_TIER_AUTO = "auto"
        const val CACHE_TIER_LOW = "low"
        const val CACHE_TIER_STANDARD = "standard"
        const val CACHE_TIER_HIGH = "high"

        fun normalizeCacheTierOverride(raw: String): String = when (raw.trim().lowercase()) {
            CACHE_TIER_LOW -> CACHE_TIER_LOW
            CACHE_TIER_STANDARD -> CACHE_TIER_STANDARD
            CACHE_TIER_HIGH -> CACHE_TIER_HIGH
            else -> CACHE_TIER_AUTO
        }

        fun resolveEffectiveMemoryTier(probedTier: String, override: String): String {
            val normOverride = normalizeCacheTierOverride(override)
            if (normOverride != CACHE_TIER_AUTO) return normOverride
            return when (probedTier.trim().lowercase()) {
                CACHE_TIER_LOW -> CACHE_TIER_LOW
                CACHE_TIER_HIGH -> CACHE_TIER_HIGH
                else -> CACHE_TIER_STANDARD
            }
        }

        /** 纯 JVM 可测：校验非空且不是未填完的裸 `https://` / `http://`。 */
        fun isValidServerUrl(rawUrl: String): Boolean {
            val trimmed = rawUrl.trim().trimEnd('/')
            if (trimmed.isEmpty()) return false
            val lower = trimmed.lowercase()
            if (lower == "https://" || lower == "http://" || lower == "https:" || lower == "http:") {
                return false
            }
            if (!lower.startsWith("https://") && !lower.startsWith("http://")) return false
            val afterScheme = trimmed.substringAfter("://")
            return afterScheme.isNotBlank() && !afterScheme.startsWith('/')
        }

        /** 表单初始显示值：未配置时预填可编辑的 `https://`。 */
        fun initialServerUrlInput(savedBaseUrl: String): String =
            savedBaseUrl.trim().ifEmpty { DEFAULT_SERVER_PREFIX }

        /** 与桌面端 `LocalAppState.normalizePath` 一致。 */
        fun normalizePath(rawPath: String): String {
            var p = rawPath.trim().replace('\\', '/')
            if (p.isEmpty()) return "/"
            val sepIdx = p.indexOf("::")
            if (sepIdx >= 0) {
                p = p.substring(sepIdx + 2)
            }
            p = p.replace(Regex("/+"), "/")
            if (!p.startsWith('/')) p = "/$p"
            if (p.length > 1 && p.endsWith('/')) {
                p = p.substring(0, p.length - 1)
            }
            return p
        }

        fun normalizeBaseUrl(rawUrl: String): String =
            rawUrl.trim().trimEnd('/')
    }

    val isConfigured: Boolean
        get() = baseUrl.trim().isNotEmpty()

    val canLoginOpenList: Boolean
        get() = mode != MODE_WEBDAV &&
            baseUrl.trim().isNotEmpty() &&
            username.trim().isNotEmpty() &&
            password.isNotEmpty()

    fun normalized(): AppSettings = copy(
        baseUrl = normalizeBaseUrl(baseUrl),
        username = username.trim(),
        token = token.trim(),
        rootPath = normalizePath(rootPath.ifBlank { DEFAULT_ROOT_PATH }),
        catalogUrl = catalogUrl.trim(),
        catalogToken = catalogToken.trim(),
        musicRootPath = normalizePath(musicRootPath.ifBlank { DEFAULT_MUSIC_ROOT_PATH }),
        afrMode = when (afrMode.trim().lowercase()) {
            AfrController.MODE_FORCE -> AfrController.MODE_FORCE
            AfrController.MODE_OFF -> AfrController.MODE_OFF
            else -> AfrController.MODE_SEAMLESS
        },
        hdrMode = if (hdrMode.trim().lowercase() == "hdr10_only") "hdr10_only" else "auto",
        externalPlayerPackage = externalPlayerPackage.trim(),
        preferredAudioLang = when (preferredAudioLang.trim().lowercase()) {
            "zh", "en", "ja" -> preferredAudioLang.trim().lowercase()
            else -> "auto"
        },
        preferredSubtitleLang = when (preferredSubtitleLang.trim().lowercase()) {
            "zh", "en", "ja", "auto", "off" -> preferredSubtitleLang.trim().lowercase()
            else -> "zh"
        },
        subtitleScale = when {
            subtitleScale <= 0.92f -> 0.85f
            subtitleScale <= 1.1f -> 1.0f
            subtitleScale <= 1.3f -> 1.2f
            else -> 1.4f
        },
        aspectRatioMode = when (aspectRatioMode.trim().lowercase()) {
            "16:9", "4:3", "21:9", "zoom" -> aspectRatioMode.trim().lowercase()
            else -> "fit"
        },
        cacheTierOverride = normalizeCacheTierOverride(cacheTierOverride),
    )
}

/**
 * 基于 Android Keystore（AES-256-GCM）的安全配置仓库。
 * 密码与 JWT Token 全量加密存储，严禁以明文落盘。
 */
class SettingsRepository(context: Context) {
    companion object {
        private const val TAG = "SettingsRepository"
        private const val PREFS_NAME = "rwplayer_tv_vault"
        private const val KEY_PAYLOAD = "encrypted_settings_v1"
        private const val KEY_ALIAS = "rwplayer_tv_aes_gcm_v1"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LEN_BYTES = 12
        private const val GCM_TAG_BITS = 128

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            isLenient = true
        }
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): AppSettings {
        val encoded = prefs.getString(KEY_PAYLOAD, null)?.takeIf { it.isNotBlank() }
            ?: return AppSettings()
        return runCatching {
            val raw = Base64.decode(encoded, Base64.NO_WRAP)
            if (raw.size <= IV_LEN_BYTES) return AppSettings()
            val iv = raw.copyOfRange(0, IV_LEN_BYTES)
            val cipherText = raw.copyOfRange(IV_LEN_BYTES, raw.size)
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            }
            val plain = String(cipher.doFinal(cipherText), Charsets.UTF_8)
            json.decodeFromString<AppSettings>(plain).normalized()
        }.getOrElse { err ->
            Log.w(TAG, "Failed to decrypt settings, returning defaults: ${err.message}")
            AppSettings()
        }
    }

    fun save(settings: AppSettings): Result<AppSettings> = runCatching {
        val norm = settings.normalized()
        val plainBytes = json.encodeToString(norm).toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        }
        val iv = cipher.iv
        val cipherText = cipher.doFinal(plainBytes)
        val combined = ByteArray(iv.size + cipherText.size).apply {
            System.arraycopy(iv, 0, this, 0, iv.size)
            System.arraycopy(cipherText, 0, this, iv.size, cipherText.size)
        }
        val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)
        prefs.edit().putString(KEY_PAYLOAD, encoded).apply()
        norm
    }

    fun clear() {
        prefs.edit().remove(KEY_PAYLOAD).apply()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
