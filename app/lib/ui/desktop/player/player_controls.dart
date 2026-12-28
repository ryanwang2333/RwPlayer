import 'dart:ui';

import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';

import '../../../core/network/openlist_api.dart';
import '../../../models/player_episode_item.dart';
import '../../../player/player_backend.dart';
import '../../../models/source_config.dart';
import '../../theme/rw_theme_tokens.dart';
import '../../../core/utils/media_utils.dart';

/// 播放页时间格式化（`MM:SS` 或 `H:MM:SS`）。
String formatPlayerTime(Duration d) {
  final totalSecs = d.inSeconds < 0 ? 0 : d.inSeconds;
  final h = totalSecs ~/ 3600;
  final m = ((totalSecs % 3600) ~/ 60).toString().padLeft(2, '0');
  final s = (totalSecs % 60).toString().padLeft(2, '0');
  return h > 0 ? '$h:$m:$s' : '$m:$s';
}

/// 统一的深色磨砂浮层面板（严禁点击穿透）。
class PlayerGlassPanel extends StatelessWidget {
  final Widget child;
  final EdgeInsetsGeometry padding;
  final double borderRadius;
  final double? width;
  final BoxConstraints? constraints;

  const PlayerGlassPanel({
    super.key,
    required this.child,
    this.padding = const EdgeInsets.symmetric(vertical: 6),
    this.borderRadius = 12,
    this.width,
    this.constraints,
  });

  @override
  Widget build(BuildContext context) {
    final radius = BorderRadius.circular(borderRadius);
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: () {},
      onSecondaryTap: () {},
      child: ClipRRect(
        borderRadius: radius,
        child: BackdropFilter(
          filter: ImageFilter.blur(sigmaX: 20, sigmaY: 20),
          child: Container(
            width: width,
            constraints: constraints,
            padding: padding,
            decoration: BoxDecoration(
              color: const Color(0xD9161822),
              borderRadius: radius,
              border: Border.all(color: const Color(0x28FFFFFF)),
              boxShadow: const [
                BoxShadow(
                  color: Color(0x80000000),
                  blurRadius: 24,
                  offset: Offset(0, 10),
                ),
              ],
            ),
            child: child,
          ),
        ),
      ),
    );
  }
}

/// 全宽 B 站风格智能进度条：
/// - 底轨 + 缓冲条 (`demuxer-cache-time`) + 主题亮蓝已播条；
/// - 鼠标悬停平滑增粗 (`3px → 6px`) 并跟随光标显示等宽时间预览气泡；
/// - 拖拽松手精准 Seek；完全消费点击/拖动事件，绝不穿透到底层画面。
class BiliProgressBar extends StatefulWidget {
  final Duration position;
  final Duration duration;
  final Duration buffered;
  final ValueChanged<Duration> onSeek;
  final ValueChanged<bool>? onDragStateChanged;

  const BiliProgressBar({
    super.key,
    required this.position,
    required this.duration,
    required this.buffered,
    required this.onSeek,
    this.onDragStateChanged,
  });

  @override
  State<BiliProgressBar> createState() => _BiliProgressBarState();
}

class _BiliProgressBarState extends State<BiliProgressBar> {
  bool _hovering = false;
  bool _dragging = false;
  double? _hoverRatio;
  double? _dragRatio;

  double _ratioFromDx(double dx, double width) {
    if (width <= 0) return 0;
    return (dx / width).clamp(0.0, 1.0);
  }

  Duration _durationFromRatio(double ratio) {
    final totalMs = widget.duration.inMilliseconds;
    if (totalMs <= 0) return Duration.zero;
    return Duration(milliseconds: (totalMs * ratio).round().clamp(0, totalMs));
  }

  @override
  Widget build(BuildContext context) {
    final totalMs = widget.duration.inMilliseconds;
    final playedRatio = _dragging && _dragRatio != null
        ? _dragRatio!
        : (totalMs > 0
            ? (widget.position.inMilliseconds / totalMs).clamp(0.0, 1.0)
            : 0.0);
    final bufferedRatio = totalMs > 0
        ? (widget.buffered.inMilliseconds / totalMs).clamp(0.0, 1.0)
        : 0.0;
    final expanded = _hovering || _dragging;
    final trackHeight = expanded ? 6.0 : 3.0;
    final thumbSize = expanded ? 13.0 : 0.0;
    final previewRatio = _dragging ? (_dragRatio ?? playedRatio) : _hoverRatio;

    return LayoutBuilder(
      builder: (context, constraints) {
        final width = constraints.maxWidth;
        final previewTime = previewRatio == null
            ? null
            : formatPlayerTime(_durationFromRatio(previewRatio));
        final previewStyle = RwTypography.monoSm(
          const Color(0xFFE1E2ED),
          fontSize: 11,
        );
        double bubbleWidth = 56.0;
        if (previewTime != null) {
          final painter = TextPainter(
            text: TextSpan(text: previewTime, style: previewStyle),
            textDirection: TextDirection.ltr,
            maxLines: 1,
          )..layout();
          // 水平 padding 7*2 + 边框 1*2 + 余量 4
          bubbleWidth = (painter.width + 20.0).clamp(52.0, width > 0 ? width : 200.0);
        }
        final halfBubble = bubbleWidth / 2;
        final maxLeft = (width - bubbleWidth).clamp(0.0, width);
        final bubbleLeft = previewRatio == null
            ? 0.0
            : (previewRatio * width - halfBubble).clamp(0.0, maxLeft);

        return MouseRegion(
          cursor: SystemMouseCursors.click,
          onEnter: (_) => setState(() => _hovering = true),
          onExit: (_) => setState(() {
            _hovering = false;
            if (!_dragging) _hoverRatio = null;
          }),
          onHover: (e) {
            setState(() {
              _hoverRatio = _ratioFromDx(e.localPosition.dx, width);
            });
          },
          child: GestureDetector(
            behavior: HitTestBehavior.opaque,
            onTapDown: (d) {
              if (totalMs <= 0) return;
              final ratio = _ratioFromDx(d.localPosition.dx, width);
              setState(() {
                _hoverRatio = ratio;
                _dragRatio = ratio;
              });
            },
            onTapUp: (d) {
              if (totalMs <= 0) return;
              final ratio = _ratioFromDx(d.localPosition.dx, width);
              setState(() => _dragRatio = null);
              widget.onSeek(_durationFromRatio(ratio));
            },
            onTapCancel: () {
              if (!_dragging) setState(() => _dragRatio = null);
            },
            onHorizontalDragStart: (d) {
              if (totalMs <= 0) return;
              final ratio = _ratioFromDx(d.localPosition.dx, width);
              setState(() {
                _dragging = true;
                _dragRatio = ratio;
                _hoverRatio = ratio;
              });
              widget.onDragStateChanged?.call(true);
            },
            onHorizontalDragUpdate: (d) {
              if (totalMs <= 0) return;
              final ratio = _ratioFromDx(d.localPosition.dx, width);
              setState(() {
                _dragRatio = ratio;
                _hoverRatio = ratio;
              });
            },
            onHorizontalDragEnd: (_) {
              final ratio = _dragRatio;
              setState(() {
                _dragging = false;
                _dragRatio = null;
              });
              widget.onDragStateChanged?.call(false);
              if (ratio != null && totalMs > 0) {
                widget.onSeek(_durationFromRatio(ratio));
              }
            },
            onHorizontalDragCancel: () {
              setState(() {
                _dragging = false;
                _dragRatio = null;
              });
              widget.onDragStateChanged?.call(false);
            },
            child: SizedBox(
              height: 22,
              child: Stack(
                clipBehavior: Clip.none,
                alignment: Alignment.centerLeft,
                children: [
                  // 光标悬停/拖拽时间预览气泡
                  if (expanded && previewTime != null && totalMs > 0)
                    Positioned(
                      left: bubbleLeft,
                      bottom: 20,
                      child: IgnorePointer(
                        child: Container(
                          width: bubbleWidth,
                          padding: const EdgeInsets.symmetric(
                            horizontal: 7,
                            vertical: 3,
                          ),
                          decoration: BoxDecoration(
                            color: const Color(0xE6161822),
                            borderRadius: BorderRadius.circular(6),
                            border: Border.all(
                              color: const Color(0x28FFFFFF),
                            ),
                          ),
                          child: Text(
                            previewTime,
                            textAlign: TextAlign.center,
                            maxLines: 1,
                            softWrap: false,
                            overflow: TextOverflow.visible,
                            style: previewStyle,
                          ),
                        ),
                      ),
                    ),
                  // 进度底轨
                  AnimatedContainer(
                    duration: const Duration(milliseconds: 140),
                    curve: Curves.easeOut,
                    height: trackHeight,
                    width: width,
                    decoration: BoxDecoration(
                      color: const Color(0x3DFFFFFF),
                      borderRadius: BorderRadius.circular(trackHeight / 2),
                    ),
                  ),
                  // 缓冲进度条（demuxer-cache-time）
                  AnimatedContainer(
                    duration: const Duration(milliseconds: 140),
                    curve: Curves.easeOut,
                    height: trackHeight,
                    width: width * bufferedRatio,
                    decoration: BoxDecoration(
                      color: const Color(0x73FFFFFF),
                      borderRadius: BorderRadius.circular(trackHeight / 2),
                    ),
                  ),
                  // 悬停预读高亮指示
                  if (_hovering && !_dragging && _hoverRatio != null)
                    Container(
                      height: trackHeight,
                      width: width * _hoverRatio!,
                      decoration: BoxDecoration(
                        color: const Color(0x2EFFFFFF),
                        borderRadius: BorderRadius.circular(trackHeight / 2),
                      ),
                    ),
                  // 主题亮蓝已播条
                  AnimatedContainer(
                    duration: _dragging
                        ? Duration.zero
                        : const Duration(milliseconds: 140),
                    curve: Curves.easeOut,
                    height: trackHeight,
                    width: width * playedRatio,
                    decoration: BoxDecoration(
                      gradient: const LinearGradient(
                        colors: [Color(0xFF2563EB), Color(0xFF6B9BFF)],
                      ),
                      borderRadius: BorderRadius.circular(trackHeight / 2),
                    ),
                  ),
                  // 拇指圆点
                  if (expanded)
                    Positioned(
                      left: (width * playedRatio - thumbSize / 2)
                          .clamp(0.0, (width - thumbSize).clamp(0.0, width)),
                      child: AnimatedContainer(
                        duration: const Duration(milliseconds: 120),
                        width: thumbSize,
                        height: thumbSize,
                        decoration: BoxDecoration(
                          color: Colors.white,
                          shape: BoxShape.circle,
                          boxShadow: [
                            BoxShadow(
                              color: const Color(0xFF2563EB)
                                  .withValues(alpha: 0.7),
                              blurRadius: 8,
                            ),
                          ],
                        ),
                      ),
                    ),
                ],
              ),
            ),
          ),
        );
      },
    );
  }
}

/// 隐藏控制栏时窗口最底边保留的 `2px` 极细贴边进度线。
class SlimEdgeProgressBar extends StatelessWidget {
  final Duration position;
  final Duration duration;
  final Duration buffered;

  const SlimEdgeProgressBar({
    super.key,
    required this.position,
    required this.duration,
    required this.buffered,
  });

  @override
  Widget build(BuildContext context) {
    final totalMs = duration.inMilliseconds;
    final playedRatio =
        totalMs > 0 ? (position.inMilliseconds / totalMs).clamp(0.0, 1.0) : 0.0;
    final bufferedRatio =
        totalMs > 0 ? (buffered.inMilliseconds / totalMs).clamp(0.0, 1.0) : 0.0;
    return IgnorePointer(
      child: SizedBox(
        height: 2,
        width: double.infinity,
        child: Stack(
          children: [
            Container(color: const Color(0x28FFFFFF)),
            FractionallySizedBox(
              widthFactor: bufferedRatio,
              child: Container(color: const Color(0x66FFFFFF)),
            ),
            FractionallySizedBox(
              widthFactor: playedRatio,
              child: Container(color: const Color(0xFF5E8BFF)),
            ),
          ],
        ),
      ),
    );
  }
}

/// 中央点击暂停/继续的半透明圆形缩放淡出动效。
class CenterTapPulse extends StatefulWidget {
  final bool playing;
  final int pulseId;

  const CenterTapPulse({
    super.key,
    required this.playing,
    required this.pulseId,
  });

  @override
  State<CenterTapPulse> createState() => _CenterTapPulseState();
}

class _CenterTapPulseState extends State<CenterTapPulse>
    with SingleTickerProviderStateMixin {
  late final AnimationController _ctrl = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 420),
  );
  late final Animation<double> _scale = Tween<double>(begin: 0.78, end: 1.24)
      .animate(CurvedAnimation(parent: _ctrl, curve: Curves.easeOutCubic));
  late final Animation<double> _opacity = TweenSequence<double>([
    TweenSequenceItem(tween: Tween(begin: 0.0, end: 0.92), weight: 22),
    TweenSequenceItem(tween: Tween(begin: 0.92, end: 0.0), weight: 78),
  ]).animate(CurvedAnimation(parent: _ctrl, curve: Curves.easeOut));

  @override
  void didUpdateWidget(covariant CenterTapPulse oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.pulseId != oldWidget.pulseId && widget.pulseId > 0) {
      _ctrl.forward(from: 0);
    }
  }

  @override
  void dispose() {
    _ctrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    if (widget.pulseId == 0) return const SizedBox.shrink();
    return IgnorePointer(
      child: AnimatedBuilder(
        animation: _ctrl,
        builder: (_, __) {
          if (_opacity.value <= 0.001) return const SizedBox.shrink();
          return Opacity(
            opacity: _opacity.value,
            child: Transform.scale(
              scale: _scale.value,
              child: Container(
                width: 72,
                height: 72,
                decoration: BoxDecoration(
                  color: const Color(0x9911131B),
                  shape: BoxShape.circle,
                  border: Border.all(color: const Color(0x38FFFFFF)),
                ),
                child: Icon(
                  widget.playing
                      ? Icons.play_arrow_rounded
                      : Icons.pause_rounded,
                  color: Colors.white,
                  size: 40,
                ),
              ),
            ),
          );
        },
      ),
    );
  }
}

/// 竖向音量滑条组件（用于底栏「音量」悬停浮层）。
class VerticalVolumeSlider extends StatelessWidget {
  final double volume;
  final bool muted;
  final ValueChanged<double> onChanged;
  final ValueChanged<double>? onScroll;

  const VerticalVolumeSlider({
    super.key,
    required this.volume,
    required this.muted,
    required this.onChanged,
    this.onScroll,
  });

  @override
  Widget build(BuildContext context) {
    final effective = muted ? 0.0 : volume.clamp(0.0, 100.0);
    return Listener(
      onPointerSignal: (event) {
        if (event is PointerScrollEvent && onScroll != null) {
          final delta = event.scrollDelta.dy > 0 ? -5.0 : 5.0;
          onScroll!(delta);
        }
      },
      child: PlayerGlassPanel(
        width: 44,
        padding: const EdgeInsets.symmetric(vertical: 10, horizontal: 4),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Text(
              '${effective.round()}%',
              maxLines: 1,
              softWrap: false,
              style: RwTypography.monoSm(
                const Color(0xFFE1E2ED),
                fontSize: 10.5,
              ),
            ),
            const SizedBox(height: 8),
            SizedBox(
              height: 112,
              child: RotatedBox(
                quarterTurns: 3,
                child: SliderTheme(
                  data: SliderTheme.of(context).copyWith(
                    activeTrackColor: const Color(0xFF5E8BFF),
                    inactiveTrackColor: const Color(0x40FFFFFF),
                    thumbColor: Colors.white,
                    overlayColor: const Color(0x305E8BFF),
                    trackHeight: 3.5,
                    thumbShape:
                        const RoundSliderThumbShape(enabledThumbRadius: 6),
                    overlayShape:
                        const RoundSliderOverlayShape(overlayRadius: 12),
                  ),
                  child: Slider(
                    value: effective,
                    min: 0,
                    max: 100,
                    onChanged: onChanged,
                  ),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

/// 控制栏按钮的统一极简样式（严禁事件穿透；支持禁用态置灰）。
class PlayerBarButton extends StatefulWidget {
  final Widget child;
  final VoidCallback? onTap;
  final ValueChanged<bool>? onHover;
  final EdgeInsetsGeometry padding;
  final bool active;
  final bool enabled;
  final String? tooltip;

  const PlayerBarButton({
    super.key,
    required this.child,
    this.onTap,
    this.onHover,
    this.padding = const EdgeInsets.symmetric(horizontal: 9, vertical: 6),
    this.active = false,
    this.enabled = true,
    this.tooltip,
  });

  @override
  State<PlayerBarButton> createState() => _PlayerBarButtonState();
}

class _PlayerBarButtonState extends State<PlayerBarButton> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    final isInteractive = widget.enabled && widget.onTap != null;
    final content = MouseRegion(
      cursor: isInteractive ? SystemMouseCursors.click : SystemMouseCursors.basic,
      onEnter: (_) {
        if (!widget.enabled) return;
        setState(() => _hovered = true);
        widget.onHover?.call(true);
      },
      onExit: (_) {
        if (_hovered) setState(() => _hovered = false);
        widget.onHover?.call(false);
      },
      child: GestureDetector(
        behavior: HitTestBehavior.opaque,
        onTap: widget.enabled ? widget.onTap : null,
        child: Opacity(
          opacity: widget.enabled ? 1.0 : 0.36,
          child: AnimatedContainer(
            duration: const Duration(milliseconds: 120),
            padding: widget.padding,
            decoration: BoxDecoration(
              color: widget.active
                  ? const Color(0x3D2563EB)
                  : (_hovered && widget.enabled)
                      ? const Color(0x24FFFFFF)
                      : Colors.transparent,
              borderRadius: BorderRadius.circular(8),
            ),
            child: widget.child,
          ),
        ),
      ),
    );
    if (widget.tooltip != null && widget.tooltip!.isNotEmpty) {
      return Tooltip(message: widget.tooltip!, child: content);
    }
    return content;
  }
}

/// 浮层列表通用选项行。
class PlayerMenuOption extends StatefulWidget {
  final String label;
  final String? subtitle;
  final String? trailingText;
  final IconData? icon;
  final bool selected;
  final bool highlighted;
  final VoidCallback onTap;

  const PlayerMenuOption({
    super.key,
    required this.label,
    this.subtitle,
    this.trailingText,
    this.icon,
    this.selected = false,
    this.highlighted = false,
    required this.onTap,
  });

  @override
  State<PlayerMenuOption> createState() => _PlayerMenuOptionState();
}

class _PlayerMenuOptionState extends State<PlayerMenuOption> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    final fg = widget.selected
        ? const Color(0xFFB4C5FF)
        : const Color(0xFFE1E2ED);
    return MouseRegion(
      cursor: SystemMouseCursors.click,
      onEnter: (_) => setState(() => _hovered = true),
      onExit: (_) => setState(() => _hovered = false),
      child: GestureDetector(
        behavior: HitTestBehavior.opaque,
        onTap: widget.onTap,
        child: AnimatedContainer(
          duration: const Duration(milliseconds: 100),
          margin: const EdgeInsets.symmetric(horizontal: 6, vertical: 1),
          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 7),
          decoration: BoxDecoration(
            color: widget.highlighted || _hovered
                ? const Color(0x24FFFFFF)
                : widget.selected
                    ? const Color(0x242563EB)
                    : Colors.transparent,
            borderRadius: BorderRadius.circular(7),
          ),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              SizedBox(
                width: 18,
                child: widget.icon != null
                    ? Icon(widget.icon, size: 15, color: fg)
                    : widget.selected
                        ? const Icon(
                            Icons.check_rounded,
                            size: 15,
                            color: Color(0xFFB4C5FF),
                          )
                        : null,
              ),
              const SizedBox(width: 6),
              Flexible(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Text(
                      widget.label,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: RwTypography.labelMd(
                        fg,
                        weight:
                            widget.selected ? FontWeight.w600 : FontWeight.w500,
                      ),
                    ),
                    if (widget.subtitle != null && widget.subtitle!.isNotEmpty)
                      Text(
                        widget.subtitle!,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: RwTypography.bodySm(
                          const Color(0x99C3C6D7),
                        ).copyWith(fontSize: 11),
                      ),
                  ],
                ),
              ),
              if (widget.trailingText != null &&
                  widget.trailingText!.isNotEmpty) ...[
                const SizedBox(width: 10),
                Text(
                  widget.trailingText!,
                  style: RwTypography.monoSm(
                    const Color(0x99C3C6D7),
                    fontSize: 11,
                  ),
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}

/// 浮层内分组标题（无硬分割线，使用留白与弱对比小字）。
class PlayerMenuSectionLabel extends StatelessWidget {
  final String text;
  const PlayerMenuSectionLabel(this.text, {super.key});

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 3),
      child: Text(
        text,
        style: RwTypography.labelMd(
          const Color(0x88C3C6D7),
          weight: FontWeight.w500,
        ).copyWith(fontSize: 11),
      ),
    );
  }
}

/// 倍速选择列表（`2.0x–0.5x`）。
const List<double> kPlaybackRates = [2.0, 1.5, 1.25, 1.0, 0.75, 0.5];

/// 画面比例选项。
const List<({String id, String label})> kAspectModes = [
  (id: 'auto', label: '自动'),
  (id: '16:9', label: '16:9'),
  (id: '4:3', label: '4:3'),
  (id: '21:9', label: '21:9'),
  (id: 'stretch', label: '铺满'),
];

/// 格式化轨道标签（附加语言与编码信息）。
String formatTrackSubtitle(MediaTrackInfo t) {
  final parts = <String>[
    if (t.language.isNotEmpty) t.language.toUpperCase(),
    if (t.codec.isNotEmpty) t.codec.toUpperCase(),
  ];
  return parts.join(' · ');
}

/// 格式化代理下载速率徽标。
String formatProxySpeed(DiagnosticsSnapshot snap) {
  final mb = snap.speedMBs;
  if (mb <= 0.01) return '缓冲中...';
  return '${mb.toStringAsFixed(2)} MB/s';
}

/// 剧集选集深色磨砂紧凑数字方格浮层（B 站风格：5 列方格、长剧自动分段、`HitTestBehavior.opaque` 且无双击延迟）。
class EpisodeListPanel extends StatefulWidget {
  final List<PlayerEpisodeItem> episodes;
  final int currentIndex;
  final Map<String, PlaybackProgress> progressMap;
  final ValueChanged<int> onSelect;
  final double width;
  final double maxHeight;

  const EpisodeListPanel({
    super.key,
    required this.episodes,
    required this.currentIndex,
    required this.progressMap,
    required this.onSelect,
    this.width = 320,
    this.maxHeight = 400,
  });

  @override
  State<EpisodeListPanel> createState() => _EpisodeListPanelState();
}

class _EpisodeListPanelState extends State<EpisodeListPanel> {
  static const int _segmentSize = 30;
  static const int _crossAxisCount = 5;
  static const double _tileHeight = 38.0;
  static const double _gridGap = 8.0;

  int _selectedSegmentIdx = 0;

  @override
  void initState() {
    super.initState();
    _syncSegmentToCurrent();
  }

  @override
  void didUpdateWidget(covariant EpisodeListPanel oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.currentIndex != widget.currentIndex ||
        oldWidget.episodes.length != widget.episodes.length) {
      _syncSegmentToCurrent();
    }
  }

  void _syncSegmentToCurrent() {
    final count = widget.episodes.length;
    if (count <= _segmentSize || widget.currentIndex < 0) {
      _selectedSegmentIdx = 0;
      return;
    }
    final maxSeg = (count - 1) ~/ _segmentSize;
    _selectedSegmentIdx = (widget.currentIndex ~/ _segmentSize).clamp(0, maxSeg);
  }

  String _segmentLabel(int segIdx, int count) {
    final start = segIdx * _segmentSize;
    final end = (start + _segmentSize).clamp(0, count);
    if (start >= end) return '';
    final startNum = widget.episodes[start].displayNumber(start);
    final endNum = widget.episodes[end - 1].displayNumber(end - 1);
    return startNum == endNum ? '$startNum' : '$startNum-$endNum';
  }

  @override
  Widget build(BuildContext context) {
    final count = widget.episodes.length;
    final duplicateNumbers =
        PlayerEpisodeItem.findDuplicateEpisodeNumbers(widget.episodes);
    final hasSegments = count > _segmentSize;
    final segCount = hasSegments ? (count + _segmentSize - 1) ~/ _segmentSize : 1;
    final safeSegIdx = _selectedSegmentIdx.clamp(0, segCount - 1);
    final startIdx = hasSegments ? safeSegIdx * _segmentSize : 0;
    final endIdx = hasSegments ? (startIdx + _segmentSize).clamp(0, count) : count;
    final visibleCount = endIdx - startIdx;

    return PlayerGlassPanel(
      width: widget.width,
      constraints: BoxConstraints(maxHeight: widget.maxHeight),
      padding: const EdgeInsets.fromLTRB(12, 10, 12, 12),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(2, 0, 2, 8),
            child: Row(
              children: [
                Text(
                  '选集',
                  style: RwTypography.labelMd(
                    const Color(0xFFE1E2ED),
                    weight: FontWeight.w600,
                  ),
                ),
                const SizedBox(width: 6),
                Text(
                  '·',
                  style: RwTypography.monoSm(
                    const Color(0x70C3C6D7),
                    fontSize: 11,
                  ),
                ),
                const SizedBox(width: 6),
                Text(
                  '共 $count 集',
                  style: RwTypography.monoSm(
                    const Color(0x99C3C6D7),
                    fontSize: 11,
                  ),
                ),
                if (duplicateNumbers.isNotEmpty) ...[
                  const SizedBox(width: 8),
                  Container(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 6,
                      vertical: 1.5,
                    ),
                    decoration: BoxDecoration(
                      color: const Color(0x33F59E0B),
                      borderRadius: BorderRadius.circular(RwRadii.pill),
                      border: Border.all(color: const Color(0x88F59E0B)),
                    ),
                    child: Text(
                      '含重复集号',
                      style: RwTypography.labelMd(
                        const Color(0xFFFCD34D),
                        weight: FontWeight.w500,
                      ).copyWith(fontSize: 10),
                    ),
                  ),
                ],
              ],
            ),
          ),
          if (hasSegments) ...[
            SingleChildScrollView(
              scrollDirection: Axis.horizontal,
              child: Row(
                children: [
                  for (var s = 0; s < segCount; s++) ...[
                    if (s > 0) const SizedBox(width: 6),
                    _PanelSegmentTab(
                      key: ValueKey<String>('panel-episode-segment:$s'),
                      label: _segmentLabel(s, count),
                      selected: s == safeSegIdx,
                      onTap: () => setState(() => _selectedSegmentIdx = s),
                    ),
                  ],
                ],
              ),
            ),
            const SizedBox(height: 10),
          ],
          Flexible(
            child: GridView.builder(
              shrinkWrap: true,
              padding: EdgeInsets.zero,
              gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(
                crossAxisCount: _crossAxisCount,
                crossAxisSpacing: _gridGap,
                mainAxisSpacing: _gridGap,
                mainAxisExtent: _tileHeight,
              ),
              itemCount: visibleCount,
              itemBuilder: (context, offset) {
                final index = startIdx + offset;
                final ep = widget.episodes[index];
                final selected = index == widget.currentIndex;
                final displayNumber = ep.displayNumber(index);
                final isDuplicate = ep.episodeNumber > 0 &&
                    duplicateNumbers.contains(ep.episodeNumber);
                final fullPath = ep.normalizedPath;
                final prog =
                    widget.progressMap[LocalAppState.progressKey(fullPath)];
                final hasProgress =
                    prog != null && prog.durationMs > 0 && prog.positionMs > 0;
                final ratio = hasProgress
                    ? (prog.positionMs / prog.durationMs).clamp(0.0, 1.0)
                    : null;
                final completed = ratio != null && ratio >= 0.92;
                final statusText = selected
                    ? '正在播放'
                    : completed
                        ? '已看完'
                        : (ratio != null && ratio > 0.01)
                            ? MediaUtils.formatRemaining(
                                prog!.positionMs,
                                prog.durationMs,
                              )
                            : '未观看';

                return _EpisodeGridCell(
                  key: ValueKey<String>('panel-episode-cell:$fullPath'),
                  number: displayNumber,
                  name: ep.displayName,
                  statusText: statusText,
                  progressRatio: ratio,
                  completed: completed,
                  selected: selected,
                  isDuplicate: isDuplicate,
                  onTap: () => widget.onSelect(index),
                );
              },
            ),
          ),
        ],
      ),
    );
  }
}

class _PanelSegmentTab extends StatefulWidget {
  final String label;
  final bool selected;
  final VoidCallback onTap;

  const _PanelSegmentTab({
    super.key,
    required this.label,
    required this.selected,
    required this.onTap,
  });

  @override
  State<_PanelSegmentTab> createState() => _PanelSegmentTabState();
}

class _PanelSegmentTabState extends State<_PanelSegmentTab> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    return MouseRegion(
      cursor: SystemMouseCursors.click,
      onEnter: (_) => setState(() => _hovered = true),
      onExit: (_) => setState(() => _hovered = false),
      child: GestureDetector(
        behavior: HitTestBehavior.opaque,
        onTap: widget.onTap,
        child: AnimatedContainer(
          duration: const Duration(milliseconds: 120),
          padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 4),
          decoration: BoxDecoration(
            color: widget.selected
                ? const Color(0x3D2563EB)
                : (_hovered
                    ? const Color(0x26FFFFFF)
                    : const Color(0x12FFFFFF)),
            borderRadius: BorderRadius.circular(RwRadii.pill),
            border: Border.all(
              color: widget.selected
                  ? const Color(0x887BA1FF)
                  : const Color(0x1AFFFFFF),
            ),
          ),
          child: Text(
            widget.label,
            style: RwTypography.monoSm(
              widget.selected
                  ? const Color(0xFFB4C5FF)
                  : (_hovered
                      ? const Color(0xFFE1E2ED)
                      : const Color(0x99C3C6D7)),
              fontSize: 10.5,
              weight: widget.selected ? FontWeight.w600 : FontWeight.w500,
            ),
          ),
        ),
      ),
    );
  }
}

class _EpisodeGridCell extends StatefulWidget {
  final int number;
  final String name;
  final String statusText;
  final double? progressRatio;
  final bool completed;
  final bool selected;
  final bool isDuplicate;
  final VoidCallback onTap;

  const _EpisodeGridCell({
    super.key,
    required this.number,
    required this.name,
    required this.statusText,
    this.progressRatio,
    required this.completed,
    required this.selected,
    this.isDuplicate = false,
    required this.onTap,
  });

  @override
  State<_EpisodeGridCell> createState() => _EpisodeGridCellState();
}

class _EpisodeGridCellState extends State<_EpisodeGridCell> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    final hasPartialBar = widget.selected ||
        (widget.progressRatio != null &&
            widget.progressRatio! > 0.01 &&
            !widget.completed);
    final barValue = widget.selected
        ? ((widget.progressRatio != null && widget.progressRatio! > 0.01)
            ? widget.progressRatio!.clamp(0.06, 1.0)
            : 1.0)
        : (widget.progressRatio ?? 0.0).clamp(0.06, 1.0);

    final Color bg;
    final Color borderColor;
    final Color fg;

    if (widget.selected) {
      bg = _hovered ? const Color(0x522563EB) : const Color(0x3D2563EB);
      borderColor = const Color(0xCC80A4FF);
      fg = const Color(0xFFEAF0FF);
    } else if (widget.completed) {
      bg = _hovered ? const Color(0x28FFFFFF) : const Color(0x14FFFFFF);
      borderColor = _hovered
          ? const Color(0x5534D399)
          : const Color(0x14FFFFFF);
      fg = _hovered ? const Color(0xFFE1E2ED) : const Color(0x70E1E2ED);
    } else {
      bg = _hovered ? const Color(0x2EFFFFFF) : const Color(0x18FFFFFF);
      borderColor = _hovered
          ? const Color(0x6680A4FF)
          : const Color(0x1AFFFFFF);
      fg = _hovered ? const Color(0xFFFFFFFF) : const Color(0xFFE1E2ED);
    }

    final tooltip = [
      '第 ${widget.number} 集',
      if (widget.isDuplicate) '重复集号',
      widget.statusText,
      widget.name,
    ].join(' · ');

    return Tooltip(
      message: tooltip,
      waitDuration: const Duration(milliseconds: 260),
      child: MouseRegion(
        cursor: SystemMouseCursors.click,
        onEnter: (_) => setState(() => _hovered = true),
        onExit: (_) => setState(() => _hovered = false),
        child: GestureDetector(
          behavior: HitTestBehavior.opaque,
          onTap: widget.onTap,
          child: AnimatedContainer(
            duration: const Duration(milliseconds: 110),
            curve: Curves.easeOut,
            decoration: BoxDecoration(
              color: bg,
              borderRadius: BorderRadius.circular(8),
              border: Border.all(color: borderColor),
            ),
            child: ClipRRect(
              borderRadius: BorderRadius.circular(7),
              child: Stack(
                fit: StackFit.expand,
                children: [
                  Center(
                    child: Text(
                      '${widget.number}',
                      style: RwTypography.monoSm(
                        fg,
                        fontSize: 12.5,
                        weight:
                            widget.selected ? FontWeight.w700 : FontWeight.w500,
                      ),
                    ),
                  ),
                  if (widget.isDuplicate)
                    Positioned(
                      top: 3,
                      left: 4,
                      child: Container(
                        padding: const EdgeInsets.symmetric(
                          horizontal: 3,
                          vertical: 0.5,
                        ),
                        decoration: BoxDecoration(
                          color: const Color(0x4DF59E0B),
                          borderRadius: BorderRadius.circular(3),
                        ),
                        child: const Text(
                          '重',
                          style: TextStyle(
                            fontSize: 8.5,
                            height: 1.1,
                            fontWeight: FontWeight.w700,
                            color: Color(0xFFFCD34D),
                          ),
                        ),
                      ),
                    ),
                  if (widget.completed && !widget.selected)
                    Positioned(
                      top: 5,
                      right: 5,
                      child: Container(
                        width: 4.5,
                        height: 4.5,
                        decoration: const BoxDecoration(
                          color: Color(0xFF34D399),
                          shape: BoxShape.circle,
                        ),
                      ),
                    ),
                  if (hasPartialBar)
                    Positioned(
                      left: 0,
                      right: 0,
                      bottom: 0,
                      height: 2.5,
                      child: Stack(
                        fit: StackFit.expand,
                        children: [
                          const ColoredBox(color: Color(0x33FFFFFF)),
                          Align(
                            alignment: Alignment.centerLeft,
                            child: FractionallySizedBox(
                              widthFactor: barValue,
                              child: const ColoredBox(color: Color(0xFF5E8BFF)),
                            ),
                          ),
                        ],
                      ),
                    ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}
