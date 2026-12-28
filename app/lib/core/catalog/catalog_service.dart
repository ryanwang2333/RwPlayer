import 'dart:convert';
import 'dart:io';

import 'package:path_provider/path_provider.dart';

import '../../models/catalog_models.dart';
import '../../models/source_config.dart';
import '../network/openlist_api.dart';

enum CatalogSourceKind { none, cache, customUrl, autoDiscovered, openlistRoot }

class CatalogSyncResult {
  final RwCatalog catalog;
  final CatalogSourceKind sourceKind;
  final String? catalogUrl;
  final String? etag;
  final bool notModified;
  final bool silentNotFound;
  final DateTime? syncedAt;
  final String? errorMessage;

  const CatalogSyncResult({
    required this.catalog,
    required this.sourceKind,
    this.catalogUrl,
    this.etag,
    this.notModified = false,
    this.silentNotFound = false,
    this.syncedAt,
    this.errorMessage,
  });

  bool get ok => errorMessage == null;
}

/// 纯只读 `rw_catalog.json` v1 索引加载与本地持久化缓存服务。
///
/// 优先级：
/// 1. 设置中显式配置的 `catalogUrl`（支持可选 `Authorization: Bearer <catalogToken>` 与 `If-None-Match` ETag 304 增量校验）；
/// 2. 未配置 `catalogUrl` 且已连接 OpenList 时，静默自动发现（均自动复用 OpenList JWT，遇 401 自动重登刷新重试）：
///    a. `GET <baseUrl>/.well-known/rw-player.json`（5s 超时，解析可选 `catalog_url`）；
///    b. 通用同主域名推导 `<scheme>://catalog.<rest>/rw_catalog.json`（主机名 >= 3 段且非 IP/localhost）；
///    c. 静默兜底读取 OpenList 根目录 `/rw_catalog.json`（404 视为未部署索引，不弹红错）。
///
/// 严格遵守 `PLAN.md` 协议红线：禁用自动重定向，跨站跳转与直连 CDN 时剥离 `Authorization` / `Referer` / `Cookie` / `Origin`。
class CatalogService {
  static const String _ua =
      'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
  static const int _maxRedirects = 5;
  static const Duration discoveryTimeout = Duration(seconds: 5);

  final OpenListApiClient _api;
  final Directory? _cacheDirOverride;
  final String? Function(String baseUrl) _siblingUrlResolver;
  final Duration _discoveryTimeout;
  final HttpClient _http = HttpClient()
    ..connectionTimeout = const Duration(seconds: 15);

  String? _resolvedDirPath;

  CatalogService({
    required OpenListApiClient api,
    Directory? cacheDirOverride,
    String? Function(String baseUrl)? siblingUrlResolver,
    Duration discoveryTimeout = discoveryTimeout,
  })  : _api = api,
        _cacheDirOverride = cacheDirOverride,
        _siblingUrlResolver = siblingUrlResolver ?? deriveSiblingCatalogUrl,
        _discoveryTimeout = discoveryTimeout;

  /// 根据 OpenList 服务地址按通用规则推导同主域名海报墙索引地址。
  ///
  /// 规则：
  /// - 仅处理 `http://` 与 `https://`；
  /// - 跳过 `localhost`、`*.localhost`、IPv4 与 IPv6 地址；
  /// - 当主机名含 3 段及以上（如 `drive.example.com` 或 `a.b.example.com`）时，
  ///   将首段子域替换为 `catalog` 拼出 `<scheme>://catalog.<rest>/rw_catalog.json`；
  /// - 保留非默认端口。
  static String? deriveSiblingCatalogUrl(String baseUrl) {
    final trimmed = baseUrl.trim();
    if (trimmed.isEmpty) return null;
    final uri = Uri.tryParse(trimmed);
    if (uri == null ||
        !uri.hasScheme ||
        (uri.scheme.toLowerCase() != 'http' &&
            uri.scheme.toLowerCase() != 'https')) {
      return null;
    }

    var host = uri.host.trim().toLowerCase();
    if (host.isEmpty) return null;
    if (host.endsWith('.')) {
      host = host.substring(0, host.length - 1);
    }
    if (host.isEmpty ||
        host == 'localhost' ||
        host.endsWith('.localhost') ||
        host.contains(':') ||
        InternetAddress.tryParse(host) != null) {
      return null;
    }

    final labels = host.split('.');
    if (labels.length < 3 || labels.any((l) => l.isEmpty)) {
      return null;
    }

    final derivedHost = 'catalog.${labels.sublist(1).join('.')}';
    return Uri(
      scheme: uri.scheme.toLowerCase(),
      host: derivedHost,
      port: uri.hasPort ? uri.port : null,
      path: '/rw_catalog.json',
    ).toString();
  }

  /// 校验是否为合法的 `rw_catalog.json` v1 载荷。
  static bool isValidCatalogPayload(dynamic decoded) {
    if (decoded is! Map<String, dynamic>) return false;
    final versionRaw = decoded['version'];
    if (versionRaw is! num || versionRaw.toInt() != 1) return false;
    return decoded['items'] is List;
  }

  /// 解析并确保本地索引缓存目录存在（Windows 优先 `%LOCALAPPDATA%\rw_player`）。
  Future<Directory> ensureCacheDir() async {
    if (_cacheDirOverride != null) {
      if (!await _cacheDirOverride.exists()) {
        await _cacheDirOverride.create(recursive: true);
      }
      return _cacheDirOverride;
    }
    if (_resolvedDirPath != null) {
      final dir = Directory(_resolvedDirPath!);
      if (!await dir.exists()) {
        await dir.create(recursive: true);
      }
      return dir;
    }

    String basePath;
    if (Platform.isWindows) {
      final localAppData = Platform.environment['LOCALAPPDATA'];
      if (localAppData != null && localAppData.isNotEmpty) {
        basePath = '$localAppData${Platform.pathSeparator}rw_player';
      } else {
        final support = await getApplicationSupportDirectory();
        basePath = support.path;
      }
    } else {
      final support = await getApplicationSupportDirectory();
      basePath = support.path;
    }

    final dir = Directory(basePath);
    if (!await dir.exists()) {
      await dir.create(recursive: true);
    }
    _resolvedDirPath = dir.path;
    return dir;
  }

  /// 秒读本地持久化的 `catalog_cache.json` + 元信息。
  Future<CatalogSyncResult?> loadCached() async {
    try {
      final dir = await ensureCacheDir();
      final cacheFile = File('${dir.path}${Platform.pathSeparator}catalog_cache.json');
      if (!await cacheFile.exists()) return null;
      final text = await cacheFile.readAsString();
      if (text.trim().isEmpty) return null;

      final meta = await _readMeta(dir);
      final rawUrl = meta['catalog_url'] as String?;
      final catalogUri =
          (rawUrl != null && rawUrl.isNotEmpty) ? Uri.tryParse(rawUrl) : null;
      final decoded = jsonDecode(text);
      if (decoded is! Map<String, dynamic>) return null;
      final catalog = RwCatalog.fromJson(decoded, catalogUri: catalogUri);
      final etag = (meta['etag'] as String?) ?? await _readLegacyEtag(dir);
      final syncedAtRaw = meta['synced_at'] as String?;
      return CatalogSyncResult(
        catalog: catalog,
        sourceKind: CatalogSourceKind.cache,
        catalogUrl: rawUrl,
        etag: (etag != null && etag.isNotEmpty) ? etag : null,
        syncedAt: syncedAtRaw != null ? DateTime.tryParse(syncedAtRaw) : null,
      );
    } catch (_) {
      return null;
    }
  }

  /// 远程拉取并刷新本地缓存；若未配置独立地址，按顺序静默执行三步自动发现：
  /// 1. 站点发现文件 `GET <baseUrl>/.well-known/rw-player.json`（超时 5 秒，解析可选 `catalog_url`）；
  /// 2. 通用同主域名推导 `<scheme>://catalog.<rest>/rw_catalog.json`；
  /// 3. 兜底尝试 OpenList 根目录 `/rw_catalog.json`（404 静默视为未部署索引）。
  ///
  /// 鉴权策略（仅走 HTTP Header `Authorization: Bearer <token>`，严禁拼进 Query）：
  /// 1. 显式 `catalogUrl` 优先使用 `catalogToken`；
  /// 2. 为空且 `connection` 存在时，自动复用 `connection.token`（若也为空且非 WebDAV 且含账号密码，先登录获取 JWT）；
  /// 3. 若返回 `HTTP 401` 且使用的是 OpenList JWT，自动重登刷新 JWT、回调 `onTokenRefreshed` 并重试一次。
  Future<CatalogSyncResult> refresh({
    String catalogUrl = '',
    String catalogToken = '',
    OpenListSource? connection,
    bool forceIgnoreEtag = false,
    Future<void> Function(String token)? onTokenRefreshed,
  }) async {
    final trimmedUrl = catalogUrl.trim();
    if (trimmedUrl.isNotEmpty) {
      return _refreshFromUrl(
        catalogUrl: trimmedUrl,
        catalogToken: catalogToken.trim(),
        connection: connection,
        sourceKind: CatalogSourceKind.customUrl,
        metaSourceKind: 'custom',
        forceIgnoreEtag: forceIgnoreEtag,
        requireV1Schema: false,
        onTokenRefreshed: onTokenRefreshed,
      );
    }

    if (connection != null && connection.baseUrl.trim().isNotEmpty) {
      return _autoDiscoverCatalog(
        connection: connection,
        catalogToken: catalogToken.trim(),
        forceIgnoreEtag: forceIgnoreEtag,
        onTokenRefreshed: onTokenRefreshed,
      );
    }

    return const CatalogSyncResult(
      catalog: RwCatalog.empty,
      sourceKind: CatalogSourceKind.none,
      silentNotFound: true,
    );
  }

  Future<CatalogSyncResult> _autoDiscoverCatalog({
    required OpenListSource connection,
    required String catalogToken,
    required bool forceIgnoreEtag,
    Future<void> Function(String token)? onTokenRefreshed,
  }) async {
    var activeConn = connection;
    Future<void> handleTokenRefreshed(String token) async {
      activeConn = activeConn.copyWith(token: token);
      if (onTokenRefreshed != null) {
        await onTokenRefreshed(token);
      }
    }

    // Step 1: 站点发现文件 GET <baseUrl>/.well-known/rw-player.json（5s 超时）
    final wellKnownCatalogUrl = await _probeWellKnownDiscovery(
      connection: activeConn,
      catalogToken: catalogToken,
      onTokenRefreshed: handleTokenRefreshed,
    );
    if (wellKnownCatalogUrl != null) {
      final discovered = await _refreshFromUrl(
        catalogUrl: wellKnownCatalogUrl,
        catalogToken: catalogToken,
        connection: activeConn,
        sourceKind: CatalogSourceKind.autoDiscovered,
        metaSourceKind: 'auto_discovered',
        forceIgnoreEtag: forceIgnoreEtag,
        requireV1Schema: true,
        timeout: const Duration(seconds: 10),
        onTokenRefreshed: handleTokenRefreshed,
      );
      if (discovered.ok && !discovered.silentNotFound) {
        return discovered;
      }
    }

    // Step 2: 同主域名自动推导 <scheme>://catalog.<rest>/rw_catalog.json
    final derivedUrl = _siblingUrlResolver(activeConn.baseUrl);
    if (derivedUrl != null && derivedUrl != wellKnownCatalogUrl) {
      final derived = await _refreshFromUrl(
        catalogUrl: derivedUrl,
        catalogToken: catalogToken,
        connection: activeConn,
        sourceKind: CatalogSourceKind.autoDiscovered,
        metaSourceKind: 'auto_discovered',
        forceIgnoreEtag: forceIgnoreEtag,
        requireV1Schema: true,
        timeout: const Duration(seconds: 10),
        onTokenRefreshed: handleTokenRefreshed,
      );
      if (derived.ok && !derived.silentNotFound) {
        return derived;
      }
    }

    // Step 3: 静默兜底读取 OpenList 根目录 /rw_catalog.json
    return _refreshFromOpenListRoot(connection: activeConn);
  }

  /// 探测 `<baseUrl>/.well-known/rw-player.json`（超时 5 秒），返回可选且格式合法的 `catalog_url`。
  Future<String?> _probeWellKnownDiscovery({
    required OpenListSource connection,
    required String catalogToken,
    Future<void> Function(String token)? onTokenRefreshed,
  }) async {
    final base = connection.baseUrl.trim().replaceAll(RegExp(r'/$'), '');
    final baseUri = Uri.tryParse(base);
    if (baseUri == null ||
        !baseUri.hasScheme ||
        (baseUri.scheme.toLowerCase() != 'http' &&
            baseUri.scheme.toLowerCase() != 'https')) {
      return null;
    }
    final wellKnownUri = Uri.tryParse('$base/.well-known/rw-player.json');
    if (wellKnownUri == null) return null;

    var activeToken = catalogToken.trim();
    var usingOpenListJwt = false;
    var alreadyLoggedInOnce = false;

    try {
      if (activeToken.isEmpty && connection.mode != SourceMode.webdav) {
        final connToken = connection.token?.trim() ?? '';
        if (connToken.isNotEmpty) {
          activeToken = connToken;
          usingOpenListJwt = true;
        } else if (_canLoginOpenList(connection)) {
          activeToken = await _loginOpenList(connection);
          usingOpenListJwt = true;
          alreadyLoggedInOnce = true;
          if (onTokenRefreshed != null) {
            await onTokenRefreshed(activeToken);
          }
        }
      }

      Map<String, String> buildHeaders(String token) => <String, String>{
            HttpHeaders.acceptHeader: 'application/json',
            if (token.isNotEmpty)
              HttpHeaders.authorizationHeader: 'Bearer $token',
          };

      var resp = await _getFollowingRedirectsSafely(
        wellKnownUri,
        headers: buildHeaders(activeToken),
        timeout: _discoveryTimeout,
      );

      if (resp.statusCode == HttpStatus.unauthorized &&
          usingOpenListJwt &&
          !alreadyLoggedInOnce &&
          _canLoginOpenList(connection)) {
        final freshToken = await _loginOpenList(connection);
        if (onTokenRefreshed != null) {
          await onTokenRefreshed(freshToken);
        }
        activeToken = freshToken;
        resp = await _getFollowingRedirectsSafely(
          wellKnownUri,
          headers: buildHeaders(activeToken),
          timeout: _discoveryTimeout,
        );
      }

      if (resp.statusCode < 200 || resp.statusCode >= 300) {
        return null;
      }

      final decoded = jsonDecode(resp.body);
      if (decoded is! Map<String, dynamic>) return null;
      final rawCatalogUrl = (decoded['catalog_url'] as String?)?.trim() ?? '';
      if (rawCatalogUrl.isEmpty) return null;
      final catalogUri = Uri.tryParse(rawCatalogUrl);
      if (catalogUri == null ||
          !catalogUri.hasScheme ||
          (catalogUri.scheme.toLowerCase() != 'http' &&
              catalogUri.scheme.toLowerCase() != 'https')) {
        return null;
      }
      return rawCatalogUrl;
    } catch (_) {
      return null;
    }
  }

  bool _canLoginOpenList(OpenListSource? conn) {
    return conn != null &&
        conn.mode != SourceMode.webdav &&
        conn.baseUrl.trim().isNotEmpty &&
        (conn.username?.trim().isNotEmpty ?? false) &&
        (conn.password?.isNotEmpty ?? false);
  }

  Future<String> _loginOpenList(OpenListSource conn) {
    return _api.login(
      baseUrl: conn.baseUrl.trim(),
      username: conn.username!.trim(),
      password: conn.password!,
    );
  }

  Future<CatalogSyncResult> _refreshFromUrl({
    required String catalogUrl,
    required String catalogToken,
    OpenListSource? connection,
    required CatalogSourceKind sourceKind,
    required String metaSourceKind,
    required bool forceIgnoreEtag,
    required bool requireV1Schema,
    Duration timeout = const Duration(seconds: 20),
    Future<void> Function(String token)? onTokenRefreshed,
  }) async {
    final uri = Uri.tryParse(catalogUrl);
    if (uri == null ||
        !uri.hasScheme ||
        (uri.scheme != 'http' && uri.scheme != 'https')) {
      return CatalogSyncResult(
        catalog: RwCatalog.empty,
        sourceKind: sourceKind,
        catalogUrl: catalogUrl,
        errorMessage: '索引地址格式无效，请输入完整的 http:// 或 https:// 地址',
      );
    }

    final dir = await ensureCacheDir();
    final cachedMeta = await _readMeta(dir);
    final cachedUrl = (cachedMeta['catalog_url'] as String?) ?? '';
    final cachedEtag =
        (cachedMeta['etag'] as String?) ?? await _readLegacyEtag(dir) ?? '';
    final canUseEtag = !forceIgnoreEtag &&
        cachedUrl == catalogUrl &&
        cachedEtag.isNotEmpty &&
        await File('${dir.path}${Platform.pathSeparator}catalog_cache.json')
            .exists();

    var activeToken = catalogToken;
    var usingOpenListJwt = false;
    var alreadyLoggedInOnce = false;

    try {
      if (activeToken.isEmpty &&
          connection != null &&
          connection.baseUrl.trim().isNotEmpty) {
        final connToken = connection.token?.trim() ?? '';
        if (connToken.isNotEmpty) {
          activeToken = connToken;
          usingOpenListJwt = true;
        } else if (_canLoginOpenList(connection)) {
          activeToken = await _loginOpenList(connection);
          usingOpenListJwt = true;
          alreadyLoggedInOnce = true;
          if (onTokenRefreshed != null) {
            await onTokenRefreshed(activeToken);
          }
        }
      }

      Map<String, String> buildHeaders(String token) => <String, String>{
            HttpHeaders.acceptHeader: 'application/json',
            if (token.isNotEmpty)
              HttpHeaders.authorizationHeader: 'Bearer $token',
            if (canUseEtag) HttpHeaders.ifNoneMatchHeader: cachedEtag,
          };

      var resp = await _getFollowingRedirectsSafely(
        uri,
        headers: buildHeaders(activeToken),
        timeout: timeout,
      );

      if (resp.statusCode == HttpStatus.unauthorized &&
          usingOpenListJwt &&
          !alreadyLoggedInOnce &&
          _canLoginOpenList(connection)) {
        final freshToken = await _loginOpenList(connection!);
        if (onTokenRefreshed != null) {
          await onTokenRefreshed(freshToken);
        }
        activeToken = freshToken;
        resp = await _getFollowingRedirectsSafely(
          uri,
          headers: buildHeaders(activeToken),
          timeout: timeout,
        );
      }

      if (resp.statusCode == HttpStatus.notModified && canUseEtag) {
        final now = DateTime.now().toUtc();
        await _writeMeta(
          dir,
          catalogUrl: catalogUrl,
          etag: cachedEtag,
          syncedAt: now,
          sourceKind: metaSourceKind,
        );
        final cached = await loadCached();
        if (cached != null) {
          return CatalogSyncResult(
            catalog: cached.catalog.copyWith(catalogUri: uri),
            sourceKind: sourceKind,
            catalogUrl: catalogUrl,
            etag: cachedEtag,
            notModified: true,
            syncedAt: now,
          );
        }
      }

      if (resp.statusCode == HttpStatus.notFound) {
        return CatalogSyncResult(
          catalog: RwCatalog.empty,
          sourceKind: sourceKind,
          catalogUrl: catalogUrl,
          errorMessage: '未找到索引文件（HTTP 404）',
        );
      }
      if (resp.statusCode < 200 || resp.statusCode >= 300) {
        return CatalogSyncResult(
          catalog: RwCatalog.empty,
          sourceKind: sourceKind,
          catalogUrl: catalogUrl,
          errorMessage: '拉取索引失败（HTTP ${resp.statusCode}）',
        );
      }

      final decoded = jsonDecode(resp.body);
      if (decoded is! Map<String, dynamic>) {
        return CatalogSyncResult(
          catalog: RwCatalog.empty,
          sourceKind: sourceKind,
          catalogUrl: catalogUrl,
          errorMessage: '索引 JSON 格式错误：根节点必须为对象',
        );
      }
      if (requireV1Schema && !isValidCatalogPayload(decoded)) {
        return CatalogSyncResult(
          catalog: RwCatalog.empty,
          sourceKind: sourceKind,
          catalogUrl: catalogUrl,
          errorMessage: '索引 JSON 不是合法的 rw_catalog.json v1 格式',
        );
      }

      final catalog = RwCatalog.fromJson(decoded, catalogUri: resp.finalUri);
      final now = DateTime.now().toUtc();
      await _writeCache(
        dir,
        rawJson: resp.body,
        catalogUrl: catalogUrl,
        etag: resp.etag,
        syncedAt: now,
        sourceKind: metaSourceKind,
      );
      return CatalogSyncResult(
        catalog: catalog,
        sourceKind: sourceKind,
        catalogUrl: catalogUrl,
        etag: resp.etag,
        syncedAt: now,
      );
    } catch (e) {
      return CatalogSyncResult(
        catalog: RwCatalog.empty,
        sourceKind: sourceKind,
        catalogUrl: catalogUrl,
        errorMessage: '同步索引失败: $e',
      );
    }
  }

  Future<CatalogSyncResult> _refreshFromOpenListRoot({
    required OpenListSource connection,
  }) async {
    if (connection.mode == SourceMode.webdav) {
      return const CatalogSyncResult(
        catalog: RwCatalog.empty,
        sourceKind: CatalogSourceKind.openlistRoot,
        silentNotFound: true,
      );
    }

    try {
      final info = await _api.getFileInfo(
        source: connection,
        path: '/rw_catalog.json',
      );
      final rawUrl = info.rawUrl.trim();
      if (rawUrl.isEmpty) {
        return const CatalogSyncResult(
          catalog: RwCatalog.empty,
          sourceKind: CatalogSourceKind.openlistRoot,
          silentNotFound: true,
        );
      }

      final rawUri = Uri.tryParse(rawUrl);
      if (rawUri == null) {
        return const CatalogSyncResult(
          catalog: RwCatalog.empty,
          sourceKind: CatalogSourceKind.openlistRoot,
          silentNotFound: true,
        );
      }

      // 直连 OpenList 返回的 raw_url：严禁携带 Authorization / Referer / Cookie
      final resp = await _getFollowingRedirectsSafely(
        rawUri,
        headers: const {HttpHeaders.acceptHeader: 'application/json'},
      );
      if (resp.statusCode == HttpStatus.notFound) {
        return const CatalogSyncResult(
          catalog: RwCatalog.empty,
          sourceKind: CatalogSourceKind.openlistRoot,
          silentNotFound: true,
        );
      }
      if (resp.statusCode < 200 || resp.statusCode >= 300) {
        return CatalogSyncResult(
          catalog: RwCatalog.empty,
          sourceKind: CatalogSourceKind.openlistRoot,
          errorMessage: '读取 OpenList /rw_catalog.json 失败（HTTP ${resp.statusCode}）',
        );
      }

      final decoded = jsonDecode(resp.body);
      if (decoded is! Map<String, dynamic>) {
        return const CatalogSyncResult(
          catalog: RwCatalog.empty,
          sourceKind: CatalogSourceKind.openlistRoot,
          errorMessage: 'OpenList /rw_catalog.json 根节点不是有效的 JSON 对象',
        );
      }

      final baseUri = Uri.tryParse(connection.baseUrl.trim());
      final catalog = RwCatalog.fromJson(decoded, catalogUri: baseUri);
      final dir = await ensureCacheDir();
      final now = DateTime.now().toUtc();
      await _writeCache(
        dir,
        rawJson: resp.body,
        catalogUrl: '',
        etag: resp.etag,
        syncedAt: now,
        sourceKind: 'openlist_root',
      );
      return CatalogSyncResult(
        catalog: catalog,
        sourceKind: CatalogSourceKind.openlistRoot,
        etag: resp.etag,
        syncedAt: now,
      );
    } on OpenListApiException catch (e) {
      final msg = e.message.toLowerCase();
      final missing = e.code == 404 ||
          msg.contains('not found') ||
          msg.contains('object not found') ||
          msg.contains('不存在') ||
          msg.contains('no such file');
      if (missing) {
        return const CatalogSyncResult(
          catalog: RwCatalog.empty,
          sourceKind: CatalogSourceKind.openlistRoot,
          silentNotFound: true,
        );
      }
      return CatalogSyncResult(
        catalog: RwCatalog.empty,
        sourceKind: CatalogSourceKind.openlistRoot,
        errorMessage: '检测 OpenList /rw_catalog.json 失败: ${e.message}',
      );
    } catch (e) {
      return CatalogSyncResult(
        catalog: RwCatalog.empty,
        sourceKind: CatalogSourceKind.openlistRoot,
        errorMessage: '拉取 OpenList /rw_catalog.json 失败: $e',
      );
    }
  }

  /// 手动跟随 302 并在跨站跳转时强制剥离敏感头（严守 PLAN.md 红线 3）。
  Future<({int statusCode, String body, String? etag, Uri finalUri})>
      _getFollowingRedirectsSafely(
    Uri initialUri, {
    required Map<String, String> headers,
    Duration timeout = const Duration(seconds: 20),
  }) async {
    var currentUri = initialUri;
    var activeHeaders = Map<String, String>.from(headers);

    for (var hop = 0; hop <= _maxRedirects; hop++) {
      final req = await _http.getUrl(currentUri).timeout(timeout);
      req.followRedirects = false;
      req.headers.set(HttpHeaders.userAgentHeader, _ua);
      activeHeaders.forEach((k, v) {
        req.headers.set(k, v);
      });
      final resp = await req.close().timeout(timeout);
      final code = resp.statusCode;

      if (code == HttpStatus.movedPermanently ||
          code == HttpStatus.found ||
          code == HttpStatus.seeOther ||
          code == HttpStatus.temporaryRedirect ||
          code == HttpStatus.permanentRedirect) {
        final location = resp.headers.value(HttpHeaders.locationHeader);
        await resp.drain<void>();
        if (location == null || location.isEmpty || hop == _maxRedirects) {
          return (statusCode: code, body: '', etag: null, finalUri: currentUri);
        }
        final nextUri = currentUri.resolve(location);
        if (!_sameOrigin(currentUri, nextUri)) {
          activeHeaders.removeWhere((k, _) {
            final lower = k.toLowerCase();
            return lower == 'authorization' ||
                lower == 'referer' ||
                lower == 'cookie' ||
                lower == 'origin';
          });
        }
        currentUri = nextUri;
        continue;
      }

      final etag = resp.headers.value(HttpHeaders.etagHeader);
      if (code == HttpStatus.notModified) {
        await resp.drain<void>();
        return (statusCode: code, body: '', etag: etag, finalUri: currentUri);
      }

      final body = await resp.transform(utf8.decoder).join();
      return (statusCode: code, body: body, etag: etag, finalUri: currentUri);
    }

    throw StateError('重定向次数超过上限');
  }

  bool _sameOrigin(Uri a, Uri b) {
    final portA = a.hasPort ? a.port : (a.scheme == 'https' ? 443 : 80);
    final portB = b.hasPort ? b.port : (b.scheme == 'https' ? 443 : 80);
    return a.scheme.toLowerCase() == b.scheme.toLowerCase() &&
        a.host.toLowerCase() == b.host.toLowerCase() &&
        portA == portB;
  }

  Future<void> _writeCache(
    Directory dir, {
    required String rawJson,
    required String catalogUrl,
    required String? etag,
    required DateTime syncedAt,
    required String sourceKind,
  }) async {
    final cacheFile = File('${dir.path}${Platform.pathSeparator}catalog_cache.json');
    await cacheFile.writeAsString(rawJson, flush: true);
    await _writeMeta(
      dir,
      catalogUrl: catalogUrl,
      etag: etag,
      syncedAt: syncedAt,
      sourceKind: sourceKind,
    );
  }

  Future<void> _writeMeta(
    Directory dir, {
    required String catalogUrl,
    required String? etag,
    required DateTime syncedAt,
    required String sourceKind,
  }) async {
    final metaFile = File('${dir.path}${Platform.pathSeparator}catalog_cache.meta.json');
    final payload = {
      'catalog_url': catalogUrl,
      'etag': etag ?? '',
      'synced_at': syncedAt.toIso8601String(),
      'source_kind': sourceKind,
    };
    await metaFile.writeAsString(jsonEncode(payload), flush: true);
    final etagFile = File('${dir.path}${Platform.pathSeparator}catalog_cache.etag');
    if (etag != null && etag.isNotEmpty) {
      await etagFile.writeAsString(etag, flush: true);
    } else if (await etagFile.exists()) {
      await etagFile.delete();
    }
  }

  Future<Map<String, dynamic>> _readMeta(Directory dir) async {
    try {
      final metaFile = File('${dir.path}${Platform.pathSeparator}catalog_cache.meta.json');
      if (!await metaFile.exists()) return const {};
      final text = await metaFile.readAsString();
      final decoded = jsonDecode(text);
      return decoded is Map<String, dynamic> ? decoded : const {};
    } catch (_) {
      return const {};
    }
  }

  Future<String?> _readLegacyEtag(Directory dir) async {
    try {
      final etagFile = File('${dir.path}${Platform.pathSeparator}catalog_cache.etag');
      if (!await etagFile.exists()) return null;
      final t = (await etagFile.readAsString()).trim();
      return t.isEmpty ? null : t;
    } catch (_) {
      return null;
    }
  }

  /// 清理本地海报墙索引缓存文件（`catalog_cache.json` / `.meta.json` / `.etag`）。
  Future<void> clearAll() async {
    try {
      final dir = _cacheDirOverride ??
          (_resolvedDirPath != null
              ? Directory(_resolvedDirPath!)
              : await ensureCacheDir());
      if (!await dir.exists()) return;
      for (final name in const [
        'catalog_cache.json',
        'catalog_cache.meta.json',
        'catalog_cache.etag',
      ]) {
        final file = File('${dir.path}${Platform.pathSeparator}$name');
        try {
          if (await file.exists()) {
            await file.delete();
          }
        } catch (_) {}
      }
    } catch (_) {}
  }

  void dispose() {
    _http.close(force: true);
  }
}
