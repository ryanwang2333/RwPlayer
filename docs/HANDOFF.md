# RW Player — 开发交接 (HANDOFF)

> 索引：[../INDEX.md](../INDEX.md) · 架构与协议红线：[./PLAN.md](./PLAN.md) · 简介与构建：[../README.md](../README.md)

## 当前状态
- 版本：`0.1.0+1`（分支 `main`）；原生 Android TV 源码位于独立分支 `feat/android-tv-native`（固定 worktree：`.worktrees/tv`，已忽略）。
- 已完成阶段：Phase 0–1.7（`core-proxy`、Windows 桌面端零拷贝播控、只读海报墙、无损音乐库与双层缓存）；最新桌面端修复：`CatalogItem` 新增 `isSingleVideo` 与 `matchesFavorite` 解耦单文件动漫剧场版与番剧（兼容旧协议独立 `dir_path` 收藏去重、详情页动漫占位图标 `auto_awesome_outlined`、收藏页复用 `posterEpisodeBadgeLabel`），`flutter test` **118/118 passed**。
- 最新 TV 发布：`v0.3.9-tv`（`versionCode = 11`，`releases/RwPlayer-v0.3.9-tv-release.apk`），新增 `RwCrashLog` 与 `RwPlayerApplication` 实现零依赖本地未捕获异常落盘（`filesDir/last_crash.txt`，原样委托系统默认 handler），并在 `DiagnosticsScreen` 增加上次闪退记录展示与一键清空；此前 `v0.3.8-tv`（`2bb76c4`，`versionCode = 10`）完成大文件缓冲与稳定性修复（`core-proxy` 边收边吐不增加夸克请求数、`last_stream_error` 新会话清空、high 档代理池 320 MB / Exo 160 MB / 重缓冲门槛 4s、切外部播放器先释放硬解返回后重建、DV 解码失败自动切 `hdr10_only` 重试、双 `DV` 徽章去重、错误详情扩至 8 行），`v0.3.7-tv`（`c856731`）修复 `auto` 音轨回退中文系统语言问题，`v0.3.6-tv`（`6d52c68`）完成片尾 EOF 智能判定与诊断增强，`v0.3.5-tv`（`52d6992`）完成 ASS/多对象 PGS/影院风 SRT 样式，`v0.3.3-tv`（`374f6f7`）完成双层背景预取队列与双击退出焦点恢复。

## 验证命令

```bash
# Rust 代理内核（Windows 需先加载 vcvars64.bat）
cd core-proxy
cargo test
cargo build --release

# Flutter 客户端
cd app
flutter pub get
flutter analyze --no-fatal-infos
flutter test
flutter build windows --release
```

运行时本地数据目录：`%LOCALAPPDATA%\rw_player\`。

## 待办清单
- **CI**：补充 `.github/workflows/` 自动执行 `cargo test`、`flutter analyze` 与 `flutter test`。
- **Android TV（`feat/android-tv-native` / `.worktrees/tv`）**：正式签名库（`key.properties`、`rwplayer-release.jks`）已同步至 `.worktrees/tv/android-tv/`（均由 `.gitignore` 忽略），后续 TV 构建与调试统一在 `.worktrees/tv` 内进行，不切换主工作区 `main`。
- **移动端（Phase 3）**：在 `app/lib/ui/mobile/` 实现触控适配与弱网重连；按需评估画中画、CUE 分轨。

## 硬性约束
1. 严守 [PLAN.md](./PLAN.md) 5 条协议红线（有界分片、EOF 尾片分离、禁用自动重定向、净化请求头、IPv4 优先）。
2. 数据彻底本地独立，不引入第三方账号或云端记录同步；导出包仅含连接信息与可选索引配置。
3. 修改 `core-proxy/src/lib.rs` 或 `config.rs` 时，同步更新 `app/lib/core/network/proxy_bridge.dart` 与 `app/lib/models/source_config.dart`。
4. UI 改动以 `rw_theme_tokens.dart` 与 `rw_glass.dart` 为真源，保持单一 OpenList 连接模型。
5. 改 bug 或行为前先复现再修改，交付前必须实际运行相关分析/测试。
