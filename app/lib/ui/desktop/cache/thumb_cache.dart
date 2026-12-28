import 'dart:convert';
import 'dart:io';

import 'package:path_provider/path_provider.dart';

import '../../../core/network/openlist_api.dart';

/// 历史记录 16:9 本地预览图缓存（零额外 CDN 流量）。
/// 由 `libmpv` 在视频出画后通过 `screenshot-to-file <path> video` 轻量保存，
/// 路径规则：`%LOCALAPPDATA%\rw_player\thumbs\<FNV1a64(normalizedFilePath)>.jpg`。
abstract final class HistoryThumbCache {
  static const int maxThumbCount = 120;
  static const int maxTotalBytes = 32 * 1024 * 1024; // 32 MB

  static String? _cachedDirPath;

  /// 计算归一化路径对应的稳定 16 位十六进制 FNV-1a 64 位哈希文件名。
  static String hashFileName(String filePath) {
    final normalized = LocalAppState.normalizePath(filePath);
    final bytes = utf8.encode(normalized);
    // FNV-1a 64-bit: offset basis & prime（使用 BigInt 避免 JS/Dart 精度问题）
    final mask = BigInt.parse('ffffffffffffffff', radix: 16);
    var hash = BigInt.parse('cbf29ce484222325', radix: 16);
    final prime = BigInt.parse('100000001b3', radix: 16);
    for (final b in bytes) {
      hash = (hash ^ BigInt.from(b)) & mask;
      hash = (hash * prime) & mask;
    }
    return '${hash.toRadixString(16).padLeft(16, '0')}.jpg';
  }

  /// 获取缩略图缓存目录（Windows 优先使用 `%LOCALAPPDATA%\rw_player\thumbs`）。
  static Future<Directory> ensureThumbDir() async {
    if (_cachedDirPath != null) {
      final dir = Directory(_cachedDirPath!);
      if (!await dir.exists()) {
        await dir.create(recursive: true);
      }
      return dir;
    }

    String basePath;
    if (Platform.isWindows) {
      final localAppData = Platform.environment['LOCALAPPDATA'];
      if (localAppData != null && localAppData.isNotEmpty) {
        basePath =
            '$localAppData${Platform.pathSeparator}rw_player${Platform.pathSeparator}thumbs';
      } else {
        final support = await getApplicationSupportDirectory();
        basePath = '${support.path}${Platform.pathSeparator}thumbs';
      }
    } else {
      final support = await getApplicationSupportDirectory();
      basePath = '${support.path}${Platform.pathSeparator}thumbs';
    }

    final dir = Directory(basePath);
    if (!await dir.exists()) {
      await dir.create(recursive: true);
    }
    _cachedDirPath = dir.path;
    return dir;
  }

  /// 同步计算路径（若目录已初始化）。
  static String? resolvePathSync(String filePath) {
    final dir = _cachedDirPath;
    if (dir == null) return null;
    return '$dir${Platform.pathSeparator}${hashFileName(filePath)}';
  }

  /// 异步解析并确保目录存在，返回缩略图绝对路径。
  static Future<String> resolvePath(String filePath) async {
    final dir = await ensureThumbDir();
    return '${dir.path}${Platform.pathSeparator}${hashFileName(filePath)}';
  }

  /// 按最后修改时间裁剪超限缩略图（防止缓存目录无限增长）。
  static Future<void> pruneIfNeeded() async {
    try {
      final dir = await ensureThumbDir();
      final files = <({File file, DateTime mtime, int size})>[];
      var totalBytes = 0;
      await for (final entity in dir.list(followLinks: false)) {
        if (entity is! File) continue;
        final lower = entity.path.toLowerCase();
        if (!lower.endsWith('.jpg') && !lower.endsWith('.jpeg')) continue;
        final stat = await entity.stat();
        totalBytes += stat.size;
        files.add((file: entity, mtime: stat.modified, size: stat.size));
      }
      if (files.length <= maxThumbCount && totalBytes <= maxTotalBytes) {
        return;
      }
      files.sort((a, b) => a.mtime.compareTo(b.mtime));
      var remainingCount = files.length;
      for (final item in files) {
        if (remainingCount <= maxThumbCount && totalBytes <= maxTotalBytes) {
          break;
        }
        try {
          await item.file.delete();
          totalBytes -= item.size;
          remainingCount--;
        } catch (_) {}
      }
    } catch (_) {}
  }

  /// 删除某条视频对应的本地缩略图（如从历史记录移除单条时）。
  static Future<void> deleteThumb(String filePath) async {
    try {
      final p = await resolvePath(filePath);
      final f = File(p);
      if (await f.exists()) {
        await f.delete();
      }
    } catch (_) {}
  }

  /// 统计缩略图缓存总字节数。
  static Future<int> getTotalBytes() async {
    var total = 0;
    try {
      final dir = await ensureThumbDir();
      await for (final entity in dir.list(followLinks: false)) {
        if (entity is! File) continue;
        try {
          total += (await entity.stat()).size;
        } catch (_) {}
      }
    } catch (_) {}
    return total;
  }

  /// 清空全部缩略图缓存（如清空历史记录时）。
  static Future<void> clearAll() async {
    try {
      final dir = await ensureThumbDir();
      await for (final entity in dir.list(followLinks: false)) {
        if (entity is File) {
          try {
            await entity.delete();
          } catch (_) {}
        }
      }
    } catch (_) {}
  }
}
