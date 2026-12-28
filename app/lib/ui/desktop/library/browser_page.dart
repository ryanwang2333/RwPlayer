import 'package:flutter/material.dart';

import '../../../core/network/openlist_api.dart';
import '../../../models/music_models.dart';
import '../../../models/source_config.dart';
import '../../theme/rw_glass.dart';
import '../../theme/rw_theme_tokens.dart';
import '../../../core/utils/media_utils.dart';

/// 桌面端文件页（对齐 Stitch `rw_player_10` / `rw_player_12`）：
/// 单行面包屑路径栏 + 内联过滤 + 列表/网格切换 + 52px 无边框文件行（悬停播放、进度细条、画质标签、CC 标记、快捷收藏）。
class BrowserPage extends StatefulWidget {
  final OpenListSource? connection;
  final List<FavoriteEntry> favorites;
  final Map<String, PlaybackProgress> progressMap;
  final OpenListApiClient api;
  final String globalSearchQuery;
  final int refreshSignal;
  final int navigateSignal;
  final String? navigatePath;
  final Future<void> Function(String token) onTokenRefreshed;
  final Future<void> Function(FavoriteEntry fav) onToggleFavorite;
  final VoidCallback onGoSettings;
  final void Function(
    OpenListSource connection,
    String filePath,
    OpenListEntry entry,
    List<OpenListEntry> siblingSubtitles,
    List<OpenListEntry> siblingVideos,
  ) onPlayFile;
  final void Function(List<MusicTrack> tracks, int startIndex)? onPlayAudioTracks;

  const BrowserPage({
    super.key,
    required this.connection,
    required this.favorites,
    required this.progressMap,
    required this.api,
    this.globalSearchQuery = '',
    this.refreshSignal = 0,
    this.navigateSignal = 0,
    this.navigatePath,
    required this.onTokenRefreshed,
    required this.onToggleFavorite,
    required this.onGoSettings,
    required this.onPlayFile,
    this.onPlayAudioTracks,
  });

  @override
  State<BrowserPage> createState() => _BrowserPageState();
}

class _BrowserPageState extends State<BrowserPage> {
  String _currentPath = '/';
  List<OpenListEntry> _entries = [];
  bool _loading = false;
  String? _error;
  bool _gridView = false;
  final TextEditingController _filterCtrl = TextEditingController();
  String _inlineFilter = '';

  @override
  void initState() {
    super.initState();
    _currentPath = widget.navigatePath ?? widget.connection?.rootPath ?? '/';
    if (widget.connection != null) {
      _loadDir(_currentPath);
    }
  }

  @override
  void dispose() {
    _filterCtrl.dispose();
    super.dispose();
  }

  @override
  void didUpdateWidget(covariant BrowserPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    final navChanged = widget.navigateSignal != oldWidget.navigateSignal &&
        widget.navigatePath != null;
    final connChanged =
        oldWidget.connection?.baseUrl != widget.connection?.baseUrl ||
            oldWidget.connection?.mode != widget.connection?.mode ||
            oldWidget.connection?.rootPath != widget.connection?.rootPath;

    if (navChanged && widget.connection != null) {
      _loadDir(widget.navigatePath!);
      return;
    }

    if (connChanged) {
      _currentPath = widget.connection?.rootPath ?? '/';
      if (widget.connection != null) {
        _loadDir(_currentPath);
      } else {
        setState(() {
          _entries = [];
          _error = null;
        });
      }
      return;
    }

    if (widget.refreshSignal != oldWidget.refreshSignal &&
        widget.connection != null) {
      _loadDir(_currentPath, refresh: true);
    }
  }

  String _joinPath(String base, String name) {
    final clean = base == '/' ? '' : base.replaceAll(RegExp(r'/$'), '');
    return LocalAppState.normalizePath('$clean/$name');
  }

  Future<void> _loadDir(
    String path, {
    bool refresh = false,
    String? otpCode,
  }) async {
    final conn = widget.connection;
    if (conn == null) return;
    final normPath = LocalAppState.normalizePath(path);
    setState(() {
      _currentPath = normPath;
      _loading = true;
      _error = null;
    });
    try {
      final res = await widget.api.listDir(
        source: conn,
        path: normPath,
        refresh: refresh,
        otpCode: otpCode,
      );
      if (res.refreshedToken != null && res.refreshedToken!.isNotEmpty) {
        await widget.onTokenRefreshed(res.refreshedToken!);
      }
      if (!mounted) return;
      setState(() => _entries = res.entries);
    } on OpenListApiException catch (e) {
      if (!mounted) return;
      if (e.message.toLowerCase().contains('otp') ||
          e.message.toLowerCase().contains('2fa') ||
          e.code == 402) {
        final code = await _promptOtpDialog();
        if (code != null && code.isNotEmpty) {
          await _loadDir(normPath, refresh: refresh, otpCode: code);
          return;
        }
      }
      setState(() => _error = e.toString());
    } catch (e) {
      if (mounted) setState(() => _error = '$e');
    } finally {
      if (mounted) setState(() => _loading = false);
    }
  }

  Future<String?> _promptOtpDialog() async {
    final ctrl = TextEditingController();
    final res = await showDialog<String>(
      context: context,
      builder: (_) => AlertDialog(
        title: const Text('输入 2FA 动态验证码'),
        content: TextField(
          controller: ctrl,
          autofocus: true,
          decoration: const InputDecoration(labelText: '6 位 TOTP 验证码'),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(context).pop(),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.of(context).pop(ctrl.text.trim()),
            child: const Text('确定'),
          ),
        ],
      ),
    );
    ctrl.dispose();
    return res;
  }

  bool _isFavorited(String path) {
    final norm = LocalAppState.normalizePath(path);
    return widget.favorites.any((f) => LocalAppState.normalizePath(f.path) == norm);
  }

  void _onEntryTap(
    OpenListSource conn,
    String fullPath,
    OpenListEntry entry,
    List<OpenListEntry> siblingSubs,
    List<OpenListEntry> siblingVideos,
  ) {
    if (entry.isDir) {
      _loadDir(fullPath);
    } else if (entry.isVideo) {
      widget.onPlayFile(conn, fullPath, entry, siblingSubs, siblingVideos);
    } else if (MediaUtils.isAudioFile(entry.name) &&
        widget.onPlayAudioTracks != null) {
      // 识别同目录封面与同名 .lrc 歌词文件，供全幅音乐播放页使用
      String? coverPath;
      final lrcByStem = <String, String>{};
      for (final e in _entries) {
        if (e.isDir) continue;
        if (coverPath == null && isAlbumCoverFileName(e.name)) {
          coverPath = _joinPath(_currentPath, e.name);
        }
        final dot = e.name.lastIndexOf('.');
        if (dot > 0 && e.name.substring(dot + 1).toLowerCase() == 'lrc') {
          final stem = e.name.substring(0, dot).trim().toLowerCase();
          lrcByStem.putIfAbsent(stem, () => _joinPath(_currentPath, e.name));
        }
      }
      final audioEntries = _entries
          .where((e) => !e.isDir && MediaUtils.isAudioFile(e.name))
          .toList()
        ..sort((a, b) => MediaUtils.naturalCompare(a.name, b.name));
      final tracks = audioEntries.map((e) {
        final dot = e.name.lastIndexOf('.');
        final stem = (dot > 0 ? e.name.substring(0, dot) : e.name)
            .trim()
            .toLowerCase();
        return MusicTrack.fromFile(
          filePath: _joinPath(_currentPath, e.name),
          fileName: e.name,
          sizeBytes: e.size,
          albumDir: _currentPath,
          coverPath: coverPath,
          lrcPath: lrcByStem[stem],
        );
      }).toList();
      final startIdx = audioEntries.indexWhere((e) => e.name == entry.name);
      widget.onPlayAudioTracks!(tracks, startIdx >= 0 ? startIdx : 0);
    } else {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('暂不支持直接播放该文件类型：${entry.name}')),
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final conn = widget.connection;

    if (conn == null) {
      return Padding(
        padding: const EdgeInsets.all(RwSpacing.xl),
        child: RwEmptyState(
          icon: Icons.cloud_off_rounded,
          title: '尚未配置 OpenList 服务连接',
          subtitle: '请先在「设置 → OpenList 连接」中填写服务器地址或导入离线加密配置码。',
          primaryAction: FilledButton.icon(
            onPressed: widget.onGoSettings,
            icon: const Icon(Icons.settings_rounded, size: 18),
            label: const Text('前往设置'),
          ),
        ),
      );
    }

    final siblingSubs = _entries.where((e) => e.isSubtitle).toList();
    final siblingVideos = MediaUtils.sortVideosNaturally(_entries);
    final isCurrentFav = _isFavorited(_currentPath);
    final effectiveQuery = _inlineFilter.trim().isNotEmpty
        ? _inlineFilter.trim().toLowerCase()
        : widget.globalSearchQuery.trim().toLowerCase();

    final visibleEntries = effectiveQuery.isEmpty
        ? _entries
        : _entries
            .where((e) => e.name.toLowerCase().contains(effectiveQuery))
            .toList();

    final crumbs = MediaUtils.buildBreadcrumbs(_currentPath, rootLabel: '根目录');

    return Align(
      alignment: Alignment.topCenter,
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 1080),
        child: Padding(
          padding: const EdgeInsets.fromLTRB(
            RwSpacing.xl,
            RwSpacing.md,
            RwSpacing.xl,
            0,
          ),
          child: Column(
            children: [
              // 1. 单行极简面包屑路径栏（44px）
              SizedBox(
                height: 44,
                child: Row(
                  children: [
                    _ToolbarIconBtn(
                      tooltip: '返回上级',
                      icon: Icons.arrow_upward_rounded,
                      onPressed: _currentPath == '/'
                          ? null
                          : () => _loadDir(MediaUtils.parentPath(_currentPath)),
                    ),
                    const SizedBox(width: 4),
                    // 可点击面包屑层级（直接从根目录起跳）
                    Expanded(
                      child: SingleChildScrollView(
                        scrollDirection: Axis.horizontal,
                        child: Row(
                          children: [
                            for (var i = 0; i < crumbs.length; i++) ...[
                              if (i > 0)
                                Padding(
                                  padding:
                                      const EdgeInsets.symmetric(horizontal: 6),
                                  child: Text(
                                    '/',
                                    style: RwTypography.bodyMd(
                                      t.onSurfaceVariant.withValues(alpha: 0.4),
                                    ),
                                  ),
                                ),
                              _BreadcrumbChip(
                                label: crumbs[i].label,
                                isLast: i == crumbs.length - 1,
                                onTap: i == crumbs.length - 1
                                    ? null
                                    : () => _loadDir(crumbs[i].path),
                              ),
                            ],
                          ],
                        ),
                      ),
                    ),
                    const SizedBox(width: 8),
                    // 条目计数（JetBrains Mono tabular-nums）
                    Text(
                      '${visibleEntries.length} 项',
                      style: RwTypography.monoSm(
                        t.onSurfaceVariant.withValues(alpha: 0.78),
                      ),
                    ),
                    const SizedBox(width: 10),
                    // 内联名称过滤胶囊框
                    Container(
                      width: 148,
                      height: 32,
                      padding: const EdgeInsets.symmetric(horizontal: 10),
                      decoration: BoxDecoration(
                        color: t.isDark
                            ? t.surfaceContainerHigh.withValues(alpha: 0.42)
                            : t.surfaceContainerLow.withValues(alpha: 0.85),
                        borderRadius: BorderRadius.circular(RwRadii.pill),
                        border: Border.all(color: t.rimBorder),
                      ),
                      child: Row(
                        children: [
                          Icon(
                            Icons.search_rounded,
                            size: 15,
                            color: t.onSurfaceVariant.withValues(alpha: 0.75),
                          ),
                          const SizedBox(width: 6),
                          Expanded(
                            child: TextField(
                              controller: _filterCtrl,
                              onChanged: (v) =>
                                  setState(() => _inlineFilter = v),
                              style: RwTypography.bodySm(t.onSurface),
                              decoration: InputDecoration(
                                isDense: true,
                                filled: false,
                                border: InputBorder.none,
                                enabledBorder: InputBorder.none,
                                focusedBorder: InputBorder.none,
                                contentPadding: EdgeInsets.zero,
                                hintText: '筛选...',
                                hintStyle: RwTypography.bodySm(
                                  t.onSurfaceVariant.withValues(alpha: 0.6),
                                ),
                              ),
                            ),
                          ),
                          if (_inlineFilter.isNotEmpty)
                            GestureDetector(
                              onTap: () {
                                _filterCtrl.clear();
                                setState(() => _inlineFilter = '');
                              },
                              child: Icon(
                                Icons.close_rounded,
                                size: 14,
                                color: t.onSurfaceVariant,
                              ),
                            ),
                        ],
                      ),
                    ),
                    const SizedBox(width: 4),
                    _ToolbarIconBtn(
                      tooltip: isCurrentFav ? '取消收藏当前目录' : '收藏当前目录',
                      icon: isCurrentFav
                          ? Icons.favorite_rounded
                          : Icons.favorite_border_rounded,
                      color: isCurrentFav ? t.primary : null,
                      onPressed: () {
                        final name = _currentPath == '/'
                            ? '根目录'
                            : MediaUtils.fileNameFromPath(_currentPath);
                        widget.onToggleFavorite(
                          FavoriteEntry(
                            path: _currentPath,
                            name: name,
                            isDir: true,
                            addedAtEpochMs:
                                DateTime.now().millisecondsSinceEpoch,
                          ),
                        );
                      },
                    ),
                    _ToolbarIconBtn(
                      tooltip: '刷新目录',
                      icon: Icons.refresh_rounded,
                      onPressed: _loading
                          ? null
                          : () => _loadDir(_currentPath, refresh: true),
                    ),
                    _ToolbarIconBtn(
                      tooltip: _gridView ? '切换为列表视图' : '切换为网格视图',
                      icon: _gridView
                          ? Icons.view_list_rounded
                          : Icons.grid_view_rounded,
                      onPressed: () => setState(() => _gridView = !_gridView),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 8),
              if (_loading)
                ClipRRect(
                  borderRadius: BorderRadius.circular(RwRadii.pill),
                  child: LinearProgressIndicator(
                    minHeight: 2,
                    backgroundColor: Colors.transparent,
                    valueColor: AlwaysStoppedAnimation<Color>(t.primary),
                  ),
                ),
              if (_error != null) ...[
                const SizedBox(height: 8),
                Container(
                  width: double.infinity,
                  padding:
                      const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                  decoration: BoxDecoration(
                    color: t.error.withValues(alpha: 0.12),
                    borderRadius: BorderRadius.circular(RwRadii.md),
                    border: Border.all(color: t.error.withValues(alpha: 0.3)),
                  ),
                  child: Row(
                    children: [
                      Icon(Icons.error_outline_rounded,
                          size: 18, color: t.error),
                      const SizedBox(width: 8),
                      Expanded(
                        child: Text(
                          _error!,
                          style: RwTypography.bodySm(t.error),
                        ),
                      ),
                    ],
                  ),
                ),
              ],
              const SizedBox(height: 8),
              // 2. 无边框文件列表或网格视图
              Expanded(
                child: visibleEntries.isEmpty && !_loading
                    ? RwEmptyState(
                        icon: Icons.folder_open_rounded,
                        title: effectiveQuery.isEmpty
                            ? '当前目录为空'
                            : '未匹配到「$effectiveQuery」',
                        subtitle: effectiveQuery.isEmpty
                            ? '点击右上角刷新按钮可强制重新拉取远端目录列表。'
                            : '尝试缩短筛选关键词或清空搜索框。',
                      )
                    : _gridView
                        ? _buildGridView(
                            conn,
                            visibleEntries,
                            siblingSubs,
                            siblingVideos,
                          )
                        : _buildListView(
                            conn,
                            visibleEntries,
                            siblingSubs,
                            siblingVideos,
                          ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildListView(
    OpenListSource conn,
    List<OpenListEntry> visibleEntries,
    List<OpenListEntry> siblingSubs,
    List<OpenListEntry> siblingVideos,
  ) {
    return ListView.builder(
      padding: const EdgeInsets.only(bottom: RwSpacing.xl),
      itemCount: visibleEntries.length,
      itemBuilder: (context, index) {
        final entry = visibleEntries[index];
        final fullPath = _joinPath(_currentPath, entry.name);
        final prog = widget.progressMap[LocalAppState.progressKey(fullPath)];
        final isFav = _isFavorited(fullPath);
        final hasCc = entry.isVideo &&
            MediaUtils.hasSiblingSubtitleMatch(entry.name, siblingSubs);

        return Padding(
          padding: const EdgeInsets.only(bottom: 2),
          child: _FileListRow(
            entry: entry,
            progress: prog,
            isFavorited: isFav,
            hasSubtitleMatch: hasCc,
            onTap: () =>
                _onEntryTap(conn, fullPath, entry, siblingSubs, siblingVideos),
            onToggleFavorite: () => widget.onToggleFavorite(
              FavoriteEntry(
                path: fullPath,
                name: entry.name,
                isDir: entry.isDir,
                addedAtEpochMs: DateTime.now().millisecondsSinceEpoch,
              ),
            ),
          ),
        );
      },
    );
  }

  Widget _buildGridView(
    OpenListSource conn,
    List<OpenListEntry> visibleEntries,
    List<OpenListEntry> siblingSubs,
    List<OpenListEntry> siblingVideos,
  ) {
    return LayoutBuilder(
      builder: (context, constraints) {
        final cols = constraints.maxWidth >= 960
            ? 4
            : constraints.maxWidth >= 680
                ? 3
                : 2;
        return GridView.builder(
          padding: const EdgeInsets.only(bottom: RwSpacing.xl),
          gridDelegate: SliverGridDelegateWithFixedCrossAxisCount(
            crossAxisCount: cols,
            mainAxisSpacing: RwSpacing.md,
            crossAxisSpacing: RwSpacing.md,
            childAspectRatio: 1.55,
          ),
          itemCount: visibleEntries.length,
          itemBuilder: (context, index) {
            final entry = visibleEntries[index];
            final fullPath = _joinPath(_currentPath, entry.name);
            final prog = widget.progressMap[LocalAppState.progressKey(fullPath)];
            final isFav = _isFavorited(fullPath);
            final hasCc = entry.isVideo &&
                MediaUtils.hasSiblingSubtitleMatch(entry.name, siblingSubs);

            return _FileGridCard(
              entry: entry,
              progress: prog,
              isFavorited: isFav,
              hasSubtitleMatch: hasCc,
              onTap: () => _onEntryTap(
                  conn, fullPath, entry, siblingSubs, siblingVideos),
              onToggleFavorite: () => widget.onToggleFavorite(
                FavoriteEntry(
                  path: fullPath,
                  name: entry.name,
                  isDir: entry.isDir,
                  addedAtEpochMs: DateTime.now().millisecondsSinceEpoch,
                ),
              ),
            );
          },
        );
      },
    );
  }
}

class _BreadcrumbChip extends StatelessWidget {
  final String label;
  final bool isLast;
  final VoidCallback? onTap;

  const _BreadcrumbChip({
    required this.label,
    required this.isLast,
    this.onTap,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final style = RwTypography.bodyMd(
      isLast ? t.onSurface : t.onSurfaceVariant,
      weight: isLast ? FontWeight.w500 : FontWeight.w400,
    );
    if (onTap == null) {
      return Text(label, style: style);
    }
    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(RwRadii.sm),
      hoverColor: t.hoverFill,
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 2),
        child: Text(label, style: style),
      ),
    );
  }
}

class _ToolbarIconBtn extends StatelessWidget {
  final String tooltip;
  final IconData icon;
  final Color? color;
  final VoidCallback? onPressed;

  const _ToolbarIconBtn({
    required this.tooltip,
    required this.icon,
    this.color,
    this.onPressed,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    return IconButton(
      tooltip: tooltip,
      onPressed: onPressed,
      iconSize: 18,
      constraints: const BoxConstraints.tightFor(width: 32, height: 32),
      padding: EdgeInsets.zero,
      icon: Icon(
        icon,
        color: onPressed == null
            ? t.onSurfaceVariant.withValues(alpha: 0.35)
            : (color ?? t.onSurfaceVariant),
      ),
      hoverColor: t.hoverFill,
    );
  }
}

class _FileListRow extends StatefulWidget {
  final OpenListEntry entry;
  final PlaybackProgress? progress;
  final bool isFavorited;
  final bool hasSubtitleMatch;
  final VoidCallback onTap;
  final VoidCallback onToggleFavorite;

  const _FileListRow({
    required this.entry,
    this.progress,
    required this.isFavorited,
    required this.hasSubtitleMatch,
    required this.onTap,
    required this.onToggleFavorite,
  });

  @override
  State<_FileListRow> createState() => _FileListRowState();
}

class _FileListRowState extends State<_FileListRow> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final e = widget.entry;
    final isAudio = !e.isDir && MediaUtils.isAudioFile(e.name);
    final split = e.isDir ? (stem: e.name, ext: '') : MediaUtils.splitName(e.name);
    final badge = e.isDir ? null : MediaUtils.detectQualityBadge(e.name);
    final ratio = (widget.progress != null && widget.progress!.durationMs > 0)
        ? (widget.progress!.positionMs / widget.progress!.durationMs)
            .clamp(0.0, 1.0)
        : null;

    final baseIcon = e.isDir
        ? Icons.folder_rounded
        : e.isVideo
            ? Icons.movie_outlined
            : isAudio
                ? Icons.music_note_rounded
                : e.isSubtitle
                    ? Icons.subtitles_outlined
                    : Icons.insert_drive_file_outlined;

    final baseColor = e.isDir
        ? t.primary
        : t.onSurfaceVariant;

    return MouseRegion(
      cursor: SystemMouseCursors.click,
      onEnter: (_) => setState(() => _hovered = true),
      onExit: (_) => setState(() => _hovered = false),
      child: GestureDetector(
        onTap: widget.onTap,
        child: AnimatedContainer(
          duration: const Duration(milliseconds: 140),
          curve: Curves.easeOut,
          height: 52,
          padding: const EdgeInsets.symmetric(horizontal: 12),
          decoration: BoxDecoration(
            color: _hovered ? t.hoverFill : Colors.transparent,
            borderRadius: BorderRadius.circular(RwRadii.md),
          ),
          child: Row(
            children: [
              // 左侧 32x32 图标框（视频悬停切换播放图标）
              Container(
                width: 32,
                height: 32,
                decoration: BoxDecoration(
                  color: t.surfaceContainerHigh
                      .withValues(alpha: t.isDark ? 0.5 : 0.65),
                  borderRadius: BorderRadius.circular(RwRadii.sm + 2),
                ),
                child: Icon(
                  (_hovered && (e.isVideo || isAudio))
                      ? Icons.play_arrow_rounded
                      : baseIcon,
                  size: (_hovered && (e.isVideo || isAudio)) ? 20 : 18,
                  color: (_hovered && (e.isVideo || isAudio))
                      ? (t.isDark ? Colors.white : t.primary)
                      : baseColor,
                ),
              ),
              const SizedBox(width: 12),
              // 文件名（扩展名淡化显示）
              Expanded(
                child: RichText(
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  text: TextSpan(
                    style: RwTypography.bodyMd(
                      t.onSurface,
                      weight: FontWeight.w500,
                    ),
                    children: [
                      TextSpan(text: split.stem),
                      if (split.ext.isNotEmpty)
                        TextSpan(
                          text: split.ext,
                          style: RwTypography.bodyMd(
                            t.onSurfaceVariant.withValues(alpha: 0.72),
                          ),
                        ),
                    ],
                  ),
                ),
              ),
              const SizedBox(width: 12),
              // 右侧元信息列
              if (e.isDir) ...[
                if (_hovered || widget.isFavorited)
                  IconButton(
                    tooltip: widget.isFavorited ? '取消收藏目录' : '收藏目录',
                    iconSize: 16,
                    constraints:
                        const BoxConstraints.tightFor(width: 30, height: 30),
                    padding: EdgeInsets.zero,
                    onPressed: widget.onToggleFavorite,
                    icon: Icon(
                      widget.isFavorited
                          ? Icons.favorite_rounded
                          : Icons.favorite_border_rounded,
                      color: widget.isFavorited
                          ? t.primary
                          : t.onSurfaceVariant,
                    ),
                  ),
                Icon(
                  Icons.chevron_right_rounded,
                  size: 18,
                  color: _hovered
                      ? t.onSurface
                      : t.onSurfaceVariant.withValues(alpha: 0.55),
                ),
              ] else ...[
                // 本地观看进度细条（48px）
                SizedBox(
                  width: 52,
                  child: ratio != null && ratio > 0
                      ? Tooltip(
                          message:
                              '已观看 ${(ratio * 100).round()}% · ${MediaUtils.formatDurationMs(widget.progress!.positionMs)}',
                          child: ClipRRect(
                            borderRadius: BorderRadius.circular(RwRadii.pill),
                            child: SizedBox(
                              height: 4,
                              child: LinearProgressIndicator(
                                value: ratio,
                                backgroundColor: t.outlineVariant
                                    .withValues(alpha: 0.3),
                                valueColor: AlwaysStoppedAnimation<Color>(
                                  t.primary,
                                ),
                              ),
                            ),
                          ),
                        )
                      : const SizedBox.shrink(),
                ),
                const SizedBox(width: 10),
                // 画质胶囊标签
                SizedBox(
                  width: 68,
                  child: Align(
                    alignment: Alignment.centerRight,
                    child: badge != null
                        ? Container(
                            padding: const EdgeInsets.symmetric(
                              horizontal: 6,
                              vertical: 2,
                            ),
                            decoration: BoxDecoration(
                              color: t.surfaceContainerHigh
                                  .withValues(alpha: t.isDark ? 0.72 : 0.85),
                              borderRadius:
                                  BorderRadius.circular(RwRadii.sm),
                            ),
                            child: Text(
                              badge,
                              style: RwTypography.monoSm(
                                t.onSurfaceVariant,
                                fontSize: 10.5,
                              ),
                            ),
                          )
                        : const SizedBox.shrink(),
                  ),
                ),
                const SizedBox(width: 8),
                // CC 同目录字幕匹配图标
                SizedBox(
                  width: 22,
                  child: widget.hasSubtitleMatch
                      ? Tooltip(
                          message: '已匹配同目录外挂字幕',
                          child: Icon(
                            Icons.closed_caption_rounded,
                            size: 16,
                            color: t.onSurfaceVariant.withValues(alpha: 0.85),
                          ),
                        )
                      : const SizedBox.shrink(),
                ),
                const SizedBox(width: 8),
                // 文件大小 / 悬停快捷收藏操作
                SizedBox(
                  width: 72,
                  child: Align(
                    alignment: Alignment.centerRight,
                    child: (_hovered && (e.isVideo || isAudio))
                        ? Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              IconButton(
                                tooltip: widget.isFavorited ? '取消收藏' : '收藏',
                                iconSize: 16,
                                constraints: const BoxConstraints.tightFor(
                                  width: 30,
                                  height: 30,
                                ),
                                padding: EdgeInsets.zero,
                                onPressed: widget.onToggleFavorite,
                                icon: Icon(
                                  widget.isFavorited
                                      ? Icons.favorite_rounded
                                      : Icons.favorite_border_rounded,
                                  color: widget.isFavorited
                                      ? t.primary
                                      : t.onSurfaceVariant,
                                ),
                              ),
                              if (e.isVideo || isAudio)
                                IconButton(
                                  tooltip: '立即播放',
                                  iconSize: 17,
                                  constraints: const BoxConstraints.tightFor(
                                    width: 30,
                                    height: 30,
                                  ),
                                  padding: EdgeInsets.zero,
                                  onPressed: widget.onTap,
                                  icon: Icon(
                                    Icons.play_arrow_rounded,
                                    color: t.primary,
                                  ),
                                ),
                            ],
                          )
                        : Text(
                            MediaUtils.formatBytes(e.size),
                            style: RwTypography.monoSm(
                              t.onSurfaceVariant.withValues(alpha: 0.78),
                            ),
                          ),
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

class _FileGridCard extends StatefulWidget {
  final OpenListEntry entry;
  final PlaybackProgress? progress;
  final bool isFavorited;
  final bool hasSubtitleMatch;
  final VoidCallback onTap;
  final VoidCallback onToggleFavorite;

  const _FileGridCard({
    required this.entry,
    this.progress,
    required this.isFavorited,
    required this.hasSubtitleMatch,
    required this.onTap,
    required this.onToggleFavorite,
  });

  @override
  State<_FileGridCard> createState() => _FileGridCardState();
}

class _FileGridCardState extends State<_FileGridCard> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final e = widget.entry;
    final badge = e.isDir ? null : MediaUtils.detectQualityBadge(e.name);
    final ratio = (widget.progress != null && widget.progress!.durationMs > 0)
        ? (widget.progress!.positionMs / widget.progress!.durationMs)
            .clamp(0.0, 1.0)
        : null;

    return MouseRegion(
      cursor: SystemMouseCursors.click,
      onEnter: (_) => setState(() => _hovered = true),
      onExit: (_) => setState(() => _hovered = false),
      child: GestureDetector(
        onTap: widget.onTap,
        child: AnimatedContainer(
          duration: const Duration(milliseconds: 160),
          padding: const EdgeInsets.all(14),
          decoration: BoxDecoration(
            color: _hovered
                ? t.surfaceContainerHigh.withValues(alpha: t.isDark ? 0.72 : 0.92)
                : t.surfaceContainerLow.withValues(alpha: t.isDark ? 0.75 : 0.9),
            borderRadius: BorderRadius.circular(RwRadii.lg),
            border: Border.all(
              color: _hovered ? t.primary.withValues(alpha: 0.35) : t.rimBorder,
            ),
            boxShadow: _hovered ? t.cardShadow : null,
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Container(
                    width: 34,
                    height: 34,
                    decoration: BoxDecoration(
                      color: (e.isDir ? t.primary : t.onSurfaceVariant)
                          .withValues(alpha: 0.14),
                      borderRadius: BorderRadius.circular(RwRadii.base),
                    ),
                    child: Icon(
                      e.isDir
                          ? Icons.folder_rounded
                          : e.isVideo
                              ? (_hovered
                                  ? Icons.play_arrow_rounded
                                  : Icons.movie_outlined)
                              : MediaUtils.isAudioFile(e.name)
                                  ? (_hovered
                                      ? Icons.play_arrow_rounded
                                      : Icons.music_note_rounded)
                                  : Icons.insert_drive_file_outlined,
                      size: 19,
                      color: e.isDir ||
                              (_hovered &&
                                  (e.isVideo || MediaUtils.isAudioFile(e.name)))
                          ? t.primary
                          : t.onSurfaceVariant,
                    ),
                  ),
                  const Spacer(),
                  if (widget.hasSubtitleMatch) ...[
                    Icon(
                      Icons.closed_caption_rounded,
                      size: 15,
                      color: t.onSurfaceVariant,
                    ),
                    const SizedBox(width: 6),
                  ],
                  if (badge != null) RwPillBadge(label: badge, fontSize: 10),
                  if (_hovered || widget.isFavorited) ...[
                    const SizedBox(width: 4),
                    GestureDetector(
                      onTap: widget.onToggleFavorite,
                      child: Icon(
                        widget.isFavorited
                            ? Icons.favorite_rounded
                            : Icons.favorite_border_rounded,
                        size: 16,
                        color: widget.isFavorited
                            ? t.primary
                            : t.onSurfaceVariant,
                      ),
                    ),
                  ],
                ],
              ),
              const Spacer(),
              Text(
                e.name,
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
                style: RwTypography.bodyMd(t.onSurface, weight: FontWeight.w500),
              ),
              const SizedBox(height: 6),
              Row(
                children: [
                  Text(
                    e.isDir ? '目录' : MediaUtils.formatBytes(e.size),
                    style: RwTypography.monoSm(
                      t.onSurfaceVariant.withValues(alpha: 0.8),
                      fontSize: 11,
                    ),
                  ),
                  if (ratio != null && ratio > 0) ...[
                    const SizedBox(width: 10),
                    Expanded(
                      child: ClipRRect(
                        borderRadius: BorderRadius.circular(RwRadii.pill),
                        child: SizedBox(
                          height: 3,
                          child: LinearProgressIndicator(
                            value: ratio,
                            backgroundColor:
                                t.outlineVariant.withValues(alpha: 0.3),
                            valueColor:
                                AlwaysStoppedAnimation<Color>(t.primary),
                          ),
                        ),
                      ),
                    ),
                  ],
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }
}
