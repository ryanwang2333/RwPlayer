import 'dart:async';
import 'package:flutter/material.dart';
import '../models/source_config.dart';
import '../ui/theme/rw_theme_tokens.dart';

/// 播放器角落半透明实时拉流诊断浮层。
/// 展示：直链域名与实际 IP (IPv4/IPv6)、建连 RTT、实时速率、并发 Worker、
/// LRU 缓存命中率、已缓冲 MB、302 缓存 TTL 与续期次数、EOF 尾片分离状态。
class DiagnosticsOverlay extends StatefulWidget {
  final DiagnosticsSnapshot Function() snapshotProvider;
  final Duration refreshInterval;

  const DiagnosticsOverlay({
    super.key,
    required this.snapshotProvider,
    this.refreshInterval = const Duration(seconds: 1),
  });

  @override
  State<DiagnosticsOverlay> createState() => _DiagnosticsOverlayState();
}

class _DiagnosticsOverlayState extends State<DiagnosticsOverlay> {
  Timer? _timer;
  DiagnosticsSnapshot _snap = const DiagnosticsSnapshot();

  @override
  void initState() {
    super.initState();
    _snap = widget.snapshotProvider();
    _timer = Timer.periodic(widget.refreshInterval, (_) {
      if (!mounted) return;
      setState(() {
        _snap = widget.snapshotProvider();
      });
    });
  }

  @override
  void dispose() {
    _timer?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final ipTag = _snap.isIpv4 ? 'IPv4' : 'IPv6';
    return IgnorePointer(
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
        decoration: BoxDecoration(
          color: const Color(0xC811131B),
          borderRadius: BorderRadius.circular(RwRadii.md),
          border: Border.all(color: const Color(0x24FFFFFF)),
        ),
        child: DefaultTextStyle(
          style: RwTypography.monoSm(
            const Color(0xFFE1E2ED),
            fontSize: 12,
          ).copyWith(height: 1.4),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisSize: MainAxisSize.min,
            children: [
              Text('CDN: ${_snap.activeHost.isEmpty ? "-" : _snap.activeHost}'),
              Text('IP:  ${_snap.activeIp.isEmpty ? "-" : _snap.activeIp} [$ipTag]  RTT: ${_snap.connectRttMs}ms'),
              Text('速率: ${_snap.speedMBs.toStringAsFixed(2)} MB/s  Workers: ${_snap.activeWorkers}'),
              Text(
                '缓存: ${_snap.bufferedMB.toStringAsFixed(1)} MB (${_snap.cachedChunks} 片)  '
                '命中率: ${(_snap.cacheHitRatio * 100).toStringAsFixed(0)}%',
              ),
              Text(
                '302 TTL: ${_snap.urlCacheTtlSecs}s (续期 ${_snap.urlRefreshCount} 次)  '
                '尾片保护: ${_snap.eofTailSplitActive ? "已触发" : "待命"}',
              ),
            ],
          ),
        ),
      ),
    );
  }
}
