# Jellyfin Media3 FFmpeg audio decoder
-keep class androidx.media3.decoder.ffmpeg.** { *; }

# ass-media & ass-kt (libass-android) full keep for JNI callbacks, Companion objects, and reflection hooks
-keep class io.github.peerless2012.ass.** { *; }

# Media3 MatroskaExtractor & Track full keep for AssMatroskaExtractor reflection hooks
-keep class androidx.media3.extractor.mkv.MatroskaExtractor { *; }
-keep class androidx.media3.extractor.mkv.MatroskaExtractor$Track { *; }

# Native player package full keep
-keep class io.github.ryanwang2333.rw_player.player.** { *; }
