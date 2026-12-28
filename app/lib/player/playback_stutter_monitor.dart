import 'dart:async';
import 'dart:io';

import 'package:mpv_kit_video/mpv_kit_video.dart';

import '../models/source_config.dart';
import 'mpv_kit_backend.dart';

/// 临时诊断监视器：在不改变任何播放参数的前提下，精准记录 4K 卡顿/声音拖滞瞬间的
/// mpv 内部状态（掉帧、缓存停顿、avsync 跳变、音频设备、渲染事件、Dart 事件循环延迟、代理快照）。
class PlaybackStutterMonitor {
  static final String defaultLogPath =
      '${Directory.systemTemp.path}${Platform.pathSeparator}rwplayer_stutter.log';

  final MpvKitBackend backend;
  final DiagnosticsSnapshot Function() diagnosticsProvider;
  final String fileName;
  final String hwdecMode;
  final String logPath;

  Timer? _sampleTimer;
  Timer? _runtimeInfoTimer;
  StreamSubscription<bool>? _bufferingSub;
  StreamSubscription<String>? _logSub;
  StreamSubscription<MpvVideoEvent>? _videoEventSub;

  IOSink? _sink;
  bool _disposed = false;
  bool _runtimeInfoLogged = false;

  final Stopwatch _wallClock = Stopwatch()..start();
  int _lastTickMs = 0;
  int _lastSlipCheckMs = 0;
  Duration? _lastSlipPos;
  int _lastHeartbeatMs = 0;
  bool _wasPlaying = false;

  bool _inCacheStall = false;
  int _cacheStallStartMs = 0;

  int _lastFrameDrops = 0;
  int _lastDecoderDrops = 0;
  int _lastVoDelayed = 0;
  int _lastMistimed = 0;
  double _lastTotalAvsyncChange = 0.0;
  int _lastLowCacheLogMs = -10000;
  int _lastAvsyncLogMs = -10000;
  int _lastUrlRefreshCount = 0;
  int _lastActiveWorkers = 0;
  int _cacheStallCount = 0;

  PlaybackStutterMonitor({
    required this.backend,
    required this.diagnosticsProvider,
    required this.fileName,
    required this.hwdecMode,
    String? logPath,
  }) : logPath = logPath ?? defaultLogPath;

  void start() {
    if (_disposed || !Platform.isWindows) return;
    try {
      final file = File(logPath);
      _sink = file.openWrite(mode: FileMode.append);
    } catch (_) {
      return;
    }

    _lastTickMs = _wallClock.elapsedMilliseconds;
    _lastSlipCheckMs = _lastTickMs;
    _lastHeartbeatMs = _lastTickMs;
    _lastUrlRefreshCount = diagnosticsProvider().urlRefreshCount;
    _lastActiveWorkers = diagnosticsProvider().activeWorkers;

    _write(
      'SESSION_START',
      'file="$fileName" hwdecMode=$hwdecMode renderer="${backend.renderSummary}" log="$logPath"',
    );

    _bufferingSub = backend.bufferingStream.listen((isBuffering) {
      if (_disposed) return;
      final nowMs = _wallClock.elapsedMilliseconds;
      if (isBuffering && !_inCacheStall) {
        _inCacheStall = true;
        _cacheStallStartMs = nowMs;
        _cacheStallCount++;
        _write(
          'CACHE_STALL_START',
          'pos=${_fmtPos(backend.currentPosition)} ${_proxySummary()} ${_mpvCacheSummary()}',
        );
      } else if (!isBuffering && _inCacheStall) {
        _inCacheStall = false;
        final dur = nowMs - _cacheStallStartMs;
        _write(
          'CACHE_STALL_END',
          'durMs=$dur pos=${_fmtPos(backend.currentPosition)} ${_proxySummary()} ${_mpvCacheSummary()}',
        );
      }
    });

    _logSub = backend.logStream.listen((line) {
      if (_disposed) return;
      if (line.startsWith('[warn]') ||
          line.startsWith('[error]') ||
          line.startsWith('[fatal]')) {
        _write('MPV_LOG', line.replaceAll('\n', ' '));
      }
    });

    _videoEventSub = backend.videoEventStream.listen((event) {
      if (_disposed) return;
      if (event.kind != MpvVideoEventKind.active &&
          event.kind != MpvVideoEventKind.idle) {
        _write('VIDEO_EVENT', '$event');
      }
    });

    _runtimeInfoTimer = Timer(const Duration(seconds: 2), _logRuntimeInfo);
    _sampleTimer = Timer.periodic(
      const Duration(milliseconds: 100),
      (_) => _sampleTick(),
    );
  }

  void _logRuntimeInfo() {
    if (_disposed || _runtimeInfoLogged) return;
    final w = _readProp('width');
    if (w == null) {
      _runtimeInfoTimer = Timer(const Duration(seconds: 1), _logRuntimeInfo);
      return;
    }
    _runtimeInfoLogged = true;
    final keys = [
      'hwdec-current',
      'video-codec',
      'video-params',
      'container-fps',
      'estimated-vf-fps',
      'display-fps-override',
      'video-sync',
      'video-timing-offset',
      'hdr-compute-peak',
      'target-colorspace-hint',
      'tone-mapping',
      'current-ao',
      'audio-device',
      'audio-codec',
      'audio-params',
      'audio-buffer',
      'audio-pitch-correction',
      'demuxer-max-bytes',
      'demuxer-max-back-bytes',
      'demuxer-hysteresis-bytes',
      'stream-buffer-size',
      'current-vo',
    ];
    final buf = StringBuffer();
    for (final k in keys) {
      buf.write('$k=${_readProp(k)} ');
    }
    _write('RUNTIME_INFO', buf.toString().trim());
  }

  void _sampleTick() {
    if (_disposed) return;
    final nowMs = _wallClock.elapsedMilliseconds;
    final wallDeltaMs = nowMs - _lastTickMs;
    _lastTickMs = nowMs;

    final playing = backend.isPlaying;
    final curPos = backend.currentPosition;
    final speed = backend.currentRate;

    if (wallDeltaMs > 140) {
      _write(
        'UI_STALL',
        'wallDeltaMs=$wallDeltaMs playing=$playing pos=${_fmtPos(curPos)}',
      );
    }

    final frameDrops = _readInt('frame-drop-count');
    final decoderDrops = _readInt('decoder-frame-drop-count');
    final voDelayed = _readInt('vo-delayed-frame-count');
    final mistimed = _readInt('mistimed-frame-count');

    final dFrame = frameDrops - _lastFrameDrops;
    final dDec = decoderDrops - _lastDecoderDrops;
    final dVo = voDelayed - _lastVoDelayed;
    final dMis = mistimed - _lastMistimed;
    if (dFrame > 0 || dDec > 0 || dVo > 0 || dMis > 0) {
      _write(
        'DROP_DELTA',
        'pos=${_fmtPos(curPos)} dFrame=$dFrame dDec=$dDec dVo=$dVo dMis=$dMis '
            'tot=($frameDrops,$decoderDrops,$voDelayed,$mistimed) '
            'avsync=${_fmtDouble(_readDouble('avsync'))} '
            'cacheDur=${_fmtDouble(_readDouble('demuxer-cache-duration'))}s',
      );
    }
    _lastFrameDrops = frameDrops;
    _lastDecoderDrops = decoderDrops;
    _lastVoDelayed = voDelayed;
    _lastMistimed = mistimed;

    final avsync = _readDouble('avsync');
    final totalAvsyncChange = _readDouble('total-avsync-change');
    final dAvChange = totalAvsyncChange - _lastTotalAvsyncChange;
    _lastTotalAvsyncChange = totalAvsyncChange;
    if (playing &&
        (avsync.abs() > 0.030 || dAvChange.abs() > 0.025) &&
        nowMs - _lastAvsyncLogMs > 500) {
      _lastAvsyncLogMs = nowMs;
      _write(
        'AVSYNC_SPIKE',
        'pos=${_fmtPos(curPos)} avsync=${_fmtDouble(avsync)} '
            'dTotalAv=${_fmtDouble(dAvChange)} totalAv=${_fmtDouble(totalAvsyncChange)} '
            '${_mpvCacheSummary()} ${_proxySummary()}',
      );
    }

    if (!playing || !_wasPlaying) {
      _lastSlipCheckMs = nowMs;
      _lastSlipPos = curPos;
    } else {
      final winWallMs = nowMs - _lastSlipCheckMs;
      if (winWallMs >= 1000 && _lastSlipPos != null) {
        final posDeltaMs = curPos.inMilliseconds - _lastSlipPos!.inMilliseconds;
        final expectedMs = winWallMs * speed;
        final slipMs = expectedMs - posDeltaMs;
        // 忽略明显的 seek 跳转
        final likelySeek = posDeltaMs.abs() > 3000;
        if (!likelySeek && (slipMs > 120 || posDeltaMs < -20)) {
          _write(
            'POS_SLIP',
            'pos=${_fmtPos(curPos)} winWallMs=$winWallMs posDeltaMs=$posDeltaMs '
                'slipMs=${slipMs.toStringAsFixed(0)} buffering=${backend.isBuffering} '
                'hwdec=${_readProp('hwdec-current')} avsync=${_fmtDouble(avsync)} '
                '${_mpvCacheSummary()} ${_proxySummary()}',
          );
        }
        _lastSlipCheckMs = nowMs;
        _lastSlipPos = curPos;
      }
    }

    if (playing) {
      final cacheDur = _readDouble('demuxer-cache-duration');
      if (cacheDur >= 0 && cacheDur < 2.0 && nowMs - _lastLowCacheLogMs > 1000) {
        _lastLowCacheLogMs = nowMs;
        _write(
          'CACHE_LOW',
          'pos=${_fmtPos(curPos)} cacheDur=${_fmtDouble(cacheDur)}s ${_proxySummary()}',
        );
      }
    }

    final snap = diagnosticsProvider();
    if (_lastActiveWorkers == 0 && snap.activeWorkers > 0) {
      _write(
        'PROXY_BURST_START',
        'pos=${_fmtPos(curPos)} hwdec=${_readProp('hwdec-current')} '
            '${_mpvCacheSummary()} ${_proxySummary(snap)}',
      );
    } else if (_lastActiveWorkers > 0 && snap.activeWorkers == 0) {
      _write(
        'PROXY_BURST_END',
        'pos=${_fmtPos(curPos)} hwdec=${_readProp('hwdec-current')} '
            '${_mpvCacheSummary()} ${_proxySummary(snap)}',
      );
    }
    _lastActiveWorkers = snap.activeWorkers;

    if (snap.urlRefreshCount != _lastUrlRefreshCount) {
      _write(
        'PROXY_URL_REFRESH',
        'pos=${_fmtPos(curPos)} refreshCount=$_lastUrlRefreshCount->${snap.urlRefreshCount} '
            '${_proxySummary(snap)}',
      );
      _lastUrlRefreshCount = snap.urlRefreshCount;
    }

    if (nowMs - _lastHeartbeatMs >= 5000) {
      _lastHeartbeatMs = nowMs;
      _write(
        'HEARTBEAT',
        'playing=$playing pos=${_fmtPos(curPos)} '
            'hwdec=${_readProp('hwdec-current')} ao=${_readProp('current-ao')} '
            'drops=($frameDrops,$decoderDrops,$voDelayed,$mistimed) '
            'cacheStalls=$_cacheStallCount avsync=${_fmtDouble(avsync)} '
            'totalAv=${_fmtDouble(totalAvsyncChange)} '
            '${_mpvCacheSummary()} ${_proxySummary(snap)}',
      );
    }

    _wasPlaying = playing;
  }

  String _mpvCacheSummary() {
    final dur = _readDouble('demuxer-cache-duration');
    final bufState = _readProp('cache-buffering-state');
    final pausedCache = _readProp('paused-for-cache');
    final fwBytes = _readProp('demuxer-cache-state/fw-bytes');
    return 'mpvCache=(dur=${_fmtDouble(dur)}s,pct=$bufState,paused=$pausedCache,fwBytes=$fwBytes)';
  }

  String _proxySummary([DiagnosticsSnapshot? provided]) {
    final s = provided ?? diagnosticsProvider();
    return 'proxy=(spd=${s.speedMBs.toStringAsFixed(2)}MB/s,buf=${s.bufferedMB.toStringAsFixed(1)}MB,'
        'chunks=${s.cachedChunks},w=${s.activeWorkers},hit=${(s.cacheHitRatio * 100).toStringAsFixed(0)}%,'
        'rtt=${s.connectRttMs}ms,ttl=${s.urlCacheTtlSecs}s,ref=${s.urlRefreshCount})';
  }

  Object? _readProp(String name) {
    try {
      return backend.rawPlayer.mpv.tryGetProperty(name);
    } catch (_) {
      return null;
    }
  }

  int _readInt(String name) {
    final v = _readProp(name);
    if (v is int) return v;
    if (v is num) return v.toInt();
    return 0;
  }

  double _readDouble(String name) {
    final v = _readProp(name);
    if (v is num) return v.toDouble();
    return 0.0;
  }

  String _fmtDouble(double v) => v.toStringAsFixed(4);

  String _fmtPos(Duration d) {
    final totalMs = d.inMilliseconds;
    final mins = totalMs ~/ 60000;
    final secs = (totalMs % 60000) ~/ 1000;
    final ms = totalMs % 1000;
    return '${mins.toString().padLeft(2, '0')}:'
        '${secs.toString().padLeft(2, '0')}.'
        '${ms.toString().padLeft(3, '0')}';
  }

  void _write(String tag, String body) {
    final ts = DateTime.now().toIso8601String();
    try {
      _sink?.writeln('$ts [$tag] $body');
    } catch (_) {}
  }

  void dispose() {
    if (_disposed) return;
    _disposed = true;
    _sampleTimer?.cancel();
    _runtimeInfoTimer?.cancel();
    _bufferingSub?.cancel();
    _logSub?.cancel();
    _videoEventSub?.cancel();
    _write(
      'SESSION_END',
      'cacheStalls=$_cacheStallCount drops=($_lastFrameDrops,$_lastDecoderDrops,$_lastVoDelayed,$_lastMistimed)',
    );
    try {
      _sink?.flush();
      _sink?.close();
    } catch (_) {}
    _sink = null;
  }
}
