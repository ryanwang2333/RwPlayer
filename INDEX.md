# RwPlayer 文件与模块索引

> 仓库唯一导航入口。产品说明见 [README.md](./README.md) · 架构规范见 [docs/PLAN.md](./docs/PLAN.md) · 开发交接见 [docs/HANDOFF.md](./docs/HANDOFF.md)。

## 顶层结构

| 路径 | 用途 |
| --- | --- |
| [README.md](./README.md) | 项目定位、核心特性、构建与启动步骤 |
| [INDEX.md](./INDEX.md) | 全仓库目录与文件快速索引（本文件） |
| [docs/](./docs/) | 设计规范（`PLAN.md`）与工程交接（`HANDOFF.md`） |
| [core-proxy/](./core-proxy/) | Rust 本地有界分片代理（CDylib + CLI 调试工具） |
| [app/](./app/) | Flutter 跨平台客户端工程（Windows / Android TV / Mobile） |
| [tools/](./tools/) | 独立协议排查脚本 |
| [LICENSE](./LICENSE) | MIT 许可证 |

## 文档导航（`docs/`）

- [docs/PLAN.md](./docs/PLAN.md)：设计原则、5 条底层流媒体协议红线、架构、`rw_catalog.json` v1 契约
- [docs/HANDOFF.md](./docs/HANDOFF.md)：当前版本状态、开发约束、待办清单与里程碑

## Rust 代理内核（`core-proxy/src/`）

| 文件 | 职责 |
| --- | --- |
| `lib.rs` | `ProxyEngine` 生命周期与 5 个 C-ABI FFI 导出函数 |
| `main.rs` | `core-proxy-cli` 独立调试入口 |
| `config.rs` | `ProxyConfig`、`MediaSourceSpec`、`RegisterMediaRequest` |
| `openlist.rs` | OpenList API / WebDAV 302 直链解析（含 `otp_code`） |
| `server.rs` | 本地 Axum 服务（`/stream`、`/diagnostics`、`/admin/.../register`） |
| `telemetry.rs` | `DiagnosticsSnapshot` 实时速率与命中率统计 |
| `error.rs` | 错误类型定义 |
| `cache/chunk_pool.rs` | 稀疏 LRU 分片池（首尾 Pin） |
| `cache/url_cache.rs` | 302 直链缓存与 SingleFlight TTL 续期 |
| `fetcher/connector.rs` | `Ipv4FirstResolver`、国内网盘 CDN 代理分流、请求头净化 |
| `fetcher/scheduler.rs` | `16 MB` 有界分片与并发预读调度 |
| `fetcher/tail_split.rs` | EOF `64 KB` 主尾分离与内存拼接 |

## Flutter 客户端源码（`app/lib/`）

### 入口与模型
- `main.dart`：窗口初始化、启动 `ProxyBridge`、注入日/夜双主题
- `models/source_config.dart`：OpenList 连接配置与运行时档位
- `models/catalog_models.dart`：`rw_catalog.json` v1 海报墙模型
- `models/player_episode_item.dart`：跨页统一剧集条目（保留重复集号）
- `models/music_models.dart`：音乐目录、曲目与歌单模型
- `models/lrc_parser.dart`：`.lrc` 同步歌词解析

### 核心服务（`core/`）
| 子目录 | 文件 | 职责 |
| --- | --- | --- |
| `core/network/` | `openlist_api.dart`、`proxy_bridge.dart`、`lan_pairing.dart` | OpenList API 与本地状态、`rw_proxy_*` FFI 桥接、TV 局域网 PIN 配对 |
| `core/security/` | `crypto_store.dart` | `AES-256-GCM` 本地加密库与 `rwplayer://import?v=2` 离线配置包 |
| `core/catalog/` | `catalog_service.dart` | 海报墙索引三步自动发现、ETag `304` 增量同步 |
| `core/music/` | `audio_tag_reader.dart`、`music_library_service.dart`、`music_tag_cache.dart`、`music_audio_cache.dart` | 前 `1 MiB` 标签/封面解析、`/音乐` 懒加载、标签缓存与 `1 GB` LRU 离线音频缓存 |
| `core/utils/` | `media_utils.dart` | 跨层共享媒体文件名、格式化与排序工具 |

### 播放层（`player/`）
- `player_backend.dart`：平台无关播放器抽象接口
- `mpv_kit_backend.dart`：Windows `mpv_kit_video` 零拷贝后端
- `audio_player_controller.dart`：无损音乐播放控制器
- `playback_stutter_monitor.dart`：播放卡顿监测（新增）
- `subtitle_matcher.dart`：同目录字幕匹配与偏好记忆
- `diagnostics_overlay.dart`：实时诊断浮层（`Tab` 开关）

### 界面层（`ui/`）
| 子目录 | 文件 | 职责 |
| --- | --- | --- |
| `ui/theme/` | `rw_theme_tokens.dart`、`rw_glass.dart` | 日/夜双主题色板、圆角、字体栈、磨砂玻璃容器 |
| `ui/desktop/shell/` | `desktop_shell.dart`、`window_caption_buttons.dart` | 桌面主骨架、侧边栏与无边框标题栏按钮 |
| `ui/desktop/library/` | `library_wall_page.dart`、`library_placeholder_page.dart`、`browser_page.dart`、`media_detail_page.dart`、`favorites_page.dart`、`history_page.dart` | 海报墙、文件浏览、影片详情、收藏与观看历史 |
| `ui/desktop/player/` | `player_page.dart`、`player_controls.dart`、`smooth_mpv_surface.dart` | 视频播放页、两段式播控条与纹理渲染包装 |
| `ui/desktop/music/` | `music_page.dart`、`music_player_page.dart`、`music_bottom_dock.dart`、`music_cover.dart` | 音乐库页、全幅详情页、贴底播控条与封面组件 |
| `ui/desktop/settings/` | `settings_page.dart`、`sources_page.dart`、`config_transfer_dialog.dart` | 设置页、OpenList 连接与配置迁移弹窗 |
| `ui/desktop/cache/` | `poster_cache.dart`、`thumb_cache.dart` | 海报磁盘缓存（`256 MB`）与 16:9 本地预览截帧缓存 |
| `ui/tv/` | `tv_focus_card.dart` | Android TV 遥控器焦点卡片（Phase 2 预留） |
| `ui/mobile/` | （空） | 移动端触控 UI（Phase 3 预留） |

## 测试目录（`app/test/`）

| 分组 | 文件 |
| --- | --- |
| `test/core/` | `audio_tag_reader_test.dart`、`music_audio_cache_test.dart`、`music_auto_sync_test.dart`、`music_tag_cache_test.dart` |
| `test/models/` | `catalog_models_test.dart`、`lrc_parser_test.dart`、`music_models_test.dart` |
| `test/player/` | `smooth_mpv_surface_test.dart`、`subtitle_matcher_test.dart` |
| `test/ui/` | `favorites_and_reset_test.dart`、`music_player_topbar_test.dart`、`settings_lightweight_test.dart`、`widget_test.dart` |
| `test/regression/` | `known_issues_regression_test.dart` |

## 平台原生与工具

- `app/android/app/src/main/jniLibs/`：`arm64-v8a/libcore_proxy.so`、`armeabi-v7a/libcore_proxy.so`（Android TV 预编译库）
- `app/windows/`：Windows Runner（构建时自动复制 `core_proxy.dll`）
- `app/ios/`：iOS 工程（Phase 3 预留）
- `tools/quark_eof_probe.py`：CDN EOF Range 限速边界探测脚本
