/// 核心数据模型：OpenList 服务连接配置、代理参数、诊断快照与断点续播记录。

enum SourceMode { openlistApi, webdav }

class OpenListSource {
  static const String defaultId = 'default';
  static const String defaultName = 'OpenList';

  final String id;
  final String name;
  final SourceMode mode;
  final String baseUrl;
  final String? token;
  final String? username;
  final String? password;
  final String rootPath;
  /// `null` = 自动分流（夸克等国内直连域名绕过代理，Google Drive 等走系统代理）
  /// `true` = 强制直连；`false` = 允许走系统代理
  final bool? bypassSystemProxy;

  const OpenListSource({
    this.id = defaultId,
    this.name = defaultName,
    required this.mode,
    required this.baseUrl,
    this.token,
    this.username,
    this.password,
    this.rootPath = '/',
    this.bypassSystemProxy,
  });

  OpenListSource copyWith({
    String? id,
    String? name,
    SourceMode? mode,
    String? baseUrl,
    String? token,
    String? username,
    String? password,
    String? rootPath,
    bool? bypassSystemProxy,
    bool clearBypassSystemProxy = false,
  }) {
    return OpenListSource(
      id: id ?? this.id,
      name: name ?? this.name,
      mode: mode ?? this.mode,
      baseUrl: baseUrl ?? this.baseUrl,
      token: token ?? this.token,
      username: username ?? this.username,
      password: password ?? this.password,
      rootPath: rootPath ?? this.rootPath,
      bypassSystemProxy: clearBypassSystemProxy
          ? null
          : (bypassSystemProxy ?? this.bypassSystemProxy),
    );
  }

  Map<String, dynamic> toJson() => {
        'id': id,
        'name': name,
        'mode': mode == SourceMode.openlistApi ? 'openlist_api' : 'webdav',
        'base_url': baseUrl,
        if (token != null) 'token': token,
        if (username != null) 'username': username,
        if (password != null) 'password': password,
        'root_path': rootPath,
        if (bypassSystemProxy != null) 'bypass_system_proxy': bypassSystemProxy,
      };

  factory OpenListSource.fromJson(Map<String, dynamic> json) {
    final rawId = (json['id'] as String?)?.trim();
    final rawName = (json['name'] as String?)?.trim();
    final rawRoot = (json['root_path'] as String?)?.trim() ?? '/';
    return OpenListSource(
      id: (rawId == null || rawId.isEmpty) ? defaultId : rawId,
      name: (rawName == null || rawName.isEmpty) ? defaultName : rawName,
      mode: json['mode'] == 'webdav' ? SourceMode.webdav : SourceMode.openlistApi,
      baseUrl: (json['base_url'] as String?)?.trim() ?? '',
      token: json['token'] as String?,
      username: json['username'] as String?,
      password: json['password'] as String?,
      rootPath: rawRoot.isEmpty ? '/' : rawRoot,
      bypassSystemProxy: json['bypass_system_proxy'] as bool?,
    );
  }
}

class ProxyRuntimeConfig {
  final int chunkSizeBytes;
  final int maxCacheBytes;
  final int prefetchConcurrency;
  final int eofGuardBytes;
  final bool ipv4Only;

  const ProxyRuntimeConfig({
    this.chunkSizeBytes = 16 * 1024 * 1024,
    this.maxCacheBytes = 256 * 1024 * 1024,
    this.prefetchConcurrency = 3,
    this.eofGuardBytes = 65536,
    this.ipv4Only = true,
  });

  /// Windows 桌面端默认配置（16 MB 分片 / 512 MB 内存池）。
  factory ProxyRuntimeConfig.desktop() => const ProxyRuntimeConfig(
        chunkSizeBytes: 16 * 1024 * 1024,
        maxCacheBytes: 512 * 1024 * 1024,
        prefetchConcurrency: 3,
      );

  /// Android TV 盒子低内存配置（16 MB 分片 / 128 MB 内存池）。
  factory ProxyRuntimeConfig.tv() => const ProxyRuntimeConfig(
        chunkSizeBytes: 16 * 1024 * 1024,
        maxCacheBytes: 128 * 1024 * 1024,
        prefetchConcurrency: 2,
      );

  Map<String, dynamic> toJson() => {
        'chunk_size_bytes': chunkSizeBytes,
        'max_cache_bytes': maxCacheBytes,
        'prefetch_concurrency': prefetchConcurrency,
        'eof_guard_bytes': eofGuardBytes,
        'ipv4_only': ipv4Only,
      };
}

class DiagnosticsSnapshot {
  final String activeHost;
  final String activeIp;
  final bool isIpv4;
  final int connectRttMs;
  final int downloadSpeedBps;
  final int totalDownloadedBytes;
  final int activeWorkers;
  final double cacheHitRatio;
  final int cachedChunks;
  final int bufferedBytes;
  final int urlCacheTtlSecs;
  final int urlRefreshCount;
  final bool eofTailSplitActive;

  const DiagnosticsSnapshot({
    this.activeHost = '',
    this.activeIp = '',
    this.isIpv4 = true,
    this.connectRttMs = 0,
    this.downloadSpeedBps = 0,
    this.totalDownloadedBytes = 0,
    this.activeWorkers = 0,
    this.cacheHitRatio = 0.0,
    this.cachedChunks = 0,
    this.bufferedBytes = 0,
    this.urlCacheTtlSecs = 0,
    this.urlRefreshCount = 0,
    this.eofTailSplitActive = false,
  });

  double get speedMBs => downloadSpeedBps / (1024 * 1024);
  double get bufferedMB => bufferedBytes / (1024 * 1024);

  factory DiagnosticsSnapshot.fromJson(Map<String, dynamic> json) {
    return DiagnosticsSnapshot(
      activeHost: (json['active_host'] as String?) ?? '',
      activeIp: (json['active_ip'] as String?) ?? '',
      isIpv4: (json['is_ipv4'] as bool?) ?? true,
      connectRttMs: (json['connect_rtt_ms'] as num?)?.toInt() ?? 0,
      downloadSpeedBps: (json['download_speed_bps'] as num?)?.toInt() ?? 0,
      totalDownloadedBytes: (json['total_downloaded_bytes'] as num?)?.toInt() ?? 0,
      activeWorkers: (json['active_workers'] as num?)?.toInt() ?? 0,
      cacheHitRatio: (json['cache_hit_ratio'] as num?)?.toDouble() ?? 0.0,
      cachedChunks: (json['cached_chunks'] as num?)?.toInt() ?? 0,
      bufferedBytes: (json['buffered_bytes'] as num?)?.toInt() ?? 0,
      urlCacheTtlSecs: (json['url_cache_ttl_secs'] as num?)?.toInt() ?? 0,
      urlRefreshCount: (json['url_refresh_count'] as num?)?.toInt() ?? 0,
      eofTailSplitActive: (json['eof_tail_split_active'] as bool?) ?? false,
    );
  }
}

class PlaybackProgress {
  final String filePath;
  final int positionMs;
  final int durationMs;
  final int updatedAtEpochMs;

  const PlaybackProgress({
    required this.filePath,
    required this.positionMs,
    required this.durationMs,
    required this.updatedAtEpochMs,
  });

  Map<String, dynamic> toJson() => {
        'file_path': filePath,
        'position_ms': positionMs,
        'duration_ms': durationMs,
        'updated_at_epoch_ms': updatedAtEpochMs,
      };

  factory PlaybackProgress.fromJson(Map<String, dynamic> json) {
    return PlaybackProgress(
      filePath: (json['file_path'] as String?) ?? '/',
      positionMs: (json['position_ms'] as num?)?.toInt() ?? 0,
      durationMs: (json['duration_ms'] as num?)?.toInt() ?? 0,
      updatedAtEpochMs: (json['updated_at_epoch_ms'] as num?)?.toInt() ?? 0,
    );
  }
}

/// 同剧集目录字幕偏好记忆（Key 为归一化所在目录路径）。
class SeriesSubtitlePref {
  /// `'embedded'` | `'external'` | `'none'`
  final String sourceType;
  final String? language;
  final String? title;
  final List<String> keywords;
  final int? trackIndex;
  final String? externalExt;
  final int updatedAtEpochMs;

  const SeriesSubtitlePref({
    required this.sourceType,
    this.language,
    this.title,
    this.keywords = const [],
    this.trackIndex,
    this.externalExt,
    required this.updatedAtEpochMs,
  });

  Map<String, dynamic> toJson() => {
        'source_type': sourceType,
        if (language != null) 'language': language,
        if (title != null) 'title': title,
        'keywords': keywords,
        if (trackIndex != null) 'track_index': trackIndex,
        if (externalExt != null) 'external_ext': externalExt,
        'updated_at_epoch_ms': updatedAtEpochMs,
      };

  factory SeriesSubtitlePref.fromJson(Map<String, dynamic> json) {
    return SeriesSubtitlePref(
      sourceType: (json['source_type'] as String?) ?? 'embedded',
      language: json['language'] as String?,
      title: json['title'] as String?,
      keywords: (json['keywords'] as List<dynamic>? ?? [])
          .map((e) => e.toString())
          .toList(),
      trackIndex: (json['track_index'] as num?)?.toInt(),
      externalExt: json['external_ext'] as String?,
      updatedAtEpochMs: (json['updated_at_epoch_ms'] as num?)?.toInt() ?? 0,
    );
  }
}
