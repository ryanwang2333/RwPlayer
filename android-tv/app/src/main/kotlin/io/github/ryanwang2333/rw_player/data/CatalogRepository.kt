package io.github.ryanwang2333.rw_player.data

import android.content.Context
import io.github.ryanwang2333.rw_player.ui.image.RwImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit

@Serializable
data class CatalogEpisode(
    @SerialName("episode_number")
    val episodeNumber: Int = 0,
    @SerialName("title")
    val title: String = "",
    @SerialName("file_path")
    val filePath: String = "",
    @SerialName("file_name")
    val fileName: String = "",
    @SerialName("size_bytes")
    val sizeBytes: Long = 0L,
    @SerialName("quality_badges")
    val qualityBadges: List<String> = emptyList(),
) {
    val normalizedPath: String
        get() = AppSettings.normalizePath(filePath)

    val displayName: String
        get() = when {
            title.isNotBlank() && episodeNumber > 0 -> "E${episodeNumber.toString().padStart(2, '0')} · $title"
            title.isNotBlank() -> title
            episodeNumber > 0 -> "第 $episodeNumber 集"
            fileName.isNotBlank() -> fileName
            else -> normalizedPath.substringAfterLast('/')
        }
}

@Serializable
data class CatalogSeason(
    @SerialName("season_number")
    val seasonNumber: Int = 1,
    @SerialName("name")
    val name: String = "",
    @SerialName("episodes")
    val episodes: List<CatalogEpisode> = emptyList(),
) {
    val displayName: String
        get() = name.ifBlank { "第 $seasonNumber 季" }
}

@Serializable
data class CatalogItem(
    @SerialName("id")
    val id: String = "",
    @SerialName("media_type")
    val mediaType: String = "movie",
    @SerialName("title")
    val title: String = "",
    @SerialName("original_title")
    val originalTitle: String = "",
    @SerialName("year")
    val year: Int? = null,
    @SerialName("rating")
    val rating: Double? = null,
    @SerialName("genres")
    val genres: List<String> = emptyList(),
    @SerialName("region")
    val region: String = "",
    @SerialName("overview")
    val overview: String = "",
    @SerialName("poster")
    val poster: String? = null,
    @SerialName("backdrop")
    val backdrop: String? = null,
    @SerialName("quality_badges")
    val qualityBadges: List<String> = emptyList(),
    @SerialName("pool")
    val pool: String = "normal",
    @SerialName("added_at")
    val addedAt: String? = null,
    @SerialName("dir_path")
    val dirPath: String? = null,
    @SerialName("file_path")
    val filePath: String? = null,
    @SerialName("size_bytes")
    val sizeBytes: Long = 0L,
    @SerialName("seasons")
    val seasons: List<CatalogSeason> = emptyList(),
    @SerialName("series_status")
    val seriesStatus: String? = null,
    @SerialName("total_episodes")
    val remoteTotalEpisodes: Int? = null,
    @SerialName("episode_badge")
    val episodeBadge: String? = null,
    @SerialName("tmdb_season_counts")
    val tmdbSeasonCounts: Map<Int, Int> = emptyMap(),
) {
    val isMovie: Boolean
        get() = mediaType == "movie"

    val totalEpisodes: Int
        get() = seasons.sumOf { it.episodes.size }

    val allEpisodes: List<CatalogEpisode>
        get() = seasons.flatMap { it.episodes }

    val seriesStatusLabel: String?
        get() = when (seriesStatus) {
            "ongoing" -> "连载中"
            "completed" -> "已完结"
            "filling" -> "补齐中"
            else -> null
        }

    val episodeSummaryBadge: String?
        get() {
            if (!episodeBadge.isNullOrBlank()) return episodeBadge.trim()
            if (isMovie) return qualityBadges.firstOrNull()
            if (seriesStatus == "ongoing" && remoteTotalEpisodes != null && remoteTotalEpisodes > totalEpisodes) {
                return "更至 $totalEpisodes / $remoteTotalEpisodes 集"
            }
            if (totalEpisodes > 0) return "共 $totalEpisodes 集"
            return null
        }
}

data class RwCatalog(
    val version: Int = 1,
    val generatedAt: String? = null,
    val imageBaseUrl: String = "",
    val catalogUrl: String? = null,
    val items: List<CatalogItem> = emptyList(),
) {
    /** 1:1 对齐桌面端 `RwCatalog.resolveImageUrl`：支持绝对 URL、`image_base_url` 与相对 `catalogUrl` 拼接。 */
    fun resolveImageUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            return trimmed
        }
        val relPath = trimmed.trimStart('/')
        val base = imageBaseUrl.trim()
        val effectiveCatalogUri = catalogUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { runCatching { URI(it) }.getOrNull() }

        if (base.isNotEmpty()) {
            if (base.startsWith("http://", true) || base.startsWith("https://", true)) {
                val normBase = if (base.endsWith('/')) base else "$base/"
                return runCatching { URI(normBase).resolve(relPath).toString() }.getOrNull()
            }
            if (effectiveCatalogUri != null) {
                val normBase = if (base.endsWith('/')) base else "$base/"
                val baseUri = if (normBase.startsWith('/')) {
                    runCatching {
                        URI(effectiveCatalogUri.scheme, null, effectiveCatalogUri.host, effectiveCatalogUri.port, normBase, null, null)
                    }.getOrNull()
                } else {
                    runCatching { effectiveCatalogUri.resolve(normBase) }.getOrNull()
                }
                return baseUri?.let { runCatching { it.resolve(relPath).toString() }.getOrNull() }
            }
        }
        return effectiveCatalogUri?.let { runCatching { it.resolve(relPath).toString() }.getOrNull() }
    }
}

enum class CatalogSourceKind {
    NONE,
    CUSTOM_URL,
    AUTO_DISCOVERED,
    OPENLIST_ROOT,
}

data class CatalogSyncResult(
    val catalog: RwCatalog = RwCatalog(),
    val sourceKind: CatalogSourceKind = CatalogSourceKind.NONE,
    val catalogUrl: String? = null,
    val silentNotFound: Boolean = false,
    val refreshedToken: String? = null,
    val errorMessage: String? = null,
) {
    val ok: Boolean get() = errorMessage == null
}

data class MusicTrack(
    val title: String,
    val fileName: String,
    val filePath: String,
    val sizeBytes: Long,
    val formatLabel: String,
    val lrcPath: String? = null,
    val coverPath: String? = null,
)

data class MusicSubFolder(
    val name: String,
    val fullPath: String,
)

data class MusicDirectoryListing(
    val currentPath: String,
    val folders: List<MusicSubFolder>,
    val tracks: List<MusicTrack>,
    val coverPath: String? = null,
    val refreshedToken: String? = null,
)

/**
 * 纯原生 `rw_catalog.json` v1 索引与音乐目录加载仓库。
 * 严格对齐桌面端 `catalog_service.dart` / `catalog_models.dart` / `music_library_service.dart`：
 * 1. 显式 `catalog_url` -> 2. `<baseUrl>/.well-known/rw-player.json` ->
 * 3. 同主域 `catalog.<rest>/rw_catalog.json` -> 4. OpenList 根目录 `/rw_catalog.json`（404 静默）。
 * 支持本地磁盘缓存 + ETag `304` 增量校验，手动跟随重定向且跨站跳转剥离敏感头。
 */
class CatalogRepository(
    private val openListClient: OpenListClient,
    context: Context? = null,
) {
    private val cacheDir: File? = context?.applicationContext?.cacheDir?.let { File(it, "rw_catalog_cache") }
    companion object {
        private const val MAX_REDIRECTS = 5
        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
        }

        private val SENSITIVE_HEADERS = setOf("authorization", "referer", "cookie", "origin")

        /** 与桌面端 `CatalogService.deriveSiblingCatalogUrl` 100% 对齐。 */
        fun deriveSiblingCatalogUrl(baseUrl: String): String? {
            val trimmed = baseUrl.trim()
            if (trimmed.isEmpty()) return null
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            var host = uri.host?.trim()?.lowercase()?.trimEnd('.') ?: return null
            if (host.isEmpty() || host == "localhost" || host.endsWith(".localhost") || host.contains(":")) {
                return null
            }
            val isIp = host.split('.').let { parts ->
                parts.size == 4 && parts.all { p -> p.toIntOrNull() in 0..255 }
            }
            if (isIp) return null
            val labels = host.split('.')
            if (labels.size < 3 || labels.any { it.isEmpty() }) return null
            val derivedHost = "catalog.${labels.drop(1).joinToString(".")}"
            val portPart = if (uri.port > 0) ":${uri.port}" else ""
            return "$scheme://$derivedHost$portPart/rw_catalog.json"
        }

        /**
         * 纯 JVM 可测：宽容解析 `rw_catalog.json` v1（单条异常条目自动跳过，不影响整库）。
         */
        fun parseCatalogJson(rawJson: String, requireV1: Boolean = false): RwCatalog {
            val root = json.parseToJsonElement(rawJson).jsonObject
            val version = root["version"]?.jsonPrimitive?.intOrNull ?: 1
            if (requireV1 && (version != 1 || root["items"] !is JsonArray)) {
                throw IllegalArgumentException("索引 JSON 不是合法的 rw_catalog.json v1 格式")
            }
            val generatedAt = root["generated_at"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val imageBaseUrl = root["image_base_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val itemsArr = root["items"] as? JsonArray ?: JsonArray(emptyList())
            val parsedItems = mutableListOf<CatalogItem>()
            for (el in itemsArr) {
                parseItemSafely(el)?.let { parsedItems.add(it) }
            }
            return RwCatalog(
                version = version,
                generatedAt = generatedAt,
                imageBaseUrl = imageBaseUrl,
                items = parsedItems,
            )
        }

        private fun parseItemSafely(el: JsonElement): CatalogItem? {
            val obj = el as? JsonObject ?: return null
            val title = obj.str("title")
            val originalTitle = obj.str("original_title")
            val rawFilePath = obj.str("file_path")
            val rawDirPath = obj.str("dir_path")
            val displayTitle = when {
                title.isNotEmpty() -> title
                originalTitle.isNotEmpty() -> originalTitle
                rawFilePath.isNotEmpty() -> rawFilePath.substringAfterLast('/').substringBeforeLast('.')
                rawDirPath.isNotEmpty() -> rawDirPath.substringAfterLast('/')
                else -> ""
            }
            if (displayTitle.isEmpty()) return null

            val seasons = (obj["seasons"] as? JsonArray)?.mapIndexedNotNull { idx, sEl ->
                parseSeasonSafely(sEl, fallbackSeasonNum = idx + 1)
            }?.sortedBy { it.seasonNumber }.orEmpty()

            val rawType = obj.str("media_type").lowercase()
            val mediaType = when (rawType) {
                "movie", "film" -> "movie"
                "anime" -> "anime"
                "series", "tv", "show" -> "series"
                else -> if (seasons.isNotEmpty()) "series" else "movie"
            }

            val rawStatus = obj.str("series_status").lowercase()
            val seriesStatus = when (rawStatus) {
                "completed", "ongoing", "filling" -> rawStatus
                else -> null
            }

            val tmdbCounts = mutableMapOf<Int, Int>()
            (obj["tmdb_season_counts"] as? JsonObject)?.forEach { (k, v) ->
                val sNum = k.toIntOrNull()
                val cnt = v.jsonPrimitive.intOrNull
                if (sNum != null && sNum > 0 && cnt != null && cnt > 0) {
                    tmdbCounts[sNum] = cnt
                }
            }

            val normDir = rawDirPath.takeIf { it.isNotEmpty() }?.let(AppSettings::normalizePath)
            val normFile = rawFilePath.takeIf { it.isNotEmpty() }?.let(AppSettings::normalizePath)
            val id = obj.str("id").ifEmpty { "$mediaType:${normDir ?: normFile ?: ""}:$displayTitle" }

            return CatalogItem(
                id = id,
                mediaType = mediaType,
                title = displayTitle,
                originalTitle = originalTitle,
                year = obj.intOrNull("year")?.takeIf { it > 0 },
                rating = obj.doubleOrNull("rating")?.takeIf { it > 0.0 },
                genres = obj.strList("genres"),
                region = obj.str("region"),
                overview = obj.str("overview"),
                poster = obj.str("poster").takeIf { it.isNotEmpty() },
                backdrop = obj.str("backdrop").takeIf { it.isNotEmpty() },
                qualityBadges = obj.strList("quality_badges"),
                pool = obj.str("pool").lowercase().let {
                    if (it == "rolling" || it == "permanent") it else "normal"
                },
                addedAt = obj.str("added_at").takeIf { it.isNotEmpty() },
                dirPath = normDir,
                filePath = normFile,
                sizeBytes = obj.longOrZero("size_bytes"),
                seasons = seasons,
                seriesStatus = seriesStatus,
                remoteTotalEpisodes = obj.intOrNull("total_episodes")?.takeIf { it > 0 },
                episodeBadge = obj.str("episode_badge").takeIf { it.isNotEmpty() },
                tmdbSeasonCounts = tmdbCounts,
            )
        }

        private fun parseSeasonSafely(el: JsonElement, fallbackSeasonNum: Int): CatalogSeason? {
            val obj = el as? JsonObject ?: return null
            val episodes = (obj["episodes"] as? JsonArray)?.mapNotNull { eEl ->
                val eo = eEl as? JsonObject ?: return@mapNotNull null
                val rawPath = eo.str("file_path")
                if (rawPath.isEmpty()) return@mapNotNull null
                val normPath = AppSettings.normalizePath(rawPath)
                val fileName = eo.str("file_name").ifEmpty { normPath.substringAfterLast('/') }
                CatalogEpisode(
                    episodeNumber = eo.intOrNull("episode_number") ?: 0,
                    title = eo.str("title"),
                    filePath = normPath,
                    fileName = fileName,
                    sizeBytes = eo.longOrZero("size_bytes"),
                    qualityBadges = eo.strList("quality_badges"),
                )
            }?.sortedWith(
                compareBy<CatalogEpisode> { if (it.episodeNumber > 0) it.episodeNumber else Int.MAX_VALUE }
                    .thenBy { it.fileName.lowercase() },
            ).orEmpty()

            val sNum = obj.intOrNull("season_number") ?: fallbackSeasonNum
            return CatalogSeason(
                seasonNumber = sNum,
                name = obj.str("name").ifEmpty { "第 $sNum 季" },
                episodes = episodes,
            )
        }

        /** 与桌面端 `SubtitleMatcher.isSameNameSubtitle` 一致。 */
        fun isSameNameSubtitle(videoFileName: String, subtitleFileName: String): Boolean {
            val vStem = videoFileName.substringAfterLast('/').substringBeforeLast('.').lowercase()
            val sStem = subtitleFileName.substringAfterLast('/').substringBeforeLast('.').lowercase()
            if (vStem.isEmpty() || sStem.isEmpty()) return false
            return sStem == vStem ||
                sStem.startsWith("$vStem.") ||
                sStem.startsWith("${vStem}_") ||
                sStem.startsWith("$vStem-") ||
                sStem.startsWith("$vStem ")
        }

        fun subtitleMimeType(fileName: String): String {
            val lower = fileName.lowercase()
            return when {
                lower.endsWith(".ass") || lower.endsWith(".ssa") -> "text/x-ssa"
                lower.endsWith(".vtt") -> "text/vtt"
                lower.endsWith(".sub") -> "application/x-subrip"
                else -> "application/x-subrip"
            }
        }

        private fun formatLabelForAudio(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
            "flac" -> "FLAC"
            "alac" -> "ALAC"
            "wav" -> "WAV"
            "dsf", "dff" -> "DSD"
            "ape" -> "APE"
            "mp3" -> "MP3"
            "m4a" -> "M4A"
            "aac" -> "AAC"
            "ogg" -> "OGG"
            "opus" -> "OPUS"
            "wv" -> "WV"
            else -> "AUDIO"
        }

        private fun JsonObject.str(key: String): String =
            runCatching { this[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty() }.getOrDefault("")

        private fun JsonObject.intOrNull(key: String): Int? =
            runCatching {
                val p = this[key]?.jsonPrimitive ?: return null
                p.intOrNull ?: p.contentOrNull?.trim()?.toIntOrNull()
            }.getOrNull()

        private fun JsonObject.longOrZero(key: String): Long =
            runCatching {
                val p = this[key]?.jsonPrimitive ?: return 0L
                p.longOrNull ?: p.contentOrNull?.trim()?.toLongOrNull() ?: 0L
            }.getOrDefault(0L)

        private fun JsonObject.doubleOrNull(key: String): Double? =
            runCatching {
                val p = this[key]?.jsonPrimitive ?: return null
                p.doubleOrNull ?: p.contentOrNull?.trim()?.toDoubleOrNull()
            }.getOrNull()

        private fun JsonObject.strList(key: String): List<String> =
            (this[key] as? JsonArray)?.mapNotNull {
                runCatching { it.jsonPrimitive.contentOrNull?.trim() }.getOrNull()?.takeIf { s -> s.isNotEmpty() }
            }.orEmpty()
    }

    suspend fun syncCatalog(settings: AppSettings): CatalogSyncResult = withContext(Dispatchers.IO) {
        var activeSettings = settings.normalized()
        val explicitUrl = activeSettings.catalogUrl.trim()
        if (explicitUrl.isNotEmpty()) {
            return@withContext fetchFromUrl(
                url = explicitUrl,
                token = activeSettings.catalogToken.ifBlank { activeSettings.token },
                usingOpenListJwt = activeSettings.catalogToken.isBlank() && activeSettings.token.isNotBlank(),
                settings = activeSettings,
                kind = CatalogSourceKind.CUSTOM_URL,
                requireV1 = false,
            )
        }

        if (!activeSettings.isConfigured) {
            return@withContext CatalogSyncResult(silentNotFound = true)
        }

        // Step 1: /.well-known/rw-player.json (5s 超时)
        val wellKnownUrl = probeWellKnown(activeSettings)
        if (!wellKnownUrl.isNullOrBlank()) {
            val res = fetchFromUrl(
                url = wellKnownUrl,
                token = activeSettings.catalogToken.ifBlank { activeSettings.token },
                usingOpenListJwt = activeSettings.catalogToken.isBlank(),
                settings = activeSettings,
                kind = CatalogSourceKind.AUTO_DISCOVERED,
                requireV1 = true,
            )
            if (res.ok && !res.silentNotFound) return@withContext res
        }

        // Step 2: 同主域名推导 catalog.<rest>/rw_catalog.json
        val siblingUrl = deriveSiblingCatalogUrl(activeSettings.baseUrl)
        if (!siblingUrl.isNullOrBlank() && siblingUrl != wellKnownUrl) {
            val res = fetchFromUrl(
                url = siblingUrl,
                token = activeSettings.catalogToken.ifBlank { activeSettings.token },
                usingOpenListJwt = activeSettings.catalogToken.isBlank(),
                settings = activeSettings,
                kind = CatalogSourceKind.AUTO_DISCOVERED,
                requireV1 = true,
            )
            if (res.ok && !res.silentNotFound) return@withContext res
        }

        // Step 3: 静默兜底 OpenList 根目录 /rw_catalog.json
        return@withContext fetchFromOpenListRoot(activeSettings)
    }

    fun loadCachedCatalog(): CatalogSyncResult? {
        val dir = cacheDir ?: return null
        val jsonFile = File(dir, "catalog_cache.json")
        if (!jsonFile.exists() || jsonFile.length() <= 0L) return null
        return runCatching {
            val raw = jsonFile.readText(Charsets.UTF_8)
            val metaFile = File(dir, "catalog_cache.meta.json")
            val meta = if (metaFile.exists()) {
                runCatching { json.parseToJsonElement(metaFile.readText(Charsets.UTF_8)).jsonObject }.getOrNull()
            } else {
                null
            }
            val catalogUrl = meta?.get("catalog_url")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val kindName = meta?.get("source_kind")?.jsonPrimitive?.contentOrNull.orEmpty()
            val kind = runCatching { CatalogSourceKind.valueOf(kindName) }.getOrDefault(CatalogSourceKind.AUTO_DISCOVERED)
            val parsed = parseCatalogJson(raw, requireV1 = false).copy(catalogUrl = catalogUrl)
            CatalogSyncResult(
                catalog = parsed,
                sourceKind = kind,
                catalogUrl = catalogUrl,
            )
        }.getOrNull()
    }

    fun diskCacheSizeBytes(): Long {
        val dir = cacheDir ?: return 0L
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun clearDiskCache() {
        val dir = cacheDir ?: return
        runCatching { if (dir.exists()) dir.deleteRecursively() }
    }

    private fun saveCachedCatalog(
        rawJson: String,
        catalogUrl: String?,
        sourceKind: CatalogSourceKind,
        etag: String?,
    ) {
        val dir = cacheDir ?: return
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            File(dir, "catalog_cache.json").writeText(rawJson, Charsets.UTF_8)
            val metaObj = kotlinx.serialization.json.buildJsonObject {
                if (!catalogUrl.isNullOrBlank()) put("catalog_url", kotlinx.serialization.json.JsonPrimitive(catalogUrl))
                put("source_kind", kotlinx.serialization.json.JsonPrimitive(sourceKind.name))
                if (!etag.isNullOrBlank()) put("etag", kotlinx.serialization.json.JsonPrimitive(etag))
            }
            File(dir, "catalog_cache.meta.json").writeText(metaObj.toString(), Charsets.UTF_8)
        }
    }

    private fun readCachedEtagFor(url: String): String? {
        val dir = cacheDir ?: return null
        val metaFile = File(dir, "catalog_cache.meta.json")
        if (!metaFile.exists()) return null
        return runCatching {
            val meta = json.parseToJsonElement(metaFile.readText(Charsets.UTF_8)).jsonObject
            val cachedUrl = meta["catalog_url"]?.jsonPrimitive?.contentOrNull
            if (cachedUrl == url) meta["etag"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } else null
        }.getOrNull()
    }

    suspend fun loadMusicDirectory(
        settings: AppSettings,
        dirPath: String = settings.musicRootPath,
    ): Result<MusicDirectoryListing> = runCatching {
        val normDir = AppSettings.normalizePath(dirPath.ifBlank { AppSettings.DEFAULT_MUSIC_ROOT_PATH })
        val listing = openListClient.listDir(settings, normDir, perPage = 500)
        val lrcByStem = mutableMapOf<String, String>()
        var folderCoverPath: String? = null

        for (entry in listing.entries) {
            if (entry.isDir) continue
            val lower = entry.name.lowercase()
            val fullPath = AppSettings.normalizePath(if (normDir == "/") "/${entry.name}" else "$normDir/${entry.name}")
            if (lower.endsWith(".lrc")) {
                val stem = entry.name.substringBeforeLast('.').lowercase()
                lrcByStem[stem] = fullPath
            } else if (folderCoverPath == null &&
                (lower == "cover.jpg" || lower == "cover.jpeg" || lower == "cover.png" || lower == "cover.webp" ||
                    lower == "folder.jpg" || lower == "folder.jpeg" || lower == "folder.png" || lower == "folder.webp" ||
                    lower == "front.jpg" || lower == "front.jpeg" || lower == "front.png" || lower == "front.webp")
            ) {
                folderCoverPath = fullPath
            }
        }

        val folders = listing.entries
            .filter { it.isDir }
            .sortedWith { a, b -> CatalogViewHelpers.naturalCompare(a.name, b.name) }
            .map { entry ->
                val fullPath = AppSettings.normalizePath(if (normDir == "/") "/${entry.name}" else "$normDir/${entry.name}")
                MusicSubFolder(name = entry.name, fullPath = fullPath)
            }

        val tracks = listing.entries
            .filter { !it.isDir && it.isAudio }
            .sortedWith { a, b -> CatalogViewHelpers.naturalCompare(a.name, b.name) }
            .map { entry ->
                val fullPath = AppSettings.normalizePath(if (normDir == "/") "/${entry.name}" else "$normDir/${entry.name}")
                val stem = entry.name.substringBeforeLast('.').lowercase()
                MusicTrack(
                    title = entry.name.substringBeforeLast('.').ifBlank { entry.name },
                    fileName = entry.name,
                    filePath = fullPath,
                    sizeBytes = entry.size,
                    formatLabel = formatLabelForAudio(entry.name),
                    lrcPath = lrcByStem[stem],
                    coverPath = folderCoverPath,
                )
            }

        MusicDirectoryListing(
            currentPath = normDir,
            folders = folders,
            tracks = tracks,
            coverPath = folderCoverPath,
            refreshedToken = listing.refreshedToken,
        )
    }

    suspend fun loadMusicTracks(settings: AppSettings): Result<Pair<List<MusicTrack>, String?>> =
        loadMusicDirectory(settings, settings.musicRootPath).map { it.tracks to it.refreshedToken }

    suspend fun fetchTextFromProxyUrl(url: String, maxBytes: Int = 512 * 1024): String? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", OpenListClient.USER_AGENT)
                .get()
                .build()
            openListClient.httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val bytes = resp.body?.bytes() ?: return@runCatching null
                if (bytes.size > maxBytes) {
                    String(bytes, 0, maxBytes, Charsets.UTF_8)
                } else {
                    String(bytes, Charsets.UTF_8)
                }
            }
        }.getOrNull()
    }

    private fun probeWellKnown(settings: AppSettings): String? {
        val base = AppSettings.normalizeBaseUrl(settings.baseUrl)
        val uri = "$base/.well-known/rw-player.json"
        val headers = mutableMapOf("Accept" to "application/json")
        val token = settings.catalogToken.ifBlank { settings.token }
        if (token.isNotBlank()) headers["Authorization"] = "Bearer $token"

        return runCatching {
            val shortClient = openListClient.httpClient.newBuilder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            val (code, body) = getFollowingRedirectsSafely(shortClient, uri, headers)
            if (code !in 200..299) return null
            val obj = json.parseToJsonElement(body).jsonObject
            obj["catalog_url"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf {
                it.startsWith("http://") || it.startsWith("https://")
            }
        }.getOrNull()
    }

    private suspend fun fetchFromUrl(
        url: String,
        token: String,
        usingOpenListJwt: Boolean,
        settings: AppSettings,
        kind: CatalogSourceKind,
        requireV1: Boolean,
    ): CatalogSyncResult {
        var activeToken = token
        var refreshedToken: String? = null
        return try {
            val headers = mutableMapOf("Accept" to "application/json")
            if (activeToken.isNotBlank()) headers["Authorization"] = "Bearer $activeToken"
            readCachedEtagFor(url)?.let { headers["If-None-Match"] = it }

            var (code, body, respEtag) = getFollowingRedirectsSafelyWithEtag(openListClient.httpClient, url, headers)
            if (code == 401 && usingOpenListJwt && settings.canLoginOpenList) {
                activeToken = openListClient.login(settings.baseUrl, settings.username, settings.password)
                refreshedToken = activeToken
                headers["Authorization"] = "Bearer $activeToken"
                val retry = getFollowingRedirectsSafelyWithEtag(openListClient.httpClient, url, headers)
                code = retry.first
                body = retry.second
                respEtag = retry.third
            }

            when {
                code == 304 -> {
                    val cached = loadCachedCatalog()
                    if (cached != null && cached.catalog.items.isNotEmpty()) {
                        cached.copy(sourceKind = kind, catalogUrl = url, refreshedToken = refreshedToken)
                    } else {
                        CatalogSyncResult(sourceKind = kind, catalogUrl = url, refreshedToken = refreshedToken)
                    }
                }
                code == 404 -> CatalogSyncResult(
                    sourceKind = kind,
                    catalogUrl = url,
                    silentNotFound = true,
                    refreshedToken = refreshedToken,
                    errorMessage = if (kind == CatalogSourceKind.CUSTOM_URL) "未找到索引文件（HTTP 404）" else null,
                )
                code !in 200..299 -> CatalogSyncResult(
                    sourceKind = kind,
                    catalogUrl = url,
                    refreshedToken = refreshedToken,
                    errorMessage = "拉取索引失败（HTTP $code）",
                )
                else -> {
                    val parsed = parseCatalogJson(body, requireV1 = requireV1).copy(catalogUrl = url)
                    saveCachedCatalog(body, url, kind, respEtag)
                    CatalogSyncResult(
                        catalog = parsed,
                        sourceKind = kind,
                        catalogUrl = url,
                        refreshedToken = refreshedToken,
                    )
                }
            }
        } catch (t: Throwable) {
            CatalogSyncResult(
                sourceKind = kind,
                catalogUrl = url,
                refreshedToken = refreshedToken,
                errorMessage = "同步索引失败：${OpenListClient.formatFriendlyError(t)}",
            )
        }
    }

    private suspend fun fetchFromOpenListRoot(settings: AppSettings): CatalogSyncResult {
        return try {
            val (info, refreshedToken) = openListClient.getFileInfo(settings, "/rw_catalog.json")
            if (info.rawUrl.isBlank()) {
                return CatalogSyncResult(
                    sourceKind = CatalogSourceKind.OPENLIST_ROOT,
                    silentNotFound = true,
                    refreshedToken = refreshedToken,
                )
            }
            // 直连 raw_url：严禁携带 Authorization / Referer / Cookie
            val (code, body) = getFollowingRedirectsSafely(
                openListClient.httpClient,
                info.rawUrl,
                mapOf("Accept" to "application/json"),
            )
            if (code == 404) {
                return CatalogSyncResult(
                    sourceKind = CatalogSourceKind.OPENLIST_ROOT,
                    silentNotFound = true,
                    refreshedToken = refreshedToken,
                )
            }
            if (code !in 200..299) {
                return CatalogSyncResult(
                    sourceKind = CatalogSourceKind.OPENLIST_ROOT,
                    refreshedToken = refreshedToken,
                    errorMessage = "读取 /rw_catalog.json 失败（HTTP $code）",
                )
            }
            CatalogSyncResult(
                catalog = parseCatalogJson(body, requireV1 = false),
                sourceKind = CatalogSourceKind.OPENLIST_ROOT,
                refreshedToken = refreshedToken,
            )
        } catch (e: OpenListApiException) {
            val msg = e.message.orEmpty().lowercase()
            val missing = e.code == 404 || msg.contains("not found") || msg.contains("不存在")
            if (missing) {
                CatalogSyncResult(
                    sourceKind = CatalogSourceKind.OPENLIST_ROOT,
                    silentNotFound = true,
                )
            } else {
                CatalogSyncResult(
                    sourceKind = CatalogSourceKind.OPENLIST_ROOT,
                    errorMessage = "检测 /rw_catalog.json 失败：${e.message.orEmpty()}",
                )
            }
        } catch (t: Throwable) {
            CatalogSyncResult(
                sourceKind = CatalogSourceKind.OPENLIST_ROOT,
                errorMessage = "拉取 /rw_catalog.json 失败：${OpenListClient.formatFriendlyError(t)}",
            )
        }
    }

    /** 手动跟随 302，跨站跳转强制剥离敏感头（严守 PLAN.md 红线 3）。 */
    private fun getFollowingRedirectsSafely(
        client: OkHttpClient,
        initialUrl: String,
        headers: Map<String, String>,
    ): Pair<Int, String> {
        val (code, body, _) = getFollowingRedirectsSafelyWithEtag(client, initialUrl, headers)
        return code to body
    }

    private fun getFollowingRedirectsSafelyWithEtag(
        client: OkHttpClient,
        initialUrl: String,
        headers: Map<String, String>,
    ): Triple<Int, String, String?> {
        var currentUrl = initialUrl
        val activeHeaders = headers.toMutableMap()

        for (hop in 0..MAX_REDIRECTS) {
            val reqBuilder = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", OpenListClient.USER_AGENT)
                .get()
            activeHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

            client.newCall(reqBuilder.build()).execute().use { resp ->
                val code = resp.code
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val location = resp.header("Location")?.trim().orEmpty()
                    if (location.isEmpty() || hop == MAX_REDIRECTS) {
                        return Triple(code, "", null)
                    }
                    val nextUrl = URI(currentUrl).resolve(location).toString()
                    if (!RwImageLoader.isSameOrigin(currentUrl, nextUrl)) {
                        activeHeaders.keys.removeAll { it.lowercase() in SENSITIVE_HEADERS }
                    }
                    currentUrl = nextUrl
                } else {
                    return Triple(code, resp.body?.string().orEmpty(), resp.header("ETag"))
                }
            }
        }
        return Triple(500, "", null)
    }
}
