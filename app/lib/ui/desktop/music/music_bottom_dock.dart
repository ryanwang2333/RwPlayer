import 'dart:async';
import 'dart:math' as math;
import 'dart:typed_data';
import 'dart:ui';

import 'package:flutter/material.dart';

import '../../../core/music/music_library_service.dart';
import '../../../core/network/openlist_api.dart';
import '../../../models/music_models.dart';
import '../../../models/source_config.dart';
import '../../../player/audio_player_controller.dart';
import '../../theme/rw_theme_tokens.dart';
import 'music_cover.dart';
import '../player/player_controls.dart';

/// 网易云风格贴底磨砂播控条（严格限定挂载于 `MusicPage` 内部底部，零跨页侵入）。
///
/// - `height: 72px`，适配 Cinema Dark / Frosted Daylight 双主题，零 1px 硬实线；
/// - 左侧点击封面或曲名区向上展开全幅沉浸式详情页（悬停封面浮现 `⌃` 图标），独立红心按钮不误触展开；
/// - 中间为上一首 / 播放暂停 / 下一首与可拖拽双主题精简进度条 + `MM:SS / MM:SS` 等宽时间码；
/// - 右侧为播放模式 / 音量控制 / 播放队列浮层 / 关闭停播按钮。
class MusicBottomDock extends StatelessWidget {
  static const double dockHeight = 72;
  static const Color _likedRed = Color(0xFFFF5C7C);

  final AudioPlayerController controller;
  final MusicLibraryService musicService;
  final OpenListSource? connection;
  final Set<String> likedPathSet;
  final VoidCallback? onExpand;
  final VoidCallback? onClose;
  final ValueChanged<String>? onToggleLike;
  final Future<void> Function(String token)? onTokenRefreshed;

  const MusicBottomDock({
    super.key,
    required this.controller,
    required this.musicService,
    required this.connection,
    required this.likedPathSet,
    this.onExpand,
    this.onClose,
    this.onToggleLike,
    this.onTokenRefreshed,
  });

  IconData _modeIcon(MusicPlayMode mode) => switch (mode) {
        MusicPlayMode.sequence => Icons.repeat_rounded,
        MusicPlayMode.repeatOne => Icons.repeat_one_rounded,
        MusicPlayMode.shuffle => Icons.shuffle_rounded,
      };

  void _openQueuePopover(BuildContext context) {
    final t = context.rwTokens;
    unawaited(
      showGeneralDialog<void>(
        context: context,
        barrierDismissible: true,
        barrierLabel: '关闭播放队列',
        barrierColor: Colors.black.withValues(alpha: t.isDark ? 0.28 : 0.14),
        transitionDuration: const Duration(milliseconds: 180),
        pageBuilder: (dialogCtx, _, __) {
          return SafeArea(
            child: Align(
              alignment: Alignment.bottomRight,
              child: Padding(
                padding: const EdgeInsets.only(right: 16, bottom: dockHeight + 12),
                child: Material(
                  color: Colors.transparent,
                  child: _MusicQueuePopover(
                    controller: controller,
                    onClose: () => Navigator.of(dialogCtx).pop(),
                  ),
                ),
              ),
            ),
          );
        },
        transitionBuilder: (_, anim, __, child) {
          final curved = CurvedAnimation(parent: anim, curve: Curves.easeOutCubic);
          return FadeTransition(
            opacity: curved,
            child: SlideTransition(
              position: Tween<Offset>(
                begin: const Offset(0, 0.06),
                end: Offset.zero,
              ).animate(curved),
              child: child,
            ),
          );
        },
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: controller,
      builder: (context, _) {
        final track = controller.currentTrack;
        if (track == null) return const SizedBox.shrink();

        final t = context.rwTokens;
        final normPath = LocalAppState.normalizePath(track.filePath);
        final isLiked = likedPathSet.contains(normPath);
        final title = controller.displayTitle;
        final artist = controller.displayArtist;
        final subtitle = artist.isNotEmpty ? artist : track.formatLabel;
        final isMutedOrZero = controller.isMuted || controller.volume <= 0;

        return ClipRect(
          child: BackdropFilter(
            filter: ImageFilter.blur(sigmaX: 26, sigmaY: 26),
            child: Container(
              height: dockHeight,
              padding: const EdgeInsets.symmetric(horizontal: 20),
              decoration: BoxDecoration(
                color: t.sidebarBg,
                border: Border(top: BorderSide(color: t.rimBorder)),
                boxShadow: [
                  BoxShadow(
                    color: Colors.black.withValues(alpha: t.isDark ? 0.34 : 0.08),
                    blurRadius: 24,
                    offset: const Offset(0, -6),
                  ),
                ],
              ),
              child: LayoutBuilder(
                builder: (context, constraints) {
                  final showVolumeSlider = constraints.maxWidth >= 820;
                  final showQueueCount = constraints.maxWidth >= 700;

                  return Row(
                    children: [
                      // 左区：封面（悬停浮现向上展开箭头）+ 曲名/艺术家 + 独立红心按钮
                      Expanded(
                        flex: 3,
                        child: Row(
                          children: [
                            Expanded(
                              child: _DockTrackInfoTrigger(
                                embeddedBytes: controller.embeddedCoverBytes,
                                coverPath: track.coverPath,
                                seedText: track.albumDir.isNotEmpty
                                    ? track.albumDir
                                    : track.filePath,
                                musicService: musicService,
                                connection: connection,
                                onTokenRefreshed: onTokenRefreshed,
                                title: title,
                                subtitle: subtitle,
                                onTap: onExpand,
                              ),
                            ),
                            const SizedBox(width: 4),
                            IconButton(
                              tooltip: isLiked ? '取消喜欢' : '我喜欢',
                              onPressed: onToggleLike != null
                                  ? () => onToggleLike!(normPath)
                                  : null,
                              iconSize: 18,
                              style: IconButton.styleFrom(
                                fixedSize: const Size(32, 32),
                                minimumSize: const Size(32, 32),
                                maximumSize: const Size(32, 32),
                                tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                                padding: EdgeInsets.zero,
                                hoverColor: t.hoverFill,
                              ),
                              icon: Icon(
                                isLiked
                                    ? Icons.favorite_rounded
                                    : Icons.favorite_border_rounded,
                                color: isLiked ? _likedRed : t.onSurfaceVariant,
                              ),
                            ),
                          ],
                        ),
                      ),
                      const SizedBox(width: 12),

                      // 中区：上一首 / 播放暂停 / 下一首 + 可拖拽精简进度条与等宽时间码
                      Expanded(
                        flex: 4,
                        child: ConstrainedBox(
                          constraints: const BoxConstraints(maxWidth: 460),
                          child: Column(
                            mainAxisAlignment: MainAxisAlignment.center,
                            children: [
                              Row(
                                mainAxisAlignment: MainAxisAlignment.center,
                                children: [
                                  _DockIconButton(
                                    tooltip: '上一首',
                                    icon: Icons.skip_previous_rounded,
                                    size: 21,
                                    onTap: () => unawaited(controller.previous()),
                                  ),
                                  const SizedBox(width: 8),
                                  _DockPlayPauseButton(
                                    isPlaying: controller.isPlaying,
                                    isLoading: controller.isLoading &&
                                        !controller.isPlaying,
                                    onTap: controller.togglePlayPause,
                                  ),
                                  const SizedBox(width: 8),
                                  _DockIconButton(
                                    tooltip: '下一首',
                                    icon: Icons.skip_next_rounded,
                                    size: 21,
                                    onTap: () => unawaited(controller.next()),
                                  ),
                                ],
                              ),
                              const SizedBox(height: 4),
                              Row(
                                children: [
                                  SizedBox(
                                    width: controller.duration.inHours > 0 ? 58 : 42,
                                    child: Text(
                                      formatPlayerTime(controller.position),
                                      textAlign: TextAlign.right,
                                      maxLines: 1,
                                      softWrap: false,
                                      style: RwTypography.monoSm(
                                        t.onSurfaceVariant.withValues(alpha: 0.78),
                                        fontSize: 10.5,
                                      ),
                                    ),
                                  ),
                                  const SizedBox(width: 8),
                                  Expanded(
                                    child: _DockProgressBar(
                                      position: controller.position,
                                      duration: controller.duration,
                                      buffered: controller.bufferedPosition,
                                      onSeek: (target) =>
                                          unawaited(controller.seek(target)),
                                    ),
                                  ),
                                  const SizedBox(width: 8),
                                  SizedBox(
                                    width: controller.duration.inHours > 0 ? 58 : 42,
                                    child: Text(
                                      formatPlayerTime(controller.duration),
                                      maxLines: 1,
                                      softWrap: false,
                                      style: RwTypography.monoSm(
                                        t.onSurfaceVariant.withValues(alpha: 0.78),
                                        fontSize: 10.5,
                                      ),
                                    ),
                                  ),
                                ],
                              ),
                            ],
                          ),
                        ),
                      ),
                      const SizedBox(width: 12),

                      // 右区：播放模式 + 音量 + 播放队列 + 关闭停播
                      Expanded(
                        flex: 3,
                        child: Row(
                          mainAxisAlignment: MainAxisAlignment.end,
                          children: [
                            _DockIconButton(
                              tooltip: '播放模式：${controller.playMode.label}',
                              icon: _modeIcon(controller.playMode),
                              size: 18,
                              color: controller.playMode == MusicPlayMode.sequence
                                  ? t.onSurfaceVariant
                                  : t.primary,
                              onTap: controller.cyclePlayMode,
                            ),
                            const SizedBox(width: 2),
                            _DockIconButton(
                              tooltip: controller.isMuted ? '取消静音' : '静音',
                              icon: isMutedOrZero
                                  ? Icons.volume_off_rounded
                                  : controller.volume < 50
                                      ? Icons.volume_down_rounded
                                      : Icons.volume_up_rounded,
                              size: 19,
                              onTap: controller.toggleMute,
                            ),
                            if (showVolumeSlider)
                              SizedBox(
                                width: 78,
                                child: SliderTheme(
                                  data: SliderTheme.of(context).copyWith(
                                    trackHeight: 3,
                                    activeTrackColor: t.primary,
                                    inactiveTrackColor:
                                        t.outlineVariant.withValues(alpha: 0.35),
                                    thumbColor:
                                        t.isDark ? Colors.white : t.primary,
                                    overlayColor:
                                        t.primary.withValues(alpha: 0.16),
                                    thumbShape: const RoundSliderThumbShape(
                                      enabledThumbRadius: 5,
                                    ),
                                    overlayShape: const RoundSliderOverlayShape(
                                      overlayRadius: 10,
                                    ),
                                  ),
                                  child: Slider(
                                    value: controller.isMuted
                                        ? 0.0
                                        : controller.volume.clamp(0.0, 100.0),
                                    min: 0,
                                    max: 100,
                                    onChanged: controller.setVolume,
                                  ),
                                ),
                              ),
                            const SizedBox(width: 2),
                            Tooltip(
                              message: '播放队列 (${controller.queue.length})',
                              child: InkWell(
                                borderRadius: BorderRadius.circular(RwRadii.sm),
                                hoverColor: t.hoverFill,
                                onTap: () => _openQueuePopover(context),
                                child: Padding(
                                  padding: const EdgeInsets.symmetric(
                                    horizontal: 6,
                                    vertical: 5,
                                  ),
                                  child: Row(
                                    mainAxisSize: MainAxisSize.min,
                                    children: [
                                      Icon(
                                        Icons.queue_music_rounded,
                                        size: 19,
                                        color: t.onSurfaceVariant,
                                      ),
                                      if (showQueueCount) ...[
                                        const SizedBox(width: 3),
                                        Text(
                                          '${controller.queue.length}',
                                          style: RwTypography.monoSm(
                                            t.onSurfaceVariant.withValues(
                                              alpha: 0.82,
                                            ),
                                            fontSize: 11,
                                          ),
                                        ),
                                      ],
                                    ],
                                  ),
                                ),
                              ),
                            ),
                            const SizedBox(width: 2),
                            _DockIconButton(
                              tooltip: '停止并关闭',
                              icon: Icons.close_rounded,
                              size: 18,
                              color: t.onSurfaceVariant.withValues(alpha: 0.85),
                              onTap: onClose,
                            ),
                          ],
                        ),
                      ),
                    ],
                  );
                },
              ),
            ),
          ),
        );
      },
    );
  }
}

class _DockTrackInfoTrigger extends StatefulWidget {
  final Uint8List? embeddedBytes;
  final String? coverPath;
  final String seedText;
  final MusicLibraryService musicService;
  final OpenListSource? connection;
  final Future<void> Function(String token)? onTokenRefreshed;
  final String title;
  final String subtitle;
  final VoidCallback? onTap;

  const _DockTrackInfoTrigger({
    required this.embeddedBytes,
    required this.coverPath,
    required this.seedText,
    required this.musicService,
    required this.connection,
    this.onTokenRefreshed,
    required this.title,
    required this.subtitle,
    this.onTap,
  });

  @override
  State<_DockTrackInfoTrigger> createState() => _DockTrackInfoTriggerState();
}

class _DockTrackInfoTriggerState extends State<_DockTrackInfoTrigger> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    return Tooltip(
      message: '展开全幅播放详情',
      waitDuration: const Duration(milliseconds: 500),
      child: MouseRegion(
        cursor: widget.onTap != null
            ? SystemMouseCursors.click
            : SystemMouseCursors.basic,
        onEnter: (_) => setState(() => _hovered = true),
        onExit: (_) => setState(() => _hovered = false),
        child: GestureDetector(
          behavior: HitTestBehavior.opaque,
          onTap: widget.onTap,
          child: Row(
            children: [
              SizedBox(
                width: 48,
                height: 48,
                child: Stack(
                  fit: StackFit.expand,
                  children: [
                    DecoratedBox(
                      decoration: BoxDecoration(
                        borderRadius: BorderRadius.circular(RwRadii.base),
                        boxShadow: [
                          BoxShadow(
                            color: Colors.black.withValues(
                              alpha: t.isDark ? 0.42 : 0.14,
                            ),
                            blurRadius: 10,
                            offset: const Offset(0, 3),
                          ),
                        ],
                      ),
                      child: MusicCoverArt(
                        embeddedBytes: widget.embeddedBytes,
                        coverPath: widget.coverPath,
                        seedText: widget.seedText,
                        musicService: widget.musicService,
                        connection: widget.connection,
                        onTokenRefreshed: widget.onTokenRefreshed,
                        borderRadius: RwRadii.base,
                        iconSize: 22,
                      ),
                    ),
                    AnimatedOpacity(
                      opacity: _hovered ? 1.0 : 0.0,
                      duration: const Duration(milliseconds: 140),
                      child: Container(
                        decoration: BoxDecoration(
                          color: Colors.black.withValues(alpha: 0.48),
                          borderRadius: BorderRadius.circular(RwRadii.base),
                        ),
                        child: const Center(
                          child: Icon(
                            Icons.keyboard_arrow_up_rounded,
                            color: Colors.white,
                            size: 26,
                          ),
                        ),
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  mainAxisAlignment: MainAxisAlignment.center,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      widget.title,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: RwTypography.bodyMd(
                        _hovered ? t.primary : t.onSurface,
                        weight: FontWeight.w600,
                      ),
                    ),
                    if (widget.subtitle.isNotEmpty) ...[
                      const SizedBox(height: 1),
                      Text(
                        widget.subtitle,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: RwTypography.bodySm(t.onSurfaceVariant)
                            .copyWith(fontSize: 12),
                      ),
                    ],
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _DockPlayPauseButton extends StatelessWidget {
  final bool isPlaying;
  final bool isLoading;
  final VoidCallback onTap;

  const _DockPlayPauseButton({
    required this.isPlaying,
    required this.isLoading,
    required this.onTap,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    return Tooltip(
      message: isPlaying ? '暂停' : '播放',
      child: Material(
        color: t.primaryContainer,
        shape: const CircleBorder(),
        elevation: 0,
        child: InkWell(
          onTap: onTap,
          customBorder: const CircleBorder(),
          child: SizedBox(
            width: 34,
            height: 34,
            child: Center(
              child: isLoading
                  ? SizedBox(
                      width: 16,
                      height: 16,
                      child: CircularProgressIndicator(
                        strokeWidth: 2,
                        valueColor: AlwaysStoppedAnimation<Color>(
                          t.onPrimaryContainer,
                        ),
                      ),
                    )
                  : Icon(
                      isPlaying
                          ? Icons.pause_rounded
                          : Icons.play_arrow_rounded,
                      size: 21,
                      color: t.onPrimaryContainer,
                    ),
            ),
          ),
        ),
      ),
    );
  }
}

class _DockIconButton extends StatelessWidget {
  final String tooltip;
  final IconData icon;
  final double size;
  final Color? color;
  final VoidCallback? onTap;

  const _DockIconButton({
    required this.tooltip,
    required this.icon,
    required this.size,
    this.color,
    this.onTap,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    return IconButton(
      tooltip: tooltip,
      onPressed: onTap,
      iconSize: size,
      style: IconButton.styleFrom(
        fixedSize: const Size(32, 32),
        minimumSize: const Size(32, 32),
        maximumSize: const Size(32, 32),
        tapTargetSize: MaterialTapTargetSize.shrinkWrap,
        padding: EdgeInsets.zero,
        hoverColor: t.hoverFill,
      ),
      icon: Icon(icon, color: color ?? t.onSurface),
    );
  }
}

class _DockProgressBar extends StatefulWidget {
  final Duration position;
  final Duration duration;
  final Duration buffered;
  final ValueChanged<Duration> onSeek;

  const _DockProgressBar({
    required this.position,
    required this.duration,
    required this.buffered,
    required this.onSeek,
  });

  @override
  State<_DockProgressBar> createState() => _DockProgressBarState();
}

class _DockProgressBarState extends State<_DockProgressBar> {
  bool _hovering = false;
  bool _dragging = false;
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
    final t = context.rwTokens;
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
    final trackHeight = expanded ? 5.0 : 3.0;
    final thumbSize = expanded ? 10.0 : 0.0;

    return LayoutBuilder(
      builder: (context, constraints) {
        final width = constraints.maxWidth;
        return MouseRegion(
          cursor: SystemMouseCursors.click,
          onEnter: (_) => setState(() => _hovering = true),
          onExit: (_) => setState(() => _hovering = false),
          child: GestureDetector(
            behavior: HitTestBehavior.opaque,
            onTapUp: (d) {
              if (totalMs <= 0) return;
              widget.onSeek(_durationFromRatio(_ratioFromDx(d.localPosition.dx, width)));
            },
            onHorizontalDragStart: (d) {
              if (totalMs <= 0) return;
              setState(() {
                _dragging = true;
                _dragRatio = _ratioFromDx(d.localPosition.dx, width);
              });
            },
            onHorizontalDragUpdate: (d) {
              if (totalMs <= 0) return;
              setState(() {
                _dragRatio = _ratioFromDx(d.localPosition.dx, width);
              });
            },
            onHorizontalDragEnd: (_) {
              final ratio = _dragRatio;
              setState(() {
                _dragging = false;
                _dragRatio = null;
              });
              if (ratio != null && totalMs > 0) {
                widget.onSeek(_durationFromRatio(ratio));
              }
            },
            onHorizontalDragCancel: () {
              setState(() {
                _dragging = false;
                _dragRatio = null;
              });
            },
            child: SizedBox(
              height: 16,
              child: Stack(
                alignment: Alignment.centerLeft,
                children: [
                  AnimatedContainer(
                    duration: const Duration(milliseconds: 120),
                    height: trackHeight,
                    width: width,
                    decoration: BoxDecoration(
                      color: t.outlineVariant.withValues(
                        alpha: t.isDark ? 0.36 : 0.45,
                      ),
                      borderRadius: BorderRadius.circular(trackHeight / 2),
                    ),
                  ),
                  AnimatedContainer(
                    duration: const Duration(milliseconds: 120),
                    height: trackHeight,
                    width: width * bufferedRatio,
                    decoration: BoxDecoration(
                      color: t.onSurfaceVariant.withValues(
                        alpha: t.isDark ? 0.28 : 0.22,
                      ),
                      borderRadius: BorderRadius.circular(trackHeight / 2),
                    ),
                  ),
                  AnimatedContainer(
                    duration: _dragging
                        ? Duration.zero
                        : const Duration(milliseconds: 120),
                    height: trackHeight,
                    width: width * playedRatio,
                    decoration: BoxDecoration(
                      color: t.primary,
                      borderRadius: BorderRadius.circular(trackHeight / 2),
                    ),
                  ),
                  if (expanded)
                    Positioned(
                      left: (width * playedRatio - thumbSize / 2)
                          .clamp(0.0, math.max(0.0, width - thumbSize)),
                      child: Container(
                        width: thumbSize,
                        height: thumbSize,
                        decoration: BoxDecoration(
                          color: t.isDark ? Colors.white : t.primaryContainer,
                          shape: BoxShape.circle,
                          boxShadow: [
                            BoxShadow(
                              color: t.primary.withValues(alpha: 0.45),
                              blurRadius: 6,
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

class _MusicQueuePopover extends StatelessWidget {
  final AudioPlayerController controller;
  final VoidCallback onClose;

  const _MusicQueuePopover({
    required this.controller,
    required this.onClose,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final maxH = math.min(420.0, MediaQuery.of(context).size.height - 150);

    return ClipRRect(
      borderRadius: BorderRadius.circular(RwRadii.lg),
      child: BackdropFilter(
        filter: ImageFilter.blur(sigmaX: 26, sigmaY: 26),
        child: Container(
          width: 340,
          constraints: BoxConstraints(maxHeight: math.max(200, maxH)),
          padding: const EdgeInsets.fromLTRB(14, 12, 10, 10),
          decoration: BoxDecoration(
            color: t.isDark
                ? const Color(0xE61B1D26)
                : const Color(0xEBFFFFFF),
            borderRadius: BorderRadius.circular(RwRadii.lg),
            border: Border.all(color: t.rimBorderStrong),
            boxShadow: t.ambientShadow,
          ),
          child: ListenableBuilder(
            listenable: controller,
            builder: (context, _) {
              final queue = controller.queue;
              final activeIdx = controller.currentIndex;

              return Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Row(
                    children: [
                      Text('当前播放队列', style: RwTypography.titleMd(t.onSurface)),
                      const SizedBox(width: 8),
                      Text(
                        '${queue.length} 首',
                        style: RwTypography.monoSm(
                          t.onSurfaceVariant,
                          fontSize: 11.5,
                        ),
                      ),
                      const Spacer(),
                      IconButton(
                        tooltip: '关闭',
                        onPressed: onClose,
                        iconSize: 18,
                        constraints: const BoxConstraints.tightFor(
                          width: 28,
                          height: 28,
                        ),
                        padding: EdgeInsets.zero,
                        hoverColor: t.hoverFill,
                        icon: Icon(
                          Icons.close_rounded,
                          color: t.onSurfaceVariant,
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 6),
                  Flexible(
                    child: ListView.builder(
                      shrinkWrap: true,
                      itemCount: queue.length,
                      itemBuilder: (context, idx) {
                        final item = queue[idx];
                        final isCurrent = idx == activeIdx;
                        return InkWell(
                          borderRadius: BorderRadius.circular(RwRadii.base),
                          hoverColor: t.hoverFill,
                          onTap: () => unawaited(controller.playAt(idx)),
                          child: Container(
                            margin: const EdgeInsets.only(bottom: 2),
                            padding: const EdgeInsets.symmetric(
                              horizontal: 10,
                              vertical: 8,
                            ),
                            decoration: BoxDecoration(
                              color: isCurrent
                                  ? t.primary.withValues(
                                      alpha: t.isDark ? 0.16 : 0.11,
                                    )
                                  : Colors.transparent,
                              borderRadius: BorderRadius.circular(RwRadii.base),
                            ),
                            child: Row(
                              children: [
                                SizedBox(
                                  width: 24,
                                  child: isCurrent
                                      ? Icon(
                                          controller.isPlaying
                                              ? Icons.graphic_eq_rounded
                                              : Icons.music_note_rounded,
                                          size: 16,
                                          color: t.primary,
                                        )
                                      : Text(
                                          (idx + 1).toString().padLeft(2, '0'),
                                          style: RwTypography.monoSm(
                                            t.onSurfaceVariant.withValues(
                                              alpha: 0.65,
                                            ),
                                            fontSize: 11,
                                          ),
                                        ),
                                ),
                                const SizedBox(width: 8),
                                Expanded(
                                  child: Column(
                                    crossAxisAlignment: CrossAxisAlignment.start,
                                    children: [
                                      Text(
                                        item.title,
                                        maxLines: 1,
                                        overflow: TextOverflow.ellipsis,
                                        style: RwTypography.bodySm(
                                          isCurrent ? t.primary : t.onSurface,
                                          weight: isCurrent
                                              ? FontWeight.w600
                                              : FontWeight.w500,
                                        ),
                                      ),
                                      Text(
                                        [
                                          if (item.artist.isNotEmpty) item.artist,
                                          item.formatLabel,
                                        ].join(' · '),
                                        maxLines: 1,
                                        overflow: TextOverflow.ellipsis,
                                        style: RwTypography.labelMd(
                                          t.onSurfaceVariant.withValues(
                                            alpha: 0.78,
                                          ),
                                        ).copyWith(fontSize: 11),
                                      ),
                                    ],
                                  ),
                                ),
                              ],
                            ),
                          ),
                        );
                      },
                    ),
                  ),
                ],
              );
            },
          ),
        ),
      ),
    );
  }
}
