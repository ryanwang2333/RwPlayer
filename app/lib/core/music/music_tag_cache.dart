import 'dart:async';
import 'dart:collection';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:path_provider/path_provider.dart';

import '../network/openlist_api.dart';

/// 纯 Dart RFC 3174 SHA-1 十六进制摘要（避免 `core/` 反向依赖 `ui/`）。
String _sha1Hex(String input) {
  final bytes = utf8.encode(input);
  final bitLength = bytes.length * 8;
  final paddedLen = ((bytes.length + 9 + 63) ~/ 64) * 64;
  final data = Uint8List(paddedLen);
  data.setAll(0, bytes);
  data[bytes.length] = 0x80;
  final bd = ByteData.sublistView(data);
  bd.setUint64(paddedLen - 8, bitLength, Endian.big);

  var h0 = 0x67452301;
  var h1 = 0xEFCDAB89;
  var h2 = 0x98BADCFE;
  var h3 = 0x10325476;
  var h4 = 0xC3D2E1F0;
  final w = Uint32List(80);

  int rotl(int x, int n) => ((x << n) | (x >>> (32 - n))) & 0xFFFFFFFF;

  for (var offset = 0; offset < paddedLen; offset += 64) {
    for (var i = 0; i < 16; i++) {
      w[i] = bd.getUint32(offset + i * 4, Endian.big);
    }
    for (var i = 16; i < 80; i++) {
      w[i] = rotl(w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16], 1);
    }

    var a = h0;
    var b = h1;
    var c = h2;
    var d = h3;
    var e = h4;

    for (var i = 0; i < 80; i++) {
      int f;
      int k;
      if (i < 20) {
        f = (b & c) | ((~b & 0xFFFFFFFF) & d);
        k = 0x5A827999;
      } else if (i < 40) {
        f = b ^ c ^ d;
        k = 0x6ED9EBA1;
      } else if (i < 60) {
        f = (b & c) | (b & d) | (c & d);
        k = 0x8F1BBCDC;
      } else {
        f = b ^ c ^ d;
        k = 0xCA62C1D6;
      }
      final temp = (rotl(a, 5) + f + e + k + w[i]) & 0xFFFFFFFF;
      e = d;
      d = c;
      c = rotl(b, 30);
      b = a;
      a = temp;
    }

    h0 = (h0 + a) & 0xFFFFFFFF;
    h1 = (h1 + b) & 0xFFFFFFFF;
    h2 = (h2 + c) & 0xFFFFFFFF;
    h3 = (h3 + d) & 0xFFFFFFFF;
    h4 = (h4 + e) & 0xFFFFFFFF;
  }

  String hex32(int v) => v.toRadixString(16).padLeft(8, '0');
  return '${hex32(h0)}${hex32(h1)}${hex32(h2)}${hex32(h3)}${hex32(h4)}';
}

/// 单首音频的本地标签 / 歌词 / 封面缓存条目。
class MusicTagCacheEntry {
  final String filePath;
  final int sizeBytes;
  final String? title;
  final String? artist;
  final String? album;
  final String? lyrics;
  final String? formatLabel;
  final String? sampleRateLabel;
  final String? bitDepthLabel;
  final double? audioBitrateKbps;
  final int? durationMs;
  final int updatedAtEpochMs;
  final Uint8List? coverBytes;

  const MusicTagCacheEntry({
    required this.filePath,
    required this.sizeBytes,
    this.title,
    this.artist,
    this.album,
    this.lyrics,
    this.formatLabel,
    this.sampleRateLabel,
    this.bitDepthLabel,
    this.audioBitrateKbps,
    this.durationMs,
    required this.updatedAtEpochMs,
    this.coverBytes,
  });

  bool get hasCover => coverBytes != null && coverBytes!.isNotEmpty;

  MusicTagCacheEntry copyWith({
    int? sizeBytes,
    String? title,
    String? artist,
    String? album,
    String? lyrics,
    String? formatLabel,
    String? sampleRateLabel,
    String? bitDepthLabel,
    double? audioBitrateKbps,
    int? durationMs,
    int? updatedAtEpochMs,
    Uint8List? coverBytes,
    bool clearCover = false,
  }) {
    return MusicTagCacheEntry(
      filePath: filePath,
      sizeBytes: sizeBytes ?? this.sizeBytes,
      title: title ?? this.title,
      artist: artist ?? this.artist,
      album: album ?? this.album,
      lyrics: lyrics ?? this.lyrics,
      formatLabel: formatLabel ?? this.formatLabel,
      sampleRateLabel: sampleRateLabel ?? this.sampleRateLabel,
      bitDepthLabel: bitDepthLabel ?? this.bitDepthLabel,
      audioBitrateKbps: audioBitrateKbps ?? this.audioBitrateKbps,
      durationMs: durationMs ?? this.durationMs,
      updatedAtEpochMs: updatedAtEpochMs ?? this.updatedAtEpochMs,
      coverBytes: clearCover ? null : (coverBytes ?? this.coverBytes),
    );
  }

  Map<String, dynamic> toJson() => {
        'filePath': LocalAppState.normalizePath(filePath),
        'sizeBytes': sizeBytes,
        if (_nonEmpty(title) != null) 'title': _nonEmpty(title),
        if (_nonEmpty(artist) != null) 'artist': _nonEmpty(artist),
        if (_nonEmpty(album) != null) 'album': _nonEmpty(album),
        if (_nonEmpty(lyrics) != null) 'lyrics': lyrics,
        if (_nonEmpty(formatLabel) != null) 'formatLabel': _nonEmpty(formatLabel),
        if (_nonEmpty(sampleRateLabel) != null)
          'sampleRateLabel': _nonEmpty(sampleRateLabel),
        if (_nonEmpty(bitDepthLabel) != null)
          'bitDepthLabel': _nonEmpty(bitDepthLabel),
        if (audioBitrateKbps != null && audioBitrateKbps! > 0)
          'audioBitrateKbps': audioBitrateKbps,
        if (durationMs != null && durationMs! > 0) 'durationMs': durationMs,
        'updatedAtEpochMs': updatedAtEpochMs,
      };

  static MusicTagCacheEntry? fromJson(
    Map<String, dynamic> json, {
    Uint8List? coverBytes,
  }) {
    final rawPath = (json['filePath'] as String?)?.trim() ?? '';
    if (rawPath.isEmpty) return null;
    final rawSize = (json['sizeBytes'] as num?)?.toInt() ?? 0;
    final rawBitrate = (json['audioBitrateKbps'] as num?)?.toDouble();
    final rawDuration = (json['durationMs'] as num?)?.toInt();
    final rawUpdated = (json['updatedAtEpochMs'] as num?)?.toInt() ?? 0;

    return MusicTagCacheEntry(
      filePath: LocalAppState.normalizePath(rawPath),
      sizeBytes: rawSize < 0 ? 0 : rawSize,
      title: _nonEmpty(json['title'] as String?),
      artist: _nonEmpty(json['artist'] as String?),
      album: _nonEmpty(json['album'] as String?),
      lyrics: _nonEmptyRaw(json['lyrics'] as String?),
      formatLabel: _nonEmpty(json['formatLabel'] as String?),
      sampleRateLabel: _nonEmpty(json['sampleRateLabel'] as String?),
      bitDepthLabel: _nonEmpty(json['bitDepthLabel'] as String?),
      audioBitrateKbps:
          (rawBitrate != null && rawBitrate > 0) ? rawBitrate : null,
      durationMs: (rawDuration != null && rawDuration > 0) ? rawDuration : null,
      updatedAtEpochMs: rawUpdated,
      coverBytes:
          (coverBytes != null && coverBytes.isNotEmpty) ? coverBytes : null,
    );
  }

  static String? _nonEmpty(String? s) {
    final trimmed = s?.trim();
    return (trimmed == null || trimmed.isEmpty) ? null : trimmed;
  }

  static String? _nonEmptyRaw(String? s) {
    if (s == null || s.trim().isEmpty) return null;
    return s;
  }
}

/// 音乐标签 / 封面 / 歌词本地磁盘缓存（Windows 位于 `%LOCALAPPDATA%\rw_player\music_tag_cache\`）。
///
/// 规则：
/// - 以归一化 `filePath` 的 SHA-1 十六进制哈希为文件基名；
/// - `<hash>.json` 存储元数据、音质参数、时长与原始歌词；
/// - `<hash>.cover` 存储提取出的内嵌封面原始字节；
/// - 写盘采用临时文件 + `rename` 原子替换；
/// - `pruneDirectory` 严格只清理**直接属于 `dirPath` 这一层**且已不在 `activeFilePaths` 中的缓存，绝不误删子目录或其他目录缓存。
abstract final class MusicTagCache {
  static const int _maxMemoryEntries = 240;

  static final LinkedHashMap<String, MusicTagCacheEntry> _memCache =
      LinkedHashMap<String, MusicTagCacheEntry>();
  static Directory? _dirOverride;
  static String? _cachedDirPath;

  /// 测试用：将缓存目录重定向到临时目录。传 `null` 恢复默认目录。
  static void setCacheDirForTesting(Directory? dir) {
    _dirOverride = dir;
    _cachedDirPath = dir?.path;
    _memCache.clear();
  }

  /// 测试用：清空内存缓存（不删除磁盘文件）。
  static void clearMemoryCacheForTesting() {
    _memCache.clear();
  }

  /// 计算归一化路径对应的 SHA-1 哈希文件名主干。
  static String hashKey(String filePath) =>
      _sha1Hex(LocalAppState.normalizePath(filePath));

  /// 确保并返回缓存目录。
  static Future<Directory> ensureCacheDir() async {
    final override = _dirOverride;
    if (override != null) {
      if (!await override.exists()) {
        await override.create(recursive: true);
      }
      return override;
    }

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
            '$localAppData${Platform.pathSeparator}rw_player${Platform.pathSeparator}music_tag_cache';
      } else {
        final support = await getApplicationSupportDirectory();
        basePath = '${support.path}${Platform.pathSeparator}music_tag_cache';
      }
    } else {
      final support = await getApplicationSupportDirectory();
      basePath = '${support.path}${Platform.pathSeparator}music_tag_cache';
    }

    final dir = Directory(basePath);
    if (!await dir.exists()) {
      await dir.create(recursive: true);
    }
    _cachedDirPath = dir.path;
    return dir;
  }

  static String _jsonPath(String dirPath, String hash) =>
      '$dirPath${Platform.pathSeparator}$hash.json';

  static String _coverPath(String dirPath, String hash) =>
      '$dirPath${Platform.pathSeparator}$hash.cover';

  static bool _matchesSize(MusicTagCacheEntry entry, int? expectedSizeBytes) {
    if (expectedSizeBytes == null || expectedSizeBytes <= 0) {
      return true;
    }
    return entry.sizeBytes == expectedSizeBytes;
  }

  static void _putMemory(String normPath, MusicTagCacheEntry entry) {
    _memCache.remove(normPath);
    _memCache[normPath] = entry;
    while (_memCache.length > _maxMemoryEntries) {
      _memCache.remove(_memCache.keys.first);
    }
  }

  /// 同步探测内存缓存（供首帧 0ms 渲染使用）。
  static MusicTagCacheEntry? peekMemory(
    String filePath, {
    int? expectedSizeBytes,
  }) {
    final normPath = LocalAppState.normalizePath(filePath);
    final hit = _memCache[normPath];
    if (hit == null) return null;
    if (!_matchesSize(hit, expectedSizeBytes)) {
      _memCache.remove(normPath);
      return null;
    }
    // LRU 刷新位置
    _memCache.remove(normPath);
    _memCache[normPath] = hit;
    return hit;
  }

  /// 读取内存或磁盘缓存。当 [expectedSizeBytes] > 0 且与缓存中的 `sizeBytes` 不一致时视为过期并返回 `null`。
  static Future<MusicTagCacheEntry?> load(
    String filePath, {
    int? expectedSizeBytes,
  }) async {
    final normPath = LocalAppState.normalizePath(filePath);
    final memHit = peekMemory(normPath, expectedSizeBytes: expectedSizeBytes);
    if (memHit != null) return memHit;

    try {
      final dir = await ensureCacheDir();
      final hash = hashKey(normPath);
      final jsonFile = File(_jsonPath(dir.path, hash));
      if (!await jsonFile.exists()) return null;

      final raw = await jsonFile.readAsString();
      final decoded = jsonDecode(raw);
      if (decoded is! Map<String, dynamic>) return null;

      final parsed = MusicTagCacheEntry.fromJson(decoded);
      if (parsed == null) return null;
      if (!_matchesSize(parsed, expectedSizeBytes)) {
        return null;
      }

      Uint8List? coverBytes;
      final coverFile = File(_coverPath(dir.path, hash));
      if (await coverFile.exists()) {
        final bytes = await coverFile.readAsBytes();
        if (bytes.isNotEmpty) {
          coverBytes = bytes;
        }
      }

      final full = coverBytes != null
          ? parsed.copyWith(coverBytes: coverBytes)
          : parsed;
      _putMemory(normPath, full);
      return full;
    } catch (_) {
      return null;
    }
  }

  /// 原子写入 `.json` 与 `.cover` 缓存。
  ///
  /// - 当磁盘上已存在同 `filePath` 且 `sizeBytes` 一致的历史缓存时，默认保留其未被新参数覆盖的字段与封面；
  /// - 若 `sizeBytes` 已变化，则直接以新数据覆盖并清理旧封面（除非传入新 `coverBytes`）。
  static Future<MusicTagCacheEntry> save({
    required String filePath,
    required int sizeBytes,
    String? title,
    String? artist,
    String? album,
    String? lyrics,
    String? formatLabel,
    String? sampleRateLabel,
    String? bitDepthLabel,
    double? audioBitrateKbps,
    int? durationMs,
    Uint8List? coverBytes,
    bool preserveExisting = true,
    bool clearCover = false,
  }) async {
    final normPath = LocalAppState.normalizePath(filePath);
    final safeSize = sizeBytes < 0 ? 0 : sizeBytes;
    final dir = await ensureCacheDir();
    final hash = hashKey(normPath);
    final jsonFile = File(_jsonPath(dir.path, hash));
    final coverFile = File(_coverPath(dir.path, hash));

    MusicTagCacheEntry? existing;
    if (preserveExisting) {
      existing = await load(
        normPath,
        expectedSizeBytes: safeSize > 0 ? safeSize : null,
      );
    }

    final existingCover = existing?.coverBytes;
    final hasIncomingCover = coverBytes != null && coverBytes.isNotEmpty;
    final isSameCover = hasIncomingCover &&
        existingCover != null &&
        _bytesEqual(existingCover, coverBytes);

    final Uint8List? resolvedCover;
    final bool shouldWriteCover;
    if (clearCover) {
      resolvedCover = null;
      shouldWriteCover = false;
    } else if (hasIncomingCover) {
      if (isSameCover) {
        // 复用既有 Uint8List 引用，避免 Flutter Image.memory 按引用失配导致封面重新解码闪烁
        resolvedCover = existingCover;
        shouldWriteCover = false;
      } else {
        resolvedCover = Uint8List.fromList(coverBytes);
        shouldWriteCover = true;
      }
    } else {
      resolvedCover = existingCover;
      shouldWriteCover = false;
    }

    final entry = MusicTagCacheEntry(
      filePath: normPath,
      sizeBytes: safeSize > 0 ? safeSize : (existing?.sizeBytes ?? 0),
      title: _pickText(title, existing?.title),
      artist: _pickText(artist, existing?.artist),
      album: _pickText(album, existing?.album),
      lyrics: _pickRaw(lyrics, existing?.lyrics),
      formatLabel: _pickText(formatLabel, existing?.formatLabel),
      sampleRateLabel: _pickText(sampleRateLabel, existing?.sampleRateLabel),
      bitDepthLabel: _pickText(bitDepthLabel, existing?.bitDepthLabel),
      audioBitrateKbps: (audioBitrateKbps != null && audioBitrateKbps > 0)
          ? audioBitrateKbps
          : existing?.audioBitrateKbps,
      durationMs: (durationMs != null && durationMs > 0)
          ? durationMs
          : existing?.durationMs,
      updatedAtEpochMs: DateTime.now().millisecondsSinceEpoch,
      coverBytes: resolvedCover,
    );

    if (shouldWriteCover) {
      await _atomicWriteBytes(coverFile, entry.coverBytes!);
    } else if (clearCover || (existing == null && resolvedCover == null)) {
      await _safeDelete(coverFile);
    }

    final jsonBytes = utf8.encode(jsonEncode(entry.toJson()));
    await _atomicWriteBytes(jsonFile, jsonBytes);
    _putMemory(normPath, entry);
    return entry;
  }

  /// 仅清理**直接属于 `dirPath` 这一层**（精确匹配父目录）且已不在 `activeFilePaths` 中的旧缓存。
  /// 同步删除 `.json` 与 `.cover`，**严禁误删其他子目录或兄弟目录的有效缓存**。
  static Future<int> pruneDirectory(
    String dirPath,
    Set<String> activeFilePaths,
  ) async {
    final normDir = LocalAppState.normalizePath(dirPath);
    final activeNormalized = activeFilePaths
        .map(LocalAppState.normalizePath)
        .toSet();

    var pruned = 0;
    try {
      final dir = await ensureCacheDir();
      final toDelete = <({String normPath, File jsonFile, File coverFile})>[];

      await for (final entity in dir.list(followLinks: false)) {
        if (entity is! File) continue;
        final path = entity.path;
        if (!path.toLowerCase().endsWith('.json')) continue;
        try {
          final raw = await entity.readAsString();
          final decoded = jsonDecode(raw);
          if (decoded is! Map<String, dynamic>) continue;
          final rawFilePath = (decoded['filePath'] as String?)?.trim() ?? '';
          if (rawFilePath.isEmpty) continue;
          final normFilePath = LocalAppState.normalizePath(rawFilePath);
          final parentDir = LocalAppState.seriesDirPath(normFilePath);
          // 严格只匹配直接属于 normDir 这一层的文件，子目录绝不触碰
          if (parentDir != normDir) continue;
          if (activeNormalized.contains(normFilePath)) continue;

          final base = path.substring(0, path.length - '.json'.length);
          toDelete.add((
            normPath: normFilePath,
            jsonFile: entity,
            coverFile: File('$base.cover'),
          ));
        } catch (_) {
          // 损坏条目无法可靠判定所属目录，跳过以防误删
        }
      }

      for (final item in toDelete) {
        _memCache.remove(item.normPath);
        await _safeDelete(item.jsonFile);
        await _safeDelete(item.coverFile);
        pruned++;
      }
    } catch (_) {}
    return pruned;
  }

  /// 删除单曲对应的 `.json` 与 `.cover` 缓存。
  static Future<void> delete(String filePath) async {
    final normPath = LocalAppState.normalizePath(filePath);
    _memCache.remove(normPath);
    try {
      final dir = await ensureCacheDir();
      final hash = hashKey(normPath);
      await _safeDelete(File(_jsonPath(dir.path, hash)));
      await _safeDelete(File(_coverPath(dir.path, hash)));
    } catch (_) {}
  }

  /// 统计音乐标签/封面/歌词缓存总字节数。
  static Future<int> getTotalBytes() async {
    var total = 0;
    try {
      final dir = await ensureCacheDir();
      await for (final entity in dir.list(followLinks: false)) {
        if (entity is! File) continue;
        try {
          total += (await entity.stat()).size;
        } catch (_) {}
      }
    } catch (_) {}
    return total;
  }

  /// 一键清空全部音乐标签、封面与歌词缓存（同时清空内存与磁盘）。
  static Future<void> clearAll() async {
    _memCache.clear();
    try {
      final dir = await ensureCacheDir();
      await for (final entity in dir.list(followLinks: false)) {
        if (entity is File) {
          await _safeDelete(entity);
        }
      }
    } catch (_) {}
  }

  static bool _bytesEqual(Uint8List a, Uint8List b) {
    if (identical(a, b)) return true;
    if (a.length != b.length) return false;
    for (var i = 0; i < a.length; i++) {
      if (a[i] != b[i]) return false;
    }
    return true;
  }

  static String? _pickText(String? primary, String? fallback) {
    final p = primary?.trim();
    if (p != null && p.isNotEmpty) return p;
    final f = fallback?.trim();
    return (f == null || f.isEmpty) ? null : f;
  }

  static String? _pickRaw(String? primary, String? fallback) {
    if (primary != null && primary.trim().isNotEmpty) return primary;
    if (fallback != null && fallback.trim().isNotEmpty) return fallback;
    return null;
  }

  static Future<void> _atomicWriteBytes(File target, List<int> bytes) async {
    final tmp = File('${target.path}.tmp');
    await tmp.writeAsBytes(bytes, flush: true);
    try {
      await tmp.rename(target.path);
    } catch (_) {
      try {
        if (await target.exists()) {
          await target.delete();
        }
        await tmp.rename(target.path);
      } catch (_) {
        await _safeDelete(tmp);
        rethrow;
      }
    }
  }

  static Future<void> _safeDelete(File file) async {
    try {
      if (await file.exists()) {
        await file.delete();
      }
    } catch (_) {}
  }
}
