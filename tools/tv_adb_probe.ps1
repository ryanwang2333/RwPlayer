<#
.SYNOPSIS
    通用 Android TV ADB 探测与播片压测脚本（覆盖调研报告 4.2 节全部 7 组命令）。

.PARAMETER PackageName
    目标应用包名，默认 io.github.ryanwang2333.rw_player。

.PARAMETER Mode
    probe：执行第 1–6 组硬件/HDR/解码器/音频直通/字体与包名基线探测；
    perf ：执行第 7 组运行期 meminfo / gfxinfo / media_session 压测采集；
    all  ：依次执行全部 7 组。

.PARAMETER ResetGfx
    在 perf 模式下先执行 gfxinfo reset，便于开始海报墙滚动压测前清零帧率统计。
#>
param(
    [string]$PackageName = "io.github.ryanwang2333.rw_player",
    [ValidateSet("probe", "perf", "all")]
    [string]$Mode = "probe",
    [switch]$ResetGfx
)

$ErrorActionPreference = "Stop"

function Assert-Adb {
    if (-not (Get-Command adb -ErrorAction SilentlyContinue)) {
        throw "未在 PATH 中找到 adb，请先将 Android SDK platform-tools 加入环境变量。"
    }
    $devices = adb devices | Select-Object -Skip 1 | Where-Object { $_ -match "\tdevice$" }
    if (-not $devices) {
        throw "未检测到在线 ADB 设备，请确认电视/盒子已连接并授权调试。"
    }
    Write-Host "已连接设备：" -ForegroundColor Green
    $devices | ForEach-Object { Write-Host "  $_" }
}

function Run-Group {
    param([string]$Title, [string]$ShellCmd)
    Write-Host ""
    Write-Host "=== $Title ===" -ForegroundColor Cyan
    adb shell $ShellCmd
}

Assert-Adb

if ($Mode -eq "probe" -or $Mode -eq "all") {
    Run-Group "1. 基础硬件、SoC、Android 版本、ABI 与内存页大小" `
        "getprop ro.product.manufacturer; getprop ro.product.model; getprop ro.hardware; getprop ro.board.platform; getprop ro.build.version.release; getprop ro.build.version.sdk; getprop ro.product.cpu.abilist; getconf PAGE_SIZE"

    Run-Group "2. 内存总量与冷启动可用内存（验证 memoryTier 自动分档）" `
        "cat /proc/meminfo | grep -E 'MemTotal|MemFree|MemAvailable|SwapTotal'"

    Run-Group "3. 系统 UI 画布分辨率、DPI、面板 HDR 类型与刷新率模式" `
        "wm size; wm density; dumpsys display | grep -iE 'mBaseDisplayInfo|supportedModes|supportedHdrTypes|DisplayModeRecord' | head -n 60"

    Run-Group "4. 硬件视频解码器清单（HEVC / Dolby Vision / AV1 / Tunneled）" `
        "dumpsys media.player | grep -iE 'dolby|hevc|av01|tunneled|decoder' | head -n 80"

    Run-Group "5. 音频链路真实直通格式与采样率（接功放/回音壁后更有参考价值）" `
        "dumpsys media.audio_policy | grep -iE 'AUDIO_FORMAT_|e_ac3|truehd|dts|mat|sampling rates|HDMI|ARC' | head -n 80"

    Run-Group "6. 系统 CJK 字体与设置/安装器包名核查（字幕字库与自更新授权页可用性）" `
        "ls -lh /system/fonts /product/fonts 2>/dev/null | grep -iE 'cjk|hans|sc|hei|noto'; echo '---'; pm list packages | grep -iE 'settings|packageinstaller'"
}

if ($Mode -eq "perf" -or $Mode -eq "all") {
    if ($ResetGfx) {
        Run-Group "7a. 重置 gfxinfo 渲染统计（请随后滚动海报墙约 10 秒）" `
            "dumpsys gfxinfo $PackageName reset"
    }
    Run-Group "7b. 运行期内存（TOTAL PSS / Native Heap / Graphics）" `
        "dumpsys meminfo $PackageName"
    Run-Group "7c. 海报墙渲染掉帧率（Janky frames / 90th / 95th）" `
        "dumpsys gfxinfo $PackageName"
    Run-Group "7d. Media3 媒体会话状态（后台音乐服务与媒体键）" `
        "dumpsys media_session | grep -E 'state=PlaybackState|active'"
}

Write-Host ""
Write-Host "ADB 探测完成（Mode=$Mode, Package=$PackageName）。" -ForegroundColor Green
