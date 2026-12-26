import '../../core/openlist_api.dart';
import '../../player/subtitle_matcher.dart';

/// 桌面端共享的媒体格式化与文件名轻量解析工具（无副作用、纯函数）。
abstract final class MediaUtils {
  static String formatBytes(int bytes) {
    if (bytes <= 0) return '-';
    if (bytes >= 1024 * 1024 * 1024) {
      return '${(bytes / (1024 * 1024 * 1024)).toStringAsFixed(1)} GB';
    }
    if (bytes >= 1024 * 1024) {
      return '${(bytes / (1024 * 1024)).toStringAsFixed(0)} MB';
    }
    return '${(bytes / 1024).toStringAsFixed(0)} KB';
  }

  static String formatDurationMs(int ms) {
    if (ms <= 0) return '00:00';
    final d = Duration(milliseconds: ms);
    final h = d.inHours;
    final m = d.inMinutes.remainder(60).toString().padLeft(2, '0');
    final s = d.inSeconds.remainder(60).toString().padLeft(2, '0');
    return h > 0 ? '${h.toString().padLeft(2, '0')}:$m:$s' : '$m:$s';
  }

  static String formatRemaining(int positionMs, int durationMs) {
    if (durationMs <= 0) return '正在播放';
    final remMs = (durationMs - positionMs).clamp(0, durationMs);
    final remMins = (remMs / 60000).ceil();
    if (remMins <= 0) return '已看完';
    if (remMins < 60) return '剩余 $remMins 分钟';
    final h = remMins ~/ 60;
    final m = remMins % 60;
    return m > 0 ? '剩余 $h 小时 $m 分' : '剩余 $h 小时';
  }

  static String formatRelativeTime(int epochMs) {
    if (epochMs <= 0) return '';
    final dt = DateTime.fromMillisecondsSinceEpoch(epochMs);
    final now = DateTime.now();
    final diff = now.difference(dt);
    final hm =
        '${dt.hour.toString().padLeft(2, '0')}:${dt.minute.toString().padLeft(2, '0')}';

    final todayStart = DateTime(now.year, now.month, now.day);
    final dtStart = DateTime(dt.year, dt.month, dt.day);
    final dayDiff = todayStart.difference(dtStart).inDays;

    if (dayDiff == 0) return '今天 $hm';
    if (dayDiff == 1) return '昨天 $hm';
    if (dayDiff > 1 && dayDiff < 7) return '$dayDiff 天前';
    if (diff.inDays < 14) return '上周';
    return '${dt.month}月${dt.day}日';
  }

  /// 从文件名轻量识别画质/音频格式徽标（如 `4K DV`、`IMAX 4K`、`4K HDR`、`4K`、`1080p`、`FLAC`）。
  static String? detectQualityBadge(String fileName) {
    final lower = fileName.toLowerCase();
    if (isAudioFile(fileName)) {
      if (lower.endsWith('.dsf') || lower.endsWith('.dff')) return 'DSD';
      if (lower.endsWith('.flac')) return 'FLAC';
      if (lower.endsWith('.alac')) return 'ALAC';
      if (lower.endsWith('.ape')) return 'APE';
      if (lower.endsWith('.wav')) return 'WAV';
      if (lower.endsWith('.wv')) return 'WV';
      if (lower.endsWith('.mp3')) return 'MP3';
      if (lower.endsWith('.aac')) return 'AAC';
      if (lower.endsWith('.m4a')) return 'M4A';
      if (lower.endsWith('.ogg')) return 'OGG';
      if (lower.endsWith('.opus')) return 'OPUS';
      return 'AUDIO';
    }

    final has4k = lower.contains('2160p') ||
        lower.contains('4k') ||
        lower.contains('uhd');
    final hasDv = RegExp(r'(^|[\s._\-\[\]])(dv|dovi|dolby[\s._-]?vision)([\s._\-\[\]]|$)')
        .hasMatch(lower);
    final hasImax = lower.contains('imax');
    final hasHdr = lower.contains('hdr10+') ||
        lower.contains('hdr10') ||
        lower.contains('hdr');
    final has1080 = lower.contains('1080p') || lower.contains('1080i');
    final has720 = lower.contains('720p');

    if (has4k && hasDv) return '4K DV';
    if (has4k && hasImax) return 'IMAX 4K';
    if (has4k && hasHdr) return '4K HDR';
    if (has4k) return '4K';
    if (hasDv) return 'DV';
    if (hasHdr) return 'HDR';
    if (has1080) return '1080p';
    if (has720) return '720p';
    return null;
  }

  /// 是否为无损或常见音频文件。
  static bool isAudioFile(String fileName) {
    final lower = fileName.toLowerCase();
    return lower.endsWith('.flac') ||
        lower.endsWith('.alac') ||
        lower.endsWith('.wav') ||
        lower.endsWith('.dsf') ||
        lower.endsWith('.dff') ||
        lower.endsWith('.ape') ||
        lower.endsWith('.mp3') ||
        lower.endsWith('.m4a') ||
        lower.endsWith('.aac') ||
        lower.endsWith('.ogg') ||
        lower.endsWith('.opus') ||
        lower.endsWith('.wv');
  }

  /// 拆分主文件名与扩展名（用于主文件名加粗、扩展名淡化显示）。
  static ({String stem, String ext}) splitName(String name) {
    final dot = name.lastIndexOf('.');
    if (dot <= 0) return (stem: name, ext: '');
    return (stem: name.substring(0, dot), ext: name.substring(dot));
  }

  /// 判断当前视频文件是否匹配到同目录外挂字幕。
  static bool hasSiblingSubtitleMatch(
    String videoFileName,
    List<OpenListEntry> siblingSubtitles,
  ) {
    return siblingSubtitles.any(
      (sub) => SubtitleMatcher.isSameNameSubtitle(
        videoFileName: videoFileName,
        subtitleFileName: sub.name,
      ),
    );
  }

  /// 将路径规范化拆分出面包屑各级 `(label, path)`。
  static List<({String label, String path})> buildBreadcrumbs(
    String fullPath, {
    String rootLabel = '根目录',
  }) {
    final parts = fullPath
        .replaceAll('\\', '/')
        .split('/')
        .where((p) => p.isNotEmpty)
        .toList();
    final crumbs = <({String label, String path})>[
      (label: rootLabel, path: '/'),
    ];
    var acc = '';
    for (final p in parts) {
      acc = '$acc/$p';
      crumbs.add((label: p, path: acc));
    }
    return crumbs;
  }

  static String parentPath(String path) {
    final normalized = path.replaceAll('\\', '/');
    if (normalized == '/' || normalized.isEmpty) return '/';
    final parts = normalized.split('/').where((p) => p.isNotEmpty).toList();
    if (parts.length <= 1) return '/';
    return '/${parts.sublist(0, parts.length - 1).join('/')}';
  }

  static String fileNameFromPath(String path) {
    final normalized = path.replaceAll('\\', '/');
    final parts = normalized.split('/').where((p) => p.isNotEmpty).toList();
    return parts.isEmpty ? '/' : parts.last;
  }

  static final RegExp _naturalTokenRe = RegExp(r'(\d+|\D+)');

  /// 自然排序比较器：正确排列 `S01E02 < S01E10`、`第2集 < 第10集`、`2 < 10`，
  /// 避免字典序错乱；纯数值比较不依赖 `int.parse`，可安全处理超长数字串。
  static int naturalCompare(String a, String b) {
    final tokensA = _naturalTokenRe.allMatches(a).map((m) => m.group(0)!).toList();
    final tokensB = _naturalTokenRe.allMatches(b).map((m) => m.group(0)!).toList();
    final minLen = tokensA.length < tokensB.length ? tokensA.length : tokensB.length;

    for (var i = 0; i < minLen; i++) {
      final ta = tokensA[i];
      final tb = tokensB[i];
      if (ta == tb) continue;

      final aIsDigit = ta.codeUnitAt(0) >= 0x30 && ta.codeUnitAt(0) <= 0x39;
      final bIsDigit = tb.codeUnitAt(0) >= 0x30 && tb.codeUnitAt(0) <= 0x39;
      if (aIsDigit && bIsDigit) {
        final strippedA = ta.replaceFirst(RegExp(r'^0+'), '');
        final strippedB = tb.replaceFirst(RegExp(r'^0+'), '');
        final normA = strippedA.isEmpty ? '0' : strippedA;
        final normB = strippedB.isEmpty ? '0' : strippedB;
        if (normA.length != normB.length) {
          return normA.length.compareTo(normB.length);
        }
        final cmp = normA.compareTo(normB);
        if (cmp != 0) return cmp;
        // 数值相等时（如 `02` vs `2`），较短串排前保证稳定全序
        final lenCmp = ta.length.compareTo(tb.length);
        if (lenCmp != 0) return lenCmp;
        continue;
      }

      final lowerCmp = ta.toLowerCase().compareTo(tb.toLowerCase());
      if (lowerCmp != 0) return lowerCmp;
      final rawCmp = ta.compareTo(tb);
      if (rawCmp != 0) return rawCmp;
    }
    return tokensA.length.compareTo(tokensB.length);
  }

  /// 将目录条目中的视频文件按自然排序返回（不修改原列表）。
  static List<OpenListEntry> sortVideosNaturally(Iterable<OpenListEntry> entries) {
    final videos = entries.where((e) => e.isVideo).toList()
      ..sort((a, b) => naturalCompare(a.name, b.name));
    return videos;
  }

  /// 从剧集列表中定位当前播放文件下标；未找到返回 `-1`。
  static int findEpisodeIndex(List<OpenListEntry> episodes, String fileName) {
    return episodes.indexWhere((e) => e.name == fileName);
  }
}
