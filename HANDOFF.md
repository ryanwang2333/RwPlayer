# RW Player — 开发交接手册 (HANDOFF)

> 架构规范与协议红线见 [PLAN.md](./PLAN.md) · 公开介绍与构建步骤见 [README.md](./README.md)。  
> 本文档面向接手开发的工程师或 AI Agent，聚焦**当前代码状态、文件定位、构建验证方式与待办清单**。历史提交细节请直接查阅 `git log`。

---

## 1. 当前状态总览

- **当前版本**：`0.1.0+1`（分支 `main`）
- **已完成阶段**：Phase 0（`core-proxy`）、Phase 1（Windows 底座）、Phase 1.5（UI 重构与零拷贝播控）、Phase 1.6（只读海报墙与自动发现）、Phase 1.7（无损音乐库、本地缓存、贴底播控、收藏海报墙化、多季连载与已知问题修复）。
- **测试规模**：
  - `core-proxy`：9 个 Rust 单元测试（`chunk_pool` / `connector` / `scheduler` / `tail_split` / `server`）。
  - `app`：14 个 Dart/Flutter 测试文件（含 `settings_lightweight_test.dart`）。
- **工作区改动**：已完成设置页轻量化收口与播放偏好扩展（`hwdecMode` / `preferredAudioLang` / `subtitleScale` 持久化、缓存体积统计与「仅清空缓存」）、MIT 许可证、`app/README.md` 与正式包标识替换。

---

## 2. 核心模块与文件速查

### Rust 本地分片代理（`core-proxy/src/`）
| 模块 | 路径 | 职责 |
| --- | --- | --- |
| FFI 与引擎入口 | `lib.rs` | `ProxyEngine` 生命周期与 5 个 C-ABI 导出函数 |
| 配置模型 | `config.rs` | `ProxyConfig`、`MediaSourceSpec`、`RegisterMediaRequest` |
| DNS 与代理分流 | `fetcher/connector.rs` | `Ipv4FirstResolver`、`should_bypass_system_proxy`、请求头净化 |
| 分片调度 | `fetcher/scheduler.rs` | 有界分片拉取与并发预读 |
| EOF 尾片分离 | `fetcher/tail_split.rs` | 主尾分段计算与拼接（默认 `64 KB` 保护窗） |
| 缓存层 | `cache/chunk_pool.rs` / `cache/url_cache.rs` | 稀疏 LRU 分片池（首尾 Pin）与 302 直链 TTL 续期 |
| OpenList 解析 | `openlist.rs` | `/api/fs/get` 与 WebDAV 302 解析（含 `otp_code`） |
| 本地 HTTP 服务 | `server.rs` | `/stream/:token/...`、`/diagnostics/:token`、`/admin/:token/register` |
| 遥测 | `telemetry.rs` | `DiagnosticsSnapshot` 实时统计 |
| CLI 调试 | `main.rs` | 独立运行 `core-proxy-cli` |

### Flutter 跨端应用（`app/lib/`）
| 领域 | 路径 | 职责 |
| --- | --- | --- |
| 应用入口 | `main.dart` | 初始化无边框窗口、启动 `ProxyBridge`、注入双主题 |
| 代理 FFI 桥接 | `core/proxy_bridge.dart` | 加载动态库并封装 `rw_proxy_*` 调用 |
| OpenList 与本地状态 | `core/openlist_api.dart` | OpenList 客户端、`LocalAppState`、`LocalVaultStore` |
| 加密迁移与配对 | `core/crypto_store.dart` / `core/lan_pairing.dart` | `rwplayer://import?v=2` 离线加密包、TV 3 分钟 PIN 配对 |
| 海报墙索引 | `core/catalog_service.dart` / `models/catalog_models.dart` | `rw_catalog.json` v1 解析、三步自动发现、ETag 304 同步 |
| 音乐与缓存 | `core/music_library_service.dart`、`core/audio_tag_reader.dart`、`core/music_tag_cache.dart`、`core/music_audio_cache.dart` | `/音乐` 按需浏览、前 1 MiB 标签/封面读取、元数据缓存与 1 GB LRU 离线音频缓存 |
| 播放引擎与字幕 | `player/mpv_kit_backend.dart`、`player/audio_player_controller.dart`、`player/subtitle_matcher.dart`、`player/diagnostics_overlay.dart` | `mpv_kit_video` 零拷贝后端、音频引擎、字幕匹配、诊断浮层 |
| 统一模型 | `models/source_config.dart`、`models/player_episode_item.dart`、`models/music_models.dart`、`models/lrc_parser.dart` | 连接配置、跨页统一剧集条目（含重复集号保留）、音乐与 LRC 解析 |
| 视觉真源 | `ui/theme/rw_theme_tokens.dart`、`ui/theme/rw_glass.dart` | 日/夜双主题色板、圆角、字体栈、磨砂玻璃容器 |
| 桌面端外壳与视图 | `ui/desktop/desktop_shell.dart` 及同级页面 | 侧边栏骨架、7 核心视图、视频播放页、贴底音乐栏与滑入详情页、海报/缩略图缓存 |
| 多端预留 | `ui/tv/`、`ui/mobile/` | 待 Phase 2 / Phase 3 实现 |

---

## 3. 开发环境与验证命令

### 工具链参考
- Rust (`rustc` / `cargo`) Stable
- Flutter 3.50+ / Dart 3.10+
- Windows：Visual Studio 2022 Build Tools + Windows SDK（编译 `core-proxy` 前需加载 `vcvars64.bat`）
- 注意保持工作区路径为纯 ASCII（避免 Flutter `gen_snapshot` 在部分非 ASCII 路径下异常）。

### 常用验证命令

```bash
# 1. Rust 代理内核测试与 Release 编译
cd core-proxy
cargo test
cargo build --release

# 2. Flutter 静态检查、测试与 Windows Release 编译
cd app
flutter pub get
flutter analyze --no-fatal-infos
flutter test
flutter build windows --release
```

> 本地运行时数据目录：`%LOCALAPPDATA%\rw_player\`（包含加密库、索引缓存、海报缓存、16:9 缩略图缓存、音乐标签与音频缓存）。

---

## 4. 待办清单

### A. 仓库公开前收尾
- [x] **添加 `LICENSE` 文件**：采用 MIT License，已同步更新 `README.md` 与 `core-proxy/Cargo.toml`。
- [x] **清理模板占位符与包标识**：已更新 `app/README.md`，将 Android / iOS / Windows 包标识与版权信息统一为 `io.github.ryanwang2333.rw_player` / `io.github.ryanwang2333.rwPlayer` / `ryanwang2333`。
- [x] **脱敏测试样例与整理文档/历史**：已替换回归测试中的真实剧集名，更新仓库元信息（仍保持 Private，待需要时手动公开）。
- [ ] **按需补充 CI**：后续可添加 `.github/workflows/` 自动执行 `cargo test`、`flutter analyze` 与 `flutter test`。

### B. Phase 2 — Android TV 大屏端
- [ ] 使用 `cargo-ndk` 交叉编译 `arm64-v8a` / `armeabi-v7a` 的 `libcore_proxy.so` 至 `app/android/app/src/main/jniLibs/`。
- [ ] 通过 `PlayerBackend` 接入 Android 原生 `Media3 (ExoPlayer)` + `SurfaceView`（支持硬解、HDR/杜比视界与音频透传；保留 `ACTION_VIEW` 外部播放器兜底）。
- [ ] 在 `app/lib/ui/tv/` 实现基于 Cinema Dark 主题的 D-Pad 遥控器焦点界面与局域网扫码配对页（复用 `LanPairingService`），配置 `LEANBACK_LAUNCHER`，自动应用 `ProxyRuntimeConfig.tv()`。

### C. Phase 3 — 移动端与远期扩展
- [ ] 在 `app/lib/ui/mobile/` 实现响应式触控布局、手势播控与弱网/切网重连。
- [ ] 按需评估：桌面端画中画 Mini 窗口、CUE 分轨支持等。

---

## 5. 硬性工程约束

1. **严禁违反 `PLAN.md` 5 条协议红线**：禁止透传开放末尾 `Range`、禁止启用自动重定向、禁止向 CDN 泄露 `Referer` / `Authorization` / `Cookie` / `Origin`。
2. **数据彻底本地独立**：严禁引入第三方账号或云端记录同步；离线导出仅允许包含连接信息与可选索引配置。
3. **FFI 契约同步**：改动 `core-proxy/src/lib.rs` 或 `config.rs` 字段时，同步更新 `app/lib/core/proxy_bridge.dart` 与 `app/lib/models/source_config.dart`。
4. **视觉与产品边界**：UI 改动以 `rw_theme_tokens.dart` 与 `rw_glass.dart` 为真源（零 `1px` 硬实线、日/夜双主题完整可用），保持单一 OpenList 连接设计，不破坏已验证的 `mpv_kit_video` 零拷贝播控能力。
5. **验证闭环**：修复 Bug 或改动行为时先复现再修改，交付前必须实际运行相关分析/测试命令。

---

## 6. 里程碑索引

| 阶段 / 模块 | 摘要 |
| --- | --- |
| Phase 0 | Rust 本地有界分片代理（16 MB 分片、64 KB EOF 主尾分离、302 净化、IPv4 优先、CLI） |
| Phase 1–1.5 | Windows 桌面端底座、日/夜双主题 UI、单一 OpenList 模型与 `mpv_kit_video` 零拷贝播控 |
| Phase 1.6 | 只读海报墙（`rw_catalog.json` v1）、三步静默自动发现、ETag 同步、详情页与多季连载展示 |
| Phase 1.7 | 轻量无损音乐库、标签/封面缓存、1 GB LRU 音频缓存、30m/10m 自动同步、贴底播控条、滑入详情页与收藏海报墙化 |
| 已知问题修复与轻量化 | 统一剧集模型与重复集号保留、音量/模式持久化、滚轮与弹层隔离、长时长防换行、设置页 4 组轻量化收口与播放偏好扩展 |
