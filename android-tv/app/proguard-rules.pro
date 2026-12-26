# ==================== JNI 通用保活 ====================
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# ==================== Rust core-proxy JNI 桥 ====================
-keep class io.github.ryanwang2333.rw_player.proxy.CoreProxyNative { *; }
-keep class io.github.ryanwang2333.rw_player.proxy.CoreProxyNative$* { *; }

# ==================== Jellyfin Media3 FFmpeg 扩展 ====================
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keep class androidx.media3.decoder.SimpleDecoderOutputBuffer { *; }
-keep class androidx.media3.decoder.DecoderInputBuffer { *; }
-keep class androidx.media3.decoder.DecoderOutputBuffer { *; }

# ==================== ass-media & ass-kt (libass-android) ====================
-keep class io.github.peerless2012.ass.** { *; }
-keepclassmembers class io.github.peerless2012.ass.** { *; }

# ==================== Media3 反射加载类与 AssMatroskaExtractor 钩子 ====================
-keep class androidx.media3.extractor.mkv.MatroskaExtractor { *; }
-keep class androidx.media3.extractor.mkv.MatroskaExtractor$Track { *; }
-keep class androidx.media3.extractor.DefaultExtractorsFactory { *; }
-keep class androidx.media3.exoplayer.DefaultRenderersFactory { *; }
-keep class androidx.media3.exoplayer.audio.** { *; }
-keep class * implements androidx.media3.exoplayer.Renderer {
    public <init>(...);
}
-keep class * implements androidx.media3.extractor.Extractor {
    public <init>(...);
}

# ==================== kotlinx.serialization ====================
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class io.github.ryanwang2333.rw_player.data.**$$serializer { *; }
-keepclassmembers class io.github.ryanwang2333.rw_player.data.** {
    *** Companion;
}
-keepclasseswithmembers class io.github.ryanwang2333.rw_player.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ==================== OkHttp3 / Okio ====================
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }

# ==================== Coil 图片加载 ====================
-keep class coil.** { *; }
-keep interface coil.** { *; }
-keep class * implements coil.util.Logger { *; }
-dontwarn coil.**

# ==================== RwPlayer 原生模块 & 跨边界数据类 ====================
-keep class io.github.ryanwang2333.rw_player.data.** { *; }
-keep class io.github.ryanwang2333.rw_player.player.** { *; }
-keep class io.github.ryanwang2333.rw_player.audio.** { *; }
-keep class io.github.ryanwang2333.rw_player.device.** { *; }
-keep class io.github.ryanwang2333.rw_player.external.** { *; }
-keep class io.github.ryanwang2333.rw_player.update.** { *; }

# Parcelable / Serializable 数据边界保活
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# 保留异常堆栈行号，便于 Release Logcat 精准排查
-keepattributes SourceFile,LineNumberTable
-keepattributes Signature,*Annotation*,EnclosingMethod,InnerClasses
