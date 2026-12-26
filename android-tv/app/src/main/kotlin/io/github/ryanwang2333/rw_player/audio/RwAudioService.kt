package io.github.ryanwang2333.rw_player.audio

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * 独立后台无损音乐播放服务（基于 Media3 `MediaSessionService`）。
 *
 * - 使用 `EXTENSION_RENDERER_MODE_ON`（严禁 `PREFER`）自动承接 Jellyfin FFmpeg 软解 ALAC/FLAC/APE 等；
 * - 支持完整队列（天然启用 FLAC / WAV / MP3 / AAC / Opus 无缝衔接 Gapless）；
 * - 通过 `MediaSession.Callback` 还原 `localConfiguration` 与 `ClippingConfiguration`（CUE 整轨分轨）；
 * - 自动响应蓝牙/红外遥控器系统媒体键，并向 `AudioBridge` 实时回报音频编码、采样率、位深与错误状态。
 */
@OptIn(UnstableApi::class)
class RwAudioService : MediaSessionService() {
    companion object {
        const val EXTRA_CLIP_START_MS = "rwplayer.clipStartMs"
        const val EXTRA_CLIP_END_MS = "rwplayer.clipEndMs"
        const val EXTRA_SOURCE_URL = "rwplayer.sourceUrl"

        private const val MIN_BUFFER_MS = 15_000
        private const val MAX_BUFFER_MS = 30_000
        private const val BUFFER_FOR_PLAYBACK_MS = 1_500
        private const val BUFFER_FOR_REBUFFER_MS = 3_000
        private const val TARGET_BUFFER_BYTES = 12 * 1024 * 1024

        fun resolvePlayableMediaItem(item: MediaItem): MediaItem {
            val extras = item.requestMetadata.extras ?: Bundle.EMPTY
            val fallbackUri = extras.getString(EXTRA_SOURCE_URL)
                ?.takeIf { it.isNotBlank() }
                ?.let(Uri::parse)
            val uri = item.localConfiguration?.uri
                ?: item.requestMetadata.mediaUri
                ?: fallbackUri
                ?: return item

            val rawClipStart = if (extras.containsKey(EXTRA_CLIP_START_MS)) {
                extras.getLong(EXTRA_CLIP_START_MS, 0L)
            } else {
                item.clippingConfiguration.startPositionMs
            }
            val safeClipStart = rawClipStart.coerceAtLeast(0L)

            val rawClipEnd = if (extras.containsKey(EXTRA_CLIP_END_MS)) {
                extras.getLong(EXTRA_CLIP_END_MS, C.TIME_END_OF_SOURCE)
            } else {
                item.clippingConfiguration.endPositionMs
            }

            val builder = item.buildUpon().setUri(uri)
            if (safeClipStart > 0L || (rawClipEnd != C.TIME_END_OF_SOURCE && rawClipEnd > safeClipStart)) {
                val clipBuilder = MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(safeClipStart)
                if (rawClipEnd != C.TIME_END_OF_SOURCE && rawClipEnd > safeClipStart) {
                    clipBuilder.setEndPositionMs(rawClipEnd)
                }
                builder.setClippingConfiguration(clipBuilder.build())
            }
            return builder.build()
        }

        fun buildMediaItem(
            url: String,
            title: String,
            artist: String,
            album: String,
            artworkUrl: String?,
            clipStartMs: Long,
            clipEndMs: Long?,
            durationMs: Long?,
        ): MediaItem {
            val uri = Uri.parse(url)
            val safeClipStart = clipStartMs.coerceAtLeast(0L)
            val validClipEnd = clipEndMs?.takeIf { it > safeClipStart }

            val metadataBuilder = MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
            if (!artworkUrl.isNullOrBlank()) {
                metadataBuilder.setArtworkUri(Uri.parse(artworkUrl))
            }
            if (durationMs != null && durationMs > 0L) {
                metadataBuilder.setDurationMs(durationMs)
            }

            val extras = Bundle().apply {
                putString(EXTRA_SOURCE_URL, url)
                putLong(EXTRA_CLIP_START_MS, safeClipStart)
                if (validClipEnd != null) {
                    putLong(EXTRA_CLIP_END_MS, validClipEnd)
                } else {
                    putLong(EXTRA_CLIP_END_MS, C.TIME_END_OF_SOURCE)
                }
            }

            val requestMetadata = MediaItem.RequestMetadata.Builder()
                .setMediaUri(uri)
                .setExtras(extras)
                .build()

            val itemBuilder = MediaItem.Builder()
                .setMediaId(if (safeClipStart > 0L || validClipEnd != null) "$url#${safeClipStart}-${validClipEnd ?: "end"}" else url)
                .setUri(uri)
                .setMediaMetadata(metadataBuilder.build())
                .setRequestMetadata(requestMetadata)

            if (safeClipStart > 0L || validClipEnd != null) {
                val clipBuilder = MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(safeClipStart)
                if (validClipEnd != null) {
                    clipBuilder.setEndPositionMs(validClipEnd)
                }
                itemBuilder.setClippingConfiguration(clipBuilder.build())
            }
            return itemBuilder.build()
        }
    }

    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null

    private val playerListener = object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            for (group in tracks.groups) {
                if (group.type != C.TRACK_TYPE_AUDIO || !group.isSelected) continue
                for (i in 0 until group.length) {
                    if (!group.isTrackSelected(i)) continue
                    val fmt = group.getTrackFormat(i)
                    AudioBridge.onAudioFormatChanged(
                        codec = fmt.sampleMimeType ?: fmt.codecs.orEmpty(),
                        sampleRate = fmt.sampleRate.takeIf { it > 0 } ?: 0,
                        bitrate = fmt.bitrate.takeIf { it > 0 } ?: 0,
                        channelCount = fmt.channelCount.takeIf { it > 0 } ?: 0,
                        pcmEncoding = fmt.pcmEncoding,
                    )
                    return
                }
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val p = player ?: return
            AudioBridge.onServiceStateSnapshot(
                playbackState = playbackState,
                isPlaying = p.isPlaying,
                currentIndex = p.currentMediaItemIndex,
                positionMs = p.currentPosition,
                durationMs = p.duration,
                bufferedPositionMs = p.bufferedPosition,
                repeatMode = p.repeatMode,
                shuffleMode = p.shuffleModeEnabled,
                volume = p.volume.toDouble(),
            )
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val p = player ?: return
            AudioBridge.onServiceStateSnapshot(
                playbackState = p.playbackState,
                isPlaying = isPlaying,
                currentIndex = p.currentMediaItemIndex,
                positionMs = p.currentPosition,
                durationMs = p.duration,
                bufferedPositionMs = p.bufferedPosition,
                repeatMode = p.repeatMode,
                shuffleMode = p.shuffleModeEnabled,
                volume = p.volume.toDouble(),
            )
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val p = player ?: return
            AudioBridge.onAudioFormatReset()
            AudioBridge.onServiceStateSnapshot(
                playbackState = p.playbackState,
                isPlaying = p.isPlaying,
                currentIndex = p.currentMediaItemIndex,
                positionMs = p.currentPosition,
                durationMs = p.duration,
                bufferedPositionMs = p.bufferedPosition,
                repeatMode = p.repeatMode,
                shuffleMode = p.shuffleModeEnabled,
                volume = p.volume.toDouble(),
            )
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            val p = player ?: return
            AudioBridge.onServiceStateSnapshot(
                playbackState = p.playbackState,
                isPlaying = p.isPlaying,
                currentIndex = p.currentMediaItemIndex,
                positionMs = p.currentPosition,
                durationMs = p.duration,
                bufferedPositionMs = p.bufferedPosition,
                repeatMode = repeatMode,
                shuffleMode = p.shuffleModeEnabled,
                volume = p.volume.toDouble(),
            )
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            val p = player ?: return
            AudioBridge.onServiceStateSnapshot(
                playbackState = p.playbackState,
                isPlaying = p.isPlaying,
                currentIndex = p.currentMediaItemIndex,
                positionMs = p.currentPosition,
                durationMs = p.duration,
                bufferedPositionMs = p.bufferedPosition,
                repeatMode = p.repeatMode,
                shuffleMode = shuffleModeEnabled,
                volume = p.volume.toDouble(),
            )
        }

        override fun onPlayerError(error: PlaybackException) {
            val code = error.errorCodeName
            val message = error.localizedMessage?.takeIf { it.isNotBlank() }
                ?: error.message
                ?: "音频播放失败 ($code)"
            AudioBridge.onServiceError(code = code, message = message)
        }
    }

    private val sessionCallback = object : MediaSession.Callback {
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> {
            val resolved = mediaItems.mapTo(ArrayList(mediaItems.size)) {
                resolvePlayableMediaItem(it)
            }
            return Futures.immediateFuture(resolved)
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val resolved = mediaItems.mapTo(ArrayList(mediaItems.size)) {
                resolvePlayableMediaItem(it)
            }
            val safeStartIndex = if (resolved.isEmpty()) {
                C.INDEX_UNSET
            } else {
                startIndex.coerceIn(0, resolved.lastIndex)
            }
            val safeStartPos = startPositionMs.coerceAtLeast(0L)
            return Futures.immediateFuture(
                MediaSession.MediaItemsWithStartPosition(resolved, safeStartIndex, safeStartPos),
            )
        }
    }

    override fun onCreate() {
        super.onCreate()

        val renderersFactory = DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                MIN_BUFFER_MS,
                MAX_BUFFER_MS,
                BUFFER_FOR_PLAYBACK_MS,
                BUFFER_FOR_REBUFFER_MS,
            )
            .setTargetBufferBytes(TARGET_BUFFER_BYTES)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val exoPlayer = ExoPlayer.Builder(this, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        exoPlayer.addListener(playerListener)

        player = exoPlayer
        mediaSession = MediaSession.Builder(this, exoPlayer)
            .setCallback(sessionCallback)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0 || p.playbackState == Player.STATE_ENDED) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        mediaSession?.run {
            player.removeListener(playerListener)
            player.release()
            release()
        }
        mediaSession = null
        player = null
        super.onDestroy()
    }
}
