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
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.AssHandlerConfig
import io.github.peerless2012.ass.media.extractor.AssMatroskaExtractor
import io.github.peerless2012.ass.media.kt.withAssSupport
import io.github.peerless2012.ass.media.parser.AssSubtitleParserFactory
import io.github.peerless2012.ass.media.type.AssRenderType
import io.github.peerless2012.ass.media.widget.AssSubtitleView
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 基于 `ass-media:0.6.0-rc01`（libass）的 ASS 特效字幕控制器。
 * - API ≥ 29 默认使用 `AssRenderType.OVERLAY_OPEN_GL`，API ≤ 28 保留 `OVERLAY_CANVAS`（均不破坏 HDR/DV 直通）；
 * - 缓存上限随有效 `memoryTier` 联动：`low = 64 MB`、`standard = 96 MB`、`high = 128 MB`；
 * - 渲染像素上限设为 1080p（`1920 * 1080`）；
 * - 三级 CJK 字体回退：MKV 内嵌附件（由 `0.6.0-rc01` 原生 `AssMatroskaExtractor` 缓冲读取并注册）
 *   → App 内置 `assets/fonts/NotoSansSC-Regular.otf`（SIL OFL 1.1）
 *   → `<filesDir>/fonts` 私有目录与系统 `/system/fonts`、`/product/fonts`、`/system_ext/fonts`、`/vendor/fonts`；
 * - **完整 `ExtractorsFactory` 转发**：透传 `createExtractors(uri, responseHeaders)`、
 *   `setSubtitleParserFactory(...)` 与 `experimentalSetTextTrackTranscodingEnabled(...)`；
 * - **全链路熔断保护与完整堆栈日志**：任何异常均记录 `Log.e` 完整堆栈并写入 `lastDegradeReason`，绝不静默吞错。
 */
@OptIn(UnstableApi::class)
class SubtitleAssController(
    memoryTier: String = "standard",
    private val forceStandardMode: Boolean = false,
) {
    companion object {
        private const val TAG = "SubtitleAssController"
        private const val DEFAULT_GLYPH_SIZE = 10_000
        private const val LOW_CACHE_MB = 64
        private const val STD_CACHE_MB = 96
        private const val HIGH_CACHE_MB = 128
        private const val MAX_RENDER_PIXELS_1080P = 1920 * 1080
        private const val MAX_FALLBACK_FONT_BYTES_LOW = 48L * 1024L * 1024L
        private const val MAX_FALLBACK_FONT_BYTES = 64L * 1024L * 1024L
        private const val BUNDLED_SC_FONT_ASSET = "fonts/NotoSansSC-Regular.otf"
        private const val BUNDLED_SC_FONT_NAME = "NotoSansSC-Regular.otf"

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
        private var cachedBundledFont: Pair<String, ByteArray>? = null

        @Volatile
        private var cachedSystemFonts: List<Pair<String, ByteArray>>? = null

        // 与 ass-media:0.6.0-rc01 AssMatroskaExtractor.fontMimeTypes 保持一致（用于内封字体统计与日志）
        private val KNOWN_ASS_FONT_MIMES = setOf(
            "font/collection",
            "font/ttf",
            "font/otf",
            "font/sfnt",
            "font/woff",
            "font/woff2",
            "application/font-sfnt",
            "application/font-woff",
            "application/x-truetype-font",
            "application/vnd.ms-opentype",
            "application/x-font",
            "application/x-font-ttf",
            "application/x-font-otf",
        )

        private val KNOWN_ASS_FONT_EXTENSIONS = listOf(".ttf", ".otf", ".ttc", ".otc", ".woff", ".woff2")

        val LOCAL_PROXY_HTTP_HEADERS: Map<String, String> = mapOf(
            // 本地回环代理禁用 HTTP/1.1 Keep-Alive，规避 Android DefaultHttpDataSource
            // 在自动连播切集或 MKV 尾寻址时复用半开 socket 抛出无 message 的 EOFException。
            "Connection" to "close",
        )

        /**
         * 判断 MKV 附件是否为字体文件（用于统计内封字体数量及扩展兜底判断）。
         */
        fun isFontAttachment(fileName: String?, mimeType: String?): Boolean {
            val lowerMime = mimeType?.trim()?.lowercase(Locale.US).orEmpty()
            if (lowerMime in KNOWN_ASS_FONT_MIMES) return true
            val lowerName = fileName?.trim()?.lowercase(Locale.US).orEmpty()
            if (lowerName.isNotEmpty() && KNOWN_ASS_FONT_EXTENSIONS.any { lowerName.endsWith(it) }) {
                if (lowerMime.isEmpty() || lowerMime == "application/octet-stream" || lowerMime.startsWith("font/")) {
                    return true
                }
            }
            return false
        }

        /**
         * 判断字幕轨是否为蓝光 PGS 图形字幕（兼容提取期转码为 `application/x-media3-cues`）。
         */
        fun isPgsSubtitleFormat(
            sampleMimeType: String?,
            codecs: String?,
        ): Boolean {
            val sample = sampleMimeType?.trim()?.lowercase(Locale.US).orEmpty()
            val codec = codecs?.trim()?.lowercase(Locale.US).orEmpty()
            if (sample == MimeTypes.APPLICATION_PGS || codec == MimeTypes.APPLICATION_PGS) return true
            return sample == MimeTypes.APPLICATION_MEDIA3_CUES && codec.contains("pgs")
        }

        /**
         * 判断字幕轨是否为 ASS/SSA（同时检查 `sampleMimeType` 与 `codecs`，兼容 Media3 提取期转码为
         * `application/x-media3-cues` 时真实 MIME 被移至 `codecs` 的情况）。
         */
        fun isAssSubtitleFormat(
            sampleMimeType: String?,
            codecs: String?,
            label: String? = null,
        ): Boolean {
            val sample = sampleMimeType?.trim()?.lowercase(Locale.US).orEmpty()
            val codec = codecs?.trim()?.lowercase(Locale.US).orEmpty()
            val name = label?.trim()?.lowercase(Locale.US).orEmpty()
            if (sample == MimeTypes.TEXT_SSA || sample.contains("ssa") || sample.contains("ass")) return true
            if (codec == MimeTypes.TEXT_SSA || codec.contains("ssa") || codec.contains("ass")) return true
            if (sample == MimeTypes.APPLICATION_MEDIA3_CUES && (codec.contains("ssa") || codec.contains("ass"))) {
                return true
            }
            if (name.endsWith(".ass") || name.endsWith(".ssa")) return true
            return false
        }

        /**
         * 在应用启动期后台预热内置 `NotoSansSC-Regular.otf` 与系统 CJK 字体缓存，
         * 确保打开播放器时零 I/O 且在 `createTrack()` 之前完成注册。
         */
        fun prewarmFontsAsync(context: Context, memoryTier: String = "standard") {
            val appContext = context.applicationContext
            if (cachedBundledFont != null && cachedSystemFonts != null) return
            val limitBytes = if (memoryTier.trim().lowercase(Locale.US) == "low") {
                MAX_FALLBACK_FONT_BYTES_LOW
            } else {
                MAX_FALLBACK_FONT_BYTES
            }
            Thread(
                {
                    if (cachedBundledFont == null) {
                        runCatching {
                            val bytes = appContext.assets.open(BUNDLED_SC_FONT_ASSET).use { it.readBytes() }
                            if (bytes.isNotEmpty()) {
                                cachedBundledFont = BUNDLED_SC_FONT_NAME to bytes
                                Log.i(TAG, "Prewarmed bundled font: $BUNDLED_SC_FONT_NAME (${bytes.size} bytes)")
                            }
                        }.onFailure { err ->
                            Log.e(TAG, "Failed to prewarm bundled font $BUNDLED_SC_FONT_ASSET", err)
                        }
                    }
                    if (cachedSystemFonts == null) {
                        runCatching {
                            val loaded = findBestSystemCjkFonts(limitBytes, maxCount = 2).mapNotNull { f ->
                                runCatching {
                                    val bytes = f.readBytes()
                                    if (bytes.isNotEmpty()) f.name to bytes else null
                                }.onFailure { err ->
                                    Log.w(TAG, "Failed reading system font ${f.absolutePath}: ${err.message}")
                                }.getOrNull()
                            }
                            if (loaded.isNotEmpty()) {
                                cachedSystemFonts = loaded
                                Log.i(TAG, "Prewarmed ${loaded.size} system CJK font(s): ${loaded.joinToString { it.first }}")
                            }
                        }.onFailure { err ->
                            Log.e(TAG, "prewarmFontsAsync system scan failed", err)
                        }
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

    private val embeddedFontsCount = AtomicInteger(0)
    private val bundledFontsCount = AtomicInteger(0)
    private val systemFontsCount = AtomicInteger(0)

    @Volatile
    var lastDegradeReason: String? = null
        private set

    val isDegraded: Boolean
        get() = assDisabled.get()

    private var assHandler: AssHandler? = null
    private var subtitleParserFactory: SubtitleParser.Factory? = null
    private var activeRenderType: AssRenderType = resolvePreferredRenderType()

    val activePipelineLabel: String
        get() = when {
            assDisabled.get() || assHandler == null -> "标准(SubtitleView)"
            activeRenderType == AssRenderType.OVERLAY_OPEN_GL -> "ASS(OpenGL)"
            else -> "ASS(Canvas)"
        }

    fun buildLibassStatsSummary(): String {
        val emb = embeddedFontsCount.get()
        val bun = bundledFontsCount.get()
        val sys = systemFontsCount.get()
        val degradeText = if (assDisabled.get()) {
            "是（${lastDegradeReason ?: "unknown"}）"
        } else {
            "否"
        }
        return "字体: 内封 $emb / 内置 $bun / 系统 $sys · 降级: $degradeText"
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
                subtitleParserFactory = RwSubtitleParserFactory.wrap(AssSubtitleParserFactory(handler))
                Log.i(
                    TAG,
                    "Initialized AssHandler (0.6.0-rc01): renderType=$chosenRenderType, " +
                        "glyphSize=$DEFAULT_GLYPH_SIZE, cacheSize=${cacheSizeMb}MB, maxRenderPixels=$MAX_RENDER_PIXELS_1080P",
                )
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
            Log.w(TAG, "ASS subtitle error after degrade at stage=$stage: $summary", error)
        }
    }

    /**
     * 构造带 Jellyfin FFmpeg 扩展音频软解（`EXTENSION_RENDERER_MODE_ON`，严禁 `PREFER`）
     * 与可选 `ass-media` 支持的 `RenderersFactory`（失败记录完整堆栈并自动降级纯 Media3）。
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
     * 构造完整转发的 `MediaSource.Factory`：
     * - 显式转发 `createExtractors(uri, responseHeaders)`、`setSubtitleParserFactory(...)` 与
     *   `experimentalSetTextTrackTranscodingEnabled(...)`，绝不吞掉配置或 URI/Header 嗅探信息；
     * - 仅在构造异常时打印完整 `Log.e` 堆栈并写入 `lastDegradeReason`。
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
            val pgsOnlyFactory = RwSubtitleParserFactory.wrap(DefaultSubtitleParserFactory())
            fallbackExtractors.setSubtitleParserFactory(pgsOnlyFactory)
            return DefaultMediaSourceFactory(dataSourceFactory, fallbackExtractors)
                .setSubtitleParserFactory(pgsOnlyFactory)
        }

        val baseAssExtractors = DefaultExtractorsFactory()
        val forwardingExtractorsFactory = object : ExtractorsFactory {
            @Suppress("DEPRECATION")
            @OptIn(androidx.media3.common.util.ExperimentalApi::class)
            override fun experimentalSetTextTrackTranscodingEnabled(
                textTrackTranscodingEnabled: Boolean,
            ): ExtractorsFactory {
                baseAssExtractors.setTextTrackTranscodingEnabled(textTrackTranscodingEnabled)
                fallbackExtractors.setTextTrackTranscodingEnabled(textTrackTranscodingEnabled)
                Log.i(TAG, "ExtractorsFactory.experimentalSetTextTrackTranscodingEnabled($textTrackTranscodingEnabled)")
                return this
            }

            override fun setSubtitleParserFactory(
                subtitleParserFactory: SubtitleParser.Factory,
            ): ExtractorsFactory {
                val wrapped = RwSubtitleParserFactory.wrap(subtitleParserFactory)
                baseAssExtractors.setSubtitleParserFactory(wrapped)
                fallbackExtractors.setSubtitleParserFactory(wrapped)
                Log.i(TAG, "ExtractorsFactory.setSubtitleParserFactory(${wrapped.javaClass.simpleName})")
                return this
            }

            override fun createExtractors(): Array<Extractor> =
                wrapMatroskaExtractor(baseAssExtractors.createExtractors(), handler, parserFactory, fallbackExtractors)

            override fun createExtractors(
                uri: Uri,
                responseHeaders: Map<String, List<String>>,
            ): Array<Extractor> =
                wrapMatroskaExtractor(
                    baseAssExtractors.createExtractors(uri, responseHeaders),
                    handler,
                    parserFactory,
                    fallbackExtractors,
                    uri,
                    responseHeaders,
                )
        }

        val msFactory = DefaultMediaSourceFactory(dataSourceFactory, forwardingExtractorsFactory)
        if (!assDisabled.get()) {
            runCatching {
                msFactory.setSubtitleParserFactory(parserFactory)
            }.onFailure { err ->
                degrade("setSubtitleParserFactory", err)
            }
        }
        return msFactory
    }

    private fun wrapMatroskaExtractor(
        rawExtractors: Array<Extractor>,
        handler: AssHandler,
        parserFactory: SubtitleParser.Factory,
        fallbackExtractors: DefaultExtractorsFactory,
        uri: Uri? = null,
        responseHeaders: Map<String, List<String>>? = null,
    ): Array<Extractor> {
        if (assDisabled.get()) {
            return if (uri != null && responseHeaders != null) {
                fallbackExtractors.createExtractors(uri, responseHeaders)
            } else {
                fallbackExtractors.createExtractors()
            }
        }
        return runCatching {
            rawExtractors.map { ext ->
                if (ext is MatroskaExtractor && ext !is AssMatroskaExtractor) {
                    // AssPlayerKt.withAssMkvSupport 默认传 flags = 0（与 DefaultExtractorsFactory 默认 matroskaFlags 一致）
                    ObservingAssMatroskaExtractor(parserFactory, handler) { count ->
                        embeddedFontsCount.set(count)
                    }
                } else {
                    ext
                }
            }.toTypedArray()
        }.getOrElse { err ->
            degrade("wrapMatroskaExtractor", err)
            if (uri != null && responseHeaders != null) {
                fallbackExtractors.createExtractors(uri, responseHeaders)
            } else {
                fallbackExtractors.createExtractors()
            }
        }
    }

    /**
     * 创建独立于视频 SurfaceView 之上的 ASS 叠层视图（失败返回透明占位 View）。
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
     * `ass-media:0.6.0-rc01` 的 `AssHandler.onVideoSizeChanged` 仍仅更新字段而未同步 `render.setStorageSize`，
     * 需在视频尺寸变化时主动同步以防特效字幕错位。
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
     * 注册兜底字体：
     * 1. 内置 `assets/fonts/NotoSansSC-Regular.otf`（预热命中则同步零 I/O 注册，保证早于 `createTrack()`）；
     * 2. `<filesDir>/fonts` 私有兜底字体与系统 CJK 字体（不阻塞首帧起播，文件缺失或异常打印日志并跳过）。
     * MKV 内封字体由 `AssMatroskaExtractor` 单独提取并优先参与字形匹配。
     */
    fun loadFallbackFontsAsync(context: Context) {
        if (released.get() || assDisabled.get() || assHandler == null) return
        val appContext = context.applicationContext

        val prewarmedBundled = cachedBundledFont
        if (prewarmedBundled != null) {
            if (addFontBytesSafely(prewarmedBundled.first, prewarmedBundled.second)) {
                bundledFontsCount.set(1)
            }
        }
        val prewarmedSys = cachedSystemFonts
        if (prewarmedSys != null) {
            var added = 0
            for ((name, bytes) in prewarmedSys) {
                if (addFontBytesSafely(name, bytes)) added++
            }
            systemFontsCount.set(added)
        }

        val needBundled = prewarmedBundled == null
        val needSystem = prewarmedSys == null
        val privateFontsDir = File(appContext.filesDir, "fonts")
        val hasPrivate = privateFontsDir.isDirectory
        if (!needBundled && !needSystem && !hasPrivate) return

        Thread(
            {
                if (released.get() || assDisabled.get()) return@Thread
                runCatching {
                    if (needBundled) {
                        val bundled = cachedBundledFont ?: runCatching {
                            val bytes = appContext.assets.open(BUNDLED_SC_FONT_ASSET).use { it.readBytes() }
                            if (bytes.isNotEmpty()) (BUNDLED_SC_FONT_NAME to bytes).also { cachedBundledFont = it } else null
                        }.onFailure { err ->
                            Log.e(TAG, "Failed to load bundled font $BUNDLED_SC_FONT_ASSET", err)
                        }.getOrNull()
                        if (bundled != null && !released.get() && !assDisabled.get()) {
                            if (addFontBytesSafely(bundled.first, bundled.second)) {
                                bundledFontsCount.set(1)
                                Log.i(TAG, "Registered bundled font: ${bundled.first} (${bundled.second.size} bytes)")
                            }
                        }
                    }

                    var sysCount = systemFontsCount.get()
                    if (hasPrivate) {
                        val privateFonts = privateFontsDir.listFiles()
                            ?.filter { isSupportedFontFile(it) && it.length() in 1..maxFallbackFontBytes }
                            ?.sortedBy { it.name.lowercase() }
                            .orEmpty()
                        for (file in privateFonts.take(2)) {
                            if (released.get() || assDisabled.get()) return@Thread
                            if (loadFontFileSafely(file)) sysCount++
                        }
                    }

                    if (needSystem && cachedSystemFonts == null) {
                        val sysFonts = findBestSystemCjkFonts(maxFallbackFontBytes, maxCount = 2).mapNotNull { f ->
                            runCatching {
                                val bytes = f.readBytes()
                                if (bytes.isNotEmpty()) f.name to bytes else null
                            }.onFailure { err ->
                                Log.w(TAG, "Failed reading system font ${f.absolutePath}: ${err.message}")
                            }.getOrNull()
                        }
                        if (sysFonts.isNotEmpty()) {
                            cachedSystemFonts = sysFonts
                            for ((name, bytes) in sysFonts) {
                                if (released.get() || assDisabled.get()) return@Thread
                                if (addFontBytesSafely(name, bytes)) sysCount++
                            }
                        }
                    }
                    systemFontsCount.set(sysCount)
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

    private fun addFontBytesSafely(name: String, bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || released.get() || assDisabled.get()) return false
        return runCatching {
            synchronized(handlerLock) {
                val handler = assHandler
                if (handler != null && !released.get() && !assDisabled.get()) {
                    handler.addFont(name, bytes)
                    true
                } else {
                    false
                }
            }
        }.onFailure { err ->
            Log.e(TAG, "Failed to register fallback font $name", err)
        }.getOrDefault(false)
    }

    private fun loadFontFileSafely(file: File): Boolean = runCatching {
        if (released.get() || assDisabled.get()) return false
        if (file.length() > maxFallbackFontBytes) return false
        val bytes = file.readBytes()
        addFontBytesSafely(file.name, bytes)
    }.onFailure { err ->
        Log.e(TAG, "Failed to load fallback font ${file.name}", err)
    }.getOrDefault(false)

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
 * 轻量观测包装：`ass-media:0.6.0-rc01` 的 `AssMatroskaExtractor` 已原生支持
 * `currentAttachmentData` 延迟提交与 13 种字体 MIME + `.ttf/.otf/.ttc/.otc` 后缀兜底，
 * 本子类仅观测并计数 MKV 内封字体，**绝不拦截 `binaryElement()`** 以免破坏原生缓冲逻辑。
 */
@OptIn(UnstableApi::class)
private class ObservingAssMatroskaExtractor(
    subtitleParserFactory: SubtitleParser.Factory,
    assHandler: AssHandler,
    private val onEmbeddedFontCountChanged: (Int) -> Unit,
) : AssMatroskaExtractor(subtitleParserFactory, assHandler, 0) {
    private var lastAttachmentName: String? = null
    private var lastAttachmentMime: String? = null
    private var observedCount: Int = 0

    override fun startMasterElement(id: Int, contentPosition: Long, contentSize: Long) {
        if (id == ID_ATTACHED_FILE) {
            lastAttachmentName = null
            lastAttachmentMime = null
        }
        super.startMasterElement(id, contentPosition, contentSize)
    }

    override fun stringElement(id: Int, value: String) {
        when (id) {
            ID_FILE_NAME -> lastAttachmentName = value
            ID_FILE_MIME_TYPE -> lastAttachmentMime = value
        }
        super.stringElement(id, value)
    }

    override fun endMasterElement(id: Int) {
        if (id == ID_ATTACHED_FILE) {
            if (SubtitleAssController.isFontAttachment(lastAttachmentName, lastAttachmentMime)) {
                observedCount++
                onEmbeddedFontCountChanged(observedCount)
                Log.i(
                    "SubtitleAssController",
                    "Observed MKV embedded font #$observedCount: name=$lastAttachmentName, mime=$lastAttachmentMime",
                )
            }
            lastAttachmentName = null
            lastAttachmentMime = null
        }
        super.endMasterElement(id)
    }
}
