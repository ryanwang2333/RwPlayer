import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:math';
import 'dart:typed_data';

import 'package:flutter/foundation.dart';
import 'package:mpv_kit_video/mpv_kit_video.dart';

import '../core/music/audio_tag_reader.dart';
import '../core/music/music_audio_cache.dart';
import '../core/music/music_tag_cache.dart';
import '../core/network/openlist_api.dart';
import '../core/network/proxy_bridge.dart';
import '../models/lrc_parser.dart';
import '../models/music_models.dart';
import '../models/source_config.dart';

/// 网易云风格全局惰性音乐播放引擎（由 `DesktopShell` 惰性创建并托管，收起详情页不断播，仅在主动关闭或应用退出时释放）。
///
/// 特点：
/// - 惰性创建 `Player(options: {'vo': 'null', 'vid': 'no', ...})`，不创建 `MpvVideoController`；
/// - `FileLoadedEvent` 后异步读取 mpv 内嵌标签、`audio-bitrate` 实时码率、`audioParams` 采样率/位深；
/// - 通过 `AudioTagReader` 向本地代理发送单次 1 MiB Range 请求提取内嵌封面与 Vorbis/ID3 标签；
/// - 歌词优先级：① 内嵌歌词标签 → ② 同目录同名 `.lrc` 文件 → ③ 无歌词。
class AudioPlayerController extends ChangeNotifier {
  final OpenListApiClient? _api;
  final Random _random = Random();

  ProxyBridge? _proxy;
  OpenListSource? _source;
  Future<void> Function(String token)? _onTokenRefreshed;

  Player? _player;
  final List<StreamSubscription<dynamic>> _subs = [];
  bool _disposed = false;

  List<MusicTrack> _queue = const [];
  int _currentIndex = -1;
  MusicPlayMode _playMode = MusicPlayMode.sequence;

  bool _isPlaying = false;
  bool _isBuffering = false;
  bool _isLoading = false;
  Duration _position = Duration.zero;
  Duration _duration = Duration.zero;
  Duration _bufferedPosition = Duration.zero;
  double _volume = 85.0;
  bool _isMuted = false;
  final ValueChanged<double>? _onVolumeChanged;
  final ValueChanged<MusicPlayMode>? _onPlayModeChanged;
  Timer? _volumePersistTimer;
  double? _pendingPersistVolume;
  MpvAudioParams? _audioParams;
  double? _audioBitrateKbps;
  String? _metadataTitle;
  String? _metadataArtist;
  String? _metadataAlbum;
  String? _cachedSampleRateLabel;
  String? _cachedBitDepthLabel;
  Uint8List? _embeddedCoverBytes;
  ParsedLyrics _lyrics = ParsedLyrics.empty;
  String? _mpvRawLyrics;
  String? _tagRawLyrics;
  String? _externalRawLyrics;
  String? _cachedRawLyrics;
  bool _lrcFallbackAttempted = false;
  bool _tagCacheHit = false;
  bool _tagCacheProbeSaved = false;
  bool _coverBytesChanged = false;
  Timer? _cacheSaveTimer;
  Timer? _nextPrefetchTimer;
  int _prefetchToken = 0;
  int _musicAudioCacheLimitMb;
  Set<String> _likedPathSet;
  String? _lastError;

  int _loadGeneration = 0;

  AudioPlayerController({
    ProxyBridge? proxy,
    OpenListSource? source,
    OpenListApiClient? api,
    Future<void> Function(String token)? onTokenRefreshed,
    int musicAudioCacheLimitMb = LocalAppState.defaultMusicAudioCacheLimitMb,
    Iterable<String> likedMusicPaths = const [],
    double initialVolume = LocalAppState.defaultMusicVolume,
    MusicPlayMode initialPlayMode = MusicPlayMode.sequence,
    ValueChanged<double>? onVolumeChanged,
    ValueChanged<MusicPlayMode>? onPlayModeChanged,
  })  : _proxy = proxy,
        _source = source,
        _api = api,
        _onTokenRefreshed = onTokenRefreshed,
        _musicAudioCacheLimitMb = musicAudioCacheLimitMb,
        _volume = initialVolume.clamp(0.0, 100.0).toDouble(),
        _playMode = initialPlayMode,
        _onVolumeChanged = onVolumeChanged,
        _onPlayModeChanged = onPlayModeChanged,
        _likedPathSet = likedMusicPaths
            .map(LocalAppState.normalizePath)
            .toSet();

  /// 更新本地红心曲目集合（用于音频缓存 LRU 免淘汰保护）。
  void updateLikedMusicPaths(Iterable<String> paths) {
    _likedPathSet = paths.map(LocalAppState.normalizePath).toSet();
  }

  /// 更新音频缓存上限（MB）。
  void updateAudioCacheLimitMb(int limitMb) {
    _musicAudioCacheLimitMb = limitMb;
    if (limitMb <= 0) {
      _cancelNextPrefetch();
    } else {
      _scheduleNextPrefetchIfEligible();
    }
  }

  /// 同步最新的代理实例与 OpenList 连接（不中断当前播放）。
  void updateConnection({
    ProxyBridge? proxy,
    OpenListSource? source,
    Future<void> Function(String token)? onTokenRefreshed,
  }) {
    _proxy = proxy ?? _proxy;
    _source = source;
    if (onTokenRefreshed != null) {
      _onTokenRefreshed = onTokenRefreshed;
    }
  }

  List<MusicTrack> get queue => List.unmodifiable(_queue);
  int get currentIndex => _currentIndex;
  MusicTrack? get currentTrack =>
      (_currentIndex >= 0 && _currentIndex < _queue.length)
          ? _queue[_currentIndex]
          : null;
  MusicPlayMode get playMode => _playMode;
  bool get isPlaying => _isPlaying;
  bool get isBuffering => _isBuffering;
  bool get isLoading => _isLoading;
  Duration get position => _position;
  Duration get duration => _duration;
  Duration get bufferedPosition => _bufferedPosition;
  double get volume => _volume;
  bool get isMuted => _isMuted;
  double? get audioBitrateKbps => _audioBitrateKbps;
  String? get metadataTitle => _metadataTitle;
  String? get metadataArtist => _metadataArtist;
  String? get metadataAlbum => _metadataAlbum;
  Uint8List? get embeddedCoverBytes => _embeddedCoverBytes;
  ParsedLyrics get lyrics => _lyrics;
  String? get lastError => _lastError;
  bool get hasActiveTrack => currentTrack != null;

  String get displayTitle {
    final m = _metadataTitle?.trim();
    if (m != null && m.isNotEmpty) return m;
    return currentTrack?.title ?? '';
  }

  String get displayArtist {
    final m = _metadataArtist?.trim();
    if (m != null && m.isNotEmpty) return m;
    return currentTrack?.artist ?? '';
  }

  String get displayAlbum {
    final m = _metadataAlbum?.trim();
    if (m != null && m.isNotEmpty) return m;
    return currentTrack?.album ?? '';
  }

  String get audioBitrateLabel {
    final kbps = _audioBitrateKbps;
    if (kbps == null || kbps <= 0) return '';
    return '${kbps.toStringAsFixed(1)} kbps';
  }

  String get sampleRateLabel {
    final hz = _audioParams?.sampleRate;
    if (hz != null && hz > 0) {
      final khz = hz / 1000.0;
      final formatted = khz == khz.roundToDouble()
          ? khz.round().toString()
          : khz.toStringAsFixed(1);
      return '$formatted kHz';
    }
    return _cachedSampleRateLabel ?? '';
  }

  String get bitDepthLabel {
    final fmt = (_audioParams?.format ?? '').trim().toLowerCase();
    final live = switch (fmt) {
      's16' || 's16p' => '16-bit',
      's24' || 's24p' => '24-bit',
      's32' || 's32p' => '32-bit',
      'u8' || 'u8p' => '8-bit',
      _ => '',
    };
    if (live.isNotEmpty) return live;
    return _cachedBitDepthLabel ?? '';
  }

  /// 实时音质参数条文案，如 `FLAC · 710.1 kbps · 44.1 kHz`。
  String get qualityParamsLine {
    final parts = <String>[
      if (currentTrack != null && currentTrack!.formatLabel.isNotEmpty)
        currentTrack!.formatLabel,
      if (audioBitrateLabel.isNotEmpty) audioBitrateLabel,
      if (sampleRateLabel.isNotEmpty) sampleRateLabel,
      if (bitDepthLabel.isNotEmpty) bitDepthLabel,
    ];
    return parts.join(' · ');
  }

  /// 实时采样率/位深参数摘要；无流参数时平滑降级显示文件格式标签。
  String get audioFormatSummary {
    final track = currentTrack;
    final fallback = track?.formatLabel ?? 'AUDIO';
    final params = _audioParams;
    if (params == null) return fallback;
    return formatAudioParamsSummary(
      sampleFormat: params.format,
      sampleRateHz: params.sampleRate,
      fallbackLabel: fallback,
    );
  }

  Player _ensurePlayer() {
    final existing = _player;
    if (existing != null) return existing;

    final player = Player(
      autoTuneDemuxer: false,
      options: const {
        'vo': 'null',
        'vid': 'no',
        'keep-open': 'no',
        'demuxer-max-bytes': '67108864',
        'network-timeout': '30',
      },
    );
    player.setLogLevel('warn');
    player.setVolume(_volume);
    player.setMute(_isMuted);

    _subs.add(player.paused.stream.listen((paused) {
      final active = !paused && !player.idle.value && currentTrack != null;
      if (_isPlaying != active) {
        _isPlaying = active;
        _notifySafe();
        if (active) {
          _scheduleNextPrefetchIfEligible();
        } else {
          _cancelNextPrefetchTimerOnly();
        }
      }
    }));
    _subs.add(player.idle.stream.listen((idle) {
      if (idle && _isPlaying) {
        _isPlaying = false;
        _cancelNextPrefetchTimerOnly();
        _notifySafe();
      }
    }));
    _subs.add(player.buffering.stream.listen((b) {
      if (_isBuffering != b) {
        _isBuffering = b;
        _notifySafe();
        if (b) {
          _cancelNextPrefetchTimerOnly();
        } else {
          _scheduleNextPrefetchIfEligible();
        }
      }
    }));
    _subs.add(player.position.stream.listen((pos) {
      if (_position != pos) {
        _position = pos;
        _notifySafe();
      }
    }));
    _subs.add(player.duration.stream.listen((dur) {
      if (dur == Duration.zero && _duration > Duration.zero && _tagCacheHit) {
        return;
      }
      if (_duration != dur) {
        final prev = _duration;
        _duration = dur;
        _notifySafe();
        final track = currentTrack;
        if (dur > Duration.zero &&
            track != null &&
            (!_tagCacheHit || prev == Duration.zero)) {
          _scheduleCacheSave(_loadGeneration, track);
        }
      }
    }));
    _subs.add(player.bufferedPosition.stream.listen((buf) {
      if (_bufferedPosition != buf) {
        _bufferedPosition = buf;
        _notifySafe();
      }
    }));
    _subs.add(player.audioParams.stream.listen((params) {
      _audioParams = params;
      _notifySafe();
      final track = currentTrack;
      if (track != null &&
          (!_tagCacheHit ||
              _cachedSampleRateLabel == null ||
              _cachedBitDepthLabel == null)) {
        _scheduleCacheSave(_loadGeneration, track);
      }
    }));
    _subs.add(player.mpv.observeProperty('audio-bitrate').listen((raw) {
      final kbps = _parseBitrateKbps(raw);
      if (kbps != null && kbps != _audioBitrateKbps) {
        final hadValue = _audioBitrateKbps != null;
        _audioBitrateKbps = kbps;
        _notifySafe();
        final track = currentTrack;
        if (track != null && (!hadValue || !_tagCacheProbeSaved)) {
          _scheduleCacheSave(_loadGeneration, track);
        }
      }
    }));
    _subs.add(player.errors.listen((err) {
      final msg = err.message.trim();
      if (msg.isNotEmpty) {
        _lastError = msg;
        _notifySafe();
      }
    }));
    _subs.add(player.mpv.events.listen((event) {
      if (event is FileLoadedEvent) {
        final track = currentTrack;
        if (track != null) {
          unawaited(_readMpvMetadataAndBitrate(_loadGeneration, track));
        }
      } else if (event is EndFileEvent && event.reason == EndFileReason.eof) {
        unawaited(_handleTrackEnded());
      }
    }));

    _player = player;
    return player;
  }

  static double? _parseBitrateKbps(Object? raw) {
    if (raw is num) {
      final val = raw.toDouble();
      return val > 0 ? val / 1000.0 : null;
    }
    if (raw is String) {
      final parsed = double.tryParse(raw.trim());
      return (parsed != null && parsed > 0) ? parsed / 1000.0 : null;
    }
    return null;
  }

  /// 使用给定曲目队列起播，默认从 [startIndex] 开始。
  Future<void> playQueue(
    List<MusicTrack> tracks, {
    int startIndex = 0,
  }) async {
    if (_disposed || tracks.isEmpty) return;
    _queue = List<MusicTrack>.from(tracks);
    final safeIndex = startIndex.clamp(0, _queue.length - 1);
    await _loadAndPlayIndex(safeIndex);
  }

  /// 跳转到队列中指定下标播放。
  Future<void> playAt(int index) async {
    if (_disposed || index < 0 || index >= _queue.length) return;
    await _loadAndPlayIndex(index);
  }

  void _applyTagCacheEntry(MusicTagCacheEntry cached) {
    _tagCacheHit = true;
    _coverBytesChanged = false;
    if (cached.coverBytes != null && cached.coverBytes!.isNotEmpty) {
      _embeddedCoverBytes = cached.coverBytes;
    }
    if (cached.title != null && cached.title!.isNotEmpty) {
      _metadataTitle = cached.title;
    }
    if (cached.artist != null && cached.artist!.isNotEmpty) {
      _metadataArtist = cached.artist;
    }
    if (cached.album != null && cached.album!.isNotEmpty) {
      _metadataAlbum = cached.album;
    }
    if (cached.sampleRateLabel != null && cached.sampleRateLabel!.isNotEmpty) {
      _cachedSampleRateLabel = cached.sampleRateLabel;
    }
    if (cached.bitDepthLabel != null && cached.bitDepthLabel!.isNotEmpty) {
      _cachedBitDepthLabel = cached.bitDepthLabel;
    }
    if (cached.audioBitrateKbps != null && cached.audioBitrateKbps! > 0) {
      _audioBitrateKbps = cached.audioBitrateKbps;
    }
    if (cached.durationMs != null && cached.durationMs! > 0) {
      _duration = Duration(milliseconds: cached.durationMs!);
    }
    if (cached.lyrics != null && cached.lyrics!.trim().isNotEmpty) {
      _cachedRawLyrics = cached.lyrics;
      final parsed = parseLrc(cached.lyrics!);
      if (parsed.isNotEmpty) {
        _lyrics = parsed;
      }
    }
  }

  void _scheduleCacheSave(int gen, MusicTrack track, {bool immediate = false}) {
    if (_disposed || gen != _loadGeneration) return;
    _cacheSaveTimer?.cancel();
    if (immediate) {
      unawaited(_persistTagCache(gen, track));
      return;
    }
    _cacheSaveTimer = Timer(const Duration(milliseconds: 350), () {
      unawaited(_persistTagCache(gen, track));
    });
  }

  Future<void> _persistTagCache(int gen, MusicTrack track) async {
    if (_disposed || gen != _loadGeneration) return;
    final rawLyrics = _mpvRawLyrics ??
        _tagRawLyrics ??
        _externalRawLyrics ??
        _cachedRawLyrics;
    final durationMs = _duration > Duration.zero ? _duration.inMilliseconds : null;
    final sr = sampleRateLabel.isNotEmpty ? sampleRateLabel : null;
    final bd = bitDepthLabel.isNotEmpty ? bitDepthLabel : null;
    final hasMeaningfulData = (_embeddedCoverBytes?.isNotEmpty ?? false) ||
        (_metadataTitle?.isNotEmpty ?? false) ||
        (_metadataArtist?.isNotEmpty ?? false) ||
        (_metadataAlbum?.isNotEmpty ?? false) ||
        (rawLyrics?.trim().isNotEmpty ?? false) ||
        durationMs != null ||
        sr != null ||
        bd != null ||
        (_audioBitrateKbps != null && _audioBitrateKbps! > 0);
    if (!hasMeaningfulData) return;

    try {
      await MusicTagCache.save(
        filePath: track.filePath,
        sizeBytes: track.sizeBytes,
        title: _metadataTitle,
        artist: _metadataArtist,
        album: _metadataAlbum,
        lyrics: rawLyrics,
        formatLabel: track.formatLabel,
        sampleRateLabel: sr,
        bitDepthLabel: bd,
        audioBitrateKbps: _audioBitrateKbps,
        durationMs: durationMs,
        // 若封面来自 MusicTagCache 且未变化，不重复传入以保持原 Uint8List 引用
        coverBytes: _coverBytesChanged ? _embeddedCoverBytes : null,
      );
      if (!_disposed && gen == _loadGeneration) {
        _tagCacheProbeSaved = true;
        _coverBytesChanged = false;
      }
    } catch (_) {
      // 缓存写盘失败不影响播放
    }
  }

  void _cancelNextPrefetchTimerOnly() {
    _nextPrefetchTimer?.cancel();
    _nextPrefetchTimer = null;
  }

  void _cancelNextPrefetch() {
    _cancelNextPrefetchTimerOnly();
    _prefetchToken++;
  }

  void _scheduleNextPrefetchIfEligible() {
    if (_disposed ||
        !_isPlaying ||
        _isBuffering ||
        _isLoading ||
        _musicAudioCacheLimitMb <= 0 ||
        _queue.length <= 1 ||
        _playMode == MusicPlayMode.repeatOne) {
      _cancelNextPrefetchTimerOnly();
      return;
    }
    if (_nextPrefetchTimer != null) return;
    final currentGen = _loadGeneration;
    _nextPrefetchTimer = Timer(const Duration(seconds: 3), () {
      _nextPrefetchTimer = null;
      if (_disposed ||
          currentGen != _loadGeneration ||
          !_isPlaying ||
          _isBuffering ||
          _isLoading ||
          _musicAudioCacheLimitMb <= 0 ||
          _playMode == MusicPlayMode.repeatOne ||
          _queue.length <= 1) {
        return;
      }
      unawaited(_prefetchNextTrack(currentGen));
    });
  }

  Future<void> _prefetchNextTrack(int currentGen) async {
    final proxy = _proxy;
    final source = _source;
    if (proxy == null || !proxy.isStarted || source == null) return;

    final nextIdx = resolveNextTrackIndex(
      queueLength: _queue.length,
      currentIndex: _currentIndex,
      mode: _playMode,
      autoAdvance: true,
      random: _random,
    );
    if (nextIdx < 0 || nextIdx >= _queue.length || nextIdx == _currentIndex) {
      return;
    }

    final nextTrack = _queue[nextIdx];
    final token = ++_prefetchToken;
    bool cancelled() =>
        _disposed || currentGen != _loadGeneration || token != _prefetchToken;

    try {
      final expectedSize = nextTrack.sizeBytes > 0 ? nextTrack.sizeBytes : null;
      final existingAudio = await MusicAudioCache.lookupLocalFile(
        nextTrack.filePath,
        expectedSizeBytes: expectedSize,
      );
      if (cancelled()) return;

      final streamUrl = proxy.registerOpenListMedia(
        source: source,
        filePath: nextTrack.filePath,
        fileName: nextTrack.fileName,
        knownSize: expectedSize,
      );

      // 顺手预热下一首的标签/封面/歌词缓存
      final existingTag = await MusicTagCache.load(
        nextTrack.filePath,
        expectedSizeBytes: expectedSize,
      );
      if (!cancelled() && existingTag == null) {
        final tags = await AudioTagReader.readFromStreamUrl(streamUrl);
        if (!cancelled() && tags != null && tags.hasAnyTag) {
          await MusicTagCache.save(
            filePath: nextTrack.filePath,
            sizeBytes: nextTrack.sizeBytes,
            title: tags.title,
            artist: tags.artist,
            album: tags.album,
            lyrics: tags.lyrics,
            formatLabel: nextTrack.formatLabel,
            coverBytes: tags.coverBytes,
          );
        }
      }

      if (existingAudio != null || cancelled()) return;

      await MusicAudioCache.cacheFromStreamUrl(
        streamUrl: streamUrl,
        track: nextTrack,
        maxBytes: _musicAudioCacheLimitMb * 1024 * 1024,
        pinnedPaths: _likedPathSet,
        isCancelled: cancelled,
      );
    } catch (_) {
      // 预缓存失败静默忽略，不影响当前播放
    }
  }

  Future<void> _readEmbeddedTagsFromLocalFile(
    int gen,
    File localFile,
    MusicTrack track,
  ) async {
    try {
      final builder = BytesBuilder(copy: false);
      await for (final chunk in localFile.openRead(0, AudioTagReader.maxProbeBytes)) {
        builder.add(chunk);
        if (builder.length >= AudioTagReader.maxProbeBytes) break;
      }
      final bytes = builder.takeBytes();
      if (_disposed || gen != _loadGeneration || bytes.isEmpty) return;
      final tags = AudioTagReader.parseFromBytes(bytes);
      _applyEmbeddedTags(gen, tags, track);
    } catch (_) {}
  }

  Future<void> _loadAndPlayIndex(int index) async {
    if (_disposed || index < 0 || index >= _queue.length) return;
    _cacheSaveTimer?.cancel();
    _cancelNextPrefetch();
    final gen = ++_loadGeneration;
    final track = _queue[index];

    _currentIndex = index;
    _position = Duration.zero;
    _duration = Duration.zero;
    _bufferedPosition = Duration.zero;
    _audioParams = null;
    _audioBitrateKbps = null;
    _metadataTitle = null;
    _metadataArtist = null;
    _metadataAlbum = null;
    _cachedSampleRateLabel = null;
    _cachedBitDepthLabel = null;
    _embeddedCoverBytes = null;
    _lyrics = ParsedLyrics.empty;
    _mpvRawLyrics = null;
    _tagRawLyrics = null;
    _externalRawLyrics = null;
    _cachedRawLyrics = null;
    _lrcFallbackAttempted = false;
    _tagCacheHit = false;
    _tagCacheProbeSaved = false;
    _coverBytesChanged = false;
    _lastError = null;
    _isLoading = true;
    _isBuffering = true;

    final expectedSize = track.sizeBytes > 0 ? track.sizeBytes : null;
    // 第一步：同步命中内存缓存则 0ms 立即渲染封面/背景/标题/时长/歌词
    final memCached = MusicTagCache.peekMemory(
      track.filePath,
      expectedSizeBytes: expectedSize,
    );
    if (memCached != null) {
      _applyTagCacheEntry(memCached);
    }
    _notifySafe();

    // 若内存未命中，立即读取本地磁盘缓存并渲染后再起播音频流
    if (memCached == null) {
      final diskCached = await MusicTagCache.load(
        track.filePath,
        expectedSizeBytes: expectedSize,
      );
      if (_disposed || gen != _loadGeneration) return;
      if (diskCached != null) {
        _applyTagCacheEntry(diskCached);
        _notifySafe();
      }
    }

    // 第二步：优先检测本地音频缓存（命中则 0 流量秒开本地文件）
    final localAudioFile = await MusicAudioCache.lookupLocalFile(
      track.filePath,
      expectedSizeBytes: expectedSize,
    );
    if (_disposed || gen != _loadGeneration) return;
    if (localAudioFile != null) {
      try {
        final player = _ensurePlayer();
        await player.open(localAudioFile.path, play: true);
        if (_disposed || gen != _loadGeneration) return;
        _isPlaying = true;
        _isLoading = false;
        _isBuffering = false;
        _notifySafe();
        _scheduleNextPrefetchIfEligible();
        if (!_tagCacheHit) {
          unawaited(_readEmbeddedTagsFromLocalFile(gen, localAudioFile, track));
        }
        return;
      } catch (_) {
        // 本地文件损坏或打开失败时平滑回退到代理流
      }
    }

    final proxy = _proxy;
    final source = _source;
    if (proxy == null || !proxy.isStarted) {
      _isLoading = false;
      _isBuffering = false;
      _isPlaying = false;
      _lastError = '本地分片代理未就绪';
      _notifySafe();
      return;
    }
    if (source == null || source.baseUrl.trim().isEmpty) {
      _isLoading = false;
      _isBuffering = false;
      _isPlaying = false;
      _lastError = '尚未配置 OpenList 连接';
      _notifySafe();
      return;
    }

    try {
      // 若无 Token 且具备账密，先尝试刷新登录态以减少代理层首次 401
      var activeSource = source;
      if ((activeSource.token == null || activeSource.token!.trim().isEmpty) &&
          activeSource.mode != SourceMode.webdav &&
          (activeSource.username?.isNotEmpty ?? false) &&
          (activeSource.password?.isNotEmpty ?? false) &&
          _api != null) {
        try {
          final token = await _api.login(
            baseUrl: activeSource.baseUrl.trim(),
            username: activeSource.username!,
            password: activeSource.password!,
          );
          if (_disposed || gen != _loadGeneration) return;
          activeSource = activeSource.copyWith(token: token);
          _source = activeSource;
          if (_onTokenRefreshed != null) {
            unawaited(_onTokenRefreshed!(token));
          }
        } catch (_) {
          // 忽略预登录异常，交由代理层回退处理
        }
      }

      final streamUrl = proxy.registerOpenListMedia(
        source: activeSource,
        filePath: track.filePath,
        fileName: track.fileName,
        knownSize: track.sizeBytes > 0 ? track.sizeBytes : null,
      );
      if (_disposed || gen != _loadGeneration) return;

      final player = _ensurePlayer();
      await player.open(streamUrl, play: true);
      if (_disposed || gen != _loadGeneration) return;
      _isPlaying = true;
      _isLoading = false;
      _notifySafe();

      // 若本地缓存未命中，并行异步提取内嵌封面与 Vorbis/ID3 标签（走本地代理首片缓存）
      if (!_tagCacheHit) {
        unawaited(_readEmbeddedTagsFromStream(gen, streamUrl, track));
      }
      // 边播边存：若开启音频缓存，复用同一条本地代理流静默落盘
      if (_musicAudioCacheLimitMb > 0) {
        unawaited(
          MusicAudioCache.cacheFromStreamUrl(
            streamUrl: streamUrl,
            track: track,
            maxBytes: _musicAudioCacheLimitMb * 1024 * 1024,
            pinnedPaths: _likedPathSet,
            isCancelled: () => _disposed || gen != _loadGeneration,
          ),
        );
      }
      _scheduleNextPrefetchIfEligible();
    } catch (e) {
      if (_disposed || gen != _loadGeneration) return;
      _isLoading = false;
      _isBuffering = false;
      _isPlaying = false;
      _lastError = '播放失败: $e';
      _notifySafe();
    }
  }

  Future<void> _readMpvMetadataAndBitrate(int gen, MusicTrack track) async {
    if (_disposed || gen != _loadGeneration) return;
    final player = _player;
    if (player == null) return;

    var changed = false;
    try {
      final rawBitrate = player.mpv.tryGetProperty('audio-bitrate');
      final kbps = _parseBitrateKbps(rawBitrate);
      if (kbps != null && kbps != _audioBitrateKbps) {
        _audioBitrateKbps = kbps;
        changed = true;
      }

      final rawMeta = player.mpv.tryGetProperty('metadata');
      if (rawMeta is Map) {
        final normalized = <String, String>{};
        rawMeta.forEach((k, v) {
          final key = k?.toString().trim().toLowerCase() ?? '';
          final val = v?.toString().trim() ?? '';
          if (key.isNotEmpty && val.isNotEmpty) {
            normalized.putIfAbsent(key, () => val);
          }
        });

        final title = normalized['title'];
        final artist = normalized['artist'] ?? normalized['album_artist'] ?? normalized['albumartist'];
        final album = normalized['album'];
        final rawLyrics = normalized['lyrics'] ??
            normalized['unsyncedlyrics'] ??
            normalized['lyric'];

        if (title != null && title != _metadataTitle) {
          _metadataTitle = title;
          changed = true;
        }
        if (artist != null && artist != _metadataArtist) {
          _metadataArtist = artist;
          changed = true;
        }
        if (album != null && album != _metadataAlbum) {
          _metadataAlbum = album;
          changed = true;
        }
        if (rawLyrics != null && rawLyrics.isNotEmpty) {
          _mpvRawLyrics = rawLyrics;
          final parsed = parseLrc(rawLyrics);
          if (parsed.isNotEmpty) {
            _lyrics = parsed;
            changed = true;
          }
        }
      }
    } catch (_) {}

    if (changed && !_disposed && gen == _loadGeneration) {
      _notifySafe();
      _scheduleCacheSave(gen, track);
    }

    // 若 mpv 内嵌标签与已解析标签均无歌词，则尝试加载同目录同名 .lrc
    if (_lyrics.isEmpty && !_lrcFallbackAttempted && !_tagCacheHit) {
      await _tryLoadExternalLrc(gen, track);
    }
  }

  Future<void> _readEmbeddedTagsFromStream(
    int gen,
    String streamUrl,
    MusicTrack track,
  ) async {
    final tags = await AudioTagReader.readFromStreamUrl(streamUrl);
    if (_disposed || gen != _loadGeneration) return;
    await _applyEmbeddedTags(gen, tags, track);
  }

  Future<void> _applyEmbeddedTags(
    int gen,
    EmbeddedAudioTags? tags,
    MusicTrack track,
  ) async {
    if (_disposed || gen != _loadGeneration) return;

    var changed = false;
    if (tags != null) {
      if (tags.hasCover) {
        _embeddedCoverBytes = tags.coverBytes;
        _coverBytesChanged = true;
        changed = true;
      }
      if ((_metadataTitle == null || _metadataTitle!.isEmpty) &&
          tags.title != null) {
        _metadataTitle = tags.title;
        changed = true;
      }
      if ((_metadataArtist == null || _metadataArtist!.isEmpty) &&
          tags.artist != null) {
        _metadataArtist = tags.artist;
        changed = true;
      }
      if ((_metadataAlbum == null || _metadataAlbum!.isEmpty) &&
          tags.album != null) {
        _metadataAlbum = tags.album;
        changed = true;
      }
      if (tags.lyrics != null && tags.lyrics!.trim().isNotEmpty) {
        _tagRawLyrics = tags.lyrics;
        // 仅在 mpv 未提供内嵌歌词时用标签解析器歌词兜底
        if (_mpvRawLyrics == null || _mpvRawLyrics!.trim().isEmpty) {
          final parsed = parseLrc(tags.lyrics!);
          if (parsed.isNotEmpty) {
            _lyrics = parsed;
            changed = true;
          }
        }
      }
    }

    if (changed && !_disposed && gen == _loadGeneration) {
      _notifySafe();
    }
    if (!_disposed && gen == _loadGeneration) {
      _scheduleCacheSave(gen, track, immediate: tags != null);
    }

    if (_lyrics.isEmpty &&
        (_mpvRawLyrics == null || _mpvRawLyrics!.trim().isEmpty) &&
        (_tagRawLyrics == null || _tagRawLyrics!.trim().isEmpty) &&
        !_lrcFallbackAttempted) {
      await _tryLoadExternalLrc(gen, track);
    }
  }

  Future<void> _tryLoadExternalLrc(int gen, MusicTrack track) async {
    if (_disposed || gen != _loadGeneration || _lrcFallbackAttempted) return;
    _lrcFallbackAttempted = true;

    final lrcPath = track.lrcPath?.trim();
    final source = _source;
    final api = _api;
    if (lrcPath == null || lrcPath.isEmpty || source == null || api == null) {
      return;
    }

    try {
      String? text;
      if (source.mode == SourceMode.webdav) {
        final base = source.baseUrl.trim().replaceAll(RegExp(r'/$'), '');
        final url = '$base$lrcPath';
        text = await _fetchText(
          url,
          username: source.username,
          password: source.password,
        );
      } else {
        var activeSource = source;
        try {
          final info = await api.getFileInfo(source: activeSource, path: lrcPath);
          if (info.rawUrl.trim().isNotEmpty) {
            text = await _fetchText(info.rawUrl.trim());
          }
        } on OpenListApiException catch (e) {
          if ((e.code == 401 || e.code == 403) &&
              (activeSource.username?.isNotEmpty ?? false) &&
              (activeSource.password?.isNotEmpty ?? false)) {
            final freshToken = await api.login(
              baseUrl: activeSource.baseUrl.trim(),
              username: activeSource.username!,
              password: activeSource.password!,
            );
            activeSource = activeSource.copyWith(token: freshToken);
            _source = activeSource;
            if (_onTokenRefreshed != null) {
              unawaited(_onTokenRefreshed!(freshToken));
            }
            final retryInfo =
                await api.getFileInfo(source: activeSource, path: lrcPath);
            if (retryInfo.rawUrl.trim().isNotEmpty) {
              text = await _fetchText(retryInfo.rawUrl.trim());
            }
          }
        }
      }

      if (_disposed || gen != _loadGeneration) return;
      if (text == null || text.trim().isEmpty) return;
      // 如果期间内嵌歌词已就绪，保持内嵌歌词优先
      if (_lyrics.isNotEmpty) return;

      final parsed = parseLrc(text);
      if (parsed.isNotEmpty) {
        _externalRawLyrics = text;
        _lyrics = parsed;
        _notifySafe();
        _scheduleCacheSave(gen, track, immediate: true);
      }
    } catch (_) {
      // 外挂歌词加载失败时静默忽略
    }
  }

  static Future<String?> _fetchText(
    String url, {
    String? username,
    String? password,
  }) async {
    final uri = Uri.tryParse(url);
    if (uri == null) return null;
    final client = HttpClient()..connectionTimeout = const Duration(seconds: 8);
    try {
      final req = await client.getUrl(uri).timeout(const Duration(seconds: 8));
      if ((username?.isNotEmpty ?? false) && (password?.isNotEmpty ?? false)) {
        final auth = base64Encode(utf8.encode('$username:$password'));
        req.headers.set(HttpHeaders.authorizationHeader, 'Basic $auth');
      }
      final resp = await req.close().timeout(const Duration(seconds: 8));
      if (resp.statusCode < 200 || resp.statusCode >= 300) {
        await resp.drain<void>().catchError((_) {});
        return null;
      }
      final builder = BytesBuilder(copy: false);
      await for (final chunk in resp) {
        builder.add(chunk);
        if (builder.length > 512 * 1024) break;
      }
      return utf8.decode(builder.takeBytes(), allowMalformed: true);
    } catch (_) {
      return null;
    } finally {
      client.close(force: true);
    }
  }

  Future<void> _handleTrackEnded() async {
    if (_disposed || _queue.isEmpty || _currentIndex < 0) return;
    if (_isLoading) return;
    final nextIdx = resolveNextTrackIndex(
      queueLength: _queue.length,
      currentIndex: _currentIndex,
      mode: _playMode,
      autoAdvance: true,
      random: _random,
    );
    if (nextIdx >= 0 && nextIdx < _queue.length) {
      await _loadAndPlayIndex(nextIdx);
    }
  }

  Future<void> play() async {
    if (_disposed || currentTrack == null) return;
    final player = _player;
    if (player == null || player.idle.value) {
      await _loadAndPlayIndex(_currentIndex);
      return;
    }
    player.play();
    _isPlaying = true;
    _notifySafe();
  }

  void pause() {
    if (_disposed) return;
    final player = _player;
    if (player != null) {
      player.pause();
    }
    if (_isPlaying) {
      _isPlaying = false;
      _notifySafe();
    }
  }

  /// 停止当前播放并归零进度（保留队列）。
  void stop() {
    if (_disposed) return;
    _cancelNextPrefetch();
    try {
      _player?.stop();
    } catch (_) {}
    _isPlaying = false;
    _isBuffering = false;
    _isLoading = false;
    _position = Duration.zero;
    _bufferedPosition = Duration.zero;
    _notifySafe();
  }

  void togglePlayPause() {
    if (_disposed || currentTrack == null) return;
    if (_isPlaying) {
      pause();
    } else {
      unawaited(play());
    }
  }

  Future<void> seek(Duration target) async {
    if (_disposed || currentTrack == null) return;
    final player = _player;
    if (player == null) return;
    final clamped = _duration > Duration.zero
        ? Duration(
            milliseconds:
                target.inMilliseconds.clamp(0, _duration.inMilliseconds),
          )
        : target;
    _position = clamped;
    _notifySafe();
    try {
      await player.seek(clamped, exact: true);
    } catch (_) {}
  }

  Future<void> next() async {
    if (_disposed || _queue.isEmpty) return;
    final idx = resolveNextTrackIndex(
      queueLength: _queue.length,
      currentIndex: _currentIndex,
      mode: _playMode,
      autoAdvance: false,
      random: _random,
    );
    if (idx >= 0) {
      await _loadAndPlayIndex(idx);
    }
  }

  Future<void> previous() async {
    if (_disposed || _queue.isEmpty) return;
    if (_position > const Duration(seconds: 3)) {
      await seek(Duration.zero);
      return;
    }
    final idx = resolvePreviousTrackIndex(
      queueLength: _queue.length,
      currentIndex: _currentIndex,
      mode: _playMode,
      random: _random,
    );
    if (idx >= 0) {
      await _loadAndPlayIndex(idx);
    }
  }

  void setPlayMode(MusicPlayMode mode) {
    if (_disposed || _playMode == mode) return;
    _playMode = mode;
    _onPlayModeChanged?.call(mode);
    _notifySafe();
    if (mode == MusicPlayMode.repeatOne) {
      _cancelNextPrefetch();
    } else {
      _cancelNextPrefetchTimerOnly();
      _scheduleNextPrefetchIfEligible();
    }
  }

  void cyclePlayMode() {
    setPlayMode(_playMode.next);
  }

  void _schedulePersistVolume(double value) {
    final cb = _onVolumeChanged;
    if (cb == null) return;
    _pendingPersistVolume = value;
    _volumePersistTimer?.cancel();
    _volumePersistTimer = Timer(const Duration(milliseconds: 300), () {
      _flushPersistVolume();
    });
  }

  void _flushPersistVolume() {
    _volumePersistTimer?.cancel();
    _volumePersistTimer = null;
    final pending = _pendingPersistVolume;
    _pendingPersistVolume = null;
    if (pending != null) {
      _onVolumeChanged?.call(pending);
    }
  }

  void setVolume(double value) {
    if (_disposed) return;
    final clamped = value.clamp(0.0, 100.0).toDouble();
    _volume = clamped;
    if (clamped > 0 && _isMuted) {
      _isMuted = false;
    }
    final player = _player;
    if (player != null) {
      player.setVolume(clamped);
      player.setMute(_isMuted);
    }
    _schedulePersistVolume(clamped);
    _notifySafe();
  }

  void toggleMute() {
    if (_disposed) return;
    _isMuted = !_isMuted;
    _player?.setMute(_isMuted);
    _notifySafe();
  }

  /// 停止播放并清空队列。
  void stopAndClose() {
    if (_disposed) return;
    _cacheSaveTimer?.cancel();
    _cancelNextPrefetch();
    _loadGeneration++;
    try {
      _player?.stop();
    } catch (_) {}
    _queue = const [];
    _currentIndex = -1;
    _isPlaying = false;
    _isBuffering = false;
    _isLoading = false;
    _position = Duration.zero;
    _duration = Duration.zero;
    _bufferedPosition = Duration.zero;
    _audioParams = null;
    _audioBitrateKbps = null;
    _metadataTitle = null;
    _metadataArtist = null;
    _metadataAlbum = null;
    _cachedSampleRateLabel = null;
    _cachedBitDepthLabel = null;
    _embeddedCoverBytes = null;
    _lyrics = ParsedLyrics.empty;
    _mpvRawLyrics = null;
    _tagRawLyrics = null;
    _externalRawLyrics = null;
    _cachedRawLyrics = null;
    _lrcFallbackAttempted = false;
    _tagCacheHit = false;
    _tagCacheProbeSaved = false;
    _coverBytesChanged = false;
    _lastError = null;
    _notifySafe();
  }

  void _notifySafe() {
    if (!_disposed) {
      notifyListeners();
    }
  }

  @override
  void dispose() {
    if (_disposed) return;
    _flushPersistVolume();
    _disposed = true;
    _cacheSaveTimer?.cancel();
    _cancelNextPrefetch();
    _loadGeneration++;
    for (final sub in _subs) {
      unawaited(sub.cancel());
    }
    _subs.clear();
    final player = _player;
    _player = null;
    if (player != null) {
      unawaited(player.dispose().catchError((_) {}));
    }
    super.dispose();
  }
}
