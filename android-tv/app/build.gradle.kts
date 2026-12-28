import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// 优先从 android-tv/key.properties 读取正式 Release 签名配置，其次支持环境变量注入。
// 若两者均未就绪则优雅回退至 debug 签名且不打印任何密码信息。
val keystorePropertiesFile = rootProject.file("key.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        FileInputStream(keystorePropertiesFile).use { load(it) }
    }
}

val releaseStoreFilePath: String? = keystoreProperties.getProperty("storeFile")
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: System.getenv("RW_KEYSTORE_FILE")?.trim()?.takeIf { it.isNotEmpty() }
val releaseStorePassword: String? = keystoreProperties.getProperty("storePassword")
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: System.getenv("RW_KEYSTORE_PASSWORD")?.trim()?.takeIf { it.isNotEmpty() }
val releaseKeyAlias: String? = keystoreProperties.getProperty("keyAlias")
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: System.getenv("RW_KEY_ALIAS")?.trim()?.takeIf { it.isNotEmpty() }
val releaseKeyPassword: String? = keystoreProperties.getProperty("keyPassword")
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: System.getenv("RW_KEY_PASSWORD")?.trim()?.takeIf { it.isNotEmpty() }

val resolvedReleaseStoreFile = releaseStoreFilePath?.let { path ->
    val candidate = file(path)
    if (candidate.exists()) candidate else rootProject.file(path).takeIf { it.exists() }
}

val hasReleaseSigning = resolvedReleaseStoreFile != null &&
    releaseStorePassword != null &&
    releaseKeyAlias != null &&
    releaseKeyPassword != null

if (!hasReleaseSigning) {
    logger.lifecycle("[RwPlayer-TV] 未检测到正式 Release 签名配置（android-tv/key.properties 或 RW_KEYSTORE_*），本次将回退 debug 签名。")
} else {
    logger.lifecycle("[RwPlayer-TV] 已加载正式 Release 签名库：${resolvedReleaseStoreFile?.name}")
}

android {
    namespace = "io.github.ryanwang2333.rw_player"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "io.github.ryanwang2333.rw_player"
        minSdk = 24
        targetSdk = 36
        versionCode = 10
        versionName = "0.3.8-tv"

        ndk {
            // 严格仅保留双 ABI，严禁混入 x86 / x86_64
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = resolvedReleaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        jniLibs {
            // 保持未压缩 .so 存放，确保 Android 15+ 16 KB 页对齐
            useLegacyPackaging = false
            // 若多个依赖同时携带 libc++_shared.so，仅保留首份
            pickFirsts += listOf("**/libc++_shared.so")
        }
        resources {
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
            )
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    // Compose & Jetpack Compose for TV
    val composeBom = platform("androidx.compose:compose-bom:2026.03.01")
    implementation(composeBom)
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.tv:tv-material:1.1.0")
    implementation("androidx.tv:tv-foundation:1.0.0")

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // 网络与 JSON 序列化（轻量纯原生数据层）
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.10.0")

    // Coil 图片加载（TV 内存分档硬控，复用 OkHttpClient）
    implementation("io.coil-kt:coil-compose:2.7.0")

    // 纯 Java QR 码生成（用于局域网扫码配对与离线配置导出，零 native .so）
    implementation("com.google.zxing:core:3.5.3")

    // Media3 + Jellyfin FFmpeg 软解扩展 + libass 特效字幕
    val media3Version = "1.11.2"
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")
    implementation("androidx.media3:media3-session:$media3Version")
    implementation("androidx.media3:media3-datasource:$media3Version")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1")
    implementation("io.github.peerless2012:ass-media:0.6.0-rc01")

    // 单元测试
    testImplementation("junit:junit:4.13.2")
}
