import 'dart:io';
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:rw_player/core/catalog/catalog_service.dart';
import 'package:rw_player/core/music/music_tag_cache.dart';
import 'package:rw_player/core/network/openlist_api.dart';
import 'package:rw_player/models/catalog_models.dart';
import 'package:rw_player/models/source_config.dart';
import 'package:rw_player/ui/desktop/library/favorites_page.dart';
import 'package:rw_player/ui/desktop/settings/settings_page.dart';
import 'package:rw_player/ui/theme/rw_theme_tokens.dart';

RwCatalog _sampleCatalog() {
  return RwCatalog(
    version: 1,
    imageBaseUrl: '/images/',
    catalogUri: Uri.parse('https://catalog.example.com/rw_catalog.json'),
    items: const [
      CatalogItem(
        id: 'movie-dune',
        mediaType: 'movie',
        title: '沙丘2',
        originalTitle: 'Dune: Part Two',
        year: 2024,
        rating: 8.6,
        genres: ['科幻', '冒险'],
        qualityBadges: ['4K', 'DV'],
        dirPath: '/QuarkTV/Movies',
        filePath: '/QuarkTV/Movies/Dune.Part.Two.2024.2160p.mkv',
      ),
      CatalogItem(
        id: 'movie-oppie',
        mediaType: 'movie',
        title: '奥本海默',
        originalTitle: 'Oppenheimer',
        year: 2023,
        rating: 8.8,
        genres: ['剧情', '历史'],
        qualityBadges: ['4K'],
        dirPath: '/QuarkTV/Movies',
        filePath: '/QuarkTV/Movies/Oppenheimer.2023.mkv',
      ),
      CatalogItem(
        id: 'series-shogun',
        mediaType: 'series',
        title: '幕府将军',
        originalTitle: 'Shōgun',
        year: 2024,
        rating: 8.7,
        genres: ['剧情', '历史'],
        dirPath: '/QuarkTV/Series/Shogun (2024)',
        seasons: [
          CatalogSeason(
            seasonNumber: 1,
            name: '第 1 季',
            episodes: [
              CatalogEpisode(
                episodeNumber: 1,
                title: '第 1 集',
                filePath: '/QuarkTV/Series/Shogun (2024)/S01E01.mkv',
                fileName: 'S01E01.mkv',
              ),
              CatalogEpisode(
                episodeNumber: 2,
                title: '第 2 集',
                filePath: '/QuarkTV/Series/Shogun (2024)/S01E02.mkv',
                fileName: 'S01E02.mkv',
              ),
            ],
          ),
        ],
      ),
      CatalogItem(
        id: 'anime-frieren',
        mediaType: 'anime',
        title: '葬送的芙莉莲',
        originalTitle: 'Sousou no Frieren',
        year: 2023,
        rating: 9.2,
        genres: ['奇幻', '冒险'],
        dirPath: '/QuarkTV/Anime/Frieren',
        seasons: [
          CatalogSeason(
            seasonNumber: 1,
            name: '第 1 季',
            episodes: [
              CatalogEpisode(
                episodeNumber: 1,
                title: '冒险的终结',
                filePath: '/QuarkTV/Anime/Frieren/S01E01.mkv',
                fileName: 'S01E01.mkv',
              ),
            ],
          ),
        ],
      ),
    ],
  );
}

void main() {
  group('partitionFavoritesWithCatalog', () {
    test(
        'matches movie filePath, series dirPath, episode path with dedup and recency order',
        () {
      final catalog = _sampleCatalog();
      const favorites = [
        // 较早收藏的剧集目录
        FavoriteEntry(
          path: '\\QuarkTV\\Series\\Shogun (2024)\\',
          name: '幕府将军',
          isDir: true,
          addedAtEpochMs: 1000,
        ),
        // 未命中普通目录
        FavoriteEntry(
          path: '/QuarkTV/Docs',
          name: '资料目录',
          isDir: true,
          addedAtEpochMs: 1500,
        ),
        // 电影 filePath（带重复斜杠与旧前缀归一化）
        FavoriteEntry(
          path: 's1::/QuarkTV//Movies/Dune.Part.Two.2024.2160p.mkv',
          name: '沙丘2',
          isDir: false,
          addedAtEpochMs: 2000,
        ),
        // 较新收藏的同一部剧集的分集路径（应去重且把幕府将军排到最前）
        FavoriteEntry(
          path: '/QuarkTV/Series/Shogun (2024)/S01E02.mkv',
          name: 'S01E02.mkv',
          isDir: false,
          addedAtEpochMs: 3000,
        ),
        // 动漫分集路径
        FavoriteEntry(
          path: '/QuarkTV/Anime/Frieren/S01E01.mkv',
          name: '芙莉莲',
          isDir: false,
          addedAtEpochMs: 2500,
        ),
        // 未命中普通视频
        FavoriteEntry(
          path: '/QuarkTV/Random/clip.mp4',
          name: 'clip.mp4',
          isDir: false,
          addedAtEpochMs: 500,
        ),
      ];

      final res = partitionFavoritesWithCatalog(favorites, catalog);

      expect(
        res.media.map((e) => e.item.id).toList(),
        ['series-shogun', 'anime-frieren', 'movie-dune'],
      );
      // 保留的是最近收藏的那一条记录
      expect(
        res.media.first.favorite.path,
        '/QuarkTV/Series/Shogun (2024)/S01E02.mkv',
      );
      expect(
        res.files.map((e) => e.path).toList(),
        ['/QuarkTV/Docs', '/QuarkTV/Random/clip.mp4'],
      );
    });

    test('prioritizes exact filePath over shared dirPath and ignores root path',
        () {
      final catalog = _sampleCatalog();
      const favorites = [
        // 精准命中第二部电影（虽然与沙丘2共享 /QuarkTV/Movies 目录）
        FavoriteEntry(
          path: '/QuarkTV/Movies/Oppenheimer.2023.mkv',
          name: '奥本海默',
          isDir: false,
          addedAtEpochMs: 100,
        ),
        // 根目录收藏不应误命中任何条目
        FavoriteEntry(
          path: '/',
          name: '根目录',
          isDir: true,
          addedAtEpochMs: 200,
        ),
      ];

      final res = partitionFavoritesWithCatalog(favorites, catalog);
      expect(res.media.map((e) => e.item.id).toList(), ['movie-oppie']);
      expect(res.files.map((e) => e.path).toList(), ['/']);
    });
  });

  group('FavoritesPage poster wall interactions', () {
    testWidgets(
        'renders poster wall, opens detail on card tap, and unfavorites without penetrating',
        (tester) async {
      tester.view.physicalSize = const Size(1440, 960);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
      });

      final catalog = _sampleCatalog();
      final openedDetails = <CatalogItem>[];
      final openedFiles = <FavoriteEntry>[];
      final toggledFavs = <FavoriteEntry>[];

      await tester.pumpWidget(
        MaterialApp(
          theme: buildRwTheme(RwThemeTokens.dark),
          home: Scaffold(
            body: FavoritesPage(
              favorites: const [
                FavoriteEntry(
                  path: '/QuarkTV/Movies/Dune.Part.Two.2024.2160p.mkv',
                  name: '沙丘2',
                  isDir: false,
                  addedAtEpochMs: 2000,
                ),
                FavoriteEntry(
                  path: '/QuarkTV/Series/Shogun (2024)',
                  name: '幕府将军',
                  isDir: true,
                  addedAtEpochMs: 1500,
                ),
              ],
              catalog: catalog,
              progressMap: const {
                '/QuarkTV/Series/Shogun (2024)/S01E01.mkv': PlaybackProgress(
                  filePath: '/QuarkTV/Series/Shogun (2024)/S01E01.mkv',
                  positionMs: 1800000,
                  durationMs: 3600000,
                  updatedAtEpochMs: 5000,
                ),
              },
              onOpenDetail: openedDetails.add,
              onOpenFavorite: (f) async => openedFiles.add(f),
              onToggleFavorite: (f) async => toggledFavs.add(f),
              onGoFiles: () {},
            ),
          ),
        ),
      );
      await tester.pump();

      // 无未命中条目时隐藏「文件与目录」分组（筛选胶囊文案仍在顶部）
      expect(find.text('沙丘2'), findsOneWidget);
      expect(find.text('幕府将军'), findsOneWidget);
      expect(find.text('已看至第 1 集'), findsOneWidget);
      expect(find.text('4K'), findsOneWidget);
      expect(find.text('2024 · 科幻'), findsOneWidget);
      expect(find.text('影视'), findsOneWidget);
      expect(find.text('文件与目录'), findsOneWidget); // 仅顶部筛选胶囊

      // 点击取消收藏按钮不穿透触发详情打开
      await tester.tap(
        find.byKey(const ValueKey<String>('fav-poster-unfav:movie-dune')),
      );
      await tester.pump();
      expect(toggledFavs.length, 1);
      expect(toggledFavs.first.name, '沙丘2');
      expect(openedDetails, isEmpty);

      // 点击海报卡片直达影片详情页（不走旧文件浏览器回调）
      await tester.tap(
        find.byKey(const ValueKey<String>('fav-poster:series-shogun')),
      );
      await tester.pump();
      expect(openedDetails.map((e) => e.id).toList(), ['series-shogun']);
      expect(openedFiles, isEmpty);
    });

    testWidgets(
        'filters between 全部 / 影视 / 文件与目录 and respects globalSearchQuery',
        (tester) async {
      tester.view.physicalSize = const Size(1440, 960);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
      });

      final catalog = _sampleCatalog();
      await tester.pumpWidget(
        MaterialApp(
          theme: buildRwTheme(RwThemeTokens.light),
          home: Scaffold(
            body: FavoritesPage(
              favorites: const [
                FavoriteEntry(
                  path: '/QuarkTV/Movies/Dune.Part.Two.2024.2160p.mkv',
                  name: '沙丘2',
                  isDir: false,
                  addedAtEpochMs: 2000,
                ),
                FavoriteEntry(
                  path: '/QuarkTV/Docs',
                  name: '工作资料',
                  isDir: true,
                  addedAtEpochMs: 1000,
                ),
              ],
              catalog: catalog,
              progressMap: const {},
              onOpenDetail: (_) {},
              onOpenFavorite: (_) async {},
              onToggleFavorite: (_) async {},
              onGoFiles: () {},
            ),
          ),
        ),
      );
      await tester.pump();

      expect(find.text('沙丘2'), findsOneWidget);
      expect(find.text('工作资料'), findsOneWidget);

      await tester.tap(find.text('影视').first);
      await tester.pump();
      expect(find.text('沙丘2'), findsOneWidget);
      expect(find.text('工作资料'), findsNothing);

      await tester.tap(find.text('文件与目录').first);
      await tester.pump();
      expect(find.text('沙丘2'), findsNothing);
      expect(find.text('工作资料'), findsOneWidget);

      // 联动全局搜索框
      await tester.pumpWidget(
        MaterialApp(
          theme: buildRwTheme(RwThemeTokens.light),
          home: Scaffold(
            body: FavoritesPage(
              favorites: const [
                FavoriteEntry(
                  path: '/QuarkTV/Movies/Dune.Part.Two.2024.2160p.mkv',
                  name: '沙丘2',
                  isDir: false,
                  addedAtEpochMs: 2000,
                ),
                FavoriteEntry(
                  path: '/QuarkTV/Docs',
                  name: '工作资料',
                  isDir: true,
                  addedAtEpochMs: 1000,
                ),
              ],
              catalog: catalog,
              progressMap: const {},
              globalSearchQuery: 'dune',
              onOpenDetail: (_) {},
              onOpenFavorite: (_) async {},
              onToggleFavorite: (_) async {},
              onGoFiles: () {},
            ),
          ),
        ),
      );
      await tester.pump();
      expect(find.text('工作资料'), findsNothing);
      expect(find.text('没有符合筛选条件的收藏'), findsOneWidget);

      await tester.tap(find.text('全部').first);
      await tester.pump();
      expect(find.text('沙丘2'), findsOneWidget);
      expect(find.text('工作资料'), findsNothing);
    });
  });

  group('clearAll storage helpers', () {
    test('LocalVaultStore.clearAll removes vault files and restores defaults',
        () async {
      final tempDir = await Directory.systemTemp.createTemp('rw_vault_clear_');
      addTearDown(() async {
        if (await tempDir.exists()) {
          await tempDir.delete(recursive: true);
        }
      });

      final vault = LocalVaultStore(baseDirOverride: tempDir);
      await vault.saveState(
        const LocalAppState(
          themeMode: 'light',
          catalogUrl: 'https://catalog.example.com/rw_catalog.json',
          connection: OpenListSource(
            mode: SourceMode.openlistApi,
            baseUrl: 'https://drive.example.com',
            username: 'u',
            password: 'p',
          ),
          favorites: [
            FavoriteEntry(
              path: '/QuarkTV/Movies',
              name: 'Movies',
              isDir: true,
              addedAtEpochMs: 123,
            ),
          ],
          likedMusicPaths: ['/音乐/demo.flac'],
        ),
      );

      final encFile =
          File('${tempDir.path}${Platform.pathSeparator}rw_vault.enc');
      final keyFile =
          File('${tempDir.path}${Platform.pathSeparator}rw_vault.key');
      expect(await encFile.exists(), isTrue);
      expect(await keyFile.exists(), isTrue);

      await vault.clearAll();
      expect(await encFile.exists(), isFalse);
      expect(await keyFile.exists(), isFalse);

      // 再次调用应容错忽略不存在文件
      await vault.clearAll();

      final reloaded = await vault.loadState();
      expect(reloaded.hasConnection, isFalse);
      expect(reloaded.themeMode, 'dark');
      expect(reloaded.favorites, isEmpty);
      expect(reloaded.progressMap, isEmpty);
      expect(reloaded.likedMusicPaths, isEmpty);
      expect(reloaded.catalogUrl, isEmpty);
    });

    test('CatalogService.clearAll and MusicTagCache.clearAll clean disk/memory',
        () async {
      final catalogDir =
          await Directory.systemTemp.createTemp('rw_catalog_clear_');
      final tagDir = await Directory.systemTemp.createTemp('rw_tag_clear_');
      addTearDown(() async {
        MusicTagCache.setCacheDirForTesting(null);
        if (await catalogDir.exists()) await catalogDir.delete(recursive: true);
        if (await tagDir.exists()) await tagDir.delete(recursive: true);
      });

      for (final name in const [
        'catalog_cache.json',
        'catalog_cache.meta.json',
        'catalog_cache.etag',
      ]) {
        await File('${catalogDir.path}${Platform.pathSeparator}$name')
            .writeAsString('{"version":1,"items":[]}');
      }
      final api = OpenListApiClient();
      addTearDown(api.dispose);
      final service = CatalogService(api: api, cacheDirOverride: catalogDir);
      addTearDown(service.dispose);
      await service.clearAll();
      for (final name in const [
        'catalog_cache.json',
        'catalog_cache.meta.json',
        'catalog_cache.etag',
      ]) {
        expect(
          await File('${catalogDir.path}${Platform.pathSeparator}$name')
              .exists(),
          isFalse,
        );
      }

      MusicTagCache.setCacheDirForTesting(tagDir);
      await MusicTagCache.save(
        filePath: '/音乐/test.flac',
        sizeBytes: 100,
        title: 'Test',
        coverBytes: Uint8List.fromList([1, 2, 3]),
      );
      expect(MusicTagCache.peekMemory('/音乐/test.flac'), isNotNull);
      await MusicTagCache.clearAll();
      expect(MusicTagCache.peekMemory('/音乐/test.flac'), isNull);
      expect(await MusicTagCache.load('/音乐/test.flac'), isNull);
      expect(await tagDir.list().isEmpty, isTrue);
    });
  });

  group('SettingsPage reset local data dialog', () {
    testWidgets(
        'requires confirmation dialog before invoking onResetAllLocalData',
        (tester) async {
      tester.view.physicalSize = const Size(1440, 960);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
      });

      final api = OpenListApiClient();
      addTearDown(api.dispose);
      var resetCount = 0;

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
              connection: null,
              api: api,
              proxy: null,
              onConnectionChanged: (_) async {},
              onResetAllLocalData: () async {
                resetCount++;
              },
            ),
          ),
        ),
      );
      await tester.pump();

      final resetBtn =
          find.byKey(const ValueKey<String>('reset-all-data-button'));
      await tester.ensureVisible(resetBtn);
      await tester.pumpAndSettle();

      // 点击「清除并重置」弹出二次确认框
      await tester.tap(resetBtn);
      await tester.pumpAndSettle();

      expect(find.byType(AlertDialog), findsOneWidget);
      expect(
        find.text('此操作仅清除本机数据，不会影响网盘上的任何文件，且不可撤销。'),
        findsOneWidget,
      );
      expect(find.textContaining('OpenList 连接配置'), findsOneWidget);
      expect(find.textContaining('观看历史与 16:9 缩略图'), findsOneWidget);
      expect(find.textContaining('本地收藏'), findsOneWidget);
      expect(find.textContaining('红心歌单'), findsOneWidget);
      expect(find.textContaining('海报墙索引与海报图缓存'), findsOneWidget);
      expect(find.textContaining('音乐标签/封面与本地音频缓存'), findsOneWidget);

      // 点击「取消」不触发回调
      await tester.tap(find.text('取消'));
      await tester.pumpAndSettle();
      expect(find.byType(AlertDialog), findsNothing);
      expect(resetCount, 0);

      // 再次点击并确认后触发回调
      await tester.tap(
        find.byKey(const ValueKey<String>('reset-all-data-button')),
      );
      await tester.pumpAndSettle();
      await tester.tap(
        find.byKey(const ValueKey<String>('confirm-reset-all-data-button')),
      );
      await tester.pumpAndSettle();
      expect(find.byType(AlertDialog), findsNothing);
      expect(resetCount, 1);
    });
  });

  group('Anime movie legacy favorites & poster badge parity', () {
    testWidgets(
        'dedups legacy dir_path and file_path for single-file anime movie and uses posterEpisodeBadgeLabel',
        (tester) async {
      tester.view.physicalSize = const Size(1440, 960);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
      });

      const animeMovie = CatalogItem(
        id: 'anime-totoro',
        mediaType: 'anime',
        title: '龙猫',
        year: 1988,
        rating: 9.2,
        genres: ['奇幻'],
        dirPath: '/QuarkTV/Anime/Totoro (1988)',
        filePath: '/QuarkTV/Anime/Totoro (1988)/Totoro.mkv',
      );
      const animeSeries = CatalogItem(
        id: 'anime-frieren-badge',
        mediaType: 'anime',
        title: '葬送的芙莉莲',
        year: 2023,
        rating: 9.2,
        dirPath: '/QuarkTV/Anime/Frieren',
        seriesStatus: 'ongoing',
        remoteTotalEpisodes: 28,
        episodeBadge: '更至 1 集',
        seasons: [
          CatalogSeason(
            seasonNumber: 1,
            name: '第 1 季',
            episodes: [
              CatalogEpisode(
                episodeNumber: 1,
                title: '冒险的终结',
                filePath: '/QuarkTV/Anime/Frieren/S01E01.mkv',
                fileName: 'S01E01.mkv',
              ),
            ],
          ),
        ],
      );
      const catalog = RwCatalog(items: [animeMovie, animeSeries]);
      const favorites = [
        // 旧协议遗留 dir_path
        FavoriteEntry(
          path: '/QuarkTV/Anime/Totoro (1988)',
          name: '龙猫',
          isDir: true,
          addedAtEpochMs: 1000,
        ),
        // 新协议 file_path（应去重为同一卡片）
        FavoriteEntry(
          path: '/QuarkTV/Anime/Totoro (1988)/Totoro.mkv',
          name: '龙猫',
          isDir: false,
          addedAtEpochMs: 2000,
        ),
        FavoriteEntry(
          path: '/QuarkTV/Anime/Frieren',
          name: '葬送的芙莉莲',
          isDir: true,
          addedAtEpochMs: 1500,
        ),
      ];

      final partitioned = partitionFavoritesWithCatalog(favorites, catalog);
      expect(
        partitioned.media.map((e) => e.item.id).toList(),
        ['anime-totoro', 'anime-frieren-badge'],
      );
      expect(partitioned.files, isEmpty);

      await tester.pumpWidget(
        MaterialApp(
          theme: buildRwTheme(RwThemeTokens.dark),
          home: Scaffold(
            body: FavoritesPage(
              favorites: favorites,
              catalog: catalog,
              progressMap: const {},
              onOpenDetail: (_) {},
              onOpenFavorite: (_) async {},
              onToggleFavorite: (_) async {},
              onGoFiles: () {},
            ),
          ),
        ),
      );
      await tester.pump();

      // 动漫番剧使用 posterEpisodeBadgeLabel（更至 1 集），而非硬编码「共 1 集」
      expect(find.text('更至 1 集'), findsWidgets);
      expect(find.text('共 1 集'), findsNothing);
      // 单文件动漫剧场版不显示集数角标，且去重后仅 1 张卡片
      expect(find.text('龙猫'), findsOneWidget);
    });
  });
}
