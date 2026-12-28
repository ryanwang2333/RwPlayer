import 'dart:async';
import 'dart:math' show min;

import 'package:flutter/widgets.dart';
import 'package:mpv_kit_video/mpv_kit_video.dart';

/// 固定高清基准纹理默认上限（1080p）。
const int kDefaultBaseTextureWidth = 1920;
const int kDefaultBaseTextureHeight = 1080;

/// 全屏观看 4K 等高分片源时的物理纹理上限。
const int kMaxFullScreenTextureWidth = 3840;
const int kMaxFullScreenTextureHeight = 2160;

int _roundEven(double value) {
  final rounded = (value / 2.0).round() * 2;
  return rounded < 2 ? 2 : rounded;
}

/// 解析手动画面比例字符串（`16:9` / `4:3` / `21:9`）为数值；`auto` / `stretch` 返回 `null`。
double? parseManualAspectRatio(String mode) => switch (mode) {
      '16:9' => 16.0 / 9.0,
      '4:3' => 4.0 / 3.0,
      '21:9' => 21.0 / 9.0,
      _ => null,
    };

/// 按视频原生显示宽高比计算固定高清基准纹理尺寸（不含黑边，偶数对齐）。
///
/// - 拖动窗口边框期间不会重新计算或重建底层 GPU 纹理；
/// - 仅在视频打开 / 原生分辨率或比例变化、切换全屏或显示器物理参数变化时使用；
/// - 默认上限为 `1920×1080`；全屏且原视频超过 `1080p` 时放宽至当前显示器物理分辨率（封顶 `3840×2160`）。
Size computeFixedMpvTextureSize({
  required MpvVideoParams? videoParams,
  Size? displayPhysicalSize,
  bool isFullScreen = false,
}) {
  final w = videoParams?.width;
  final h = videoParams?.height;
  final hasVideo = w != null && h != null && w > 0 && h > 0;

  final hasDisplay = displayPhysicalSize != null &&
      displayPhysicalSize.width.isFinite &&
      displayPhysicalSize.height.isFinite &&
      displayPhysicalSize.width > 0 &&
      displayPhysicalSize.height > 0;
  final dispW =
      hasDisplay ? displayPhysicalSize.width : kDefaultBaseTextureWidth.toDouble();
  final dispH =
      hasDisplay ? displayPhysicalSize.height : kDefaultBaseTextureHeight.toDouble();

  final double displayW;
  final double displayH;
  if (videoParams != null && hasVideo) {
    final rawAspect = videoParams.aspect;
    final aspect = (rawAspect != null && rawAspect.isFinite && rawAspect > 0)
        ? rawAspect
        : w / h;
    final rotated = (videoParams.rotate % 180) != 0;
    final unrotatedW = h * aspect;
    final unrotatedH = h.toDouble();
    displayW = rotated ? unrotatedH : unrotatedW;
    displayH = rotated ? unrotatedW : unrotatedH;
  } else {
    displayW = kDefaultBaseTextureWidth.toDouble();
    displayH = kDefaultBaseTextureHeight.toDouble();
  }

  double capW = kDefaultBaseTextureWidth.toDouble();
  double capH = kDefaultBaseTextureHeight.toDouble();
  final videoExceeds1080p = hasVideo &&
      (displayW > kDefaultBaseTextureWidth ||
          displayH > kDefaultBaseTextureHeight);
  if (isFullScreen && videoExceeds1080p && hasDisplay) {
    capW = dispW.clamp(
      kDefaultBaseTextureWidth.toDouble(),
      kMaxFullScreenTextureWidth.toDouble(),
    );
    capH = dispH.clamp(
      kDefaultBaseTextureHeight.toDouble(),
      kMaxFullScreenTextureHeight.toDouble(),
    );
  }

  final scale = min(capW / displayW, capH / displayH);
  var targetW = _roundEven(displayW * scale).toDouble();
  var targetH = _roundEven(displayH * scale).toDouble();

  if (targetW > kMaxFullScreenTextureWidth) {
    final s = kMaxFullScreenTextureWidth / targetW;
    targetW = kMaxFullScreenTextureWidth.toDouble();
    targetH = _roundEven(targetH * s).toDouble();
  }
  if (targetH > kMaxFullScreenTextureHeight) {
    final s = kMaxFullScreenTextureHeight / targetH;
    targetH = kMaxFullScreenTextureHeight.toDouble();
    targetW = _roundEven(targetW * s).toDouble();
  }

  return Size(targetW, targetH);
}

/// 纯 GPU 实时等比缩放视口：拖动窗口时仅由 Flutter 合成器 60fps 采样缩放，零重建、零裁切、零黑框。
class MpvTextureViewport extends StatelessWidget {
  final int textureId;
  final Size textureSize;
  final BoxFit fit;
  final double? aspectRatio;
  final FilterQuality filterQuality;

  const MpvTextureViewport({
    super.key,
    required this.textureId,
    required this.textureSize,
    this.fit = BoxFit.contain,
    this.aspectRatio,
    this.filterQuality = FilterQuality.medium,
  });

  @override
  Widget build(BuildContext context) {
    final textureChild = SizedBox(
      width: textureSize.width,
      height: textureSize.height,
      child: Texture(
        textureId: textureId,
        filterQuality: filterQuality,
      ),
    );

    final manualRatio = aspectRatio;
    if (manualRatio != null && manualRatio.isFinite && manualRatio > 0) {
      return SizedBox.expand(
        child: ColoredBox(
          color: const Color(0xFF000000),
          child: Center(
            child: AspectRatio(
              aspectRatio: manualRatio,
              child: FittedBox(
                fit: BoxFit.fill,
                alignment: Alignment.center,
                clipBehavior: Clip.hardEdge,
                child: textureChild,
              ),
            ),
          ),
        ),
      );
    }

    return SizedBox.expand(
      child: ColoredBox(
        color: const Color(0xFF000000),
        child: FittedBox(
          fit: fit == BoxFit.fill ? BoxFit.fill : BoxFit.contain,
          alignment: Alignment.center,
          clipBehavior: Clip.hardEdge,
          child: textureChild,
        ),
      ),
    );
  }
}

/// 浏览器级固定高清基准纹理 + GPU 实时等比缩放渲染表面：
/// - 彻底移除拖动窗口期间的防抖 `setSize` 纹理重建；
/// - 仅在视频打开 / 原生分辨率或比例变化、切换控制器、全屏高分屏上限变化或显示器 DPR 变化时同步一次纹理基准尺寸；
/// - Flutter 合成器直接对无黑边满幅纹理进行 60fps GPU 居中缩放，`16:9`/`4:3`/`21:9`/`stretch` 同样零纹理重建。
class SmoothMpvSurface extends StatefulWidget {
  final MpvVideoController controller;
  final BoxFit fit;
  final double? aspectRatio;
  final bool isFullScreen;

  const SmoothMpvSurface({
    super.key,
    required this.controller,
    this.fit = BoxFit.contain,
    this.aspectRatio,
    this.isFullScreen = false,
  });

  @override
  State<SmoothMpvSurface> createState() => _SmoothMpvSurfaceState();
}

class _SmoothMpvSurfaceState extends State<SmoothMpvSurface> {
  StreamSubscription<MpvVideoParams?>? _paramsSub;
  MpvVideoParams? _lastVideoParams;
  Size? _displayPhysicalSize;
  double? _lastDpr;
  Timer? _fullScreenSyncTimer;
  Size _textureSize = Size(
    kDefaultBaseTextureWidth.toDouble(),
    kDefaultBaseTextureHeight.toDouble(),
  );
  (int, int)? _committedPx;

  @override
  void initState() {
    super.initState();
    _attachController(widget.controller, notify: false);
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final dpr = MediaQuery.devicePixelRatioOf(context);
    final display = View.maybeOf(context)?.display;
    final hz = display?.refreshRate;
    if (hz != null) {
      widget.controller.syncDisplayRefreshRate(hz);
    }
    final nextDisplaySize = display?.size;
    final displayChanged =
        nextDisplaySize != _displayPhysicalSize || dpr != _lastDpr;
    _displayPhysicalSize = nextDisplaySize;
    _lastDpr = dpr;
    if (displayChanged || _committedPx == null) {
      _syncTextureSize(notify: false);
    }
  }

  @override
  void didUpdateWidget(covariant SmoothMpvSurface oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.controller, widget.controller)) {
      _fullScreenSyncTimer?.cancel();
      _fullScreenSyncTimer = null;
      _committedPx = null;
      _attachController(widget.controller, notify: true);
    } else if (oldWidget.isFullScreen != widget.isFullScreen) {
      // 全屏切换瞬间窗口样式与几何仍在变动，错峰 180ms 再同步纹理尺寸避免 GPU 竞态
      _fullScreenSyncTimer?.cancel();
      _fullScreenSyncTimer = Timer(const Duration(milliseconds: 180), () {
        _fullScreenSyncTimer = null;
        if (!mounted) return;
        _syncTextureSize(notify: true);
      });
    }
  }

  @override
  void dispose() {
    _fullScreenSyncTimer?.cancel();
    _fullScreenSyncTimer = null;
    _paramsSub?.cancel();
    super.dispose();
  }

  void _attachController(MpvVideoController controller, {required bool notify}) {
    _paramsSub?.cancel();
    final initial = controller.player.videoParams.value;
    if ((initial?.width ?? 0) > 0 && (initial?.height ?? 0) > 0) {
      _lastVideoParams = initial;
    } else {
      _lastVideoParams = null;
    }
    _syncTextureSize(notify: notify);
    _paramsSub = controller.player.videoParams.stream.listen((params) {
      if (!mounted) return;
      // 切集瞬间 mpv 可能短时上报 null 或 0×0，保留上一帧几何防止黑闪与多余重建
      if ((params?.width ?? 0) <= 0 || (params?.height ?? 0) <= 0) {
        return;
      }
      _lastVideoParams = params;
      _syncTextureSize(notify: true);
    });
  }

  void _syncTextureSize({required bool notify}) {
    _fullScreenSyncTimer?.cancel();
    _fullScreenSyncTimer = null;
    final target = computeFixedMpvTextureSize(
      videoParams: _lastVideoParams,
      displayPhysicalSize: _displayPhysicalSize,
      isFullScreen: widget.isFullScreen,
    );
    final targetPx = (target.width.round(), target.height.round());
    if (_committedPx == targetPx && _textureSize == target) {
      return;
    }
    _committedPx = targetPx;
    unawaited(widget.controller.setSize(targetPx.$1, targetPx.$2));
    if (notify && mounted) {
      setState(() => _textureSize = target);
    } else {
      _textureSize = target;
    }
  }

  @override
  Widget build(BuildContext context) {
    return RepaintBoundary(
      child: MpvTextureViewport(
        textureId: widget.controller.textureId,
        textureSize: _textureSize,
        fit: widget.fit,
        aspectRatio: widget.aspectRatio,
        filterQuality: FilterQuality.medium,
      ),
    );
  }
}
