# RW Player — 架构设计与技术规范

> 定位：面向单一 OpenList 302 直连的轻量、隐私优先跨平台影音与无损音乐播放器（Windows / Android TV / Mobile）。  
> 产品概览与构建步骤见 [README.md](./README.md) · 当前工程状态与交接清单见 [HANDOFF.md](./HANDOFF.md)。

---

## 1. 设计原则与非目标

1. **单一 OpenList 服务模型**：OpenList 服务端已将多个云盘统一挂载为目录树。客户端不设“多数据源切换 / 按源筛选”概念，仅维护一份当前连接配置；历史、收藏与字幕偏好统一以归一化 `filePath` 作为主键。
2. **纯只读消费、零写入网盘**：客户端绝不向网盘写入 `.nfo`、`poster.jpg` 或播放记录，避免触发网盘 API 限流并天然兼容只读账号。
3. **本地数据彻底物理隔离**：无第三方账号、无云同步。每台设备的观看历史、16:9 截帧缩略图、收藏夹、字幕偏好、红心歌单、音量与播放模式均仅存于本机 `AES-256-GCM` 加密存储。
4. **不做重型功能堆砌**：桌面端播控坚持无弹幕；音乐模块聚焦直连播放与目录懒加载，不做全盘递归扫盘、复杂音效 DSP 或服务端转码。

---

## 2. 底层流媒体协议红线

针对网盘 302 CDN 的常见限速与鉴权行为，`core-proxy` 必须严格遵守以下 5 条约束：

1. **有界分片 Range**：禁止向网盘 CDN 透传无 `Range` 或开放末尾 `bytes=N-` 的请求。代理层统一将播放器请求转为固定 `16 MB` 有界分片 + `2–3` 路并发预读。
2. **EOF 主尾分离**：部分 CDN 命中 `FileSize - 1` 会触发明显降速。末尾分片统一拆分为主段 `[P, S - 1 - 65536]` 与尾段 `[S - 65536, S - 1]`（默认保护窗 `64 KB`），拉取后在内存拼接。
3. **跨 302 净化请求头**：禁用 HTTP 客户端自动重定向。手动跟随 302 跳转与请求 CDN 直链时，仅保留干净的 `Range` 与 `User-Agent`，强制剥离 `Referer`、`Authorization`、`Cookie`、`Origin`（避免 `403 Referer ACL`）。
4. **IPv4 优先与双路代理分流**：默认优先解析 IPv4 A 记录（`ipv4_only: true`，规避部分 CDN IPv6 建连黑洞）。直连通道按域名分流：常见国内云盘 CDN 域名（`quark.cn`、`uc.cn`、`baidupcs.com`、`aliyundrive.net`、`alipan.com`、`123pan.com`、`115.com`、`189.cn` 等）默认 `.no_proxy()` 直连，其余保留系统代理，并允许连接配置显式覆盖。
5. **302 直链续期与稀疏首尾 Pin**：优先通过 OpenList `/api/fs/get` 获取 `raw_url` + `size`（兼容 WebDAV 302 与可选 2FA `otp_code`）；直链本地缓存并在剩余 TTL 不足或遇 `401/403/410` 时通过 SingleFlight 静默续期；稀疏 LRU 分片池钉住首尾分片，优化 MKV Cues / MP4 moov 读取与拖动回跳。

---

## 3. 整体架构

采用 **“共享 Rust 本地分片代理（`core-proxy`） + Flutter 跨端 UI + 分平台最优原生播放内核”**：

### 3.1 本地分片代理（`core-proxy/`，Rust）
- 绑定 `127.0.0.1:0` 随机端口，启动时生成随机 `session_token`。
- HTTP 路由（Axum）：
  - `GET/HEAD /stream/:token/:media_id`
  - `GET/HEAD /stream/:token/:media_id/*filename`（保留原始文件名后缀以辅助播放器容器识别）
  - `GET /diagnostics/:token`
  - `POST /admin/:token/register`
- 默认运行时档位（`ProxyRuntimeConfig`）：
  - **Desktop**：`16 MB` 分片 / `512 MB` 缓存池 / `3` 路并发预读
  - **TV / 低内存**：`16 MB` 分片 / `128 MB` 缓存池 / `2` 路并发预读
- 最小化 C-ABI FFI 导出（`core-proxy/src/lib.rs`）：
  - `rw_proxy_start(config_json)`
  - `rw_proxy_register_media(meta_json)`
  - `rw_proxy_get_diagnostics()`
  - `rw_proxy_stop()`
  - `rw_proxy_free_string(ptr)`
- 视频与无损音乐共用同一条本地代理流通道。

### 3.2 分平台播放内核策略
- **Windows 桌面端（已落地）**：
  - **视频**：`mpv_kit_video` 将 `libmpv`（`vo=libmpv` + `libplacebo`）纹理零拷贝渲染至 Flutter Texture，支持 4K HEVC / HDR10 / 杜比视界、TrueHD / DTS-HD 及 ASS / PGS 字幕。支持在设置中切换硬解策略（`auto` / `copy` / `no`）。
  - **音乐**：复用同一代理通道与音频模式 `libmpv`（无视频输出），支持 FLAC / ALAC / WAV / DSF / MP3 与实时参数遥测。
- **Android TV 端（Phase 2 规划）**：
  - 通过 `PlayerBackend` 抽象接入 Android 原生 `Media3 (ExoPlayer)` + `SurfaceView`，调用设备 `MediaCodec` 硬解、HDR/杜比视界通路与音频透传（按需补充 FFmpeg 音频扩展兜底）。
  - 预留 `ACTION_VIEW` Intent 调用系统或外部播放器作为兜底。
- **移动端（Phase 3 规划）**：
  - 复用 `core-proxy` 与 `PlayerBackend` 抽象，适配触控交互与 Wi-Fi / 蜂窝网络切换重连。

---

## 4. 只读海报墙索引协议（`rw_catalog.json` v1）

### 4.1 JSON 契约

```json
{
  "version": 1,
  "generated_at": "2026-12-21T03:00:00Z",
  "image_base_url": "/images/",
  "items": [
    {
      "id": "tmdb-tv-123456",
      "media_type": "series",
      "title": "片名",
      "original_title": "Original Title",
      "year": 2024,
      "rating": 8.4,
      "genres": ["剧情"],
      "region": "",
      "overview": "简介文本",
      "poster": "posters/tv_123456.jpg",
      "backdrop": "backdrops/tv_123456.jpg",
      "quality_badges": ["4K", "HDR", "WEB-DL"],
      "pool": "normal",
      "series_status": "ongoing",
      "total_episodes": 24,
      "episode_badge": "更至 12 集",
      "tmdb_season_counts": { "1": 24 },
      "added_at": "2026-12-20T12:00:00Z",
      "dir_path": "/Series/Show (2024)",
      "file_path": null,
      "size_bytes": 0,
      "seasons": [
        {
          "season_number": 1,
          "name": "第 1 季",
          "episodes": [
            {
              "episode_number": 1,
              "title": "第 1 集",
              "file_path": "/Series/Show (2024)/Season 01/S01E01.mkv",
              "file_name": "S01E01.mkv",
              "size_bytes": 3221225472,
              "quality_badges": ["4K", "WEB-DL"]
            }
          ]
        }
      ]
    }
  ]
}
```

关键约定：
- `media_type`：`movie` / `series` / `anime`（对应 `电影 / 剧集 / 动漫`）。
- `pool`：`rolling` / `permanent` / `normal`（缺省按 `normal`）。
- `series_status`（可选）：`ongoing`（连载中）/ `filling`（补齐中）/ `completed`（已完结）。
- `total_episodes` / `episode_badge` / `tmdb_season_counts`（可选）：用于准确展示单季与多季连载进度，客户端均做宽容解析（单条缺失或类型异常不影响整库加载）。
- `poster` / `backdrop`：支持完整 URL 或相对路径（优先拼接 `image_base_url`；若 `image_base_url` 为相对路径则基于 `catalogUrl` 的 origin 补全）。
- 电影使用顶层 `file_path` 与 `size_bytes`；剧集与动漫使用 `seasons[].episodes[]`。

### 4.2 索引发现、鉴权与缓存策略
1. 若用户手动配置了 `catalogUrl`，直接使用该地址。
2. 未配置 `catalogUrl` 且已连接 OpenList 时，按顺序静默自动发现：
   1. `GET <baseUrl>/.well-known/rw-player.json`（5s 超时，解析可选 `catalog_url`）
   2. 通用同主域名推导 `<scheme>://catalog.<rest>/rw_catalog.json`（仅适用于 `http/https`、3 段及以上非 IP/`localhost` 域名，保留非默认端口）
   3. OpenList 根目录 `/rw_catalog.json`（`404` 静默视为未部署索引）
3. **鉴权规范**：强制使用 `Authorization: Bearer <token>` 请求头（优先使用 `catalogToken`，为空时复用 OpenList JWT；遇 `401` 自动重登刷新一次），严禁将 Token 拼接至 URL Query；跨站重定向时按协议红线剥离敏感请求头。
4. **缓存与刷新**：支持 `If-None-Match` ETag `304` 增量校验；本地持久化索引缓存 + `256 MB` LRU 海报磁盘缓存；应用启动时同步，空闲期间每 30 分钟后台静默检查更新（处于播放页时跳过）。

### 4.3 可选配套服务端架构（独立部署）
RwPlayer 不强绑定任何后端服务。若需自建自动化索引服务，推荐遵循以下原则：
- **零视频流量中转、零写入网盘**：仅定时只读扫描 OpenList 目录树并匹配外部元数据，输出单一 `rw_catalog.json` 与海报缓存反代。
- **独立管理目录与生命周期**：如需自动追更/淘汰，可在网盘侧自行划分滚动库与永久收藏目录，通过服务端逻辑与网盘移动接口隔离风险，客户端始终只读消费。

---

## 5. UI 设计系统与信息架构

桌面端 UI 以代码内 `app/lib/ui/theme/rw_theme_tokens.dart` 与 `app/lib/ui/theme/rw_glass.dart` 为唯一视觉真源。

- **视觉原则**：极简磨砂玻璃层级（半透明背景色阶 + 留白 + 极淡描边），禁止使用 `1px` 实线硬分割线。
- **日/夜双第一等主题**：
  - **Cinema Dark**：背景层级 `#11131B` → `#191B23` → `#1D1F27` → `#282A32`，主色 `#B4C5FF` / `#2563EB`，文字 `#E1E2ED` / `#C3C6D7`。
  - **Frosted Daylight**：背景层级 `#FAF8FF` → `#F3F3FE` → `#FFFFFF`，主色 `#004AC6` / `#2563EB`，文字 `#191B23` / `#434655`。
  - **状态与字体**：在线点 `#34D399`；字体栈 `Inter` + `Noto Sans SC`（Windows 回退 `Microsoft YaHei UI`）+ `JetBrains Mono`（时间码、码率强制 `tabular-nums`）。
- **桌面端结构**：
  - **固定 `220px` 左侧磨砂侧边栏**：Logo + 日/夜切换、全局搜索框、媒体库（`电影 / 剧集 / 动漫 / 音乐`）、个人区（`收藏 / 历史 / 文件`）、底部（`刷新 / 设置`）。
  - **7 个核心视图**：
    - `电影 / 剧集 / 动漫`：Hero Banner（优先继续观看）+ 题材筛选 + 响应式 5 列 2:3 海报墙 + 详情页。
    - `音乐`：`/音乐` 目录按需浏览 + 「我喜欢的音乐」双视图 + `72px` 专属贴底播控条 + 可展开全幅沉浸详情页。
    - `收藏`：与海报墙一致的 2:3 匹配卡片（支持取消收藏）+ 未匹配文件/目录分组。
    - `历史`：16:9 本地截帧预览卡片 + 进度条 + 一键续播。
    - `文件`：单行面包屑 + 内联过滤 + 无边框文件行。
    - `设置`：`通用与外观`、`OpenList 连接`（默认极简 3 输入框，低频参数收进折叠高级设置）、`播放与字幕`、`存储与数据` 4 组轻量化收口。
    - `播放页`：纯 Flutter 渲染、极简 `48px` 顶栏、两段式控制栏、诊断面板默认关闭（右键菜单 / `Tab` 开启）。

---

## 6. 数据安全与配置迁移

- **本地加密库**：用户状态（连接凭据、进度、收藏、字幕偏好、红心歌单、音量、播放模式等）通过本机随机 256-bit 密钥 + `AES-256-GCM` + `zlib` 加密落盘。
- **离线加密配置码**：`rwplayer://import?v=2&d=...`（`PBKDF2-HMAC-SHA256` 100,000 次迭代 + `AES-256-GCM` + `zlib`），仅迁移单一 OpenList 连接及可选海报墙索引地址/令牌，不携带历史记录、收藏或歌单。
- **局域网扫码配对**：`LanPairingService` 在 TV 端按需开启 3 分钟临时 HTTP 服务，绑定一次性 6 位 PIN 校验，方便手机浏览器扫码下发连接配置。

---

## 7. 分阶段路线与验收标准

- **Phase 0（已完成）**：`core-proxy` 协议探测与 CLI 验证（有界分片、EOF 主尾分离、302 净化、IPv4 优先）。
- **Phase 1（已完成）**：Windows 基础播放器链路（OpenList API、加密存储、`libmpv` 内嵌、字幕匹配、诊断浮层）。
- **Phase 1.5（已完成）**：桌面端 UI 体系重构、单一 OpenList 模型、无边框窗口与 `mpv_kit_video` 零拷贝播控。
- **Phase 1.6（已完成）**：只读海报墙（`rw_catalog.json` v1）、三步自动发现、ETag 同步、详情页与连载多季状态展示。
- **Phase 1.7（已完成）**：轻量无损音乐库、双层本地缓存（标签/封面/歌词 + 1 GB LRU 音频）、贴底播控与可滑入详情页、收藏海报墙化与数据重置。
- **Phase 2（规划中）**：Android TV 大屏端 — 交叉编译 `libcore_proxy.so`、原生 `Media3` 硬解与 HDR/杜比视界通路、D-Pad 遥控器焦点界面、局域网扫码配对与 `LEANBACK_LAUNCHER`。
- **Phase 3（规划中）**：移动端适配 — 响应式触控布局、手势控制与弱网/切网平滑重连；按需评估画中画、CUE 分轨等远期特性。
