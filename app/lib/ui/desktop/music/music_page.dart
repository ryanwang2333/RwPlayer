import 'dart:async';

import 'package:flutter/material.dart';

import '../../../core/music/audio_tag_reader.dart';
import '../../../core/music/music_audio_cache.dart';
import '../../../core/music/music_library_service.dart';
import '../../../core/music/music_tag_cache.dart';
import '../../../core/network/openlist_api.dart';
import '../../../core/network/proxy_bridge.dart';
import '../../../models/music_models.dart';
import '../../../models/source_config.dart';
import '../../../player/audio_player_controller.dart';
import '../../theme/rw_glass.dart';
import '../../theme/rw_theme_tokens.dart';
import '../../../core/utils/media_utils.dart';
import 'music_bottom_dock.dart';
import 'music_cover.dart';

enum _MusicViewMode { directory, liked }

/// 判断切回音乐页时是否超过冷却窗口，需要自动静默同步当前目录。
bool shouldAutoSyncMusic({
  required DateTime? lastSyncedAt,
  required DateTime now,
  Duration cooldown = MusicPage.autoSyncCooldown,
}) {
  if (lastSyncedAt == null) return true;
  return now.difference(lastSyncedAt) >= cooldown;
}

/// 轻量按需音乐目录直映射页（Phase 1.7）：
/// - 顶部极简双胶囊切换：「网盘目录」（单层懒加载 `/音乐`）与「我喜欢的音乐」（本地红心歌单）；
/// - 首次加载目录及手动刷新后自动调用 `MusicTagCache.pruneDirectory` 清理已删歌曲缓存，并后台低并发预热标签/封面/歌词；
/// - 从其他 Tab 切回且距上次同步超过 10 分钟时静默自动同步；冷却期内不重复请求；
/// - 列表项优先读取 `MusicTagCache` 展示小封面、准确曲名与专辑名，未缓存则优雅回退文件名解析。
class MusicPage extends StatefulWidget {
  static const Duration autoSyncCooldown = Duration(minutes: 10);

  final OpenListSource? connection;
  final ProxyBridge? proxy;
  final String musicRootPath;
  final List<String> likedMusicPaths;
  final String globalSearchQuery;
  final int refreshSignal;
  final int tabActivatedSignal;
  final MusicLibraryService musicService;
  final AudioPlayerController? musicController;
  final void Function(List<MusicTrack> tracks, int startIndex) onPlayTracks;
  final VoidCallback? onOpenMusicSheet;
  final VoidCallback? onStopAndCloseMusic;
  final ValueChanged<String>? onToggleLike;
  final Future<void> Function(String token)? onTokenRefreshed;
  final VoidCallback onGoSettings;
  final DateTime Function()? nowProvider;

  const MusicPage({
    super.key,
    required this.connection,
    this.proxy,
    required this.musicRootPath,
    this.likedMusicPaths = const [],
    this.globalSearchQuery = '',
    this.refreshSignal = 0,
    this.tabActivatedSignal = 0,
    required this.musicService,
    this.musicController,
    required this.onPlayTracks,
    this.onOpenMusicSheet,
    this.onStopAndCloseMusic,
    this.onToggleLike,
    this.onTokenRefreshed,
    required this.onGoSettings,
    this.nowProvider,
  });

  @override
  State<MusicPage> createState() => _MusicPageState();
}

class _MusicPageState extends State<MusicPage> {
  static const int _prewarmConcurrency = 2;
  static const Color _likedRed = Color(0xFFFF5C7C);

  late String _rootPath;
  late String _currentPath;
  _MusicViewMode _viewMode = _MusicViewMode.directory;
  MusicDirectoryListing? _listing;
  final Map<String, MusicTagCacheEntry> _tagCacheMap = {};
  final Set<String> _initialSyncedDirs = {};
  DateTime? _lastSyncedAt;
  bool _loading = false;
  bool _prewarming = false;
  int _prewarmDone = 0;
  int _prewarmTotal = 0;
  String? _error;
  int _loadToken = 0;
  int _prewarmToken = 0;
  String? _activeTrackPath;
  bool _activeIsPlaying = false;

  DateTime _now() => (widget.nowProvider ?? DateTime.now)();

  void _syncActiveTrackSnapshot() {
    final ctrl = widget.musicController;
    final rawPath = ctrl?.currentTrack?.filePath;
    _activeTrackPath =
        rawPath != null && rawPath.isNotEmpty ? LocalAppState.normalizePath(rawPath) : null;
    _activeIsPlaying = ctrl?.isPlaying ?? false;
  }

  void _onMusicControllerChanged() {
    if (!mounted) return;
    final ctrl = widget.musicController;
    final rawPath = ctrl?.currentTrack?.filePath;
    final nextPath =
        rawPath != null && rawPath.isNotEmpty ? LocalAppState.normalizePath(rawPath) : null;
    final nextPlaying = ctrl?.isPlaying ?? false;
    if (nextPath != _activeTrackPath || nextPlaying != _activeIsPlaying) {
      setState(() {
        _activeTrackPath = nextPath;
        _activeIsPlaying = nextPlaying;
      });
    }
  }

  String _effectiveRoot(String raw) {
    final trimmed = raw.trim();
    return trimmed.isEmpty
        ? LocalAppState.defaultMusicRootPath
        : LocalAppState.normalizePath(trimmed);
  }

  @override
  void initState() {
    super.initState();
    _rootPath = _effectiveRoot(widget.musicRootPath);
    _currentPath = _rootPath;
    _syncActiveTrackSnapshot();
    widget.musicController?.addListener(_onMusicControllerChanged);
    if (widget.likedMusicPaths.isNotEmpty) {
      unawaited(_hydrateCacheEntries(
        widget.likedMusicPaths.map((p) => (path: p, sizeBytes: 0)).toList(),
      ));
    }
    if (widget.connection != null) {
      _loadDir(_currentPath);
    }
  }

  @override
  void dispose() {
    _prewarmToken++;
    widget.musicController?.removeListener(_onMusicControllerChanged);
    super.dispose();
  }

  @override
  void didUpdateWidget(covariant MusicPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.musicController != widget.musicController) {
      oldWidget.musicController?.removeListener(_onMusicControllerChanged);
      widget.musicController?.addListener(_onMusicControllerChanged);
      _syncActiveTrackSnapshot();
    }
    final nextRoot = _effectiveRoot(widget.musicRootPath);
    final rootChanged = nextRoot != _rootPath;
    final connChanged =
        oldWidget.connection?.baseUrl != widget.connection?.baseUrl ||
            oldWidget.connection?.mode != widget.connection?.mode;

    if (oldWidget.likedMusicPaths != widget.likedMusicPaths &&
        widget.likedMusicPaths.isNotEmpty) {
      unawaited(_hydrateCacheEntries(
        widget.likedMusicPaths.map((p) => (path: p, sizeBytes: 0)).toList(),
      ));
    }

    if (rootChanged || connChanged) {
      _prewarmToken++;
      _rootPath = nextRoot;
      _currentPath = nextRoot;
      _listing = null;
      _initialSyncedDirs.clear();
      _lastSyncedAt = null;
      _prewarming = false;
      _prewarmDone = 0;
      _prewarmTotal = 0;
      _error = null;
      if (widget.connection != null) {
        _loadDir(_currentPath);
      } else {
        setState(() {});
      }
      return;
    }

    if (widget.refreshSignal != oldWidget.refreshSignal &&
        widget.connection != null) {
      // 手动刷新无视 10 分钟冷却，立即强刷
      _loadDir(_currentPath, refresh: true);
      return;
    }

    if (widget.tabActivatedSignal != oldWidget.tabActivatedSignal &&
        widget.connection != null &&
        !_loading) {
      if (shouldAutoSyncMusic(
        lastSyncedAt: _lastSyncedAt,
        now: _now(),
      )) {
        _loadDir(_currentPath, refresh: true, silent: true);
      }
    }
  }

  bool get _canGoUp => _currentPath != _rootPath;

  List<({String label, String path})> _buildLockedBreadcrumbs() {
    final rootNorm = _rootPath;
    final rootLabel =
        rootNorm == '/' ? '根目录' : MediaUtils.fileNameFromPath(rootNorm);
    final crumbs = <({String label, String path})>[
      (label: rootLabel, path: rootNorm),
    ];
    if (_currentPath == rootNorm) return crumbs;

    final prefix = rootNorm == '/' ? '/' : '$rootNorm/';
    if (!_currentPath.startsWith(prefix)) return crumbs;

    final rel = _currentPath.substring(prefix.length);
    final parts = rel.split('/').where((p) => p.isNotEmpty).toList();
    var acc = rootNorm == '/' ? '' : rootNorm;
    for (final p in parts) {
      acc = '$acc/$p';
      crumbs.add((label: p, path: acc));
    }
    return crumbs;
  }

  String _parentWithinRoot(String path) {
    if (path == _rootPath) return _rootPath;
    final parent = MediaUtils.parentPath(path);
    if (_rootPath == '/') return parent;
    if (parent == _rootPath || parent.startsWith('$_rootPath/')) {
      return parent;
    }
    return _rootPath;
  }

  Future<void> _hydrateCacheEntries(
    List<({String path, int sizeBytes})> targets,
  ) async {
    await MusicAudioCache.ensureLoaded();
    final updates = <String, MusicTagCacheEntry>{};
    final removed = <String>{};
    for (final item in targets) {
      final norm = LocalAppState.normalizePath(item.path);
      final cached = await MusicTagCache.load(
        norm,
        expectedSizeBytes: item.sizeBytes > 0 ? item.sizeBytes : null,
      );
      if (cached != null) {
        updates[norm] = cached;
      } else if (_tagCacheMap.containsKey(norm)) {
        removed.add(norm);
      }
    }
    if (!mounted) return;
    if (updates.isEmpty && removed.isEmpty) return;
    setState(() {
      for (final k in removed) {
        _tagCacheMap.remove(k);
      }
      _tagCacheMap.addAll(updates);
    });
  }

  Future<void> _loadDir(
    String path, {
    bool refresh = false,
    bool silent = false,
  }) async {
    final conn = widget.connection;
    if (conn == null) return;
    final norm = LocalAppState.normalizePath(path);
    final dirChanged = norm != _currentPath;
    final token = ++_loadToken;
    // 切换目录或重新刷新时取消上一轮后台预热
    _prewarmToken++;
    setState(() {
      _currentPath = norm;
      if (dirChanged) {
        _lastSyncedAt = null;
      }
      if (!silent || _listing == null) {
        _loading = true;
      }
      _prewarming = false;
      _prewarmDone = 0;
      _prewarmTotal = 0;
      if (!silent) {
        _error = null;
      }
    });

    try {
      final result = await widget.musicService.loadDirectory(
        source: conn,
        path: norm,
        refresh: refresh,
        onTokenRefreshed: widget.onTokenRefreshed,
      );
      if (!mounted || token != _loadToken) return;
      _lastSyncedAt = _now();
      setState(() {
        _listing = result;
        _error = null;
      });

      final activePaths = result.tracks
          .map((tr) => LocalAppState.normalizePath(tr.filePath))
          .toSet();
      final isFirstSyncForDir = _initialSyncedDirs.add(norm);
      final shouldSyncCache = refresh || isFirstSyncForDir;

      if (shouldSyncCache) {
        // 1. 同步精准清理直接属于当前目录 norm 且已不在网盘列表中的旧标签与音频缓存
        await MusicTagCache.pruneDirectory(norm, activePaths);
        await MusicAudioCache.pruneDirectory(norm, activePaths);
        if (!mounted || token != _loadToken) return;
        setState(() {
          _tagCacheMap.removeWhere((k, _) {
            return LocalAppState.seriesDirPath(k) == norm &&
                !activePaths.contains(k);
          });
        });
      }

      // 2. 先从本地磁盘加载已缓存条目，让列表立刻展示小封面/歌名/专辑
      await _hydrateCacheEntries(
        result.tracks
            .map((tr) => (path: tr.filePath, sizeBytes: tr.sizeBytes))
            .toList(),
      );
      if (!mounted || token != _loadToken) return;

      // 3. 首次进入或刷新时后台低并发预热当前目录未缓存音频的前 1 MiB 及同目录 .lrc
      if (shouldSyncCache && result.tracks.isNotEmpty) {
        unawaited(_startPrewarm(conn, result.tracks));
      }
    } catch (e) {
      if (!mounted || token != _loadToken) return;
      if (!silent || _listing == null) {
        setState(() {
          _listing = null;
          _error = '$e';
        });
      }
    } finally {
      if (mounted && token == _loadToken) {
        setState(() => _loading = false);
      }
    }
  }

  Future<void> _startPrewarm(
    OpenListSource source,
    List<MusicTrack> tracks,
  ) async {
    final proxy = widget.proxy;
    if (proxy == null || !proxy.isStarted || tracks.isEmpty) return;

    final prewarmToken = ++_prewarmToken;
    final pending = <MusicTrack>[];
    for (final track in tracks) {
      if (!mounted || prewarmToken != _prewarmToken) return;
      final cached = await MusicTagCache.load(
        track.filePath,
        expectedSizeBytes: track.sizeBytes > 0 ? track.sizeBytes : null,
      );
      if (cached == null) {
        pending.add(track);
      }
    }
    if (!mounted || prewarmToken != _prewarmToken || pending.isEmpty) return;

    setState(() {
      _prewarming = true;
      _prewarmDone = 0;
      _prewarmTotal = pending.length;
    });

    var nextIdx = 0;
    Future<void> worker() async {
      while (true) {
        if (!mounted || prewarmToken != _prewarmToken) return;
        final idx = nextIdx++;
        if (idx >= pending.length) return;
        final track = pending[idx];
        await _prewarmSingleTrack(prewarmToken, proxy, source, track);
        if (!mounted || prewarmToken != _prewarmToken) return;
        setState(() => _prewarmDone++);
      }
    }

    final workerCount = pending.length < _prewarmConcurrency
        ? pending.length
        : _prewarmConcurrency;
    try {
      await Future.wait(List.generate(workerCount, (_) => worker()));
    } finally {
      if (mounted && prewarmToken == _prewarmToken) {
        setState(() => _prewarming = false);
      }
    }
  }

  Future<void> _prewarmSingleTrack(
    int prewarmToken,
    ProxyBridge proxy,
    OpenListSource source,
    MusicTrack track,
  ) async {
    try {
      final streamUrl = proxy.registerOpenListMedia(
        source: source,
        filePath: track.filePath,
        fileName: track.fileName,
        knownSize: track.sizeBytes > 0 ? track.sizeBytes : null,
      );
      if (!mounted || prewarmToken != _prewarmToken) return;

      final tags = await AudioTagReader.readFromStreamUrl(streamUrl);
      if (!mounted || prewarmToken != _prewarmToken) return;

      String? rawLyrics = tags?.lyrics;
      if ((rawLyrics == null || rawLyrics.trim().isEmpty) &&
          track.lrcPath != null &&
          track.lrcPath!.trim().isNotEmpty) {
        rawLyrics = await widget.musicService.fetchExternalLrcText(
          source: source,
          lrcPath: track.lrcPath!,
          onTokenRefreshed: widget.onTokenRefreshed,
        );
        if (!mounted || prewarmToken != _prewarmToken) return;
      }

      final hasAnyData =
          (tags != null && tags.hasAnyTag) ||
          (rawLyrics != null && rawLyrics.trim().isNotEmpty);
      if (!hasAnyData) return;

      final saved = await MusicTagCache.save(
        filePath: track.filePath,
        sizeBytes: track.sizeBytes,
        title: tags?.title,
        artist: tags?.artist,
        album: tags?.album,
        lyrics: rawLyrics,
        formatLabel: track.formatLabel,
        coverBytes: tags?.coverBytes,
      );
      if (!mounted || prewarmToken != _prewarmToken) return;
      setState(() {
        _tagCacheMap[LocalAppState.normalizePath(track.filePath)] = saved;
      });
    } catch (_) {
      // 单曲预热失败静默跳过，不中断其余曲目
    }
  }

  Set<String> get _likedPathSet => widget.likedMusicPaths
      .map(LocalAppState.normalizePath)
      .toSet();

  List<MusicTrack> _buildLikedTracks() {
    final currentByPath = <String, MusicTrack>{};
    for (final tr in _listing?.tracks ?? const <MusicTrack>[]) {
      currentByPath[LocalAppState.normalizePath(tr.filePath)] = tr;
    }

    final result = <MusicTrack>[];
    for (final rawPath in widget.likedMusicPaths) {
      final norm = LocalAppState.normalizePath(rawPath);
      final cached = _tagCacheMap[norm];
      final existing = currentByPath[norm];
      final base = existing ??
          MusicTrack.fromFile(
            filePath: norm,
            fileName: MediaUtils.fileNameFromPath(norm),
            sizeBytes: cached?.sizeBytes ?? 0,
          );
      result.add(
        cached == null
            ? base
            : base.copyWith(
                title: cached.title,
                artist: cached.artist,
                album: cached.album,
                sizeBytes:
                    base.sizeBytes > 0 ? base.sizeBytes : cached.sizeBytes,
                formatLabel: cached.formatLabel,
              ),
      );
    }
    return result;
  }

  MusicTrack _displayTrack(MusicTrack track) {
    final norm = LocalAppState.normalizePath(track.filePath);
    final cached = _tagCacheMap[norm];
    if (cached == null) return track;
    return track.copyWith(
      title: cached.title,
      artist: cached.artist,
      album: cached.album,
      formatLabel: cached.formatLabel,
    );
  }

  void _playAllTracks(List<MusicTrack> tracks, {int startIndex = 0}) {
    if (tracks.isEmpty) return;
    widget.onPlayTracks(tracks, startIndex);
  }

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final conn = widget.connection;

    if (conn == null) {
      return Padding(
        padding: const EdgeInsets.fromLTRB(
          RwSpacing.xl,
          RwSpacing.xl,
          RwSpacing.xl,
          RwSpacing.xl,
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text('音乐', style: RwTypography.displayLg(t.onSurface)),
            const SizedBox(height: RwSpacing.lg),
            Expanded(
              child: RwEmptyState(
                icon: Icons.cloud_off_rounded,
                title: '尚未配置 OpenList 服务连接',
                subtitle: '配置连接后将自动打开「$_rootPath」目录。',
                primaryAction: FilledButton.icon(
                  onPressed: widget.onGoSettings,
                  icon: const Icon(Icons.settings_rounded, size: 18),
                  label: const Text('前往设置'),
                ),
              ),
            ),
          ],
        ),
      );
    }

    final query = widget.globalSearchQuery.trim().toLowerCase();
    final likedSet = _likedPathSet;
    final allFolders = _listing?.folders ?? const <MusicFolderEntry>[];
    final allTracks = _listing?.tracks ?? const <MusicTrack>[];
    final folders = query.isEmpty
        ? allFolders
        : allFolders
            .where((f) =>
                f.name.toLowerCase().contains(query) ||
                f.title.toLowerCase().contains(query) ||
                f.artist.toLowerCase().contains(query))
            .toList();
    final tracks = query.isEmpty
        ? allTracks
        : allTracks.where((tr) {
            final d = _displayTrack(tr);
            return d.title.toLowerCase().contains(query) ||
                d.artist.toLowerCase().contains(query) ||
                d.album.toLowerCase().contains(query) ||
                d.fileName.toLowerCase().contains(query);
          }).toList();
    final allLikedTracks = _buildLikedTracks();
    final likedTracks = query.isEmpty
        ? allLikedTracks
        : allLikedTracks
            .where((tr) =>
                tr.title.toLowerCase().contains(query) ||
                tr.artist.toLowerCase().contains(query) ||
                tr.album.toLowerCase().contains(query) ||
                tr.fileName.toLowerCase().contains(query))
            .toList();
    final crumbs = _buildLockedBreadcrumbs();
    final isLikedView = _viewMode == _MusicViewMode.liked;

    final musicCtrl = widget.musicController;
    return Column(
      children: [
        Expanded(
          child: Align(
            alignment: Alignment.topCenter,
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 1120),
              child: Column(
                children: [
                  // 顶部极简双胶囊切换 + 操作栏
                  Padding(
                    padding: const EdgeInsets.fromLTRB(
                      RwSpacing.xl,
                      RwSpacing.md,
                      RwSpacing.xl,
                      RwSpacing.xs,
                    ),
                    child: SizedBox(
                      height: 44,
                      child: Row(
                        children: [
                          _ViewModeTabs(
                            mode: _viewMode,
                            likedCount: allLikedTracks.length,
                            onChanged: (m) {
                              setState(() => _viewMode = m);
                              if (m == _MusicViewMode.liked &&
                                  widget.likedMusicPaths.isNotEmpty) {
                                unawaited(_hydrateCacheEntries(
                                  widget.likedMusicPaths
                                      .map((p) => (path: p, sizeBytes: 0))
                                      .toList(),
                                ));
                              }
                            },
                          ),
                          const SizedBox(width: 12),
                          if (!isLikedView) ...[
                            IconButton(
                              tooltip: '返回上级',
                              onPressed: _canGoUp
                                  ? () =>
                                      _loadDir(_parentWithinRoot(_currentPath))
                                  : null,
                              iconSize: 18,
                              constraints: const BoxConstraints.tightFor(
                                width: 32,
                                height: 32,
                              ),
                              padding: EdgeInsets.zero,
                              hoverColor: t.hoverFill,
                              icon: Icon(
                                Icons.arrow_upward_rounded,
                                color: _canGoUp
                                    ? t.onSurfaceVariant
                                    : t.onSurfaceVariant.withValues(alpha: 0.3),
                              ),
                            ),
                            const SizedBox(width: 2),
                            Expanded(
                              child: SingleChildScrollView(
                                scrollDirection: Axis.horizontal,
                                child: Row(
                                  children: [
                                    for (var i = 0; i < crumbs.length; i++) ...[
                                      if (i > 0)
                                        Padding(
                                          padding: const EdgeInsets.symmetric(
                                            horizontal: 6,
                                          ),
                                          child: Text(
                                            '/',
                                            style: RwTypography.bodyMd(
                                              t.onSurfaceVariant
                                                  .withValues(alpha: 0.4),
                                            ),
                                          ),
                                        ),
                                      _MusicBreadcrumb(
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
                          ] else
                            const Spacer(),
                          const SizedBox(width: 10),
                          if (!isLikedView &&
                              _prewarming &&
                              _prewarmTotal > 0) ...[
                            Text(
                              '预热 $_prewarmDone/$_prewarmTotal',
                              style: RwTypography.monoSm(
                                t.primary.withValues(alpha: 0.85),
                                fontSize: 11,
                              ),
                            ),
                            const SizedBox(width: 8),
                          ],
                          if (isLikedView && allLikedTracks.isNotEmpty) ...[
                            FilledButton.icon(
                              onPressed: () => _playAllTracks(allLikedTracks),
                              icon: const Icon(
                                Icons.play_arrow_rounded,
                                size: 18,
                              ),
                              label: const Text('播放全部'),
                              style: FilledButton.styleFrom(
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 14,
                                  vertical: 8,
                                ),
                                visualDensity: VisualDensity.compact,
                              ),
                            ),
                            const SizedBox(width: 6),
                          ] else if (!isLikedView && allTracks.isNotEmpty) ...[
                            FilledButton.icon(
                              onPressed: () => _playAllTracks(allTracks),
                              icon: const Icon(
                                Icons.play_arrow_rounded,
                                size: 18,
                              ),
                              label: const Text('播放全部'),
                              style: FilledButton.styleFrom(
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 14,
                                  vertical: 8,
                                ),
                                visualDensity: VisualDensity.compact,
                              ),
                            ),
                            const SizedBox(width: 6),
                          ],
                          if (isLikedView)
                            Text(
                              '${likedTracks.length} 首',
                              style: RwTypography.monoSm(
                                t.onSurfaceVariant.withValues(alpha: 0.78),
                              ),
                            )
                          else if (_listing != null)
                            Text(
                              '${folders.length + tracks.length} 项',
                              style: RwTypography.monoSm(
                                t.onSurfaceVariant.withValues(alpha: 0.78),
                              ),
                            ),
                          if (!isLikedView) ...[
                            const SizedBox(width: 4),
                            IconButton(
                              tooltip: '刷新目录',
                              onPressed: _loading
                                  ? null
                                  : () => _loadDir(_currentPath, refresh: true),
                              iconSize: 18,
                              constraints: const BoxConstraints.tightFor(
                                width: 32,
                                height: 32,
                              ),
                              padding: EdgeInsets.zero,
                              hoverColor: t.hoverFill,
                              icon: Icon(
                                Icons.refresh_rounded,
                                color: _loading
                                    ? t.onSurfaceVariant.withValues(alpha: 0.35)
                                    : t.onSurfaceVariant,
                              ),
                            ),
                          ],
                        ],
                      ),
                    ),
                  ),
                  if (!isLikedView && _loading)
                    Padding(
                      padding:
                          const EdgeInsets.symmetric(horizontal: RwSpacing.xl),
                      child: ClipRRect(
                        borderRadius: BorderRadius.circular(RwRadii.pill),
                        child: LinearProgressIndicator(
                          minHeight: 2,
                          backgroundColor: Colors.transparent,
                          valueColor: AlwaysStoppedAnimation<Color>(t.primary),
                        ),
                      ),
                    ),
                  const SizedBox(height: RwSpacing.sm),

                  // 主内容区
                  Expanded(
                    child: isLikedView
                        ? _buildLikedBody(
                            t: t,
                            conn: conn,
                            likedTracks: likedTracks,
                            allLikedTracks: allLikedTracks,
                            hasQuery: query.isNotEmpty,
                          )
                        : _buildBody(
                            t: t,
                            conn: conn,
                            folders: folders,
                            tracks: tracks,
                            allTracks: allTracks,
                            likedSet: likedSet,
                            hasQuery: query.isNotEmpty,
                          ),
                  ),
                ],
              ),
            ),
          ),
        ),
        // 网易云风格专属贴底播控条（仅在音乐页内部展示，零跨页侵入）
        if (musicCtrl != null)
          MusicBottomDock(
            controller: musicCtrl,
            musicService: widget.musicService,
            connection: conn,
            likedPathSet: likedSet,
            onExpand: widget.onOpenMusicSheet,
            onClose: widget.onStopAndCloseMusic,
            onToggleLike: widget.onToggleLike,
            onTokenRefreshed: widget.onTokenRefreshed,
          ),
      ],
    );
  }

  Widget _buildLikedBody({
    required RwThemeTokens t,
    required OpenListSource conn,
    required List<MusicTrack> likedTracks,
    required List<MusicTrack> allLikedTracks,
    required bool hasQuery,
  }) {
    if (likedTracks.isEmpty) {
      return Padding(
        padding: const EdgeInsets.fromLTRB(
          RwSpacing.xl,
          RwSpacing.md,
          RwSpacing.xl,
          RwSpacing.xl,
        ),
        child: RwEmptyState(
          icon: Icons.favorite_border_rounded,
          title: hasQuery ? '红心歌单无匹配结果' : '还没有喜欢的音乐',
          subtitle: hasQuery
              ? '尝试缩短或清空侧边栏搜索关键词。'
              : '在网盘目录或播放页点击红心图标，即可一键收藏到这里。',
          primaryAction: hasQuery
              ? null
              : FilledButton.icon(
                  onPressed: () =>
                      setState(() => _viewMode = _MusicViewMode.directory),
                  icon: const Icon(Icons.folder_outlined, size: 18),
                  label: const Text('浏览网盘目录'),
                ),
        ),
      );
    }

    return ListView.builder(
      padding: const EdgeInsets.fromLTRB(
        RwSpacing.xl,
        RwSpacing.xs,
        RwSpacing.xl,
        RwSpacing.xl,
      ),
      itemCount: likedTracks.length,
      itemBuilder: (context, i) {
        final track = likedTracks[i];
        final normPath = LocalAppState.normalizePath(track.filePath);
        final cached = _tagCacheMap[normPath];
        return _MusicTrackRow(
          index: i + 1,
          track: track,
          cachedEntry: cached,
          coverPath: track.coverPath,
          musicService: widget.musicService,
          connection: conn,
          onTokenRefreshed: widget.onTokenRefreshed,
          isLiked: true,
          isCurrent: normPath == _activeTrackPath,
          isPlaying: normPath == _activeTrackPath && _activeIsPlaying,
          likedColor: _likedRed,
          onToggleLike: widget.onToggleLike != null
              ? () => widget.onToggleLike!(normPath)
              : null,
          onPlay: () {
            final startIdx = allLikedTracks.indexWhere(
              (tr) => LocalAppState.normalizePath(tr.filePath) == normPath,
            );
            _playAllTracks(
              allLikedTracks,
              startIndex: startIdx >= 0 ? startIdx : 0,
            );
          },
        );
      },
    );
  }

  Widget _buildBody({
    required RwThemeTokens t,
    required OpenListSource conn,
    required List<MusicFolderEntry> folders,
    required List<MusicTrack> tracks,
    required List<MusicTrack> allTracks,
    required Set<String> likedSet,
    required bool hasQuery,
  }) {
    if (_error != null && _listing == null) {
      return Padding(
        padding: const EdgeInsets.fromLTRB(
          RwSpacing.xl,
          RwSpacing.md,
          RwSpacing.xl,
          RwSpacing.xl,
        ),
        child: RwEmptyState(
          icon: Icons.folder_off_outlined,
          title: '无法打开「$_currentPath」',
          subtitle: '该目录可能不存在或暂时无法访问。\n${_error!}',
          primaryAction: FilledButton.icon(
            onPressed: () => _loadDir(_currentPath, refresh: true),
            icon: const Icon(Icons.refresh_rounded, size: 18),
            label: const Text('重试'),
          ),
          secondaryAction: OutlinedButton.icon(
            onPressed: widget.onGoSettings,
            icon: const Icon(Icons.settings_outlined, size: 18),
            label: const Text('去设置修改路径'),
          ),
        ),
      );
    }

    if (!_loading && folders.isEmpty && tracks.isEmpty) {
      return Padding(
        padding: const EdgeInsets.fromLTRB(
          RwSpacing.xl,
          RwSpacing.md,
          RwSpacing.xl,
          RwSpacing.xl,
        ),
        child: RwEmptyState(
          icon: Icons.library_music_outlined,
          title: hasQuery ? '当前目录无匹配结果' : '「$_currentPath」目录为空',
          subtitle: hasQuery
              ? '尝试缩短或清空侧边栏搜索关键词。'
              : '可在网盘该目录下存放专辑文件夹或 FLAC / DSD / WAV 等音频文件。',
          primaryAction: hasQuery
              ? null
              : FilledButton.icon(
                  onPressed: () => _loadDir(_currentPath, refresh: true),
                  icon: const Icon(Icons.refresh_rounded, size: 18),
                  label: const Text('刷新'),
                ),
          secondaryAction: hasQuery
              ? null
              : OutlinedButton.icon(
                  onPressed: widget.onGoSettings,
                  icon: const Icon(Icons.settings_outlined, size: 18),
                  label: const Text('去设置修改路径'),
                ),
        ),
      );
    }

    final coverPath = _listing?.coverPath;
    final showCoverHeader =
        coverPath != null && coverPath.isNotEmpty && allTracks.isNotEmpty;
    final dirTitle = _currentPath == '/'
        ? '音乐'
        : parseAlbumDirName(MediaUtils.fileNameFromPath(_currentPath)).title;

    return ListView(
      padding: const EdgeInsets.fromLTRB(
        RwSpacing.xl,
        RwSpacing.xs,
        RwSpacing.xl,
        RwSpacing.xl,
      ),
      children: [
        // 同目录检测到封面且含音轨时，展示简洁封面头区
        if (showCoverHeader) ...[
          Row(
            crossAxisAlignment: CrossAxisAlignment.end,
            children: [
              SizedBox(
                width: 112,
                height: 112,
                child: DecoratedBox(
                  decoration: BoxDecoration(
                    borderRadius: BorderRadius.circular(RwRadii.lg),
                    boxShadow: t.cardShadow,
                  ),
                  child: MusicCoverArt(
                    coverPath: coverPath,
                    seedText: _currentPath,
                    musicService: widget.musicService,
                    connection: conn,
                    onTokenRefreshed: widget.onTokenRefreshed,
                    borderRadius: RwRadii.lg,
                    iconSize: 36,
                  ),
                ),
              ),
              const SizedBox(width: RwSpacing.lg),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    RwPillBadge(
                      label: pickAlbumQualityBadge(
                        allTracks.map((tr) => tr.formatLabel),
                      ),
                      foregroundColor: t.primary,
                      backgroundColor: t.primary.withValues(alpha: 0.14),
                      borderColor: t.primary.withValues(alpha: 0.24),
                    ),
                    const SizedBox(height: 8),
                    Text(
                      dirTitle,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: RwTypography.headlineLg(t.onSurface),
                    ),
                    const SizedBox(height: 4),
                    Text(
                      '${allTracks.length} 首曲目',
                      style: RwTypography.monoSm(t.onSurfaceVariant),
                    ),
                  ],
                ),
              ),
            ],
          ),
          const SizedBox(height: RwSpacing.lg),
        ],

        // 子目录卡片网格（专辑 / 歌单入口）
        if (folders.isNotEmpty) ...[
          LayoutBuilder(
            builder: (context, constraints) {
              final cols = constraints.maxWidth >= 960
                  ? 4
                  : constraints.maxWidth >= 680
                      ? 3
                      : 2;
              const gap = RwSpacing.md;
              final cardW = (constraints.maxWidth - gap * (cols - 1)) / cols;
              return Wrap(
                spacing: gap,
                runSpacing: gap,
                children: [
                  for (final folder in folders)
                    SizedBox(
                      width: cardW,
                      child: _MusicFolderCard(
                        folder: folder,
                        onTap: () => _loadDir(folder.dirPath),
                      ),
                    ),
                ],
              );
            },
          ),
          if (tracks.isNotEmpty) const SizedBox(height: RwSpacing.lg),
        ],

        // 当前目录音频列表（按自然排序）
        if (tracks.isNotEmpty) ...[
          for (var i = 0; i < tracks.length; i++)
            Builder(
              builder: (context) {
                final tr = tracks[i];
                final normPath = LocalAppState.normalizePath(tr.filePath);
                final cached = _tagCacheMap[normPath];
                final displayTr = _displayTrack(tr);
                return _MusicTrackRow(
                  index: i + 1,
                  track: displayTr,
                  cachedEntry: cached,
                  coverPath: tr.coverPath,
                  musicService: widget.musicService,
                  connection: conn,
                  onTokenRefreshed: widget.onTokenRefreshed,
                  isLiked: likedSet.contains(normPath),
                  isCurrent: normPath == _activeTrackPath,
                  isPlaying: normPath == _activeTrackPath && _activeIsPlaying,
                  likedColor: _likedRed,
                  onToggleLike: widget.onToggleLike != null
                      ? () => widget.onToggleLike!(normPath)
                      : null,
                  onPlay: () {
                    // 始终传入当前目录全部音频（自然排序）作为队列
                    final startIdx = allTracks.indexWhere(
                      (item) =>
                          LocalAppState.normalizePath(item.filePath) ==
                          normPath,
                    );
                    _playAllTracks(
                      allTracks,
                      startIndex: startIdx >= 0 ? startIdx : 0,
                    );
                  },
                );
              },
            ),
        ],
      ],
    );
  }
}

class _MusicBreadcrumb extends StatelessWidget {
  final String label;
  final bool isLast;
  final VoidCallback? onTap;

  const _MusicBreadcrumb({
    required this.label,
    required this.isLast,
    this.onTap,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final style = RwTypography.bodyMd(
      isLast ? t.onSurface : t.onSurfaceVariant,
      weight: isLast ? FontWeight.w600 : FontWeight.w400,
    );
    if (onTap == null) return Text(label, style: style);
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

class _MusicFolderCard extends StatefulWidget {
  final MusicFolderEntry folder;
  final VoidCallback onTap;

  const _MusicFolderCard({
    required this.folder,
    required this.onTap,
  });

  @override
  State<_MusicFolderCard> createState() => _MusicFolderCardState();
}

class _MusicFolderCardState extends State<_MusicFolderCard> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final f = widget.folder;
    final seed = f.dirPath.hashCode.abs();
    final hue = (205 + (seed % 110)).toDouble();
    final accent = HSLColor.fromAHSL(
      1,
      hue,
      t.isDark ? 0.55 : 0.62,
      t.isDark ? 0.72 : 0.45,
    ).toColor();

    final subtitleParts = <String>[
      if (f.artist.isNotEmpty) f.artist,
      if (f.year != null) '${f.year}',
    ];

    return MouseRegion(
      cursor: SystemMouseCursors.click,
      onEnter: (_) => setState(() => _hovered = true),
      onExit: (_) => setState(() => _hovered = false),
      child: GestureDetector(
        onTap: widget.onTap,
        child: AnimatedContainer(
          duration: const Duration(milliseconds: 150),
          padding: const EdgeInsets.all(14),
          decoration: BoxDecoration(
            color: _hovered
                ? t.surfaceContainerHigh.withValues(alpha: t.isDark ? 0.78 : 0.94)
                : t.surfaceContainerLow.withValues(alpha: t.isDark ? 0.76 : 0.92),
            borderRadius: BorderRadius.circular(RwRadii.lg),
            border: Border.all(
              color: _hovered ? t.primary.withValues(alpha: 0.32) : t.rimBorder,
            ),
            boxShadow: _hovered ? t.cardShadow : null,
          ),
          child: Row(
            children: [
              Container(
                width: 44,
                height: 44,
                decoration: BoxDecoration(
                  color: accent.withValues(alpha: t.isDark ? 0.16 : 0.12),
                  borderRadius: BorderRadius.circular(RwRadii.md),
                ),
                child: Icon(
                  Icons.album_rounded,
                  size: 22,
                  color: accent,
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      f.title,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: RwTypography.bodyMd(
                        t.onSurface,
                        weight: FontWeight.w600,
                      ),
                    ),
                    if (subtitleParts.isNotEmpty) ...[
                      const SizedBox(height: 2),
                      Text(
                        subtitleParts.join(' · '),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: RwTypography.bodySm(t.onSurfaceVariant)
                            .copyWith(fontSize: 12),
                      ),
                    ],
                  ],
                ),
              ),
              Icon(
                Icons.chevron_right_rounded,
                size: 18,
                color: _hovered
                    ? t.onSurface
                    : t.onSurfaceVariant.withValues(alpha: 0.5),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _ViewModeTabs extends StatelessWidget {
  final _MusicViewMode mode;
  final int likedCount;
  final ValueChanged<_MusicViewMode> onChanged;

  const _ViewModeTabs({
    required this.mode,
    required this.likedCount,
    required this.onChanged,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    return Container(
      padding: const EdgeInsets.all(3),
      decoration: BoxDecoration(
        color: t.isDark
            ? t.surfaceContainerHigh.withValues(alpha: 0.72)
            : t.surfaceContainerLow,
        borderRadius: BorderRadius.circular(RwRadii.pill),
        border: Border.all(color: t.rimBorder),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          _ModePill(
            label: '网盘目录',
            selected: mode == _MusicViewMode.directory,
            onTap: () => onChanged(_MusicViewMode.directory),
          ),
          const SizedBox(width: 2),
          _ModePill(
            label: likedCount > 0 ? '我喜欢的音乐 ($likedCount)' : '我喜欢的音乐',
            selected: mode == _MusicViewMode.liked,
            onTap: () => onChanged(_MusicViewMode.liked),
          ),
        ],
      ),
    );
  }
}

class _ModePill extends StatelessWidget {
  final String label;
  final bool selected;
  final VoidCallback onTap;

  const _ModePill({
    required this.label,
    required this.selected,
    required this.onTap,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: onTap,
      child: AnimatedContainer(
        duration: const Duration(milliseconds: 140),
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
        decoration: BoxDecoration(
          color: selected
              ? (t.isDark ? t.activeNavBg : Colors.white)
              : Colors.transparent,
          borderRadius: BorderRadius.circular(RwRadii.pill),
          boxShadow: selected
              ? [
                  BoxShadow(
                    color: Colors.black.withValues(alpha: t.isDark ? 0.22 : 0.08),
                    blurRadius: 6,
                    offset: const Offset(0, 1),
                  ),
                ]
              : null,
        ),
        child: Text(
          label,
          style: RwTypography.labelMd(
            selected ? t.onSurface : t.onSurfaceVariant,
            weight: selected ? FontWeight.w600 : FontWeight.w500,
          ),
        ),
      ),
    );
  }
}

class _MusicTrackRow extends StatefulWidget {
  final int index;
  final MusicTrack track;
  final MusicTagCacheEntry? cachedEntry;
  final String? coverPath;
  final MusicLibraryService musicService;
  final OpenListSource connection;
  final Future<void> Function(String token)? onTokenRefreshed;
  final bool isLiked;
  final bool isCurrent;
  final bool isPlaying;
  final Color likedColor;
  final VoidCallback? onToggleLike;
  final VoidCallback onPlay;

  const _MusicTrackRow({
    required this.index,
    required this.track,
    this.cachedEntry,
    this.coverPath,
    required this.musicService,
    required this.connection,
    this.onTokenRefreshed,
    required this.isLiked,
    this.isCurrent = false,
    this.isPlaying = false,
    required this.likedColor,
    this.onToggleLike,
    required this.onPlay,
  });

  @override
  State<_MusicTrackRow> createState() => _MusicTrackRowState();
}

class _MusicTrackRowState extends State<_MusicTrackRow> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final cached = widget.cachedEntry;
    final hasEmbeddedCover = cached?.hasCover ?? false;
    final hasLrc = widget.track.lrcPath != null ||
        (cached?.lyrics?.trim().isNotEmpty ?? false);
    final isAudioCached = MusicAudioCache.isCachedSync(
      widget.track.filePath,
      expectedSizeBytes:
          widget.track.sizeBytes > 0 ? widget.track.sizeBytes : null,
    );
    final subtitleParts = <String>[
      if (widget.track.artist.isNotEmpty) widget.track.artist,
      if (widget.track.album.isNotEmpty && widget.track.album != '单曲')
        widget.track.album,
    ];
    final showSmallCover =
        hasEmbeddedCover || (widget.coverPath?.trim().isNotEmpty ?? false);

    return MouseRegion(
      cursor: SystemMouseCursors.click,
      onEnter: (_) => setState(() => _hovered = true),
      onExit: (_) => setState(() => _hovered = false),
      child: GestureDetector(
        onTap: widget.onPlay,
        child: AnimatedContainer(
          duration: const Duration(milliseconds: 120),
          height: 54,
          margin: const EdgeInsets.only(bottom: 2),
          padding: const EdgeInsets.symmetric(horizontal: 12),
          decoration: BoxDecoration(
            color: widget.isCurrent
                ? t.primary.withValues(alpha: t.isDark ? 0.15 : 0.10)
                : (_hovered ? t.hoverFill : Colors.transparent),
            borderRadius: BorderRadius.circular(RwRadii.md),
          ),
          child: Row(
            children: [
              SizedBox(
                width: 28,
                child: Center(
                  child: widget.isCurrent
                      ? Icon(
                          widget.isPlaying
                              ? Icons.graphic_eq_rounded
                              : Icons.music_note_rounded,
                          size: 17,
                          color: t.primary,
                        )
                      : (_hovered
                          ? Icon(
                              Icons.play_arrow_rounded,
                              size: 19,
                              color: t.onSurface,
                            )
                          : Text(
                              widget.index.toString().padLeft(2, '0'),
                              style: RwTypography.monoSm(
                                t.onSurfaceVariant.withValues(alpha: 0.72),
                                fontSize: 12,
                              ),
                            )),
                ),
              ),
              const SizedBox(width: 8),
              if (showSmallCover) ...[
                SizedBox(
                  width: 36,
                  height: 36,
                  child: MusicCoverArt(
                    embeddedBytes: cached?.coverBytes,
                    coverPath: widget.coverPath,
                    seedText: widget.track.filePath,
                    musicService: widget.musicService,
                    connection: widget.connection,
                    onTokenRefreshed: widget.onTokenRefreshed,
                    borderRadius: RwRadii.sm,
                    iconSize: 18,
                  ),
                ),
                const SizedBox(width: 10),
              ],
              Expanded(
                child: Column(
                  mainAxisAlignment: MainAxisAlignment.center,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      widget.track.title,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: RwTypography.bodyMd(
                        widget.isCurrent ? t.primary : t.onSurface,
                        weight: widget.isCurrent
                            ? FontWeight.w600
                            : FontWeight.w500,
                      ),
                    ),
                    if (subtitleParts.isNotEmpty)
                      Text(
                        subtitleParts.join(' · '),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: RwTypography.bodySm(t.onSurfaceVariant)
                            .copyWith(fontSize: 12),
                      ),
                  ],
                ),
              ),
              const SizedBox(width: 12),
              if (isAudioCached) ...[
                Tooltip(
                  message: '已缓存到本地',
                  child: Icon(
                    Icons.offline_pin_rounded,
                    size: 15,
                    color: t.primary.withValues(alpha: 0.68),
                  ),
                ),
                const SizedBox(width: 6),
              ],
              if (hasLrc) ...[
                const RwPillBadge(
                  label: 'LRC',
                  fontSize: 9.5,
                  padding: EdgeInsets.symmetric(
                    horizontal: 6,
                    vertical: 2,
                  ),
                ),
                const SizedBox(width: 6),
              ],
              RwPillBadge(
                label: widget.track.formatLabel,
                fontSize: 10,
                padding: const EdgeInsets.symmetric(
                  horizontal: 7,
                  vertical: 2,
                ),
              ),
              const SizedBox(width: 8),
              SizedBox(
                width: 64,
                child: Align(
                  alignment: Alignment.centerRight,
                  child: Text(
                    widget.track.sizeBytes > 0
                        ? MediaUtils.formatBytes(widget.track.sizeBytes)
                        : '-',
                    style: RwTypography.monoSm(
                      t.onSurfaceVariant.withValues(alpha: 0.75),
                      fontSize: 11,
                    ),
                  ),
                ),
              ),
              const SizedBox(width: 6),
              IconButton(
                tooltip: widget.isLiked ? '取消喜欢' : '我喜欢',
                onPressed: widget.onToggleLike,
                iconSize: 18,
                constraints:
                    const BoxConstraints.tightFor(width: 32, height: 32),
                padding: EdgeInsets.zero,
                hoverColor: t.hoverFill,
                icon: Icon(
                  widget.isLiked
                      ? Icons.favorite_rounded
                      : Icons.favorite_border_rounded,
                  color: widget.isLiked
                      ? widget.likedColor
                      : t.onSurfaceVariant.withValues(
                          alpha: _hovered ? 0.9 : 0.45,
                        ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
