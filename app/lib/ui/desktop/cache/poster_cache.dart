import 'dart:async';
import 'dart:collection';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:path_provider/path_provider.dart';

import '../../theme/rw_theme_tokens.dart';

/// 纯 Dart RFC 3174 SHA-1 摘要（避免为海报缓存额外引入第三方包依赖）。
String sha1Hex(String input) {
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

/// 轻量有界异步信号量（限制同时在飞的图片下载数量，防止首屏打拥堵/触发限流）。
class _AsyncSemaphore {
  final int maxPermits;
  int _inUse = 0;
  final Queue<Completer<void>> _waiters = Queue<Completer<void>>();

  _AsyncSemaphore(this.maxPermits);

  int get inUse => _inUse;

  Future<T> run<T>(Future<T> Function() action) async {
    if (_inUse >= maxPermits) {
      final waiter = Completer<void>();
      _waiters.addLast(waiter);
      await waiter.future;
    } else {
      _inUse++;
    }
    try {
      return await action();
    } finally {
      if (_waiters.isNotEmpty) {
        // 直接把当前 permit 交给队首等待者，保证并发严格不超过 maxPermits
        _waiters.removeFirst().complete();
      } else {
        _inUse--;
      }
    }
  }
}

class _PrefetchRequest {
  final String key;
  final Uri uri;
  final String? bearerToken;
  final Uri? authOriginUri;

  const _PrefetchRequest({
    required this.key,
    required this.uri,
    this.bearerToken,
    this.authOriginUri,
  });
}

/// 本地磁盘海报缓存管理器（LRU 上限 `256 MB`）。
///
/// 路径规则：`%LOCALAPPDATA%\rw_player\poster_cache\<sha1>.jpg`。
/// - 显式携带桌面浏览器 User-Agent（规避 Cloudflare 1010/限流）；
/// - 有界并发队列（前台最大并发 `5`，低优先级预取最大并发 `2` 且让位前台下载）；
/// - 单次超时 `20s`（含响应体读取），瞬时失败静默重试 `1` 次（间隔 `800ms`），失败冷却 `8s`；
/// - 临时文件原子写入与重命名，防止半截坏图导致 `FileImage` 解码失败。
abstract final class PosterCache {
  static const int maxTotalBytes = 256 * 1024 * 1024; // 256 MB
  static const int maxConcurrentDownloads = 5;
  static const int maxPrefetchConcurrency = 2;
  static const Duration requestTimeout = Duration(seconds: 20);
  static const Duration retryDelay = Duration(milliseconds: 800);
  static const Duration failureCooldown = Duration(seconds: 8);
  static const String browserUserAgent =
      'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';

  static String? _cachedDirPath;
  static Directory? _dirOverrideForTest;
  static HttpClient? _httpClient;
  static final _AsyncSemaphore _downloadSemaphore =
      _AsyncSemaphore(maxConcurrentDownloads);
  static final Map<String, Future<File?>> _inFlight = {};
  static final Map<String, DateTime> _recentFailures = {};
  static final Map<String, File> _knownFiles = {};
  static final ListQueue<_PrefetchRequest> _prefetchQueue =
      ListQueue<_PrefetchRequest>();
  static final Set<String> _prefetchQueuedKeys = <String>{};
  static final List<Completer<void>> _foregroundIdleWaiters =
      <Completer<void>>[];
  static int _foregroundPending = 0;
  static int _activePrefetchWorkers = 0;
  static bool _pruning = false;
  static int _tmpSeq = 0;
  static int _epoch = 0;

  static HttpClient _ensureClient() {
    return _httpClient ??= HttpClient()
      ..connectionTimeout = requestTimeout
      ..maxConnectionsPerHost = maxConcurrentDownloads;
  }

  static String cacheFileName(String url) => '${sha1Hex(url.trim())}.jpg';

  /// 当前正在执行的网络下载数（仅限并发信号量内部，供测试断言）。
  @visibleForTesting
  static int get activeDownloadsCount => _downloadSemaphore.inUse;

  /// 当前正在执行的低优先级预取 worker 数（供测试断言）。
  @visibleForTesting
  static int get activePrefetchCount => _activePrefetchWorkers;

  /// 当前排队等待执行的低优先级预取任务数（供测试断言）。
  @visibleForTesting
  static int get pendingPrefetchCount => _prefetchQueue.length;

  @visibleForTesting
  static void setCacheDirForTest(Directory? dir) {
    _epoch++;
    _dirOverrideForTest = dir;
    _cachedDirPath = dir?.path;
    _knownFiles.clear();
    _recentFailures.clear();
    _inFlight.clear();
    _prefetchQueue.clear();
    _prefetchQueuedKeys.clear();
    _foregroundPending = 0;
    _activePrefetchWorkers = 0;
    final waiters = List<Completer<void>>.from(_foregroundIdleWaiters);
    _foregroundIdleWaiters.clear();
    for (final w in waiters) {
      if (!w.isCompleted) w.complete();
    }
    _httpClient?.close(force: true);
    _httpClient = null;
  }

  static void _enterForeground() {
    _foregroundPending++;
  }

  static void _leaveForeground() {
    if (_foregroundPending > 0) _foregroundPending--;
    if (_foregroundPending == 0 && _foregroundIdleWaiters.isNotEmpty) {
      final waiters = List<Completer<void>>.from(_foregroundIdleWaiters);
      _foregroundIdleWaiters.clear();
      for (final w in waiters) {
        if (!w.isCompleted) w.complete();
      }
    }
  }

  static Future<void> _waitForForegroundIdle(int myEpoch) async {
    while (_foregroundPending > 0 && myEpoch == _epoch) {
      final waiter = Completer<void>();
      _foregroundIdleWaiters.add(waiter);
      await waiter.future;
    }
  }

  /// 低优先级后台预取（最多 `2` 路并发，且仅在无前台高优下载争抢时启动新任务）。
  ///
  /// - 已缓存、已在飞、已在预取队列或处于失败冷却期的 URL 会自动跳过；
  /// - `prioritize: true` 用于卡片悬停即时预热，会将目标插至预取队列头部（仍让位前台下载）。
  static void prefetchUrls(
    Iterable<String> urls, {
    String? bearerToken,
    Uri? authOriginUri,
    bool prioritize = false,
  }) {
    final added = <_PrefetchRequest>[];
    final seenInBatch = <String>{};

    for (final raw in urls) {
      final trimmed = raw.trim();
      if (trimmed.isEmpty) continue;
      final uri = Uri.tryParse(trimmed);
      if (uri == null || (uri.scheme != 'http' && uri.scheme != 'https')) {
        continue;
      }
      final key = sha1Hex(trimmed);
      if (!seenInBatch.add(key)) continue;
      if (_inFlight.containsKey(key)) continue;
      if (isInFailureCooldown(trimmed)) continue;
      if (resolveCachedSync(trimmed) != null) continue;

      if (_prefetchQueuedKeys.contains(key)) {
        if (prioritize) {
          // 将已有排队任务提升至队首
          final existing = _prefetchQueue.where((r) => r.key == key).firstOrNull;
          if (existing != null) {
            _prefetchQueue.remove(existing);
            _prefetchQueue.addFirst(existing);
          }
        }
        continue;
      }

      _prefetchQueuedKeys.add(key);
      added.add(
        _PrefetchRequest(
          key: key,
          uri: uri,
          bearerToken: bearerToken,
          authOriginUri: authOriginUri,
        ),
      );
    }

    if (added.isEmpty) return;
    if (prioritize) {
      for (final req in added.reversed) {
        _prefetchQueue.addFirst(req);
      }
    } else {
      for (final req in added) {
        _prefetchQueue.addLast(req);
      }
    }
    _pumpPrefetchWorkers();
  }

  static void _pumpPrefetchWorkers() {
    while (_activePrefetchWorkers < maxPrefetchConcurrency &&
        _prefetchQueue.isNotEmpty) {
      _activePrefetchWorkers++;
      unawaited(_runPrefetchWorker(_epoch));
    }
  }

  static Future<void> _runPrefetchWorker(int myEpoch) async {
    try {
      while (_prefetchQueue.isNotEmpty && myEpoch == _epoch) {
        await _waitForForegroundIdle(myEpoch);
        if (myEpoch != _epoch || _prefetchQueue.isEmpty) break;
        if (_foregroundPending > 0) continue;

        final req = _prefetchQueue.removeFirst();
        _prefetchQueuedKeys.remove(req.key);

        if (_inFlight.containsKey(req.key)) continue;
        final failedAt = _recentFailures[req.key];
        if (failedAt != null) {
          if (DateTime.now().difference(failedAt) < failureCooldown) {
            continue;
          }
          _recentFailures.remove(req.key);
        }

        final dir = await ensureCacheDir();
        if (myEpoch != _epoch) break;
        final file = File('${dir.path}${Platform.pathSeparator}${req.key}.jpg');
        try {
          if (await file.exists() && await file.length() > 0) {
            _knownFiles[req.key] = file;
            continue;
          }
        } catch (_) {}

        // 再次确认等待期间无前台任务涌入
        if (_foregroundPending > 0) {
          _prefetchQueuedKeys.add(req.key);
          _prefetchQueue.addFirst(req);
          continue;
        }
        if (_inFlight.containsKey(req.key)) continue;

        late final Future<File?> task;
        task = _downloadWithQueueAndRetry(
          initialUri: req.uri,
          targetFile: file,
          key: req.key,
          bearerToken: req.bearerToken,
          authOriginUri: req.authOriginUri,
          retryCount: 1,
        ).whenComplete(() {
          _inFlight.remove(req.key);
        });
        _inFlight[req.key] = task;
        await task;
      }
    } finally {
      if (myEpoch == _epoch) {
        if (_activePrefetchWorkers > 0) _activePrefetchWorkers--;
        if (_prefetchQueue.isNotEmpty && _activePrefetchWorkers < maxPrefetchConcurrency) {
          _pumpPrefetchWorkers();
        }
      }
    }
  }

  /// 判断指定 URL 是否仍在失败冷却期内（避免无关 rebuild 反复闪回骨架态）。
  static bool isInFailureCooldown(String url) {
    final trimmed = url.trim();
    if (trimmed.isEmpty) return false;
    final key = sha1Hex(trimmed);
    final failedAt = _recentFailures[key];
    if (failedAt == null) return false;
    if (DateTime.now().difference(failedAt) < failureCooldown) {
      return true;
    }
    _recentFailures.remove(key);
    return false;
  }

  /// 统计海报图缓存总字节数。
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

  /// 同步检查内存索引或已解析目录中是否存在有效缓存文件（命中则首帧直接出图）。
  static File? resolveCachedSync(String url) {
    final trimmed = url.trim();
    if (trimmed.isEmpty) return null;
    final key = sha1Hex(trimmed);
    final known = _knownFiles[key];
    if (known != null) {
      try {
        if (known.existsSync() && known.lengthSync() > 0) return known;
      } catch (_) {}
      _knownFiles.remove(key);
    }
    final dirPath = _dirOverrideForTest?.path ?? _cachedDirPath;
    if (dirPath == null) return null;
    final candidate = File('$dirPath${Platform.pathSeparator}$key.jpg');
    try {
      if (candidate.existsSync() && candidate.lengthSync() > 0) {
        _knownFiles[key] = candidate;
        return candidate;
      }
    } catch (_) {}
    return null;
  }

  static Future<Directory> ensureCacheDir() async {
    final override = _dirOverrideForTest;
    if (override != null) {
      if (!await override.exists()) {
        await override.create(recursive: true);
      }
      _cachedDirPath = override.path;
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
            '$localAppData${Platform.pathSeparator}rw_player${Platform.pathSeparator}poster_cache';
      } else {
        final support = await getApplicationSupportDirectory();
        basePath = '${support.path}${Platform.pathSeparator}poster_cache';
      }
    } else {
      final support = await getApplicationSupportDirectory();
      basePath = '${support.path}${Platform.pathSeparator}poster_cache';
    }

    final dir = Directory(basePath);
    if (!await dir.exists()) {
      await dir.create(recursive: true);
    }
    _cachedDirPath = dir.path;
    return dir;
  }

  /// 获取本地缓存文件；未命中时经有界并发队列异步下载并原子落盘。
  /// 仅当图片 URL 与 `authOriginUri` 同源时才附带 `Authorization: Bearer <token>`，防止令牌泄露。
  static Future<File?> getOrFetch(
    String url, {
    String? bearerToken,
    Uri? authOriginUri,
  }) async {
    final trimmed = url.trim();
    if (trimmed.isEmpty) return null;
    final uri = Uri.tryParse(trimmed);
    if (uri == null || (uri.scheme != 'http' && uri.scheme != 'https')) {
      return null;
    }

    final key = sha1Hex(trimmed);
    final dir = await ensureCacheDir();
    final file = File('${dir.path}${Platform.pathSeparator}$key.jpg');

    try {
      if (await file.exists()) {
        final len = await file.length();
        if (len > 0) {
          _knownFiles[key] = file;
          unawaited(_touchBestEffort(file));
          return file;
        }
      }
    } catch (_) {}

    final failedAt = _recentFailures[key];
    if (failedAt != null) {
      if (DateTime.now().difference(failedAt) < failureCooldown) {
        return null;
      }
      _recentFailures.remove(key);
    }

    final existing = _inFlight[key];
    if (existing != null) {
      _enterForeground();
      try {
        return await existing;
      } finally {
        _leaveForeground();
      }
    }

    _enterForeground();
    late final Future<File?> task;
    task = _downloadWithQueueAndRetry(
      initialUri: uri,
      targetFile: file,
      key: key,
      bearerToken: bearerToken,
      authOriginUri: authOriginUri,
      retryCount: 2,
    ).whenComplete(() {
      // 严禁使用箭头函数 `=> _inFlight.remove(key)`，否则会把 task 自身作为 Future 返回给 whenComplete 造成自死锁
      _inFlight.remove(key);
      _leaveForeground();
    });

    _inFlight[key] = task;
    return task;
  }

  static Future<File?> _downloadWithQueueAndRetry({
    required Uri initialUri,
    required File targetFile,
    required String key,
    String? bearerToken,
    Uri? authOriginUri,
    int retryCount = 2,
  }) async {
    for (var attempt = 0; attempt < retryCount; attempt++) {
      if (attempt > 0) {
        await Future<void>.delayed(retryDelay);
      }
      final result = await _downloadSemaphore.run(
        () => _downloadOnce(
          initialUri: initialUri,
          targetFile: targetFile,
          key: key,
          bearerToken: bearerToken,
          authOriginUri: authOriginUri,
        ),
      );
      if (result.file != null) {
        _knownFiles[key] = result.file!;
        _recentFailures.remove(key);
        unawaited(pruneIfNeeded());
        return result.file;
      }
      if (!result.retryable) {
        break;
      }
    }
    _recentFailures[key] = DateTime.now();
    return null;
  }

  static Future<({File? file, bool retryable})> _downloadOnce({
    required Uri initialUri,
    required File targetFile,
    required String key,
    String? bearerToken,
    Uri? authOriginUri,
  }) async {
    var currentUri = initialUri;
    var sendAuth = bearerToken != null &&
        bearerToken.isNotEmpty &&
        authOriginUri != null &&
        _sameOrigin(initialUri, authOriginUri);

    File? tmpFile;
    try {
      final client = _ensureClient();
      for (var hop = 0; hop <= 5; hop++) {
        final req = await client.getUrl(currentUri).timeout(requestTimeout);
        req.followRedirects = false;
        req.headers.set(HttpHeaders.userAgentHeader, browserUserAgent);
        req.headers.set(HttpHeaders.acceptHeader, 'image/*,*/*;q=0.8');
        if (sendAuth) {
          req.headers.set(
            HttpHeaders.authorizationHeader,
            'Bearer $bearerToken',
          );
        }

        final resp = await req.close().timeout(requestTimeout);
        final code = resp.statusCode;

        if (code == HttpStatus.movedPermanently ||
            code == HttpStatus.found ||
            code == HttpStatus.seeOther ||
            code == HttpStatus.temporaryRedirect ||
            code == HttpStatus.permanentRedirect) {
          final loc = resp.headers.value(HttpHeaders.locationHeader);
          await resp.drain<void>().timeout(requestTimeout);
          if (loc == null || loc.isEmpty || hop == 5) {
            return (file: null, retryable: false);
          }
          final nextUri = currentUri.resolve(loc);
          if (!_sameOrigin(currentUri, nextUri)) {
            sendAuth = false;
          }
          currentUri = nextUri;
          continue;
        }

        if (code < 200 || code >= 300) {
          await resp.drain<void>().timeout(requestTimeout);
          final retryable = code == HttpStatus.tooManyRequests || code >= 500;
          return (file: null, retryable: retryable);
        }

        final bytes = await _readAllBytesWithTimeout(resp, requestTimeout);
        if (bytes.isEmpty) {
          return (file: null, retryable: true);
        }

        final seq = ++_tmpSeq;
        tmpFile = File('${targetFile.path}.$pid.$seq.tmp');
        await tmpFile.writeAsBytes(bytes, flush: true);

        try {
          if (await targetFile.exists()) {
            await targetFile.delete();
          }
          await tmpFile.rename(targetFile.path);
          tmpFile = null;
        } catch (_) {
          // 并发竞争场景下若目标文件已被其它任务成功写入，直接复用
          if (await targetFile.exists() && await targetFile.length() > 0) {
            return (file: targetFile, retryable: false);
          }
          rethrow;
        }

        return (file: targetFile, retryable: false);
      }
      return (file: null, retryable: false);
    } catch (_) {
      return (file: null, retryable: true);
    } finally {
      if (tmpFile != null) {
        try {
          if (await tmpFile.exists()) {
            await tmpFile.delete();
          }
        } catch (_) {}
      }
    }
  }

  static Future<Uint8List> _readAllBytesWithTimeout(
    HttpClientResponse resp,
    Duration timeout,
  ) async {
    final builder = BytesBuilder(copy: false);
    final future = () async {
      await for (final chunk in resp) {
        builder.add(chunk);
      }
      return builder.takeBytes();
    }();
    return future.timeout(timeout);
  }

  static Future<void> _touchBestEffort(File file) async {
    try {
      final stat = await file.stat();
      if (DateTime.now().difference(stat.modified) > const Duration(hours: 6)) {
        await file.setLastModified(DateTime.now());
      }
    } catch (_) {}
  }

  static bool _sameOrigin(Uri a, Uri b) {
    final portA = a.hasPort ? a.port : (a.scheme == 'https' ? 443 : 80);
    final portB = b.hasPort ? b.port : (b.scheme == 'https' ? 443 : 80);
    return a.scheme.toLowerCase() == b.scheme.toLowerCase() &&
        a.host.toLowerCase() == b.host.toLowerCase() &&
        portA == portB;
  }

  /// 按 LRU（mtime）淘汰超出 256 MB 的旧海报缓存。
  static Future<void> pruneIfNeeded() async {
    if (_pruning) return;
    _pruning = true;
    try {
      final dir = await ensureCacheDir();
      final files = <({File file, DateTime mtime, int size})>[];
      var total = 0;
      await for (final entity in dir.list(followLinks: false)) {
        if (entity is! File) continue;
        if (!entity.path.toLowerCase().endsWith('.jpg')) continue;
        final stat = await entity.stat();
        total += stat.size;
        files.add((file: entity, mtime: stat.modified, size: stat.size));
      }
      if (total <= maxTotalBytes) return;
      files.sort((a, b) => a.mtime.compareTo(b.mtime));
      for (final item in files) {
        if (total <= maxTotalBytes) break;
        try {
          await item.file.delete();
          total -= item.size;
          final name = item.file.uri.pathSegments.lastOrNull ?? '';
          if (name.endsWith('.jpg')) {
            _knownFiles.remove(name.substring(0, name.length - 4));
          }
        } catch (_) {}
      }
    } catch (_) {
    } finally {
      _pruning = false;
    }
  }

  /// 清理全部磁盘海报缓存与内存索引/预取队列。
  static Future<void> clearAll() async {
    _epoch++;
    _prefetchQueue.clear();
    _prefetchQueuedKeys.clear();
    _knownFiles.clear();
    _recentFailures.clear();
    final waiters = List<Completer<void>>.from(_foregroundIdleWaiters);
    _foregroundIdleWaiters.clear();
    for (final w in waiters) {
      if (!w.isCompleted) w.complete();
    }
    try {
      final dir = await ensureCacheDir();
      await for (final entity in dir.list(followLinks: false)) {
        if (entity is File) {
          try {
            await entity.delete();
          } catch (_) {}
        }
      }
      _knownFiles.clear();
      _recentFailures.clear();
    } catch (_) {}
  }
}

/// 内存 + 磁盘二级缓存图片组件（带请求代际隔离、优雅骨架屏与无图降级卡片）。
class RwCachedImage extends StatefulWidget {
  final String? url;
  final String? bearerToken;
  final Uri? authOriginUri;
  final BoxFit fit;
  final Alignment alignment;
  final IconData fallbackIcon;
  final String? fallbackTitle;
  final bool isBackdrop;
  final bool darkBackdrop;
  final bool transparentWhenLoading;
  final bool transparentWhenEmpty;
  final Duration? fadeInDuration;

  const RwCachedImage({
    super.key,
    required this.url,
    this.bearerToken,
    this.authOriginUri,
    this.fit = BoxFit.cover,
    this.alignment = Alignment.center,
    this.fallbackIcon = Icons.movie_outlined,
    this.fallbackTitle,
    this.isBackdrop = false,
    this.darkBackdrop = false,
    this.transparentWhenLoading = false,
    this.transparentWhenEmpty = false,
    this.fadeInDuration,
  });

  @override
  State<RwCachedImage> createState() => _RwCachedImageState();
}

class _RwCachedImageState extends State<RwCachedImage> {
  File? _file;
  bool _loading = false;
  bool _loadedSync = false;
  int _requestToken = 0;

  @override
  void initState() {
    super.initState();
    _startLoad(inInitState: true);
  }

  @override
  void didUpdateWidget(covariant RwCachedImage oldWidget) {
    super.didUpdateWidget(oldWidget);
    final urlChanged = oldWidget.url?.trim() != widget.url?.trim();
    final authChanged = oldWidget.bearerToken != widget.bearerToken ||
        oldWidget.authOriginUri != widget.authOriginUri;
    final target = widget.url?.trim() ?? '';
    final needsRetry = _file == null &&
        !_loading &&
        target.isNotEmpty &&
        !PosterCache.isInFailureCooldown(target);
    if (urlChanged || authChanged || needsRetry) {
      _startLoad(inInitState: false, resetFile: urlChanged);
    }
  }

  void _startLoad({required bool inInitState, bool resetFile = true}) {
    final token = ++_requestToken;
    final target = widget.url?.trim() ?? '';

    if (target.isEmpty) {
      if (inInitState) {
        _file = null;
        _loading = false;
        _loadedSync = false;
      } else {
        setState(() {
          _file = null;
          _loading = false;
          _loadedSync = false;
        });
      }
      return;
    }

    // 命中内存/已解析目录缓存时直接首帧展示，避免多余骨架闪烁
    final cachedSync = PosterCache.resolveCachedSync(target);
    if (cachedSync != null) {
      if (inInitState) {
        _file = cachedSync;
        _loading = false;
        _loadedSync = true;
      } else {
        setState(() {
          _file = cachedSync;
          _loading = false;
          _loadedSync = true;
        });
      }
      return;
    }

    if (inInitState) {
      _file = null;
      _loading = true;
      _loadedSync = false;
    } else {
      setState(() {
        if (resetFile) _file = null;
        _loading = true;
        _loadedSync = false;
      });
    }

    unawaited(_fetchAsync(token, target));
  }

  Future<void> _fetchAsync(int token, String target) async {
    File? file;
    try {
      file = await PosterCache.getOrFetch(
        target,
        bearerToken: widget.bearerToken,
        authOriginUri: widget.authOriginUri,
      );
    } catch (_) {
      file = null;
    }
    if (!mounted || token != _requestToken) return;
    setState(() {
      _file = file;
      _loading = false;
      _loadedSync = false;
    });
  }

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final file = _file;

    if (file != null) {
      final image = Image.file(
        file,
        key: ValueKey<String>(file.path),
        fit: widget.fit,
        alignment: widget.alignment,
        gaplessPlayback: true,
        // 不在 frameBuilder 内嵌套 AnimatedOpacity，避免 IndexedStack 离屏切回时卡在 opacity: 0
        frameBuilder: (ctx, child, frame, wasSync) {
          if (wasSync || frame != null) return child;
          if (widget.transparentWhenLoading) {
            return const SizedBox.shrink();
          }
          return _SkeletonPlaceholder(
            isBackdrop: widget.isBackdrop,
            darkBackdrop: widget.darkBackdrop,
          );
        },
        errorBuilder: (_, __, ___) {
          if (widget.transparentWhenEmpty) {
            return const SizedBox.shrink();
          }
          return _FallbackCard(
            icon: widget.fallbackIcon,
            title: widget.fallbackTitle,
            isBackdrop: widget.isBackdrop,
            darkBackdrop: widget.darkBackdrop,
          );
        },
      );

      final fadeDuration = widget.fadeInDuration;
      if (fadeDuration != null && !_loadedSync) {
        return TweenAnimationBuilder<double>(
          key: ValueKey<String>('fade:${file.path}'),
          tween: Tween<double>(begin: 0.0, end: 1.0),
          duration: fadeDuration,
          curve: Curves.easeOut,
          builder: (_, opacity, child) => Opacity(opacity: opacity, child: child),
          child: image,
        );
      }
      return image;
    }

    if (_loading) {
      if (widget.transparentWhenLoading) {
        return const SizedBox.shrink();
      }
      return _SkeletonPlaceholder(
        isBackdrop: widget.isBackdrop,
        darkBackdrop: widget.darkBackdrop,
      );
    }

    if (widget.transparentWhenEmpty) {
      return const SizedBox.shrink();
    }

    return _FallbackCard(
      icon: widget.fallbackIcon,
      title: widget.fallbackTitle,
      isBackdrop: widget.isBackdrop,
      darkBackdrop: widget.darkBackdrop,
      tokens: t,
    );
  }
}

class _SkeletonPlaceholder extends StatelessWidget {
  final bool isBackdrop;
  final bool darkBackdrop;
  const _SkeletonPlaceholder({
    required this.isBackdrop,
    this.darkBackdrop = false,
  });

  @override
  Widget build(BuildContext context) {
    if (darkBackdrop) {
      return const DecoratedBox(
        decoration: BoxDecoration(
          gradient: LinearGradient(
            begin: Alignment.topLeft,
            end: Alignment.bottomRight,
            colors: [
              Color(0xFF12141E),
              Color(0xFF1A1D2B),
              Color(0xFF12141E),
            ],
          ),
        ),
      );
    }
    final t = context.rwTokens;
    final base = t.surfaceContainerHigh;
    final highlight = t.isDark
        ? t.surfaceContainerHighest.withValues(alpha: 0.72)
        : t.surfaceContainerLowest.withValues(alpha: 0.85);
    return DecoratedBox(
      decoration: BoxDecoration(
        gradient: LinearGradient(
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
          colors: isBackdrop
              ? [t.surfaceContainerLow, base, highlight]
              : [base, highlight, base],
        ),
      ),
    );
  }
}

class _FallbackCard extends StatelessWidget {
  final IconData icon;
  final String? title;
  final bool isBackdrop;
  final bool darkBackdrop;
  final RwThemeTokens? tokens;

  const _FallbackCard({
    required this.icon,
    this.title,
    required this.isBackdrop,
    this.darkBackdrop = false,
    this.tokens,
  });

  @override
  Widget build(BuildContext context) {
    final t = tokens ?? context.rwTokens;
    final useDark = darkBackdrop || t.isDark;
    return DecoratedBox(
      decoration: BoxDecoration(
        gradient: LinearGradient(
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
          colors: useDark
              ? [
                  const Color(0xFF12141E),
                  const Color(0xFF191C2A),
                  const Color(0xFF12141E),
                ]
              : [
                  const Color(0xFFE7ECFF),
                  t.surfaceContainerLow,
                  const Color(0xFFDCE2F7),
                ],
        ),
      ),
      child: isBackdrop
          ? const SizedBox.expand()
          : Center(
              child: Padding(
                padding: const EdgeInsets.all(16),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Icon(
                      icon,
                      size: 32,
                      color: (useDark
                              ? const Color(0xFFC3C6D7)
                              : t.onSurfaceVariant)
                          .withValues(alpha: 0.55),
                    ),
                    if (title != null && title!.trim().isNotEmpty) ...[
                      const SizedBox(height: 10),
                      Text(
                        title!,
                        textAlign: TextAlign.center,
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style: RwTypography.bodySm(
                          (useDark
                                  ? const Color(0xFFC3C6D7)
                                  : t.onSurfaceVariant)
                              .withValues(alpha: 0.8),
                        ),
                      ),
                    ],
                  ],
                ),
              ),
            ),
    );
  }
}
