import 'dart:async';
import 'dart:io';

import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:mpv_kit_video/mpv_kit_video.dart';
import 'package:window_manager/window_manager.dart';

import '../../../core/network/openlist_api.dart';
import '../../../core/network/proxy_bridge.dart';
import '../../../models/player_episode_item.dart';
import '../../../models/source_config.dart';
import '../../../player/diagnostics_overlay.dart';
import '../../../player/mpv_kit_backend.dart';
import '../../../player/playback_stutter_monitor.dart';
import '../../../player/player_backend.dart';
import '../../../player/subtitle_matcher.dart';
import '../../theme/rw_glass.dart';
import '../../theme/rw_theme_tokens.dart';
import '../../../core/utils/media_utils.dart';
import 'player_controls.dart';
import 'smooth_mpv_surface.dart';
import '../shell/window_caption_buttons.dart';

enum _PopoverKind { episodes, speed, audio, subtitle, volume, settings }

enum _ContextSubmenuKind { none, episodes, audio, subtitle, speed, aspect }

/// 桌面端视频播放页（方案 B：`mpv_kit_video` 零拷贝纹理直出 + 纯 Flutter B 站风格 UI，无弹幕）。
///
/// 核心特性：
/// - 全部控制栏、浮层、右键菜单均为纯 Flutter 原生清晰渲染，独立层级 + `HitTestBehavior.opaque` 彻底杜绝点击穿透；
/// - 诊断面板默认关闭，移除顶栏诊断按钮，入口统一收进视频内右键菜单并保留 `Tab` 快捷键；
/// - 顶底栏 200ms 丝滑淡入滑出、可配置隐藏态 2px 细进度线、悬停增粗进度条与时间预览气泡；
/// - 0ms 单击播停 + 260ms 无感双击全屏、短按 `←`/`→` 进退 5s、长按 `→` >300ms 临时 2.0x 倍速；
/// - 保留默认中文字幕优先级、同剧集目录字幕记忆与本地 16:9 历史预览截帧。
class DesktopPlayerPage extends StatefulWidget {
  final ProxyBridge proxy;
  final OpenListApiClient api;
  final OpenListSource source;
  final String filePath;
  final OpenListEntry entry;
  final List<OpenListEntry> siblingSubtitles;
  final List<OpenListEntry> siblingVideos;
  final List<PlayerEpisodeItem>? episodeItems;
  final String? thumbPath;
  final Future<String> Function(String filePath)? resolveThumbPath;
  final Future<List<OpenListEntry>> Function(String dirPath)?
      loadSiblingSubtitles;
  final PlaybackProgress? initialProgress;
  final Map<String, PlaybackProgress> initialProgressMap;
  final SeriesSubtitlePref? initialSubtitlePref;
  final double initialVolume;
  final ValueChanged<double>? onVolumeChanged;
  final bool showMiniProgressWhenHidden;
  final String preferredSubtitleLang;
  final String preferredAudioLang;
  final double subtitleScale;
  final String hwdecMode;
  final bool autoPlayNextEpisode;
  final Future<void> Function(PlaybackProgress progress) onSaveProgress;
  final Future<void> Function(String filePath, SeriesSubtitlePref pref)?
      onSaveSubtitlePref;

  const DesktopPlayerPage({
    super.key,
    required this.proxy,
    required this.api,
    required this.source,
    required this.filePath,
    required this.entry,
    required this.siblingSubtitles,
    this.siblingVideos = const [],
    this.episodeItems,
    this.thumbPath,
    this.resolveThumbPath,
    this.loadSiblingSubtitles,
    this.initialProgress,
    this.initialProgressMap = const {},
    this.initialSubtitlePref,
    this.initialVolume = LocalAppState.defaultPlayerVolume,
    this.onVolumeChanged,
    this.showMiniProgressWhenHidden = false,
    this.preferredSubtitleLang = 'zh',
    this.preferredAudioLang = LocalAppState.defaultPreferredAudioLang,
    this.subtitleScale = LocalAppState.defaultSubtitleScale,
    this.hwdecMode = LocalAppState.defaultHwdecMode,
    this.autoPlayNextEpisode = true,
    required this.onSaveProgress,
    this.onSaveSubtitlePref,
  });

  @override
  State<DesktopPlayerPage> createState() => _DesktopPlayerPageState();
}

class _DesktopPlayerPageState extends State<DesktopPlayerPage>
    with WindowListener {
  final GlobalKey _stackKey = GlobalKey();
  final Map<_PopoverKind, GlobalKey> _anchorKeys = {
    for (final k in _PopoverKind.values) k: GlobalKey(),
  };

  MpvKitBackend? _backend;
  MpvVideoController? _videoController;
  PlaybackStutterMonitor? _stutterMonitor;

  // 当前播放集与剧集列表状态（原地切集时直接更新，不 pop/push 路由）
  late String _currentFilePath;
  late OpenListEntry _currentEntry;
  late List<PlayerEpisodeItem> _episodes;
  late int _currentEpisodeIndex;
  late List<OpenListEntry> _currentSiblingSubtitles;
  late Map<String, PlaybackProgress> _progressMap;
  SeriesSubtitlePref? _currentSeriesPref;
  String? _currentThumbPath;
  bool _switchingEpisode = false;
  bool _fullScreenToggleInFlight = false;
  DateTime? _lastFullScreenChangeAt;
  bool _eofHandledForCurrent = false;
  Timer? _nextEpisodeTimer;
  Timer? _volumePersistTimer;
  double? _pendingPersistVolume;
  int _nextEpisodeCountdown = 0;

  final FocusNode _focusNode = FocusNode();
  Timer? _progressTimer;
  Timer? _diagTimer;
  Timer? _hideControlsTimer;
  Timer? _exitHideTimer;
  Timer? _popoverCloseTimer;
  Timer? _rightHoldTimer;
  Timer? _bufferingDelayTimer;
  Timer? _osdTimer;
  Timer? _noticeTimer;

  Duration _position = Duration.zero;
  Duration _lastMovingPosition = Duration.zero;
  Duration _duration = Duration.zero;
  Duration _buffered = Duration.zero;
  bool _playing = false;
  bool _initialLoading = true;
  bool _cacheBuffering = false;
  bool _showBufferingIndicator = false;
  bool _muted = false;
  double _rate = 1.0;
  double _volume = 100.0;
  double _lastNonZeroVolume = 100.0;
  String _aspectMode = 'auto';
  bool _isFullScreen = false;
  bool _showOverlay = false; // 默认关闭实时诊断浮层
  bool _showControls = true;
  bool _pointerInside = false;
  bool _windowFocused = true;
  bool _draggingProgress = false;
  bool _dialogOpen = false;
  bool _closing = false;
  bool _autoSubtitleEvaluated = false;
  bool _autoSubtitleInFlight = false;
  bool _userSelectedSubtitle = false;
  String _lastEvaluatedSubSignature = '';
  String? _lastAppliedAutoTarget;
  bool _capturedInitialThumb = false;
  DateTime _lastThumbCapture = DateTime.fromMillisecondsSinceEpoch(0);
  int _centerPulseId = 0;
  bool _centerPulsePlaying = true;
  DateTime? _lastVideoTapAt;
  Offset? _lastVideoTapPos;
  bool? _playingBeforeLastTap;

  // 长按 → 临时 2.0x 倍速状态
  bool _rightKeyDown = false;
  bool _speedHoldActive = false;
  double _rateBeforeHold = 1.0;

  // 悬停浮层与右键菜单状态
  _PopoverKind? _activePopover;
  double _popoverRightOffset = 20;
  Offset? _contextMenuPos;
  _ContextSubmenuKind _contextSubmenu = _ContextSubmenuKind.none;

  List<MediaTrackInfo> _audioTracks = const [];
  List<MediaTrackInfo> _subtitleTracks = const [];
  String _activeAudioId = 'no';
  String _activeSubtitleId = 'no';
  String? _activeExternalSubName;

  DiagnosticsSnapshot _diagSnap = const DiagnosticsSnapshot();
  String? _osdText;
  String? _fatalError;
  String? _nonFatalNotice;
  Offset? _lastHoverPosition;

  final List<StreamSubscription<dynamic>> _subs = [];

  bool get _isDesktop =>
      Platform.isWindows || Platform.isMacOS || Platform.isLinux;

  bool get _hasOverlayPopup =>
      _activePopover != null || _contextMenuPos != null || _dialogOpen;

  bool get _isMultiEpisode => _episodes.length > 1 && _currentEpisodeIndex >= 0;
  bool get _hasPrevEpisode => _isMultiEpisode && _currentEpisodeIndex > 0;
  bool get _hasNextEpisode =>
      _isMultiEpisode && _currentEpisodeIndex < _episodes.length - 1;

  int get _currentEpisodeDisplayNumber {
    if (_currentEpisodeIndex >= 0 && _currentEpisodeIndex < _episodes.length) {
      return _episodes[_currentEpisodeIndex].displayNumber(_currentEpisodeIndex);
    }
    return _currentEpisodeIndex + 1;
  }

  @override
  void initState() {
    super.initState();
    _currentFilePath = LocalAppState.normalizePath(widget.filePath);
    _currentEntry = widget.entry;
    _currentSiblingSubtitles =
        List<OpenListEntry>.from(widget.siblingSubtitles);
    _currentSeriesPref = widget.initialSubtitlePref;
    _currentThumbPath = widget.thumbPath;
    _volume = widget.initialVolume.clamp(0.0, 100.0).toDouble();
    _lastNonZeroVolume = _volume > 0 ? _volume : LocalAppState.defaultPlayerVolume;
    _progressMap = Map<String, PlaybackProgress>.from(widget.initialProgressMap);
    if (widget.initialProgress != null) {
      _progressMap[LocalAppState.progressKey(_currentFilePath)] =
          widget.initialProgress!;
    }
    final parentDir = MediaUtils.parentPath(_currentFilePath);
    if (widget.episodeItems != null && widget.episodeItems!.isNotEmpty) {
      // 直接沿用传入顺序与真实 filePath / episodeNumber，不再二次 naturalCompare 重排
      _episodes = List<PlayerEpisodeItem>.from(widget.episodeItems!);
    } else if (widget.siblingVideos.isNotEmpty) {
      _episodes = MediaUtils.sortVideosNaturally(widget.siblingVideos)
          .map(
            (v) => PlayerEpisodeItem.fromOpenListEntry(v, dirPath: parentDir),
          )
          .toList();
    } else {
      _episodes = <PlayerEpisodeItem>[
        PlayerEpisodeItem.fromOpenListEntry(widget.entry, dirPath: parentDir),
      ];
    }
    _currentEpisodeIndex =
        PlayerEpisodeItem.findIndexByPath(_episodes, _currentFilePath);
    if (_isDesktop) {
      windowManager.addListener(this);
    }
    _syncFullScreenState();
    _initPlayback();
    _progressTimer = Timer.periodic(
      const Duration(seconds: 5),
      (_) => _persistProgress(),
    );
    _diagTimer = Timer.periodic(const Duration(seconds: 1), (_) {
      if (!mounted) return;
      final snap = widget.proxy.getDiagnostics();
      if (_showBufferingIndicator) {
        setState(() => _diagSnap = snap);
      } else {
        _diagSnap = snap;
      }
    });
  }

  @override
  void onWindowBlur() {
    _windowFocused = false;
    _pointerInside = false;
    _scheduleExitHide();
  }

  @override
  void onWindowFocus() {
    _windowFocused = true;
  }

  @override
  void onWindowEnterFullScreen() {
    if (!mounted) return;
    if (_isFullScreen) return;
    setState(() => _isFullScreen = true);
  }

  @override
  void onWindowLeaveFullScreen() {
    if (!mounted) return;
    if (!_isFullScreen) return;
    setState(() => _isFullScreen = false);
  }

  Future<void> _initPlayback() async {
    final backend = MpvKitBackend(
      enableHardwareAcceleration: widget.hwdecMode != 'no',
      hwdecMode: widget.hwdecMode,
      renderer: MpvVideoRenderer.auto,
      preferredSubtitleLang: widget.preferredSubtitleLang,
      preferredAudioLang: widget.preferredAudioLang,
      subtitleScale: widget.subtitleScale,
    );
    _backend = backend;

    _subs.add(backend.positionStream.listen((d) {
      if (!mounted) return;
      final moved = d != _lastMovingPosition && d > Duration.zero;
      if (moved) {
        _lastMovingPosition = d;
        _initialLoading = false;
        if (!backend.isBuffering) {
          _cacheBuffering = false;
        }
        _syncBufferingIndicator();
      }
      setState(() {
        _position = d;
        if (_playing && d > Duration.zero && _fatalError != null) {
          _fatalError = null;
        }
      });
      if (!_capturedInitialThumb && d.inSeconds >= 3) {
        _capturedInitialThumb = true;
        unawaited(_captureThumbIfNeeded(force: true));
      }
    }));
    _subs.add(backend.videoParamsStream.listen((vp) {
      if (!mounted) return;
      if ((vp?.width ?? 0) > 0 && _initialLoading) {
        _initialLoading = false;
        _cacheBuffering = backend.isBuffering;
        _syncBufferingIndicator();
      }
    }));
    _subs.add(backend.durationStream.listen((d) {
      if (mounted) setState(() => _duration = d);
    }));
    _subs.add(backend.bufferedPositionStream.listen((d) {
      if (mounted) setState(() => _buffered = d);
    }));
    _subs.add(backend.playingStream.listen((v) {
      if (!mounted) return;
      setState(() => _playing = v);
      if (v) {
        if (backend.hasVideoParams) {
          _initialLoading = false;
        }
        _cacheBuffering = backend.isBuffering;
        _syncBufferingIndicator();
        _resetHideTimer(showNow: false);
      } else {
        if (_position.inSeconds >= 2) {
          unawaited(_captureThumbIfNeeded());
        }
      }
    }));
    _subs.add(backend.completedStream.listen((completed) {
      if (!mounted || !completed || _closing || _switchingEpisode) return;
      if (_eofHandledForCurrent) return;
      if (_duration < const Duration(seconds: 3) ||
          _position < const Duration(seconds: 1)) {
        return;
      }
      _eofHandledForCurrent = true;
      unawaited(_persistProgress(forceCompleted: true));
      if (widget.autoPlayNextEpisode && _hasNextEpisode) {
        _startNextEpisodeCountdown();
      }
    }));
    _subs.add(backend.bufferingStream.listen((v) {
      if (!mounted) return;
      _cacheBuffering = v;
      _syncBufferingIndicator();
    }));
    _subs.add(backend.rateStream.listen((r) {
      if (mounted) setState(() => _rate = r);
    }));
    _subs.add(backend.volumeStream.listen((v) {
      if (!mounted) return;
      setState(() {
        _volume = v;
        if (v > 0) _lastNonZeroVolume = v;
      });
    }));
    _subs.add(backend.mutedStream.listen((m) {
      if (mounted) setState(() => _muted = m);
    }));
    _subs.add(backend.errorStream.listen((msg) {
      if (!mounted || msg.isEmpty) return;
      final low = msg.toLowerCase();
      if (low.contains('property not found')) {
        _showNonFatalNotice('提示：$msg');
      } else {
        setState(() => _fatalError = msg);
      }
    }));
    _subs.add(backend.videoEventStream.listen((event) {
      if (!mounted) return;
      if (event.kind == MpvVideoEventKind.softwareFallback) {
        _showNonFatalNotice('提示：GPU 零拷贝不可用，已回退软件渲染');
      } else if (event.kind == MpvVideoEventKind.deviceLost) {
        setState(() => _fatalError = 'GPU 设备丢失：${event.message}');
      }
    }));
    _subs.add(backend.tracksStream.listen((tracks) async {
      if (!mounted) return;
      final audio = await backend.getAudioTracks();
      final subs = await backend.getSubtitleTracks();
      if (!mounted) return;
      final prevSubId = _activeSubtitleId;
      final currentSubId = backend.currentSubtitleTrackId ?? 'no';
      setState(() {
        _audioTracks = audio;
        _subtitleTracks = subs;
        _activeAudioId = backend.currentAudioTrackId ?? 'no';
        _activeSubtitleId = currentSubId;
      });
      if (!_userSelectedSubtitle && !_autoSubtitleInFlight && tracks.isNotEmpty) {
        final sig = _buildSubtitleSignature(subs);
        final driftedFromAuto = _autoSubtitleEvaluated &&
            _lastAppliedAutoTarget != null &&
            !_lastAppliedAutoTarget!.startsWith('ext:') &&
            _activeExternalSubName == null &&
            currentSubId != _lastAppliedAutoTarget &&
            (currentSubId != prevSubId || sig != _lastEvaluatedSubSignature);
        if (!_autoSubtitleEvaluated ||
            sig != _lastEvaluatedSubSignature ||
            driftedFromAuto) {
          _lastEvaluatedSubSignature = sig;
          _autoSubtitleEvaluated = true;
          unawaited(_applyAutoSubtitle(subs));
        }
      }
    }));

    try {
      final controller = await backend.ensureVideoController();
      if (!mounted || _closing) return;
      setState(() => _videoController = controller);

      final streamUrl = widget.proxy.registerOpenListMedia(
        source: widget.source,
        filePath: _currentFilePath,
        fileName: _currentEntry.name,
        knownSize: _currentEntry.size > 0 ? _currentEntry.size : null,
      );
      final initProg = _progressMap[LocalAppState.progressKey(_currentFilePath)];
      final initRatio = (initProg != null && initProg.durationMs > 0)
          ? initProg.positionMs / initProg.durationMs
          : 0.0;
      final resumeMs = (initProg != null && initRatio < 0.92)
          ? initProg.positionMs
          : 0;
      final startPos =
          resumeMs > 5000 ? Duration(milliseconds: resumeMs) : null;
      _resetHideTimer(showNow: true);
      _syncBufferingIndicator();
      await backend.setVolume(_volume);
      if (_volume <= 0) {
        await backend.setMuted(true);
        if (mounted) setState(() => _muted = true);
      }
      await backend.open(streamUrl, startPosition: startPos);
      if (!mounted || _closing) return;
      _stutterMonitor?.dispose();
      _stutterMonitor = PlaybackStutterMonitor(
        backend: backend,
        diagnosticsProvider: () => widget.proxy.getDiagnostics(),
        fileName: _currentEntry.name,
        hwdecMode: widget.hwdecMode,
      )..start();
      _cacheBuffering = backend.isBuffering;
      if (backend.hasVideoParams) {
        _initialLoading = false;
      }
      _syncBufferingIndicator();
    } catch (e) {
      if (mounted) {
        _initialLoading = false;
        _cacheBuffering = false;
        _syncBufferingIndicator();
        setState(() {
          _fatalError = '起播失败: $e';
        });
      }
    }
  }

  /// 统一收敛居中缓冲指示显示：
  /// - 仅在首帧尚未就绪 (`_initialLoading`) 或真实发生 `paused-for-cache` (`_cacheBuffering`) 时触发；
  /// - 延迟 350ms 出现防止瞬时闪屏；一旦恢复播放或出画立即隐藏，正常播放绝不遮挡画面。
  void _syncBufferingIndicator() {
    final shouldBuffer = !_closing &&
        _fatalError == null &&
        (_cacheBuffering || _initialLoading);
    if (!shouldBuffer) {
      _bufferingDelayTimer?.cancel();
      _bufferingDelayTimer = null;
      if (_showBufferingIndicator && mounted) {
        setState(() => _showBufferingIndicator = false);
      } else {
        _showBufferingIndicator = false;
      }
      return;
    }
    if (_showBufferingIndicator || _bufferingDelayTimer != null) return;
    _bufferingDelayTimer = Timer(const Duration(milliseconds: 350), () {
      _bufferingDelayTimer = null;
      if (!mounted || _closing || _fatalError != null) return;
      final stillBuffering = _cacheBuffering || _initialLoading;
      if (stillBuffering && !_showBufferingIndicator) {
        setState(() {
          _diagSnap = widget.proxy.getDiagnostics();
          _showBufferingIndicator = true;
        });
      }
    });
  }

  String _buildSubtitleSignature(List<MediaTrackInfo> tracks) {
    final real = tracks.where((t) {
      if (t.id == 'no' || t.id == 'auto') return false;
      // 避免自己挂载同目录外挂字幕产生的 track-list 变化重复触发重算
      if (_activeExternalSubName != null && t.isExternal) return false;
      return true;
    });
    return real
        .map(
          (t) =>
              '${t.id}|${t.language}|${t.title}|${t.codec}|${t.isDefault}|${t.isForced}|${t.isHearingImpaired}|${t.isExternal}|${t.externalFilename}',
        )
        .join(';;');
  }

  Future<void> _applyAutoSubtitle(List<MediaTrackInfo> subtitleTracks) async {
    final backend = _backend;
    if (backend == null || _userSelectedSubtitle || _autoSubtitleInFlight) {
      return;
    }
    _autoSubtitleInFlight = true;
    try {
      // 若当前已自动加载某同目录外挂，则排除该外挂对应的 mpv track，避免重复评分与重载
      final candidates = subtitleTracks.where((t) {
        if (t.id == 'no' || t.id == 'auto') return false;
        if (_activeExternalSubName != null && t.isExternal) return false;
        return true;
      }).toList();
      final pick = SubtitleMatcher.pickAutoSubtitle(
        videoFileName: _currentEntry.name,
        embeddedTracks: candidates,
        siblingSubtitles: _currentSiblingSubtitles,
        seriesPref: _currentSeriesPref,
        preferredLang: widget.preferredSubtitleLang,
      );
      if (!mounted || _closing || _userSelectedSubtitle) return;
      final currentSid = backend.currentSubtitleTrackId ?? 'no';
      if (pick.externalSubtitle != null) {
        final targetExt = pick.externalSubtitle!;
        _lastAppliedAutoTarget = 'ext:${targetExt.name}';
        if (_activeExternalSubName != targetExt.name) {
          await _loadSiblingExternalSubtitle(targetExt);
        }
      } else if (pick.embeddedTrackId != null) {
        final targetId = pick.embeddedTrackId!;
        _lastAppliedAutoTarget = targetId;
        if (_activeExternalSubName != null || currentSid != targetId) {
          _activeExternalSubName = null;
          await backend.selectSubtitleTrack(targetId);
          if (mounted) setState(() => _activeSubtitleId = targetId);
        }
      } else {
        _lastAppliedAutoTarget = 'no';
        if (_activeExternalSubName != null || currentSid != 'no') {
          _activeExternalSubName = null;
          await backend.selectSubtitleTrack('no');
          if (mounted) setState(() => _activeSubtitleId = 'no');
        }
      }
    } catch (_) {
    } finally {
      _autoSubtitleInFlight = false;
      if (mounted && !_closing && !_userSelectedSubtitle) {
        final latestSig = _buildSubtitleSignature(_subtitleTracks);
        if (latestSig != _lastEvaluatedSubSignature) {
          _lastEvaluatedSubSignature = latestSig;
          unawaited(_applyAutoSubtitle(_subtitleTracks));
        }
      }
    }
  }

  String _parentDirPath() {
    return _currentFilePath.contains('/')
        ? _currentFilePath.substring(0, _currentFilePath.lastIndexOf('/'))
        : '';
  }

  Future<void> _loadSiblingExternalSubtitle(OpenListEntry sub) async {
    final backend = _backend;
    if (backend == null) return;
    final parentDir = _parentDirPath();
    final subPath = '$parentDir/${sub.name}';
    final localSubUrl = widget.proxy.registerOpenListMedia(
      source: widget.source,
      filePath: subPath,
      fileName: sub.name,
      knownSize: sub.size > 0 ? sub.size : null,
    );
    await backend.loadExternalSubtitle(localSubUrl, title: sub.name);
    if (mounted) {
      setState(() {
        _activeExternalSubName = sub.name;
        _activeSubtitleId = backend.currentSubtitleTrackId ?? 'no';
      });
    }
  }

  Future<void> _captureThumbIfNeeded({bool force = false}) async {
    final thumbPath = _currentThumbPath;
    final backend = _backend;
    if (thumbPath == null || thumbPath.isEmpty || backend == null) return;
    final now = DateTime.now();
    if (!force && now.difference(_lastThumbCapture).inSeconds < 10) return;
    _lastThumbCapture = now;
    await backend.captureThumbnail(thumbPath);
  }

  Future<void> _closePlayer() async {
    if (_closing || !mounted) return;
    _closing = true;
    _cancelNextEpisodeCountdown();
    _cancelRightHold(restoreRate: false);
    _dismissPopups();
    unawaited(_persistProgress());
    final backend = _backend;
    if (backend != null) {
      if (_position.inSeconds >= 1) {
        try {
          await _captureThumbIfNeeded(force: true)
              .timeout(const Duration(milliseconds: 500));
        } catch (_) {}
      }
      unawaited(backend.pause());
    }
    if (mounted) {
      Navigator.of(context).pop();
    }
  }

  Future<void> _persistProgress({bool forceCompleted = false}) async {
    if (_duration.inMilliseconds <= 0 || _position.inMilliseconds <= 0) return;
    final normPath = LocalAppState.normalizePath(_currentFilePath);
    final prog = PlaybackProgress(
      filePath: normPath,
      positionMs: forceCompleted
          ? _duration.inMilliseconds
          : _position.inMilliseconds,
      durationMs: _duration.inMilliseconds,
      updatedAtEpochMs: DateTime.now().millisecondsSinceEpoch,
    );
    _progressMap[LocalAppState.progressKey(normPath)] = prog;
    await widget.onSaveProgress(prog);
  }

  void _startNextEpisodeCountdown() {
    if (!_hasNextEpisode) return;
    _nextEpisodeTimer?.cancel();
    setState(() => _nextEpisodeCountdown = 5);
    _nextEpisodeTimer = Timer.periodic(const Duration(seconds: 1), (timer) {
      if (!mounted || _closing || !_hasNextEpisode) {
        timer.cancel();
        return;
      }
      if (_nextEpisodeCountdown <= 1) {
        timer.cancel();
        setState(() => _nextEpisodeCountdown = 0);
        unawaited(_switchEpisode(_currentEpisodeIndex + 1));
      } else {
        setState(() => _nextEpisodeCountdown--);
      }
    });
  }

  void _cancelNextEpisodeCountdown() {
    _nextEpisodeTimer?.cancel();
    _nextEpisodeTimer = null;
    if (_nextEpisodeCountdown != 0 && mounted) {
      setState(() => _nextEpisodeCountdown = 0);
    } else {
      _nextEpisodeCountdown = 0;
    }
  }

  Future<void> _switchEpisode(int targetIndex) async {
    final backend = _backend;
    if (backend == null || _switchingEpisode || _closing) return;
    if (targetIndex < 0 || targetIndex >= _episodes.length) return;
    if (targetIndex == _currentEpisodeIndex) return;

    _switchingEpisode = true;
    _cancelNextEpisodeCountdown();
    _cancelRightHold(restoreRate: false);
    _dismissPopups();

    try {
      // 切集前先保存当前集进度与历史截帧
      await _persistProgress();
      if (_position.inSeconds >= 1) {
        try {
          await _captureThumbIfNeeded(force: true)
              .timeout(const Duration(milliseconds: 400));
        } catch (_) {}
      }

      final prevParent = MediaUtils.parentPath(_currentFilePath);
      final nextEp = _episodes[targetIndex];
      final nextEntry = nextEp.toOpenListEntry();
      final nextPath = nextEp.normalizedPath;
      final nextParent = MediaUtils.parentPath(nextPath);
      List<OpenListEntry> nextSiblingSubs = _currentSiblingSubtitles;
      if (nextParent != prevParent && widget.loadSiblingSubtitles != null) {
        try {
          nextSiblingSubs = await widget.loadSiblingSubtitles!(nextParent);
        } catch (_) {
          nextSiblingSubs = const [];
        }
      }
      String? nextThumbPath;
      if (widget.resolveThumbPath != null) {
        try {
          nextThumbPath = await widget.resolveThumbPath!(nextPath);
        } catch (_) {}
      }
      if (!mounted || _closing) return;

      setState(() {
        _currentEpisodeIndex = targetIndex;
        _currentEntry = nextEntry;
        _currentFilePath = nextPath;
        _currentSiblingSubtitles = nextSiblingSubs;
        _currentThumbPath = nextThumbPath;
        _position = Duration.zero;
        _lastMovingPosition = Duration.zero;
        _duration = Duration.zero;
        _buffered = Duration.zero;
        _initialLoading = true;
        _cacheBuffering = true;
        _fatalError = null;
        _autoSubtitleEvaluated = false;
        _autoSubtitleInFlight = false;
        _userSelectedSubtitle = false;
        _lastEvaluatedSubSignature = '';
        _lastAppliedAutoTarget = null;
        _capturedInitialThumb = false;
        _eofHandledForCurrent = false;
        _activeExternalSubName = null;
        _audioTracks = const [];
        _subtitleTracks = const [];
        _activeAudioId = 'no';
        _activeSubtitleId = 'no';
      });
      _syncBufferingIndicator();

      backend.setPreferredSubtitleLang(widget.preferredSubtitleLang);
      backend.setPreferredAudioLang(widget.preferredAudioLang);
      backend.setSubtitleScale(widget.subtitleScale);
      final streamUrl = widget.proxy.registerOpenListMedia(
        source: widget.source,
        filePath: nextPath,
        fileName: nextEntry.name,
        knownSize: nextEntry.size > 0 ? nextEntry.size : null,
      );
      final prog = _progressMap[LocalAppState.progressKey(nextPath)];
      final ratio = (prog != null && prog.durationMs > 0)
          ? prog.positionMs / prog.durationMs
          : 0.0;
      // 已看完（≥92%）或不足 5 秒则从头播
      final resumeMs =
          (prog != null && ratio < 0.92 && prog.positionMs > 5000)
              ? prog.positionMs
              : 0;
      final startPos =
          resumeMs > 5000 ? Duration(milliseconds: resumeMs) : null;

      await backend.open(streamUrl, startPosition: startPos);
      if (!mounted || _closing) return;
      _stutterMonitor?.dispose();
      _stutterMonitor = PlaybackStutterMonitor(
        backend: backend,
        diagnosticsProvider: () => widget.proxy.getDiagnostics(),
        fileName: nextEntry.name,
        hwdecMode: widget.hwdecMode,
      )..start();
      _showOsd(
        '正在播放：第 ${nextEp.displayNumber(targetIndex)} 集 · ${nextEp.displayName}',
      );
      _resetHideTimer(showNow: true);
    } catch (e) {
      if (mounted) {
        _initialLoading = false;
        _cacheBuffering = false;
        _syncBufferingIndicator();
        setState(() => _fatalError = '切集失败: $e');
      }
    } finally {
      _switchingEpisode = false;
    }
  }

  void _showNonFatalNotice(String text) {
    if (!mounted) return;
    _noticeTimer?.cancel();
    setState(() => _nonFatalNotice = text);
    _noticeTimer = Timer(const Duration(seconds: 6), () {
      if (mounted) setState(() => _nonFatalNotice = null);
    });
  }

  void _showOsd(String text) {
    _osdTimer?.cancel();
    if (mounted) setState(() => _osdText = text);
    _osdTimer = Timer(const Duration(milliseconds: 1400), () {
      if (mounted) setState(() => _osdText = null);
    });
  }

  Future<void> _syncFullScreenState() async {
    if (!_isDesktop) return;
    try {
      final fs = await windowManager.isFullScreen();
      if (mounted && _isFullScreen != fs) {
        setState(() => _isFullScreen = fs);
      }
    } catch (_) {}
  }

  Future<void> _setFullScreen(bool enable) async {
    if (!_isDesktop || _fullScreenToggleInFlight) return;
    final now = DateTime.now();
    if (_lastFullScreenChangeAt != null &&
        now.difference(_lastFullScreenChangeAt!) <
            const Duration(milliseconds: 220)) {
      return;
    }
    _fullScreenToggleInFlight = true;
    _lastFullScreenChangeAt = now;
    try {
      final current = await windowManager.isFullScreen();
      if (current != enable) {
        await windowManager.setFullScreen(enable);
      }
      if (mounted) {
        final changed = _isFullScreen != enable;
        if (changed) {
          setState(() => _isFullScreen = enable);
        }
        _showOsd(enable ? '进入全屏' : '退出全屏');
      }
    } catch (_) {
    } finally {
      _fullScreenToggleInFlight = false;
    }
  }

  Future<void> _toggleFullScreen() => _setFullScreen(!_isFullScreen);

  void _scheduleExitHide() {
    _hideControlsTimer?.cancel();
    _exitHideTimer?.cancel();
    if (_hasOverlayPopup || _draggingProgress || !_showControls) return;
    _exitHideTimer = Timer(const Duration(milliseconds: 150), () {
      if (mounted &&
          !_pointerInside &&
          !_hasOverlayPopup &&
          !_draggingProgress) {
        setState(() => _showControls = false);
      }
    });
  }

  void _resetHideTimer({bool showNow = true}) {
    _exitHideTimer?.cancel();
    if (showNow && !_showControls && mounted) {
      setState(() => _showControls = true);
    }
    _hideControlsTimer?.cancel();
    if (_hasOverlayPopup || _draggingProgress) return;
    _hideControlsTimer = Timer(const Duration(milliseconds: 2500), () {
      if (mounted && !_hasOverlayPopup && !_draggingProgress) {
        setState(() => _showControls = false);
      }
    });
  }

  void _dismissPopups() {
    _popoverCloseTimer?.cancel();
    if (_activePopover != null || _contextMenuPos != null) {
      setState(() {
        _activePopover = null;
        _contextMenuPos = null;
        _contextSubmenu = _ContextSubmenuKind.none;
      });
      if (_pointerInside) {
        _resetHideTimer();
      } else {
        _scheduleExitHide();
      }
    }
  }

  void _openPopover(_PopoverKind kind, {bool closeContextMenu = true}) {
    _popoverCloseTimer?.cancel();
    _hideControlsTimer?.cancel();
    _exitHideTimer?.cancel();
    double rightOffset = 20;
    final stackBox =
        _stackKey.currentContext?.findRenderObject() as RenderBox?;
    final anchorBox =
        _anchorKeys[kind]?.currentContext?.findRenderObject() as RenderBox?;
    if (stackBox != null && anchorBox != null) {
      final anchorCenter = anchorBox
          .localToGlobal(anchorBox.size.center(Offset.zero), ancestor: stackBox);
      final targetWidth = switch (kind) {
        _PopoverKind.episodes => 340.0,
        _PopoverKind.speed => 104.0,
        _PopoverKind.volume => 44.0,
        _PopoverKind.audio => 256.0,
        _PopoverKind.subtitle => 300.0,
        _PopoverKind.settings => 240.0,
      };
      rightOffset = (stackBox.size.width - anchorCenter.dx - targetWidth / 2)
          .clamp(12.0, (stackBox.size.width - targetWidth - 12.0).clamp(12.0, stackBox.size.width));
    }
    setState(() {
      _showControls = true;
      _activePopover = kind;
      _popoverRightOffset = rightOffset;
      if (closeContextMenu) {
        _contextMenuPos = null;
        _contextSubmenu = _ContextSubmenuKind.none;
      }
    });
  }

  void _scheduleClosePopover() {
    _popoverCloseTimer?.cancel();
    _popoverCloseTimer = Timer(const Duration(milliseconds: 220), () {
      if (!mounted) return;
      if (_activePopover != null) {
        setState(() => _activePopover = null);
        _resetHideTimer(showNow: false);
      }
    });
  }

  void _cancelClosePopover() {
    _popoverCloseTimer?.cancel();
  }

  void _schedulePersistVolume(double volume) {
    final cb = widget.onVolumeChanged;
    if (cb == null) return;
    _pendingPersistVolume = volume;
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
      widget.onVolumeChanged?.call(pending);
    }
  }

  Future<void> _setVolume(double next) async {
    final backend = _backend;
    if (backend == null) return;
    final clamped = next.clamp(0.0, 100.0).toDouble();
    if (clamped > 0) _lastNonZeroVolume = clamped;
    setState(() {
      _volume = clamped;
      _muted = clamped <= 0;
    });
    await backend.setVolume(clamped);
    if (clamped <= 0) {
      await backend.setMuted(true);
    }
    _schedulePersistVolume(clamped);
    _showOsd(clamped == 0 ? '静音' : '音量 ${clamped.round()}%');
  }

  /// 步进调节音量（滚轮 / 方向键共用）：
  /// 静音状态下上调直接解除静音并恢复记忆音量，避免从 `0 + 5` 冲掉原音量。
  Future<void> _stepVolume(double delta) async {
    if (_muted && delta > 0) {
      await _toggleMute();
      return;
    }
    if (_muted && delta < 0) {
      _showOsd('静音');
      return;
    }
    await _setVolume(_volume + delta);
  }

  Future<void> _toggleMute() async {
    final backend = _backend;
    if (backend == null) return;
    if (_muted || _volume <= 0) {
      final restore = _lastNonZeroVolume > 0 ? _lastNonZeroVolume : 100.0;
      setState(() {
        _muted = false;
        _volume = restore;
      });
      await backend.setMuted(false);
      await backend.setVolume(restore);
      _showOsd('音量 ${restore.round()}%');
    } else {
      setState(() => _muted = true);
      await backend.setMuted(true);
      _showOsd('静音');
    }
  }

  Future<void> _seekTo(Duration target) async {
    final backend = _backend;
    if (backend == null) return;
    final clamped = target.isNegative
        ? Duration.zero
        : (target > _duration && _duration > Duration.zero
            ? _duration
            : target);
    setState(() => _position = clamped);
    await backend.seek(clamped);
    _resetHideTimer();
  }

  Future<void> _seekBy(Duration delta) async {
    await _seekTo(_position + delta);
    final secs = delta.inSeconds;
    _showOsd(secs >= 0 ? '快进 ${secs}s' : '快退 ${secs.abs()}s');
  }

  Future<void> _togglePlayPause({bool pulse = true}) async {
    final backend = _backend;
    if (backend == null) return;
    final nextPlaying = !_playing;
    if (mounted) {
      setState(() {
        _playing = nextPlaying;
        if (pulse) {
          _centerPulsePlaying = nextPlaying;
          _centerPulseId++;
        }
      });
    }
    _resetHideTimer(showNow: true);
    await backend.playOrPause();
  }

  Future<void> _selectRate(double r) async {
    final backend = _backend;
    if (backend == null) return;
    _rateBeforeHold = r;
    setState(() => _rate = r);
    await backend.setRate(r);
    _showOsd('倍速 ${r}x');
  }

  Future<void> _selectAspect(String mode) async {
    final backend = _backend;
    if (backend == null) return;
    setState(() => _aspectMode = mode);
    // 底层 mpv 纹理始终保持满幅原生比例（无黑边），比例模式由 Flutter GPU 层实时约束，零重建、零双重黑边
    await backend.setAspectMode('auto');
    final label = kAspectModes
        .where((e) => e.id == mode)
        .map((e) => e.label)
        .firstOrNull ??
        mode;
    _showOsd('画面比例 $label');
  }

  Future<void> _selectAudioTrack(MediaTrackInfo track) async {
    final backend = _backend;
    if (backend == null) return;
    await backend.selectAudioTrack(track.id);
    if (mounted) {
      setState(() => _activeAudioId = track.id);
      _showOsd('音轨：${track.title}');
    }
  }

  Future<void> _selectEmbeddedSubtitle(MediaTrackInfo track) async {
    final backend = _backend;
    if (backend == null) return;
    _userSelectedSubtitle = true;
    final realTracks =
        _subtitleTracks.where((t) => t.id != 'no' && t.id != 'auto').toList();
    setState(() {
      _activeExternalSubName = null;
      _activeSubtitleId = track.id;
    });
    await backend.selectSubtitleTrack(track.id);
    if (track.id == 'no') {
      final pref = SubtitleMatcher.buildPrefForNone();
      _currentSeriesPref = pref;
      await widget.onSaveSubtitlePref?.call(_currentFilePath, pref);
      _showOsd('字幕已关闭');
    } else if (track.id != 'auto') {
      final pref = SubtitleMatcher.buildPrefForEmbedded(
        track: track,
        realTracks: realTracks,
      );
      _currentSeriesPref = pref;
      await widget.onSaveSubtitlePref?.call(_currentFilePath, pref);
      _showOsd('字幕：${track.title}');
    }
  }

  Future<void> _selectSiblingSubtitle(OpenListEntry sub) async {
    _userSelectedSubtitle = true;
    await _loadSiblingExternalSubtitle(sub);
    final pref = SubtitleMatcher.buildPrefForExternal(
      videoFileName: _currentEntry.name,
      subtitleFileName: sub.name,
    );
    _currentSeriesPref = pref;
    await widget.onSaveSubtitlePref?.call(_currentFilePath, pref);
    _showOsd('外挂字幕：${sub.name}');
  }

  void _cancelRightHold({bool restoreRate = true}) {
    _rightHoldTimer?.cancel();
    _rightHoldTimer = null;
    if (_speedHoldActive) {
      final prev = _rateBeforeHold;
      _speedHoldActive = false;
      if (restoreRate) {
        unawaited(_backend?.setRate(prev));
      }
      if (mounted) {
        setState(() {
          if (restoreRate) _rate = prev;
        });
      }
    }
    _rightKeyDown = false;
  }

  void _handleVideoPrimaryTapUp(TapUpDetails details) {
    if (_hasOverlayPopup) {
      _dismissPopups();
      return;
    }
    final now = DateTime.now();
    final lastAt = _lastVideoTapAt;
    final lastPos = _lastVideoTapPos;
    final isDoubleTap = lastAt != null &&
        lastPos != null &&
        now.difference(lastAt) <= const Duration(milliseconds: 260) &&
        (details.localPosition - lastPos).distance <= 24.0;

    if (isDoubleTap) {
      _lastVideoTapAt = null;
      _lastVideoTapPos = null;
      final restorePlaying = _playingBeforeLastTap;
      _playingBeforeLastTap = null;
      // 清除单击瞬间触发的脉冲，并精确还原切换前的播放/暂停状态再切全屏
      if (mounted) {
        setState(() {
          _centerPulseId = 0;
          if (restorePlaying != null) _playing = restorePlaying;
        });
      }
      final backend = _backend;
      if (backend != null && restorePlaying != null) {
        if (restorePlaying) {
          unawaited(backend.play());
        } else {
          unawaited(backend.pause());
        }
      }
      _toggleFullScreen();
      return;
    }

    _lastVideoTapAt = now;
    _lastVideoTapPos = details.localPosition;
    _playingBeforeLastTap = _playing;
    unawaited(_togglePlayPause(pulse: true));
  }

  void _handleVideoSecondaryTap(TapUpDetails details) {
    _lastVideoTapAt = null;
    _lastVideoTapPos = null;
    _playingBeforeLastTap = null;
    _popoverCloseTimer?.cancel();
    _hideControlsTimer?.cancel();
    setState(() {
      _showControls = true;
      _activePopover = null;
      _contextSubmenu = _ContextSubmenuKind.none;
      _contextMenuPos = details.localPosition;
    });
  }

  KeyEventResult _handleKeyEvent(FocusNode node, KeyEvent event) {
    if (_dialogOpen) return KeyEventResult.ignored;
    final key = event.logicalKey;

    // 弹层/右键菜单打开时仅允许 Esc 关闭，隔离方向键与空格避免误操作视频播放/音量
    if (_activePopover != null || _contextMenuPos != null) {
      if (key == LogicalKeyboardKey.escape && event is KeyDownEvent) {
        _dismissPopups();
        return KeyEventResult.handled;
      }
      if (key == LogicalKeyboardKey.arrowUp ||
          key == LogicalKeyboardKey.arrowDown ||
          key == LogicalKeyboardKey.arrowLeft ||
          key == LogicalKeyboardKey.arrowRight ||
          key == LogicalKeyboardKey.space) {
        return KeyEventResult.handled;
      }
    }

    // 长按 → 判定（>300ms 临时切 2.0x 倍速；短按松手快进 5s）
    if (key == LogicalKeyboardKey.arrowRight) {
      if (event is KeyDownEvent && !_rightKeyDown) {
        _rightKeyDown = true;
        _rateBeforeHold = _rate;
        _rightHoldTimer?.cancel();
        _rightHoldTimer = Timer(const Duration(milliseconds: 300), () {
          if (!mounted || !_rightKeyDown) return;
          setState(() => _speedHoldActive = true);
          unawaited(_backend?.setRate(2.0));
        });
        return KeyEventResult.handled;
      }
      if (event is KeyRepeatEvent) {
        return KeyEventResult.handled;
      }
      if (event is KeyUpEvent) {
        final wasHold = _speedHoldActive;
        _cancelRightHold(restoreRate: true);
        if (!wasHold) {
          _resetHideTimer();
          _seekBy(const Duration(seconds: 5));
        }
        return KeyEventResult.handled;
      }
      return KeyEventResult.handled;
    }

    if (event is! KeyDownEvent && event is! KeyRepeatEvent) {
      return KeyEventResult.ignored;
    }

    _resetHideTimer();

    if (key == LogicalKeyboardKey.space && event is KeyDownEvent) {
      _togglePlayPause(pulse: true);
      return KeyEventResult.handled;
    }
    if (key == LogicalKeyboardKey.arrowLeft) {
      _seekBy(const Duration(seconds: -5));
      return KeyEventResult.handled;
    }
    if (key == LogicalKeyboardKey.arrowUp) {
      _stepVolume(5);
      return KeyEventResult.handled;
    }
    if (key == LogicalKeyboardKey.arrowDown) {
      _stepVolume(-5);
      return KeyEventResult.handled;
    }
    if (key == LogicalKeyboardKey.keyM && event is KeyDownEvent) {
      _toggleMute();
      return KeyEventResult.handled;
    }
    if (key == LogicalKeyboardKey.keyF && event is KeyDownEvent) {
      _toggleFullScreen();
      return KeyEventResult.handled;
    }
    if (key == LogicalKeyboardKey.escape && event is KeyDownEvent) {
      if (_hasOverlayPopup) {
        _dismissPopups();
        return KeyEventResult.handled;
      }
      if (_isFullScreen) {
        _setFullScreen(false);
        return KeyEventResult.handled;
      }
      return KeyEventResult.ignored;
    }
    if ((key == LogicalKeyboardKey.tab || key == LogicalKeyboardKey.keyI) &&
        event is KeyDownEvent) {
      setState(() => _showOverlay = !_showOverlay);
      _showOsd(_showOverlay ? '诊断浮层：开' : '诊断浮层：关');
      return KeyEventResult.handled;
    }
    if (key == LogicalKeyboardKey.backspace && event is KeyDownEvent) {
      _closePlayer();
      return KeyEventResult.handled;
    }
    if (event is KeyDownEvent && _isMultiEpisode) {
      final shift = HardwareKeyboard.instance.isShiftPressed;
      if (key == LogicalKeyboardKey.pageUp ||
          (shift && key == LogicalKeyboardKey.keyP)) {
        if (_hasPrevEpisode) {
          unawaited(_switchEpisode(_currentEpisodeIndex - 1));
        } else {
          _showOsd('已是第一集');
        }
        return KeyEventResult.handled;
      }
      if (key == LogicalKeyboardKey.pageDown ||
          (shift && key == LogicalKeyboardKey.keyN)) {
        if (_hasNextEpisode) {
          unawaited(_switchEpisode(_currentEpisodeIndex + 1));
        } else {
          _showOsd('已是最后一集');
        }
        return KeyEventResult.handled;
      }
    }
    return KeyEventResult.ignored;
  }

  @override
  void dispose() {
    _closing = true;
    _flushPersistVolume();
    if (_isDesktop) {
      windowManager.removeListener(this);
    }
    _cancelRightHold(restoreRate: false);
    _nextEpisodeTimer?.cancel();
    _diagTimer?.cancel();
    _hideControlsTimer?.cancel();
    _exitHideTimer?.cancel();
    _popoverCloseTimer?.cancel();
    _bufferingDelayTimer?.cancel();
    _osdTimer?.cancel();
    _noticeTimer?.cancel();
    _progressTimer?.cancel();
    unawaited(_persistProgress());
    if (_isFullScreen && _isDesktop) {
      windowManager.setFullScreen(false);
    }
    for (final s in _subs) {
      s.cancel();
    }
    _focusNode.dispose();
    _stutterMonitor?.dispose();
    _stutterMonitor = null;
    final backend = _backend;
    _backend = null;
    if (backend != null) {
      unawaited(backend.dispose());
    }
    super.dispose();
  }

  Future<void> _showCustomSubtitleDialog() async {
    final ctrl = TextEditingController();
    _dialogOpen = true;
    _hideControlsTimer?.cancel();
    await showDialog<void>(
      context: context,
      builder: (_) => AlertDialog(
        title: const Text('加载自定义外挂字幕'),
        content: SizedBox(
          width: 440,
          child: TextField(
            controller: ctrl,
            autofocus: true,
            decoration: const InputDecoration(
              labelText: '本地字幕路径或字幕 URL（ASS / SRT / VTT）',
              border: OutlineInputBorder(),
            ),
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(context).pop(),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () async {
              final val = ctrl.text.trim();
              if (val.isNotEmpty) {
                _userSelectedSubtitle = true;
                setState(() => _activeExternalSubName = val);
                await _backend?.loadExternalSubtitle(val);
              }
              if (mounted) Navigator.of(context).pop();
            },
            child: const Text('加载'),
          ),
        ],
      ),
    );
    ctrl.dispose();
    _dialogOpen = false;
    _focusNode.requestFocus();
    _resetHideTimer();
  }

  Future<void> _showLogsDialog() async {
    _dialogOpen = true;
    _hideControlsTimer?.cancel();
    final logs = _backend?.recentLogs ?? const <String>[];
    final renderInfo = _backend?.renderSummary ?? '';
    await showDialog<void>(
      context: context,
      builder: (_) => AlertDialog(
        title: const Text('播放器内核日志 (mpv_kit / libmpv)'),
        content: SizedBox(
          width: 680,
          height: 380,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              if (renderInfo.isNotEmpty) ...[
                Text(
                  '渲染后端：$renderInfo',
                  style: RwTypography.monoSm(
                    const Color(0xFFB4C5FF),
                    fontSize: 12,
                  ),
                ),
                const SizedBox(height: 8),
              ],
              Expanded(
                child: SingleChildScrollView(
                  child: SelectableText(
                    logs.isEmpty ? '暂无日志记录' : logs.join('\n'),
                    style: const TextStyle(
                      fontFamily: 'Consolas',
                      fontFamilyFallback: ['Microsoft YaHei UI'],
                      fontSize: 12,
                    ),
                  ),
                ),
              ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(context).pop(),
            child: const Text('关闭'),
          ),
        ],
      ),
    );
    _dialogOpen = false;
    _focusNode.requestFocus();
    _resetHideTimer();
  }

  Widget _buildActivePopover() {
    final kind = _activePopover;
    if (kind == null) return const SizedBox.shrink();

    Widget panel;
    switch (kind) {
      case _PopoverKind.episodes:
        panel = EpisodeListPanel(
          episodes: _episodes,
          currentIndex: _currentEpisodeIndex,
          progressMap: _progressMap,
          onSelect: (idx) {
            _dismissPopups();
            unawaited(_switchEpisode(idx));
          },
        );
        break;
      case _PopoverKind.speed:
        panel = PlayerGlassPanel(
          width: 104,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: kPlaybackRates
                .map(
                  (r) => PlayerMenuOption(
                    label: '${r}x',
                    selected: (_rate - r).abs() < 0.01,
                    onTap: () {
                      _selectRate(r);
                      _dismissPopups();
                    },
                  ),
                )
                .toList(),
          ),
        );
        break;
      case _PopoverKind.audio:
        panel = PlayerGlassPanel(
          width: 256,
          constraints: const BoxConstraints(maxHeight: 320),
          child: _audioTracks.isEmpty
              ? const Padding(
                  padding: EdgeInsets.all(14),
                  child: Text(
                    '暂无可选音轨',
                    style: TextStyle(color: Color(0xAAC3C6D7), fontSize: 12),
                  ),
                )
              : SingleChildScrollView(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      const PlayerMenuSectionLabel('内嵌音轨'),
                      ..._audioTracks.map(
                        (t) => PlayerMenuOption(
                          label: t.title,
                          subtitle: formatTrackSubtitle(t),
                          selected: t.id == _activeAudioId,
                          onTap: () {
                            _selectAudioTrack(t);
                            _dismissPopups();
                          },
                        ),
                      ),
                    ],
                  ),
                ),
        );
        break;
      case _PopoverKind.subtitle:
        panel = PlayerGlassPanel(
          width: 300,
          constraints: const BoxConstraints(maxHeight: 380),
          child: SingleChildScrollView(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                const PlayerMenuSectionLabel('内嵌 / 已加载字幕'),
                ..._subtitleTracks.map(
                  (t) => PlayerMenuOption(
                    label: t.title,
                    subtitle: t.id == 'no' ? null : formatTrackSubtitle(t),
                    selected: _activeExternalSubName == null &&
                        t.id == _activeSubtitleId,
                    onTap: () {
                      _selectEmbeddedSubtitle(t);
                      _dismissPopups();
                    },
                  ),
                ),
                if (_currentSiblingSubtitles.isNotEmpty) ...[
                  const PlayerMenuSectionLabel('同目录外挂字幕'),
                  ..._currentSiblingSubtitles.map(
                    (sub) => PlayerMenuOption(
                      label: sub.name,
                      selected: _activeExternalSubName == sub.name,
                      onTap: () {
                        _selectSiblingSubtitle(sub);
                        _dismissPopups();
                      },
                    ),
                  ),
                ],
                const SizedBox(height: 4),
                PlayerMenuOption(
                  icon: Icons.add_circle_outline_rounded,
                  label: '加载自定义外挂字幕...',
                  onTap: () {
                    _dismissPopups();
                    _showCustomSubtitleDialog();
                  },
                ),
              ],
            ),
          ),
        );
        break;
      case _PopoverKind.volume:
        panel = VerticalVolumeSlider(
          volume: _volume,
          muted: _muted,
          onScroll: (delta) {
            _cancelClosePopover();
            unawaited(_stepVolume(delta));
          },
          onChanged: (v) {
            _cancelClosePopover();
            _setVolume(v);
          },
        );
        break;
      case _PopoverKind.settings:
        panel = PlayerGlassPanel(
          width: 240,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const PlayerMenuSectionLabel('画面比例'),
              ...kAspectModes.map(
                (m) => PlayerMenuOption(
                  label: m.label,
                  selected: _aspectMode == m.id,
                  onTap: () {
                    _selectAspect(m.id);
                    _dismissPopups();
                  },
                ),
              ),
              const PlayerMenuSectionLabel('工具'),
              PlayerMenuOption(
                icon: Icons.article_outlined,
                label: '查看内核日志',
                onTap: () {
                  _dismissPopups();
                  _showLogsDialog();
                },
              ),
            ],
          ),
        );
        break;
    }

    return Positioned(
      right: _popoverRightOffset,
      bottom: 62,
      child: MouseRegion(
        onEnter: (_) => _cancelClosePopover(),
        onExit: (_) => _scheduleClosePopover(),
        child: ExcludeFocus(child: panel),
      ),
    );
  }

  Widget _buildContextMenu(BoxConstraints constraints) {
    final pos = _contextMenuPos;
    if (pos == null) return const SizedBox.shrink();

    const menuWidth = 216.0;
    final estMenuHeight = _isMultiEpisode ? 420.0 : 320.0;
    final left = pos.dx.clamp(
      8.0,
      (constraints.maxWidth - menuWidth - 8.0).clamp(8.0, constraints.maxWidth),
    );
    final top = pos.dy.clamp(
      8.0,
      (constraints.maxHeight - estMenuHeight - 8.0)
          .clamp(8.0, constraints.maxHeight),
    );

    final subWidth =
        _contextSubmenu == _ContextSubmenuKind.episodes ? 300.0 : 228.0;
    final showSubOnLeft = left + menuWidth + subWidth + 16 > constraints.maxWidth;
    final subLeft = showSubOnLeft
        ? (left - subWidth - 6).clamp(8.0, constraints.maxWidth)
        : (left + menuWidth + 6).clamp(8.0, constraints.maxWidth - subWidth - 8);

    return Stack(
      children: [
        Positioned(
          left: left,
          top: top,
          child: ExcludeFocus(
            child: PlayerGlassPanel(
              width: menuWidth,
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  PlayerMenuOption(
                    icon: _playing
                        ? Icons.pause_rounded
                        : Icons.play_arrow_rounded,
                    label: _playing ? '暂停' : '播放',
                    trailingText: 'Space',
                    onTap: () {
                      _dismissPopups();
                      _togglePlayPause(pulse: true);
                    },
                  ),
                  if (_isMultiEpisode) ...[
                    if (_hasPrevEpisode)
                      PlayerMenuOption(
                        icon: Icons.skip_previous_rounded,
                        label: '上一集',
                        trailingText: 'PgUp',
                        onTap: () {
                          _dismissPopups();
                          unawaited(_switchEpisode(_currentEpisodeIndex - 1));
                        },
                      ),
                    if (_hasNextEpisode)
                      PlayerMenuOption(
                        icon: Icons.skip_next_rounded,
                        label: '下一集',
                        trailingText: 'PgDn',
                        onTap: () {
                          _dismissPopups();
                          unawaited(_switchEpisode(_currentEpisodeIndex + 1));
                        },
                      ),
                    PlayerMenuOption(
                      icon: Icons.playlist_play_rounded,
                      label: '选集',
                      trailingText:
                          '第 $_currentEpisodeDisplayNumber 集 / ${_episodes.length} ▸',
                      highlighted:
                          _contextSubmenu == _ContextSubmenuKind.episodes,
                      onTap: () => setState(
                        () => _contextSubmenu =
                            _contextSubmenu == _ContextSubmenuKind.episodes
                                ? _ContextSubmenuKind.none
                                : _ContextSubmenuKind.episodes,
                      ),
                    ),
                  ],
                  PlayerMenuOption(
                    icon: Icons.audiotrack_rounded,
                    label: '音轨',
                    trailingText: '▸',
                    highlighted: _contextSubmenu == _ContextSubmenuKind.audio,
                    onTap: () => setState(
                      () => _contextSubmenu =
                          _contextSubmenu == _ContextSubmenuKind.audio
                              ? _ContextSubmenuKind.none
                              : _ContextSubmenuKind.audio,
                    ),
                  ),
                  PlayerMenuOption(
                    icon: Icons.subtitles_rounded,
                    label: '字幕',
                    trailingText: '▸',
                    highlighted: _contextSubmenu == _ContextSubmenuKind.subtitle,
                    onTap: () => setState(
                      () => _contextSubmenu =
                          _contextSubmenu == _ContextSubmenuKind.subtitle
                              ? _ContextSubmenuKind.none
                              : _ContextSubmenuKind.subtitle,
                    ),
                  ),
                  PlayerMenuOption(
                    icon: Icons.speed_rounded,
                    label: '倍速',
                    trailingText: '${_rate}x ▸',
                    highlighted: _contextSubmenu == _ContextSubmenuKind.speed,
                    onTap: () => setState(
                      () => _contextSubmenu =
                          _contextSubmenu == _ContextSubmenuKind.speed
                              ? _ContextSubmenuKind.none
                              : _ContextSubmenuKind.speed,
                    ),
                  ),
                  PlayerMenuOption(
                    icon: Icons.aspect_ratio_rounded,
                    label: '画面比例',
                    trailingText: '▸',
                    highlighted: _contextSubmenu == _ContextSubmenuKind.aspect,
                    onTap: () => setState(
                      () => _contextSubmenu =
                          _contextSubmenu == _ContextSubmenuKind.aspect
                              ? _ContextSubmenuKind.none
                              : _ContextSubmenuKind.aspect,
                    ),
                  ),
                  PlayerMenuOption(
                    icon: _showOverlay
                        ? Icons.analytics_rounded
                        : Icons.analytics_outlined,
                    label: '实时诊断浮层',
                    selected: _showOverlay,
                    trailingText: 'Tab',
                    onTap: () {
                      setState(() => _showOverlay = !_showOverlay);
                      _dismissPopups();
                    },
                  ),
                  PlayerMenuOption(
                    icon: _isFullScreen
                        ? Icons.fullscreen_exit_rounded
                        : Icons.fullscreen_rounded,
                    label: _isFullScreen ? '退出全屏' : '全屏',
                    trailingText: 'F',
                    onTap: () {
                      _dismissPopups();
                      _toggleFullScreen();
                    },
                  ),
                  PlayerMenuOption(
                    icon: Icons.article_outlined,
                    label: '查看内核日志',
                    onTap: () {
                      _dismissPopups();
                      _showLogsDialog();
                    },
                  ),
                  PlayerMenuOption(
                    icon: Icons.arrow_back_rounded,
                    label: '返回',
                    trailingText: '⌫',
                    onTap: _closePlayer,
                  ),
                ],
              ),
            ),
          ),
        ),
        if (_contextSubmenu != _ContextSubmenuKind.none)
          Positioned(
            left: subLeft,
            top: top.clamp(8.0, (constraints.maxHeight - 280.0).clamp(8.0, constraints.maxHeight)),
            child: ExcludeFocus(
              child: _buildContextSubmenuPanel(subWidth),
            ),
          ),
      ],
    );
  }

  Widget _buildContextSubmenuPanel(double width) {
    switch (_contextSubmenu) {
      case _ContextSubmenuKind.episodes:
        return EpisodeListPanel(
          width: 300,
          maxHeight: 340,
          episodes: _episodes,
          currentIndex: _currentEpisodeIndex,
          progressMap: _progressMap,
          onSelect: (idx) {
            _dismissPopups();
            unawaited(_switchEpisode(idx));
          },
        );
      case _ContextSubmenuKind.audio:
        return PlayerGlassPanel(
          width: width,
          constraints: const BoxConstraints(maxHeight: 300),
          child: _audioTracks.isEmpty
              ? const Padding(
                  padding: EdgeInsets.all(14),
                  child: Text(
                    '暂无可选音轨',
                    style: TextStyle(color: Color(0xAAC3C6D7), fontSize: 12),
                  ),
                )
              : SingleChildScrollView(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: _audioTracks
                        .map(
                          (t) => PlayerMenuOption(
                            label: t.title,
                            subtitle: formatTrackSubtitle(t),
                            selected: t.id == _activeAudioId,
                            onTap: () {
                              _selectAudioTrack(t);
                              _dismissPopups();
                            },
                          ),
                        )
                        .toList(),
                  ),
                ),
        );
      case _ContextSubmenuKind.subtitle:
        return PlayerGlassPanel(
          width: width + 40,
          constraints: const BoxConstraints(maxHeight: 340),
          child: SingleChildScrollView(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                ..._subtitleTracks.map(
                  (t) => PlayerMenuOption(
                    label: t.title,
                    subtitle: t.id == 'no' ? null : formatTrackSubtitle(t),
                    selected: _activeExternalSubName == null &&
                        t.id == _activeSubtitleId,
                    onTap: () {
                      _selectEmbeddedSubtitle(t);
                      _dismissPopups();
                    },
                  ),
                ),
                if (_currentSiblingSubtitles.isNotEmpty) ...[
                  const PlayerMenuSectionLabel('同目录外挂字幕'),
                  ..._currentSiblingSubtitles.map(
                    (sub) => PlayerMenuOption(
                      label: sub.name,
                      selected: _activeExternalSubName == sub.name,
                      onTap: () {
                        _selectSiblingSubtitle(sub);
                        _dismissPopups();
                      },
                    ),
                  ),
                ],
                PlayerMenuOption(
                  icon: Icons.add_circle_outline_rounded,
                  label: '自定义外挂字幕...',
                  onTap: () {
                    _dismissPopups();
                    _showCustomSubtitleDialog();
                  },
                ),
              ],
            ),
          ),
        );
      case _ContextSubmenuKind.speed:
        return PlayerGlassPanel(
          width: 112,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: kPlaybackRates
                .map(
                  (r) => PlayerMenuOption(
                    label: '${r}x',
                    selected: (_rate - r).abs() < 0.01,
                    onTap: () {
                      _selectRate(r);
                      _dismissPopups();
                    },
                  ),
                )
                .toList(),
          ),
        );
      case _ContextSubmenuKind.aspect:
        return PlayerGlassPanel(
          width: 120,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: kAspectModes
                .map(
                  (m) => PlayerMenuOption(
                    label: m.label,
                    selected: _aspectMode == m.id,
                    onTap: () {
                      _selectAspect(m.id);
                      _dismissPopups();
                    },
                  ),
                )
                .toList(),
          ),
        );
      case _ContextSubmenuKind.none:
        return const SizedBox.shrink();
    }
  }

  Widget _buildVolumeIcon() {
    if (_muted || _volume <= 0) {
      return const Icon(
        Icons.volume_off_rounded,
        color: Color(0xFFE1E2ED),
        size: 20,
      );
    }
    return Icon(
      _volume < 50 ? Icons.volume_down_rounded : Icons.volume_up_rounded,
      color: const Color(0xFFE1E2ED),
      size: 20,
    );
  }

  @override
  Widget build(BuildContext context) {
    final controlsVisible = _showControls || _hasOverlayPopup || _draggingProgress;
    final qualityBadge = MediaUtils.detectQualityBadge(_currentEntry.name);
    final prevEpName =
        _hasPrevEpisode ? _episodes[_currentEpisodeIndex - 1].displayName : null;
    final nextEpName =
        _hasNextEpisode ? _episodes[_currentEpisodeIndex + 1].displayName : null;

    return Focus(
      focusNode: _focusNode,
      autofocus: true,
      onKeyEvent: _handleKeyEvent,
      child: Scaffold(
        backgroundColor: Colors.black,
        body: LayoutBuilder(
          builder: (context, constraints) {
            return MouseRegion(
              cursor: (controlsVisible || !_playing)
                  ? SystemMouseCursors.basic
                  : SystemMouseCursors.none,
              onEnter: (event) {
                if (!_windowFocused) return;
                _pointerInside = true;
                _exitHideTimer?.cancel();
                _lastHoverPosition = event.position;
                _resetHideTimer(showNow: true);
              },
              onHover: (event) {
                if (_lastHoverPosition != null &&
                    (event.position - _lastHoverPosition!).distance < 2.0) {
                  return;
                }
                _pointerInside = true;
                _exitHideTimer?.cancel();
                _lastHoverPosition = event.position;
                _resetHideTimer(showNow: true);
              },
              onExit: (_) {
                _pointerInside = false;
                _lastHoverPosition = null;
                _scheduleExitHide();
              },
              child: Stack(
                key: _stackKey,
                children: [
                  // 底层：mpv_kit_video 固定高清零拷贝纹理 + GPU 实时等比缩放 + 0ms 单击播停 / 双击全屏 / 仅画面层滚轮调音量
                  Positioned.fill(
                    child: Listener(
                      onPointerSignal: (event) {
                        if (event is PointerScrollEvent &&
                            !_dialogOpen &&
                            !_hasOverlayPopup) {
                          final delta = event.scrollDelta.dy > 0 ? -5.0 : 5.0;
                          unawaited(_stepVolume(delta));
                        }
                      },
                      child: GestureDetector(
                        behavior: HitTestBehavior.opaque,
                        onTapUp: _handleVideoPrimaryTapUp,
                        onSecondaryTapUp: _handleVideoSecondaryTap,
                        child: ColoredBox(
                          color: Colors.black,
                          child: _videoController != null
                              ? SmoothMpvSurface(
                                  controller: _videoController!,
                                  fit: _aspectMode == 'stretch'
                                      ? BoxFit.fill
                                      : BoxFit.contain,
                                  aspectRatio:
                                      parseManualAspectRatio(_aspectMode),
                                  isFullScreen: _isFullScreen,
                                )
                              : const SizedBox.expand(),
                        ),
                      ),
                    ),
                  ),

                    // 中央播放/暂停缩放淡出动效
                    Center(
                      child: CenterTapPulse(
                        playing: _centerPulsePlaying,
                        pulseId: _centerPulseId,
                      ),
                    ),

                    // 居中缓冲加载 + 代理实时下载速率（仅起播未出画或真实卡顿 >350ms 时显示，正常播放零遮挡）
                    if (_showBufferingIndicator && _fatalError == null)
                      Center(
                        child: IgnorePointer(
                          child: PlayerGlassPanel(
                            borderRadius: 14,
                            padding: const EdgeInsets.symmetric(
                              horizontal: 18,
                              vertical: 12,
                            ),
                            child: Row(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                const SizedBox(
                                  width: 18,
                                  height: 18,
                                  child: CircularProgressIndicator(
                                    strokeWidth: 2.2,
                                    color: Color(0xFFB4C5FF),
                                  ),
                                ),
                                const SizedBox(width: 10),
                                Text(
                                  formatProxySpeed(_diagSnap),
                                  style: RwTypography.monoSm(
                                    const Color(0xFFE1E2ED),
                                    fontSize: 12.5,
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ),
                      ),

                    // 顶部居中：长按 → 倍速播放中胶囊
                    if (_speedHoldActive)
                      Positioned(
                        top: 58,
                        left: 0,
                        right: 0,
                        child: Center(
                          child: IgnorePointer(
                            child: PlayerGlassPanel(
                              borderRadius: RwRadii.pill,
                              padding: const EdgeInsets.symmetric(
                                horizontal: 16,
                                vertical: 7,
                              ),
                              child: Text(
                                '▸▸ 倍速播放中 2.0x',
                                style: RwTypography.labelMd(
                                  const Color(0xFFB4C5FF),
                                  weight: FontWeight.w600,
                                ),
                              ),
                            ),
                          ),
                        ),
                      ),

                    // 轻量 OSD 提示胶囊
                    if (_osdText != null)
                      Positioned(
                        top: 64,
                        left: 20,
                        child: IgnorePointer(
                          child: PlayerGlassPanel(
                            borderRadius: 10,
                            padding: const EdgeInsets.symmetric(
                              horizontal: 12,
                              vertical: 7,
                            ),
                            child: Text(
                              _osdText!,
                              style: RwTypography.labelMd(
                                const Color(0xFFE1E2ED),
                              ),
                            ),
                          ),
                        ),
                      ),

                    // 非致命提示条
                    if (_nonFatalNotice != null)
                      Positioned(
                        top: 60,
                        left: 16,
                        child: PlayerGlassPanel(
                          borderRadius: 10,
                          padding: const EdgeInsets.symmetric(
                            horizontal: 12,
                            vertical: 8,
                          ),
                          constraints: const BoxConstraints(maxWidth: 480),
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              const Icon(
                                Icons.warning_amber_rounded,
                                color: Colors.orangeAccent,
                                size: 16,
                              ),
                              const SizedBox(width: 8),
                              Flexible(
                                child: Text(
                                  _nonFatalNotice!,
                                  style: const TextStyle(
                                    color: Color(0xFFE1E2ED),
                                    fontSize: 12,
                                  ),
                                ),
                              ),
                              const SizedBox(width: 8),
                              GestureDetector(
                                behavior: HitTestBehavior.opaque,
                                onTap: _showLogsDialog,
                                child: const Text(
                                  '日志',
                                  style: TextStyle(
                                    color: Color(0xFFB4C5FF),
                                    fontSize: 12,
                                  ),
                                ),
                              ),
                              const SizedBox(width: 6),
                              GestureDetector(
                                behavior: HitTestBehavior.opaque,
                                onTap: () =>
                                    setState(() => _nonFatalNotice = null),
                                child: const Icon(
                                  Icons.close_rounded,
                                  color: Color(0xAAC3C6D7),
                                  size: 16,
                                ),
                              ),
                            ],
                          ),
                        ),
                      ),

                    // 致命错误面板
                    if (_fatalError != null)
                      Center(
                        child: PlayerGlassPanel(
                          borderRadius: 14,
                          constraints: const BoxConstraints(maxWidth: 540),
                          padding: const EdgeInsets.all(18),
                          child: Column(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Text(
                                _fatalError!,
                                style: const TextStyle(color: Colors.redAccent),
                              ),
                              const SizedBox(height: 12),
                              Wrap(
                                spacing: 10,
                                children: [
                                  OutlinedButton.icon(
                                    onPressed: _showLogsDialog,
                                    icon: const Icon(
                                      Icons.article_outlined,
                                      size: 16,
                                    ),
                                    label: const Text('查看内核日志'),
                                  ),
                                  FilledButton(
                                    onPressed: _closePlayer,
                                    child: const Text('返回'),
                                  ),
                                ],
                              ),
                            ],
                          ),
                        ),
                      ),

                    // 实时诊断浮层（默认关闭；由右键菜单或 Tab 开启）
                    if (_showOverlay)
                      Positioned(
                        top: 60,
                        right: 16,
                        child: DiagnosticsOverlay(
                          snapshotProvider: () => widget.proxy.getDiagnostics(),
                        ),
                      ),

                    // 浮层/右键菜单打开时的透明点击挡板层：点击空白处只关浮层，绝不穿透误触暂停（无 onDoubleTap，0 延迟）
                    if (_activePopover != null || _contextMenuPos != null)
                      Positioned.fill(
                        child: GestureDetector(
                          behavior: HitTestBehavior.opaque,
                          onTap: _dismissPopups,
                          onSecondaryTapUp: _handleVideoSecondaryTap,
                        ),
                      ),

                    // 隐藏态 2px 极细贴边进度线（默认关闭，仅设置开启时渲染）
                    if (widget.showMiniProgressWhenHidden)
                      Positioned(
                        left: 0,
                        right: 0,
                        bottom: 0,
                        child: AnimatedOpacity(
                          opacity: controlsVisible ? 0.0 : 1.0,
                          duration: const Duration(milliseconds: 180),
                          child: SlimEdgeProgressBar(
                            position: _position,
                            duration: _duration,
                            buffered: _buffered,
                          ),
                        ),
                      ),

                    // 播完自动连播 5 秒倒计时提示卡片
                    if (_nextEpisodeCountdown > 0 && nextEpName != null)
                      Positioned(
                        right: 20,
                        bottom: controlsVisible ? 88 : 24,
                        child: ExcludeFocus(
                          child: PlayerGlassPanel(
                            width: 316,
                            borderRadius: 12,
                            padding: const EdgeInsets.symmetric(
                              horizontal: 14,
                              vertical: 12,
                            ),
                            child: Column(
                              mainAxisSize: MainAxisSize.min,
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Row(
                                  children: [
                                    const Icon(
                                      Icons.skip_next_rounded,
                                      size: 18,
                                      color: Color(0xFFB4C5FF),
                                    ),
                                    const SizedBox(width: 6),
                                    Expanded(
                                      child: Text(
                                        '$_nextEpisodeCountdown 秒后自动播放下一集',
                                        style: RwTypography.labelMd(
                                          const Color(0xFFE1E2ED),
                                          weight: FontWeight.w600,
                                        ),
                                      ),
                                    ),
                                  ],
                                ),
                                const SizedBox(height: 4),
                                Text(
                                  nextEpName,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: RwTypography.bodySm(
                                    const Color(0xB3C3C6D7),
                                  ),
                                ),
                                const SizedBox(height: 10),
                                Row(
                                  mainAxisAlignment: MainAxisAlignment.end,
                                  children: [
                                    TextButton(
                                      onPressed: _cancelNextEpisodeCountdown,
                                      style: TextButton.styleFrom(
                                        foregroundColor:
                                            const Color(0xFFC3C6D7),
                                        visualDensity: VisualDensity.compact,
                                      ),
                                      child: const Text('取消'),
                                    ),
                                    const SizedBox(width: 8),
                                    FilledButton(
                                      onPressed: () => unawaited(
                                        _switchEpisode(
                                          _currentEpisodeIndex + 1,
                                        ),
                                      ),
                                      style: FilledButton.styleFrom(
                                        backgroundColor:
                                            const Color(0xFF2563EB),
                                        foregroundColor: Colors.white,
                                        visualDensity: VisualDensity.compact,
                                      ),
                                      child: const Text('立即播放'),
                                    ),
                                  ],
                                ),
                              ],
                            ),
                          ),
                        ),
                      ),

                    // 顶栏（← 返回、片名、画质徽标 | 中间可拖拽/双击最大化 | 非全屏自绘窗口三键，随顶栏自动淡入淡出）
                    Positioned(
                      top: 0,
                      left: 0,
                      right: 0,
                      child: IgnorePointer(
                        ignoring: !controlsVisible,
                        child: AnimatedSlide(
                          offset: controlsVisible
                              ? Offset.zero
                              : const Offset(0, -0.35),
                          duration: const Duration(milliseconds: 200),
                          curve: Curves.easeOutCubic,
                          child: AnimatedOpacity(
                            opacity: controlsVisible ? 1.0 : 0.0,
                            duration: const Duration(milliseconds: 200),
                            curve: Curves.easeOutCubic,
                            child: ExcludeFocus(
                              child: GestureDetector(
                                behavior: HitTestBehavior.opaque,
                                onTap: () {},
                                onSecondaryTap: () {},
                                child: Container(
                                  height: 52,
                                  padding: EdgeInsets.only(
                                    left: 14,
                                    right: (_isDesktop && !_isFullScreen) ? 0 : 14,
                                  ),
                                  decoration: const BoxDecoration(
                                    gradient: LinearGradient(
                                      begin: Alignment.topCenter,
                                      end: Alignment.bottomCenter,
                                      colors: [
                                        Color(0xD90E1018),
                                        Colors.transparent,
                                      ],
                                    ),
                                  ),
                                  child: Row(
                                    children: [
                                      PlayerBarButton(
                                        onTap: _closePlayer,
                                        padding: const EdgeInsets.symmetric(
                                          horizontal: 10,
                                          vertical: 5,
                                        ),
                                        child: Row(
                                          mainAxisSize: MainAxisSize.min,
                                          children: [
                                            const Icon(
                                              Icons.arrow_back_rounded,
                                              color: Color(0xFFE1E2ED),
                                              size: 16,
                                            ),
                                            const SizedBox(width: 4),
                                            Text(
                                              '返回',
                                              style: RwTypography.labelMd(
                                                const Color(0xFFE1E2ED),
                                              ),
                                            ),
                                          ],
                                        ),
                                      ),
                                      const SizedBox(width: 10),
                                      Expanded(
                                        child: SizedBox.expand(
                                          child: Stack(
                                            alignment: Alignment.centerLeft,
                                            children: [
                                              if (_isDesktop && !_isFullScreen)
                                                const Positioned.fill(
                                                  child: DragToMoveArea(
                                                    child: SizedBox.expand(),
                                                  ),
                                                ),
                                              IgnorePointer(
                                                child: Row(
                                                  children: [
                                                    Flexible(
                                                      child: Text(
                                                        _currentEntry.name,
                                                        maxLines: 1,
                                                        overflow: TextOverflow
                                                            .ellipsis,
                                                        style: RwTypography
                                                            .titleMd(
                                                          const Color(
                                                            0xFFE1E2ED,
                                                          ),
                                                        ),
                                                      ),
                                                    ),
                                                    if (qualityBadge !=
                                                        null) ...[
                                                      const SizedBox(width: 8),
                                                      RwPillBadge(
                                                        label: qualityBadge,
                                                        backgroundColor:
                                                            const Color(
                                                          0xBF282A32,
                                                        ),
                                                        foregroundColor:
                                                            const Color(
                                                          0xFFB4C5FF,
                                                        ),
                                                        borderColor:
                                                            const Color(
                                                          0x28FFFFFF,
                                                        ),
                                                        fontSize: 11,
                                                      ),
                                                    ],
                                                  ],
                                                ),
                                              ),
                                            ],
                                          ),
                                        ),
                                      ),
                                      if (_isDesktop && !_isFullScreen)
                                        const WindowCaptionButtons(
                                          height: 52,
                                          forceDarkForeground: true,
                                        ),
                                    ],
                                  ),
                                ),
                              ),
                            ),
                          ),
                        ),
                      ),
                    ),

                    // 两段式 B 站风格底栏（无弹幕；无 onDoubleTap，确保按钮点击 0 延迟）
                    Positioned(
                      bottom: 0,
                      left: 0,
                      right: 0,
                      child: IgnorePointer(
                        ignoring: !controlsVisible,
                        child: AnimatedSlide(
                          offset: controlsVisible
                              ? Offset.zero
                              : const Offset(0, 0.35),
                          duration: const Duration(milliseconds: 200),
                          curve: Curves.easeOutCubic,
                          child: AnimatedOpacity(
                            opacity: controlsVisible ? 1.0 : 0.0,
                            duration: const Duration(milliseconds: 200),
                            curve: Curves.easeOutCubic,
                            child: ExcludeFocus(
                              child: GestureDetector(
                                behavior: HitTestBehavior.opaque,
                                onTap: () {},
                                onSecondaryTap: () {},
                                child: Container(
                                  padding: const EdgeInsets.fromLTRB(
                                    16,
                                    14,
                                    16,
                                    10,
                                  ),
                                  decoration: const BoxDecoration(
                                    gradient: LinearGradient(
                                      begin: Alignment.bottomCenter,
                                      end: Alignment.topCenter,
                                      colors: [
                                        Color(0xE80A0C12),
                                        Colors.transparent,
                                      ],
                                    ),
                                  ),
                                  child: Column(
                                    mainAxisSize: MainAxisSize.min,
                                    children: [
                                      // 第一行：全宽智能进度条
                                      BiliProgressBar(
                                        position: _position,
                                        duration: _duration,
                                        buffered: _buffered,
                                        onSeek: _seekTo,
                                        onDragStateChanged: (dragging) {
                                          setState(
                                            () => _draggingProgress = dragging,
                                          );
                                          if (!dragging) _resetHideTimer();
                                        },
                                      ),
                                      const SizedBox(height: 2),
                                      // 第二行：极简功能行（无弹幕按钮）
                                      Row(
                                        children: [
                                          if (_isMultiEpisode)
                                            PlayerBarButton(
                                              enabled: _hasPrevEpisode,
                                              tooltip: prevEpName != null
                                                  ? '上一集：$prevEpName'
                                                  : '已是第一集',
                                              onTap: () => unawaited(
                                                _switchEpisode(
                                                  _currentEpisodeIndex - 1,
                                                ),
                                              ),
                                              padding:
                                                  const EdgeInsets.symmetric(
                                                horizontal: 5,
                                                vertical: 4,
                                              ),
                                              child: const Icon(
                                                Icons.skip_previous_rounded,
                                                color: Color(0xFFE1E2ED),
                                                size: 22,
                                              ),
                                            ),
                                          PlayerBarButton(
                                            tooltip: _playing
                                                ? '暂停 (Space)'
                                                : '播放 (Space)',
                                            onTap: () =>
                                                _togglePlayPause(pulse: true),
                                            padding: const EdgeInsets.symmetric(
                                              horizontal: 6,
                                              vertical: 4,
                                            ),
                                            child: Icon(
                                              _playing
                                                  ? Icons.pause_rounded
                                                  : Icons.play_arrow_rounded,
                                              color: const Color(0xFFE1E2ED),
                                              size: 26,
                                            ),
                                          ),
                                          if (_isMultiEpisode)
                                            PlayerBarButton(
                                              enabled: _hasNextEpisode,
                                              tooltip: nextEpName != null
                                                  ? '下一集：$nextEpName'
                                                  : '已是最后一集',
                                              onTap: () => unawaited(
                                                _switchEpisode(
                                                  _currentEpisodeIndex + 1,
                                                ),
                                              ),
                                              padding:
                                                  const EdgeInsets.symmetric(
                                                horizontal: 5,
                                                vertical: 4,
                                              ),
                                              child: const Icon(
                                                Icons.skip_next_rounded,
                                                color: Color(0xFFE1E2ED),
                                                size: 22,
                                              ),
                                            ),
                                          const SizedBox(width: 6),
                                          Text(
                                            '${formatPlayerTime(_position)} / ${formatPlayerTime(_duration)}',
                                            maxLines: 1,
                                            softWrap: false,
                                            style: RwTypography.monoSm(
                                              const Color(0xFFE1E2ED),
                                              fontSize: 12.5,
                                            ),
                                          ),
                                          const Spacer(),
                                          // 选集（仅同目录多视频自动显示）
                                          if (_isMultiEpisode) ...[
                                            PlayerBarButton(
                                              key: _anchorKeys[
                                                  _PopoverKind.episodes],
                                              active: _activePopover ==
                                                  _PopoverKind.episodes,
                                              onHover: (hover) {
                                                if (hover) {
                                                  _openPopover(
                                                    _PopoverKind.episodes,
                                                  );
                                                } else {
                                                  _scheduleClosePopover();
                                                }
                                              },
                                              onTap: () {
                                                if (_activePopover ==
                                                    _PopoverKind.episodes) {
                                                  _dismissPopups();
                                                } else {
                                                  _openPopover(
                                                    _PopoverKind.episodes,
                                                  );
                                                }
                                              },
                                              child: Text(
                                                '选集',
                                                style: RwTypography.labelMd(
                                                  _activePopover ==
                                                          _PopoverKind.episodes
                                                      ? const Color(0xFFB4C5FF)
                                                      : const Color(0xFFE1E2ED),
                                                  weight: FontWeight.w500,
                                                ),
                                              ),
                                            ),
                                            const SizedBox(width: 2),
                                          ],
                                          // 倍速
                                          PlayerBarButton(
                                            key: _anchorKeys[_PopoverKind.speed],
                                            active: _activePopover ==
                                                _PopoverKind.speed,
                                            onHover: (hover) {
                                              if (hover) {
                                                _openPopover(
                                                  _PopoverKind.speed,
                                                );
                                              } else {
                                                _scheduleClosePopover();
                                              }
                                            },
                                            onTap: () {
                                              if (_activePopover ==
                                                  _PopoverKind.speed) {
                                                _dismissPopups();
                                              } else {
                                                _openPopover(
                                                  _PopoverKind.speed,
                                                );
                                              }
                                            },
                                            child: Text(
                                              (_rate - 1.0).abs() < 0.01
                                                  ? '倍速'
                                                  : '${_rate}x',
                                              style: RwTypography.labelMd(
                                                (_rate - 1.0).abs() > 0.01
                                                    ? const Color(0xFFB4C5FF)
                                                    : const Color(0xFFE1E2ED),
                                                weight: FontWeight.w500,
                                              ),
                                            ),
                                          ),
                                          const SizedBox(width: 2),
                                          // 音轨
                                          PlayerBarButton(
                                            key: _anchorKeys[_PopoverKind.audio],
                                            active: _activePopover ==
                                                _PopoverKind.audio,
                                            onHover: (hover) {
                                              if (hover) {
                                                _openPopover(
                                                  _PopoverKind.audio,
                                                );
                                              } else {
                                                _scheduleClosePopover();
                                              }
                                            },
                                            onTap: () {
                                              if (_activePopover ==
                                                  _PopoverKind.audio) {
                                                _dismissPopups();
                                              } else {
                                                _openPopover(
                                                  _PopoverKind.audio,
                                                );
                                              }
                                            },
                                            child: Text(
                                              '音轨',
                                              style: RwTypography.labelMd(
                                                const Color(0xFFE1E2ED),
                                              ),
                                            ),
                                          ),
                                          const SizedBox(width: 2),
                                          // 字幕
                                          PlayerBarButton(
                                            key: _anchorKeys[
                                                _PopoverKind.subtitle],
                                            active: _activePopover ==
                                                _PopoverKind.subtitle,
                                            onHover: (hover) {
                                              if (hover) {
                                                _openPopover(
                                                  _PopoverKind.subtitle,
                                                );
                                              } else {
                                                _scheduleClosePopover();
                                              }
                                            },
                                            onTap: () {
                                              if (_activePopover ==
                                                  _PopoverKind.subtitle) {
                                                _dismissPopups();
                                              } else {
                                                _openPopover(
                                                  _PopoverKind.subtitle,
                                                );
                                              }
                                            },
                                            child: Text(
                                              '字幕',
                                              style: RwTypography.labelMd(
                                                _activeExternalSubName !=
                                                            null ||
                                                        _activeSubtitleId !=
                                                            'no'
                                                    ? const Color(0xFFB4C5FF)
                                                    : const Color(0xFFE1E2ED),
                                              ),
                                            ),
                                          ),
                                          const SizedBox(width: 2),
                                          // 音量（点击静音，悬停竖向滑条，独立响应滚轮微调）
                                          Listener(
                                            onPointerSignal: (event) {
                                              if (event is PointerScrollEvent &&
                                                  !_dialogOpen) {
                                                final delta =
                                                    event.scrollDelta.dy > 0
                                                        ? -5.0
                                                        : 5.0;
                                                unawaited(_stepVolume(delta));
                                              }
                                            },
                                            child: PlayerBarButton(
                                              key: _anchorKeys[
                                                  _PopoverKind.volume],
                                              tooltip: _muted || _volume <= 0
                                                  ? '取消静音 (M)'
                                                  : '静音 (M)',
                                              active: _activePopover ==
                                                  _PopoverKind.volume,
                                              onHover: (hover) {
                                                if (hover) {
                                                  _openPopover(
                                                    _PopoverKind.volume,
                                                  );
                                                } else {
                                                  _scheduleClosePopover();
                                                }
                                              },
                                              onTap: _toggleMute,
                                              padding:
                                                  const EdgeInsets.symmetric(
                                                horizontal: 8,
                                                vertical: 5,
                                              ),
                                              child: _buildVolumeIcon(),
                                            ),
                                          ),
                                          const SizedBox(width: 2),
                                          // 设置（画面比例 + 内核日志）
                                          PlayerBarButton(
                                            key: _anchorKeys[
                                                _PopoverKind.settings],
                                            tooltip: '设置',
                                            active: _activePopover ==
                                                _PopoverKind.settings,
                                            onHover: (hover) {
                                              if (hover) {
                                                _openPopover(
                                                  _PopoverKind.settings,
                                                );
                                              } else {
                                                _scheduleClosePopover();
                                              }
                                            },
                                            onTap: () {
                                              if (_activePopover ==
                                                  _PopoverKind.settings) {
                                                _dismissPopups();
                                              } else {
                                                _openPopover(
                                                  _PopoverKind.settings,
                                                );
                                              }
                                            },
                                            padding: const EdgeInsets.symmetric(
                                              horizontal: 8,
                                              vertical: 5,
                                            ),
                                            child: const Icon(
                                              Icons.settings_outlined,
                                              color: Color(0xFFE1E2ED),
                                              size: 19,
                                            ),
                                          ),
                                          const SizedBox(width: 2),
                                          // 全屏
                                          if (_isDesktop)
                                            PlayerBarButton(
                                              tooltip: _isFullScreen
                                                  ? '退出全屏 (F / Esc)'
                                                  : '全屏 (F)',
                                              onTap: _toggleFullScreen,
                                              padding:
                                                  const EdgeInsets.symmetric(
                                                horizontal: 8,
                                                vertical: 5,
                                              ),
                                              child: Icon(
                                                _isFullScreen
                                                    ? Icons
                                                        .fullscreen_exit_rounded
                                                    : Icons.fullscreen_rounded,
                                                color: const Color(0xFFE1E2ED),
                                                size: 21,
                                              ),
                                            ),
                                        ],
                                      ),
                                    ],
                                  ),
                                ),
                              ),
                            ),
                          ),
                        ),
                      ),
                    ),

                    // 悬停/点击浮层面板（置于底栏之上，严禁穿透）
                    _buildActivePopover(),

                    // 视频内右键菜单（置于最顶层，严禁穿透）
                    _buildContextMenu(constraints),
                  ],
                ),
            );
          },
        ),
      ),
    );
  }
}
