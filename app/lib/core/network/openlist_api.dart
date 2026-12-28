import 'dart:convert';
import 'dart:io';

import 'package:path_provider/path_provider.dart';

import '../../models/source_config.dart';
import '../security/crypto_store.dart';

class OpenListEntry {
  final String name;
  final int size;
  final bool isDir;
  final String modified;
  final int type;

  const OpenListEntry({
    required this.name,
    required this.size,
    required this.isDir,
    required this.modified,
    required this.type,
  });

  factory OpenListEntry.fromJson(Map<String, dynamic> json) {
    return OpenListEntry(
      name: (json['name'] as String?) ?? '',
      size: (json['size'] as num?)?.toInt() ?? 0,
      isDir: (json['is_dir'] as bool?) ?? false,
      modified: (json['modified'] as String?) ?? '',
      type: (json['type'] as num?)?.toInt() ?? 0,
    );
  }

  bool get isVideo {
    if (isDir) return false;
    final lower = name.toLowerCase();
    return lower.endsWith('.mkv') ||
        lower.endsWith('.mp4') ||
        lower.endsWith('.avi') ||
        lower.endsWith('.mov') ||
        lower.endsWith('.ts') ||
        lower.endsWith('.m2ts') ||
        lower.endsWith('.flv') ||
        lower.endsWith('.webm') ||
        lower.endsWith('.rmvb') ||
        lower.endsWith('.iso');
  }

  bool get isSubtitle {
    if (isDir) return false;
    final lower = name.toLowerCase();
    return lower.endsWith('.ass') ||
        lower.endsWith('.ssa') ||
        lower.endsWith('.srt') ||
        lower.endsWith('.vtt') ||
        lower.endsWith('.sub');
  }
}

class FavoriteEntry {
  final String path;
  final String name;
  final bool isDir;
  final int addedAtEpochMs;

  const FavoriteEntry({
    required this.path,
    required this.name,
    required this.isDir,
    required this.addedAtEpochMs,
  });

  Map<String, dynamic> toJson() => {
        'path': path,
        'name': name,
        'is_dir': isDir,
        'added_at_epoch_ms': addedAtEpochMs,
      };

  factory FavoriteEntry.fromJson(Map<String, dynamic> json) {
    final normPath = LocalAppState.normalizePath(
      (json['path'] as String?) ?? '/',
    );
    return FavoriteEntry(
      path: normPath,
      name: (json['name'] as String?) ?? '',
      isDir: (json['is_dir'] as bool?) ?? true,
      addedAtEpochMs: (json['added_at_epoch_ms'] as num?)?.toInt() ?? 0,
    );
  }
}

class LocalAppState {
  /// 单一 OpenList 服务连接配置（前端已移除“多数据源”概念）。
  final OpenListSource? connection;
  final List<FavoriteEntry> favorites;
  final Map<String, PlaybackProgress> progressMap;
  final Map<String, SeriesSubtitlePref> seriesSubtitlePrefs;
  /// `'dark'`（暗夜影院）或 `'light'`（日光磨砂）。
  final String themeMode;
  /// 控制栏隐藏时是否在底部保留 `2px` 极细贴边进度线（默认关闭）。
  final bool showMiniProgressWhenHidden;
  /// 字幕优先语言：`'zh'` | `'en'` | `'ja'` | `'auto'` | `'off'`（默认 `'zh'`）。
  final String preferredSubtitleLang;
  /// 音轨优先语言：`'auto'` | `'zh'` | `'en'` | `'ja'`（默认 `'auto'`，跟随片源）。
  final String preferredAudioLang;
  /// 字幕缩放倍率：`0.85` | `1.0` | `1.2` | `1.4`（默认 `1.0`）。
  final double subtitleScale;
  /// 硬件解码模式：`'auto'`（自动硬解）| `'copy'`（兼容硬解）| `'no'`（仅软解）。
  final String hwdecMode;
  /// 剧集播完后是否自动倒计时连播下一集（默认开启）。
  final bool autoPlayNextEpisode;
  /// 可选的海报墙索引 JSON 地址（`rw_catalog.json`）。
  final String catalogUrl;
  /// 可选的海报墙索引访问令牌（`Authorization: Bearer <token>`，随本地加密库持久化）。
  final String catalogToken;
  /// OpenList 音乐库根目录路径（默认 `'/音乐'`，空或旧状态缺失时自动回退）。
  final String musicRootPath;
  /// 本地「我喜欢的音乐」红心曲目列表（归一化 `filePath`，新红心置顶；不随连接导出携带）。
  final List<String> likedMusicPaths;
  /// 本地音频缓存上限（MB），默认 1024（1 GB）；`0` 表示关闭。不随连接导出携带。
  final int musicAudioCacheLimitMb;
  /// 视频播放器默认音量（0.0–100.0），默认 `100.0`。不随连接导出携带。
  final double playerVolume;
  /// 音乐播放器默认音量（0.0–100.0），默认 `85.0`。不随连接导出携带。
  final double musicVolume;
  /// 音乐播放器播放模式：`'sequence'` | `'repeatOne'` | `'shuffle'`。不随连接导出携带。
  final String musicPlayMode;

  static const String defaultMusicRootPath = '/音乐';
  static const int defaultMusicAudioCacheLimitMb = 1024;
  static const double defaultPlayerVolume = 100.0;
  static const double defaultMusicVolume = 85.0;
  static const String defaultMusicPlayMode = 'sequence';
  static const List<String> supportedMusicPlayModes = [
    'sequence',
    'repeatOne',
    'shuffle',
  ];
  static const List<int> supportedMusicAudioCacheLimitsMb = [
    0,
    512,
    1024,
    2048,
    4096,
  ];

  static const List<String> supportedSubtitleLangs = [
    'zh',
    'en',
    'ja',
    'auto',
    'off',
  ];

  static const String defaultPreferredAudioLang = 'auto';
  static const List<String> supportedAudioLangs = [
    'auto',
    'zh',
    'en',
    'ja',
  ];

  static const double defaultSubtitleScale = 1.0;
  static const List<double> supportedSubtitleScales = [
    0.85,
    1.0,
    1.2,
    1.4,
  ];

  static const String defaultHwdecMode = 'auto';
  static const List<String> supportedHwdecModes = [
    'auto',
    'copy',
    'no',
  ];

  const LocalAppState({
    this.connection,
    this.favorites = const [],
    this.progressMap = const {},
    this.seriesSubtitlePrefs = const {},
    this.themeMode = 'dark',
    this.showMiniProgressWhenHidden = false,
    this.preferredSubtitleLang = 'zh',
    this.preferredAudioLang = defaultPreferredAudioLang,
    this.subtitleScale = defaultSubtitleScale,
    this.hwdecMode = defaultHwdecMode,
    this.autoPlayNextEpisode = true,
    this.catalogUrl = '',
    this.catalogToken = '',
    this.musicRootPath = defaultMusicRootPath,
    this.likedMusicPaths = const [],
    this.musicAudioCacheLimitMb = defaultMusicAudioCacheLimitMb,
    this.playerVolume = defaultPlayerVolume,
    this.musicVolume = defaultMusicVolume,
    this.musicPlayMode = defaultMusicPlayMode,
  });

  bool get isLightTheme => themeMode == 'light';
  bool get hasConnection =>
      connection != null && connection!.baseUrl.trim().isNotEmpty;

  /// 归一化文件路径：统一 `/`、合并重复斜杠、确保以 `/` 开头、去掉非根目录尾斜杠。
  static String normalizePath(String rawPath) {
    var p = rawPath.trim().replaceAll('\\', '/');
    if (p.isEmpty) return '/';
    // 剥离旧格式残留的 `sourceId::` 前缀
    final sepIdx = p.indexOf('::');
    if (sepIdx >= 0) {
      p = p.substring(sepIdx + 2);
    }
    p = p.replaceAll(RegExp(r'/+'), '/');
    if (!p.startsWith('/')) p = '/$p';
    if (p.length > 1 && p.endsWith('/')) {
      p = p.substring(0, p.length - 1);
    }
    return p;
  }

  static String progressKey(String filePath) => normalizePath(filePath);

  static String seriesDirPath(String filePath) {
    final normalized = normalizePath(filePath);
    final idx = normalized.lastIndexOf('/');
    if (idx <= 0) return '/';
    return normalized.substring(0, idx);
  }

  static String seriesKey(String filePath) => seriesDirPath(filePath);

  /// 归一化并去重红心曲目路径列表（过滤空值，保留首次出现顺序以保持新红心置顶）。
  static List<String> normalizeLikedMusicPaths(Iterable<String> rawPaths) {
    final seen = <String>{};
    final result = <String>[];
    for (final raw in rawPaths) {
      final trimmed = raw.trim();
      if (trimmed.isEmpty) continue;
      final norm = normalizePath(trimmed);
      if (seen.add(norm)) {
        result.add(norm);
      }
    }
    return List.unmodifiable(result);
  }

  /// 判断某曲目路径是否在本地红心歌单中。
  bool isMusicLiked(String filePath) {
    final norm = normalizePath(filePath);
    return likedMusicPaths.any((p) => normalizePath(p) == norm);
  }

  /// 切换红心状态（新红心置顶，取消则移除），返回新状态实例。
  LocalAppState toggleLikedMusic(String filePath) {
    final norm = normalizePath(filePath);
    final exists = likedMusicPaths.any((p) => normalizePath(p) == norm);
    final next = exists
        ? likedMusicPaths.where((p) => normalizePath(p) != norm).toList()
        : [norm, ...likedMusicPaths];
    return copyWith(likedMusicPaths: normalizeLikedMusicPaths(next));
  }

  LocalAppState copyWith({
    OpenListSource? connection,
    bool clearConnection = false,
    List<FavoriteEntry>? favorites,
    Map<String, PlaybackProgress>? progressMap,
    Map<String, SeriesSubtitlePref>? seriesSubtitlePrefs,
    String? themeMode,
    bool? showMiniProgressWhenHidden,
    String? preferredSubtitleLang,
    String? preferredAudioLang,
    double? subtitleScale,
    String? hwdecMode,
    bool? autoPlayNextEpisode,
    String? catalogUrl,
    String? catalogToken,
    String? musicRootPath,
    List<String>? likedMusicPaths,
    int? musicAudioCacheLimitMb,
    double? playerVolume,
    double? musicVolume,
    String? musicPlayMode,
  }) {
    final resolvedMusicRoot = musicRootPath == null
        ? this.musicRootPath
        : (musicRootPath.trim().isEmpty
            ? defaultMusicRootPath
            : normalizePath(musicRootPath));
    final resolvedLiked = likedMusicPaths == null
        ? this.likedMusicPaths
        : normalizeLikedMusicPaths(likedMusicPaths);
    final resolvedCacheLimit = musicAudioCacheLimitMb == null
        ? this.musicAudioCacheLimitMb
        : (supportedMusicAudioCacheLimitsMb.contains(musicAudioCacheLimitMb)
            ? musicAudioCacheLimitMb
            : defaultMusicAudioCacheLimitMb);
    final resolvedPlayerVolume = playerVolume == null
        ? this.playerVolume
        : playerVolume.clamp(0.0, 100.0).toDouble();
    final resolvedMusicVolume = musicVolume == null
        ? this.musicVolume
        : musicVolume.clamp(0.0, 100.0).toDouble();
    final resolvedPlayMode = musicPlayMode == null
        ? this.musicPlayMode
        : (supportedMusicPlayModes.contains(musicPlayMode)
            ? musicPlayMode
            : defaultMusicPlayMode);
    final resolvedAudioLang = preferredAudioLang == null
        ? this.preferredAudioLang
        : (supportedAudioLangs.contains(preferredAudioLang)
            ? preferredAudioLang
            : defaultPreferredAudioLang);
    final resolvedSubtitleScale = subtitleScale == null
        ? this.subtitleScale
        : (subtitleScale.isFinite
            ? subtitleScale.clamp(0.5, 2.0).toDouble()
            : defaultSubtitleScale);
    final resolvedHwdecMode = hwdecMode == null
        ? this.hwdecMode
        : (supportedHwdecModes.contains(hwdecMode)
            ? hwdecMode
            : defaultHwdecMode);
    return LocalAppState(
      connection: clearConnection ? null : (connection ?? this.connection),
      favorites: favorites ?? this.favorites,
      progressMap: progressMap ?? this.progressMap,
      seriesSubtitlePrefs: seriesSubtitlePrefs ?? this.seriesSubtitlePrefs,
      themeMode: themeMode ?? this.themeMode,
      showMiniProgressWhenHidden:
          showMiniProgressWhenHidden ?? this.showMiniProgressWhenHidden,
      preferredSubtitleLang:
          preferredSubtitleLang ?? this.preferredSubtitleLang,
      preferredAudioLang: resolvedAudioLang,
      subtitleScale: resolvedSubtitleScale,
      hwdecMode: resolvedHwdecMode,
      autoPlayNextEpisode: autoPlayNextEpisode ?? this.autoPlayNextEpisode,
      catalogUrl: catalogUrl ?? this.catalogUrl,
      catalogToken: catalogToken ?? this.catalogToken,
      musicRootPath: resolvedMusicRoot,
      likedMusicPaths: resolvedLiked,
      musicAudioCacheLimitMb: resolvedCacheLimit,
      playerVolume: resolvedPlayerVolume,
      musicVolume: resolvedMusicVolume,
      musicPlayMode: resolvedPlayMode,
    );
  }

  Map<String, dynamic> toJson() => {
        'v': 2,
        'theme_mode': themeMode,
        'show_mini_progress_when_hidden': showMiniProgressWhenHidden,
        'preferred_subtitle_lang': preferredSubtitleLang,
        'preferred_audio_lang': supportedAudioLangs.contains(preferredAudioLang)
            ? preferredAudioLang
            : defaultPreferredAudioLang,
        'subtitle_scale': subtitleScale.clamp(0.5, 2.0).toDouble(),
        'hwdec_mode': supportedHwdecModes.contains(hwdecMode)
            ? hwdecMode
            : defaultHwdecMode,
        'auto_play_next_episode': autoPlayNextEpisode,
        if (catalogUrl.trim().isNotEmpty) 'catalog_url': catalogUrl.trim(),
        if (catalogToken.trim().isNotEmpty)
          'catalog_token': catalogToken.trim(),
        'music_root_path': musicRootPath.trim().isEmpty
            ? defaultMusicRootPath
            : normalizePath(musicRootPath),
        'liked_music_paths': normalizeLikedMusicPaths(likedMusicPaths),
        'music_audio_cache_limit_mb': musicAudioCacheLimitMb,
        'player_volume': playerVolume.clamp(0.0, 100.0).toDouble(),
        'music_volume': musicVolume.clamp(0.0, 100.0).toDouble(),
        'music_play_mode': supportedMusicPlayModes.contains(musicPlayMode)
            ? musicPlayMode
            : defaultMusicPlayMode,
        if (connection != null) 'connection': connection!.toJson(),
        'favorites': favorites.map((f) => f.toJson()).toList(),
        'progress': progressMap.map((k, v) => MapEntry(k, v.toJson())),
        'series_subtitle_prefs':
            seriesSubtitlePrefs.map((k, v) => MapEntry(k, v.toJson())),
      };

  /// 反序列化并自动兼容迁移旧版多数据源格式（`sources.first` 与 `sourceId::filePath`）。
  factory LocalAppState.fromJson(Map<String, dynamic> json) {
    OpenListSource? conn;
    final rawConn = json['connection'];
    if (rawConn is Map<String, dynamic>) {
      conn = OpenListSource.fromJson(rawConn);
    } else {
      final sourcesJson = (json['sources'] as List<dynamic>? ?? []);
      if (sourcesJson.isNotEmpty) {
        conn = OpenListSource.fromJson(sourcesJson.first as Map<String, dynamic>);
      }
    }

    // 收藏按归一化 path 去重，保留最新添加的一条
    final favsJson = (json['favorites'] as List<dynamic>? ?? []);
    final favByPath = <String, FavoriteEntry>{};
    for (final raw in favsJson) {
      final entry = FavoriteEntry.fromJson(raw as Map<String, dynamic>);
      final prev = favByPath[entry.path];
      if (prev == null || entry.addedAtEpochMs >= prev.addedAtEpochMs) {
        favByPath[entry.path] = entry;
      }
    }

    // 历史进度剥离 `sourceId::` 前缀，按归一化 filePath 归并（保留最新 updatedAtEpochMs）
    final progJson = (json['progress'] as Map<String, dynamic>? ?? {});
    final mergedProg = <String, PlaybackProgress>{};
    progJson.forEach((rawKey, rawVal) {
      final parsed = PlaybackProgress.fromJson(rawVal as Map<String, dynamic>);
      final normPath = normalizePath(
        parsed.filePath.isNotEmpty ? parsed.filePath : rawKey,
      );
      final normalized = PlaybackProgress(
        filePath: normPath,
        positionMs: parsed.positionMs,
        durationMs: parsed.durationMs,
        updatedAtEpochMs: parsed.updatedAtEpochMs,
      );
      final prev = mergedProg[normPath];
      if (prev == null || normalized.updatedAtEpochMs >= prev.updatedAtEpochMs) {
        mergedProg[normPath] = normalized;
      }
    });

    // 剧集字幕偏好剥离 `sourceId::` 前缀，按归一化目录路径归并（保留最新 updatedAtEpochMs）
    final seriesPrefJson =
        (json['series_subtitle_prefs'] as Map<String, dynamic>? ?? {});
    final mergedPrefs = <String, SeriesSubtitlePref>{};
    seriesPrefJson.forEach((rawKey, rawVal) {
      final normDir = normalizePath(rawKey);
      final pref = SeriesSubtitlePref.fromJson(rawVal as Map<String, dynamic>);
      final prev = mergedPrefs[normDir];
      if (prev == null || pref.updatedAtEpochMs >= prev.updatedAtEpochMs) {
        mergedPrefs[normDir] = pref;
      }
    });

    final rawTheme = (json['theme_mode'] as String?) ?? 'dark';
    final rawSubLang = (json['preferred_subtitle_lang'] as String?) ?? 'zh';
    final normalizedSubLang =
        LocalAppState.supportedSubtitleLangs.contains(rawSubLang)
            ? rawSubLang
            : 'zh';
    final rawAudioLang =
        (json['preferred_audio_lang'] as String?) ?? defaultPreferredAudioLang;
    final resolvedAudioLang = supportedAudioLangs.contains(rawAudioLang)
        ? rawAudioLang
        : defaultPreferredAudioLang;
    final rawSubScale = (json['subtitle_scale'] as num?)?.toDouble();
    final resolvedSubScale = (rawSubScale != null && rawSubScale.isFinite)
        ? rawSubScale.clamp(0.5, 2.0).toDouble()
        : defaultSubtitleScale;
    final rawHwdecMode =
        (json['hwdec_mode'] as String?) ?? defaultHwdecMode;
    final resolvedHwdecMode = supportedHwdecModes.contains(rawHwdecMode)
        ? rawHwdecMode
        : defaultHwdecMode;
    final rawMusicRoot = (json['music_root_path'] as String?)?.trim() ?? '';
    final rawLiked = json['liked_music_paths'] as List<dynamic>? ?? const [];
    final likedPaths = normalizeLikedMusicPaths(
      rawLiked.whereType<String>(),
    );
    final rawCacheLimit =
        (json['music_audio_cache_limit_mb'] as num?)?.toInt();
    final resolvedCacheLimit = (rawCacheLimit != null &&
            supportedMusicAudioCacheLimitsMb.contains(rawCacheLimit))
        ? rawCacheLimit
        : defaultMusicAudioCacheLimitMb;
    final rawPlayerVol = (json['player_volume'] as num?)?.toDouble();
    final resolvedPlayerVol = (rawPlayerVol != null && rawPlayerVol.isFinite)
        ? rawPlayerVol.clamp(0.0, 100.0).toDouble()
        : defaultPlayerVolume;
    final rawMusicVol = (json['music_volume'] as num?)?.toDouble();
    final resolvedMusicVol = (rawMusicVol != null && rawMusicVol.isFinite)
        ? rawMusicVol.clamp(0.0, 100.0).toDouble()
        : defaultMusicVolume;
    final rawPlayMode = (json['music_play_mode'] as String?) ?? '';
    final resolvedPlayMode = supportedMusicPlayModes.contains(rawPlayMode)
        ? rawPlayMode
        : defaultMusicPlayMode;

    return LocalAppState(
      connection: conn,
      favorites: favByPath.values.toList(),
      progressMap: mergedProg,
      seriesSubtitlePrefs: mergedPrefs,
      themeMode: rawTheme == 'light' ? 'light' : 'dark',
      showMiniProgressWhenHidden:
          (json['show_mini_progress_when_hidden'] as bool?) ?? false,
      preferredSubtitleLang: normalizedSubLang,
      preferredAudioLang: resolvedAudioLang,
      subtitleScale: resolvedSubScale,
      hwdecMode: resolvedHwdecMode,
      autoPlayNextEpisode: (json['auto_play_next_episode'] as bool?) ?? true,
      catalogUrl: (json['catalog_url'] as String?)?.trim() ?? '',
      catalogToken: (json['catalog_token'] as String?)?.trim() ?? '',
      musicRootPath: rawMusicRoot.isNotEmpty
          ? normalizePath(rawMusicRoot)
          : defaultMusicRootPath,
      likedMusicPaths: likedPaths,
      musicAudioCacheLimitMb: resolvedCacheLimit,
      playerVolume: resolvedPlayerVol,
      musicVolume: resolvedMusicVol,
      musicPlayMode: resolvedPlayMode,
    );
  }
}

/// 复用 CryptoStore 对 OpenList 连接凭据、路径收藏与断点续播进行本地 AES-256-GCM 加密持久化。
class LocalVaultStore {
  final CryptoStore _crypto = CryptoStore();
  final Directory? _baseDirOverride;

  LocalVaultStore({Directory? baseDirOverride})
      : _baseDirOverride = baseDirOverride;

  Future<Directory> _baseDir() async {
    final dir = _baseDirOverride ?? await getApplicationSupportDirectory();
    if (!await dir.exists()) {
      await dir.create(recursive: true);
    }
    return dir;
  }

  Future<String> _ensureLocalKey(Directory dir) async {
    final keyFile = File('${dir.path}${Platform.pathSeparator}rw_vault.key');
    if (await keyFile.exists()) {
      final key = (await keyFile.readAsString()).trim();
      if (key.isNotEmpty) return key;
    }
    final fresh = _crypto.generateLocalKeyBase64();
    await keyFile.writeAsString(fresh, flush: true);
    return fresh;
  }

  Future<LocalAppState> loadState() async {
    final dir = await _baseDir();
    final vaultFile = File('${dir.path}${Platform.pathSeparator}rw_vault.enc');
    if (!await vaultFile.exists()) {
      return const LocalAppState();
    }
    final key = await _ensureLocalKey(dir);
    final raw = await vaultFile.readAsBytes();
    final json = await _crypto.decryptLocalJson(raw: raw, keyBase64: key);
    return LocalAppState.fromJson(json);
  }

  Future<void> saveState(LocalAppState state) async {
    final dir = await _baseDir();
    final key = await _ensureLocalKey(dir);
    final encrypted = await _crypto.encryptLocalJson(
      payload: state.toJson(),
      keyBase64: key,
    );
    final vaultFile = File('${dir.path}${Platform.pathSeparator}rw_vault.enc');
    await vaultFile.writeAsBytes(encrypted, flush: true);
  }

  /// 删除本地加密库 `rw_vault.enc` 及关联本机密钥文件 `rw_vault.key`（容错忽略不存在文件）。
  Future<void> clearAll() async {
    final dir = _baseDirOverride ?? await getApplicationSupportDirectory();
    if (!await dir.exists()) return;
    for (final name in const ['rw_vault.enc', 'rw_vault.key']) {
      final file = File('${dir.path}${Platform.pathSeparator}$name');
      try {
        if (await file.exists()) {
          await file.delete();
        }
      } on PathNotFoundException {
        // 忽略不存在文件
      }
    }
  }
}

/// OpenList 原生 API 客户端（支持 `/api/auth/login` 含可选 2FA `otp_code`、`/api/fs/list`、`/api/fs/get`）。
class OpenListApiClient {
  static const String _ua =
      'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';

  final HttpClient _http = HttpClient()
    ..connectionTimeout = const Duration(seconds: 15);

  /// 登录换取 JWT Token；若账号开启 2FA，可传入 `otpCode`。
  Future<String> login({
    required String baseUrl,
    required String username,
    required String password,
    String? otpCode,
  }) async {
    final base = baseUrl.trim().replaceAll(RegExp(r'/$'), '');
    final payload = <String, dynamic>{
      'username': username,
      'password': password,
    };
    final code = otpCode?.trim() ?? '';
    if (code.isNotEmpty) {
      payload['otp_code'] = code;
    }
    final res = await _postJson('$base/api/auth/login', payload);
    final token = (res['data'] as Map<String, dynamic>?)?['token'] as String?;
    if (token == null || token.isEmpty) {
      throw StateError('OpenList 登录未返回有效 Token');
    }
    return token;
  }

  /// 浏览目录内容；返回排序后的条目列表（目录优先）与可能刷新后的 Token。
  Future<({List<OpenListEntry> entries, String? refreshedToken})> listDir({
    required OpenListSource source,
    required String path,
    String? otpCode,
    int page = 1,
    int perPage = 200,
    bool refresh = false,
  }) async {
    if (source.mode == SourceMode.webdav) {
      return _listWebdav(source: source, path: path);
    }

    final base = source.baseUrl.trim().replaceAll(RegExp(r'/$'), '');
    String? activeToken = source.token?.trim();
    String? refreshedToken;

    if ((activeToken == null || activeToken.isEmpty) &&
        (source.username?.isNotEmpty ?? false) &&
        (source.password?.isNotEmpty ?? false)) {
      activeToken = await login(
        baseUrl: base,
        username: source.username!,
        password: source.password!,
        otpCode: otpCode,
      );
      refreshedToken = activeToken;
    }

    Future<Map<String, dynamic>> callList(String? tok) {
      return _postJson(
        '$base/api/fs/list',
        {
          'path': path,
          'password': '',
          'page': page,
          'per_page': perPage,
          'refresh': refresh,
        },
        token: tok,
      );
    }

    Map<String, dynamic> env;
    try {
      env = await callList(activeToken);
    } on OpenListApiException catch (e) {
      // Token 过期时自动用账号密码重新登录一次
      if ((e.code == 401 || e.code == 403) &&
          (source.username?.isNotEmpty ?? false) &&
          (source.password?.isNotEmpty ?? false)) {
        activeToken = await login(
          baseUrl: base,
          username: source.username!,
          password: source.password!,
          otpCode: otpCode,
        );
        refreshedToken = activeToken;
        env = await callList(activeToken);
      } else {
        rethrow;
      }
    }

    final content =
        ((env['data'] as Map<String, dynamic>?)?['content'] as List<dynamic>?) ??
            [];
    final entries = content
        .map((e) => OpenListEntry.fromJson(e as Map<String, dynamic>))
        .toList()
      ..sort((a, b) {
        if (a.isDir != b.isDir) return a.isDir ? -1 : 1;
        return a.name.toLowerCase().compareTo(b.name.toLowerCase());
      });

    return (entries: entries, refreshedToken: refreshedToken);
  }

  /// 获取单文件元数据与直链（可用于加载同目录外挂字幕 URL）。
  Future<({String rawUrl, int size, String name})> getFileInfo({
    required OpenListSource source,
    required String path,
  }) async {
    final base = source.baseUrl.trim().replaceAll(RegExp(r'/$'), '');
    final env = await _postJson(
      '$base/api/fs/get',
      {'path': path, 'password': ''},
      token: source.token,
    );
    final data = (env['data'] as Map<String, dynamic>?) ?? {};
    return (
      rawUrl: (data['raw_url'] as String?) ?? '',
      size: (data['size'] as num?)?.toInt() ?? 0,
      name: (data['name'] as String?) ?? '',
    );
  }

  /// 基础 WebDAV PROPFIND 浏览回退（当连接配置为 WebDAV 模式时可用）。
  Future<({List<OpenListEntry> entries, String? refreshedToken})> _listWebdav({
    required OpenListSource source,
    required String path,
  }) async {
    final base = source.baseUrl.trim().replaceAll(RegExp(r'/$'), '');
    final normPath = path.startsWith('/') ? path : '/$path';
    final uri = Uri.parse('$base$normPath');
    final req = await _http.openUrl('PROPFIND', uri);
    req.headers.set(HttpHeaders.userAgentHeader, _ua);
    req.headers.set('Depth', '1');
    if ((source.username?.isNotEmpty ?? false) &&
        (source.password?.isNotEmpty ?? false)) {
      final auth = base64Encode(utf8.encode('${source.username}:${source.password}'));
      req.headers.set(HttpHeaders.authorizationHeader, 'Basic $auth');
    }
    final resp = await req.close();
    final body = await resp.transform(utf8.decoder).join();
    if (resp.statusCode < 200 || resp.statusCode >= 300) {
      throw OpenListApiException(resp.statusCode, 'WebDAV PROPFIND 失败');
    }

    final hrefRe = RegExp(r'<[^:>]*:?href>([^<]+)</[^:>]*:?href>', caseSensitive: false);
    final reqPath = Uri.decodeComponent(uri.path).replaceAll(RegExp(r'/$'), '');
    final entries = <OpenListEntry>[];
    for (final m in hrefRe.allMatches(body)) {
      final rawHref = m.group(1) ?? '';
      final parsedHref = Uri.tryParse(rawHref);
      final decoded = Uri.decodeComponent(parsedHref?.path ?? rawHref);
      final trimmed = decoded.replaceAll(RegExp(r'/$'), '');
      if (trimmed == reqPath || trimmed.isEmpty) continue;
      final isDir = rawHref.endsWith('/');
      final name = trimmed.split('/').last;
      if (name.isEmpty) continue;
      entries.add(OpenListEntry(
        name: name,
        size: 0,
        isDir: isDir,
        modified: '',
        type: isDir ? 1 : 0,
      ));
    }
    entries.sort((a, b) {
      if (a.isDir != b.isDir) return a.isDir ? -1 : 1;
      return a.name.toLowerCase().compareTo(b.name.toLowerCase());
    });
    return (entries: entries, refreshedToken: null);
  }

  Future<Map<String, dynamic>> _postJson(
    String url,
    Map<String, dynamic> body, {
    String? token,
  }) async {
    final req = await _http.postUrl(Uri.parse(url));
    req.headers.set(HttpHeaders.contentTypeHeader, 'application/json');
    req.headers.set(HttpHeaders.userAgentHeader, _ua);
    if (token != null && token.isNotEmpty) {
      req.headers.set(HttpHeaders.authorizationHeader, token);
    }
    req.add(utf8.encode(jsonEncode(body)));
    final resp = await req.close();
    final text = await resp.transform(utf8.decoder).join();
    if (resp.statusCode < 200 || resp.statusCode >= 300) {
      throw OpenListApiException(resp.statusCode, 'HTTP ${resp.statusCode}: $text');
    }
    final decoded = jsonDecode(text) as Map<String, dynamic>;
    final code = (decoded['code'] as num?)?.toInt() ?? resp.statusCode;
    if (code != 200) {
      throw OpenListApiException(
        code,
        (decoded['message'] as String?) ?? 'OpenList API 错误 ($code)',
      );
    }
    return decoded;
  }

  void dispose() {
    _http.close(force: true);
  }
}

class OpenListApiException implements Exception {
  final int code;
  final String message;
  const OpenListApiException(this.code, this.message);

  @override
  String toString() => 'OpenListApiException($code): $message';
}
