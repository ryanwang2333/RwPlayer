import 'dart:typed_data';

import 'package:flutter/material.dart';

import '../../../core/music/music_library_service.dart';
import '../../../models/source_config.dart';
import '../../theme/rw_theme_tokens.dart';
import '../cache/poster_cache.dart';

/// 通用专辑/曲目封面组件：
/// - 优先展示音频文件内嵌封面字节 [embeddedBytes]；
/// - 其次通过 `MusicLibraryService.resolveCoverUrl` 获取同目录 `coverPath` 直链并复用 `RwCachedImage`（`PosterCache` 磁盘缓存）；
/// - 无封面或解析失败时显示柔和渐变音乐卡片。
class MusicCoverArt extends StatefulWidget {
  final Uint8List? embeddedBytes;
  final String? coverPath;
  final String seedText;
  final MusicLibraryService? musicService;
  final OpenListSource? connection;
  final Future<void> Function(String token)? onTokenRefreshed;
  final double borderRadius;
  final double iconSize;
  final bool forceDarkFallback;

  const MusicCoverArt({
    super.key,
    this.embeddedBytes,
    required this.coverPath,
    required this.seedText,
    required this.musicService,
    required this.connection,
    this.onTokenRefreshed,
    this.borderRadius = RwRadii.md,
    this.iconSize = 28,
    this.forceDarkFallback = false,
  });

  @override
  State<MusicCoverArt> createState() => _MusicCoverArtState();
}

class _MusicCoverArtState extends State<MusicCoverArt> {
  String? _resolvedUrl;
  int _reqToken = 0;

  @override
  void initState() {
    super.initState();
    _resolve();
  }

  @override
  void didUpdateWidget(covariant MusicCoverArt oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.coverPath != widget.coverPath ||
        oldWidget.connection?.baseUrl != widget.connection?.baseUrl ||
        oldWidget.connection?.token != widget.connection?.token) {
      _resolve();
    }
  }

  Future<void> _resolve() async {
    final token = ++_reqToken;
    final path = widget.coverPath?.trim();
    final service = widget.musicService;
    final conn = widget.connection;
    if (path == null || path.isEmpty || service == null || conn == null) {
      if (_resolvedUrl != null && mounted) {
        setState(() => _resolvedUrl = null);
      }
      return;
    }

    final url = await service.resolveCoverUrl(
      path,
      conn,
      onTokenRefreshed: widget.onTokenRefreshed,
    );
    if (!mounted || token != _reqToken) return;
    if (_resolvedUrl != url) {
      setState(() => _resolvedUrl = url);
    }
  }

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final dark = widget.forceDarkFallback || t.isDark;
    final seed = widget.seedText.hashCode.abs();
    final hue = (205 + (seed % 110)).toDouble();
    final bgA = HSLColor.fromAHSL(
      1,
      hue,
      dark ? 0.34 : 0.42,
      dark ? 0.22 : 0.88,
    ).toColor();
    final bgB = HSLColor.fromAHSL(
      1,
      (hue + 28) % 360,
      dark ? 0.42 : 0.36,
      dark ? 0.14 : 0.78,
    ).toColor();

    final fallback = DecoratedBox(
      decoration: BoxDecoration(
        gradient: LinearGradient(
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
          colors: [bgA, bgB],
        ),
      ),
      child: Center(
        child: Icon(
          Icons.album_rounded,
          size: widget.iconSize,
          color: (dark ? Colors.white : t.primary).withValues(alpha: 0.72),
        ),
      ),
    );

    final embedded = widget.embeddedBytes;
    Widget content;
    if (embedded != null && embedded.isNotEmpty) {
      content = Stack(
        fit: StackFit.expand,
        children: [
          fallback,
          Image.memory(
            embedded,
            fit: BoxFit.cover,
            gaplessPlayback: true,
            errorBuilder: (_, __, ___) => fallback,
          ),
        ],
      );
    } else if (_resolvedUrl != null && _resolvedUrl!.isNotEmpty) {
      content = Stack(
        fit: StackFit.expand,
        children: [
          fallback,
          RwCachedImage(
            url: _resolvedUrl,
            fit: BoxFit.cover,
            fallbackIcon: Icons.album_rounded,
            transparentWhenLoading: true,
            transparentWhenEmpty: true,
          ),
        ],
      );
    } else {
      content = fallback;
    }

    return ClipRRect(
      borderRadius: BorderRadius.circular(widget.borderRadius),
      child: content,
    );
  }
}
