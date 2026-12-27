package io.github.ryanwang2333.rw_player.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.ceil

@Serializable
data class WatchProgressRecord(
    @SerialName("file_path")
    val filePath: String,
    @SerialName("title")
    val title: String = "",
    @SerialName("subtitle")
    val subtitle: String = "",
    @SerialName("media_type")
    val mediaType: String = "movie",
    @SerialName("catalog_item_id")
    val catalogItemId: String? = null,
    @SerialName("poster_url")
    val posterUrl: String? = null,
    @SerialName("season_number")
    val seasonNumber: Int? = null,
    @SerialName("episode_number")
    val episodeNumber: Int? = null,
    @SerialName("position_ms")
    val positionMs: Long = 0L,
    @SerialName("duration_ms")
    val durationMs: Long = 0L,
    @SerialName("updated_at_ms")
    val updatedAtMs: Long = 0L,
    @SerialName("force_completed")
    val forceCompleted: Boolean = false,
) {
    val normalizedPath: String
        get() = AppSettings.normalizePath(filePath)

    val ratio: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val isCompleted: Boolean
        get() = forceCompleted || UserLibraryLogic.isCompleted(positionMs, durationMs)

    val isResumable: Boolean
        get() = !isCompleted && UserLibraryLogic.isResumable(positionMs, durationMs)

    val remainingMinutes: Int
        get() {
            if (durationMs <= 0L || positionMs >= durationMs) return 0
            return ceil((durationMs - positionMs) / 60_000.0).toInt().coerceAtLeast(1)
        }
}

@Serializable
data class FavoriteRecord(
    @SerialName("path")
    val path: String,
    @SerialName("is_dir")
    val isDir: Boolean = false,
    @SerialName("title")
    val title: String = "",
    @SerialName("catalog_item_id")
    val catalogItemId: String? = null,
    @SerialName("added_at_ms")
    val addedAtMs: Long = 0L,
) {
    val normalizedPath: String
        get() = AppSettings.normalizePath(path)
}

@Serializable
data class SeriesSubtitlePref(
    @SerialName("source_type")
    val sourceType: String = "embedded",
    @SerialName("language")
    val language: String? = null,
    @SerialName("title")
    val title: String? = null,
    @SerialName("keywords")
    val keywords: List<String> = emptyList(),
    @SerialName("track_index")
    val trackIndex: Int? = null,
    @SerialName("external_ext")
    val externalExt: String? = null,
    @SerialName("updated_at_ms")
    val updatedAtMs: Long = 0L,
)

@Serializable
data class UserLibraryState(
    @SerialName("progress_map")
    val progressMap: Map<String, WatchProgressRecord> = emptyMap(),
    @SerialName("favorites")
    val favorites: List<FavoriteRecord> = emptyList(),
    @SerialName("series_subtitle_prefs")
    val seriesSubtitlePrefs: Map<String, SeriesSubtitlePref> = emptyMap(),
    @SerialName("liked_music_paths")
    val likedMusicPaths: List<String> = emptyList(),
    @SerialName("liked_music_tracks")
    val likedMusicTracks: Map<String, LikedMusicMeta> = emptyMap(),
    @SerialName("music_play_mode")
    val musicPlayMode: String = MUSIC_MODE_SEQUENCE,
) {
    companion object {
        const val MUSIC_MODE_SEQUENCE = "sequence"
        const val MUSIC_MODE_REPEAT_ONE = "repeat_one"
        const val MUSIC_MODE_SHUFFLE = "shuffle"
    }
}

@Serializable
data class LikedMusicMeta(
    @SerialName("title")
    val title: String,
    @SerialName("file_name")
    val fileName: String,
    @SerialName("file_path")
    val filePath: String,
    @SerialName("size_bytes")
    val sizeBytes: Long = 0L,
    @SerialName("format_label")
    val formatLabel: String = "AUDIO",
    @SerialName("lrc_path")
    val lrcPath: String? = null,
    @SerialName("cover_path")
    val coverPath: String? = null,
) {
    fun toMusicTrack(): MusicTrack = MusicTrack(
        title = title,
        fileName = fileName,
        filePath = AppSettings.normalizePath(filePath),
        sizeBytes = sizeBytes,
        formatLabel = formatLabel,
        lrcPath = lrcPath,
        coverPath = coverPath,
    )
}

data class CatalogResumeInfo(
    val seasonIndex: Int,
    val episodeIndex: Int,
    val season: CatalogSeason?,
    val episode: CatalogEpisode?,
    val filePath: String,
    val positionMs: Long,
    val durationMs: Long,
    val remainingMinutes: Int,
    val progressRatio: Float,
    val isResumable: Boolean,
    val isCompleted: Boolean,
)

data class MatchedFavoriteCatalog(
    val favorite: FavoriteRecord,
    val item: CatalogItem,
    val resume: CatalogResumeInfo?,
)

data class PartitionedFavorites(
    val catalogFavorites: List<MatchedFavoriteCatalog>,
    val fileFavorites: List<FavoriteRecord>,
)

/**
 * 纯 Kotlin 观看历史、收藏与片库进度映射规则（1:1 对齐 Windows 端，可完整 JVM 单元测试）。
 */
object UserLibraryLogic {
    const val COMPLETED_THRESHOLD = 0.92
    const val RESUME_MIN_POSITION_MS = 5_000L

    fun isCompleted(positionMs: Long, durationMs: Long): Boolean {
        if (durationMs <= 0L) return false
        return positionMs.toDouble() / durationMs.toDouble() >= COMPLETED_THRESHOLD
    }

    fun isResumable(positionMs: Long, durationMs: Long): Boolean {
        if (positionMs <= RESUME_MIN_POSITION_MS || durationMs <= 0L) return false
        return !isCompleted(positionMs, durationMs)
    }

    fun resolveResumeForItem(
        item: CatalogItem,
        progressMap: Map<String, WatchProgressRecord>,
    ): CatalogResumeInfo? {
        if (progressMap.isEmpty()) return null
        if (item.isMovie) {
            val path = item.filePath?.let(AppSettings::normalizePath) ?: return null
            val rec = progressMap[path] ?: return null
            return CatalogResumeInfo(
                seasonIndex = 0,
                episodeIndex = 0,
                season = null,
                episode = null,
                filePath = path,
                positionMs = rec.positionMs,
                durationMs = rec.durationMs,
                remainingMinutes = rec.remainingMinutes,
                progressRatio = rec.ratio,
                isResumable = rec.isResumable,
                isCompleted = rec.isCompleted,
            )
        }

        var bestRecord: WatchProgressRecord? = null
        var bestSeasonIdx = 0
        var bestEpisodeIdx = 0
        var bestSeason: CatalogSeason? = null
        var bestEp: CatalogEpisode? = null

        item.seasons.forEachIndexed { sIdx, season ->
            season.episodes.forEachIndexed { eIdx, ep ->
                val rec = progressMap[ep.normalizedPath] ?: return@forEachIndexed
                if (bestRecord == null || rec.updatedAtMs > bestRecord!!.updatedAtMs) {
                    bestRecord = rec
                    bestSeasonIdx = sIdx
                    bestEpisodeIdx = eIdx
                    bestSeason = season
                    bestEp = ep
                }
            }
        }
        val winner = bestRecord ?: return null
        return CatalogResumeInfo(
            seasonIndex = bestSeasonIdx,
            episodeIndex = bestEpisodeIdx,
            season = bestSeason,
            episode = bestEp,
            filePath = winner.normalizedPath,
            positionMs = winner.positionMs,
            durationMs = winner.durationMs,
            remainingMinutes = winner.remainingMinutes,
            progressRatio = winner.ratio,
            isResumable = winner.isResumable,
            isCompleted = winner.isCompleted,
        )
    }

    /**
     * 对齐桌面端 `RwCatalog.pickHeroItem`：
     * 优先选择当前分类下最近观看且未看完（进度 > 0 && < 92%）的条目；否则按最新/评分优先。
     */
    fun pickHeroItem(
        items: List<CatalogItem>,
        progressMap: Map<String, WatchProgressRecord>,
    ): CatalogItem? {
        if (items.isEmpty()) return null
        var bestContinueItem: CatalogItem? = null
        var bestUpdatedMs = -1L

        for (item in items) {
            val resume = resolveResumeForItem(item, progressMap) ?: continue
            if (resume.positionMs > 0L && !resume.isCompleted) {
                val updated = progressMap[resume.filePath]?.updatedAtMs ?: 0L
                if (updated > bestUpdatedMs) {
                    bestUpdatedMs = updated
                    bestContinueItem = item
                }
            }
        }
        return bestContinueItem ?: CatalogViewHelpers.pickHeroItemFromList(items)
    }

    /**
     * 1:1 对齐桌面端 `favorites_page.dart` 的 `partitionFavoritesWithCatalog`：
     * 匹配优先级：`item.filePath` > `episode.filePath` > `item.dirPath`。
     */
    fun partitionFavoritesWithCatalog(
        favorites: List<FavoriteRecord>,
        catalog: RwCatalog,
        progressMap: Map<String, WatchProgressRecord>,
    ): PartitionedFavorites {
        val sortedFavs = favorites.sortedByDescending { it.addedAtMs }
        val byFile = mutableMapOf<String, CatalogItem>()
        val byDir = mutableMapOf<String, CatalogItem>()

        for (item in catalog.items) {
            item.filePath?.let { byFile[AppSettings.normalizePath(it)] = item }
            item.dirPath?.let { byDir[AppSettings.normalizePath(it)] = item }
            for (s in item.seasons) {
                for (e in s.episodes) {
                    byFile[e.normalizedPath] = item
                }
            }
        }

        val matched = mutableListOf<MatchedFavoriteCatalog>()
        val seenItemIds = mutableSetOf<String>()
        val unmatched = mutableListOf<FavoriteRecord>()

        for (fav in sortedFavs) {
            val normPath = fav.normalizedPath
            val hit = byFile[normPath] ?: byDir[normPath]
                ?: fav.catalogItemId?.let { id -> catalog.items.firstOrNull { it.id == id } }
            if (hit != null) {
                if (seenItemIds.add(hit.id)) {
                    matched.add(
                        MatchedFavoriteCatalog(
                            favorite = fav,
                            item = hit,
                            resume = resolveResumeForItem(hit, progressMap),
                        ),
                    )
                }
            } else {
                unmatched.add(fav)
            }
        }
        return PartitionedFavorites(matched, unmatched)
    }

    fun favoriteKeyForCatalogItem(item: CatalogItem): String? {
        val raw = if (item.isMovie) item.filePath else (item.dirPath ?: item.seasons.firstOrNull()?.episodes?.firstOrNull()?.filePath)
        return raw?.takeIf { it.isNotBlank() }?.let(AppSettings::normalizePath)
    }

    fun isCatalogItemFavorite(item: CatalogItem, favorites: List<FavoriteRecord>): Boolean {
        val key = favoriteKeyForCatalogItem(item) ?: return false
        return favorites.any { it.normalizedPath == key || (item.id.isNotBlank() && it.catalogItemId == item.id) }
    }
}

/**
 * 本机加密个人媒体库（Android Keystore AES-256-GCM）：
 * 仅存储在本机，绝不向网盘写入任何文件。包含观看历史、收藏夹、红心歌单与目录字幕偏好记忆。
 */
class UserLibraryRepository(context: Context) {
    companion object {
        private const val TAG = "UserLibraryRepository"
        private const val PREFS_NAME = "rwplayer_tv_library_vault"
        private const val KEY_PAYLOAD = "encrypted_library_v1"
        private const val KEY_ALIAS = "rwplayer_tv_library_aes_gcm_v1"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LEN_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val MAX_HISTORY_ENTRIES = 240

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            isLenient = true
        }
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()
    private val _state = MutableStateFlow(loadInternal())
    val state: StateFlow<UserLibraryState> = _state.asStateFlow()

    fun getProgress(filePath: String): WatchProgressRecord? {
        val key = AppSettings.normalizePath(filePath)
        return _state.value.progressMap[key]
    }

    fun saveWatchProgress(
        filePath: String,
        title: String,
        subtitle: String = "",
        mediaType: String = "movie",
        catalogItemId: String? = null,
        posterUrl: String? = null,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        positionMs: Long,
        durationMs: Long,
        forceCompleted: Boolean = false,
    ) {
        if (filePath.isBlank()) return
        val normPath = AppSettings.normalizePath(filePath)
        val safePos = positionMs.coerceAtLeast(0L)
        val safeDur = durationMs.coerceAtLeast(0L)
        val now = System.currentTimeMillis()
        updateAndPersist { prev ->
            val old = prev.progressMap[normPath]
            val merged = WatchProgressRecord(
                filePath = normPath,
                title = title.ifBlank { old?.title ?: normPath.substringAfterLast('/') },
                subtitle = subtitle.ifBlank { old?.subtitle.orEmpty() },
                mediaType = mediaType.ifBlank { old?.mediaType ?: "movie" },
                catalogItemId = catalogItemId ?: old?.catalogItemId,
                posterUrl = posterUrl ?: old?.posterUrl,
                seasonNumber = seasonNumber ?: old?.seasonNumber,
                episodeNumber = episodeNumber ?: old?.episodeNumber,
                positionMs = if (forceCompleted && safeDur > 0L) safeDur else safePos,
                durationMs = if (safeDur > 0L) safeDur else (old?.durationMs ?: 0L),
                updatedAtMs = now,
                forceCompleted = forceCompleted || (safeDur > 0L && UserLibraryLogic.isCompleted(safePos, safeDur)),
            )
            val nextMap = prev.progressMap.toMutableMap()
            nextMap[normPath] = merged
            if (nextMap.size > MAX_HISTORY_ENTRIES) {
                val trimKeys = nextMap.values
                    .sortedBy { it.updatedAtMs }
                    .take(nextMap.size - MAX_HISTORY_ENTRIES)
                    .map { it.normalizedPath }
                trimKeys.forEach { nextMap.remove(it) }
            }
            prev.copy(progressMap = nextMap)
        }
    }

    fun removeProgress(filePath: String) {
        val normPath = AppSettings.normalizePath(filePath)
        updateAndPersist { prev ->
            val nextMap = prev.progressMap.toMutableMap()
            nextMap.remove(normPath)
            prev.copy(progressMap = nextMap)
        }
    }

    fun clearWatchHistory() {
        updateAndPersist { prev -> prev.copy(progressMap = emptyMap()) }
    }

    fun toggleFavoriteCatalogItem(item: CatalogItem): Boolean {
        val key = UserLibraryLogic.favoriteKeyForCatalogItem(item) ?: return false
        var added = false
        updateAndPersist { prev ->
            val exists = prev.favorites.any { it.normalizedPath == key || (item.id.isNotBlank() && it.catalogItemId == item.id) }
            val nextList = if (exists) {
                added = false
                prev.favorites.filterNot { it.normalizedPath == key || (item.id.isNotBlank() && it.catalogItemId == item.id) }
            } else {
                added = true
                listOf(
                    FavoriteRecord(
                        path = key,
                        isDir = !item.isMovie,
                        title = item.title,
                        catalogItemId = item.id.takeIf { it.isNotBlank() },
                        addedAtMs = System.currentTimeMillis(),
                    ),
                ) + prev.favorites
            }
            prev.copy(favorites = nextList)
        }
        return added
    }

    fun toggleFavoritePath(
        path: String,
        isDir: Boolean,
        title: String,
        catalogItemId: String? = null,
    ): Boolean {
        val norm = AppSettings.normalizePath(path)
        var added = false
        updateAndPersist { prev ->
            val exists = prev.favorites.any { it.normalizedPath == norm }
            val nextList = if (exists) {
                added = false
                prev.favorites.filterNot { it.normalizedPath == norm }
            } else {
                added = true
                listOf(
                    FavoriteRecord(
                        path = norm,
                        isDir = isDir,
                        title = title.ifBlank { norm.substringAfterLast('/') },
                        catalogItemId = catalogItemId,
                        addedAtMs = System.currentTimeMillis(),
                    ),
                ) + prev.favorites
            }
            prev.copy(favorites = nextList)
        }
        return added
    }

    fun getSeriesSubtitlePref(videoFilePath: String): SeriesSubtitlePref? {
        val dir = parentDirKey(videoFilePath)
        return _state.value.seriesSubtitlePrefs[dir]
    }

    fun saveSeriesSubtitlePref(videoFilePath: String, pref: SeriesSubtitlePref) {
        val dir = parentDirKey(videoFilePath)
        updateAndPersist { prev ->
            val next = prev.seriesSubtitlePrefs.toMutableMap()
            next[dir] = pref
            prev.copy(seriesSubtitlePrefs = next)
        }
    }

    fun toggleLikedMusic(track: MusicTrack): Boolean {
        val norm = AppSettings.normalizePath(track.filePath)
        var liked = false
        updateAndPersist { prev ->
            val exists = prev.likedMusicPaths.contains(norm)
            if (exists) {
                liked = false
                val nextTracks = prev.likedMusicTracks.toMutableMap().apply { remove(norm) }
                prev.copy(
                    likedMusicPaths = prev.likedMusicPaths.filterNot { it == norm },
                    likedMusicTracks = nextTracks,
                )
            } else {
                liked = true
                val nextTracks = prev.likedMusicTracks.toMutableMap().apply {
                    put(
                        norm,
                        LikedMusicMeta(
                            title = track.title,
                            fileName = track.fileName,
                            filePath = norm,
                            sizeBytes = track.sizeBytes,
                            formatLabel = track.formatLabel,
                            lrcPath = track.lrcPath,
                            coverPath = track.coverPath,
                        ),
                    )
                }
                prev.copy(
                    likedMusicPaths = listOf(norm) + prev.likedMusicPaths.filterNot { it == norm },
                    likedMusicTracks = nextTracks,
                )
            }
        }
        return liked
    }

    fun cycleMusicPlayMode(): String {
        var nextMode = UserLibraryState.MUSIC_MODE_SEQUENCE
        updateAndPersist { prev ->
            nextMode = when (prev.musicPlayMode) {
                UserLibraryState.MUSIC_MODE_SEQUENCE -> UserLibraryState.MUSIC_MODE_REPEAT_ONE
                UserLibraryState.MUSIC_MODE_REPEAT_ONE -> UserLibraryState.MUSIC_MODE_SHUFFLE
                else -> UserLibraryState.MUSIC_MODE_SEQUENCE
            }
            prev.copy(musicPlayMode = nextMode)
        }
        return nextMode
    }

    fun clearAll() {
        synchronized(lock) {
            prefs.edit().remove(KEY_PAYLOAD).apply()
            _state.value = UserLibraryState()
        }
    }

    private fun parentDirKey(videoFilePath: String): String {
        val norm = AppSettings.normalizePath(videoFilePath)
        return norm.substringBeforeLast('/').ifEmpty { "/" }
    }

    private inline fun updateAndPersist(transform: (UserLibraryState) -> UserLibraryState) {
        synchronized(lock) {
            val next = transform(_state.value)
            _state.value = next
            saveInternal(next)
        }
    }

    private fun loadInternal(): UserLibraryState {
        val encoded = prefs.getString(KEY_PAYLOAD, null)?.takeIf { it.isNotBlank() }
            ?: return UserLibraryState()
        return runCatching {
            val raw = Base64.decode(encoded, Base64.NO_WRAP)
            if (raw.size <= IV_LEN_BYTES) return UserLibraryState()
            val iv = raw.copyOfRange(0, IV_LEN_BYTES)
            val cipherText = raw.copyOfRange(IV_LEN_BYTES, raw.size)
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            }
            val plain = String(cipher.doFinal(cipherText), Charsets.UTF_8)
            json.decodeFromString<UserLibraryState>(plain)
        }.getOrElse { err ->
            Log.w(TAG, "Failed to decrypt user library, resetting: ${err.message}")
            UserLibraryState()
        }
    }

    private fun saveInternal(state: UserLibraryState) {
        runCatching {
            val plainBytes = json.encodeToString(state).toByteArray(Charsets.UTF_8)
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
        }.onFailure { err ->
            Log.w(TAG, "Failed to encrypt user library: ${err.message}")
        }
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
