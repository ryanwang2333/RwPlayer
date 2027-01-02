import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:rw_player/core/catalog/catalog_service.dart';
import 'package:rw_player/core/security/crypto_store.dart';
import 'package:rw_player/core/network/openlist_api.dart';
import 'package:rw_player/models/catalog_models.dart';
import 'package:rw_player/models/source_config.dart';
import 'package:rw_player/ui/desktop/library/library_wall_page.dart';
import 'package:rw_player/ui/desktop/library/media_detail_page.dart';
import 'package:rw_player/ui/desktop/cache/poster_cache.dart';
import 'package:rw_player/ui/desktop/settings/settings_page.dart';
import 'package:rw_player/ui/theme/rw_glass.dart';
import 'package:rw_player/ui/theme/rw_theme_tokens.dart';

class _RealHttpOverrides extends HttpOverrides {}

void main() {
  test('sha1Hex matches RFC 3174 test vectors', () {
    expect(sha1Hex(''), 'da39a3ee5e6b4b0d3255bfef95601890afd80709');
    expect(sha1Hex('abc'), 'a9993e364706816aba3e25717850c26c9cd0d89d');
    expect(
      sha1Hex('abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq'),
      '84983e441c3bd26ebaae4aa1f95129e5e54670f1',
    );
    expect(
      PosterCache.cacheFileName('https://example.com/posters/1.jpg'),
      '${sha1Hex('https://example.com/posters/1.jpg')}.jpg',
    );
  });

  test('RwCatalog parses v1 schema and tolerates malformed entries', () {
    final json = {
      'version': 1,
      'generated_at': '2026-12-21T03:00:00Z',
      'image_base_url': '/images/',
      'items': [
        {
          'id': 'tmdb-movie-1',
          'media_type': 'movie',
          'title': '环星纪元',
          'original_title': 'Orbital Era',
          'year': 2026,
          'rating': 8.7,
          'genres': ['科幻', '冒险'],
          'overview': '深海行星科研舰队的远古引力环之谜。',
          'poster': 'posters/movie_1.jpg',
          'backdrop': 'backdrops/movie_1.jpg',
          'quality_badges': ['4K DV', 'WEB-DL'],
          'pool': 'permanent',
          'added_at': '2026-12-20T12:00:00Z',
          'file_path': '/QuarkTV/永久收藏/环星纪元 (2026)/Orbital.Era.2160p.DV.mkv',
          'size_bytes': 10737418240,
        },
        {
          'id': 'tmdb-tv-123456',
          'media_type': 'series',
          'title': '长夜行',
          'original_title': 'Long Night',
          'year': 2024,
          'rating': 8.4,
          'genres': ['古装', '剧情'],
          'overview': '多季剧集测试。',
          'poster': 'https://cdn.example.org/p/123.jpg',
          'pool': 'rolling',
          'added_at': '2026-12-19T08:00:00Z',
          'dir_path': '/QuarkTV/热播滚动库/长夜行 (2024)',
          'seasons': [
            {
              'season_number': 2,
              'name': '第 2 季',
              'episodes': [
                {
                  'episode_number': 2,
                  'title': '风起',
                  'file_path': '/QuarkTV/热播滚动库/长夜行 (2024)/Season 02/S02E02.mkv',
                  'file_name': 'S02E02.mkv',
                  'size_bytes': 2000000000,
                },
                {
                  'episode_number': 1,
                  'title': '归来',
                  'file_path': '/QuarkTV/热播滚动库/长夜行 (2024)/Season 02/S02E01.mkv',
                  'file_name': 'S02E01.mkv',
                  'size_bytes': 2100000000,
                },
              ],
            },
            {
              'season_number': 1,
              'name': '第 1 季',
              'episodes': [
                {
                  'episode_number': 1,
                  'file_path': '/QuarkTV/热播滚动库/长夜行 (2024)/Season 01/S01E01.mkv',
                  'file_name': 'S01E01.mkv',
                  'size_bytes': 3221225472,
                  'quality_badges': ['4K', 'WEB-DL'],
                },
                {'broken': true}, // 缺少 file_path，应被安全跳过
              ],
            },
          ],
        },
        {
          'id': 'tmdb-anime-9',
          'media_type': 'anime',
          'title': '星辉旅人',
          'year': '2025',
          'rating': '9.1',
          'genres': ['奇幻', '冒险'],
          'dir_path': '/QuarkTV/动漫/星辉旅人',
          'seasons': [
            {
              'season_number': 1,
              'episodes': [
                {
                  'episode_number': 10,
                  'file_path': '/QuarkTV/动漫/星辉旅人/10.mkv',
                  'file_name': '10.mkv',
                },
                {
                  'episode_number': 2,
                  'file_path': '/QuarkTV/动漫/星辉旅人/2.mkv',
                  'file_name': '2.mkv',
                },
              ],
            },
          ],
        },
        'not-a-map',
        {'id': 'empty-title-no-path'},
      ],
    };

    final catalogUri = Uri.parse('https://catalog.example.com/api/rw_catalog.json');
    final catalog = RwCatalog.fromJson(json, catalogUri: catalogUri);

    expect(catalog.version, 1);
    expect(catalog.items.length, 3);
    expect(catalog.itemsForType('movie').length, 1);
    expect(catalog.itemsForType('series').length, 1);
    expect(catalog.itemsForType('anime').length, 1);

    final movie = catalog.itemsForType('movie').single;
    expect(movie.pool, 'permanent');
    expect(movie.poolLabel, '永久收藏');
    expect(movie.favoriteIsDir, isFalse);
    expect(
      catalog.resolveImageUrl(movie.poster),
      'https://catalog.example.com/images/posters/movie_1.jpg',
    );
    expect(
      catalog.resolveImageUrl(movie.backdrop),
      'https://catalog.example.com/images/backdrops/movie_1.jpg',
    );

    final series = catalog.itemsForType('series').single;
    expect(series.poolLabel, '滚动库');
    expect(series.favoriteIsDir, isTrue);
    expect(series.seasons.map((s) => s.seasonNumber).toList(), [1, 2]);
    expect(series.seasons[0].episodes.length, 1);
    expect(series.seasons[0].episodes.first.title, '第 1 集');
    expect(series.seasons[1].episodes.map((e) => e.episodeNumber).toList(), [1, 2]);
    expect(series.totalEpisodes, 3);
    expect(
      catalog.resolveImageUrl(series.poster),
      'https://cdn.example.org/p/123.jpg',
    );

    // 绝对 image_base_url 拼接测试
    const absBaseCatalog = RwCatalog(
      imageBaseUrl: 'https://img.example.com/media',
    );
    expect(
      absBaseCatalog.resolveImageUrl('/posters/a.jpg'),
      'https://img.example.com/media/posters/a.jpg',
    );
    expect(
      absBaseCatalog.resolveImageUrl('posters/a.jpg'),
      'https://img.example.com/media/posters/a.jpg',
    );

    final anime = catalog.itemsForType('anime').single;
    expect(anime.year, 2025);
    expect(anime.rating, 9.1);
    expect(anime.seasons.single.episodes.map((e) => e.episodeNumber).toList(), [2, 10]);
  });

  test('RwCatalog filtering, resume matching and hero selection', () {
    final mOldHigh = CatalogItem(
      id: 'm1',
      mediaType: 'movie',
      title: '旧经典',
      originalTitle: 'Classic',
      rating: 9.5,
      genres: const ['剧情'],
      addedAt: DateTime.utc(2025, 1, 1),
      filePath: '/Movies/m1.mkv',
    );
    final mNewLow = CatalogItem(
      id: 'm2',
      mediaType: 'movie',
      title: '新片甲',
      originalTitle: 'Alpha Film',
      rating: 7.2,
      genres: const ['科幻', '悬疑'],
      addedAt: DateTime.utc(2026, 12, 1),
      filePath: '/Movies/m2.mkv',
    );
    final mNewHigh = CatalogItem(
      id: 'm3',
      mediaType: 'movie',
      title: '新片乙',
      originalTitle: 'Beta Film',
      rating: 8.9,
      genres: const ['科幻'],
      addedAt: DateTime.utc(2026, 12, 1),
      filePath: '/Movies/m3.mkv',
    );
    final items = [mOldHigh, mNewLow, mNewHigh];

    expect(RwCatalog.collectGenres(items), ['科幻', '剧情', '悬疑']);
    expect(
      RwCatalog.filterItems(items, genre: '科幻').map((e) => e.id).toList(),
      ['m2', 'm3'],
    );
    expect(
      RwCatalog.filterItems(items, query: 'alpha').map((e) => e.id).toList(),
      ['m2'],
    );
    expect(
      RwCatalog.filterItems(items, query: '悬疑').map((e) => e.id).toList(),
      ['m2'],
    );

    // 无续播记录时，选最新入库且评分更高者
    final heroNoResume = RwCatalog.pickHeroItem(items, const {});
    expect(heroNoResume?.item.id, 'm3');

    // 若最新记录已看完（>= 92%），应回退到最新入库高评分
    final heroCompleted = RwCatalog.pickHeroItem(items, const {
      '/Movies/m1.mkv': PlaybackProgress(
        filePath: '/Movies/m1.mkv',
        positionMs: 950,
        durationMs: 1000,
        updatedAtEpochMs: 99999,
      ),
    });
    expect(heroCompleted?.item.id, 'm3');

    // 未看完续播记录优先
    final heroResume = RwCatalog.pickHeroItem(items, const {
      '/Movies/m1.mkv': PlaybackProgress(
        filePath: '/Movies/m1.mkv',
        positionMs: 300,
        durationMs: 1000,
        updatedAtEpochMs: 99999,
      ),
    });
    expect(heroResume?.item.id, 'm1');
    expect(heroResume?.resume, isNotNull);
  });

  test('CatalogItem parses region and normalizes English TMDB genres to Chinese',
      () {
    final parsed = RwCatalog.fromJson({
      'version': 1,
      'items': [
        {
          'id': 's1',
          'media_type': 'series',
          'title': '星战',
          'region': '欧美',
          'genres': ['Sci-Fi & Fantasy', 'Action & Adventure', 'War & Politics', '科幻'],
          'dir_path': '/Series/s1',
        },
        {
          'id': 's2',
          'media_type': 'series',
          'title': '古装大剧',
          'region': '国产',
          'genres': ['剧情', '历史'],
          'dir_path': '/Series/s2',
        },
        {
          'id': 's3',
          'media_type': 'series',
          'title': '日剧',
          'region': '日韩',
          'genres': ['剧情', '悬疑', '喜剧', '犯罪', '惊悚', '家庭', '爱情', '冒险', '奇幻', '战争', '动画'],
          'dir_path': '/Series/s3',
        },
        {
          'id': 's4',
          'media_type': 'series',
          'title': '无地区剧',
          'genres': ['剧情'],
          'dir_path': '/Series/s4',
        },
      ],
    });

    final s1 = parsed.items[0];
    expect(s1.region, '欧美');
    // 英文兜底映射 + 去重保序
    expect(s1.displayGenres, ['科幻', '动作', '历史']);
    expect(parsed.items[3].region, '');

    // 地区排序：国产 -> 欧美 -> 日韩
    expect(RwCatalog.collectRegions(parsed.items), ['国产', '欧美', '日韩']);
    expect(
      RwCatalog.filterItems(parsed.items, region: '国产').map((e) => e.id).toList(),
      ['s2'],
    );
    expect(
      RwCatalog.filterItems(parsed.items, genre: 'Sci-Fi & Fantasy')
          .map((e) => e.id)
          .toList(),
      ['s1'],
    );

    // 题材胶囊按影片数量降序且最多返回 9 个
    final topGenres = RwCatalog.collectGenres(parsed.items);
    expect(topGenres.length, 9);
    expect(topGenres.first, '剧情');
    expect(topGenres.contains('历史'), isTrue);
  });

  test('LocalAppState and CryptoStore persist catalogUrl and catalogToken',
      () async {
    const conn = OpenListSource(
      mode: SourceMode.openlistApi,
      baseUrl: 'https://drive.example.com',
      rootPath: '/QuarkTV',
    );
    const state = LocalAppState(
      connection: conn,
      catalogUrl: 'https://catalog.example.com/rw_catalog.json',
      catalogToken: 'secret-tok',
    );
    final decoded = LocalAppState.fromJson(state.toJson());
    expect(decoded.catalogUrl, 'https://catalog.example.com/rw_catalog.json');
    expect(decoded.catalogToken, 'secret-tok');

    final store = CryptoStore();
    final bundleUri = await store.exportConnectionBundle(
      connection: conn,
      passphrase: 'pass',
      catalogUrl: 'https://catalog.example.com/rw_catalog.json',
      catalogToken: 'secret-tok',
    );
    final restored = await store.importConnectionBundleFull(
      bundleUri: bundleUri,
      passphrase: 'pass',
    );
    expect(restored.connection.baseUrl, 'https://drive.example.com');
    expect(restored.catalogUrl, 'https://catalog.example.com/rw_catalog.json');
    expect(restored.catalogToken, 'secret-tok');
  });

  test('CatalogService caches JSON and handles ETag 304 via local HttpServer',
      () async {
    await HttpOverrides.runWithHttpOverrides(() async {
      final tempDir = await Directory.systemTemp.createTemp('rw_catalog_test_');
      final server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
      try {
        String? receivedAuth;
        String? receivedIfNoneMatch;
        var callCount = 0;

        server.listen((req) async {
          callCount++;
          receivedAuth = req.headers.value(HttpHeaders.authorizationHeader);
          receivedIfNoneMatch = req.headers.value(HttpHeaders.ifNoneMatchHeader);
          if (receivedIfNoneMatch == '"etag-v1"') {
            req.response.statusCode = HttpStatus.notModified;
            await req.response.close();
            return;
          }
          req.response.headers.set(HttpHeaders.etagHeader, '"etag-v1"');
          req.response.headers.contentType = ContentType.json;
          req.response.write(jsonEncode({
            'version': 1,
            'image_base_url': '/images/',
            'items': [
              {
                'id': 'm-local',
                'media_type': 'movie',
                'title': '本地测试影片',
                'file_path': '/QuarkTV/test.mkv',
              },
            ],
          }));
          await req.response.close();
        });

        final api = OpenListApiClient();
        final service = CatalogService(api: api, cacheDirOverride: tempDir);
        try {
          final url = 'http://127.0.0.1:${server.port}/rw_catalog.json';
          final first = await service.refresh(
            catalogUrl: url,
            catalogToken: 'tok-123',
          );
          expect(first.ok, isTrue);
          expect(first.notModified, isFalse);
          expect(first.catalog.items.single.title, '本地测试影片');
          expect(receivedAuth, 'Bearer tok-123');

          final cached = await service.loadCached();
          expect(cached, isNotNull);
          expect(cached!.catalog.items.single.title, '本地测试影片');
          expect(cached.etag, '"etag-v1"');

          final second = await service.refresh(
            catalogUrl: url,
            catalogToken: 'tok-123',
          );
          expect(second.ok, isTrue);
          expect(second.notModified, isTrue);
          expect(receivedIfNoneMatch, '"etag-v1"');
          expect(second.catalog.items.single.title, '本地测试影片');
          expect(callCount, 2);
        } finally {
          service.dispose();
          api.dispose();
        }
      } finally {
        await server.close(force: true);
        if (await tempDir.exists()) {
          await tempDir.delete(recursive: true);
        }
      }
    }, _RealHttpOverrides());
  });

  test(
      'CatalogService falls back to OpenList JWT via Bearer header and refreshes on 401',
      () async {
    await HttpOverrides.runWithHttpOverrides(() async {
      final tempDir = await Directory.systemTemp.createTemp('rw_catalog_jwt_');
      final server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
      try {
        final catalogAuthHeaders = <String?>[];
        final catalogQueries = <String>[];
        var loginCount = 0;

        server.listen((req) async {
          if (req.uri.path == '/api/auth/login') {
            loginCount++;
            req.response.headers.contentType = ContentType.json;
            req.response.write(jsonEncode({
              'code': 200,
              'message': 'success',
              'data': {'token': 'fresh-jwt-$loginCount'},
            }));
            await req.response.close();
            return;
          }

          if (req.uri.path == '/rw_catalog.json') {
            catalogQueries.add(req.uri.query);
            final auth = req.headers.value(HttpHeaders.authorizationHeader);
            catalogAuthHeaders.add(auth);
            if (auth == 'Bearer expired-jwt') {
              req.response.statusCode = HttpStatus.unauthorized;
              await req.response.close();
              return;
            }
            if (auth == 'Bearer fresh-jwt-1' || auth == 'Bearer fresh-jwt-2') {
              req.response.headers.contentType = ContentType.json;
              req.response.write(jsonEncode({
                'version': 1,
                'items': [
                  {
                    'id': 'm-auth',
                    'media_type': 'movie',
                    'title': '鉴权成功影片',
                    'file_path': '/QuarkTV/auth.mkv',
                  },
                ],
              }));
              await req.response.close();
              return;
            }
            req.response.statusCode = HttpStatus.unauthorized;
            await req.response.close();
            return;
          }

          req.response.statusCode = HttpStatus.notFound;
          await req.response.close();
        });

        final api = OpenListApiClient();
        final service = CatalogService(api: api, cacheDirOverride: tempDir);
        final refreshedTokens = <String>[];
        try {
          final baseUrl = 'http://127.0.0.1:${server.port}';
          final connWithExpiredJwt = OpenListSource(
            mode: SourceMode.openlistApi,
            baseUrl: baseUrl,
            token: 'expired-jwt',
            username: 'tv',
            password: 'secret',
          );

          // 场景 1：catalogToken 为空 -> 自动携带 conn.token -> 401 -> 自动重登刷新 JWT -> 重试成功
          final res1 = await service.refresh(
            catalogUrl: '$baseUrl/rw_catalog.json',
            catalogToken: '',
            connection: connWithExpiredJwt,
            forceIgnoreEtag: true,
            onTokenRefreshed: (t) async => refreshedTokens.add(t),
          );
          expect(res1.ok, isTrue);
          expect(res1.catalog.items.single.title, '鉴权成功影片');
          expect(catalogAuthHeaders, [
            'Bearer expired-jwt',
            'Bearer fresh-jwt-1',
          ]);
          expect(catalogQueries, ['', '']); // 严禁拼入 URL Query
          expect(loginCount, 1);
          expect(refreshedTokens, ['fresh-jwt-1']);

          // 场景 2：catalogToken 与 conn.token 均为空 -> 先 login 获取 JWT 再请求
          final connWithoutToken = OpenListSource(
            mode: SourceMode.openlistApi,
            baseUrl: baseUrl,
            username: 'tv',
            password: 'secret',
          );
          final res2 = await service.refresh(
            catalogUrl: '$baseUrl/rw_catalog.json',
            catalogToken: '',
            connection: connWithoutToken,
            forceIgnoreEtag: true,
            onTokenRefreshed: (t) async => refreshedTokens.add(t),
          );
          expect(res2.ok, isTrue);
          expect(res2.catalog.items.single.title, '鉴权成功影片');
          expect(catalogAuthHeaders.last, 'Bearer fresh-jwt-2');
          expect(catalogQueries.last, '');
          expect(loginCount, 2);
          expect(refreshedTokens, ['fresh-jwt-1', 'fresh-jwt-2']);
        } finally {
          service.dispose();
          api.dispose();
        }
      } finally {
        await server.close(force: true);
        if (await tempDir.exists()) {
          await tempDir.delete(recursive: true);
        }
      }
    }, _RealHttpOverrides());
  });

  testWidgets('LibraryWallPage renders hero, filters genres, and handles empty',
      (tester) async {
    tester.view.physicalSize = const Size(1440, 960);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
    });

    const catalog = RwCatalog(
      items: [
        CatalogItem(
          id: 'm1',
          mediaType: 'movie',
          title: '星海漫游',
          year: 2026,
          rating: 8.8,
          region: '欧美',
          genres: ['科幻', '冒险'],
          overview: '一部关于深空探索的影片。',
          qualityBadges: ['4K DV'],
          filePath: '/Movies/m1.mkv',
        ),
        CatalogItem(
          id: 'm2',
          mediaType: 'movie',
          title: '雨夜谜案',
          year: 2025,
          rating: 8.2,
          region: '国产',
          genres: ['悬疑'],
          filePath: '/Movies/m2.mkv',
        ),
      ],
    );

    CatalogItem? openedDetail;
    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.dark),
        home: Scaffold(
          body: LibraryWallPage(
            mediaType: 'movie',
            catalog: catalog,
            progressMap: const {
              '/Movies/m1.mkv': PlaybackProgress(
                filePath: '/Movies/m1.mkv',
                positionMs: 1800000,
                durationMs: 3600000,
                updatedAtEpochMs: 1000,
              ),
            },
            hasConnection: true,
            onOpenDetail: (item) => openedDetail = item,
            onQuickPlay: (_) {},
            onGoFiles: () {},
            onGoSettings: () {},
          ),
        ),
      ),
    );
    await tester.pump();

    expect(find.text('继续播放'), findsOneWidget);
    expect(find.text('全部地区'), findsOneWidget);
    expect(find.text('国产'), findsOneWidget);
    expect(find.text('欧美'), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('hero:m1')), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('poster:m1')), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('poster:m2')), findsOneWidget);

    await tester.tap(find.text('悬疑'));
    await tester.pumpAndSettle();
    // Hero Banner 仍保留在页面树中不销毁（已被吸顶滚动至视口顶边之上）
    expect(
      find.byKey(const ValueKey<String>('hero:m1'), skipOffstage: false),
      findsOneWidget,
    );
    // 网格仅保留匹配影片
    expect(find.byKey(const ValueKey<String>('poster:m2')), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('poster:m1')), findsNothing);

    await tester.tap(find.byKey(const ValueKey<String>('poster:m2')));
    await tester.pump();
    expect(openedDetail?.id, 'm2');

    // 切回全部后网格恢复
    await tester.tap(find.text('全部'));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey<String>('poster:m1')), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('poster:m2')), findsOneWidget);

    // 地区筛选联动
    await tester.tap(find.text('国产'));
    await tester.pumpAndSettle();
    expect(
      find.byKey(const ValueKey<String>('hero:m1'), skipOffstage: false),
      findsOneWidget,
    );
    expect(find.byKey(const ValueKey<String>('poster:m2')), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('poster:m1')), findsNothing);

    // 无索引平滑降级
    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.light),
        home: Scaffold(
          body: LibraryWallPage(
            mediaType: 'anime',
            catalog: RwCatalog.empty,
            progressMap: const {},
            hasConnection: true,
            onOpenDetail: (_) {},
            onQuickPlay: (_) {},
            onGoFiles: () {},
            onGoSettings: () {},
          ),
        ),
      ),
    );
    await tester.pump();
    expect(find.text('动漫海报墙暂无索引内容'), findsOneWidget);
    expect(find.text('前往文件浏览'), findsOneWidget);
  });

  testWidgets(
      'MediaDetailPage renders compact number grid, toggles sort/view, and handles long-series segments',
      (tester) async {
    tester.view.physicalSize = const Size(1440, 1080);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
    });

    const series = CatalogItem(
      id: 'tv-1',
      mediaType: 'series',
      title: '长夜行',
      originalTitle: 'Long Night',
      year: 2024,
      rating: 8.6,
      region: '国产',
      genres: ['古装', '剧情'],
      overview: '完整简介内容。',
      pool: 'permanent',
      dirPath: '/QuarkTV/永久收藏/长夜行',
      seasons: [
        CatalogSeason(
          seasonNumber: 1,
          name: '第 1 季',
          episodes: [
            CatalogEpisode(
              episodeNumber: 1,
              title: '初雪',
              filePath: '/QuarkTV/永久收藏/长夜行/S01E01.mkv',
              fileName: 'S01E01.mkv',
              sizeBytes: 3000000000,
              qualityBadges: ['4K'],
            ),
            CatalogEpisode(
              episodeNumber: 2,
              title: '暗涌',
              filePath: '/QuarkTV/永久收藏/长夜行/S01E02.mkv',
              fileName: 'S01E02.mkv',
              sizeBytes: 2500000000,
              qualityBadges: ['1080p'],
            ),
          ],
        ),
        CatalogSeason(
          seasonNumber: 2,
          name: '第 2 季',
          episodes: [
            CatalogEpisode(
              episodeNumber: 1,
              title: '重逢',
              filePath: '/QuarkTV/永久收藏/长夜行/S02E01.mkv',
              fileName: 'S02E01.mkv',
              sizeBytes: 3100000000,
            ),
            CatalogEpisode(
              episodeNumber: 2,
              title: '星火',
              filePath: '/QuarkTV/永久收藏/长夜行/S02E02.mkv',
              fileName: 'S02E02.mkv',
              sizeBytes: 3200000000,
            ),
          ],
        ),
      ],
    );

    CatalogSeason? playedSeason;
    CatalogEpisode? playedEpisode;
    var favToggled = false;

    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.dark),
        home: Scaffold(
          body: MediaDetailPage(
            item: series,
            catalog: const RwCatalog(items: [series]),
            progressMap: const {
              '/QuarkTV/永久收藏/长夜行/S01E01.mkv': PlaybackProgress(
                filePath: '/QuarkTV/永久收藏/长夜行/S01E01.mkv',
                positionMs: 950,
                durationMs: 1000,
                updatedAtEpochMs: 100,
              ),
              '/QuarkTV/永久收藏/长夜行/S01E02.mkv': PlaybackProgress(
                filePath: '/QuarkTV/永久收藏/长夜行/S01E02.mkv',
                positionMs: 600000,
                durationMs: 1800000,
                updatedAtEpochMs: 200,
              ),
            },
            favorites: const [],
            onBack: () {},
            onToggleFavorite: () => favToggled = true,
            onPlayMovie: () {},
            onPlayEpisode: (s, e) {
              playedSeason = s;
              playedEpisode = e;
            },
          ),
        ),
      ),
    );
    await tester.pump();

    expect(find.text('永久收藏'), findsOneWidget);
    expect(find.textContaining('国产'), findsOneWidget);
    // 默认紧凑数字方格模式：隐藏文件名、体积与集名
    const s1e1Key = ValueKey<String>('episode-tile:1:/QuarkTV/永久收藏/长夜行/S01E01.mkv');
    const s1e2Key = ValueKey<String>('episode-tile:1:/QuarkTV/永久收藏/长夜行/S01E02.mkv');
    const s2e1Key = ValueKey<String>('episode-tile:2:/QuarkTV/永久收藏/长夜行/S02E01.mkv');
    const s2e2Key = ValueKey<String>('episode-tile:2:/QuarkTV/永久收藏/长夜行/S02E02.mkv');
    expect(find.byKey(s1e1Key), findsOneWidget);
    expect(find.byKey(s1e2Key), findsOneWidget);
    expect(find.text('初雪'), findsNothing);
    expect(find.text('S01E01.mkv'), findsNothing);

    // 悬停 Tooltip 包含集号、状态、文件大小与文件名
    final ep1Tooltip = tester.widget<Tooltip>(
      find.descendant(
        of: find.byKey(s1e1Key),
        matching: find.byType(Tooltip),
      ),
    );
    expect(ep1Tooltip.message, contains('第 1 集'));
    expect(ep1Tooltip.message, contains('已看完'));
    expect(ep1Tooltip.message, contains('S01E01.mkv'));

    final ep2Tooltip = tester.widget<Tooltip>(
      find.descendant(
        of: find.byKey(s1e2Key),
        matching: find.byType(Tooltip),
      ),
    );
    expect(ep2Tooltip.message, contains('第 2 集'));
    expect(ep2Tooltip.message, contains('剩余 20 分钟'));
    expect(ep2Tooltip.message, contains('S01E02.mkv'));

    await tester.tap(find.text('本地收藏'));
    await tester.pump();
    expect(favToggled, isTrue);

    // 切换分季
    await tester.tap(find.text('第 2 季'));
    await tester.pump();
    expect(find.byKey(s2e1Key), findsOneWidget);
    expect(find.byKey(s2e2Key), findsOneWidget);

    // 切换倒序后，第 2 集应排在第 1 集之前
    await tester.tap(find.byKey(const ValueKey<String>('episode-sort-toggle')));
    await tester.pump();
    final pos2 = tester.getTopLeft(find.byKey(s2e2Key));
    final pos1 = tester.getTopLeft(find.byKey(s2e1Key));
    expect(pos2.dx, lessThan(pos1.dx));

    // 点击任意一集仍传入完整自然正序 season
    await tester.tap(find.byKey(s2e1Key));
    await tester.pump();
    expect(playedSeason?.seasonNumber, 2);
    expect(playedEpisode?.episodeNumber, 1);
    expect(playedSeason?.episodes.map((e) => e.episodeNumber).toList(), [1, 2]);

    // 切换回精简列表视图可查看集名与文件名
    await tester.tap(find.byKey(const ValueKey<String>('episode-view-toggle')));
    await tester.pump();
    expect(find.text('重逢'), findsOneWidget);
    expect(find.text('S02E01.mkv'), findsOneWidget);

    // 长剧（73 集）自动分段 + 自动定位续播集所在分段（第 42 集 → 31-60）
    final longEpisodes = List<CatalogEpisode>.generate(
      73,
      (i) => CatalogEpisode(
        episodeNumber: i + 1,
        title: '第 ${i + 1} 集',
        filePath: '/QuarkTV/Anime/Long/EP${(i + 1).toString().padLeft(2, '0')}.mkv',
        fileName: 'EP${(i + 1).toString().padLeft(2, '0')}.mkv',
        sizeBytes: 1200000000,
      ),
    );
    final longAnime = CatalogItem(
      id: 'anime-long',
      mediaType: 'anime',
      title: '长篇冒险谭',
      seasons: [
        CatalogSeason(
          seasonNumber: 1,
          name: '第 1 季',
          episodes: longEpisodes,
        ),
      ],
    );

    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.light),
        home: Scaffold(
          body: MediaDetailPage(
            item: longAnime,
            catalog: RwCatalog(items: [longAnime]),
            progressMap: const {
              '/QuarkTV/Anime/Long/EP42.mkv': PlaybackProgress(
                filePath: '/QuarkTV/Anime/Long/EP42.mkv',
                positionMs: 300000,
                durationMs: 1440000,
                updatedAtEpochMs: 99999,
              ),
            },
            favorites: const [],
            onBack: () {},
            onToggleFavorite: () {},
            onPlayMovie: () {},
            onPlayEpisode: (s, e) {
              playedSeason = s;
              playedEpisode = e;
            },
          ),
        ),
      ),
    );
    await tester.pump();

    // 单季显示「共 73 集」与 3 个分段胶囊（头图元信息与选集顶栏各一处）
    expect(find.text('共 73 集'), findsWidgets);
    expect(
      find.descendant(
        of: find.byType(RwPillBadge),
        matching: find.text('共 73 集'),
      ),
      findsOneWidget,
    );
    expect(find.byKey(const ValueKey<String>('episode-segment:0:1-30')), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('episode-segment:1:31-60')), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('episode-segment:2:61-73')), findsOneWidget);
    // 自动定位到第 42 集所在的 31-60 段
    const ep1Key = ValueKey<String>('episode-tile:1:/QuarkTV/Anime/Long/EP01.mkv');
    const ep42Key = ValueKey<String>('episode-tile:1:/QuarkTV/Anime/Long/EP42.mkv');
    const ep72Key = ValueKey<String>('episode-tile:1:/QuarkTV/Anime/Long/EP72.mkv');
    const ep73Key = ValueKey<String>('episode-tile:1:/QuarkTV/Anime/Long/EP73.mkv');
    expect(find.byKey(ep42Key), findsOneWidget);
    expect(find.byKey(ep1Key), findsNothing);

    // 切换至 61-73 段并点击第 73 集起播
    await tester.tap(find.byKey(const ValueKey<String>('episode-segment:2:61-73')));
    await tester.pump();
    expect(find.byKey(ep73Key), findsOneWidget);
    await tester.tap(find.byKey(ep73Key));
    await tester.pump();
    expect(playedEpisode?.episodeNumber, 73);
    expect(playedSeason?.episodes.length, 73);

    // 切换倒序后直接展示最新段 61-73 且 73 排在 72 前
    await tester.tap(find.byKey(const ValueKey<String>('episode-segment:0:1-30')));
    await tester.pump();
    await tester.tap(find.byKey(const ValueKey<String>('episode-sort-toggle')));
    await tester.pump();
    final ep73Pos = tester.getTopLeft(find.byKey(ep73Key));
    final ep72Pos = tester.getTopLeft(find.byKey(ep72Key));
    expect(ep73Pos.dx, lessThan(ep72Pos.dx));
  });

  test(
      'PosterCache caps concurrency at 5, sends Chrome UA, retries transient 503, and caches 20 images',
      () async {
    await HttpOverrides.runWithHttpOverrides(() async {
      final tempDir = await Directory.systemTemp.createTemp('rw_poster_q_');
      final server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
      PosterCache.setCacheDirForTest(tempDir);
      try {
        // 合法 1x1 PNG 字节
        final validImgBytes = base64Decode(
          'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==',
        );
        final failOncePaths = {'/p/0.jpg', '/p/5.jpg', '/p/11.jpg'};
        final attempts = <String, int>{};
        final seenUserAgents = <String?>{};
        var inFlight = 0;
        var peakInFlight = 0;

        server.listen((req) async {
          inFlight++;
          if (inFlight > peakInFlight) peakInFlight = inFlight;
          seenUserAgents.add(req.headers.value(HttpHeaders.userAgentHeader));
          try {
            final p = req.uri.path;
            final count = (attempts[p] ?? 0) + 1;
            attempts[p] = count;
            await Future<void>.delayed(const Duration(milliseconds: 25));
            if (failOncePaths.contains(p) && count == 1) {
              req.response.statusCode = HttpStatus.serviceUnavailable;
              await req.response.close();
              return;
            }
            req.response.headers.contentType = ContentType('image', 'png');
            req.response.add(validImgBytes);
            await req.response.close();
          } finally {
            inFlight--;
          }
        });

        final baseUrl = 'http://127.0.0.1:${server.port}';
        final urls = List<String>.generate(20, (i) => '$baseUrl/p/$i.jpg');
        final results = await Future.wait(
          urls.map((u) => PosterCache.getOrFetch(u)),
        );

        expect(results.whereType<File>().length, 20);
        for (final f in results) {
          expect(f, isNotNull);
          expect(f!.existsSync(), isTrue);
          expect(f.lengthSync(), validImgBytes.length);
        }
        // 严格受有界并发信号量限制，不会 20 张同时打满
        expect(peakInFlight, lessThanOrEqualTo(PosterCache.maxConcurrentDownloads));
        expect(peakInFlight, greaterThan(1));
        // 显式携带桌面浏览器 UA
        expect(seenUserAgents, {PosterCache.browserUserAgent});
        // 首次 503 失败的 3 张自动静默重试并全部成功
        for (final p in failOncePaths) {
          expect(attempts[p], 2);
        }
        // 同步缓存索引命中
        expect(PosterCache.resolveCachedSync(urls.first), isNotNull);
        // 目录中不应残留 .tmp 文件
        final leftovers = tempDir
            .listSync()
            .where((e) => e.path.endsWith('.tmp'))
            .toList();
        expect(leftovers, isEmpty);
      } finally {
        PosterCache.setCacheDirForTest(null);
        await server.close(force: true);
        if (await tempDir.exists()) {
          await tempDir.delete(recursive: true);
        }
      }
    }, _RealHttpOverrides());
  });

  testWidgets(
      'RwCachedImage isolates stale responses across didUpdateWidget URL switch',
      (tester) async {
    await HttpOverrides.runWithHttpOverrides(() async {
      final tempDir = await tester.runAsync(
        () => Directory.systemTemp.createTemp('rw_poster_sw_'),
      );
      final server = await tester.runAsync(
        () => HttpServer.bind(InternetAddress.loopbackIPv4, 0),
      );
      PosterCache.setCacheDirForTest(tempDir);
      try {
        final pngA = base64Decode(
          'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==',
        );
        final pngB = base64Decode(
          'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==',
        );

        final slowGate = Completer<void>();
        server!.listen((req) async {
          if (req.uri.path == '/slow.jpg') {
            await slowGate.future;
            req.response.headers.contentType = ContentType('image', 'png');
            req.response.add(pngA);
            await req.response.close();
          } else {
            req.response.headers.contentType = ContentType('image', 'png');
            req.response.add(pngB);
            await req.response.close();
          }
        });

        final baseUrl = 'http://127.0.0.1:${server.port}';
        final slowUrl = '$baseUrl/slow.jpg';
        final fastUrl = '$baseUrl/fast.jpg';
        final expectedFastPath =
            '${tempDir!.path}${Platform.pathSeparator}${PosterCache.cacheFileName(fastUrl)}';

        var currentUrl = slowUrl;
        late StateSetter outerSetState;
        await tester.pumpWidget(
          MaterialApp(
            theme: buildRwTheme(RwThemeTokens.dark),
            home: StatefulBuilder(
              builder: (_, setState) {
                outerSetState = setState;
                return Scaffold(
                  body: SizedBox(
                    width: 120,
                    height: 180,
                    child: RwCachedImage(url: currentUrl),
                  ),
                );
              },
            ),
          ),
        );

        // 立刻切到 fastUrl，此时 slowUrl 仍被 slowGate 阻塞在飞
        outerSetState(() => currentUrl = fastUrl);
        await tester.pump();
        for (var i = 0; i < 40; i++) {
          if (PosterCache.resolveCachedSync(fastUrl) != null) break;
          await tester.runAsync(
            () => Future<void>.delayed(const Duration(milliseconds: 25)),
          );
          await tester.pump();
        }
        expect(PosterCache.resolveCachedSync(fastUrl), isNotNull);

        // 释放晚归的 slowUrl 并等待其完成，确保不会覆盖 fastUrl
        if (!slowGate.isCompleted) slowGate.complete();
        for (var i = 0; i < 40; i++) {
          if (PosterCache.resolveCachedSync(slowUrl) != null) break;
          await tester.runAsync(
            () => Future<void>.delayed(const Duration(milliseconds: 25)),
          );
          await tester.pump();
        }
        await tester.runAsync(
          () => Future<void>.delayed(const Duration(milliseconds: 50)),
        );
        await tester.pump();
        expect(PosterCache.resolveCachedSync(slowUrl), isNotNull);

        final imgWidget = tester.widget<Image>(find.byType(Image));
        final fileProvider = imgWidget.image as FileImage;
        expect(fileProvider.file.path, expectedFastPath);
      } finally {
        PosterCache.setCacheDirForTest(null);
        await tester.runAsync(() async {
          await server?.close(force: true);
          if (tempDir != null && await tempDir.exists()) {
            await tempDir.delete(recursive: true);
          }
        });
      }
    }, _RealHttpOverrides());
  });

  testWidgets(
      'LibraryWallPage pins sticky bar with single filtered item without bouncing back',
      (tester) async {
    tester.view.physicalSize = const Size(1440, 960);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
    });

    final catalog = RwCatalog(
      items: [
        for (var i = 0; i < 10; i++)
          CatalogItem(
            id: 'm$i',
            mediaType: 'movie',
            title: '影片 $i',
            year: 2026,
            rating: 8.5,
            genres: i == 0 ? const ['爱情'] : const ['剧情', '科幻'],
            filePath: '/Movies/m$i.mkv',
          ),
      ],
    );

    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.dark),
        home: Scaffold(
          body: LibraryWallPage(
            mediaType: 'movie',
            catalog: catalog,
            progressMap: const {
              '/Movies/m0.mkv': PlaybackProgress(
                filePath: '/Movies/m0.mkv',
                positionMs: 1200000,
                durationMs: 3600000,
                updatedAtEpochMs: 1000,
              ),
            },
            hasConnection: true,
            onOpenDetail: (_) {},
            onQuickPlay: (_) {},
            onGoFiles: () {},
            onGoSettings: () {},
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();

    // 验证 Hero 背景图使用顶部人脸友好构图对齐
    final heroImg = tester.widget<RwCachedImage>(
      find.byKey(const ValueKey<String>('hero-img:m0')),
    );
    expect(heroImg.alignment, const Alignment(0, -0.35));

    final scrollCtrl =
        tester.widget<CustomScrollView>(find.byType(CustomScrollView)).controller!;
    expect(scrollCtrl.offset, 0.0);

    // 点击前先测量 Hero 实际高度
    final heroBox = tester.renderObject<RenderBox>(
      find.byKey(const ValueKey<String>('hero:m0')),
    );
    final expectedOffset = heroBox.size.height + RwSpacing.sm + RwSpacing.md;

    // 点击仅包含 1 部影片的「爱情」分类
    await tester.tap(find.text('爱情'));
    await tester.pumpAndSettle();

    // 精确滚到 Hero 下沿吸顶位置且绝不弹回 0
    expect(
      find.byKey(const ValueKey<String>('hero:m0'), skipOffstage: false),
      findsOneWidget,
    );
    expect(find.byKey(const ValueKey<String>('poster:m0')), findsOneWidget);
    expect(scrollCtrl.offset, closeTo(expectedOffset, 1.0));
    expect(scrollCtrl.offset, greaterThan(300));

    // 向上滚轮/下滑手势可丝滑滚回顶部露出 Hero Banner
    await tester.drag(find.byType(CustomScrollView), const Offset(0, 600));
    await tester.pumpAndSettle();
    expect(scrollCtrl.offset, 0.0);
    expect(find.text('继续播放'), findsOneWidget);
  });

  test(
      'PosterCache.prefetchUrls caps concurrency at 2, defers to foreground, and skips cached/queued URLs',
      () async {
    await HttpOverrides.runWithHttpOverrides(() async {
      final tempDir = await Directory.systemTemp.createTemp('rw_poster_pre_');
      final server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
      PosterCache.setCacheDirForTest(tempDir);
      try {
        final validImgBytes = base64Decode(
          'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==',
        );
        final fgGate = Completer<void>();
        final prefetchStartedWhileFgActive = <String>[];
        var fgActive = false;
        var prefetchInFlight = 0;
        var peakPrefetchInFlight = 0;
        final requestCounts = <String, int>{};

        server.listen((req) async {
          final path = req.uri.path;
          requestCounts[path] = (requestCounts[path] ?? 0) + 1;
          if (path.startsWith('/fg/')) {
            fgActive = true;
            try {
              await fgGate.future;
              req.response.headers.contentType = ContentType('image', 'png');
              req.response.add(validImgBytes);
              await req.response.close();
            } finally {
              fgActive = false;
            }
            return;
          }
          if (fgActive) prefetchStartedWhileFgActive.add(path);
          prefetchInFlight++;
          if (prefetchInFlight > peakPrefetchInFlight) {
            peakPrefetchInFlight = prefetchInFlight;
          }
          try {
            await Future<void>.delayed(const Duration(milliseconds: 30));
            req.response.headers.contentType = ContentType('image', 'png');
            req.response.add(validImgBytes);
            await req.response.close();
          } finally {
            prefetchInFlight--;
          }
        });

        final baseUrl = 'http://127.0.0.1:${server.port}';
        final fgUrl = '$baseUrl/fg/poster.jpg';
        final preUrls = List<String>.generate(5, (i) => '$baseUrl/bd/$i.jpg');

        // 先发起一个阻塞中的前台高优请求
        final fgFuture = PosterCache.getOrFetch(fgUrl);
        await Future<void>.delayed(const Duration(milliseconds: 25));

        // 此时触发低优预取（包含重复 URL），应等待前台请求结束
        PosterCache.prefetchUrls([...preUrls, preUrls.first]);
        PosterCache.prefetchUrls([preUrls.last], prioritize: true);
        await Future<void>.delayed(const Duration(milliseconds: 60));
        expect(prefetchStartedWhileFgActive, isEmpty);

        // 放行前台请求后，低优预取启动且最多 2 路并发
        fgGate.complete();
        expect(await fgFuture, isNotNull);

        for (var i = 0; i < 60; i++) {
          final doneAll = preUrls
              .every((u) => PosterCache.resolveCachedSync(u) != null);
          if (doneAll) break;
          await Future<void>.delayed(const Duration(milliseconds: 25));
        }

        for (final u in preUrls) {
          expect(PosterCache.resolveCachedSync(u), isNotNull);
        }
        expect(peakPrefetchInFlight, lessThanOrEqualTo(PosterCache.maxPrefetchConcurrency));
        expect(prefetchStartedWhileFgActive, isEmpty);
        for (var i = 0; i < preUrls.length; i++) {
          expect(requestCounts['/bd/$i.jpg'], 1);
        }

        // 再次预取已缓存 URL，应直接跳过不发新请求
        PosterCache.prefetchUrls(preUrls);
        await Future<void>.delayed(const Duration(milliseconds: 30));
        for (var i = 0; i < preUrls.length; i++) {
          expect(requestCounts['/bd/$i.jpg'], 1);
        }
      } finally {
        PosterCache.setCacheDirForTest(null);
        await server.close(force: true);
        if (await tempDir.exists()) {
          await tempDir.delete(recursive: true);
        }
      }
    }, _RealHttpOverrides());
  });

  testWidgets(
      'Hero Banner and MediaDetailPage use cinema dark stage in light mode and blur poster fallback',
      (tester) async {
    await tester.runAsync(() async {
      final tempDir = await Directory.systemTemp.createTemp('rw_detail_blur_');
      PosterCache.setCacheDirForTest(tempDir);
      try {
        tester.view.physicalSize = const Size(1440, 960);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
        });

        const item = CatalogItem(
          id: 'm-cinema',
          mediaType: 'movie',
          title: '深海回响',
          originalTitle: 'Echoes',
          year: 2026,
          rating: 9.0,
          region: '欧美',
          genres: ['科幻'],
          overview: '浅色主题下也保持左暗右明原色影院舞台。',
          poster: 'https://example.invalid/poster.jpg',
          backdrop: 'https://example.invalid/backdrop.jpg',
          filePath: '/Movies/echoes.mkv',
        );

        await tester.pumpWidget(
          MaterialApp(
            theme: buildRwTheme(RwThemeTokens.light),
            home: Scaffold(
              body: LibraryWallPage(
                mediaType: 'movie',
                catalog: const RwCatalog(items: [item]),
                progressMap: const {},
                hasConnection: true,
                onOpenDetail: (_) {},
                onQuickPlay: (_) {},
                onGoFiles: () {},
                onGoSettings: () {},
              ),
            ),
          ),
        );
        await tester.pump();

        // 验证 Hero 卡片固定为 #12141E 深色影院底且右图占 70% 宽度
        final heroContainer = tester.widget<Container>(
          find
              .descendant(
                of: find.byKey(const ValueKey<String>('hero:m-cinema')),
                matching: find.byType(Container),
              )
              .first,
        );
        expect((heroContainer.decoration as BoxDecoration).color, const Color(0xFF12141E));
        final heroFraction = tester.widget<FractionallySizedBox>(
          find.descendant(
            of: find.byKey(const ValueKey<String>('hero:m-cinema')),
            matching: find.byType(FractionallySizedBox),
          ),
        );
        expect(heroFraction.widthFactor, 0.70);

        // 切到详情页验证模糊 poster 垫底图与 backdrop 0.3 顶部对齐
        await tester.pumpWidget(
          MaterialApp(
            theme: buildRwTheme(RwThemeTokens.light),
            home: Scaffold(
              body: MediaDetailPage(
                item: item,
                catalog: const RwCatalog(items: [item]),
                progressMap: const {},
                favorites: const [],
                onBack: () {},
                onToggleFavorite: () {},
                onPlayMovie: () {},
                onPlayEpisode: (_, __) {},
              ),
            ),
          ),
        );
        await tester.pump();

        expect(
          find.byKey(
            const ValueKey<String>(
              'detail-blur-poster:https://example.invalid/poster.jpg',
            ),
          ),
          findsOneWidget,
        );
        final detailBackdrop = tester.widget<RwCachedImage>(
          find.byKey(
            const ValueKey<String>(
              'detail-backdrop:https://example.invalid/backdrop.jpg',
            ),
          ),
        );
        expect(detailBackdrop.alignment, const Alignment(0, -0.3));
        expect(detailBackdrop.darkBackdrop, isTrue);
        expect(detailBackdrop.fadeInDuration, const Duration(milliseconds: 250));
      } finally {
        PosterCache.setCacheDirForTest(null);
        if (await tempDir.exists()) {
          await tempDir.delete(recursive: true);
        }
      }
    });
  });

  test('CatalogService.deriveSiblingCatalogUrl handles generic domains safely',
      () {
    // 3 段子域替换
    expect(
      CatalogService.deriveSiblingCatalogUrl('https://drive.example.com'),
      'https://catalog.example.com/rw_catalog.json',
    );
    expect(
      CatalogService.deriveSiblingCatalogUrl('https://pan.sample.org/dav/'),
      'https://catalog.sample.org/rw_catalog.json',
    );
    // 多级子域（4 段）仅替换首段
    expect(
      CatalogService.deriveSiblingCatalogUrl('https://a.b.example.com'),
      'https://catalog.b.example.com/rw_catalog.json',
    );
    // 保留非默认端口与大小写归一化
    expect(
      CatalogService.deriveSiblingCatalogUrl('HTTP://DRIVE.EXAMPLE.NET:8443/x'),
      'http://catalog.example.net:8443/rw_catalog.json',
    );
    // 2 段域名、localhost、IPv4、IPv6 与非法 URL 均跳过
    expect(CatalogService.deriveSiblingCatalogUrl('https://example.com'), isNull);
    expect(CatalogService.deriveSiblingCatalogUrl('http://localhost:5244'), isNull);
    expect(CatalogService.deriveSiblingCatalogUrl('http://app.localhost'), isNull);
    expect(CatalogService.deriveSiblingCatalogUrl('http://127.0.0.1:5244'), isNull);
    expect(CatalogService.deriveSiblingCatalogUrl('https://192.168.1.10'), isNull);
    expect(CatalogService.deriveSiblingCatalogUrl('http://[::1]:5244'), isNull);
    expect(CatalogService.deriveSiblingCatalogUrl('ftp://drive.example.com'), isNull);
    expect(CatalogService.deriveSiblingCatalogUrl(''), isNull);
    expect(CatalogService.deriveSiblingCatalogUrl('not-a-url'), isNull);

    // 确认 v1 载荷校验
    expect(
      CatalogService.isValidCatalogPayload({'version': 1, 'items': []}),
      isTrue,
    );
    expect(
      CatalogService.isValidCatalogPayload({'version': 2, 'items': []}),
      isFalse,
    );
    expect(
      CatalogService.isValidCatalogPayload({'items': []}),
      isFalse,
    );
    expect(
      CatalogService.isValidCatalogPayload({'version': 1, 'items': 'bad'}),
      isFalse,
    );
  });

  test(
      'CatalogService auto-discovers via well-known, sibling fallback, and root fallback',
      () async {
    await HttpOverrides.runWithHttpOverrides(() async {
      final tempDir = await Directory.systemTemp.createTemp('rw_autodisc_');
      final server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
      try {
        var scenario = 'well_known_hit';
        var loginCount = 0;
        final authLog = <String>[];

        server.listen((req) async {
          final path = req.uri.path;
          final auth = req.headers.value(HttpHeaders.authorizationHeader) ?? '';
          if (path == '/api/auth/login') {
            loginCount++;
            req.response.headers.contentType = ContentType.json;
            req.response.write(jsonEncode({
              'code': 200,
              'message': 'success',
              'data': {'token': 'auto-jwt-$loginCount'},
            }));
            await req.response.close();
            return;
          }

          if (path == '/.well-known/rw-player.json') {
            authLog.add('well-known:$auth');
            if (scenario == 'well_known_hit') {
              if (auth == 'Bearer stale-jwt') {
                req.response.statusCode = HttpStatus.unauthorized;
                await req.response.close();
                return;
              }
              req.response.headers.contentType = ContentType.json;
              req.response.write(jsonEncode({
                'catalog_url': 'http://127.0.0.1:${server.port}/wk/rw_catalog.json',
              }));
              await req.response.close();
              return;
            }
            if (scenario == 'well_known_bad_json') {
              req.response.headers.contentType = ContentType.text;
              req.response.write('{invalid json');
              await req.response.close();
              return;
            }
            req.response.statusCode = HttpStatus.notFound;
            await req.response.close();
            return;
          }

          if (path == '/wk/rw_catalog.json') {
            authLog.add('wk:$auth');
            req.response.headers.contentType = ContentType.json;
            req.response.write(jsonEncode({
              'version': 1,
              'image_base_url': '/images/',
              'items': [
                {
                  'id': 'wk-1',
                  'media_type': 'movie',
                  'title': '发现文件命中影片',
                  'file_path': '/Movies/wk1.mkv',
                },
              ],
            }));
            await req.response.close();
            return;
          }

          if (path == '/sibling/rw_catalog.json') {
            authLog.add('sibling:$auth');
            if (scenario == 'sibling_hit') {
              if (req.headers.value(HttpHeaders.ifNoneMatchHeader) == '"sib-1"') {
                req.response.statusCode = HttpStatus.notModified;
                await req.response.close();
                return;
              }
              req.response.headers.set(HttpHeaders.etagHeader, '"sib-1"');
              req.response.headers.contentType = ContentType.json;
              req.response.write(jsonEncode({
                'version': 1,
                'items': [
                  {
                    'id': 'sib-1',
                    'media_type': 'movie',
                    'title': '同主域推导命中影片',
                    'file_path': '/Movies/sib1.mkv',
                  },
                ],
              }));
              await req.response.close();
              return;
            }
            req.response.statusCode = HttpStatus.notFound;
            await req.response.close();
            return;
          }

          if (path == '/api/fs/get') {
            req.response.headers.contentType = ContentType.json;
            if (scenario == 'root_hit') {
              req.response.write(jsonEncode({
                'code': 200,
                'message': 'success',
                'data': {
                  'raw_url': 'http://127.0.0.1:${server.port}/raw/rw_catalog.json',
                },
              }));
            } else {
              req.response.write(jsonEncode({
                'code': 404,
                'message': 'object not found',
              }));
            }
            await req.response.close();
            return;
          }

          if (path == '/raw/rw_catalog.json') {
            req.response.headers.contentType = ContentType.json;
            req.response.write(jsonEncode({
              'version': 1,
              'items': [
                {
                  'id': 'root-1',
                  'media_type': 'movie',
                  'title': '根目录兜底命中影片',
                  'file_path': '/Movies/root1.mkv',
                },
              ],
            }));
            await req.response.close();
            return;
          }

          req.response.statusCode = HttpStatus.notFound;
          await req.response.close();
        });

        final baseUrl = 'http://127.0.0.1:${server.port}';
        final api = OpenListApiClient();
        final service = CatalogService(
          api: api,
          cacheDirOverride: tempDir,
          siblingUrlResolver: (_) => '$baseUrl/sibling/rw_catalog.json',
        );
        final refreshed = <String>[];
        try {
          // 场景 1：well-known 返回 401 -> 自动重登刷新 JWT -> 解析 catalog_url 并命中
          final conn = OpenListSource(
            mode: SourceMode.openlistApi,
            baseUrl: baseUrl,
            token: 'stale-jwt',
            username: 'tv',
            password: 'secret',
          );
          final resWk = await service.refresh(
            connection: conn,
            onTokenRefreshed: (t) async => refreshed.add(t),
          );
          expect(resWk.ok, isTrue);
          expect(resWk.sourceKind, CatalogSourceKind.autoDiscovered);
          expect(resWk.catalogUrl, '$baseUrl/wk/rw_catalog.json');
          expect(resWk.catalog.catalogUri?.toString(), '$baseUrl/wk/rw_catalog.json');
          expect(resWk.catalog.items.single.title, '发现文件命中影片');
          expect(loginCount, 1);
          expect(refreshed, ['auto-jwt-1']);
          expect(authLog, [
            'well-known:Bearer stale-jwt',
            'well-known:Bearer auto-jwt-1',
            'wk:Bearer auto-jwt-1',
          ]);

          // 场景 2：well-known 非法 JSON -> 自动降级到同主域推导并支持 ETag 304
          scenario = 'sibling_hit';
          final resSib1 = await service.refresh(
            connection: conn.copyWith(token: 'auto-jwt-1'),
          );
          expect(resSib1.ok, isTrue);
          expect(resSib1.sourceKind, CatalogSourceKind.autoDiscovered);
          expect(resSib1.catalogUrl, '$baseUrl/sibling/rw_catalog.json');
          expect(resSib1.catalog.items.single.title, '同主域推导命中影片');

          final resSib304 = await service.refresh(
            connection: conn.copyWith(token: 'auto-jwt-1'),
          );
          expect(resSib304.ok, isTrue);
          expect(resSib304.notModified, isTrue);
          expect(resSib304.sourceKind, CatalogSourceKind.autoDiscovered);
          expect(resSib304.catalogUrl, '$baseUrl/sibling/rw_catalog.json');
          expect(resSib304.catalog.items.single.title, '同主域推导命中影片');

          // 场景 3：前两步均未命中 -> 静默兜底 OpenList 根目录 /rw_catalog.json
          scenario = 'root_hit';
          final resRoot = await service.refresh(
            connection: conn.copyWith(token: 'auto-jwt-1'),
          );
          expect(resRoot.ok, isTrue);
          expect(resRoot.sourceKind, CatalogSourceKind.openlistRoot);
          expect(resRoot.catalog.items.single.title, '根目录兜底命中影片');

          // 场景 4：三步全未命中 -> 静默返回 silentNotFound
          scenario = 'all_miss';
          final resMiss = await service.refresh(
            connection: conn.copyWith(token: 'auto-jwt-1'),
          );
          expect(resMiss.ok, isTrue);
          expect(resMiss.silentNotFound, isTrue);
          expect(resMiss.sourceKind, CatalogSourceKind.openlistRoot);
        } finally {
          service.dispose();
          api.dispose();
        }
      } finally {
        await server.close(force: true);
        if (await tempDir.exists()) {
          await tempDir.delete(recursive: true);
        }
      }
    }, _RealHttpOverrides());
  });

  testWidgets(
      'SettingsPage shows minimal 3-field login card and collapsed advanced panel',
      (tester) async {
    tester.view.physicalSize = const Size(1440, 960);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
    });

    final api = OpenListApiClient();
    addTearDown(api.dispose);

    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.dark),
        home: Scaffold(
          body: SettingsPage(
            isLightTheme: false,
            onToggleTheme: (_) {},
            onShowMiniProgressChanged: (_) {},
            onPreferredSubtitleLangChanged: (_) {},
            onAutoPlayNextEpisodeChanged: (_) {},
            connection: const OpenListSource(
              mode: SourceMode.openlistApi,
              baseUrl: 'https://drive.example.com',
              username: 'demo',
              password: 'pw',
            ),
            catalogItemCount: 43,
            catalogSourceKind: CatalogSourceKind.autoDiscovered,
            musicRootPath: '/音乐',
            api: api,
            proxy: null,
            onConnectionChanged: (_) async {},
          ),
        ),
      ),
    );
    await tester.pump();

    // 顶部右上角状态胶囊汇总连接与海报墙数量
    expect(find.text('已连接 · 海报墙 43 部'), findsOneWidget);
    // 明面保留 3 个核心输入框与 1 个主按钮
    expect(find.byKey(const ValueKey<String>('openlist-url-field')), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('openlist-user-field')), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('openlist-pass-field')), findsOneWidget);
    expect(find.text('登录并保存'), findsOneWidget);
    expect(find.text('离线导入/导出'), findsOneWidget);
    expect(find.text('清除配置'), findsOneWidget);
    // 移除原本平铺的海报墙大卡片、重复端口徽标与静态说明卡
    expect(find.text('海报墙索引（可选）'), findsNothing);
    expect(find.text('测试并同步索引'), findsNothing);
    expect(find.text('视频播放内核'), findsNothing);
    expect(find.text('隐私与本地存储'), findsNothing);
    expect(find.text('本地分片代理内核 (core-proxy)'), findsNothing);
    // 音乐根目录与缓存控件已迁出连接卡片至「存储与数据」
    expect(find.byKey(const ValueKey<String>('settings-music-root-field')), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('settings-music-cache-limit-dropdown')), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('settings-clear-caches-button')), findsOneWidget);
    // 3 个新增必要播放项可见
    expect(find.byKey(const ValueKey<String>('settings-audio-lang-dropdown')), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('settings-subtitle-scale-dropdown')), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('settings-hwdec-dropdown')), findsOneWidget);
    // 默认折叠的高级设置面板（仅保留连接与海报墙高级项）
    expect(find.text('高级设置'), findsOneWidget);
    expect(find.text('连接高级项').hitTestable(), findsNothing);

    // 展开后仅可见连接与海报墙两类高级项
    await tester.tap(find.byKey(const ValueKey<String>('advanced-settings-toggle')));
    await tester.pumpAndSettle();
    expect(find.text('连接高级项'), findsOneWidget);
    expect(find.text('海报墙高级项'), findsOneWidget);
    expect(find.text('音乐库高级项'), findsNothing);
    expect(find.text('手动同步'), findsOneWidget);
    expect(find.text('保存高级设置'), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('advanced-catalog-url-field')), findsOneWidget);
  });

  test('CatalogItem parses series_status, total_episodes, and episode_badge with safe fallbacks',
      () {
    final parsed = RwCatalog.fromJson({
      'version': 1,
      'items': [
        {
          'id': 's-ongoing',
          'media_type': 'series',
          'title': '连载剧',
          'series_status': 'ongoing',
          'total_episodes': 24,
          'episode_badge': '更至 1 集',
          'seasons': [
            {
              'season_number': 1,
              'episodes': [
                {'episode_number': 1, 'file_path': '/TV/s1/E01.mkv'},
              ],
            },
          ],
        },
        {
          'id': 's-filling',
          'media_type': 'series',
          'title': '补齐剧',
          'series_status': 'FILLING',
          'total_episodes': 20,
          'episode_badge': '已收 1/20 集',
          'seasons': [
            {
              'season_number': 1,
              'episodes': [
                {'episode_number': 1, 'file_path': '/TV/s2/E01.mkv'},
              ],
            },
          ],
        },
        {
          'id': 's-completed',
          'media_type': 'series',
          'title': '完结剧',
          'series_status': 'completed',
          'episode_badge': '全 24 集',
          'seasons': [
            {
              'season_number': 1,
              'episodes': [
                {'episode_number': 1, 'file_path': '/TV/s3/E01.mkv'},
              ],
            },
          ],
        },
        {
          'id': 's-legacy',
          'media_type': 'series',
          'title': '旧格式剧',
          'series_status': 'unknown_status',
          'total_episodes': 0,
          'episode_badge': '   ',
          'seasons': [
            {
              'season_number': 1,
              'episodes': [
                {'episode_number': 1, 'file_path': '/TV/s4/E01.mkv'},
                {'episode_number': 2, 'file_path': '/TV/s4/E02.mkv'},
              ],
            },
          ],
        },
      ],
    });

    final ongoing = parsed.items[0];
    expect(ongoing.seriesStatus, 'ongoing');
    expect(ongoing.seriesStatusLabel, '连载中');
    expect(ongoing.remoteTotalEpisodes, 24);
    expect(ongoing.episodeBadge, '更至 1 集');
    expect(ongoing.posterEpisodeBadgeLabel, '更至 1 集');
    expect(ongoing.detailEpisodeCountLabel, '更至 1 / 24 集');

    final filling = parsed.items[1];
    expect(filling.seriesStatus, 'filling');
    expect(filling.seriesStatusLabel, '补齐中');
    expect(filling.posterEpisodeBadgeLabel, '已收 1/20 集');
    expect(filling.detailEpisodeCountLabel, '已收 1/20 集');

    final completed = parsed.items[2];
    expect(completed.seriesStatus, 'completed');
    expect(completed.seriesStatusLabel, '已完结');
    expect(completed.posterEpisodeBadgeLabel, '全 24 集');
    expect(completed.detailEpisodeCountLabel, '全 24 集');

    final legacy = parsed.items[3];
    expect(legacy.seriesStatus, isNull);
    expect(legacy.seriesStatusLabel, isNull);
    expect(legacy.remoteTotalEpisodes, isNull);
    expect(legacy.episodeBadge, isNull);
    expect(legacy.posterEpisodeBadgeLabel, '共 2 集');
    expect(legacy.detailEpisodeCountLabel, '共 2 集');
  });

  testWidgets('LibraryWallPage displays series status badges and episode_badge with fallback',
      (tester) async {
    tester.view.physicalSize = const Size(1440, 960);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
    });

    const ep1 = CatalogEpisode(
      episodeNumber: 1,
      title: '第 1 集',
      filePath: '/TV/a/E01.mkv',
      fileName: 'E01.mkv',
    );
    const catalog = RwCatalog(
      items: [
        CatalogItem(
          id: 's-ongoing',
          mediaType: 'series',
          title: '连载中剧集',
          genres: ['剧情'],
          seriesStatus: 'ongoing',
          remoteTotalEpisodes: 24,
          episodeBadge: '更至 1 集',
          seasons: [CatalogSeason(seasonNumber: 1, name: '第 1 季', episodes: [ep1])],
        ),
        CatalogItem(
          id: 's-filling',
          mediaType: 'series',
          title: '补齐中剧集',
          genres: ['悬疑'],
          seriesStatus: 'filling',
          episodeBadge: '已收 1/12 集',
          seasons: [
            CatalogSeason(
              seasonNumber: 1,
              name: '第 1 季',
              episodes: [
                CatalogEpisode(
                  episodeNumber: 1,
                  title: '第 1 集',
                  filePath: '/TV/b/E01.mkv',
                  fileName: 'E01.mkv',
                ),
              ],
            ),
          ],
        ),
        CatalogItem(
          id: 's-completed',
          mediaType: 'series',
          title: '已完结剧集',
          genres: ['科幻'],
          seriesStatus: 'completed',
          episodeBadge: '全 24 集',
          seasons: [
            CatalogSeason(
              seasonNumber: 1,
              name: '第 1 季',
              episodes: [
                CatalogEpisode(
                  episodeNumber: 3,
                  title: '第 3 集',
                  filePath: '/TV/c/E03.mkv',
                  fileName: 'E03.mkv',
                ),
              ],
            ),
          ],
        ),
        CatalogItem(
          id: 's-legacy',
          mediaType: 'series',
          title: '旧数据剧集',
          genres: ['喜剧'],
          seasons: [
            CatalogSeason(
              seasonNumber: 1,
              name: '第 1 季',
              episodes: [
                CatalogEpisode(
                  episodeNumber: 1,
                  title: '第 1 集',
                  filePath: '/TV/d/E01.mkv',
                  fileName: 'E01.mkv',
                ),
              ],
            ),
          ],
        ),
      ],
    );

    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.dark),
        home: Scaffold(
          body: LibraryWallPage(
            mediaType: 'series',
            catalog: catalog,
            progressMap: const {
              '/TV/c/E03.mkv': PlaybackProgress(
                filePath: '/TV/c/E03.mkv',
                positionMs: 100,
                durationMs: 1000,
                updatedAtEpochMs: 1000,
              ),
            },
            hasConnection: true,
            onOpenDetail: (_) {},
            onQuickPlay: (_) {},
            onGoFiles: () {},
            onGoSettings: () {},
          ),
        ),
      ),
    );
    await tester.pump();

    // 左上角仅 ongoing 和 filling 显示，completed/null 不显示
    expect(find.text('连载中'), findsOneWidget);
    expect(find.text('补齐中'), findsOneWidget);
    expect(find.text('已完结'), findsNothing);

    // 左下角：已观看保留「已看至第 X 集」；未观看使用 episode_badge 或回退「共 X 集」
    expect(find.text('已看至第 3 集'), findsOneWidget);
    expect(find.text('更至 1 集'), findsOneWidget);
    expect(find.text('已收 1/12 集'), findsOneWidget);
    expect(find.text('共 1 集'), findsOneWidget);
  });

  testWidgets('MediaDetailPage renders series status pill and dynamic episode count labels',
      (tester) async {
    tester.view.physicalSize = const Size(1440, 1080);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
    });

    const ongoingSeries = CatalogItem(
      id: 'tv-ongoing',
      mediaType: 'series',
      title: '测试连载剧',
      year: 2026,
      rating: 8.8,
      region: '国产',
      genres: ['悬疑'],
      seriesStatus: 'ongoing',
      remoteTotalEpisodes: 24,
      episodeBadge: '更至 2 集',
      seasons: [
        CatalogSeason(
          seasonNumber: 1,
          name: '第 1 季',
          episodes: [
            CatalogEpisode(
              episodeNumber: 1,
              title: 'E1',
              filePath: '/TV/o/E01.mkv',
              fileName: 'E01.mkv',
            ),
            CatalogEpisode(
              episodeNumber: 2,
              title: 'E2',
              filePath: '/TV/o/E02.mkv',
              fileName: 'E02.mkv',
            ),
          ],
        ),
      ],
    );

    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.dark),
        home: Scaffold(
          body: MediaDetailPage(
            item: ongoingSeries,
            catalog: const RwCatalog(items: [ongoingSeries]),
            progressMap: const {},
            favorites: const [],
            onBack: () {},
            onToggleFavorite: () {},
            onPlayMovie: () {},
            onPlayEpisode: (_, _) {},
          ),
        ),
      ),
    );
    await tester.pump();

    expect(find.text('连载中'), findsOneWidget);
    // 副标题点隔行 + 单季「选集」旁胶囊均显示「更至 2 / 24 集」
    expect(find.textContaining('更至 2 / 24 集'), findsNWidgets(2));

    // 多季已完结剧：顶部显示「已完结」，副标题不重复拼接季数
    const multiSeasonCompleted = CatalogItem(
      id: 'tv-completed',
      mediaType: 'series',
      title: '多季完结剧',
      year: 2025,
      region: '欧美',
      seriesStatus: 'completed',
      episodeBadge: '全 2 集',
      seasons: [
        CatalogSeason(
          seasonNumber: 1,
          name: '第 1 季',
          episodes: [
            CatalogEpisode(
              episodeNumber: 1,
              title: 'S1E1',
              filePath: '/TV/m/S01E01.mkv',
              fileName: 'S01E01.mkv',
            ),
          ],
        ),
        CatalogSeason(
          seasonNumber: 2,
          name: '第 2 季',
          episodes: [
            CatalogEpisode(
              episodeNumber: 1,
              title: 'S2E1',
              filePath: '/TV/m/S02E01.mkv',
              fileName: 'S02E01.mkv',
            ),
          ],
        ),
      ],
    );

    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.dark),
        home: Scaffold(
          body: MediaDetailPage(
            item: multiSeasonCompleted,
            catalog: const RwCatalog(items: [multiSeasonCompleted]),
            progressMap: const {},
            favorites: const [],
            onBack: () {},
            onToggleFavorite: () {},
            onPlayMovie: () {},
            onPlayEpisode: (_, _) {},
          ),
        ),
      ),
    );
    await tester.pump();

    expect(find.text('已完结'), findsOneWidget);
    expect(find.text('欧美  ·  2 季 · 全 2 集'), findsOneWidget);
  });

  testWidgets('multi-season ongoing series renders season-episode labels and active season badge',
      (tester) async {
    tester.view.physicalSize = const Size(1440, 1080);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
    });

    final parsed = CatalogItem.tryFromJson({
      'id': 'tv-multi-ongoing',
      'media_type': 'series',
      'title': '多季连载剧',
      'region': '欧美',
      'genres': ['犯罪'],
      'series_status': 'ongoing',
      'total_episodes': 20,
      'episode_badge': '更至 4 集',
      'tmdb_season_counts': {'1': 2, '2': 10},
      'seasons': [
        {
          'season_number': 1,
          'name': '第 1 季',
          'episodes': [
            {
              'episode_number': 1,
              'title': 'S1E1',
              'file_path': '/TV/mo/S01E01.mkv',
              'file_name': 'S01E01.mkv',
            },
            {
              'episode_number': 2,
              'title': 'S1E2',
              'file_path': '/TV/mo/S01E02.mkv',
              'file_name': 'S01E02.mkv',
            },
          ],
        },
        {
          'season_number': 2,
          'name': '第 2 季',
          'episodes': [
            {
              'episode_number': 1,
              'title': 'S2E1',
              'file_path': '/TV/mo/S02E01.mkv',
              'file_name': 'S02E01.mkv',
            },
            {
              'episode_number': 2,
              'title': 'S2E2',
              'file_path': '/TV/mo/S02E02.mkv',
              'file_name': 'S02E02.mkv',
            },
          ],
        },
      ],
    })!;

    expect(parsed.tmdbSeasonCounts, {1: 2, 2: 10});
    expect(parsed.posterEpisodeBadgeLabel, '更至第 2 季第 2 集');
    expect(parsed.detailEpisodeCountLabel, '更至第 2 季第 2 / 10 集');

    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.dark),
        home: Scaffold(
          body: MediaDetailPage(
            item: parsed,
            catalog: RwCatalog(items: [parsed]),
            progressMap: const {},
            favorites: const [],
            onBack: () {},
            onToggleFavorite: () {},
            onPlayMovie: () {},
            onPlayEpisode: (_, _) {},
          ),
        ),
      ),
    );
    await tester.pump();

    expect(find.textContaining('2 季 · 更至第 2 季第 2 / 10 集'), findsOneWidget);
    // 默认选中第 1 季（已收齐 2/2）
    expect(
      find.descendant(
        of: find.byType(RwPillBadge),
        matching: find.text('共 2 集'),
      ),
      findsOneWidget,
    );

    // 切换到第 2 季（未齐 2/10）
    await tester.tap(find.text('第 2 季'));
    await tester.pump();
    expect(
      find.descendant(
        of: find.byType(RwPillBadge),
        matching: find.text('更至 2 / 10 集'),
      ),
      findsOneWidget,
    );
  });

  testWidgets(
      'supports single-file anime movie and ongoing anime series metadata decoupled from media_type',
      (tester) async {
    tester.view.physicalSize = const Size(1440, 960);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
    });

    final catalog = RwCatalog.fromJson({
      'version': 1,
      'items': [
        {
          'id': 'anime-movie-totoro',
          'media_type': 'anime',
          'title': '龙猫',
          'year': 1988,
          'rating': 9.2,
          'genres': ['动画', '奇幻'],
          'dir_path': '/动漫/龙猫 (1988)',
          'file_path': '/动漫/龙猫 (1988)/龙猫.mkv',
          'size_bytes': 5368709120,
          'seasons': [],
        },
        {
          'id': 'anime-tv-frieren',
          'media_type': 'anime',
          'title': '葬送的芙莉莲',
          'year': 2023,
          'rating': 9.1,
          'genres': ['奇幻', '冒险'],
          'dir_path': '/动漫/葬送的芙莉莲 (2023)',
          'file_path': null,
          'series_status': 'ongoing',
          'total_episodes': 28,
          'episode_badge': '更至 2 集',
          'tmdb_season_counts': {'1': 28},
          'seasons': [
            {
              'season_number': 1,
              'name': '第 1 季',
              'episodes': [
                {
                  'episode_number': 1,
                  'title': '第 1 集',
                  'file_path': '/动漫/葬送的芙莉莲 (2023)/S01E01.mkv',
                  'file_name': 'S01E01.mkv',
                },
                {
                  'episode_number': 2,
                  'title': '第 2 集',
                  'file_path': '/动漫/葬送的芙莉莲 (2023)/S01E02.mkv',
                  'file_name': 'S01E02.mkv',
                },
              ],
            },
          ],
        },
      ],
    });

    // 两者仍归属于 anime 分区
    expect(catalog.itemsForType('anime').length, 2);
    expect(catalog.itemsForType('movie'), isEmpty);

    final animeMovie =
        catalog.items.firstWhere((e) => e.id == 'anime-movie-totoro');
    expect(animeMovie.isSingleVideo, isTrue);
    expect(animeMovie.isMovie, isTrue);
    expect(animeMovie.isSeriesLike, isFalse);
    expect(animeMovie.favoritePath, '/动漫/龙猫 (1988)/龙猫.mkv');
    expect(animeMovie.favoriteIsDir, isFalse);

    // 收藏兼容：新 file_path 与旧独立 dir_path 均命中；根目录与其他路径不命中
    expect(
      animeMovie.matchesFavorite(const FavoriteEntry(
        path: '/动漫/龙猫 (1988)/龙猫.mkv',
        name: '龙猫',
        isDir: false,
        addedAtEpochMs: 1,
      )),
      isTrue,
    );
    expect(
      animeMovie.matchesFavorite(const FavoriteEntry(
        path: '/动漫/龙猫 (1988)',
        name: '龙猫',
        isDir: true,
        addedAtEpochMs: 1,
      )),
      isTrue,
    );
    expect(
      animeMovie.matchesFavorite(const FavoriteEntry(
        path: '/',
        name: '根目录',
        isDir: true,
        addedAtEpochMs: 1,
      )),
      isFalse,
    );

    // 续播进度兼容：旧协议按视频路径保存的进度可直接命中，且 episode 为 null
    const progressMap = {
      '/动漫/龙猫 (1988)/龙猫.mkv': PlaybackProgress(
        filePath: '/动漫/龙猫 (1988)/龙猫.mkv',
        positionMs: 1200000,
        durationMs: 5160000,
        updatedAtEpochMs: 9999,
      ),
    };
    final resume = RwCatalog.matchResumeForItem(animeMovie, progressMap);
    expect(resume, isNotNull);
    expect(resume!.episode, isNull);
    expect(RwCatalog.lastWatchedEpisodeNumber(animeMovie, progressMap), isNull);

    // 普通电影不兼容目录收藏，避免共享 /Movies 目录误判
    const regularMovie = CatalogItem(
      id: 'movie-shared',
      mediaType: 'movie',
      title: '沙丘',
      dirPath: '/QuarkTV/Movies',
      filePath: '/QuarkTV/Movies/Dune.mkv',
    );
    expect(
      regularMovie.matchesFavorite(const FavoriteEntry(
        path: '/QuarkTV/Movies',
        name: 'Movies',
        isDir: true,
        addedAtEpochMs: 1,
      )),
      isFalse,
    );

    // 动漫番剧保留剧集形态并解析状态/角标元数据
    final animeSeries =
        catalog.items.firstWhere((e) => e.id == 'anime-tv-frieren');
    expect(animeSeries.isSingleVideo, isFalse);
    expect(animeSeries.isMovie, isFalse);
    expect(animeSeries.isSeriesLike, isTrue);
    expect(animeSeries.seriesStatus, 'ongoing');
    expect(animeSeries.seriesStatusLabel, '连载中');
    expect(animeSeries.remoteTotalEpisodes, 28);
    expect(animeSeries.posterEpisodeBadgeLabel, '更至 2 集');
    expect(animeSeries.detailEpisodeCountLabel, '更至 2 / 28 集');
    expect(animeSeries.tmdbSeasonCounts, {1: 28});

    // 详情页渲染单文件动漫剧场版：无选集栏、有文件路径与体积、旧 dir_path 收藏识别为已收藏、动漫占位图标
    var playMovieCalled = 0;
    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.dark),
        home: Scaffold(
          body: MediaDetailPage(
            item: animeMovie,
            catalog: catalog,
            progressMap: progressMap,
            favorites: const [
              FavoriteEntry(
                path: '/动漫/龙猫 (1988)',
                name: '龙猫',
                isDir: true,
                addedAtEpochMs: 100,
              ),
            ],
            onBack: () {},
            onToggleFavorite: () {},
            onPlayMovie: () => playMovieCalled++,
            onPlayEpisode: (_, _) {},
          ),
        ),
      ),
    );
    await tester.pump();

    expect(find.text('选集'), findsNothing);
    expect(find.text('/动漫/龙猫 (1988)/龙猫.mkv'), findsOneWidget);
    expect(find.textContaining('5.0 GB'), findsWidgets);
    expect(find.text('继续观看'), findsOneWidget);
    expect(find.text('已收藏'), findsOneWidget);
    expect(find.byIcon(Icons.auto_awesome_outlined), findsWidgets);

    await tester.tap(find.text('继续观看'));
    await tester.pump();
    expect(playMovieCalled, 1);
  });
}
