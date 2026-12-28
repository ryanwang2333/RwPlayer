import 'dart:io';

import 'package:flutter/material.dart';
import 'package:window_manager/window_manager.dart';

import '../../theme/rw_theme_tokens.dart';

/// 极简自绘桌面窗口三键（最小化 / 最大化还原 / 关闭，关闭悬停红色高亮）。
///
/// 零 `onDoubleTap`，确保单击 0 延迟响应；自动适配日/夜双主题或播放页深色浮层。
class WindowCaptionButtons extends StatefulWidget {
  final double height;
  final bool forceDarkForeground;

  const WindowCaptionButtons({
    super.key,
    this.height = 36,
    this.forceDarkForeground = false,
  });

  @override
  State<WindowCaptionButtons> createState() => _WindowCaptionButtonsState();
}

class _WindowCaptionButtonsState extends State<WindowCaptionButtons>
    with WindowListener {
  bool _isMaximized = false;

  bool get _isDesktop =>
      Platform.isWindows || Platform.isMacOS || Platform.isLinux;

  @override
  void initState() {
    super.initState();
    if (_isDesktop) {
      windowManager.addListener(this);
      _syncMaximized();
    }
  }

  @override
  void dispose() {
    if (_isDesktop) {
      windowManager.removeListener(this);
    }
    super.dispose();
  }

  Future<void> _syncMaximized() async {
    try {
      final max = await windowManager.isMaximized();
      if (mounted && max != _isMaximized) {
        setState(() => _isMaximized = max);
      }
    } catch (_) {}
  }

  @override
  void onWindowMaximize() {
    if (mounted) setState(() => _isMaximized = true);
  }

  @override
  void onWindowUnmaximize() {
    if (mounted) setState(() => _isMaximized = false);
  }

  Future<void> _toggleMaximize() async {
    try {
      if (await windowManager.isMaximized()) {
        await windowManager.unmaximize();
      } else {
        await windowManager.maximize();
      }
    } catch (_) {}
  }

  @override
  Widget build(BuildContext context) {
    if (!_isDesktop) return const SizedBox.shrink();
    final t = context.rwTokens;
    final useLightIcons = widget.forceDarkForeground || t.isDark;
    final iconColor = useLightIcons
        ? const Color(0xDDE1E2ED)
        : t.onSurfaceVariant;
    final hoverBg = useLightIcons
        ? const Color(0x26FFFFFF)
        : t.hoverFill;

    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        _CaptionButton(
          height: widget.height,
          tooltip: '最小化',
          icon: Icons.remove_rounded,
          iconSize: 16,
          iconColor: iconColor,
          hoverBg: hoverBg,
          hoverIconColor: useLightIcons ? Colors.white : t.onSurface,
          onTap: () => windowManager.minimize(),
        ),
        _CaptionButton(
          height: widget.height,
          tooltip: _isMaximized ? '向下还原' : '最大化',
          icon: _isMaximized
              ? Icons.filter_none_rounded
              : Icons.crop_square_rounded,
          iconSize: _isMaximized ? 11.5 : 13.5,
          iconColor: iconColor,
          hoverBg: hoverBg,
          hoverIconColor: useLightIcons ? Colors.white : t.onSurface,
          onTap: _toggleMaximize,
        ),
        _CaptionButton(
          height: widget.height,
          tooltip: '关闭',
          icon: Icons.close_rounded,
          iconSize: 16,
          iconColor: iconColor,
          hoverBg: const Color(0xFFE81123),
          hoverIconColor: Colors.white,
          onTap: () => windowManager.close(),
        ),
      ],
    );
  }
}

class _CaptionButton extends StatefulWidget {
  final double height;
  final String tooltip;
  final IconData icon;
  final double iconSize;
  final Color iconColor;
  final Color hoverBg;
  final Color hoverIconColor;
  final VoidCallback onTap;

  const _CaptionButton({
    required this.height,
    required this.tooltip,
    required this.icon,
    required this.iconSize,
    required this.iconColor,
    required this.hoverBg,
    required this.hoverIconColor,
    required this.onTap,
  });

  @override
  State<_CaptionButton> createState() => _CaptionButtonState();
}

class _CaptionButtonState extends State<_CaptionButton> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    return Tooltip(
      message: widget.tooltip,
      waitDuration: const Duration(milliseconds: 500),
      child: MouseRegion(
        cursor: SystemMouseCursors.click,
        onEnter: (_) => setState(() => _hovered = true),
        onExit: (_) => setState(() => _hovered = false),
        child: GestureDetector(
          behavior: HitTestBehavior.opaque,
          onTap: widget.onTap,
          child: AnimatedContainer(
            duration: const Duration(milliseconds: 100),
            width: 46,
            height: widget.height,
            color: _hovered ? widget.hoverBg : Colors.transparent,
            alignment: Alignment.center,
            child: Icon(
              widget.icon,
              size: widget.iconSize,
              color: _hovered ? widget.hoverIconColor : widget.iconColor,
            ),
          ),
        ),
      ),
    );
  }
}
