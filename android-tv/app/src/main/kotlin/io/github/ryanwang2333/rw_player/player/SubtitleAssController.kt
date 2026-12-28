package io.github.ryanwang2333.rw_player.player

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorsFactory
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.AssHandlerConfig
import io.github.peerless2012.ass.media.extractor.AssMatroskaExtractor
import io.github.peerless2012.ass.media.kt.withAssMkvSupport
import io.github.peerless2012.ass.media.kt.withAssSupport
import io.github.peerless2012.ass.media.parser.AssSubtitleParserFactory
import io.github.peerless2012.ass.media.type.AssRenderType
import io.github.peerless2012.ass.media.widget.AssSubtitleView
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 基于 `ass-media:0.5.1`（libass）的 ASS 特效字幕控制器。
 * - 强制使用 `AssRenderType.OVERLAY_CANVAS` 独立叠层渲染，避免破坏底层 4K HDR / Dolby Vision 硬件图层；
 * - 缓存上限随 `memoryTier` 联动：`low = 20 MB`、`standard = 24 MB`、`high = 32 MB`；
 * - 渲染像素上限设为 1080p（`1920 * 1080`）；
 * - 三级 CJK 字体回退：MKV 内嵌附件 → `<filesDir>/fonts` 私有兜底目录 → `/system/fonts` & `/product/fonts`；
 * - **全链路熔断保护**：任何阶段（初始化、View 创建、Renderer 工厂、Extractor 打开 MKV、attachPlayer、字体加载）
 *   发生异常或 `LinkageError` 时，记录日志并自动安全降级为纯 Media3 标准播放，绝不允许拖垮 `PlayerActivity`。
 */
@OptIn(UnstableApi::class)
class SubtitleAssController(
    memoryTier: String = "standard",
    private val forceStandardMode: Boolean = false,
) {
    companion object {
        private const val TAG = "SubtitleAssController"
        private const val DEFAULT_GLYPH_SIZE = 10_000
        private const val LOW_CACHE_MB = 20
        private const val STD_CACHE_MB = 24
        private const val HIGH_CACHE_MB = 32
        private const val MAX_RENDER_PIXELS_1080P = 1920 * 1080
        private const val MAX_FALLBACK_FONT_BYTES_LOW = 48L * 1024L * 1024L
        private const val MAX_FALLBACK_FONT_BYTES = 64L * 1024L * 1024L

        private val SYSTEM_FONT_DIRS = listOf(
            File("/system/fonts"),
            File("/product/fonts"),
            File("/system_ext/fonts"),
            File("/vendor/fonts"),
        )

        private val PREFERRED_CJK_FONT_PATTERNS = listOf(
            "notosanscjksc",
            "notosanssc",
            "sourcehansans",
            "notosanscjk",
            "harmonyos_sans_sc",
            "misans",
            "droidsansfallbackfull",
            "droidsansfallback",
            "notoserifcjk",
            "notosanstc",
            "wqy",
            "pingfang",
        )

        @Volatile
        private var cachedSystemFonts: List<Pair<String, ByteArray>>? = null

        private val BUILTIN_ASS_FONT_MIMES = setOf(
            "font/ttf",
            "font/otf",
            "font/sfnt",
            "font/woff",
            "font/woff2",
            "application/font-sfnt",
            "application/font-woff",
            "application/x-truetype-font",
            "application/vnd.ms-opentype",
            "application/x-font-ttf",
        )

        private val EXTRA_FONT_EXTENSIONS = listOf(".ttf", ".otf", ".ttc", ".woff", ".woff2")

        private val EXTRA_FONT_MIMES = setOf(
            "application/x-font-opentype",
            "application/font-ttf",
            "font/collection",
            "application/x-font-truetype",
        )

        val LOCAL_PROXY_HTTP_HEADERS: Map<String, String> = mapOf(
            // 本地回环代理禁用 HTTP/1.1 Keep-Alive，规避 Android DefaultHttpDataSource
            // 在自动连播切集或 MKV 尾寻址时复用半开 socket 抛出无 message 的 EOFException。
            "Connection" to "close",
        )

        /**
         * 判断 MKV 附件是否为 `ass-media:0.5.1` 内置白名单漏掉的字体文件
         * （含大写 MIME、缺失 MIME 与 `application/octet-stream` + 字体后缀）。
         */
        fun isExtraFontAttachment(fileName: String?, mimeType: String?): Boolean {
            val rawMime = mimeType?.trim().orEmpty()
            if (rawMime in BUILTIN_ASS_FONT_MIMES) return false
            val lowerMime = rawMime.lowercase(Locale.US)
            if (lowerMime in BUILTIN_ASS_FONT_MIMES || lowerMime in EXTRA_FONT_MIMES) return true
            val lowerName = fileName?.trim()?.lowercase(Locale.US).orEmpty()
            if (lowerName.isNotEmpty() && EXTRA_FONT_EXTENSIONS.any { lowerName.endsWith(it) }) {
                if (lowerMime.isEmpty() || lowerMime == "application/octet-stream" || lowerMime.startsWith("font/")) {
                    return true
                }
            }
            return false
        }

        /**
         * 在应用启动期后台预热系统 CJK 字体缓存，确保打开播放器时零 I/O 且早于 `createTrack()` 注册。
         */
        fun prewarmSystemFontsAsync(memoryTier: String = "standard") {
            if (cachedSystemFonts != null) return
            val limitBytes = if (memoryTier.trim().lowercase(Locale.US) == "low") {
                MAX_FALLBACK_FONT_BYTES_LOW
            } else {
                MAX_FALLBACK_FONT_BYTES
            }
            Thread(
                {
                    if (cachedSystemFonts != null) return@Thread
                    runCatching {
                        val loaded = findBestSystemCjkFonts(limitBytes, maxCount = 2).mapNotNull { f ->
                            runCatching {
                                val bytes = f.readBytes()
                                if (bytes.isNotEmpty()) f.name to bytes else null
                            }.getOrNull()
                        }
                        if (loaded.isNotEmpty()) {
                            cachedSystemFonts = loaded
                        }
                    }.onFailure { err ->
                        Log.w(TAG, "prewarmSystemFontsAsync ignored: ${err.message}")
                    }
                },
                "rw-ass-font-prewarm",
            ).apply {
                isDaemon = true
                start()
            }
        }

        private fun findBestSystemCjkFonts(maxBytes: Long, maxCount: Int = 2): List<File> {
            val candidates = mutableListOf<File>()
            for (dir in SYSTEM_FONT_DIRS) {
                if (!dir.isDirectory) continue
                val files = runCatching { dir.listFiles() }.getOrNull() ?: continue
                for (f in files) {
                    if (!f.isFile || !f.canRead()) continue
                    val lower = f.name.lowercase(Locale.US)
                    if (!lower.endsWith(".ttf") && !lower.endsWith(".otf") && !lower.endsWith(".ttc")) continue
                    if (f.length() !in 1..maxBytes) continue
                    if (PREFERRED_CJK_FONT_PATTERNS.any { lower.contains(it) }) {
                        candidates.add(f)
                    }
                }
            }
            return candidates
                .distinctBy { it.name.lowercase(Locale.US) }
                .sortedBy { f ->
                    val lower = f.name.lowercase(Locale.US)
                    val idx = PREFERRED_CJK_FONT_PATTERNS.indexOfFirst { lower.contains(it) }
                    if (idx >= 0) idx else Int.MAX_VALUE
                }
                .take(maxCount)
        }

        fun resolvePreferredRenderType(sdkInt: Int = Build.VERSION.SDK_INT): AssRenderType =
            if (sdkInt >= Build.VERSION_CODES.Q) {
                AssRenderType.OVERLAY_OPEN_GL
            } else {
                AssRenderType.OVERLAY_CANVAS
            }

        fun cacheSizeMbForTier(memoryTier: String): Int = when (memoryTier.lowercase()) {
            "low" -> LOW_CACHE_MB
            "high" -> HIGH_CACHE_MB
            else -> STD_CACHE_MB
        }
    }

    val cacheSizeMb: Int = cacheSizeMbForTier(memoryTier)

    private val maxFallbackFontBytes: Long =
        if (memoryTier.trim().lowercase() == "low") MAX_FALLBACK_FONT_BYTES_LOW else MAX_FALLBACK_FONT_BYTES

    private val assDisabled = AtomicBoolean(false)
    private val released = AtomicBoolean(false)
    private val handlerLock = Any()

    @Volatile
    var lastDegradeReason: String? = null
        private set

    val isDegraded: Boolean
        get() = assDisabled.get()

    private var assHandler: AssHandler? = null
    private var subtitleParserFactory: AssSubtitleParserFactory? = null
    private var activeRenderType: AssRenderType = resolvePreferredRenderType()

    val activePipelineLabel: String
        get() = when {
            assDisabled.get() || assHandler == null -> "标准(SubtitleView)"
            activeRenderType == AssRenderType.OVERLAY_OPEN_GL -> "ASS(OpenGL)"
            else -> "ASS(Canvas)"
        }

    init {
        if (forceStandardMode) {
            assDisabled.set(true)
            lastDegradeReason = "forced_standard_fallback"
        } else {
            runCatching {
                val chosenRenderType = resolvePreferredRenderType()
                activeRenderType = chosenRenderType
                val handler = AssHandler(
                    renderType = chosenRenderType,
                    config = AssHandlerConfig(
                        glyphSize = DEFAULT_GLYPH_SIZE,
                        cacheSize = cacheSizeMb,
                        maxRenderPixels = MAX_RENDER_PIXELS_1080P,
                    ),
                )
                assHandler = handler
                subtitleParserFactory = AssSubtitleParserFactory(handler)
            }.onFailure { err ->
                degrade("init", err)
            }
        }
    }

    private fun degrade(stage: String, error: Throwable) {
        val summary = "${error.javaClass.simpleName}: ${error.message.orEmpty()}"
        if (assDisabled.compareAndSet(false, true)) {
            lastDegradeReason = "[$stage] $summary"
            Log.e(TAG, "ASS subtitle degraded at stage=$stage: $summary", error)
        } else {
            Log.w(TAG, "ASS subtitle error after degrade at stage=$stage: $summary")
        }
    }

    /**
     * 构造带 Jellyfin FFmpeg 扩展音频软解（`EXTENSION_RENDERER_MODE_ON`，严禁 `PREFER`）
     * 与可选 `ass-media` 支持的 `RenderersFactory`（失败自动降级纯 Media3）。
     */
    fun createRenderersFactory(
        context: Context,
        hdr10Only: Boolean = false,
    ): RenderersFactory {
        val base = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)

        if (hdr10Only) {
            runCatching {
                base.setMediaCodecSelector(
                    MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
                        if (mimeType.equals(MimeTypes.VIDEO_DOLBY_VISION, ignoreCase = true)) {
                            emptyList()
                        } else {
                            MediaCodecSelector.DEFAULT.getDecoderInfos(
                                mimeType,
                                requiresSecureDecoder,
                                requiresTunnelingDecoder,
                            )
                        }
                    },
                )
            }.onFailure { err ->
                Log.w(TAG, "HDR10-only MediaCodecSelector failed: ${err.message}", err)
            }
        }

        val handler = assHandler
        if (assDisabled.get() || handler == null) {
            return base
        }

        val assFactory = runCatching {
            base.withAssSupport(handler)
        }.onFailure { err ->
            degrade("withAssSupport", err)
        }.getOrNull() ?: return base

        return RenderersFactory { eventHandler, videoListener, audioListener, textOutput, metadataOutput ->
            if (assDisabled.get()) {
                base.createRenderers(eventHandler, videoListener, audioListener, textOutput, metadataOutput)
            } else {
                runCatching {
                    assFactory.createRenderers(
                        eventHandler,
                        videoListener,
                        audioListener,
                        textOutput,
                        metadataOutput,
                    )
                }.getOrElse { err ->
                    degrade("createRenderers", err)
                    base.createRenderers(eventHandler, videoListener, audioListener, textOutput, metadataOutput)
                }
            }
        }
    }

    /**
     * 构造带 `AssMatroskaExtractor` 的 `MediaSource.Factory`；
     * 若 `createExtractors()` 时因反射/Media3 版本差异失败，立即降级回标准 `DefaultExtractorsFactory`。
     */
    fun createMediaSourceFactory(context: Context): MediaSource.Factory {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent("RwPlayer-TV/Media3")
            .setDefaultRequestProperties(LOCAL_PROXY_HTTP_HEADERS)
        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
        val fallbackExtractors = DefaultExtractorsFactory()
        val handler = assHandler
        val parserFactory = subtitleParserFactory

        if (assDisabled.get() || handler == null || parserFactory == null) {
            return DefaultMediaSourceFactory(dataSourceFactory, fallbackExtractors)
        }

        val assExtractors = runCatching {
            val baseAssFactory = DefaultExtractorsFactory().withAssMkvSupport(parserFactory, handler)
            ExtractorsFactory {
                baseAssFactory.createExtractors().map { ext ->
                    if (ext.javaClass == AssMatroskaExtractor::class.java) {
                        RwAssMatroskaExtractor(parserFactory, handler)
                    } else {
                        ext
                    }
                }.toTypedArray()
            }
        }.onFailure { err ->
            degrade("withAssMkvSupport", err)
        }.getOrNull()

        val safeExtractorsFactory = if (assExtractors != null) {
            object : ExtractorsFactory {
                override fun createExtractors(): Array<Extractor> {
                    if (assDisabled.get()) {
                        return fallbackExtractors.createExtractors()
                    }
                    return runCatching {
                        assExtractors.createExtractors()
                    }.getOrElse { err ->
                        degrade("createExtractors", err)
                        fallbackExtractors.createExtractors()
                    }
                }

                override fun createExtractors(
                    uri: Uri,
                    responseHeaders: Map<String, List<String>>,
                ): Array<Extractor> {
                    if (assDisabled.get()) {
                        return fallbackExtractors.createExtractors(uri, responseHeaders)
                    }
                    return runCatching {
                        assExtractors.createExtractors(uri, responseHeaders)
                    }.getOrElse { err ->
                        degrade("createExtractors(uri)", err)
                        fallbackExtractors.createExtractors(uri, responseHeaders)
                    }
                }
            }
        } else {
            fallbackExtractors
        }

        val msFactory = DefaultMediaSourceFactory(dataSourceFactory, safeExtractorsFactory)
        if (!assDisabled.get()) {
            runCatching {
                msFactory.setSubtitleParserFactory(parserFactory)
            }.onFailure { err ->
                degrade("setSubtitleParserFactory", err)
            }
        }
        return msFactory
    }

    /**
     * 创建独立于视频 SurfaceView 之上的 ASS Canvas 叠层视图（失败返回透明占位 View）。
     */
    fun createSubtitleView(context: Context): View {
        val handler = assHandler
        if (assDisabled.get() || handler == null) {
            return View(context).apply { visibility = View.GONE }
        }
        return runCatching {
            AssSubtitleView(context, handler) as View
        }.getOrElse { err ->
            degrade("createSubtitleView", err)
            View(context).apply { visibility = View.GONE }
        }
    }

    fun attachPlayer(player: ExoPlayer) {
        val handler = assHandler ?: return
        if (released.get() || assDisabled.get()) return
        runCatching {
            handler.init(player)
        }.onFailure { err ->
            degrade("attachPlayer", err)
        }
    }

    /**
     * 补调 `AssRender.setStorageSize(width, height)`：
     * `ass-media:0.5.1` 的 `AssHandler.onVideoSizeChanged` 仅更新了字段而未同步 `render.setStorageSize`，
     * 导致字幕轨早于视频分辨率就绪时特效字幕错位。
     */
    fun syncVideoSize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        if (released.get() || assDisabled.get()) return
        val handler = assHandler ?: return
        runCatching<Unit> {
            handler.setVideoSize(width, height)
            val render = handler.javaClass.getMethod("getRender").invoke(handler)
            if (render != null) {
                render.javaClass
                    .getMethod("setStorageSize", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                    .invoke(render, width, height)
            }
        }.onFailure { err ->
            Log.w(TAG, "syncVideoSize($width x $height) ignored: ${err.message}")
        }
    }

    /**
     * 在后台线程异步加载私有兜底与系统 CJK 字体（不阻塞首帧起播，文件缺失或异常安全跳过）。
     * 已放宽至 48/64 MB 以完整兼容 Android TV 的 `NotoSansCJK-Regular.ttc`。
     */
    fun loadFallbackFontsAsync(context: Context) {
        if (released.get() || assDisabled.get() || assHandler == null) return
        val appContext = context.applicationContext
        val prewarmed = cachedSystemFonts
        if (prewarmed != null) {
            for ((name, bytes) in prewarmed) {
                addFontBytesSafely(name, bytes)
            }
            // 私有目录仍异步补充（通常为空）
            val privateFontsDir = File(appContext.filesDir, "fonts")
            if (!privateFontsDir.isDirectory) return
        }
        Thread(
            {
                if (released.get() || assDisabled.get()) return@Thread
                runCatching {
                    val privateFontsDir = File(appContext.filesDir, "fonts")
                    if (privateFontsDir.isDirectory) {
                        val privateFonts = privateFontsDir.listFiles()
                            ?.filter { isSupportedFontFile(it) && it.length() in 1..maxFallbackFontBytes }
                            ?.sortedBy { it.name.lowercase() }
                            .orEmpty()
                        for (file in privateFonts.take(2)) {
                            if (released.get() || assDisabled.get()) return@Thread
                            loadFontFileSafely(file)
                        }
                    }

                    if (cachedSystemFonts == null) {
                        val sysFonts = findBestSystemCjkFonts(maxFallbackFontBytes, maxCount = 2).mapNotNull { f ->
                            runCatching {
                                val bytes = f.readBytes()
                                if (bytes.isNotEmpty()) f.name to bytes else null
                            }.getOrNull()
                        }
                        if (sysFonts.isNotEmpty()) {
                            cachedSystemFonts = sysFonts
                            for ((name, bytes) in sysFonts) {
                                if (released.get() || assDisabled.get()) return@Thread
                                addFontBytesSafely(name, bytes)
                            }
                        }
                    }
                }.onFailure { err ->
                    degrade("loadFallbackFontsAsync", err)
                }
            },
            "rw-ass-font-loader",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun isSupportedFontFile(file: File): Boolean {
        if (!file.isFile || !file.canRead()) return false
        val name = file.name.lowercase()
        return name.endsWith(".ttf") || name.endsWith(".otf") || name.endsWith(".ttc")
    }

    private fun addFontBytesSafely(name: String, bytes: ByteArray) {
        if (bytes.isEmpty() || released.get() || assDisabled.get()) return
        runCatching {
            synchronized(handlerLock) {
                val handler = assHandler
                if (handler != null && !released.get() && !assDisabled.get()) {
                    handler.addFont(name, bytes)
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to register fallback font $name: ${err.message}")
        }
    }

    private fun loadFontFileSafely(file: File) {
        runCatching {
            if (released.get() || assDisabled.get()) return
            if (file.length() > maxFallbackFontBytes) return
            val bytes = file.readBytes()
            addFontBytesSafely(file.name, bytes)
        }.onFailure { err ->
            Log.w(TAG, "Failed to load fallback font ${file.name}: ${err.message}")
        }
    }

    fun release() {
        if (released.compareAndSet(false, true)) {
            val handler = synchronized(handlerLock) {
                val current = assHandler
                assHandler = null
                subtitleParserFactory = null
                current
            }
            if (handler != null) {
                runCatching {
                    handler.release()
                }.onFailure { err ->
                    Log.w(TAG, "ASS release error ignored: ${err.message}")
                }
            }
        }
    }
}

/**
 * 扩展 `AssMatroskaExtractor`：补齐 `ass-media:0.5.1` 漏掉的字体附件 MIME 类型
 * （大小写兼容、`application/x-font-opentype`、`application/font-ttf`、`font/collection`
 * 及 `application/octet-stream` + `.ttf/.otf/.ttc/.woff/.woff2` 后缀），避免内嵌中文字体被静默跳过。
 */
@OptIn(UnstableApi::class)
private class RwAssMatroskaExtractor(
    subtitleParserFactory: androidx.media3.extractor.text.SubtitleParser.Factory,
    private val assHandler: AssHandler,
) : AssMatroskaExtractor(subtitleParserFactory, assHandler, 0) {
    private var lastAttachmentName: String? = null
    private var lastAttachmentMime: String? = null

    override fun startMasterElement(id: Int, contentPosition: Long, contentSize: Long) {
        if (id == ID_ATTACHED_FILE) {
            lastAttachmentName = null
            lastAttachmentMime = null
        }
        super.startMasterElement(id, contentPosition, contentSize)
    }

    override fun endMasterElement(id: Int) {
        if (id == ID_ATTACHED_FILE) {
            lastAttachmentName = null
            lastAttachmentMime = null
        }
        super.endMasterElement(id)
    }

    override fun stringElement(id: Int, value: String) {
        when (id) {
            ID_FILE_NAME -> lastAttachmentName = value
            ID_FILE_MIME_TYPE -> lastAttachmentMime = value
        }
        super.stringElement(id, value)
    }

    override fun binaryElement(id: Int, contentSize: Int, input: ExtractorInput) {
        if (id == ID_FILE_DATA &&
            contentSize > 0 &&
            SubtitleAssController.isExtraFontAttachment(lastAttachmentName, lastAttachmentMime)
        ) {
            val data = ByteArray(contentSize)
            input.readFully(data, 0, contentSize)
            val fontName = lastAttachmentName?.takeIf { it.isNotBlank() } ?: "embedded_font.ttf"
            assHandler.addFont(fontName, data)
            return
        }
        super.binaryElement(id, contentSize, input)
    }
}
