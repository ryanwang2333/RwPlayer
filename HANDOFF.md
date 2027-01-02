# RW Player — 开发交接手册 (HANDOFF)

> 架构规范与协议红线见 [PLAN.md](./PLAN.md) · 公开介绍与构建步骤见 [README.md](./README.md)。  
> 本文档面向接手开发的工程师或 AI Agent，聚焦**当前代码状态、文件定位、构建验证方式、实测记录与硬性红线**。历史提交细节请直接查阅 `git log`。

---

## 1. 当前状态总览

- **当前活动分支**：`feat/android-tv-native`（固定 worktree：`C:\Users\Willard\Desktop\RwPlayer\.worktrees\tv`，基线 `main` / `7980323`）
- **最新里程碑**：已完成 **`v0.3.9-tv`（`versionCode = 11`）** 轻量本地崩溃日志落盘与诊断页展示（`RwCrashLog` + `RwPlayerApplication` 捕获未捕获异常写入 `filesDir/last_crash.txt` 并原样委托系统默认 handler，`DiagnosticsScreen` 展示摘要/设备信息/堆栈并支持一键清空）；此前 **`v0.3.8-tv`（`versionCode = 10`，Commit `2bb76c4`）** 完成播放稳定性与大文件缓冲修复（`core-proxy` 边收边吐零增量上游请求、`last_stream_error` 新会话清空、high 档代理池 320 MB / Exo 160 MB / 重缓冲门槛 4s、切外部播放器先释放硬解通道返回后重建、DV 解码失败自动切 `hdr10_only` 重试、右上角双 `DV` 徽章去重、错误弹窗详情扩至 8 行）；**`v0.3.7-tv`（`versionCode = 9`，Commit `c856731`）** 完成 `auto` 音轨“跟随片源”修复；**`v0.3.6-tv`（`versionCode = 8`，Commit `6d52c68`）** 完成片尾 `EOFException` 智能判定与诊断增强；**`v0.3.5-tv`（`versionCode = 7`，Commit `52d6992`）** 完成纯 Media3 多对象 PGS 解码与影院风全透明底 SRT 样式（真机实测通过）；`v0.3.4-tv`（`versionCode = 6`）完成 ASS 字幕全链路修复；`v0.3.3-tv`（`versionCode = 5`，Commit `374f6f7`）完成双层背景预取队列与双击退出焦点恢复
- **已完成里程碑（纯原生 Android TV，Jetpack Compose for TV）**：
  - **Step 1 / 1.1**：独立 Gradle + Compose for TV 工程、`core-proxy` Android JNI 桥与双 ABI 16 KB `.so`、纯 Kotlin `StateFlow`/`SharedFlow` 音视频桥（零 `io.flutter`）、R8 保活规则、`DoubleBackExitTracker` 退出胶囊。
  - **Step 2 / 2.1 / 2.2**：全局行级拓扑焦点框架 `RwTvFocusKit`、原生数据层（Keystore AES-256-GCM 设置库、`OpenListClient`、`CatalogRepository`、`ProxySessionCoordinator`）、影院级 Compose 播放器与 `RwTvTextField`（行内纯展示 + 独立弹窗原生 `EditText`）。
  - **Step 3 / 3.3.x**：1:1 复刻 Windows 桌面端 Cinema Dark（`#11131B` + `#B4C5FF`）固定展开侧边栏、5 列海报墙、Hero 横幅、类型/地区筛选、二级详请页与全局一致的 `PlaybackIconPillButton` 焦点设计语言。
  - **Step 4（`v0.3.0-tv` 全面收尾与 Windows 端对等补全）**：
    - **全套基础设施修复与增强**：`network_security_config.xml` 放行局域网明文 HTTP、`themes.xml` 改为 `#FF11131B` 消除冷启动白屏闪烁、`CoreProxyNative` 并发锁、`ProxyKeepAliveService` 空闲计时器 WakeLock 续期与空闲停服、`RwImageLoader` 跨源 301/302 敏感头净化拦截器、VSync 驱动 `RwShimmerBox`、`TvCapabilityProbe` 去弃用与 `AfrController` `1x..5x` 刷新率整数倍评分、`AudioBridge` 断连自愈与 JVM 单测兼容惰性 Handler、`TvSelfUpdater` GitHub Releases 自更新检查与完整性校验、`OpenListClient` 远端目录搜索自动登录/401 重试、`CatalogRepository` 本地目录缓存 + ETag 304 增量校验 + 音乐分层目录/封面/.lrc 解析。
    - **Windows 端数据与配对能力 1:1 补齐**：`UserLibraryRepository`（Keystore AES-256-GCM 加密库：观看进度/92%已看完/续播优先、收藏、喜欢音乐、播放模式、剧集字幕偏好）、`ConfigTransferCodec`（完全兼容桌面端 `rwplayer://import?v=2&d=...`，纯 Kotlin Base64Url 兼容 `minSdk = 24`）、`LanPairingServer` + `QrCodeImage`（局域网手机扫码配对，6 位 PIN + 3 分钟 TTL + `zxing:core` 零 `.so` 矢量二维码）、`SubtitleMatcher` & `LrcParser`。
    - **全页面对等重构**：新增 `SearchScreen`（全局搜索 + 远端网盘搜索）、`FavoritesScreen`、`HistoryScreen`、`FileBrowserScreen`；增强 `HomeMoviesScreen`（续播 Hero + 进度条 + 已看绿点 + 骨架屏）、`MediaDetailScreen`（续播按钮 + 收藏/定位目录 + 正/倒序 + `tmdbSeasonCounts` + 分集进度）、`MusicScreen`（网盘目录/我喜欢的音乐双页签 + 封面图 + 可聚焦进度条 + 播放模式切换 + LRC 歌词面板 + VSync 均衡器 + 侧栏迷你播放胶囊）；重做 4 分组 `SettingsScreen`（含折叠高级连接、扫码配对、离线导入导出、缓存统计/清理、自更新）与实时遥测 `DiagnosticsScreen`。
    - **播放器收尾与视觉细节打磨**：新增 `选集` / `画面比例` 焦点围栏抽屉、5 秒播完自动连播倒计时、`SubtitleMatcher` 自动选轨与目录记忆、`subtitleScale` 字幕缩放、实时代理遥测统计卡、`ActivityResultLauncher` 外部播放回传、低内存字体上限 16 MB；修复 `RwMetaBadge` 聚焦深底高对比、侧栏抽屉遮罩防透字、详情/设置/诊断首焦置顶。
- **最新已验货 Release APK**：
  - `C:\Users\Willard\Desktop\RwPlayer\releases\RwPlayer-v0.3.9-tv-release.apk`（`25,562,434` 字节，`versionCode = 11`，`versionName = "0.3.9-tv"`，正式签名 `rwplayer-release.jks`，SHA-256：`3F58AAE936E028A13C77CFD27955F4498CD1ACA343E2B3A3B1E8477E3811EB3C`，内置 `NotoSansSC-Regular.otf` 兜底字体、`ass-media:0.6.0-rc01` 与自定义 `RwPgsSubtitleParser`）
  - 内置 `arm64-v8a` / `armeabi-v7a` 双 ABI 最新 `libcore_proxy.so`（`2,934,120` / `1,828,780` 字节）
- **v0.3.9-tv 本地崩溃日志落盘与诊断页展示**：
  - 新增 `RwCrashLog.kt`（零第三方依赖、原子写入 `filesDir/last_crash.txt`、堆栈截断 12,000 字符、捕获后原样委托系统默认 handler 不吞崩溃）与 `RwPlayerApplication.kt`（在 `AndroidManifest.xml` 注册并在 `onCreate()` 幂等安装）。
  - `DiagnosticsScreen.kt` 新增 `crash_diag` 卡片（展示上次闪退时间、线程、版本、摘要、设备信息与前 18 行堆栈）及「清空闪退记录」按钮。
  - **验证**：新增 `RwCrashLogTest.kt`（格式化/解析往返与空文本处理），`android-tv` `testDebugUnitTest` `48/48 passed`（9 个测试集）。
- **v0.3.8-tv 大文件缓冲、外部播放冲突与 DV 稳定性修复**：
  - **`core-proxy` 边收边吐（不增加上游夸克请求数）**：`chunk_pool.rs` 新增 `StreamingBuffer`（`Vec<Bytes>` + `Notify` 防丢唤醒），`scheduler.rs` 新增 `read_chunk_handle`、`server.rs` 实时吐出在途字节，整片收满校验通过后才写入 LRU 池；中途断流绝不污染缓存，也不在同一流内原地重发。
  - **高码率缓冲调优**：`CoreProxyNative.POOL_HIGH_MB` 提至 `320 MB`；`PlayerActivity.HIGH_MEM_BUFFER_BYTES` 提至 `160 MB`，`DefaultLoadControl` 调整为 `20s / 45s / 1.5s / 4s`。
  - **错误污染清理与截断修复**：`telemetry.rs` 新增 `clear_last_stream_error()` 并在新注册媒体时清理；`PlaybackOverlay.kt` 错误弹窗详情 `maxLines` 扩至 `8`。
  - **切外部播放器释放硬解 & DV 兜底**：`openInExternalPlayer()` 先调用 `releasePlayerInstanceOnly()` 释放 ExoPlayer 与硬件解码器，返回后按回传进度（无有效回传则按切走前进度）重建恢复；`ERROR_CODE_DECODING_FAILED` 且为 DV 片源时自动切 `hdr10_only` 重试一次。
  - **双 `DV` 徽章去重**：`formatShortCodecBadge` 对 `dvhe`/`dvh1`/`dolby-vision` 返回 `null`（统一由 `hdrBadge` 展示 `DV`），`PlayerOverlayState.badges` 增加 `.distinct()`。
  - **验证**：`core-proxy` `cargo test` `15/15 passed`、`cargo ndk` 双 ABI release 编译成功、`android-tv` `testDebugUnitTest` `46/46 passed`、`lintDebug` 通过、`assembleRelease` `BUILD SUCCESSFUL`、`zipalign -c -P 16 4` 与 `apksigner verify` 通过（零 `x86`/`x86_64`/`libmpv`/`io.flutter`）。
- **v0.3.7-tv 音轨/字幕选择修复与验证（Commit `c856731`）**：
  - **`auto` 音轨绕开系统语言回退**：在 `PlayerActivity` 新增 `SourceFirstTrackSelector` 继承 `DefaultTrackSelector`；当 `preferredAudioLang = "auto"` 且无手动 override 时，接管 `selectAudioTrack` 绕开 Media3 `AudioTrackInfo.compareTo` 的 `Util.getSystemLanguageCodes()` 中文匹配；通过 `pickAutoAudioTrackCandidate` 按 `trackKey` 合并硬件 `MediaCodec` 与 `FFmpeg` 双渲染器支持状态（避免 4K REMUX 首轨 TrueHD 英语原声被后面的 AC3 国语反杀，同轨双支持优先硬件），再按 `isDefault && hasMainOrNoRole` → `isDefault` → `hasMainOrNoRole` → 首轨决策；显式语言偏好通过 `audioPreferenceLanguages(...)` 补全语言码表。
  - **消除 `onCreate` 异步竞态与对齐字幕回退**：`SettingsRepository` / `UserLibraryRepository` 改为在 IO 线程加载完成后再启动 `initPlayer(...)`（`TvCapabilityProbe` 保持独立异步并发），避免首帧音轨/字幕偏好与目录字幕记忆失效；`onTracksChanged` 改为按字幕候选签名重算并受 `userSelectedSubtitle` 保护；`SubtitleMatcher` 在同源记忆未命中时不再跨源瞎选，自然回落到语言评分。
  - **验证**：`android-tv` `testDebugUnitTest` `45/45 passed`、`lintDebug` 通过、`assembleRelease` `BUILD SUCCESSFUL`、`zipalign -c -P 16 4` 与 `apksigner verify` 通过（零 `x86`/`x86_64`/`libmpv`/`io.flutter`）。
- **v0.3.6-tv 片尾 EOF 修复与验证（Commit `6d52c68`）**：
  - **片尾 `EOFException` 挡死自动连播**：R8 反解真机截图 `@ d00.r:25 <- d00.j:27` 为 `DefaultExtractorInput.skipFully -> readFromUpstream`，代理侧零报错且满池 16 片（`core-proxy` 新增 `full_pool_tail_split_and_episode_switch_never_truncates` 证实尾读与切集无截断）；在 `PlayerActivity.isNearEndEof()` 中严格限定仅当 `ERROR_CODE_IO_UNSPECIFIED` + 根因 `EOFException` + 代理无报错 + 时长 ≥ 30 秒且进度位于最后 `min(15s, duration/20)` 内时按播完处理（置 `endedByNearEndEof` 防 `STATE_IDLE` 覆盖，放行 5 秒自动连播窗口），绝不掩盖正片/中途网络断流。
  - **诊断增强**：`buildTrackSupportSummary` 动态读取 `versionName`（消除误显 `v0.3.3-tv`），补充 `mm:ss/mm:ss` 当前进度并将根因堆栈扩至 6 帧。
  - **验证**：`core-proxy` `cargo test` `14/14 passed`、`android-tv` `testDebugUnitTest` `43/43 passed`、`lintDebug` 通过、`assembleRelease` `BUILD SUCCESSFUL`、`zipalign -c -P 16 -v 4` 与 `apksigner verify` 通过（零 `x86`/`x86_64`/`libmpv`/`io.flutter`）。
- **v0.3.4-tv / v0.3.5-tv 专项修复与验证（Commit `52d6992`，PGS/SRT 真机实测已通过）**：
  - **ASS 字幕全链路修复（`v0.3.4-tv`）**：升级 `ass-media:0.6.0-rc01`；修复 `application/x-media3-cues`（真实 MIME 位于 `codecs`）的 ASS 误判；完善 `ExtractorsFactory` 全方法转发与 `ObservingAssMatroskaExtractor` 内封字体观测；ASS 缓存放宽至 `64/96/128 MB`；内置 `assets/fonts/NotoSansSC-Regular.otf`（8.3 MB，SIL OFL 1.1）并在 `MainActivity` 启动期后台预热；在 `PlaybackStatsCard` 常驻字幕引擎、轨格式与 `libass` 字体/降级诊断行。
  - **PGS 多对象解码与 SRT 影院风样式（`v0.3.5-tv`）**：反编译核验确认 Media3 `1.11.2` `PgsParser` 仅用单 `CueBuilder`、跳过 `objectId`/`paletteId`/裁剪框/`WDS`/Epoch 状态机并在每次 `END` 后清零；新增纯 Kotlin `PgsDecoder` + `RwPgsSubtitleParser` + `RwSubtitleParserFactory` 接管 `application/pgs`（支持 `Epoch Start`/`Acquisition Point`/`Normal Case`、`ODS` 跨段分片重组、`objectId` 双裁剪框、`PDS` 多调色板 BT.709/BT.601 转换、`WDS` 安全裁剪与空 `PCS` 清屏，按精准归一化坐标输出多 `Cue.bitmap`）。同时在 `PlayerActivity.createCinemaCaptionStyle()` 为 `SubtitleView` 显式配置白字黑描边全透明底 `CaptionStyleCompat`（不调用 `setUserDefaultStyle()` 避免被系统黑底覆盖，底部边距 `0.06f`），并在统计卡片标注 `RwPGS(多对象)`。
  - **验证**：`android-tv` `testDebugUnitTest` `42/42 passed`（新增 `RwPgsSubtitleParserTest` 4 项核心场景及 `isPgsSubtitleFormat` 判定）、`lintDebug` 通过（`abortOnError = true`）、`assembleRelease` `BUILD SUCCESSFUL`、`zipalign -c -P 16 -v 4` 与 `apksigner verify` 通过、仅含 `arm64-v8a` / `armeabi-v7a` 双 ABI（零 `x86`/`x86_64`/`libmpv`/`io.flutter`）。
- **v0.3.3-tv 专项修复与验证（Commit `d4bfebd`、`374f6f7`）**：
  - **自动连播 `EOFException` 修复（真机实测通过）**：`core-proxy/src/server.rs` 与 `SubtitleAssController.kt` 对本地代理流显式禁用 Keep-Alive（`Connection: close`）；`ChunkPool` 新增 `unpin_other_media` 防止跨集首尾分片永久钉住侵占缓存池；`PlayerActivity.jumpToEpisodeIndex` 改为先解析字幕并刷新 Token 再注册主视频流；`onPlayerError` 区分 IO 错误与非 IO 错误（IO 错误保留 ASS 自动重试 1 次、不再误降级），并补充根因前 2 帧堆栈与 `core-proxy` `last_stream_error` 诊断透出。
  - **Windows 双层背景预取队列移植**：`RwImageLoader.kt` 实现有界并发（2 路）预取队列、`prioritize = true` 插队队头、去重与 30s 失败冷却；`HomeMoviesScreen.kt` 首屏稳定 `900ms` 后后台静默预取当前分类全部影片 `backdrop`，聚焦海报卡时 `0` 延迟插队预取；`FavoritesScreen` / `SearchScreen` 同步透传 `backdropUrl`。
  - **双击返回退出提示焦点恢复**：`MainActivity.kt` + `HomeMoviesScreen.kt` 记录最后聚焦的海报卡/Hero，在 `SHOW_PROMPT` 弹出后精准归还焦点，不再丢焦或重置位置。
  - **验证**：`core-proxy` `cargo test` `13/13 passed`、`android-tv` `testDebugUnitTest assembleRelease` `BUILD SUCCESSFUL`。
- **当前验证基线**：
  - `app/`（Windows 桌面端）：`flutter build windows --release` 构建通过（`app/build/windows/x64/runner/Release/rw_player.exe` 已嵌入新版 `app_icon.ico`），`flutter analyze --no-fatal-infos --no-fatal-warnings` 0 错误/0 警告、`flutter test` `116/116 passed`
  - `android-tv`：`testDebugUnitTest` `48/48 passed`（0 failures/errors/skipped），`lintDebug` `0 error`（v0.3.8-tv 基线）、`assembleRelease` `BUILD SUCCESSFUL`；`core-proxy`：`cargo test` `15/15 passed`
  - **TV 端高码率缓冲与 ASS 特效字幕专项修复**：
    - 代理分片池上调至 `128 / 192 / 256 MB`（保持 `16 MB` 分片不变以控制请求数，`prefetch_concurrency` 为 `low=2 / standard=3 / high=3`）；ExoPlayer 缓冲上限上调至 `64 / 96 / 128 MB`（`bufferForPlaybackAfterRebufferMs = 2_000 ms`），并在「设置与连接 → 播放与字幕」新增手动「缓存分级」覆盖开关（`cache_tier_override`: `auto/low/standard/high`）。
    - ASS 特效字幕（`SubtitleAssController` + `PlayerActivity`）：API ≥ 29 默认切换 `AssRenderType.OVERLAY_OPEN_GL`（消除 `OVERLAY_CANVAS` 闪烁，API ≤ 28 保留 `OVERLAY_CANVAS`）；放宽系统 CJK 字体限制至 `48/64 MB` 并扫描 `/system_ext/fonts`、`/vendor/fonts`，`MainActivity` 启动期后台预热缓存消除 `createTrack()` 竞态；新增 `RwAssMatroskaExtractor` 补齐缺失/大小写/`application/octet-stream` 内嵌字体 MIME 白名单；反射补调 `AssRender.setStorageSize(w, h)` 修复错位；严格互斥 `standardSubtitleView` 与 `assViewContainer` 防止顶部特效触发底部字幕上飞，HUD 角标透出实际渲染管线。
    - 自动连播切集修复（`PlayerActivity`）：倒计时结束前先置空 `autoNextCountdownJob` 避免自取消；原地切集/重试时先 `clearVideoSurfaceView` 并重建 `SurfaceView`，先移除视图再延迟释放旧 `assController` 规避与 `AssRenderThread` 及部分 TV SoC `MediaCodec` 的复用竞态；切集字幕解析改为 `resolveMatchingSubtitlesWithToken` 并回写刷新后的 JWT Token。
  - 边界检查：`android-tv/` Kotlin 源码 `io.flutter` 命中数为 `0`
  - **MuMu 模拟器实测（`127.0.0.1:16416`）**：已覆盖安装最新 Release APK（新版桌面图标与 TV Banner 实机展示正常，冷启动直达剧集页），完成全部核心页面（剧集/电影墙/搜索/动漫/音乐/收藏/历史/文件目录/设置扫码与高级面板/诊断）与真实视频（1080P H.264、4.90–8.42 MB/s 代理分片流、硬件解码、0 丢帧、HUD 统计、倍速抽屉）、无损 FLAC 音乐播放验收，全程 **0 崩溃 / 0 ANR**。

---

## 2. 核心模块与文件速查

### Android TV 纯原生工程（`android-tv/`）
| 领域 | 路径 | 职责 |
| --- | --- | --- |
| 构建与签名 | `settings.gradle.kts`、`build.gradle.kts`、`gradle.properties`、`app/build.gradle.kts` | `versionCode = 11` / `versionName = "0.3.9-tv"`；Gradle 9.5.0 / AGP 9.3.1 / Kotlin / Compose BOM / `tv-material` / `tv-foundation` / Media3 `1.11.2` / Jellyfin FFmpeg / `ass-media:0.6.0-rc01` / OkHttp / `com.google.zxing:core:3.5.3`（纯 Java）；读取 `key.properties` 正式签名 |
| 清单与混淆 | `app/src/main/AndroidManifest.xml`、`app/proguard-rules.pro`、`app/src/main/res/xml/network_security_config.xml`、`app/src/main/res/values/themes.xml` | `LEANBACK_LAUNCHER`、`mediaPlayback` 前台服务、放行局域网明文 HTTP、`#FF11131B` 启动主题、R8 全量保活规则 |
| 主入口与导航 | `app/src/main/kotlin/.../{RwPlayerApplication,RwCrashLog,MainActivity}.kt`、`.../ui/navigation/RwTvSidebar.kt` | 应用级本地崩溃日志落盘、全站状态编排、离线缓存秒开与 30 分钟后台同步、`UserLibraryRepository` 进度回写、`ActivityResultContracts` 外部播放、10 项全功能侧边栏 + 在线指示灯 + 后台音乐胶囊 |
| 全局焦点与视觉基元 | `.../ui/focus/RwTvFocusKit.kt`、`.../ui/components/{RwTvControls,RwMetaBadge,RwTvDesignSystem,QrCodeImage}.kt`、`.../ui/image/RwImageLoader.kt` | `TvRowTopology`、左右边界出口、`RwTvTextField`（原生 `EditText` 弹窗）、深底高对比 `RwMetaBadge`、矢量二维码、Coil 302 跨源净头拦截器与 Shimmer 骨架屏 |
| 页面模块 | `.../ui/{home/HomeMoviesScreen,detail/MediaDetailScreen,search/SearchScreen,favorites/FavoritesScreen,history/HistoryScreen,files/FileBrowserScreen,music/MusicScreen,settings/SettingsScreen,settings/DiagnosticsScreen}.kt` | 全面对齐 Windows 桌面端布局与交互：搜索、影视墙、二级详情、音乐、收藏、历史、文件浏览、4 分组设置（扫码配对/导入导出/缓存清理/更新检测）与实时遥测系统诊断 |
| 现代播放器 | `.../ui/player/{PlayerPlaybackState,PlaybackIcons,PlaybackControls,PlaybackSeekBar,PlaybackDialogs,PlaybackOverlay}.kt`、`.../player/{PlayerActivity,SubtitleAssController,RwPgsSubtitleParser,AfrController,PlayerBridge}.kt` | 状态机、VSync 缓冲、5 类焦点围栏抽屉（选集/音轨/字幕/倍速/画面比例）、5 秒自动连播倒计时、ASS `OVERLAY_OPEN_GL`/`OVERLAY_CANVAS` 渲染与熔断、`RwPgsSubtitleParser` 完整多对象 PGS 解码与影院风 SRT 样式、AFR 整数倍评分、`SubtitleMatcher` 自动挂轨 |
| 内置兜底字体 | `app/src/main/assets/fonts/NotoSansSC-Regular.otf` | SIL OFL 1.1 中文字体（8.3 MB），供 `SubtitleAssController` 启动期后台预热注册至 `libass` |
| 后台音乐 | `.../audio/RwAudioService.kt`、`AudioBridge.kt` | `MediaSessionService`（`mediaPlayback`、FFmpeg `EXTENSION_RENDERER_MODE_ON`、断连重连自愈）与响应式桥接 |
| 代理 JNI 与保活 | `.../proxy/CoreProxyNative.kt`、`ProxyKeepAliveService.kt` | 封装 `libcore_proxy.so`、`stateLock` 并发防护、实时遥测 JSON、WakeLock 续期与空闲停服 |
| 数据层（对齐桌面端） | `.../data/{SettingsRepository,UserLibraryRepository,OpenListClient,CatalogRepository,CatalogViewHelpers,ProxySessionCoordinator,ConfigTransferCodec,LanPairingServer,SubtitleMatcher,LrcParser}.kt` | Keystore AES-256-GCM 双加密库、OpenList/WebDAV、本地磁盘目录缓存 + ETag 304、Windows `v=2` 加密传输编解码、局域网 HTTP 配对服务、字幕打分与 LRC 解析 |
| 设备/外播/自更新 | `.../device/TvCapabilityProbe.kt`、`.../external/ExternalPlayerLauncher.kt`、`.../update/TvSelfUpdater.kt` | RAM/HDR/DV/音频直通探测、外部播放器识别与拉起（严禁 `FLAG_ACTIVITY_NEW_TASK`）、GitHub Releases 检查与流式进度自更新 |
| 纯 JVM 单测 | `app/src/test/java/.../{Step1UnitTest,Step2DataTest,Step21UnitTest,Step23UnitTest,Step3UnitTest,Step33UnitTest,Step4ClosingUnitTest,RwPgsSubtitleParserTest,RwCrashLogTest}.kt` | 共 9 个测试集 48 项单测 |

### Rust 本地分片代理（`core-proxy/src/`）
| 模块 | 路径 | 职责 |
| --- | --- | --- |
| FFI 与共享逻辑 | `lib.rs` | `ProxyEngine`、共享 `proxy_*` JSON 接口、5 个桌面端 C-ABI 导出函数 |
| Android JNI 桥 | `android_jni.rs` | `#[cfg(target_os = "android")]` 隔离，导出 9 个 `CoreProxyNative` JNI 函数 |
| 核心流媒体链路 | `config.rs`、`openlist.rs`、`server.rs`、`telemetry.rs`、`cache/`、`fetcher/` | 16 MB 有界分片、64 KB EOF 主尾分离、302 净化、IPv4 优先、稀疏 LRU 池、本地 `127.0.0.1` Range 服务 |

### Windows 桌面端（`app/`）
- 本分支仅在最新收尾迭代中对 `library_placeholder_page.dart` 与 `desktop_shell.dart` 做了「剧集 / 电影」导航顺位互换及启动默认落点（`DesktopNavTab.series`）同步调整，其余核心协议（`openlist_api.dart`、`catalog_service.dart`、`catalog_models.dart`、`proxy_bridge.dart`、`music_library_service.dart`、`subtitle_matcher.dart`）保持原生对齐真源。

---

## 3. 本机工具链、代理环境与构建验证命令

### 工具链
- JDK 21：`C:\Program Files\Microsoft\jdk-21.0.9.10-hotspot`
- Android SDK：`C:\Users\Willard\AppData\Local\Android\Sdk`（`platforms`: `android-35`/`36`；`build-tools`: `36.0.0`/`36.1.0`；`ndk`: `28.2.13676358`）
- Rust + `cargo-ndk 4.1.2`（已安装 `aarch64-linux-android`、`armv7-linux-androideabi`、`x86_64-pc-windows-msvc`）
- 本地代理：`http://127.0.0.1:7890`

### 常用验证命令（PowerShell 5.1）

```powershell
# 1. Android TV 全量单测、Lint 与 Release 打包
$env:HTTP_PROXY="http://127.0.0.1:7890"; $env:HTTPS_PROXY="http://127.0.0.1:7890"
cd C:\Users\Willard\Desktop\RwPlayer\android-tv
.\gradlew.bat --no-daemon testDebugUnitTest lintDebug assembleRelease --console=plain

# 2. 16 KB 对齐与签名验货
$bt = "C:\Users\Willard\AppData\Local\Android\Sdk\build-tools\36.1.0"
$apk = "C:\Users\Willard\Desktop\RwPlayer\android-tv\app\build\outputs\apk\release\app-release.apk"
& "$bt\zipalign.exe" -c -P 16 -v 4 $apk
& "$bt\apksigner.bat" verify --print-certs $apk
```

---

## 4. 后续建议收尾与实机验证项

- [ ] **Git 提交整理**：确认工作区变动无误后按专题提交至 `feat/android-tv-native`（切勿暂存 `*.jks`、`key.properties`、`*.apk`、`*.so`）。
- [ ] **物理电视 / 电视盒子真机回归**：在真机（如 Sony / LG / 小米 / Apple-TV 类硬件盒子的 Android TV 设备）上重点补验：
  - **扫码配对实测**：同局域网手机浏览器扫码 `LanPairingServer` 页面回传配置至 TV（`http://10.0.2.15:...` 在模拟器 NAT 下不可由外部手机直连，需在真实局域网 Wi-Fi/有线网段实测）。
  - **4K HDR / Dolby Vision / SSA-ASS 复杂特效字幕、蓝光双语 PGS（`RwPGS(多对象)`）与影院风 SRT 透明底样式复测**（重点验收 `v0.3.5-tv` 下蜘蛛侠 4K DV PGS 不丢行/不错位、海贼王 4K HEVC SRT 无黑底）。
- [ ] **密钥离线备份**：继续妥善保管 `android-tv/rwplayer-release.jks` 与 `key.properties` 的离线备份。

---

## 5. 硬性工程约束与红线

1. **仓库边界**：严禁暂存/提交/删除 `*.so`、`*.jks`、`*.keystore`、`key.properties`、`*.apk`；除经用户确认的跨端导航对齐改动外，保持 `app/` 最小化只读基线。
2. **Android TV 技术红线**：
   - 仅产出 `arm64-v8a` 与 `armeabi-v7a` 双 ABI（严禁 `x86`/`x86_64`/`libmpv`），`arm64-v8a` 全部 `.so` 与 Release APK 须满足 16 KB 页对齐。
   - Jellyfin `media3-ffmpeg-decoder:1.9.0+1` 严格使用 `EXTENSION_RENDERER_MODE_ON`（严禁 `PREFER`）。
   - `ass-media:0.6.0-rc01` 在 API ≥ 29 使用 `AssRenderType.OVERLAY_OPEN_GL`（`<=1080p`），API ≤ 28 保留 `OVERLAY_CANVAS`，与标准 `SubtitleView` 严格互斥并保留熔断降级。
   - 后台服务 `foregroundServiceType` 严格仅使用 `mediaPlayback`（严禁 `dataSync` / `mediaProcessing`）。
   - `ExternalPlayerLauncher` 严禁附加 `FLAG_ACTIVITY_NEW_TASK`。
   - 按有效性能档位（`TvCapabilityProbe` 探测 + `cache_tier_override` 手动覆盖）自动分档：Rust 分片池 `128/192/256 MB`（`16 MB` 分片，`prefetch_concurrency = 2/3/3`）、ExoPlayer 缓冲硬上限 `64/96/128 MB`（`setPrioritizeTimeOverSizeThresholds(false)`、`bufferForPlaybackAfterRebufferMs = 2_000 ms`）、ASS 缓存 `64/96/128 MB`。
   - `android-tv/` 源码中 `io.flutter` 引用数必须为 `0`。
3. **协议红线（`PLAN.md`）**：禁止透传开放末尾 `Range`、禁止启用自动重定向、禁止向 CDN 泄露 `Referer` / `Authorization` / `Cookie` / `Origin`。
4. **TV 输入组件铁律**：任何输入框一律复用 `RwTvTextField`（纯展示行 + 原生 `EditText` 弹窗），严禁在 Compose TV 滚动容器内使用行内 `BasicTextField`。
5. **Release 产物归档与版本递增规则**：每次产出新的 Android TV Release APK 时，必须先递增 `android-tv/app/build.gradle.kts` 中的 `versionCode` 与 `versionName` 以便覆盖安装更新；验货通过后一律复制到主仓库根目录 `C:\Users\Willard\Desktop\RwPlayer\releases\`，统一命名为 **`RwPlayer-v<versionName>-release.apk`**（如 `RwPlayer-v0.3.4-tv-release.apk`）。
