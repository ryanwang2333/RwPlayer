package io.github.ryanwang2333.rw_player.player

import android.content.Context
import android.net.Uri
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
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.AssHandlerConfig
import io.github.peerless2012.ass.media.kt.withAssMkvSupport
import io.github.peerless2012.ass.media.kt.withAssSupport
import io.github.peerless2012.ass.media.parser.AssSubtitleParserFactory
import io.github.peerless2012.ass.media.type.AssRenderType
import io.github.peerless2012.ass.media.widget.AssSubtitleView
import java.io.File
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
        private const val MAX_FALLBACK_FONT_BYTES_LOW = 16L * 1024L * 1024L
        private const val MAX_FALLBACK_FONT_BYTES = 24L * 1024L * 1024L

        private val SYSTEM_FONT_DIRS = listOf(
            File("/system/fonts"),
            File("/product/fonts"),
        )

        private val PREFERRED_CJK_FONT_PATTERNS = listOf(
            "sourcehansans",
            "notosanscjk",
            "notosanssc",
            "notosanstc",
            "harmonyos_sans_sc",
            "misans",
            "droidsansfallback",
            "notoserifcjk",
        )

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

    init {
        if (forceStandardMode) {
            assDisabled.set(true)
            lastDegradeReason = "forced_standard_fallback"
        } else {
            runCatching {
                val handler = AssHandler(
                    renderType = AssRenderType.OVERLAY_CANVAS,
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
        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
        val fallbackExtractors = DefaultExtractorsFactory()
        val handler = assHandler
        val parserFactory = subtitleParserFactory

        if (assDisabled.get() || handler == null || parserFactory == null) {
            return DefaultMediaSourceFactory(dataSourceFactory, fallbackExtractors)
        }

        val assExtractors = runCatching {
            DefaultExtractorsFactory().withAssMkvSupport(parserFactory, handler)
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
     * 在后台线程异步加载私有兜底与系统 CJK 字体（不阻塞首帧起播，文件缺失或异常安全跳过）。
     */
    fun loadFallbackFontsAsync(context: Context) {
        if (released.get() || assDisabled.get() || assHandler == null) return
        val appContext = context.applicationContext
        Thread(
            {
                if (released.get() || assDisabled.get()) return@Thread
                runCatching {
                    val privateFontsDir = File(appContext.filesDir, "fonts")
                    if (privateFontsDir.isDirectory) {
                        val privateFonts = privateFontsDir.listFiles()
                            ?.filter { isSupportedFontFile(it) && it.length() in 1..MAX_FALLBACK_FONT_BYTES }
                            ?.sortedBy { it.name.lowercase() }
                            .orEmpty()
                        for (file in privateFonts.take(2)) {
                            if (released.get() || assDisabled.get()) return@Thread
                            loadFontFileSafely(file)
                        }
                    }

                    val systemFont = findBestSystemCjkFont()
                    if (systemFont != null && !released.get() && !assDisabled.get()) {
                        loadFontFileSafely(systemFont)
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

    private fun findBestSystemCjkFont(): File? {
        val candidates = mutableListOf<File>()
        for (dir in SYSTEM_FONT_DIRS) {
            if (!dir.isDirectory) continue
            val files = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (f in files) {
                if (!isSupportedFontFile(f)) continue
                if (f.length() !in 1..maxFallbackFontBytes) continue
                val lower = f.name.lowercase()
                if (PREFERRED_CJK_FONT_PATTERNS.any { lower.contains(it) }) {
                    candidates.add(f)
                }
            }
        }
        return candidates.minByOrNull { f ->
            val lower = f.name.lowercase()
            val idx = PREFERRED_CJK_FONT_PATTERNS.indexOfFirst { lower.contains(it) }
            if (idx >= 0) idx else Int.MAX_VALUE
        }
    }

    private fun loadFontFileSafely(file: File) {
        runCatching {
            if (released.get() || assDisabled.get()) return
            if (file.length() > maxFallbackFontBytes) return
            val bytes = file.readBytes()
            if (bytes.isEmpty() || released.get() || assDisabled.get()) return
            synchronized(handlerLock) {
                val handler = assHandler
                if (handler != null && !released.get() && !assDisabled.get()) {
                    handler.addFont(file.name, bytes)
                }
            }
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
