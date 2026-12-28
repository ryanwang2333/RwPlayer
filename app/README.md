# RwPlayer Flutter App

RwPlayer 跨平台客户端工程（Windows 桌面端已可用，Android TV 与移动端规划中）。

项目介绍、架构说明与完整构建流程请见仓库根目录：

- [../README.md](../README.md) — 特性概览与快速开始
- [../INDEX.md](../INDEX.md) — 全仓库目录与文件快速索引
- [../docs/PLAN.md](../docs/PLAN.md) — 架构规范与协议红线
- [../docs/HANDOFF.md](../docs/HANDOFF.md) — 开发交接与模块速查

## 常用命令

> 构建 Windows Release 前，请先在 `../core-proxy` 执行 `cargo build --release` 生成 `core_proxy.dll`。

```bash
flutter pub get
flutter analyze --no-fatal-infos
flutter test
flutter build windows --release
```
