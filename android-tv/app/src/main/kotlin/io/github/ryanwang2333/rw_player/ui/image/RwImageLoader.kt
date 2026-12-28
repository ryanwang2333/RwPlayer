package io.github.ryanwang2333.rw_player.ui.image

import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.compose.SubcomposeAsyncImage
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.File
import java.net.URI

/**
 * TV 端图片缓存分档硬控配置（纯 Kotlin，可 JVM 单元测试）。
 */
data class ImageCacheQuota(
    val memoryMaxPercent: Double,
    val diskMaxBytes: Long,
    val posterWidthPx: Int,
    val posterHeightPx: Int,
    val backdropWidthPx: Int,
    val backdropHeightPx: Int,
)

fun resolveImageCacheQuota(memoryTier: String): ImageCacheQuota {
    val pct = when (memoryTier.trim().lowercase()) {
        "low" -> 0.10
        "high" -> 0.18
        else -> 0.14 // standard / medium
    }
    return ImageCacheQuota(
        memoryMaxPercent = pct,
        diskMaxBytes = 80L * 1024L * 1024L, // 80 MB 磁盘上限
        posterWidthPx = 300,
        posterHeightPx = 450,
        backdropWidthPx = 1280,
        backdropHeightPx = 720,
    )
}

/**
 * 安全跨站重定向拦截器（解决 OpenListClient 禁用自动跳转导致 Coil 301/302 失败的根因）：
 * - 手动跟随最多 5 跳 301/302/303/307/308；
 * - 跨站重定向时强制剥离 `Authorization` / `Referer` / `Cookie` / `Origin`，严守协议红线。
 */
internal class SafeCrossOriginRedirectInterceptor : Interceptor {
    companion object {
        private const val MAX_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val SENSITIVE_HEADERS = listOf("Authorization", "Referer", "Cookie", "Origin")
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        var request = chain.request()
        var response = chain.proceed(request)
        var hops = 0
        while (response.code in REDIRECT_CODES && hops < MAX_REDIRECTS) {
            val location = response.header("Location")?.trim().orEmpty()
            if (location.isEmpty()) break
            val nextHttpUrl = request.url.resolve(location) ?: break
            val sameOrigin = RwImageLoader.isSameOrigin(request.url.toString(), nextHttpUrl.toString())
            response.close()
            val nextBuilder = request.newBuilder().url(nextHttpUrl)
            if (!sameOrigin) {
                for (h in SENSITIVE_HEADERS) {
                    nextBuilder.removeHeader(h)
                }
            }
            request = nextBuilder.build()
            response = chain.proceed(request)
            hops++
        }
        return response
    }
}

/**
 * 全局单例 Coil ImageLoader（复用 OkHttpClient 连接池、独立安全重定向、严格遵循 TV RAM 分档硬限、支持同源 Bearer Token）。
 */
object RwImageLoader {
    private const val IMAGE_CACHE_DIR = "rw_image_cache"

    @Volatile
    private var instance: ImageLoader? = null

    @Volatile
    private var currentQuota: ImageCacheQuota = resolveImageCacheQuota("standard")

    fun quota(): ImageCacheQuota = currentQuota

    fun getOrCreate(
        context: Context,
        memoryTier: String,
        okHttpClient: OkHttpClient,
    ): ImageLoader {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: buildImageLoader(context.applicationContext, memoryTier, okHttpClient).also {
                instance = it
            }
        }
    }

    private fun buildImageLoader(
        appContext: Context,
        memoryTier: String,
        okHttpClient: OkHttpClient,
    ): ImageLoader {
        val quota = resolveImageCacheQuota(memoryTier)
        currentQuota = quota
        val cacheDir = File(appContext.cacheDir, IMAGE_CACHE_DIR)
        // 派生独立图片客户端：开启安全跨站重定向拦截，不干扰 OpenListClient 的非重定向策略
        val imageHttpClient = okHttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(SafeCrossOriginRedirectInterceptor())
            .build()

        return ImageLoader.Builder(appContext)
            .okHttpClient(imageHttpClient)
            .memoryCache {
                MemoryCache.Builder(appContext)
                    .maxSizePercent(quota.memoryMaxPercent)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir)
                    .maxSizeBytes(quota.diskMaxBytes)
                    .build()
            }
            .crossfade(true)
            .respectCacheHeaders(false)
            .build()
    }

    fun calculateDiskCacheSizeBytes(context: Context): Long {
        val dir = File(context.applicationContext.cacheDir, IMAGE_CACHE_DIR)
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    @OptIn(ExperimentalCoilApi::class)
    fun clearAllCaches(context: Context, imageLoader: ImageLoader?) {
        runCatching { imageLoader?.memoryCache?.clear() }
        runCatching { imageLoader?.diskCache?.clear() }
        runCatching {
            val dir = File(context.applicationContext.cacheDir, IMAGE_CACHE_DIR)
            if (dir.exists()) dir.deleteRecursively()
        }
    }

    fun isSameOrigin(urlA: String, urlB: String): Boolean {
        val a = runCatching { URI(urlA) }.getOrNull() ?: return false
        val b = runCatching { URI(urlB) }.getOrNull() ?: return false
        val pa = if (a.port > 0) a.port else if (a.scheme.equals("https", true)) 443 else 80
        val pb = if (b.port > 0) b.port else if (b.scheme.equals("https", true)) 443 else 80
        return a.scheme.equals(b.scheme, true) &&
            a.host.equals(b.host, true) &&
            pa == pb
    }

    private const val MAX_PREFETCH_CONCURRENCY = 2
    private const val PREFETCH_FAILURE_COOLDOWN_MS = 30_000L

    private data class BackdropPrefetchTask(
        val appContext: Context,
        val url: String,
        val imageLoader: ImageLoader,
        val bearerToken: String?,
        val authOriginUrl: String?,
    )

    private val prefetchLock = Any()
    private val prefetchQueue = ArrayDeque<BackdropPrefetchTask>()
    private val prefetchQueuedUrls = HashSet<String>()
    private val prefetchedBackdropUrls = LinkedHashSet<String>()
    private val prefetchFailedUntil = HashMap<String, Long>()
    private var activePrefetchWorkers = 0
    private val prefetchScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO,
    )

    /**
     * 1:1 移植 Windows 端 `PosterCache.prefetchUrls` 双层有界预取队列：
     * - 最大并发 2 路，后台静默拉取当前分类全部影片 `backdrop` 到磁盘与内存缓存，不抢前台海报带宽；
     * - `prioritize = true` 时立即插队到队列头部（用于遥控器聚焦当前卡片时的即时预热）；
     * - 自带去重与失败 30 秒冷却，防止重复请求刷爆网络。
     */
    fun prefetchBackdrops(
        context: Context,
        urls: List<String>,
        imageLoader: ImageLoader,
        bearerToken: String? = null,
        authOriginUrl: String? = null,
        prioritize: Boolean = false,
    ) {
        if (urls.isEmpty()) return
        val appCtx = context.applicationContext
        val now = System.currentTimeMillis()
        val ordered = if (prioritize) urls.asReversed() else urls

        synchronized(prefetchLock) {
            for (raw in ordered) {
                val cleanUrl = raw.trim()
                if (cleanUrl.isEmpty()) continue
                if (cleanUrl in prefetchedBackdropUrls) continue
                val cooldown = prefetchFailedUntil[cleanUrl] ?: 0L
                if (now < cooldown) continue

                if (cleanUrl in prefetchQueuedUrls) {
                    if (prioritize) {
                        val existing = prefetchQueue.firstOrNull { it.url == cleanUrl }
                        if (existing != null) {
                            prefetchQueue.remove(existing)
                            prefetchQueue.addFirst(existing)
                        }
                    }
                    continue
                }

                val task = BackdropPrefetchTask(
                    appContext = appCtx,
                    url = cleanUrl,
                    imageLoader = imageLoader,
                    bearerToken = bearerToken,
                    authOriginUrl = authOriginUrl,
                )
                prefetchQueuedUrls.add(cleanUrl)
                if (prioritize) {
                    prefetchQueue.addFirst(task)
                } else {
                    prefetchQueue.addLast(task)
                }
            }
            pumpPrefetchWorkersLocked()
        }
    }

    /** 单条背景图预取便捷入口（用于焦点即时插队）。 */
    fun prefetchBackdrop(
        context: Context,
        url: String?,
        imageLoader: ImageLoader,
        bearerToken: String? = null,
        authOriginUrl: String? = null,
        prioritize: Boolean = true,
    ) {
        val cleanUrl = url?.trim().orEmpty()
        if (cleanUrl.isEmpty()) return
        prefetchBackdrops(
            context = context,
            urls = listOf(cleanUrl),
            imageLoader = imageLoader,
            bearerToken = bearerToken,
            authOriginUrl = authOriginUrl,
            prioritize = prioritize,
        )
    }

    private fun pumpPrefetchWorkersLocked() {
        while (activePrefetchWorkers < MAX_PREFETCH_CONCURRENCY && prefetchQueue.isNotEmpty()) {
            activePrefetchWorkers++
            prefetchScope.launch { runPrefetchWorker() }
        }
    }

    private suspend fun runPrefetchWorker() {
        try {
            while (true) {
                val task = synchronized(prefetchLock) {
                    val next = prefetchQueue.removeFirstOrNull()
                    if (next != null) {
                        prefetchQueuedUrls.remove(next.url)
                    }
                    next
                } ?: break

                val quota = currentQuota
                val req = buildSizedRequest(
                    context = task.appContext,
                    url = task.url,
                    widthPx = quota.backdropWidthPx,
                    heightPx = quota.backdropHeightPx,
                    bearerToken = task.bearerToken,
                    authOriginUrl = task.authOriginUrl,
                )
                val ok = runCatching {
                    val result = task.imageLoader.execute(req)
                    result.drawable != null
                }.getOrDefault(false)

                synchronized(prefetchLock) {
                    if (ok) {
                        prefetchedBackdropUrls.add(task.url)
                        prefetchFailedUntil.remove(task.url)
                        if (prefetchedBackdropUrls.size > 300) {
                            val it = prefetchedBackdropUrls.iterator()
                            if (it.hasNext()) {
                                it.next()
                                it.remove()
                            }
                        }
                    } else {
                        prefetchFailedUntil[task.url] = System.currentTimeMillis() + PREFETCH_FAILURE_COOLDOWN_MS
                    }
                }
            }
        } finally {
            synchronized(prefetchLock) {
                activePrefetchWorkers = (activePrefetchWorkers - 1).coerceAtLeast(0)
                if (prefetchQueue.isNotEmpty()) {
                    pumpPrefetchWorkersLocked()
                }
            }
        }
    }
}

private fun buildSizedRequest(
    context: Context,
    url: String,
    widthPx: Int,
    heightPx: Int,
    bearerToken: String?,
    authOriginUrl: String?,
): ImageRequest {
    val builder = ImageRequest.Builder(context)
        .data(url)
        .size(widthPx, heightPx)
        .crossfade(220)
        .memoryCachePolicy(CachePolicy.ENABLED)
        .diskCachePolicy(CachePolicy.ENABLED)
    val tok = bearerToken?.trim().orEmpty()
    val origin = authOriginUrl?.trim().orEmpty()
    if (tok.isNotEmpty() && origin.isNotEmpty() && RwImageLoader.isSameOrigin(url, origin)) {
        builder.addHeader("Authorization", "Bearer $tok")
    }
    return builder.build()
}

/**
 * 2:3 电影海报图片（显式解码 ~300x450px，记忆化 ImageRequest + VSync Shimmer 占位 + 片名/首字回退）。
 */
@Composable
fun RwPosterImage(
    url: String?,
    title: String,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    bearerToken: String? = null,
    authOriginUrl: String? = null,
) {
    val context = LocalContext.current
    val quota = RwImageLoader.quota()
    if (url.isNullOrBlank()) {
        PosterFallbackBox(title = title, modifier = modifier)
        return
    }
    val req = remember(url, quota.posterWidthPx, quota.posterHeightPx, bearerToken, authOriginUrl) {
        buildSizedRequest(
            context = context,
            url = url,
            widthPx = quota.posterWidthPx,
            heightPx = quota.posterHeightPx,
            bearerToken = bearerToken,
            authOriginUrl = authOriginUrl,
        )
    }
    SubcomposeAsyncImage(
        model = req,
        imageLoader = imageLoader,
        contentDescription = title,
        contentScale = ContentScale.Crop,
        modifier = modifier,
        loading = { RwShimmerBox(modifier = Modifier.fillMaxSize()) },
        error = { PosterFallbackBox(title = title, modifier = Modifier.fillMaxSize()) },
    )
}

/**
 * 16:9 横幅 Backdrop 图片（显式解码 ~1280x720px，记忆化 ImageRequest + 暗黑平滑淡入）。
 */
@Composable
fun RwBackdropImage(
    url: String?,
    contentDescription: String,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    bearerToken: String? = null,
    authOriginUrl: String? = null,
) {
    val context = LocalContext.current
    val quota = RwImageLoader.quota()
    if (url.isNullOrBlank()) {
        Box(
            modifier = modifier.background(
                Brush.linearGradient(
                    colors = listOf(RwTvColors.Surface, RwTvColors.SurfaceLowest),
                ),
            ),
        )
        return
    }
    val req = remember(url, quota.backdropWidthPx, quota.backdropHeightPx, bearerToken, authOriginUrl) {
        buildSizedRequest(
            context = context,
            url = url,
            widthPx = quota.backdropWidthPx,
            heightPx = quota.backdropHeightPx,
            bearerToken = bearerToken,
            authOriginUrl = authOriginUrl,
        )
    }
    SubcomposeAsyncImage(
        model = req,
        imageLoader = imageLoader,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        alignment = Alignment.TopCenter,
        modifier = modifier,
        loading = { Box(modifier = Modifier.fillMaxSize().background(RwTvColors.CinemaStageBg)) },
        error = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(RwTvColors.Surface, RwTvColors.SurfaceLowest),
                        ),
                    ),
            )
        },
    )
}

/**
 * 轻量 VSync 呼吸微光骨架占位（无高频重组，用于海报与骨架屏加载态）。
 */
@Composable
fun RwShimmerBox(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "rwShimmer")
    val shift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1150, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmerShift",
    )
    val startX = -320f + 960f * shift
    val brush = Brush.linearGradient(
        colors = listOf(
            RwTvColors.SurfaceLow,
            RwTvColors.SurfaceHigh.copy(alpha = 0.85f),
            RwTvColors.SurfaceLow,
        ),
        start = Offset(startX, 0f),
        end = Offset(startX + 320f, 360f),
    )
    Box(modifier = modifier.background(brush))
}

@Composable
private fun PosterFallbackBox(
    title: String,
    modifier: Modifier = Modifier,
) {
    val initial = title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "R"
    Box(
        modifier = modifier
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF232736), RwTvColors.SurfaceLowest),
                ),
            )
            .padding(14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            color = RwTvColors.Primary.copy(alpha = 0.22f),
            fontSize = 48.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopEnd),
        )
        Text(
            text = title.ifBlank { "RwPlayer" },
            color = RwTvColors.OnSurfaceVariant,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
