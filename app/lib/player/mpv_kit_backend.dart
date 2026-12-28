import 'dart:async';
import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:mpv_kit_video/mpv_kit_video.dart';

import 'player_backend.dart';
import 'subtitle_matcher.dart';

/// 基于 `mpv_kit_video`（Vulkan/D3D11 零拷贝纹理直出 + 满血 `libmpv v0.42.0`）的播放器后端。
///
/// 相比 Win32 子窗口 `HWND` + GDI+ 透明叠层：
/// - 画面直接渲染到 Flutter Texture（`GpuSurfaceTexture` DXGI 共享纹理）；
/// - 全部播放 UI / 浮层 / 右键菜单均由 Flutter 原生 ClearType 锐利渲染且无点击穿透；
/// - 内置 `libmpv` 已核验包含 `gpu-next`、`libplacebo`、`dovi`、`truehd`、`dts`、`hdmv_pgs_subtitle`、`libass`。
class MpvKitBackend implements PlayerBackend {
  final Player _player;
  final MpvVideoRenderer _requestedRenderer;
  MpvVideoController? _videoController;
  Future<MpvVideoController>? _initFuture;

  final List<String> _recentLogs = [];
  final StreamController<String> _logStreamCtrl =
      StreamController<String>.broadcast();
  final StreamController<bool> _playingCtrl =
      StreamController<bool>.broadcast();
  final StreamController<String> _errorCtrl =
      StreamController<String>.broadcast();
  final StreamController<List<MpvTrack>> _tracksCtrl =
      StreamController<List<MpvTrack>>.broadcast();
  final StreamController<double> _volumeCtrl =
      StreamController<double>.broadcast();
  final StreamController<bool> _mutedCtrl =
      StreamController<bool>.broadcast();
  final StreamController<MpvVideoEvent> _videoEventCtrl =
      StreamController<MpvVideoEvent>.broadcast();

  final List<StreamSubscription<dynamic>> _subs = [];
  bool _disposed = false;
  bool _hasActiveFile = false;
  String _aspectMode = 'auto';
  String _renderSummary = '初始化中';

  MpvKitBackend({
    bool enableHardwareAcceleration = true,
    String hwdecMode = 'auto',
    MpvVideoRenderer renderer = MpvVideoRenderer.auto,
    int? bufferSizeBytes,
    String preferredSubtitleLang = 'zh',
    String preferredAudioLang = 'auto',
    double subtitleScale = 1.0,
  })  : _requestedRenderer = renderer,
        _player = Player(
          options: {
            'vo': 'libmpv',
            'hwdec': enableHardwareAcceleration
                ? _resolveHwdec(hwdecMode)
                : 'no',
            'tone-mapping': 'bt.2446a',
            // 对齐 mpv_kit 0.1.10 默认值（mpv #17626）：目标纹理为 SDR 8bit，
            // 开启逐帧 hdr-compute-peak 会造成 gpu-next 渲染尖峰与掉帧。
            'hdr-compute-peak': 'no',
            if (_alangForPreference(preferredAudioLang).isNotEmpty)
              'alang': _alangForPreference(preferredAudioLang),
            if (SubtitleMatcher.slangForPreference(preferredSubtitleLang)
                .isNotEmpty)
              'slang': SubtitleMatcher.slangForPreference(preferredSubtitleLang),
            if (preferredSubtitleLang == 'off') 'sid': 'no',
            'secondary-sid': 'no',
            'sub-auto': 'no',
            'sub-scale': subtitleScale.clamp(0.5, 2.0).toStringAsFixed(2),
            if (Platform.isWindows) 'sub-font': 'Microsoft YaHei UI',
            if (bufferSizeBytes != null) 'demuxer-max-bytes': '$bufferSizeBytes',
            'demuxer-lavf-probesize': '33554432',
            'demuxer-lavf-analyzeduration': '10',
            'network-timeout': '30',
            'keep-open': 'yes',
          },
        ) {
    _player.setLogLevel('warn');
    _subs.add(_player.logs.listen((entry) {
      final line = '[${entry.level}] ${entry.prefix}: ${entry.text.trim()}';
      _appendLog(line);
    }));
    _subs.add(_player.errors.listen((err) {
      final msg = err.message.trim();
      if (msg.isNotEmpty) {
        _appendLog('[error] mpv: $msg');
        if (!_errorCtrl.isClosed) {
          _errorCtrl.add(msg);
        }
      }
    }));
    _subs.add(_player.paused.stream.listen((_) => _emitPlaying()));
    _subs.add(_player.idle.stream.listen((_) => _emitPlaying()));
    _subs.add(_player.tracks.stream.listen((tracks) {
      if (!_tracksCtrl.isClosed) {
        _tracksCtrl.add(tracks);
      }
    }));
    _subs.add(_player.volume.stream.listen((v) {
      if (!_volumeCtrl.isClosed) {
        _volumeCtrl.add(v);
      }
    }));
    _subs.add(_player.muted.stream.listen((m) {
      if (!_mutedCtrl.isClosed) {
        _mutedCtrl.add(m);
      }
    }));
    _subs.add(_player.decodeWarning.stream.listen((w) {
      if (w != null && w.isNotEmpty) {
        _appendLog('[warn] decode: $w');
      }
    }));
  }

  static String _resolveHwdec(String mode) {
    if (mode == 'no') return 'no';
    if (mode == 'copy') {
      return Platform.isWindows ? 'd3d11va-copy,auto-copy' : 'auto-copy';
    }
    if (Platform.isWindows) {
      return 'vulkan,d3d11va,d3d11va-copy,auto-safe';
    }
    return 'auto-safe';
  }

  static String _alangForPreference(String lang) {
    switch (lang) {
      case 'zh':
        return 'chi,zho,zh,zh-cn,zh-tw,cmn,yue';
      case 'en':
        return 'eng,en';
      case 'ja':
        return 'jpn,ja';
      case 'auto':
      default:
        return '';
    }
  }

  void _emitPlaying() {
    if (_playingCtrl.isClosed) return;
    _playingCtrl.add(isPlaying);
  }

  void _appendLog(String line) {
    _recentLogs.add(line);
    if (_recentLogs.length > 200) {
      _recentLogs.removeAt(0);
    }
    if (!_logStreamCtrl.isClosed) {
      _logStreamCtrl.add(line);
    }
  }

  /// 初始化零拷贝视频纹理控制器（幂等）。
  Future<MpvVideoController> ensureVideoController() {
    if (_videoController != null) {
      return Future.value(_videoController!);
    }
    return _initFuture ??= _createVideoController();
  }

  Future<MpvVideoController> _createVideoController() async {
    final controller = await MpvVideoController.create(
      _player,
      renderer: _requestedRenderer,
    );
    if (_disposed) {
      await controller.dispose();
      throw StateError('MpvKitBackend already disposed');
    }
    _videoController = controller;
    _renderSummary = controller.reason.isNotEmpty
        ? controller.reason
        : controller.backend.name;
    _appendLog('[info] renderer: $_renderSummary');
    _subs.add(controller.events.listen((event) {
      if (event.kind == MpvVideoEventKind.softwareFallback ||
          event.kind == MpvVideoEventKind.renderError ||
          event.kind == MpvVideoEventKind.deviceLost ||
          event.kind == MpvVideoEventKind.gpuTimeout) {
        _appendLog('[warn] video_event: $event');
      }
      if (!_videoEventCtrl.isClosed) {
        _videoEventCtrl.add(event);
      }
    }));
    return controller;
  }

  Player get rawPlayer => _player;
  MpvVideoController? get videoController => _videoController;
  String get renderSummary => _renderSummary;
  String get aspectMode => _aspectMode;
  List<String> get recentLogs => List.unmodifiable(_recentLogs);

  Stream<String> get logStream => _logStreamCtrl.stream;
  Stream<String> get errorStream => _errorCtrl.stream;
  Stream<double> get rateStream => _player.speed.stream;
  Stream<Duration> get bufferedPositionStream => _player.bufferedPosition.stream;
  Stream<List<MpvTrack>> get tracksStream => _tracksCtrl.stream;
  Stream<bool> get mutedStream => _mutedCtrl.stream;
  Stream<MpvVideoParams?> get videoParamsStream => _player.videoParams.stream;
  Stream<String?> get hwdecStream => _player.hwdecCurrent.stream;
  Stream<String?> get decodeWarningStream => _player.decodeWarning.stream;
  Stream<MpvVideoEvent> get videoEventStream => _videoEventCtrl.stream;
  Stream<bool> get completedStream => _player.completed.stream;

  @override
  Stream<Duration> get positionStream => _player.position.stream;
  @override
  Stream<Duration> get durationStream => _player.duration.stream;
  @override
  Stream<bool> get playingStream => _playingCtrl.stream;
  @override
  Stream<bool> get bufferingStream => _player.buffering.stream;
  @override
  Stream<double> get volumeStream => _volumeCtrl.stream;

  Duration get currentPosition => _player.position.value;
  Duration get currentDuration => _player.duration.value;
  Duration get currentBufferedPosition => _player.bufferedPosition.value;
  bool get isPlaying => _hasActiveFile && !_player.paused.value && !_player.idle.value;
  bool get isBuffering => _player.buffering.value;
  bool get isCompleted => _player.completed.value;
  bool get hasVideoParams => (_player.videoParams.value?.width ?? 0) > 0;
  bool get isMuted => _player.muted.value;
  double get currentRate => _player.speed.value;
  double get currentVolume => _player.volume.value;
  String? get currentHwdec => _player.hwdecCurrent.value;
  String? get currentAudioTrackId => _player.audioTrack.value?.toString() ?? 'no';
  String? get currentSubtitleTrackId =>
      _player.subtitleTrack.value?.toString() ?? 'no';
  MpvVideoParams? get currentVideoParams => _player.videoParams.value;

  @override
  Future<void> open(String localStreamUrl, {Duration? startPosition}) async {
    await ensureVideoController();
    if (_disposed) return;
    _hasActiveFile = true;
    await _player.open(
      localStreamUrl,
      play: true,
      start: startPosition,
    );
    _emitPlaying();
  }

  @override
  Future<void> play() async {
    if (_disposed) return;
    _player.play();
    _emitPlaying();
  }

  @override
  Future<void> pause() async {
    if (_disposed) return;
    _player.pause();
    _emitPlaying();
  }

  Future<void> playOrPause() async {
    if (_disposed) return;
    _player.playOrPause();
    _emitPlaying();
  }

  @override
  Future<void> seek(Duration position, {bool exact = false}) async {
    if (_disposed) return;
    await _player.seek(position, exact: exact);
  }

  @override
  Future<void> setRate(double rate) async {
    if (_disposed) return;
    _player.setSpeed(rate.clamp(0.25, 4.0));
  }

  @override
  Future<void> setVolume(double volume) async {
    if (_disposed) return;
    final clamped = volume.clamp(0.0, 100.0);
    _player.setVolume(clamped);
    if (clamped > 0 && _player.muted.value) {
      _player.setMute(false);
    }
  }

  Future<void> setMuted(bool muted) async {
    if (_disposed) return;
    _player.setMute(muted);
  }

  /// 设置画面比例模式：`auto` / `16:9` / `4:3` / `21:9` / `stretch`（铺满）。
  Future<void> setAspectMode(String mode) async {
    if (_disposed) return;
    _aspectMode = mode;
    switch (mode) {
      case 'stretch':
        _player.mpv.setProperty('keepaspect', 'no');
        _player.mpv.setProperty('video-aspect-override', -1.0);
        break;
      case '16:9':
      case '4:3':
      case '21:9':
        _player.mpv.setProperty('keepaspect', 'yes');
        _player.mpv.setProperty('video-aspect-override', mode);
        break;
      case 'auto':
      default:
        _aspectMode = 'auto';
        _player.mpv.setProperty('keepaspect', 'yes');
        _player.mpv.setProperty('video-aspect-override', -1.0);
        break;
    }
  }

  static bool _rawBool(Map<String, Object?> raw, String key) {
    final v = raw[key];
    return v == true || v == 'yes' || v == 'true' || v == 1;
  }

  MediaTrackInfo _toTrackInfo(MpvTrack t, {required String fallbackPrefix}) {
    final title = (t.title ?? '').trim();
    final raw = t.raw;
    return MediaTrackInfo(
      id: t.id.toString(),
      title: title.isEmpty ? '$fallbackPrefix ${t.id}' : title,
      language: (t.lang ?? '').trim(),
      codec: (t.codec ?? '').trim(),
      isDefault: t.isDefault || _rawBool(raw, 'default'),
      isForced: _rawBool(raw, 'forced'),
      isHearingImpaired: _rawBool(raw, 'hearing-impaired'),
      isExternal: t.external || _rawBool(raw, 'external'),
      externalFilename: (raw['external-filename'] as String? ?? '').trim(),
    );
  }

  @override
  Future<List<MediaTrackInfo>> getAudioTracks() async {
    return _player.tracks.value
        .where((t) => t.type == MpvTrackType.audio && t.id >= 0)
        .map((t) => _toTrackInfo(t, fallbackPrefix: '音轨'))
        .toList();
  }

  @override
  Future<void> selectAudioTrack(String trackId) async {
    if (_disposed) return;
    if (trackId == 'no') {
      _player.selectTrack(MpvTrackType.audio, null);
      return;
    }
    if (trackId == 'auto') {
      _player.mpv.setProperty('aid', 'auto');
      return;
    }
    final parsed = int.tryParse(trackId);
    if (parsed != null) {
      _player.selectTrack(MpvTrackType.audio, parsed);
    }
  }

  @override
  Future<List<MediaTrackInfo>> getSubtitleTracks() async {
    final real = _player.tracks.value
        .where((t) => t.type == MpvTrackType.sub && t.id >= 0)
        .map((t) => _toTrackInfo(t, fallbackPrefix: '字幕'))
        .toList();
    return [
      const MediaTrackInfo(id: 'no', title: '关闭字幕', language: ''),
      ...real,
    ];
  }

  void _ensureNoSecondarySubtitle() {
    try {
      _player.mpv.setProperty('secondary-sid', 'no');
    } catch (_) {}
  }

  @override
  Future<void> selectSubtitleTrack(String trackId) async {
    if (_disposed) return;
    _ensureNoSecondarySubtitle();
    if (trackId == 'no') {
      _player.selectTrack(MpvTrackType.sub, null);
      return;
    }
    if (trackId == 'auto') {
      _player.mpv.setProperty('sid', 'auto');
      return;
    }
    final parsed = int.tryParse(trackId);
    if (parsed != null) {
      _player.selectTrack(MpvTrackType.sub, parsed);
    }
  }

  @override
  Future<void> loadExternalSubtitle(
    String urlOrPath, {
    String? title,
    String? language,
  }) async {
    if (_disposed) return;
    // 切换外挂字幕前强制关闭内嵌主/副字幕，防止双字幕重叠
    _ensureNoSecondarySubtitle();
    _player.selectTrack(MpvTrackType.sub, null);
    await _player.addSubtitle(urlOrPath, select: true);
    _appendLog('[info] sub-add: ${title ?? urlOrPath}');
  }

  /// 更新 `slang` 字幕语言偏好（原地切集或设置变更后生效）。
  void setPreferredSubtitleLang(String lang) {
    if (_disposed) return;
    final slang = SubtitleMatcher.slangForPreference(lang);
    try {
      _player.mpv.setProperty('slang', slang);
      if (lang == 'off') {
        _player.selectTrack(MpvTrackType.sub, null);
      }
    } catch (_) {}
  }

  /// 更新 `alang` 音轨语言偏好（原地切集或设置变更后生效）。
  void setPreferredAudioLang(String lang) {
    if (_disposed) return;
    try {
      _player.mpv.setProperty('alang', _alangForPreference(lang));
    } catch (_) {}
  }

  /// 更新 `sub-scale` 字幕缩放倍率。
  void setSubtitleScale(double scale) {
    if (_disposed) return;
    try {
      _player.mpv.setProperty('sub-scale', scale.clamp(0.5, 2.0));
    } catch (_) {}
  }

  /// 通过 `mpv` `screenshot-to-file <path> video` 轻量保存当前帧作为历史 16:9 预览图。
  Future<bool> captureThumbnail(String filePath) async {
    if (_disposed || filePath.isEmpty || !_hasActiveFile) return false;
    try {
      final parent = File(filePath).parent;
      if (!await parent.exists()) {
        await parent.create(recursive: true);
      }
      await _player.screenshotToFile(filePath, includeSubtitles: false);
      final ok = await File(filePath).exists();
      if (ok) {
        _appendLog('[info] thumb saved: $filePath');
      }
      return ok;
    } catch (e) {
      debugPrint('captureThumbnail failed: $e');
      return false;
    }
  }

  @override
  Future<void> dispose() async {
    if (_disposed) return;
    _disposed = true;
    _hasActiveFile = false;
    for (final s in _subs) {
      await s.cancel();
    }
    _subs.clear();
    try {
      // Player.dispose 会自动先触发 MpvVideoController 的 dispose hook，再销毁 mpv core
      await _player.dispose();
    } catch (e) {
      debugPrint('MpvKitBackend dispose error: $e');
    }
    await _logStreamCtrl.close();
    await _playingCtrl.close();
    await _errorCtrl.close();
    await _tracksCtrl.close();
    await _volumeCtrl.close();
    await _mutedCtrl.close();
    await _videoEventCtrl.close();
  }
}
