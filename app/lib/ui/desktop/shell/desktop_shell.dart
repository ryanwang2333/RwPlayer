import 'dart:async';
import 'dart:io';
import 'dart:ui';

import 'package:flutter/material.dart';
import 'package:window_manager/window_manager.dart';

import '../../../core/catalog/catalog_service.dart';
import '../../../core/security/crypto_store.dart';
import '../../../core/music/music_audio_cache.dart';
import '../../../core/music/music_library_service.dart';
import '../../../core/music/music_tag_cache.dart';
import '../../../core/network/openlist_api.dart';
import '../../../core/network/proxy_bridge.dart';
import '../../../models/catalog_models.dart';
import '../../../models/music_models.dart';
import '../../../models/player_episode_item.dart';
import '../../../models/source_config.dart';
import '../../../player/audio_player_controller.dart';
import '../../theme/rw_theme_tokens.dart';
import '../library/browser_page.dart';
import '../library/favorites_page.dart';
import '../library/history_page.dart';
import '../library/library_placeholder_page.dart';
import '../library/library_wall_page.dart';
import '../library/media_detail_page.dart';
import '../../../core/utils/media_utils.dart';
import '../music/music_page.dart';
import '../music/music_player_page.dart';
import '../player/player_page.dart';
import '../cache/poster_cache.dart';
import '../settings/settings_page.dart';
import '../cache/thumb_cache.dart';
import 'window_caption_buttons.dart';

/// Windows / 桌面端主界面外壳（Task 4.2）：
/// 固定 `220px` 左侧磨砂玻璃侧边栏 + 右侧主舞台（`IndexedStack` 保持 7 视图状态），
/// 严格对齐 Stitch v1 设计规范，零 1px 硬实线分割。
class DesktopShell extends StatefulWidget {
  final ProxyBridge? proxy;
  final String? proxyInitError;
  final ValueChanged<ThemeMode>? onThemeModeChanged;

  const DesktopShell({
    super.key,
    required this.proxy,
    this.proxyInitError,
    this.onThemeModeChanged,
  });

  @override
  State<DesktopShell> createState() => _DesktopShellState();
}

class _DesktopShellState extends State<DesktopShell> {
  static const Duration _catalogAutoSyncInterval = Duration(minutes: 30);

  final _vault = LocalVaultStore();
  final _api = OpenListApiClient();
  late final CatalogService _catalogService = CatalogService(api: _api);
  late final MusicLibraryService _musicService = MusicLibraryService(api: _api);
  final _searchCtrl = TextEditingController();

  DesktopNavTab _activeTab = DesktopNavTab.files;
  LocalAppState _appState = const LocalAppState();
  RwCatalog _catalog = RwCatalog.empty;
  CatalogSourceKind _catalogSourceKind = CatalogSourceKind.none;
  String _activeCatalogUrl = '';
  DateTime? _catalogSyncedAt;
  bool _catalogSyncing = false;
  bool _silentCatalogInFlight = false;
  bool _isInPlayerPage = false;
  AudioPlayerController? _musicController;
  bool _musicSheetExpanded = false;
  Timer? _catalogAutoSyncTimer;
  CatalogItem? _detailItem;
  int _musicRefreshSignal = 0;
  int _musicTabActivatedSignal = 0;
  int _settingsResetVersion = 0;
  bool _loaded = false;
  bool _openingMedia = false;
  int _thumbVersion = 0;

  String _searchQuery = '';
  int _browserRefreshSignal = 0;
  int _browserNavSignal = 0;
  String? _browserNavPath;

  @override
  void initState() {
    super.initState();
    _initVault();
    _catalogAutoSyncTimer = Timer.periodic(
      _catalogAutoSyncInterval,
      (_) => _onCatalogAutoSyncTick(),
    );
  }

  void _onCatalogAutoSyncTick() {
    if (!mounted ||
        _isInPlayerPage ||
        _musicSheetExpanded ||
        _catalogSyncing ||
        _silentCatalogInFlight) {
      return;
    }
    if (!_appState.hasConnection && _appState.catalogUrl.trim().isEmpty) {
      return;
    }
    unawaited(_syncCatalogInBackground(silent: true));
  }

  Future<void> _initVault() async {
    try {
      await HistoryThumbCache.ensureThumbDir();
      unawaited(PosterCache.ensureCacheDir());
      final loaded = await _vault.loadState();
      final cached = await _catalogService.loadCached();
      if (!mounted) return;
      widget.onThemeModeChanged?.call(
        loaded.isLightTheme ? ThemeMode.light : ThemeMode.dark,
      );
      final cachedCatalog = cached?.catalog ?? RwCatalog.empty;
      final hasCatalog = cachedCatalog.isNotEmpty;
      setState(() {
        _appState = loaded;
        if (hasCatalog) {
          final cachedUrl = cached?.catalogUrl?.trim() ?? '';
          final fallbackUri = cachedUrl.isNotEmpty
              ? Uri.tryParse(cachedUrl)
              : (loaded.catalogUrl.trim().isNotEmpty
                  ? Uri.tryParse(loaded.catalogUrl.trim())
                  : null);
          _catalog = cachedCatalog.catalogUri == null && fallbackUri != null
              ? cachedCatalog.copyWith(catalogUri: fallbackUri)
              : cachedCatalog;
          _activeCatalogUrl =
              cachedUrl.isNotEmpty ? cachedUrl : loaded.catalogUrl.trim();
          _catalogSourceKind = cached!.sourceKind;
          _catalogSyncedAt = cached.syncedAt;
        }
        _activeTab = hasCatalog
            ? DesktopNavTab.movies
            : (loaded.hasConnection
                ? DesktopNavTab.files
                : DesktopNavTab.settings);
        _loaded = true;
      });
      if (loaded.catalogUrl.trim().isNotEmpty || loaded.hasConnection) {
        unawaited(_syncCatalogInBackground());
      }
    } catch (_) {
      if (mounted) {
        setState(() {
          _activeTab = DesktopNavTab.settings;
          _loaded = true;
        });
      }
    }
  }

  Future<CatalogSyncResult> _syncCatalogInBackground({
    String? overrideUrl,
    String? overrideToken,
    OpenListSource? connectionOverride,
    bool forceIgnoreEtag = false,
    bool silent = false,
  }) async {
    final targetUrl = (overrideUrl ?? _appState.catalogUrl).trim();
    final targetToken = (overrideToken ?? _appState.catalogToken).trim();
    final targetConnection = connectionOverride ?? _appState.connection;
    if (silent) {
      _silentCatalogInFlight = true;
    } else if (mounted) {
      setState(() => _catalogSyncing = true);
    }
    try {
      final result = await _catalogService.refresh(
        catalogUrl: targetUrl,
        catalogToken: targetToken,
        connection: targetConnection,
        forceIgnoreEtag: forceIgnoreEtag,
        onTokenRefreshed: _onTokenRefreshed,
      );
      if (!mounted) return result;
      if (result.ok && !result.silentNotFound) {
        // 304 Not Modified 且本地已有海报墙时保持完全静默，不触发 UI 重建
        if (result.notModified && _catalog.isNotEmpty) {
          _catalogSyncedAt = result.syncedAt;
          return result;
        }
        final hitUrl = (result.catalogUrl ?? '').trim();
        final fallbackUrl = hitUrl.isNotEmpty ? hitUrl : targetUrl;
        final effectiveCatalog = result.catalog.catalogUri == null &&
                fallbackUrl.isNotEmpty
            ? result.catalog.copyWith(catalogUri: Uri.tryParse(fallbackUrl))
            : result.catalog;
        setState(() {
          _catalog = effectiveCatalog;
          _catalogSourceKind = result.sourceKind;
          _activeCatalogUrl = hitUrl;
          _catalogSyncedAt = result.syncedAt;
          if (_detailItem != null) {
            _detailItem = effectiveCatalog.items
                .where((it) => it.id == _detailItem!.id)
                .firstOrNull;
          }
        });
      }
      return result;
    } finally {
      if (silent) {
        _silentCatalogInFlight = false;
      } else if (mounted) {
        setState(() => _catalogSyncing = false);
      }
    }
  }

  Future<void> _onCatalogConfigChanged({
    required String catalogUrl,
    required String catalogToken,
  }) async {
    final nextState = _appState.copyWith(
      catalogUrl: catalogUrl.trim(),
      catalogToken: catalogToken.trim(),
    );
    await _vault.saveState(nextState);
    if (!mounted) return;
    setState(() => _appState = nextState);
    if (nextState.catalogUrl.isEmpty && !nextState.hasConnection) {
      setState(() {
        _catalog = RwCatalog.empty;
        _catalogSourceKind = CatalogSourceKind.none;
        _activeCatalogUrl = '';
        _catalogSyncedAt = null;
        _detailItem = null;
      });
      return;
    }
    unawaited(_syncCatalogInBackground(forceIgnoreEtag: true));
  }

  Future<CatalogSyncResult> _onTestAndSyncCatalog({
    required String catalogUrl,
    required String catalogToken,
  }) async {
    final res = await _syncCatalogInBackground(
      overrideUrl: catalogUrl,
      overrideToken: catalogToken,
      forceIgnoreEtag: true,
    );
    if (res.ok && !res.silentNotFound) {
      final nextState = _appState.copyWith(
        catalogUrl: catalogUrl.trim(),
        catalogToken: catalogToken.trim(),
      );
      await _vault.saveState(nextState);
      if (mounted) setState(() => _appState = nextState);
    }
    return res;
  }

  Future<void> _onImportFullBundle(ConnectionExportBundle bundle) async {
    final nextState = _appState.copyWith(
      connection: bundle.connection,
      catalogUrl: bundle.catalogUrl.isNotEmpty
          ? bundle.catalogUrl
          : _appState.catalogUrl,
      catalogToken: bundle.catalogToken.isNotEmpty
          ? bundle.catalogToken
          : _appState.catalogToken,
    );
    await _vault.saveState(nextState);
    if (!mounted) return;
    _musicController?.updateConnection(
      proxy: widget.proxy,
      source: nextState.connection,
      onTokenRefreshed: _onTokenRefreshed,
    );
    setState(() => _appState = nextState);
    unawaited(_syncCatalogInBackground(
      connectionOverride: nextState.connection,
      forceIgnoreEtag: true,
    ));
  }

  Future<void> _setLightTheme(bool isLight) async {
    final nextMode = isLight ? 'light' : 'dark';
    widget.onThemeModeChanged?.call(
      isLight ? ThemeMode.light : ThemeMode.dark,
    );
    final nextState = _appState.copyWith(themeMode: nextMode);
    setState(() => _appState = nextState);
    await _vault.saveState(nextState);
  }

  Future<void> _setShowMiniProgressWhenHidden(bool value) async {
    final nextState = _appState.copyWith(showMiniProgressWhenHidden: value);
    setState(() => _appState = nextState);
    await _vault.saveState(nextState);
  }

  Future<void> _setPreferredSubtitleLang(String lang) async {
    final nextState = _appState.copyWith(preferredSubtitleLang: lang);
    setState(() => _appState = nextState);
    await _vault.saveState(nextState);
  }

  Future<void> _setPreferredAudioLang(String lang) async {
    final nextState = _appState.copyWith(preferredAudioLang: lang);
    setState(() => _appState = nextState);
    await _vault.saveState(nextState);
  }

  Future<void> _setSubtitleScale(double scale) async {
    final nextState = _appState.copyWith(subtitleScale: scale);
    setState(() => _appState = nextState);
    await _vault.saveState(nextState);
  }

  Future<void> _setHwdecMode(String mode) async {
    final nextState = _appState.copyWith(hwdecMode: mode);
    setState(() => _appState = nextState);
    await _vault.saveState(nextState);
  }

  Future<void> _clearCachesOnly() async {
    await PosterCache.clearAll();
    await HistoryThumbCache.clearAll();
    await MusicTagCache.clearAll();
    await MusicAudioCache.clearAll();
    PaintingBinding.instance.imageCache.clear();
    PaintingBinding.instance.imageCache.clearLiveImages();
    if (mounted) {
      setState(() => _thumbVersion++);
    }
  }

  Future<void> _setAutoPlayNextEpisode(bool value) async {
    final nextState = _appState.copyWith(autoPlayNextEpisode: value);
    setState(() => _appState = nextState);
    await _vault.saveState(nextState);
  }

  Future<void> _updateConnection(
    OpenListSource? next, {
    bool syncCatalog = true,
  }) async {
    final nextState = next == null
        ? _appState.copyWith(clearConnection: true)
        : _appState.copyWith(connection: next);
    await _vault.saveState(nextState);
    if (!mounted) return;
    _musicController?.updateConnection(
      proxy: widget.proxy,
      source: next,
      onTokenRefreshed: _onTokenRefreshed,
    );
    setState(() => _appState = nextState);
    if (next != null && syncCatalog) {
      unawaited(_syncCatalogInBackground(connectionOverride: next));
    }
  }

  /// 一键登录保存并等待海报墙自动发现/同步完成，供设置页极简「登录并保存」按钮直接展示结果。
  Future<CatalogSyncResult> _saveConnectionAndSync(OpenListSource next) async {
    await _updateConnection(next, syncCatalog: false);
    return _syncCatalogInBackground(
      connectionOverride: next,
      forceIgnoreEtag: true,
    );
  }

  Future<void> _onMusicRootChanged(String rootPath) async {
    final normalized = rootPath.trim().isEmpty
        ? LocalAppState.defaultMusicRootPath
        : LocalAppState.normalizePath(rootPath);
    final nextState = _appState.copyWith(musicRootPath: normalized);
    await _vault.saveState(nextState);
    if (!mounted) return;
    _musicService.clearCoverUrlCache();
    setState(() => _appState = nextState);
  }

  Future<void> _onMusicAudioCacheLimitChanged(int limitMb) async {
    final nextState = _appState.copyWith(musicAudioCacheLimitMb: limitMb);
    await _vault.saveState(nextState);
    if (!mounted) return;
    _musicController?.updateAudioCacheLimitMb(limitMb);
    setState(() => _appState = nextState);
  }

  ({ProxyBridge proxy, OpenListSource conn})? _validateMusicReady() {
    final proxy = widget.proxy;
    if (proxy == null || !proxy.isStarted) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            '本地分片代理未就绪: ${widget.proxyInitError ?? "core_proxy.dll 未加载"}',
          ),
        ),
      );
      return null;
    }
    final conn = _appState.connection;
    if (conn == null || conn.baseUrl.trim().isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('尚未配置 OpenList 服务连接，请先前往设置。')),
      );
      return null;
    }
    return (proxy: proxy, conn: conn);
  }

  Future<void> _setPlayerVolume(double volume) async {
    final clamped = volume.clamp(0.0, 100.0).toDouble();
    final nextState = _appState.copyWith(playerVolume: clamped);
    _appState = nextState;
    await _vault.saveState(nextState);
  }

  Future<void> _setMusicVolume(double volume) async {
    final clamped = volume.clamp(0.0, 100.0).toDouble();
    final nextState = _appState.copyWith(musicVolume: clamped);
    _appState = nextState;
    await _vault.saveState(nextState);
  }

  MusicPlayMode _parseMusicPlayMode(String raw) => switch (raw) {
        'repeatOne' => MusicPlayMode.repeatOne,
        'shuffle' => MusicPlayMode.shuffle,
        _ => MusicPlayMode.sequence,
      };

  Future<void> _setMusicPlayMode(MusicPlayMode mode) async {
    final nextState = _appState.copyWith(musicPlayMode: mode.name);
    _appState = nextState;
    await _vault.saveState(nextState);
  }

  AudioPlayerController _ensureMusicController(
    ProxyBridge proxy,
    OpenListSource conn,
  ) {
    final existing = _musicController;
    if (existing != null) {
      existing.updateConnection(
        proxy: proxy,
        source: conn,
        onTokenRefreshed: _onTokenRefreshed,
      );
      existing.updateAudioCacheLimitMb(_appState.musicAudioCacheLimitMb);
      existing.updateLikedMusicPaths(_appState.likedMusicPaths);
      return existing;
    }
    final created = AudioPlayerController(
      proxy: proxy,
      source: conn,
      api: _api,
      onTokenRefreshed: _onTokenRefreshed,
      musicAudioCacheLimitMb: _appState.musicAudioCacheLimitMb,
      likedMusicPaths: _appState.likedMusicPaths,
      initialVolume: _appState.musicVolume,
      initialPlayMode: _parseMusicPlayMode(_appState.musicPlayMode),
      onVolumeChanged: (v) => unawaited(_setMusicVolume(v)),
      onPlayModeChanged: (m) => unawaited(_setMusicPlayMode(m)),
    );
    _musicController = created;
    return created;
  }

  /// 在「音乐」页点歌时调用：直接无缝切歌播放，保持留在选歌页（不强制弹全屏）。
  void _playMusicInBackground(List<MusicTrack> queue, int startIndex) {
    if (queue.isEmpty) return;
    final ready = _validateMusicReady();
    if (ready == null) return;
    final isNewController = _musicController == null;
    final controller = _ensureMusicController(ready.proxy, ready.conn);
    if (isNewController) {
      setState(() {});
    }
    unawaited(
      controller.playQueue(
        queue,
        startIndex: startIndex.clamp(0, queue.length - 1),
      ),
    );
  }

  /// 在「文件」页点音频时调用：直接起播并自动展开全幅沉浸式音乐详情页。
  void _playMusicFromBrowser(List<MusicTrack> queue, int startIndex) {
    if (queue.isEmpty) return;
    final ready = _validateMusicReady();
    if (ready == null) return;
    final controller = _ensureMusicController(ready.proxy, ready.conn);
    setState(() => _musicSheetExpanded = true);
    unawaited(
      controller.playQueue(
        queue,
        startIndex: startIndex.clamp(0, queue.length - 1),
      ),
    );
  }

  /// 展开全幅沉浸式音乐详情页。
  void _openMusicPlayerSheet() {
    if (_musicController?.hasActiveTrack != true) return;
    setState(() => _musicSheetExpanded = true);
  }

  /// 收起全幅沉浸式音乐详情页（不停止播放）。
  void _collapseMusicPlayerSheet() {
    if (!_musicSheetExpanded) return;
    setState(() => _musicSheetExpanded = false);
  }

  /// 停止播放、收起详情页并隐藏音乐页底部条。
  void _stopAndCloseMusic() {
    _musicController?.stopAndClose();
    setState(() => _musicSheetExpanded = false);
  }

  Future<void> _toggleLikedMusic(String filePath) async {
    final nextState = _appState.toggleLikedMusic(filePath);
    await _vault.saveState(nextState);
    if (!mounted) return;
    _musicController?.updateLikedMusicPaths(nextState.likedMusicPaths);
    setState(() => _appState = nextState);
  }

  Future<void> _onTokenRefreshed(String token) async {
    final conn = _appState.connection;
    if (conn == null) return;
    await _updateConnection(conn.copyWith(token: token), syncCatalog: false);
  }

  Future<void> _toggleFavorite(FavoriteEntry fav) async {
    final normPath = LocalAppState.normalizePath(fav.path);
    final normalizedFav = FavoriteEntry(
      path: normPath,
      name: fav.name,
      isDir: fav.isDir,
      addedAtEpochMs: fav.addedAtEpochMs,
    );
    final exists = _appState.favorites
        .any((f) => LocalAppState.normalizePath(f.path) == normPath);
    final matchedAnimeMovies = exists
        ? _catalog.items
            .where(
              (item) =>
                  item.isSingleVideo &&
                  item.mediaType == 'anime' &&
                  item.matchesFavorite(normalizedFav),
            )
            .toList()
        : const <CatalogItem>[];
    final nextFavs = exists
        ? _appState.favorites.where((f) {
            if (LocalAppState.normalizePath(f.path) == normPath) return false;
            return !matchedAnimeMovies.any((item) => item.matchesFavorite(f));
          }).toList()
        : [normalizedFav, ..._appState.favorites];
    final nextState = _appState.copyWith(favorites: nextFavs);
    await _vault.saveState(nextState);
    if (mounted) setState(() => _appState = nextState);
  }

  Future<void> _toggleCatalogFavorite(CatalogItem item) async {
    final favPath = item.favoritePath;
    if (favPath == null) return;
    final exists = _appState.favorites.any(item.matchesFavorite);
    final nextFavs = exists
        ? _appState.favorites.where((f) => !item.matchesFavorite(f)).toList()
        : [
            FavoriteEntry(
              path: LocalAppState.normalizePath(favPath),
              name: item.title,
              isDir: item.favoriteIsDir,
              addedAtEpochMs: DateTime.now().millisecondsSinceEpoch,
            ),
            ..._appState.favorites,
          ];
    final nextState = _appState.copyWith(favorites: nextFavs);
    await _vault.saveState(nextState);
    if (mounted) setState(() => _appState = nextState);
  }

  Future<void> _saveProgress(PlaybackProgress prog) async {
    final normPath = LocalAppState.progressKey(prog.filePath);
    final normalized = PlaybackProgress(
      filePath: normPath,
      positionMs: prog.positionMs,
      durationMs: prog.durationMs,
      updatedAtEpochMs: prog.updatedAtEpochMs,
    );
    final nextMap = Map<String, PlaybackProgress>.from(_appState.progressMap)
      ..[normPath] = normalized;
    final nextState = _appState.copyWith(progressMap: nextMap);
    await _vault.saveState(nextState);
    if (mounted) setState(() => _appState = nextState);
  }

  Future<void> _removeHistoryEntry(String key, String filePath) async {
    final nextMap = Map<String, PlaybackProgress>.from(_appState.progressMap)
      ..remove(key);
    final nextState = _appState.copyWith(progressMap: nextMap);
    await _vault.saveState(nextState);
    unawaited(HistoryThumbCache.deleteThumb(filePath));
    if (mounted) setState(() => _appState = nextState);
  }

  Future<void> _clearAllHistory() async {
    final nextState = _appState.copyWith(progressMap: const {});
    await _vault.saveState(nextState);
    unawaited(HistoryThumbCache.clearAll());
    if (mounted) setState(() => _appState = nextState);
  }

  Future<void> _resetAllLocalData() async {
    // 1. 停止并释放正在播放的音乐，收起所有覆盖层
    _stopAndCloseMusic();
    _musicController?.dispose();
    _musicController = null;
    _musicService.clearCoverUrlCache();
    if (mounted && (_detailItem != null || _musicSheetExpanded)) {
      setState(() {
        _detailItem = null;
        _musicSheetExpanded = false;
      });
    }

    // 2. 依次清空本地加密库与全部缓存目录/内存索引
    await _vault.clearAll();
    await _catalogService.clearAll();
    await PosterCache.clearAll();
    await HistoryThumbCache.clearAll();
    await MusicTagCache.clearAll();
    await MusicAudioCache.clearAll();
    PaintingBinding.instance.imageCache.clear();
    PaintingBinding.instance.imageCache.clearLiveImages();

    // 3. 完全重置内存状态并切回初始设置页
    if (!mounted) return;
    _searchCtrl.clear();
    widget.onThemeModeChanged?.call(ThemeMode.dark);
    setState(() {
      _appState = const LocalAppState();
      _catalog = RwCatalog.empty;
      _catalogSourceKind = CatalogSourceKind.none;
      _activeCatalogUrl = '';
      _catalogSyncedAt = null;
      _catalogSyncing = false;
      _silentCatalogInFlight = false;
      _detailItem = null;
      _musicSheetExpanded = false;
      _searchQuery = '';
      _browserNavPath = '/';
      _browserNavSignal++;
      _browserRefreshSignal++;
      _musicRefreshSignal++;
      _thumbVersion++;
      _settingsResetVersion++;
      _activeTab = DesktopNavTab.settings;
    });
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(content: Text('已清除全部本地数据并还原初始状态')),
    );
  }

  Future<void> _saveSubtitlePref(
    String filePath,
    SeriesSubtitlePref pref,
  ) async {
    final key = LocalAppState.seriesKey(filePath);
    final nextPrefs =
        Map<String, SeriesSubtitlePref>.from(_appState.seriesSubtitlePrefs)
          ..[key] = pref;
    final nextState = _appState.copyWith(seriesSubtitlePrefs: nextPrefs);
    await _vault.saveState(nextState);
    if (mounted) setState(() => _appState = nextState);
  }

  Future<void> _openPlayer(
    OpenListSource conn,
    String filePath,
    OpenListEntry entry,
    List<OpenListEntry> siblingSubtitles,
    List<OpenListEntry> siblingVideos, {
    List<PlayerEpisodeItem>? episodeItems,
  }) async {
    final proxy = widget.proxy;
    if (proxy == null || !proxy.isStarted) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            '本地分片代理未就绪: ${widget.proxyInitError ?? "core_proxy.dll 未加载"}',
          ),
        ),
      );
      return;
    }
    final normPath = LocalAppState.normalizePath(filePath);
    final prog = _appState.progressMap[LocalAppState.progressKey(normPath)];
    final subtitlePref =
        _appState.seriesSubtitlePrefs[LocalAppState.seriesKey(normPath)];
    final thumbPath = await HistoryThumbCache.resolvePath(normPath);
    final evictPaths = <String>{thumbPath};
    if (!mounted) return;

    // 进入视频播放页前自动暂停正在播放的音乐并收起详情页，保证影音不串音
    if (_musicController?.isPlaying == true) {
      _musicController!.pause();
    }
    if (_musicSheetExpanded) {
      setState(() => _musicSheetExpanded = false);
    }

    _isInPlayerPage = true;
    try {
      await Navigator.of(context).push(
        MaterialPageRoute<void>(
          builder: (_) => DesktopPlayerPage(
            proxy: proxy,
            api: _api,
            source: conn,
            filePath: normPath,
            entry: entry,
            siblingSubtitles: siblingSubtitles,
            siblingVideos: siblingVideos,
            episodeItems: episodeItems,
            thumbPath: thumbPath,
            resolveThumbPath: (path) async {
              final p = await HistoryThumbCache.resolvePath(path);
              evictPaths.add(p);
              return p;
            },
            loadSiblingSubtitles: (dirPath) async {
              final res = await _api.listDir(source: conn, path: dirPath);
              if (res.refreshedToken != null && res.refreshedToken!.isNotEmpty) {
                await _onTokenRefreshed(res.refreshedToken!);
              }
              return res.entries.where((e) => e.isSubtitle).toList();
            },
            initialProgress: prog,
            initialProgressMap: _appState.progressMap,
            initialSubtitlePref: subtitlePref,
            initialVolume: _appState.playerVolume,
            onVolumeChanged: (v) => unawaited(_setPlayerVolume(v)),
            showMiniProgressWhenHidden: _appState.showMiniProgressWhenHidden,
            preferredSubtitleLang: _appState.preferredSubtitleLang,
            preferredAudioLang: _appState.preferredAudioLang,
            subtitleScale: _appState.subtitleScale,
            hwdecMode: _appState.hwdecMode,
            autoPlayNextEpisode: _appState.autoPlayNextEpisode,
            onSaveProgress: _saveProgress,
            onSaveSubtitlePref: (path, pref) => _saveSubtitlePref(path, pref),
          ),
        ),
      );
    } finally {
      _isInPlayerPage = false;
    }

    // 退出播放后主动失效本次播放过的所有文件缩略图缓存并递增版本号，使历史页立即显示最新截帧
    for (final p in evictPaths) {
      try {
        await FileImage(File(p)).evict();
      } catch (_) {}
    }
    unawaited(HistoryThumbCache.pruneIfNeeded());
    if (mounted) {
      setState(() => _thumbVersion++);
    }
  }

  /// 从历史记录或收藏视频直接解析同目录字幕并起播（带防重入锁）。
  Future<void> _playByPath(String filePath) async {
    if (_openingMedia) return;
    final conn = _appState.connection;
    if (conn == null || conn.baseUrl.trim().isEmpty) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('尚未配置 OpenList 服务连接，请先前往设置。')),
      );
      return;
    }

    _openingMedia = true;
    try {
      final normPath = LocalAppState.normalizePath(filePath);
      final fileName = MediaUtils.fileNameFromPath(normPath);
      final parentDir = MediaUtils.parentPath(normPath);
      var entry = OpenListEntry(
        name: fileName,
        size: 0,
        isDir: false,
        modified: '',
        type: 0,
      );
      var siblingSubs = <OpenListEntry>[];
      var siblingVideos = <OpenListEntry>[];

      try {
        final res = await _api.listDir(source: conn, path: parentDir);
        if (res.refreshedToken != null && res.refreshedToken!.isNotEmpty) {
          await _onTokenRefreshed(res.refreshedToken!);
        }
        final found = res.entries.where((e) => e.name == fileName).firstOrNull;
        if (found != null) entry = found;
        siblingSubs = res.entries.where((e) => e.isSubtitle).toList();
        siblingVideos = MediaUtils.sortVideosNaturally(res.entries);
      } catch (_) {
        // 拉取父目录失败时仍尝试用原始路径直接交给代理续播
      }

      if (!mounted) return;
      await _openPlayer(conn, normPath, entry, siblingSubs, siblingVideos);
    } finally {
      _openingMedia = false;
    }
  }

  Future<void> _openFavorite(FavoriteEntry fav) async {
    final conn = _appState.connection;
    if (conn == null || conn.baseUrl.trim().isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('尚未配置 OpenList 服务连接')),
      );
      return;
    }
    if (fav.isDir) {
      setState(() {
        _browserNavPath = LocalAppState.normalizePath(fav.path);
        _browserNavSignal++;
        _activeTab = DesktopNavTab.files;
      });
    } else {
      await _playByPath(fav.path);
    }
  }

  Future<void> _playCatalogEpisode(
    CatalogItem item,
    CatalogSeason season,
    CatalogEpisode episode,
  ) async {
    if (_openingMedia) return;
    final conn = _appState.connection;
    if (conn == null || conn.baseUrl.trim().isEmpty) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('尚未配置 OpenList 服务连接，请先前往设置。')),
      );
      return;
    }

    _openingMedia = true;
    try {
      final normPath = episode.normalizedPath;
      final fileName = episode.fileName.isNotEmpty
          ? episode.fileName
          : MediaUtils.fileNameFromPath(normPath);
      final parentDir = MediaUtils.parentPath(normPath);
      var entry = episode.toOpenListEntry();
      var siblingSubs = <OpenListEntry>[];

      // 直接沿用详情页已按 episodeNumber 排序的剧集列表，保留真实 filePath 与集号，严禁降级重排
      final episodeItems = season.episodes
          .map(
            (e) => PlayerEpisodeItem.fromCatalogEpisode(
              e,
              seasonNumber: season.seasonNumber,
            ),
          )
          .toList();
      final seasonVideos =
          episodeItems.map((e) => e.toOpenListEntry()).toList();

      try {
        final res = await _api.listDir(source: conn, path: parentDir);
        if (res.refreshedToken != null && res.refreshedToken!.isNotEmpty) {
          await _onTokenRefreshed(res.refreshedToken!);
        }
        final found = res.entries.where((e) => e.name == fileName).firstOrNull;
        if (found != null) entry = found;
        siblingSubs = res.entries.where((e) => e.isSubtitle).toList();
        if (episodeItems.isEmpty) {
          final fallbackVideos = MediaUtils.sortVideosNaturally(res.entries);
          seasonVideos.addAll(fallbackVideos);
          episodeItems.addAll(
            fallbackVideos.map(
              (v) => PlayerEpisodeItem.fromOpenListEntry(v, dirPath: parentDir),
            ),
          );
        }
      } catch (_) {
        // 拉取父目录失败时仍使用索引中的剧集条目直接起播
      }

      if (!mounted) return;
      await _openPlayer(
        conn,
        normPath,
        entry,
        siblingSubs,
        seasonVideos,
        episodeItems: episodeItems,
      );
    } finally {
      _openingMedia = false;
    }
  }

  Future<void> _quickPlayCatalogItem(CatalogItem item) async {
    if (item.isMovie) {
      final fp = item.filePath;
      if (fp == null || fp.isEmpty) {
        setState(() => _detailItem = item);
        return;
      }
      await _playByPath(fp);
      return;
    }
    final resume = RwCatalog.matchResumeForItem(item, _appState.progressMap);
    if (resume?.season != null && resume?.episode != null) {
      await _playCatalogEpisode(item, resume!.season!, resume.episode!);
      return;
    }
    for (final s in item.seasons) {
      if (s.episodes.isNotEmpty) {
        await _playCatalogEpisode(item, s, s.episodes.first);
        return;
      }
    }
    if (item.filePath != null && item.filePath!.isNotEmpty) {
      await _playByPath(item.filePath!);
    } else {
      setState(() => _detailItem = item);
    }
  }

  void _triggerGlobalRefresh() {
    setState(() {
      if (_activeTab == DesktopNavTab.files) {
        _browserRefreshSignal++;
      }
      _musicRefreshSignal++;
    });
    unawaited(_syncCatalogInBackground());
    if (_activeTab != DesktopNavTab.files && _activeTab != DesktopNavTab.music) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text('正在同步海报墙索引'),
          duration: Duration(seconds: 1),
        ),
      );
    }
  }

  @override
  void dispose() {
    _catalogAutoSyncTimer?.cancel();
    _musicController?.dispose();
    _musicController = null;
    _searchCtrl.dispose();
    _catalogService.dispose();
    _api.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;

    if (!_loaded) {
      return Scaffold(
        backgroundColor: t.background,
        body: Center(
          child: CircularProgressIndicator(
            strokeWidth: 2.5,
            valueColor: AlwaysStoppedAnimation<Color>(t.primary),
          ),
        ),
      );
    }

    final hasConn = _appState.hasConnection;
    final activeUrl = _activeCatalogUrl.trim();
    final configuredUrl = _appState.catalogUrl.trim();
    final catalogOriginUri = _catalog.catalogUri ??
        (activeUrl.isNotEmpty
            ? Uri.tryParse(activeUrl)
            : (configuredUrl.isNotEmpty ? Uri.tryParse(configuredUrl) : null));
    final effectiveCatalogToken = _appState.catalogToken.trim().isNotEmpty
        ? _appState.catalogToken.trim()
        : (_appState.connection?.token?.trim() ?? '');
    void clearSearch() {
      _searchCtrl.clear();
      setState(() => _searchQuery = '');
    }
    final views = <Widget>[
      LibraryWallPage(
        mediaType: 'movie',
        catalog: _catalog,
        progressMap: _appState.progressMap,
        globalSearchQuery: _searchQuery,
        catalogToken: effectiveCatalogToken,
        catalogOriginUri: catalogOriginUri,
        hasConnection: hasConn,
        isSyncing: _catalogSyncing,
        onOpenDetail: (item) => setState(() => _detailItem = item),
        onQuickPlay: _quickPlayCatalogItem,
        onClearSearch: clearSearch,
        onGoFiles: () => setState(() => _activeTab = DesktopNavTab.files),
        onGoSettings: () => setState(() => _activeTab = DesktopNavTab.settings),
      ),
      LibraryWallPage(
        mediaType: 'series',
        catalog: _catalog,
        progressMap: _appState.progressMap,
        globalSearchQuery: _searchQuery,
        catalogToken: effectiveCatalogToken,
        catalogOriginUri: catalogOriginUri,
        hasConnection: hasConn,
        isSyncing: _catalogSyncing,
        onOpenDetail: (item) => setState(() => _detailItem = item),
        onQuickPlay: _quickPlayCatalogItem,
        onClearSearch: clearSearch,
        onGoFiles: () => setState(() => _activeTab = DesktopNavTab.files),
        onGoSettings: () => setState(() => _activeTab = DesktopNavTab.settings),
      ),
      LibraryWallPage(
        mediaType: 'anime',
        catalog: _catalog,
        progressMap: _appState.progressMap,
        globalSearchQuery: _searchQuery,
        catalogToken: effectiveCatalogToken,
        catalogOriginUri: catalogOriginUri,
        hasConnection: hasConn,
        isSyncing: _catalogSyncing,
        onOpenDetail: (item) => setState(() => _detailItem = item),
        onQuickPlay: _quickPlayCatalogItem,
        onClearSearch: clearSearch,
        onGoFiles: () => setState(() => _activeTab = DesktopNavTab.files),
        onGoSettings: () => setState(() => _activeTab = DesktopNavTab.settings),
      ),
      MusicPage(
        connection: _appState.connection,
        proxy: widget.proxy,
        musicRootPath: _appState.musicRootPath,
        likedMusicPaths: _appState.likedMusicPaths,
        globalSearchQuery: _searchQuery,
        refreshSignal: _musicRefreshSignal,
        tabActivatedSignal: _musicTabActivatedSignal,
        musicService: _musicService,
        musicController: _musicController,
        onPlayTracks: _playMusicInBackground,
        onOpenMusicSheet: _openMusicPlayerSheet,
        onStopAndCloseMusic: _stopAndCloseMusic,
        onToggleLike: (path) => unawaited(_toggleLikedMusic(path)),
        onTokenRefreshed: _onTokenRefreshed,
        onGoSettings: () => setState(() => _activeTab = DesktopNavTab.settings),
      ),
      FavoritesPage(
        favorites: _appState.favorites,
        catalog: _catalog,
        progressMap: _appState.progressMap,
        globalSearchQuery: _searchQuery,
        catalogToken: effectiveCatalogToken,
        catalogOriginUri: catalogOriginUri,
        onOpenDetail: (item) => setState(() => _detailItem = item),
        onOpenFavorite: _openFavorite,
        onToggleFavorite: _toggleFavorite,
        onGoFiles: () => setState(() => _activeTab = DesktopNavTab.files),
      ),
      HistoryPage(
        progressMap: _appState.progressMap,
        globalSearchQuery: _searchQuery,
        thumbVersion: _thumbVersion,
        onResume: (p) => _playByPath(p.filePath),
        onRemove: _removeHistoryEntry,
        onClearAll: _clearAllHistory,
        onGoFiles: () => setState(() => _activeTab = DesktopNavTab.files),
      ),
      BrowserPage(
        connection: _appState.connection,
        favorites: _appState.favorites,
        progressMap: _appState.progressMap,
        api: _api,
        globalSearchQuery: _searchQuery,
        refreshSignal: _browserRefreshSignal,
        navigateSignal: _browserNavSignal,
        navigatePath: _browserNavPath,
        onTokenRefreshed: _onTokenRefreshed,
        onToggleFavorite: _toggleFavorite,
        onGoSettings: () => setState(() => _activeTab = DesktopNavTab.settings),
        onPlayFile: _openPlayer,
        onPlayAudioTracks: _playMusicFromBrowser,
      ),
      SettingsPage(
        key: ValueKey<int>(_settingsResetVersion),
        isLightTheme: _appState.isLightTheme,
        onToggleTheme: _setLightTheme,
        showMiniProgressWhenHidden: _appState.showMiniProgressWhenHidden,
        onShowMiniProgressChanged: _setShowMiniProgressWhenHidden,
        preferredSubtitleLang: _appState.preferredSubtitleLang,
        onPreferredSubtitleLangChanged: _setPreferredSubtitleLang,
        preferredAudioLang: _appState.preferredAudioLang,
        onPreferredAudioLangChanged: _setPreferredAudioLang,
        subtitleScale: _appState.subtitleScale,
        onSubtitleScaleChanged: _setSubtitleScale,
        hwdecMode: _appState.hwdecMode,
        onHwdecModeChanged: _setHwdecMode,
        autoPlayNextEpisode: _appState.autoPlayNextEpisode,
        onAutoPlayNextEpisodeChanged: _setAutoPlayNextEpisode,
        connection: _appState.connection,
        catalogUrl: _appState.catalogUrl,
        catalogToken: _appState.catalogToken,
        catalogItemCount: _catalog.items.length,
        catalogSyncedAt: _catalogSyncedAt,
        catalogSourceKind: _catalogSourceKind,
        catalogSyncing: _catalogSyncing,
        onCatalogConfigChanged: _onCatalogConfigChanged,
        onTestAndSyncCatalog: _onTestAndSyncCatalog,
        musicRootPath: _appState.musicRootPath,
        onMusicRootChanged: _onMusicRootChanged,
        musicAudioCacheLimitMb: _appState.musicAudioCacheLimitMb,
        onMusicAudioCacheLimitChanged: _onMusicAudioCacheLimitChanged,
        onClearCaches: _clearCachesOnly,
        api: _api,
        proxy: widget.proxy,
        proxyInitError: widget.proxyInitError,
        onConnectionChanged: _updateConnection,
        onSaveConnectionAndSync: _saveConnectionAndSync,
        onImportFull: _onImportFullBundle,
        onResetAllLocalData: _resetAllLocalData,
      ),
    ];

    return Scaffold(
      backgroundColor: t.background,
      body: Stack(
        fit: StackFit.expand,
        children: [
          Column(
            children: [
              if (widget.proxyInitError != null)
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
                  color: t.error.withValues(alpha: 0.16),
                  child: Row(
                    children: [
                      Icon(Icons.warning_amber_rounded, size: 17, color: t.error),
                      const SizedBox(width: 8),
                      Expanded(
                        child: Text(
                          '本地代理初始化失败: ${widget.proxyInitError}',
                          style: RwTypography.bodySm(t.error),
                        ),
                      ),
                    ],
                  ),
                ),
              Expanded(
                child: Row(
                  children: [
                    // 固定 220px 左侧磨砂玻璃侧边栏（零硬实线分割）
                    _Sidebar(
                      activeTab: _activeTab,
                      isLightTheme: _appState.isLightTheme,
                      searchCtrl: _searchCtrl,
                      onToggleTheme: () => _setLightTheme(!_appState.isLightTheme),
                      onSearchChanged: (v) => setState(() => _searchQuery = v),
                      onClearSearch: () {
                        _searchCtrl.clear();
                        setState(() => _searchQuery = '');
                      },
                      onSelectTab: (tab) => setState(() {
                        final enteringMusic =
                            _activeTab != DesktopNavTab.music &&
                                tab == DesktopNavTab.music;
                        _activeTab = tab;
                        _detailItem = null;
                        if (enteringMusic) {
                          _musicTabActivatedSignal++;
                        }
                      }),
                      onRefresh: _triggerGlobalRefresh,
                    ),
                    // 右侧一体化无边框拖拽顶栏 + 滚动主舞台（IndexedStack 保持视图状态）
                    Expanded(
                      child: Column(
                        children: [
                          if (Platform.isWindows ||
                              Platform.isMacOS ||
                              Platform.isLinux)
                            const SizedBox(
                              height: 36,
                              child: Row(
                                children: [
                                  Expanded(
                                    child: DragToMoveArea(
                                      child: SizedBox.expand(),
                                    ),
                                  ),
                                  WindowCaptionButtons(height: 36),
                                ],
                              ),
                            ),
                          Expanded(
                            child: Stack(
                              fit: StackFit.expand,
                              children: [
                                IndexedStack(
                                  index: _activeTab.index,
                                  children: views,
                                ),
                                if (_detailItem != null)
                                  ColoredBox(
                                    color: t.background,
                                    child: MediaDetailPage(
                                      item: _detailItem!,
                                      catalog: _catalog,
                                      progressMap: _appState.progressMap,
                                      favorites: _appState.favorites,
                                      catalogToken: effectiveCatalogToken,
                                      catalogOriginUri: catalogOriginUri,
                                      onBack: () =>
                                          setState(() => _detailItem = null),
                                      onToggleFavorite: () => unawaited(
                                        _toggleCatalogFavorite(_detailItem!),
                                      ),
                                      onPlayMovie: () =>
                                          _quickPlayCatalogItem(_detailItem!),
                                      onPlayEpisode: (season, episode) =>
                                          _playCatalogEpisode(
                                        _detailItem!,
                                        season,
                                        episode,
                                      ),
                                      onOpenFolder: (dirPath) {
                                        setState(() {
                                          _detailItem = null;
                                          _browserNavPath =
                                              LocalAppState.normalizePath(dirPath);
                                          _browserNavSignal++;
                                          _activeTab = DesktopNavTab.files;
                                        });
                                      },
                                    ),
                                  ),
                              ],
                            ),
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
          // 网易云风格全幅沉浸式音乐详情页（覆盖侧边栏与顶栏，平滑上下滑入/滑出）
          if (_musicController != null)
            Positioned.fill(
              child: IgnorePointer(
                ignoring: !_musicSheetExpanded,
                child: ExcludeFocus(
                  excluding: !_musicSheetExpanded,
                  child: AnimatedSlide(
                    offset:
                        _musicSheetExpanded ? Offset.zero : const Offset(0, 1),
                    duration: const Duration(milliseconds: 260),
                    curve: Curves.easeOutCubic,
                    child: AnimatedOpacity(
                      opacity: _musicSheetExpanded ? 1.0 : 0.0,
                      duration: const Duration(milliseconds: 260),
                      curve: Curves.easeOutCubic,
                      child: TickerMode(
                        enabled: _musicSheetExpanded,
                        child: DesktopMusicPlayerPage(
                          controller: _musicController!,
                          musicService: _musicService,
                          source: _appState.connection,
                          likedMusicPaths: _appState.likedMusicPaths,
                          isExpanded: _musicSheetExpanded,
                          onCollapse: _collapseMusicPlayerSheet,
                          onToggleLike: (path) =>
                              unawaited(_toggleLikedMusic(path)),
                          onTokenRefreshed: _onTokenRefreshed,
                        ),
                      ),
                    ),
                  ),
                ),
              ),
            ),
        ],
      ),
    );
  }
}

class _Sidebar extends StatelessWidget {
  final DesktopNavTab activeTab;
  final bool isLightTheme;
  final TextEditingController searchCtrl;
  final VoidCallback onToggleTheme;
  final ValueChanged<String> onSearchChanged;
  final VoidCallback onClearSearch;
  final ValueChanged<DesktopNavTab> onSelectTab;
  final VoidCallback onRefresh;

  const _Sidebar({
    required this.activeTab,
    required this.isLightTheme,
    required this.searchCtrl,
    required this.onToggleTheme,
    required this.onSearchChanged,
    required this.onClearSearch,
    required this.onSelectTab,
    required this.onRefresh,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;

    return SizedBox(
      width: RwSpacing.sidebarWidth,
      child: ClipRect(
        child: BackdropFilter(
          filter: ImageFilter.blur(sigmaX: 28, sigmaY: 28),
          child: Container(
            padding: const EdgeInsets.symmetric(
              horizontal: RwSpacing.md,
              vertical: RwSpacing.lg,
            ),
            decoration: BoxDecoration(
              color: t.sidebarBg,
              border: Border(
                right: BorderSide(color: t.rimBorder),
              ),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                // 顶部 Logo + 日/夜主题切换按钮
                Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 6),
                  child: Row(
                    children: [
                      Container(
                        width: 32,
                        height: 32,
                        decoration: BoxDecoration(
                          color: t.primary,
                          borderRadius: BorderRadius.circular(RwRadii.base),
                          boxShadow: [
                            BoxShadow(
                              color: t.primary.withValues(alpha: 0.28),
                              blurRadius: 10,
                              offset: const Offset(0, 3),
                            ),
                          ],
                        ),
                        child: Icon(
                          Icons.play_arrow_rounded,
                          size: 20,
                          color: t.onPrimary,
                        ),
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: DragToMoveArea(
                          child: Padding(
                            padding: const EdgeInsets.symmetric(vertical: 4),
                            child: Text(
                              'RW Player',
                              style: RwTypography.titleMd(t.onSurface).copyWith(
                                letterSpacing: -0.2,
                              ),
                            ),
                          ),
                        ),
                      ),
                      IconButton(
                        tooltip: isLightTheme ? '切换暗夜影院模式' : '切换日光磨砂模式',
                        onPressed: onToggleTheme,
                        iconSize: 17,
                        constraints: const BoxConstraints.tightFor(
                          width: 30,
                          height: 30,
                        ),
                        padding: EdgeInsets.zero,
                        hoverColor: t.hoverFill,
                        icon: Icon(
                          isLightTheme
                              ? Icons.dark_mode_outlined
                              : Icons.light_mode_outlined,
                          color: t.onSurfaceVariant,
                        ),
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: RwSpacing.lg),

                // 全局搜索胶囊框
                Container(
                  height: 36,
                  padding: const EdgeInsets.symmetric(horizontal: 12),
                  decoration: BoxDecoration(
                    color: t.isDark
                        ? t.surfaceContainerHigh.withValues(alpha: 0.65)
                        : t.surfaceContainerLowest.withValues(alpha: 0.8),
                    borderRadius: BorderRadius.circular(RwRadii.pill),
                    border: Border.all(color: t.rimBorderStrong),
                  ),
                  child: Row(
                    children: [
                      Icon(
                        Icons.search_rounded,
                        size: 17,
                        color: t.onSurfaceVariant,
                      ),
                      const SizedBox(width: 8),
                      Expanded(
                        child: TextField(
                          controller: searchCtrl,
                          onChanged: onSearchChanged,
                          style: RwTypography.bodySm(t.onSurface),
                          decoration: InputDecoration(
                            isDense: true,
                            filled: false,
                            border: InputBorder.none,
                            enabledBorder: InputBorder.none,
                            focusedBorder: InputBorder.none,
                            contentPadding: EdgeInsets.zero,
                            hintText: '搜索...',
                            hintStyle: RwTypography.bodySm(
                              t.onSurfaceVariant.withValues(alpha: 0.72),
                            ),
                          ),
                        ),
                      ),
                      if (searchCtrl.text.isNotEmpty)
                        GestureDetector(
                          onTap: onClearSearch,
                          child: Icon(
                            Icons.close_rounded,
                            size: 14,
                            color: t.onSurfaceVariant,
                          ),
                        ),
                    ],
                  ),
                ),
                const SizedBox(height: RwSpacing.lg),

                // 上区导航：电影 / 剧集 / 动漫 / 音乐
                _NavItem(
                  icon: Icons.movie_outlined,
                  selectedIcon: Icons.movie_rounded,
                  label: '电影',
                  selected: activeTab == DesktopNavTab.movies,
                  onTap: () => onSelectTab(DesktopNavTab.movies),
                ),
                const SizedBox(height: RwSpacing.xs),
                _NavItem(
                  icon: Icons.tv_outlined,
                  selectedIcon: Icons.tv_rounded,
                  label: '剧集',
                  selected: activeTab == DesktopNavTab.series,
                  onTap: () => onSelectTab(DesktopNavTab.series),
                ),
                const SizedBox(height: RwSpacing.xs),
                _NavItem(
                  icon: Icons.auto_awesome_outlined,
                  selectedIcon: Icons.auto_awesome_rounded,
                  label: '动漫',
                  selected: activeTab == DesktopNavTab.anime,
                  onTap: () => onSelectTab(DesktopNavTab.anime),
                ),
                const SizedBox(height: RwSpacing.xs),
                _NavItem(
                  icon: Icons.music_note_outlined,
                  selectedIcon: Icons.music_note_rounded,
                  label: '音乐',
                  selected: activeTab == DesktopNavTab.music,
                  onTap: () => onSelectTab(DesktopNavTab.music),
                ),

                // 以留白区分上下两组导航（严禁硬分割线）
                const SizedBox(height: RwSpacing.lg),

                // 下区导航：收藏 / 历史 / 文件
                _NavItem(
                  icon: Icons.favorite_border_rounded,
                  selectedIcon: Icons.favorite_rounded,
                  label: '收藏',
                  selected: activeTab == DesktopNavTab.favorites,
                  onTap: () => onSelectTab(DesktopNavTab.favorites),
                ),
                const SizedBox(height: RwSpacing.xs),
                _NavItem(
                  icon: Icons.history_rounded,
                  selectedIcon: Icons.history_rounded,
                  label: '历史',
                  selected: activeTab == DesktopNavTab.history,
                  onTap: () => onSelectTab(DesktopNavTab.history),
                ),
                const SizedBox(height: RwSpacing.xs),
                _NavItem(
                  icon: Icons.folder_outlined,
                  selectedIcon: Icons.folder_open_rounded,
                  label: '文件',
                  selected: activeTab == DesktopNavTab.files,
                  onTap: () => onSelectTab(DesktopNavTab.files),
                ),

                const Spacer(),

                // 底部：刷新 / 设置
                _NavItem(
                  icon: Icons.refresh_rounded,
                  selectedIcon: Icons.refresh_rounded,
                  label: '刷新',
                  selected: false,
                  onTap: onRefresh,
                ),
                const SizedBox(height: RwSpacing.xs),
                _NavItem(
                  icon: Icons.settings_outlined,
                  selectedIcon: Icons.settings_rounded,
                  label: '设置',
                  selected: activeTab == DesktopNavTab.settings,
                  onTap: () => onSelectTab(DesktopNavTab.settings),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

class _NavItem extends StatefulWidget {
  final IconData icon;
  final IconData selectedIcon;
  final String label;
  final bool selected;
  final VoidCallback onTap;

  const _NavItem({
    required this.icon,
    required this.selectedIcon,
    required this.label,
    required this.selected,
    required this.onTap,
  });

  @override
  State<_NavItem> createState() => _NavItemState();
}

class _NavItemState extends State<_NavItem> {
  bool _hovered = false;
  bool _pressed = false;

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final Color bg;
    if (widget.selected) {
      bg = t.isDark ? t.activeNavBg : Colors.white;
    } else if (_pressed) {
      bg = t.isDark ? const Color(0x18FFFFFF) : const Color(0x12191B23);
    } else if (_hovered) {
      bg = t.isDark ? const Color(0x0FFFFFFF) : const Color(0x0A191B23);
    } else {
      bg = Colors.transparent;
    }

    return MouseRegion(
      cursor: SystemMouseCursors.click,
      onEnter: (_) => setState(() => _hovered = true),
      onExit: (_) => setState(() {
        _hovered = false;
        _pressed = false;
      }),
      child: GestureDetector(
        behavior: HitTestBehavior.opaque,
        onTapDown: (_) => setState(() => _pressed = true),
        onTapUp: (_) => setState(() => _pressed = false),
        onTapCancel: () => setState(() => _pressed = false),
        onTap: widget.onTap,
        child: AnimatedContainer(
          duration: const Duration(milliseconds: 130),
          curve: Curves.easeOut,
          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 10),
          decoration: BoxDecoration(
            color: bg,
            borderRadius: BorderRadius.circular(RwRadii.md),
            boxShadow: widget.selected
                ? (t.isDark
                    ? [
                        BoxShadow(
                          color: Colors.black.withValues(alpha: 0.22),
                          blurRadius: 8,
                          offset: const Offset(0, 2),
                        ),
                      ]
                    : const [
                        BoxShadow(
                          color: Color(0x0C191B23),
                          blurRadius: 8,
                          offset: Offset(0, 2),
                        ),
                      ])
                : null,
          ),
          child: Row(
            children: [
              Icon(
                widget.selected ? widget.selectedIcon : widget.icon,
                size: 20,
                color: widget.selected
                    ? t.primary
                    : (_hovered ? t.onSurface : t.onSurfaceVariant),
              ),
              const SizedBox(width: 10),
              Text(
                widget.label,
                style: RwTypography.labelLg(
                  widget.selected || _hovered
                      ? t.onSurface
                      : t.onSurfaceVariant,
                  weight: widget.selected ? FontWeight.w600 : FontWeight.w500,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
