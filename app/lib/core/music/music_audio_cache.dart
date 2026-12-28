import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:path_provider/path_provider.dart';

import '../../models/music_models.dart';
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

/// 单首音频文件本地缓存索引记录。
class MusicAudioCacheRecord {
  final String filePath;
  final String dirPath;
  final String fileName;
  final int sizeBytes;
  final String cachedFileName;
  final int lastAccessedEpochMs;

  const MusicAudioCacheRecord({
    required this.filePath,
    required this.dirPath,
    required this.fileName,
    required this.sizeBytes,
    required this.cachedFileName,
    required this.lastAccessedEpochMs,
  });

  MusicAudioCacheRecord copyWith({
    int? sizeBytes,
    int? lastAccessedEpochMs,
  }) {
    return MusicAudioCacheRecord(
      filePath: filePath,
      dirPath: dirPath,
      fileName: fileName,
      sizeBytes: sizeBytes ?? this.sizeBytes,
      cachedFileName: cachedFileName,
      lastAccessedEpochMs: lastAccessedEpochMs ?? this.lastAccessedEpochMs,
    );
  }

  Map<String, dynamic> toJson() => {
        'filePath': filePath,
        'dirPath': dirPath,
        'fileName': fileName,
        'sizeBytes': sizeBytes,
        'cachedFileName': cachedFileName,
        'lastAccessedEpochMs': lastAccessedEpochMs,
      };

  static MusicAudioCacheRecord? fromJson(Map<String, dynamic> json) {
    final rawPath = (json['filePath'] as String?)?.trim() ?? '';
    final cachedFileName = (json['cachedFileName'] as String?)?.trim() ?? '';
    if (rawPath.isEmpty || cachedFileName.isEmpty) return null;
    final normPath = LocalAppState.normalizePath(rawPath);
    final rawDir = (json['dirPath'] as String?)?.trim() ?? '';
    final normDir = rawDir.isNotEmpty
        ? LocalAppState.normalizePath(rawDir)
        : LocalAppState.seriesDirPath(normPath);
    final rawName = (json['fileName'] as String?)?.trim() ?? '';
    final sizeBytes = (json['sizeBytes'] as num?)?.toInt() ?? 0;
    final lastAccessed = (json['lastAccessedEpochMs'] as num?)?.toInt() ?? 0;
    return MusicAudioCacheRecord(
      filePath: normPath,
      dirPath: normDir,
      fileName: rawName.isNotEmpty ? rawName : normPath.split('/').last,
      sizeBytes: sizeBytes < 0 ? 0 : sizeBytes,
      cachedFileName: cachedFileName,
      lastAccessedEpochMs: lastAccessed < 0 ? 0 : lastAccessed,
    );
  }
}

/// 1 GB 滚动 LRU 本地音频文件缓存（支持红心曲目免淘汰、原子 `.tmp` 校验与并发去重）。
///
/// 目录结构（Windows）：`%LOCALAPPDATA%\rw_player\music_audio_cache\`
/// - `index.json`：维护归一化 `filePath` -> `MusicAudioCacheRecord` 索引；
/// - `<sha1(normalizedFilePath)><ext>`：完整音频文件；
/// - 下载中写入 `<sha1>.tmp`，校验大小后原子重命名，严防断网残片。
abstract final class MusicAudioCache {
  /// 单曲缓存上限硬顶（512 MB），防止超大母带单曲挤爆缓存池。
  static const int maxSingleTrackBytes = 512 * 1024 * 1024;
  static const Duration _connectTimeout = Duration(seconds: 15);
  static const Duration _chunkIdleTimeout = Duration(seconds: 30);

  static Directory? _dirOverride;
  static String? _cachedDirPath;
  static bool _indexLoaded = false;
  static final Map<String, MusicAudioCacheRecord> _index = {};
  static final Map<String, Future<File?>> _inFlight = {};
  static Future<void> _indexWriteChain = Future<void>.value();

  /// 测试用：将音频缓存目录重定向至临时目录，并重置内存索引。
  static void setCacheDirForTesting(Directory? dir) {
    _dirOverride = dir;
    _cachedDirPath = dir?.path;
    _indexLoaded = false;
    _index.clear();
    _inFlight.clear();
  }

  /// 测试用：仅清空内存索引（模拟进程重启，不删磁盘文件）。
  static void resetMemoryIndexForTesting() {
    _indexLoaded = false;
    _index.clear();
  }

  /// 计算归一化路径对应的 SHA-1 基名。
  static String hashKey(String filePath) =>
      _sha1Hex(LocalAppState.normalizePath(filePath));

  /// 返回 `<sha1><原扩展名>` 缓存文件名。
  static String cachedFileNameFor(String filePath, {String? fileName}) {
    final normPath = LocalAppState.normalizePath(filePath);
    final hash = _sha1Hex(normPath);
    final name = (fileName != null && fileName.trim().isNotEmpty)
        ? fileName.trim()
        : normPath.split('/').last;
    final dot = name.lastIndexOf('.');
    final ext = (dot > 0 && dot < name.length - 1)
        ? name.substring(dot).toLowerCase()
        : '';
    // 仅允许简单字母数字扩展名，防异常字符破坏路径
    final safeExt = RegExp(r'^\.[a-z0-9]{1,8}$').hasMatch(ext) ? ext : '';
    return '$hash$safeExt';
  }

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
            '$localAppData${Platform.pathSeparator}rw_player${Platform.pathSeparator}music_audio_cache';
      } else {
        final support = await getApplicationSupportDirectory();
        basePath = '${support.path}${Platform.pathSeparator}music_audio_cache';
      }
    } else {
      final support = await getApplicationSupportDirectory();
      basePath = '${support.path}${Platform.pathSeparator}music_audio_cache';
    }

    final dir = Directory(basePath);
    if (!await dir.exists()) {
      await dir.create(recursive: true);
    }
    _cachedDirPath = dir.path;
    return dir;
  }

  static String _indexPath(String dirPath) =>
      '$dirPath${Platform.pathSeparator}index.json';

  static String _filePathInDir(String dirPath, String name) =>
      '$dirPath${Platform.pathSeparator}$name';

  /// 加载 `index.json` 到内存（幂等）。
  static Future<void> ensureLoaded() async {
    if (_indexLoaded) return;
    _indexLoaded = true;
    try {
      final dir = await ensureCacheDir();
      final idxFile = File(_indexPath(dir.path));
      if (!await idxFile.exists()) return;
      final raw = await idxFile.readAsString();
      final decoded = jsonDecode(raw);
      final list = decoded is List
          ? decoded
          : (decoded is Map<String, dynamic> && decoded['entries'] is List
              ? decoded['entries'] as List<dynamic>
              : const <dynamic>[]);
      _index.clear();
      for (final item in list) {
        if (item is! Map<String, dynamic>) continue;
        final rec = MusicAudioCacheRecord.fromJson(item);
        if (rec != null) {
          _index[rec.filePath] = rec;
        }
      }
    } catch (_) {
      // 损坏的 index.json 静默回退为空索引，等待后续重新写入
    }
  }

  static Future<void> _persistIndex() {
    final snapshot = _index.values.map((r) => r.toJson()).toList();
    _indexWriteChain = _indexWriteChain.then((_) async {
      try {
        final dir = await ensureCacheDir();
        final target = File(_indexPath(dir.path));
        final tmp = File('${target.path}.tmp');
        final bytes = utf8.encode(jsonEncode({'v': 1, 'entries': snapshot}));
        await tmp.writeAsBytes(bytes, flush: true);
        await _atomicRename(tmp, target);
      } catch (_) {}
    });
    return _indexWriteChain;
  }

  /// 同步检查内存索引中是否已有缓存（用于列表页离线徽标 0ms 渲染）。
  static bool isCachedSync(String filePath, {int? expectedSizeBytes}) {
    if (!_indexLoaded) return false;
    final norm = LocalAppState.normalizePath(filePath);
    final rec = _index[norm];
    if (rec == null || rec.sizeBytes <= 0) return false;
    if (expectedSizeBytes != null &&
        expectedSizeBytes > 0 &&
        rec.sizeBytes != expectedSizeBytes) {
      return false;
    }
    return true;
  }

  /// 命中完整本地缓存文件且大小一致时刷新 `lastAccessedEpochMs` 并返回 [File]。
  static Future<File?> lookupLocalFile(
    String filePath, {
    int? expectedSizeBytes,
  }) async {
    await ensureLoaded();
    final norm = LocalAppState.normalizePath(filePath);
    final rec = _index[norm];
    if (rec == null) return null;

    final dir = await ensureCacheDir();
    final file = File(_filePathInDir(dir.path, rec.cachedFileName));
    if (!await file.exists()) {
      _index.remove(norm);
      await _persistIndex();
      return null;
    }

    int actualSize;
    try {
      actualSize = await file.length();
    } catch (_) {
      return null;
    }

    final sizeInvalid = actualSize <= 0 ||
        (rec.sizeBytes > 0 && actualSize != rec.sizeBytes) ||
        (expectedSizeBytes != null &&
            expectedSizeBytes > 0 &&
            actualSize != expectedSizeBytes);
    if (sizeInvalid) {
      _index.remove(norm);
      await _safeDelete(file);
      await _persistIndex();
      return null;
    }

    final updated = rec.copyWith(
      lastAccessedEpochMs: DateTime.now().millisecondsSinceEpoch,
    );
    _index[norm] = updated;
    unawaited(_persistIndex());
    return file;
  }

  /// 通过本地 `core-proxy` 流静默下载音频至 `.tmp`，校验完整后原子重命名并执行 LRU 淘汰。
  static Future<File?> cacheFromStreamUrl({
    required String streamUrl,
    required MusicTrack track,
    required int maxBytes,
    required Set<String> pinnedPaths,
    bool Function()? isCancelled,
  }) async {
    if (maxBytes <= 0) return null;
    final normPath = LocalAppState.normalizePath(track.filePath);
    if (track.sizeBytes > maxBytes || track.sizeBytes > maxSingleTrackBytes) {
      return null;
    }
    if (isCancelled?.call() == true) return null;

    // 若已完整缓存直接命中返回
    final existing = await lookupLocalFile(
      normPath,
      expectedSizeBytes: track.sizeBytes > 0 ? track.sizeBytes : null,
    );
    if (existing != null) return existing;

    // 同路径下载 in-flight 去重
    final inflight = _inFlight[normPath];
    if (inflight != null) return inflight;

    final task = () async {
      final uri = Uri.tryParse(streamUrl.trim());
      if (uri == null || (uri.scheme != 'http' && uri.scheme != 'https')) {
        return null;
      }

      await ensureLoaded();
      final dir = await ensureCacheDir();
      final hash = hashKey(normPath);
      final cachedName = cachedFileNameFor(normPath, fileName: track.fileName);
      final targetFile = File(_filePathInDir(dir.path, cachedName));
      final tmpFile = File(_filePathInDir(dir.path, '$hash.tmp'));

      final client = HttpClient()..connectionTimeout = _connectTimeout;
      IOSink? sink;
      try {
        final req = await client.getUrl(uri).timeout(_connectTimeout);
        final resp = await req.close().timeout(_connectTimeout);
        if (resp.statusCode != HttpStatus.ok &&
            resp.statusCode != HttpStatus.partialContent) {
          await resp.drain<void>().catchError((_) {});
          return null;
        }

        final contentLength = resp.contentLength;
        final hardCap = maxBytes < maxSingleTrackBytes
            ? maxBytes
            : maxSingleTrackBytes;
        if (contentLength > hardCap) {
          await resp.drain<void>().catchError((_) {});
          return null;
        }

        await _safeDelete(tmpFile);
        final activeSink = tmpFile.openWrite();
        sink = activeSink;
        var written = 0;

        await for (final chunk in resp.timeout(_chunkIdleTimeout)) {
          if (isCancelled?.call() == true) {
            sink = null;
            await activeSink.close().catchError((_) {});
            await _safeDelete(tmpFile);
            return null;
          }
          written += chunk.length;
          if (written > hardCap) {
            sink = null;
            await activeSink.close().catchError((_) {});
            await _safeDelete(tmpFile);
            return null;
          }
          activeSink.add(chunk);
        }

        sink = null;
        await activeSink.flush();
        await activeSink.close();

        if (isCancelled?.call() == true) {
          await _safeDelete(tmpFile);
          return null;
        }

        final expectedSize = track.sizeBytes > 0
            ? track.sizeBytes
            : (contentLength > 0 ? contentLength : 0);
        if (written <= 0 || (expectedSize > 0 && written != expectedSize)) {
          await _safeDelete(tmpFile);
          return null;
        }

        await _atomicRename(tmpFile, targetFile);
        final record = MusicAudioCacheRecord(
          filePath: normPath,
          dirPath: LocalAppState.seriesDirPath(normPath),
          fileName: track.fileName.trim().isNotEmpty
              ? track.fileName.trim()
              : normPath.split('/').last,
          sizeBytes: written,
          cachedFileName: cachedName,
          lastAccessedEpochMs: DateTime.now().millisecondsSinceEpoch,
        );
        _index[normPath] = record;
        await _persistIndex();
        await enforceLimit(maxBytes: maxBytes, pinnedPaths: pinnedPaths);
        return targetFile;
      } catch (_) {
        if (sink != null) {
          await sink.close().catchError((_) {});
        }
        await _safeDelete(tmpFile);
        return null;
      } finally {
        client.close(force: true);
      }
    }();

    _inFlight[normPath] = task;
    try {
      return await task;
    } finally {
      _inFlight.remove(normPath);
    }
  }

  /// 按 `lastAccessedEpochMs` 从旧到新淘汰最久未听的非红心曲目，严格保护 `pinnedPaths`。
  static Future<int> enforceLimit({
    required int maxBytes,
    required Set<String> pinnedPaths,
  }) async {
    await ensureLoaded();
    final pinnedNormalized = pinnedPaths
        .map(LocalAppState.normalizePath)
        .toSet();

    if (maxBytes <= 0) {
      final nonPinned = _index.keys
          .where((k) => !pinnedNormalized.contains(k))
          .toList();
      if (nonPinned.isEmpty) return 0;
      final dir = await ensureCacheDir();
      final toDelete = <MusicAudioCacheRecord>[];
      for (final k in nonPinned) {
        final rec = _index.remove(k);
        if (rec != null) toDelete.add(rec);
      }
      for (final rec in toDelete) {
        await _safeDelete(File(_filePathInDir(dir.path, rec.cachedFileName)));
      }
      await _persistIndex();
      return toDelete.length;
    }

    var totalBytes = _index.values.fold<int>(0, (sum, r) => sum + r.sizeBytes);
    if (totalBytes <= maxBytes) return 0;

    final candidates = _index.values
        .where((r) => !pinnedNormalized.contains(r.filePath))
        .toList()
      ..sort((a, b) => a.lastAccessedEpochMs.compareTo(b.lastAccessedEpochMs));

    final dir = await ensureCacheDir();
    final evicted = <MusicAudioCacheRecord>[];
    for (final rec in candidates) {
      if (totalBytes <= maxBytes) break;
      // 先淘汰内存索引再删盘，防止并发查询读到已删条目
      _index.remove(rec.filePath);
      totalBytes -= rec.sizeBytes;
      evicted.add(rec);
    }

    if (evicted.isEmpty) return 0;
    for (final rec in evicted) {
      await _safeDelete(File(_filePathInDir(dir.path, rec.cachedFileName)));
    }
    await _persistIndex();
    return evicted.length;
  }

  /// 精准清理直接归属 `dirPath` 这一层且已不在 `activeFilePaths` 中的旧音频缓存。
  /// 先清内存索引再删盘，严禁误删子目录或兄弟目录缓存。
  static Future<int> pruneDirectory(
    String dirPath,
    Set<String> activeFilePaths,
  ) async {
    try {
      await ensureLoaded();
      final normDir = LocalAppState.normalizePath(dirPath);
      final activeNormalized = activeFilePaths
          .map(LocalAppState.normalizePath)
          .toSet();

      final toDelete = <MusicAudioCacheRecord>[];
      final keysToRemove = <String>[];
      _index.forEach((key, rec) {
        if (rec.dirPath != normDir) return;
        if (activeNormalized.contains(key)) return;
        keysToRemove.add(key);
        toDelete.add(rec);
      });

      if (toDelete.isEmpty) return 0;

      // 先清内存索引再删盘
      for (final k in keysToRemove) {
        _index.remove(k);
      }
      final dir = await ensureCacheDir();
      for (final rec in toDelete) {
        await _safeDelete(File(_filePathInDir(dir.path, rec.cachedFileName)));
      }
      await _persistIndex();
      return toDelete.length;
    } catch (_) {
      return 0;
    }
  }

  /// 返回当前缓存总曲目数与总字节数（自动剔除磁盘已丢失的幽灵记录）。
  static Future<({int fileCount, int totalBytes})> getStats() async {
    await ensureLoaded();
    final dir = await ensureCacheDir();
    final missingKeys = <String>[];
    var totalBytes = 0;
    var count = 0;

    for (final rec in _index.values) {
      final f = File(_filePathInDir(dir.path, rec.cachedFileName));
      if (!await f.exists()) {
        missingKeys.add(rec.filePath);
        continue;
      }
      int len;
      try {
        len = await f.length();
      } catch (_) {
        continue;
      }
      if (len <= 0) {
        missingKeys.add(rec.filePath);
        continue;
      }
      totalBytes += len;
      count++;
    }

    if (missingKeys.isNotEmpty) {
      for (final k in missingKeys) {
        _index.remove(k);
      }
      await _persistIndex();
    }
    return (fileCount: count, totalBytes: totalBytes);
  }

  /// 一键清空全部音频缓存（含 `.tmp` 残片与 `index.json`）。
  static Future<void> clearAll() async {
    await _indexWriteChain;
    _index.clear();
    _indexLoaded = true;
    try {
      final dir = await ensureCacheDir();
      await for (final entity in dir.list(followLinks: false)) {
        if (entity is File) {
          await _safeDelete(entity);
        }
      }
    } catch (_) {}
  }

  static Future<void> _atomicRename(File tmp, File target) async {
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
