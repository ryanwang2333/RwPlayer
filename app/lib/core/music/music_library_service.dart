import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import '../../models/music_models.dart';
import '../../models/source_config.dart';
import '../utils/media_utils.dart';
import '../network/openlist_api.dart';

/// 单层音乐目录读取结果（按需懒加载，不递归扫盘）。
class MusicDirectoryListing {
  final String dirPath;
  final List<MusicFolderEntry> folders;
  final List<MusicTrack> tracks;
  final String? coverPath;

  const MusicDirectoryListing({
    required this.dirPath,
    required this.folders,
    required this.tracks,
    this.coverPath,
  });

  bool get isEmpty => folders.isEmpty && tracks.isEmpty;
}

class _CoverUrlCacheEntry {
  final String rawUrl;
  final DateTime fetchedAt;
  const _CoverUrlCacheEntry(this.rawUrl, this.fetchedAt);
}

/// 轻量只读音乐目录服务：
/// - 仅做单层 `listDir(path)` 按需懒加载，不做递归全盘扫描或本地全量缓存；
/// - 自动识别同目录 `cover/folder/front.(jpg|jpeg|png|webp)` 作为当前目录封面；
/// - 封面直链做 20 分钟内存 TTL 缓存（配合 `RwCachedImage` 复用 `PosterCache` 磁盘缓存）。
class MusicLibraryService {
  static const Duration _coverUrlTtl = Duration(minutes: 20);

  final OpenListApiClient _api;
  final Map<String, _CoverUrlCacheEntry> _coverUrlCache = {};
  final Map<String, Future<String?>> _coverInFlight = {};

  MusicLibraryService({required OpenListApiClient api}) : _api = api;

  static String joinPath(String dir, String name) {
    final clean = dir == '/' ? '' : dir.replaceAll(RegExp(r'/$'), '');
    return LocalAppState.normalizePath('$clean/$name');
  }

  /// 纯函数：将单层 `OpenListEntry` 列表解析为子文件夹与自然排序音频列表。
  static MusicDirectoryListing parseDirectoryListing({
    required String dirPath,
    required List<OpenListEntry> entries,
  }) {
    final normDir = LocalAppState.normalizePath(dirPath);

    String? coverPath;
    final lrcByStem = <String, String>{};
    for (final entry in entries) {
      if (entry.isDir) continue;
      if (coverPath == null && isAlbumCoverFileName(entry.name)) {
        coverPath = joinPath(normDir, entry.name);
      }
      final dot = entry.name.lastIndexOf('.');
      if (dot > 0 && entry.name.substring(dot + 1).toLowerCase() == 'lrc') {
        final stem = entry.name.substring(0, dot).trim().toLowerCase();
        lrcByStem.putIfAbsent(stem, () => joinPath(normDir, entry.name));
      }
    }

    final folders = entries
        .where((e) => e.isDir)
        .map(
          (e) => MusicFolderEntry.fromDir(
            dirPath: joinPath(normDir, e.name),
            name: e.name,
          ),
        )
        .toList()
      ..sort((a, b) => MediaUtils.naturalCompare(a.name, b.name));

    final dirName = normDir == '/' ? '' : MediaUtils.fileNameFromPath(normDir);
    final parsedDir = dirName.isNotEmpty
        ? parseAlbumDirName(dirName)
        : (title: '单曲', artist: '', year: null);

    final audioEntries = entries
        .where((e) => !e.isDir && isAudioFileName(e.name))
        .toList()
      ..sort((a, b) => MediaUtils.naturalCompare(a.name, b.name));

    final tracks = audioEntries.map((e) {
      final dot = e.name.lastIndexOf('.');
      final stem = (dot > 0 ? e.name.substring(0, dot) : e.name)
          .trim()
          .toLowerCase();
      return MusicTrack.fromFile(
        filePath: joinPath(normDir, e.name),
        fileName: e.name,
        sizeBytes: e.size,
        albumDir: normDir,
        albumTitle: parsedDir.title,
        albumArtist: parsedDir.artist,
        coverPath: coverPath,
        lrcPath: lrcByStem[stem],
      );
    }).toList();

    return MusicDirectoryListing(
      dirPath: normDir,
      folders: folders,
      tracks: tracks,
      coverPath: coverPath,
    );
  }

  /// 单层按需读取 [path] 目录内容（子文件夹 + 自然排序音频 + 可选同目录封面）。
  Future<MusicDirectoryListing> loadDirectory({
    required OpenListSource source,
    required String path,
    bool refresh = false,
    Future<void> Function(String token)? onTokenRefreshed,
  }) async {
    final normPath = LocalAppState.normalizePath(path);
    final res = await _api.listDir(
      source: source,
      path: normPath,
      perPage: 500,
      refresh: refresh,
    );
    if (res.refreshedToken != null && res.refreshedToken!.isNotEmpty) {
      await onTokenRefreshed?.call(res.refreshedToken!);
    }
    return parseDirectoryListing(dirPath: normPath, entries: res.entries);
  }

  /// 清空内存封面直链缓存。
  void clearCoverUrlCache() {
    _coverUrlCache.clear();
  }

  /// 获取同目录封面文件的直链（20 分钟内存 TTL 缓存 + 401 自动刷新重试）。
  Future<String?> resolveCoverUrl(
    String? coverPath,
    OpenListSource? source, {
    Future<void> Function(String token)? onTokenRefreshed,
  }) async {
    if (coverPath == null || coverPath.trim().isEmpty || source == null) {
      return null;
    }
    if (source.mode == SourceMode.webdav) {
      return null;
    }
    final norm = LocalAppState.normalizePath(coverPath);
    final cached = _coverUrlCache[norm];
    if (cached != null &&
        DateTime.now().difference(cached.fetchedAt) < _coverUrlTtl) {
      return cached.rawUrl;
    }
    final existing = _coverInFlight[norm];
    if (existing != null) return existing;

    final task = () async {
      try {
        var activeSource = source;
        try {
          final info = await _api.getFileInfo(source: activeSource, path: norm);
          if (info.rawUrl.trim().isNotEmpty) {
            _coverUrlCache[norm] =
                _CoverUrlCacheEntry(info.rawUrl.trim(), DateTime.now());
            return info.rawUrl.trim();
          }
          return null;
        } on OpenListApiException catch (e) {
          if ((e.code == 401 || e.code == 403) &&
              (activeSource.username?.isNotEmpty ?? false) &&
              (activeSource.password?.isNotEmpty ?? false)) {
            final freshToken = await _api.login(
              baseUrl: activeSource.baseUrl.trim(),
              username: activeSource.username!,
              password: activeSource.password!,
            );
            activeSource = activeSource.copyWith(token: freshToken);
            if (onTokenRefreshed != null) {
              await onTokenRefreshed(freshToken);
            }
            final retryInfo =
                await _api.getFileInfo(source: activeSource, path: norm);
            if (retryInfo.rawUrl.trim().isNotEmpty) {
              _coverUrlCache[norm] =
                  _CoverUrlCacheEntry(retryInfo.rawUrl.trim(), DateTime.now());
              return retryInfo.rawUrl.trim();
            }
          }
          return null;
        }
      } catch (_) {
        return null;
      } finally {
        _coverInFlight.remove(norm);
      }
    }();

    _coverInFlight[norm] = task;
    return task;
  }

  /// 读取同目录外挂 `.lrc` 文本（支持 OpenList 401 自动续期与 WebDAV Basic Auth）。
  Future<String?> fetchExternalLrcText({
    required OpenListSource source,
    required String lrcPath,
    Future<void> Function(String token)? onTokenRefreshed,
  }) async {
    final normPath = LocalAppState.normalizePath(lrcPath);
    if (normPath.isEmpty || normPath == '/') return null;

    try {
      if (source.mode == SourceMode.webdav) {
        final base = source.baseUrl.trim().replaceAll(RegExp(r'/$'), '');
        return await _fetchText(
          '$base$normPath',
          username: source.username,
          password: source.password,
        );
      }

      var activeSource = source;
      try {
        final info = await _api.getFileInfo(source: activeSource, path: normPath);
        if (info.rawUrl.trim().isNotEmpty) {
          return await _fetchText(info.rawUrl.trim());
        }
      } on OpenListApiException catch (e) {
        if ((e.code == 401 || e.code == 403) &&
            (activeSource.username?.isNotEmpty ?? false) &&
            (activeSource.password?.isNotEmpty ?? false)) {
          final freshToken = await _api.login(
            baseUrl: activeSource.baseUrl.trim(),
            username: activeSource.username!,
            password: activeSource.password!,
          );
          activeSource = activeSource.copyWith(token: freshToken);
          await onTokenRefreshed?.call(freshToken);
          final retryInfo =
              await _api.getFileInfo(source: activeSource, path: normPath);
          if (retryInfo.rawUrl.trim().isNotEmpty) {
            return await _fetchText(retryInfo.rawUrl.trim());
          }
        }
      }
    } catch (_) {
      // 外挂歌词加载失败时静默忽略
    }
    return null;
  }

  static Future<String?> _fetchText(
    String url, {
    String? username,
    String? password,
  }) async {
    final uri = Uri.tryParse(url);
    if (uri == null) return null;
    final client = HttpClient()..connectionTimeout = const Duration(seconds: 8);
    try {
      final req = await client.getUrl(uri).timeout(const Duration(seconds: 8));
      if ((username?.isNotEmpty ?? false) && (password?.isNotEmpty ?? false)) {
        final auth = base64Encode(utf8.encode('$username:$password'));
        req.headers.set(HttpHeaders.authorizationHeader, 'Basic $auth');
      }
      final resp = await req.close().timeout(const Duration(seconds: 8));
      if (resp.statusCode < 200 || resp.statusCode >= 300) {
        await resp.drain<void>().catchError((_) {});
        return null;
      }
      final builder = BytesBuilder(copy: false);
      await for (final chunk in resp) {
        builder.add(chunk);
        if (builder.length > 512 * 1024) break;
      }
      return utf8.decode(builder.takeBytes(), allowMalformed: true);
    } catch (_) {
      return null;
    } finally {
      client.close(force: true);
    }
  }
}
