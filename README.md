# RwPlayer

面向自建 [OpenList](https://github.com/OpenListTeam/OpenList) 服务的轻量跨平台影音与无损音乐播放器，内置 **Rust 本地有界分片代理**，专为云盘 302 直连场景优化（Windows 桌面端已可用，Android TV 与移动端规划中）。

> 目录与文件索引见 [INDEX.md](./INDEX.md) · 架构规范与协议红线见 [docs/PLAN.md](./docs/PLAN.md) · 开发交接与待办清单见 [docs/HANDOFF.md](./docs/HANDOFF.md)

![Platform](https://img.shields.io/badge/platform-Windows%20(Ready)%20%7C%20Android%20TV%20(Planned)%20%7C%20Mobile%20(Planned)-2563EB)
![Stack](https://img.shields.io/badge/stack-Flutter%20%2B%20Rust%20%2B%20libmpv-11131B)
![Status](https://img.shields.io/badge/version-v0.1.0-34D399)
![License](https://img.shields.io/badge/license-MIT-blue)

---

## 为什么做 RwPlayer

通用播放器直连网盘 302 地址时，常会遇到开放末尾 `Range` 被限速、临近文件尾（EOF）触发降速、跨 302 跳转透传 `Referer`/`Authorization` 导致 `403`、以及 IPv6 建连超时等问题。

RwPlayer 将这些问题统一收口在一个轻量、跨端共享的本地 Rust 分片代理内核（`core-proxy`）中，上层用 Flutter 提供简洁、零弹幕、本地数据物理隔离的现代化桌面端观影与听歌体验。

## 核心特性

### 1. Rust 本地分片代理（`core-proxy`）
- **随机本机端口 + Session Token**：仅监听 `127.0.0.1:0`，通过 C-ABI FFI 与客户端通信，视频与音频共用同一条流通道。
- **有界分片与并发预读**：将播放器的开放 `Range` 请求转换为固定 `16 MB` 有界分片 + 多路并发预读，规避网盘 CDN 对开放末尾请求的限速。
- **EOF 主尾分离**：末尾分片自动拆分并隔离最后 `64 KB` 尾段后在内存拼接，改善进度条跳尾与 MKV Cues / MP4 moov 读取速度。
- **302 请求头净化**：禁用 HTTP 自动重定向，手动跟进跳转并在直连 CDN 时强制剥离 `Referer` / `Authorization` / `Cookie` / `Origin`。
- **IPv4 优先与智能代理分流**：默认优先解析 IPv4 A 记录；国内常见网盘 CDN 域名默认直连（`.no_proxy()`），海外网盘保留系统代理，也可在连接高级设置中覆盖。
- **直链缓存续期与稀疏分片池**：本地缓存 302 直链并支持 `401/403/410` SingleFlight 静默续期；稀疏 LRU 分片池钉住首尾分片（默认桌面 `512 MB` / TV `128 MB`）。

### 2. 桌面端零拷贝观影（`mpv_kit_video` + `libmpv`）
- **纹理直出**：通过 `mpv_kit_video`（`vo=libmpv` / `libplacebo`）将视频渲染至 Flutter 纹理，规避传统 Win32 子窗口叠层字体发虚与点击穿透问题。
- **高规格解码与字幕**：支持 4K HEVC / HDR10 / 杜比视界、TrueHD / DTS-HD 音轨、以及 ASS / PGS 字幕。
- **纯 Flutter 播控界面（无弹幕）**：
  - 极简顶栏 + 两段式底栏（悬停增粗进度条 + 光标时间预览气泡 + 自适应长时长显示）。
  - 单击播停 / 双击全屏、短按 `←` / `→` 快退快进、长按 `→` 临时 `2.0x` 倍速、底层画面滚轮调音量（弹层与菜单滚动隔离）。
  - 自然排序选集、重复集号显式标识、5 秒播完自动连播、同目录字幕偏好记忆。
  - 可配置默认硬解模式（自动 / Copy / 软解）、音轨与字幕首选语言、字幕缩放倍率与音量持久化。
  - 内置实时诊断浮层（默认关闭，可通过画面右键菜单或 `Tab` 键开启）。

### 3. 只读海报墙（`rw_catalog.json` v1）
- **零写入网盘**：仅消费外部定时生成的只读静态索引与海报图片，不向网盘写入 `.nfo` / `poster.jpg`。
- **三步静默自动发现**：未手动指定 `catalogUrl` 时，依次尝试 `<baseUrl>/.well-known/rw-player.json`、同主域名 `catalog.<domain>/rw_catalog.json`、以及 OpenList 根目录 `/rw_catalog.json`。
- **增量同步与本地缓存**：支持 `Authorization: Bearer <token>` 请求头鉴权、ETag `304` 增量校验、启动后 30 分钟后台静默刷新，以及 `256 MB` 本地磁盘海报缓存。
- **平滑降级**：无索引时自动回退至文件浏览视图，不中断正常播放。
- **连载与多季展示**：支持 `series_status`（连载中 / 补齐中 / 已完结）、远端总集数、集数角标与分季进度显示。

### 4. 轻量无损音乐库
- **目录按需直映射**：默认直接映射 OpenList `/音乐` 目录（可在高级设置自定义），懒加载浏览，不做全盘递归扫描。
- **纯音频播放与元数据**：复用 `core-proxy` + 音频模式 `libmpv`，支持 FLAC / ALAC / WAV / DSF / MP3 等格式；内置纯 Dart 读取器通过单次 `1 MiB` Range 解析 FLAC / ID3v2 标签与封面，支持内嵌与同目录 `.lrc` 同步歌词。
- **双层本地缓存**：标签/封面/歌词本地缓存（10 分钟冷却自动同步与手动强刷）+ 默认 `1 GB` 滚动 LRU 离线音频缓存（支持 `0 / 512 MB / 1 GB / 2 GB / 4 GB`，红心曲目免淘汰）。
- **贴底播控 + 可展开详情页**：音乐页专属 `72px` 磨砂贴底播控条，点击可平滑滑入全幅沉浸式详情页；收起或按 `Esc` 不中断播放，进入视频播放页时自动暂停避让。

### 5. 本地隐私隔离与双主题 UI
- **单一 OpenList 连接**：前端去多数据源化，仅维护一份当前 OpenList 服务配置（支持 API / WebDAV 与可选 2FA `otp_code`）。
- **彻底本地独立**：观看历史、16:9 本地预览截帧、本地收藏、字幕偏好、红心歌单与音量/播放模式均存入本机 `AES-256-GCM` 加密存储，无第三方账号与云同步。
- **连接配置迁移**：支持离线加密配置码（`rwplayer://import?v=2`，仅含连接信息与可选索引地址，不携带个人播放记录）及 TV 局域网扫码配对协议（3 分钟临时端口 + 6 位 PIN）。
- **日/夜双主题**：Cinema Dark（暗夜影院）与 Frosted Daylight（日光磨砂），磨砂玻璃层级，无 `1px` 硬实线分割。

---

## 架构概览

```mermaid
flowchart LR
    UI["Flutter 跨端 UI\n(Desktop / TV / Mobile)"] -->|C-ABI FFI| Proxy["core-proxy (Rust)\n127.0.0.1:0"]
    UI --> Vault["本地加密存储\nAES-256-GCM"]
    UI --> Catalog["只读海报墙索引\nrw_catalog.json v1"]
    Proxy -->|16MB 有界分片\nEOF 主尾分离\n302 净化请求头| CDN["OpenList / 网盘 CDN"]
    Proxy -->|本地 HTTP 流| Player["播放内核\nWindows: libmpv 零拷贝\nTV: Media3 (计划)"]
```

## 目录结构

```text
.
├── core-proxy/              # Rust 本地有界分片代理（CDylib + CLI）
│   └── src/
│       ├── cache/           # 稀疏 LRU 分片池与 302 直链缓存
│       ├── fetcher/         # DNS IPv4 优先、代理分流、分片调度与 EOF 尾片分离
│       ├── openlist.rs      # OpenList API / WebDAV 302 解析器
│       ├── server.rs        # 本地 Axum 流服务与诊断端点
│       ├── telemetry.rs     # 实时速率/命中率/TTL 遥测快照
│       ├── lib.rs           # ProxyEngine 与 C-ABI FFI 导出
│       └── main.rs          # core-proxy-cli 独立调试工具
├── app/                     # Flutter 跨端应用（rw_player）
│   ├── lib/
│   │   ├── core/            # network / security / catalog / music / utils
│   │   ├── models/          # 连接配置、Catalog v1、音乐、LRC 与统一剧集模型
│   │   ├── player/          # 播放器抽象、mpv_kit_video 后端、音频控制器、卡顿监测、字幕与诊断
│   │   └── ui/              # theme / desktop(shell, library, player, music, settings, cache) / tv / mobile
│   ├── test/                # core / models / player / ui / regression 测试分组
│   ├── windows/             # Windows Runner（构建时自动复制 core_proxy.dll）
│   ├── android/             # Android / TV 工程（含 jniLibs/libcore_proxy.so，待 Phase 2 适配）
│   └── ios/                 # iOS 工程（待 Phase 3 适配）
├── docs/
│   ├── PLAN.md              # 架构设计、协议红线与路线图
│   └── HANDOFF.md           # 工程交接、文件速查与待办清单
├── tools/
│   └── quark_eof_probe.py   # CDN EOF Range 限速边界探测脚本（仅用于协议排查）
├── INDEX.md                 # 全仓库目录与文件快速索引
└── README.md                # 项目介绍与构建说明
```

---

## 快速开始（从源码构建）

### 环境要求

- **Rust**：Stable 工具链（含 `cargo`）
- **Flutter / Dart**：Flutter 3.50+（Dart SDK `>=3.10.0 <4.0.0`）
- **Windows 编译依赖**：Visual Studio 2022 Build Tools（C++ 桌面开发工作负载 + Windows SDK）

> **提示**：Windows 下请确保仓库路径为纯 ASCII（避免部分 Flutter AOT 工具链在非 ASCII 路径下异常）。

### 1. 构建 Rust 分片代理（`core-proxy`）

Windows 下请先在包含 MSVC 环境（如 Developer PowerShell 或已加载 `vcvars64.bat`）的终端中执行：

```bash
cd core-proxy
cargo test
cargo build --release
```

产物位于 `core-proxy/target/release/core_proxy.dll`，`app/windows/CMakeLists.txt` 会在构建 Flutter Windows 应用时自动将其复制到可执行文件同级目录。

### 2. 构建与运行 Flutter 客户端（`app`）

```bash
cd app
flutter pub get
flutter analyze
flutter test
flutter build windows --release
```

首次启动后进入「设置 → OpenList 连接」，填入 OpenList 服务器地址、用户名与密码并点击「登录并保存」即可开始使用；若部署了只读海报墙索引，客户端将自动发现并同步，也可在「高级设置」中手动指定地址与令牌。

### 3. 可选调试工具

**独立启动 `core-proxy-cli`**（输出可供 `mpv` / VLC 直接打开的本地代理流 URL）：

```bash
cd core-proxy
cargo run --release -- \
  --openlist-url https://your-openlist.example \
  --path "/movies/sample.mkv" \
  --token "YOUR_TOKEN"
```

**探测 CDN 尾片限速阈值**（`tools/quark_eof_probe.py`，仅标准库依赖）：

```bash
python tools/quark_eof_probe.py --url "https://your-302-or-cdn-url" --sample-mb 4
```

---

## 路线图

| 阶段 | 目标平台 / 模块 | 状态 |
| --- | --- | --- |
| Phase 0 | `core-proxy` 协议探测、有界分片与 CLI 验证 | ✅ 已完成 |
| Phase 1 | Windows 基础播放器、OpenList 直连、加密存储与诊断面板 | ✅ 已完成 |
| Phase 1.5 | 桌面端 UI 重构、单一 OpenList 模型与零拷贝播控 | ✅ 已完成 |
| Phase 1.6 | 只读海报墙（`rw_catalog.json` v1）、影片详情与多季连载展示 | ✅ 已完成 |
| Phase 1.7 | 轻量无损音乐库、本地缓存、贴底播控条与收藏海报墙化 | ✅ 已完成 |
| Phase 2 | Android TV 大屏端（`libcore_proxy.so` + 原生 `Media3` + 遥控器焦点 + 扫码配对） | 🚧 规划中 |
| Phase 3 | 移动端触控适配、弱网切换重连与可选扩展 | 📋 规划中 |

---

## 声明

- 本项目**仅作为自建 OpenList 服务的只读客户端播放器**，不内置、不提供、不分发任何影视、音乐资源、账号或代理服务。
- 使用者需自行搭建并维护合法的 OpenList 实例与媒体源，并遵守相关网盘服务条款及所在地区法律法规。

## 许可证

本项目基于 [MIT License](./LICENSE) 开源。
