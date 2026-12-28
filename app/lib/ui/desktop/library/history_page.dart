import 'dart:io';

import 'package:flutter/material.dart';

import '../../../models/source_config.dart';
import '../../theme/rw_glass.dart';
import '../../theme/rw_theme_tokens.dart';
import '../../../core/utils/media_utils.dart';
import '../cache/thumb_cache.dart';

/// 桌面端历史页面（对齐 Stitch `rw_player_2` / `rw_player_7`）。
/// 独立承接 LocalVaultStore 本地加密观看记录，支持筛选、断点续播、本地 16:9 预览图与清空。
class HistoryPage extends StatefulWidget {
  final Map<String, PlaybackProgress> progressMap;
  final String globalSearchQuery;
  final int thumbVersion;
  final Future<void> Function(PlaybackProgress prog) onResume;
  final Future<void> Function(String progressKey, String filePath) onRemove;
  final Future<void> Function() onClearAll;
  final VoidCallback onGoFiles;

  const HistoryPage({
    super.key,
    required this.progressMap,
    this.globalSearchQuery = '',
    this.thumbVersion = 0,
    required this.onResume,
    required this.onRemove,
    required this.onClearAll,
    required this.onGoFiles,
  });

  @override
  State<HistoryPage> createState() => _HistoryPageState();
}

enum _HistoryFilter { all, inProgress, completed }

class _HistoryPageState extends State<HistoryPage> {
  _HistoryFilter _filter = _HistoryFilter.all;

  bool _isCompleted(PlaybackProgress p) {
    if (p.durationMs <= 0) return false;
    return p.positionMs / p.durationMs >= 0.92;
  }

  Future<void> _confirmClearAll() async {
    final t = context.rwTokens;
    final ok = await showDialog<bool>(
      context: context,
      builder: (_) => AlertDialog(
        title: const Text('清空观看历史'),
        content: Text(
          '确定清空本机全部观看历史与断点续播记录吗？该操作不可撤销，不会影响服务连接与收藏。',
          style: RwTypography.bodySm(t.onSurfaceVariant),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(context).pop(false),
            child: const Text('取消'),
          ),
          FilledButton(
            style: FilledButton.styleFrom(
              backgroundColor: t.error,
              foregroundColor: t.isDark ? const Color(0xFF690005) : Colors.white,
            ),
            onPressed: () => Navigator.of(context).pop(true),
            child: const Text('确认清空'),
          ),
        ],
      ),
    );
    if (ok == true) {
      await widget.onClearAll();
    }
  }

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final query = widget.globalSearchQuery.trim().toLowerCase();

    final entries = widget.progressMap.entries.where((e) {
      final p = e.value;
      final name = MediaUtils.fileNameFromPath(p.filePath).toLowerCase();
      if (query.isNotEmpty &&
          !name.contains(query) &&
          !p.filePath.toLowerCase().contains(query)) {
        return false;
      }
      return switch (_filter) {
        _HistoryFilter.all => true,
        _HistoryFilter.inProgress => !_isCompleted(p),
        _HistoryFilter.completed => _isCompleted(p),
      };
    }).toList()
      ..sort(
        (a, b) => b.value.updatedAtEpochMs.compareTo(a.value.updatedAtEpochMs),
      );

    final inProgress = entries.where((e) => !_isCompleted(e.value)).toList();
    final completed = entries.where((e) => _isCompleted(e.value)).toList();

    return CustomScrollView(
      slivers: [
        SliverPadding(
          padding: const EdgeInsets.fromLTRB(
            RwSpacing.xl,
            RwSpacing.xl,
            RwSpacing.xl,
            RwSpacing.xl,
          ),
          sliver: SliverList(
            delegate: SliverChildListDelegate([
              // 顶部标题与筛选胶囊
              Wrap(
                spacing: RwSpacing.md,
                runSpacing: RwSpacing.sm,
                alignment: WrapAlignment.spaceBetween,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  Row(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.baseline,
                    textBaseline: TextBaseline.alphabetic,
                    children: [
                      Text('观看历史', style: RwTypography.displayLg(t.onSurface)),
                      const SizedBox(width: RwSpacing.md),
                      Text(
                        '${entries.length} 条记录',
                        style: RwTypography.monoSm(t.onSurfaceVariant),
                      ),
                    ],
                  ),
                  Wrap(
                    spacing: RwSpacing.sm,
                    runSpacing: RwSpacing.sm,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      RwFilterPill(
                        label: '全部',
                        selected: _filter == _HistoryFilter.all,
                        onTap: () =>
                            setState(() => _filter = _HistoryFilter.all),
                      ),
                      RwFilterPill(
                        label: '未看完',
                        selected: _filter == _HistoryFilter.inProgress,
                        onTap: () =>
                            setState(() => _filter = _HistoryFilter.inProgress),
                      ),
                      RwFilterPill(
                        label: '已看完',
                        selected: _filter == _HistoryFilter.completed,
                        onTap: () =>
                            setState(() => _filter = _HistoryFilter.completed),
                      ),
                      if (widget.progressMap.isNotEmpty)
                        OutlinedButton.icon(
                          onPressed: _confirmClearAll,
                          icon: const Icon(Icons.delete_sweep_outlined, size: 16),
                          label: const Text('清空历史'),
                          style: OutlinedButton.styleFrom(
                            padding: const EdgeInsets.symmetric(
                              horizontal: 12,
                              vertical: 8,
                            ),
                            visualDensity: VisualDensity.compact,
                          ),
                        ),
                    ],
                  ),
                ],
              ),
              const SizedBox(height: RwSpacing.xl),
              if (entries.isEmpty)
                Padding(
                  padding: const EdgeInsets.only(top: 48),
                  child: RwEmptyState(
                    icon: Icons.history_rounded,
                    title: widget.progressMap.isEmpty
                        ? '暂无观看历史'
                        : '没有符合筛选条件的记录',
                    subtitle: widget.progressMap.isEmpty
                        ? '播放视频后将自动在本地加密保存断点进度与当前帧预览图，各设备彼此独立。'
                        : '尝试切换筛选标签或清空搜索关键词。',
                    primaryAction: widget.progressMap.isEmpty
                        ? FilledButton.icon(
                            onPressed: widget.onGoFiles,
                            icon: const Icon(Icons.folder_open_rounded, size: 18),
                            label: const Text('前往文件浏览'),
                          )
                        : null,
                  ),
                )
              else ...[
                if (inProgress.isNotEmpty) ...[
                  Text('继续观看', style: RwTypography.headlineLg(t.onSurface)),
                  const SizedBox(height: RwSpacing.md),
                  LayoutBuilder(
                    builder: (context, constraints) {
                      final cols = constraints.maxWidth >= 900
                          ? 3
                          : constraints.maxWidth >= 560
                              ? 2
                              : 1;
                      const gap = RwSpacing.lg;
                      final itemW =
                          (constraints.maxWidth - gap * (cols - 1)) / cols;
                      return Wrap(
                        spacing: gap,
                        runSpacing: gap,
                        children: inProgress
                            .map(
                              (e) => SizedBox(
                                width: itemW,
                                child: _HistoryResumeCard(
                                  progress: e.value,
                                  thumbPath: HistoryThumbCache.resolvePathSync(
                                    e.value.filePath,
                                  ),
                                  thumbVersion: widget.thumbVersion,
                                  completed: false,
                                  onResume: () => widget.onResume(e.value),
                                  onRemove: () =>
                                      widget.onRemove(e.key, e.value.filePath),
                                ),
                              ),
                            )
                            .toList(),
                      );
                    },
                  ),
                  if (completed.isNotEmpty)
                    const SizedBox(height: RwSpacing.section),
                ],
                if (completed.isNotEmpty) ...[
                  Text('更早观看', style: RwTypography.headlineLg(t.onSurface)),
                  const SizedBox(height: RwSpacing.md),
                  LayoutBuilder(
                    builder: (context, constraints) {
                      final cols = constraints.maxWidth >= 1000
                          ? 4
                          : constraints.maxWidth >= 720
                              ? 3
                              : constraints.maxWidth >= 480
                                  ? 2
                                  : 1;
                      const gap = RwSpacing.lg;
                      final itemW =
                          (constraints.maxWidth - gap * (cols - 1)) / cols;
                      return Wrap(
                        spacing: gap,
                        runSpacing: gap,
                        children: completed
                            .map(
                              (e) => SizedBox(
                                width: itemW,
                                child: _HistoryResumeCard(
                                  progress: e.value,
                                  thumbPath: HistoryThumbCache.resolvePathSync(
                                    e.value.filePath,
                                  ),
                                  thumbVersion: widget.thumbVersion,
                                  completed: true,
                                  onResume: () => widget.onResume(e.value),
                                  onRemove: () =>
                                      widget.onRemove(e.key, e.value.filePath),
                                ),
                              ),
                            )
                            .toList(),
                      );
                    },
                  ),
                ],
              ],
            ]),
          ),
        ),
      ],
    );
  }
}

class _HistoryResumeCard extends StatefulWidget {
  final PlaybackProgress progress;
  final String? thumbPath;
  final int thumbVersion;
  final bool completed;
  final VoidCallback onResume;
  final VoidCallback onRemove;

  const _HistoryResumeCard({
    required this.progress,
    this.thumbPath,
    required this.thumbVersion,
    required this.completed,
    required this.onResume,
    required this.onRemove,
  });

  @override
  State<_HistoryResumeCard> createState() => _HistoryResumeCardState();
}

class _HistoryResumeCardState extends State<_HistoryResumeCard> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final p = widget.progress;
    final fileName = MediaUtils.fileNameFromPath(p.filePath);
    final split = MediaUtils.splitName(fileName);
    final quality = MediaUtils.detectQualityBadge(fileName);
    final ratio = p.durationMs > 0
        ? (p.positionMs / p.durationMs).clamp(0.0, 1.0)
        : 0.0;
    final meta = widget.completed
        ? '已看完 · ${MediaUtils.formatRelativeTime(p.updatedAtEpochMs)}'
        : '${MediaUtils.formatRemaining(p.positionMs, p.durationMs)} · ${MediaUtils.formatRelativeTime(p.updatedAtEpochMs)}';

    final thumbPath = widget.thumbPath;
    final thumbFile = thumbPath != null ? File(thumbPath) : null;
    final hasThumb = thumbFile != null && thumbFile.existsSync();

    final gradSeed = fileName.hashCode.abs();
    final hueA = (210 + (gradSeed % 55)).toDouble();
    final hueB = (hueA + 28) % 360;
    final cA = HSLColor.fromAHSL(
      1,
      hueA,
      t.isDark ? 0.34 : 0.42,
      t.isDark ? 0.16 : 0.88,
    ).toColor();
    final cB = HSLColor.fromAHSL(
      1,
      hueB,
      t.isDark ? 0.42 : 0.36,
      t.isDark ? 0.11 : 0.80,
    ).toColor();

    return MouseRegion(
      cursor: SystemMouseCursors.click,
      onEnter: (_) => setState(() => _hovered = true),
      onExit: (_) => setState(() => _hovered = false),
      child: GestureDetector(
        onTap: widget.onResume,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            AnimatedScale(
              scale: _hovered ? 1.02 : 1.0,
              duration: const Duration(milliseconds: 220),
              curve: const Cubic(0.2, 0, 0, 1),
              child: AspectRatio(
                aspectRatio: 16 / 9,
                child: Container(
                  decoration: BoxDecoration(
                    borderRadius: BorderRadius.circular(RwRadii.lg),
                    gradient: LinearGradient(
                      begin: Alignment.topLeft,
                      end: Alignment.bottomRight,
                      colors: [cA, cB],
                    ),
                    border: Border.all(
                      color: _hovered
                          ? t.primary.withValues(alpha: 0.45)
                          : t.rimBorder,
                    ),
                    boxShadow: _hovered ? t.ambientShadow : t.cardShadow,
                  ),
                  clipBehavior: Clip.antiAlias,
                  child: Stack(
                    fit: StackFit.expand,
                    children: [
                      // 16:9 本地预览截图（零额外 CDN 流量，无图时平滑降级至渐变占位）
                      if (hasThumb)
                        Image.file(
                          thumbFile,
                          key: ValueKey('$thumbPath#${widget.thumbVersion}'),
                          fit: BoxFit.cover,
                          gaplessPlayback: true,
                          errorBuilder: (_, __, ___) => const SizedBox.shrink(),
                        ),
                      // 底部轻渐变暗角，保证进度条在明亮帧上清晰可读
                      if (hasThumb)
                        const DecoratedBox(
                          decoration: BoxDecoration(
                            gradient: LinearGradient(
                              begin: Alignment.topCenter,
                              end: Alignment.bottomCenter,
                              stops: [0.0, 0.45, 1.0],
                              colors: [
                                Color(0x30000000),
                                Color(0x00000000),
                                Color(0xB8090B12),
                              ],
                            ),
                          ),
                        ),
                      // 居中播放图标反馈（有图时默认轻隐、悬停高亮）
                      Center(
                        child: AnimatedOpacity(
                          opacity: (!hasThumb || _hovered) ? 1.0 : 0.72,
                          duration: const Duration(milliseconds: 160),
                          child: AnimatedContainer(
                            duration: const Duration(milliseconds: 160),
                            width: _hovered ? 52 : 44,
                            height: _hovered ? 52 : 44,
                            decoration: BoxDecoration(
                              shape: BoxShape.circle,
                              color: _hovered
                                  ? t.primaryContainer.withValues(alpha: 0.92)
                                  : const Color(0x8A0C0E16),
                              border: Border.all(color: const Color(0x38FFFFFF)),
                            ),
                            child: Icon(
                              Icons.play_arrow_rounded,
                              size: 28,
                              color: _hovered
                                  ? t.onPrimaryContainer
                                  : const Color(0xFFE1E2ED),
                            ),
                          ),
                        ),
                      ),
                      // 右上角画质 / 已看完徽标 + 悬停移除按钮
                      Positioned(
                        top: 10,
                        right: 10,
                        child: Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            if (widget.completed)
                              const RwPillBadge(
                                label: '已看完',
                                isMono: false,
                                fontSize: 11,
                                backgroundColor: Color(0xB30C0E16),
                                foregroundColor: Color(0xFFE1E2ED),
                                borderColor: Color(0x33FFFFFF),
                              )
                            else if (quality != null)
                              RwPillBadge(
                                label: quality,
                                fontSize: 11,
                                backgroundColor: const Color(0xB30C0E16),
                                foregroundColor: const Color(0xFFB4C5FF),
                                borderColor: const Color(0x33FFFFFF),
                              ),
                            if (_hovered) ...[
                              const SizedBox(width: 6),
                              Tooltip(
                                message: '移除此条记录',
                                child: Material(
                                  color: const Color(0xB30C0E16),
                                  shape: const CircleBorder(),
                                  child: InkWell(
                                    customBorder: const CircleBorder(),
                                    onTap: widget.onRemove,
                                    child: const Padding(
                                      padding: EdgeInsets.all(5),
                                      child: Icon(
                                        Icons.close_rounded,
                                        size: 14,
                                        color: Color(0xFFE1E2ED),
                                      ),
                                    ),
                                  ),
                                ),
                              ),
                            ],
                          ],
                        ),
                      ),
                      // 底部细进度条
                      Positioned(
                        left: 12,
                        right: 12,
                        bottom: 12,
                        child: ClipRRect(
                          borderRadius: BorderRadius.circular(RwRadii.pill),
                          child: SizedBox(
                            height: 4,
                            child: LinearProgressIndicator(
                              value: widget.completed ? 1.0 : ratio,
                              backgroundColor: const Color(0x66FFFFFF),
                              valueColor: AlwaysStoppedAnimation<Color>(
                                t.isDark ? t.primary : t.primaryContainer,
                              ),
                            ),
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
            const SizedBox(height: RwSpacing.sm),
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 2),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    split.stem,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: RwTypography.titleMd(t.onSurface),
                  ),
                  const SizedBox(height: 2),
                  Text(
                    meta,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: RwTypography.bodySm(t.onSurfaceVariant).copyWith(
                      fontFeatures: RwTypography.tabular,
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}
