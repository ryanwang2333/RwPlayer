import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:rw_player/core/security/crypto_store.dart';
import 'package:rw_player/core/network/openlist_api.dart';
import 'package:rw_player/models/catalog_models.dart';
import 'package:rw_player/models/player_episode_item.dart';
import 'package:rw_player/models/source_config.dart';
import 'package:rw_player/player/player_backend.dart';
import 'package:rw_player/player/subtitle_matcher.dart';
import 'package:rw_player/ui/desktop/library/favorites_page.dart';
import 'package:rw_player/ui/desktop/library/history_page.dart';
import 'package:rw_player/ui/desktop/library/library_placeholder_page.dart';
import 'package:rw_player/core/utils/media_utils.dart';
import 'package:rw_player/ui/desktop/player/player_controls.dart';
import 'package:rw_player/ui/desktop/cache/thumb_cache.dart';
import 'package:rw_player/ui/theme/rw_glass.dart';
import 'package:rw_player/ui/theme/rw_theme_tokens.dart';

void main() {
  test('CryptoStore roundtrip exports single connection and imports v1 legacy', () async {
    final store = CryptoStore();
    const conn = OpenListSource(
      mode: SourceMode.openlistApi,
      baseUrl: 'https://drive.example.com',
      username: 'tv',
      password: 'secret',
      rootPath: '/QuarkTV',
      bypassSystemProxy: true,
    );

    final bundle = await store.exportConnectionBundle(
      connection: conn,
      passphrase: 'test-passphrase',
    );
    expect(bundle.startsWith('rwplayer://import?v=2&d='), isTrue);

    final restored = await store.importConnectionBundle(
      bundleUri: bundle,
      passphrase: 'test-passphrase',
    );
    expect(restored.baseUrl, 'https://drive.example.com');
    expect(restored.rootPath, '/QuarkTV');
    expect(restored.bypassSystemProxy, isTrue);

    // 兼容旧版多源列表导出/导入接口
    final legacyBundle = await store.exportSourcesBundle(
      sources: const [conn],
      passphrase: 'test-passphrase',
    );
    final legacyRestored = await store.importSourcesBundle(
      bundleUri: legacyBundle,
      passphrase: 'test-passphrase',
    );
    expect(legacyRestored.length, 1);
    expect(legacyRestored.first.baseUrl, conn.baseUrl);
  });

  test('LocalAppState migrates legacy multi-source state by normalized filePath', () {
    final legacyJson = {
      'v': 1,
      'theme_mode': 'light',
      'sources': [
        {
          'id': 's1',
          'name': 'OpenList 主站',
          'mode': 'openlist_api',
          'base_url': 'https://example.com',
          'root_path': '/QuarkTV',
        },
        {
          'id': 's2',
          'name': '备用源',
          'mode': 'openlist_api',
          'base_url': 'https://backup.example.com',
        },
      ],
      'favorites': [
        {
          'source_id': 's1',
          'path': '/QuarkTV/01_影视动漫/',
          'name': '01_影视动漫',
          'is_dir': true,
          'added_at_epoch_ms': 100,
        },
        {
          'source_id': 's2',
          'path': '/QuarkTV//01_影视动漫',
          'name': '01_影视动漫',
          'is_dir': true,
          'added_at_epoch_ms': 200,
        },
      ],
      'progress': {
        's1::/QuarkTV/test.mkv': {
          'source_id': 's1',
          'file_path': '/QuarkTV/test.mkv',
          'position_ms': 12000,
          'duration_ms': 120000,
          'updated_at_epoch_ms': 1000,
        },
        's2::/QuarkTV/test.mkv': {
          'source_id': 's2',
          'file_path': '/QuarkTV/test.mkv',
          'position_ms': 42000,
          'duration_ms': 120000,
          'updated_at_epoch_ms': 2000,
        },
      },
      'series_subtitle_prefs': {
        's1::/QuarkTV/剧集/某番': {
          'source_type': 'embedded',
          'language': 'eng',
          'updated_at_epoch_ms': 100,
        },
        's2::/QuarkTV/剧集/某番/': {
          'source_type': 'embedded',
          'language': 'chi',
          'updated_at_epoch_ms': 500,
        },
      },
    };

    final migrated = LocalAppState.fromJson(legacyJson);
    expect(migrated.isLightTheme, isTrue);
    expect(migrated.connection?.baseUrl, 'https://example.com');
    expect(migrated.connection?.rootPath, '/QuarkTV');
    expect(migrated.favorites.length, 1);
    expect(migrated.favorites.single.path, '/QuarkTV/01_影视动漫');
    expect(migrated.favorites.single.addedAtEpochMs, 200);
    expect(migrated.progressMap.length, 1);
    expect(migrated.progressMap['/QuarkTV/test.mkv']?.positionMs, 42000);
    expect(migrated.seriesSubtitlePrefs.length, 1);
    expect(migrated.seriesSubtitlePrefs['/QuarkTV/剧集/某番']?.language, 'chi');

    // 重新序列化后采用 v2 单连接格式
    final reEncoded = migrated.toJson();
    expect(reEncoded['v'], 2);
    expect(reEncoded.containsKey('connection'), isTrue);
    expect(reEncoded.containsKey('sources'), isFalse);
  });

  test('Desktop ProxyRuntimeConfig uses 16MB chunks and SeriesSubtitlePref roundtrip', () {
    final cfg = ProxyRuntimeConfig.desktop();
    expect(cfg.chunkSizeBytes, 16 * 1024 * 1024);

    final key = LocalAppState.seriesKey('/QuarkTV/剧集/某番/S01E01.mkv');
    expect(key, '/QuarkTV/剧集/某番');

    const state = LocalAppState(
      seriesSubtitlePrefs: {
        '/QuarkTV/剧集/某番': SeriesSubtitlePref(
          sourceType: 'embedded',
          language: 'chi',
          title: '简体中文 ASS',
          keywords: ['简', 'ass'],
          trackIndex: 1,
          updatedAtEpochMs: 12345,
        ),
      },
    );
    final decoded = LocalAppState.fromJson(state.toJson());
    final pref = decoded.seriesSubtitlePrefs['/QuarkTV/剧集/某番'];
    expect(pref, isNotNull);
    expect(pref!.sourceType, 'embedded');
    expect(pref.keywords, containsAll(['简', 'ass']));
    expect(pref.trackIndex, 1);
  });

  test('HistoryThumbCache hashes normalized filePath stably', () {
    final h1 = HistoryThumbCache.hashFileName('/QuarkTV/Movie.mkv');
    final h2 = HistoryThumbCache.hashFileName('s1::/QuarkTV//Movie.mkv');
    final h3 = HistoryThumbCache.hashFileName('/QuarkTV/Other.mkv');
    expect(h1, h2);
    expect(h1, isNot(h3));
    expect(h1.endsWith('.jpg'), isTrue);
    expect(h1.length, 20); // 16 hex chars + '.jpg'
  });

  test('SubtitleMatcher default priority and series memory', () {
    const embeddedTracks = [
      MediaTrackInfo(id: 'auto', title: '自动', language: ''),
      MediaTrackInfo(id: 'no', title: '关闭字幕', language: ''),
      MediaTrackInfo(id: '1', title: 'English', language: 'eng'),
      MediaTrackInfo(id: '2', title: '繁体中文', language: 'zh-TW'),
      MediaTrackInfo(id: '3', title: '简体中文 ASS', language: 'zh-CN'),
    ];
    const siblingSubs = [
      OpenListEntry(
        name: 'Ep01.chs.ass',
        size: 1000,
        isDir: false,
        modified: '',
        type: 0,
      ),
      OpenListEntry(
        name: 'Ep02.chs.ass',
        size: 1000,
        isDir: false,
        modified: '',
        type: 0,
      ),
    ];

    final p1 = SubtitleMatcher.pickAutoSubtitle(
      videoFileName: 'Ep01.mkv',
      embeddedTracks: embeddedTracks,
      siblingSubtitles: siblingSubs,
    );
    expect(p1.externalSubtitle?.name, 'Ep01.chs.ass');

    final p2 = SubtitleMatcher.pickAutoSubtitle(
      videoFileName: 'Ep03.mkv',
      embeddedTracks: embeddedTracks,
      siblingSubtitles: siblingSubs,
    );
    expect(p2.embeddedTrackId, '3');

    final p3 = SubtitleMatcher.pickAutoSubtitle(
      videoFileName: 'Ep03.mkv',
      embeddedTracks: embeddedTracks.where((t) => t.id != '3').toList(),
      siblingSubtitles: siblingSubs,
    );
    expect(p3.embeddedTrackId, '2');

    final p4 = SubtitleMatcher.pickAutoSubtitle(
      videoFileName: 'Ep04.mkv',
      embeddedTracks: const [
        MediaTrackInfo(id: '1', title: 'English', language: 'eng'),
      ],
      siblingSubtitles: const [
        OpenListEntry(
          name: 'Ep04.eng.srt',
          size: 500,
          isDir: false,
          modified: '',
          type: 0,
        ),
      ],
    );
    expect(p4.externalSubtitle?.name, 'Ep04.eng.srt');

    final p5 = SubtitleMatcher.pickAutoSubtitle(
      videoFileName: 'Ep05.mkv',
      embeddedTracks: const [
        MediaTrackInfo(id: '1', title: 'English', language: 'eng'),
      ],
      siblingSubtitles: siblingSubs,
    );
    expect(p5.disableSubtitle, isTrue);

    final prefTrad = SubtitleMatcher.buildPrefForEmbedded(
      track: const MediaTrackInfo(id: '2', title: '繁体中文', language: 'zh-TW'),
      realTracks: embeddedTracks.where((t) => t.id != 'no' && t.id != 'auto').toList(),
    );
    final p6 = SubtitleMatcher.pickAutoSubtitle(
      videoFileName: 'Ep01.mkv',
      embeddedTracks: embeddedTracks,
      siblingSubtitles: siblingSubs,
      seriesPref: prefTrad,
    );
    expect(p6.embeddedTrackId, '2');
  });

  test('LocalAppState persists themeMode with dark default fallback', () {
    final legacy = LocalAppState.fromJson(const {});
    expect(legacy.themeMode, 'dark');
    expect(legacy.isLightTheme, isFalse);

    const lightState = LocalAppState(themeMode: 'light');
    final decoded = LocalAppState.fromJson(lightState.toJson());
    expect(decoded.themeMode, 'light');
    expect(decoded.isLightTheme, isTrue);
  });

  test('MediaUtils parses quality badges, breadcrumbs and names', () {
    expect(MediaUtils.detectQualityBadge('Movie.2160p.DV.mkv'), '4K DV');
    expect(MediaUtils.detectQualityBadge('Movie.4K.IMAX.mkv'), 'IMAX 4K');
    expect(MediaUtils.detectQualityBadge('Movie.2160p.HDR10.mkv'), '4K HDR');
    expect(MediaUtils.detectQualityBadge('Movie.1080p.BluRay.mkv'), '1080p');
    expect(MediaUtils.detectQualityBadge('Album.Track01.flac'), 'FLAC');
    expect(MediaUtils.detectQualityBadge('DSD.Sample.dsf'), 'DSD');

    final crumbs = MediaUtils.buildBreadcrumbs('/电影/科幻收藏', rootLabel: '夸克');
    expect(crumbs.length, 3);
    expect(crumbs[0].label, '夸克');
    expect(crumbs[0].path, '/');
    expect(crumbs[2].label, '科幻收藏');
    expect(crumbs[2].path, '/电影/科幻收藏');

    final split = MediaUtils.splitName('环星纪元.mkv');
    expect(split.stem, '环星纪元');
    expect(split.ext, '.mkv');

    expect(MediaUtils.formatRemaining(1800000, 3600000), '剩余 30 分钟');
  });

  test('RwThemeTokens dual themes match Stitch v1 anchors', () {
    expect(RwThemeTokens.dark.background, const Color(0xFF11131B));
    expect(RwThemeTokens.dark.primary, const Color(0xFFB4C5FF));
    expect(RwThemeTokens.dark.statusOnline, const Color(0xFF34D399));

    expect(RwThemeTokens.light.background, const Color(0xFFFAF8FF));
    expect(RwThemeTokens.light.primary, const Color(0xFF004AC6));
    expect(RwThemeTokens.light.surfaceContainerLowest, const Color(0xFFFFFFFF));

    final mid = RwThemeTokens.dark.lerp(RwThemeTokens.light, 0.5);
    expect(mid.statusOnline, const Color(0xFF34D399));
  });

  testWidgets('LibraryPlaceholderPage and RwFilterPill render in both themes',
      (tester) async {
    var tapped = false;
    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.light),
        darkTheme: buildRwTheme(RwThemeTokens.dark),
        themeMode: ThemeMode.dark,
        home: Scaffold(
          body: Column(
            children: [
              RwFilterPill(
                label: '全部',
                selected: true,
                onTap: () => tapped = true,
              ),
              Expanded(
                child: LibraryPlaceholderPage(
                  tab: DesktopNavTab.movies,
                  hasConnection: true,
                  onGoFiles: () {},
                  onGoSettings: () {},
                ),
              ),
            ],
          ),
        ),
      ),
    );
    expect(find.text('电影'), findsOneWidget);
    expect(find.text('前往文件浏览'), findsOneWidget);
    await tester.tap(find.text('全部'));
    expect(tapped, isTrue);

    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.light),
        themeMode: ThemeMode.light,
        home: Scaffold(
          body: LibraryPlaceholderPage(
            tab: DesktopNavTab.music,
            hasConnection: false,
            onGoFiles: () {},
            onGoSettings: () {},
          ),
        ),
      ),
    );
    expect(find.text('音乐'), findsOneWidget);
    expect(find.text('配置 OpenList 连接'), findsOneWidget);
  });

  testWidgets('HistoryPage and FavoritesPage have no multi-source noise',
      (tester) async {
    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.dark),
        themeMode: ThemeMode.dark,
        home: Scaffold(
          body: HistoryPage(
            progressMap: const {
              '/QuarkTV/Dune.2160p.DV.mkv': PlaybackProgress(
                filePath: '/QuarkTV/Dune.2160p.DV.mkv',
                positionMs: 1800000,
                durationMs: 7200000,
                updatedAtEpochMs: 1700000000000,
              ),
            },
            onResume: (_) async {},
            onRemove: (_, __) async {},
            onClearAll: () async {},
            onGoFiles: () {},
          ),
        ),
      ),
    );
    expect(find.text('观看历史'), findsOneWidget);
    expect(find.text('4K DV'), findsOneWidget);
    expect(find.textContaining('数据源'), findsNothing);
    expect(find.textContaining('未知数据源'), findsNothing);

    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.light),
        themeMode: ThemeMode.light,
        home: Scaffold(
          body: FavoritesPage(
            favorites: const [
              FavoriteEntry(
                path: '/QuarkTV/Movies',
                name: '电影目录',
                isDir: true,
                addedAtEpochMs: 1700000000000,
              ),
            ],
            catalog: RwCatalog.empty,
            progressMap: const {},
            onOpenDetail: (_) {},
            onOpenFavorite: (_) async {},
            onToggleFavorite: (_) async {},
            onGoFiles: () {},
          ),
        ),
      ),
    );
    expect(find.text('我的收藏'), findsOneWidget);
    expect(find.text('电影目录'), findsOneWidget);
    expect(find.textContaining('数据源'), findsNothing);
  });

  testWidgets('PlayerGlassPanel blocks click-through and BiliProgressBar seeks',
      (tester) async {
    var underlyingTapped = false;
    Duration? seekedTo;

    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.dark),
        themeMode: ThemeMode.dark,
        home: Scaffold(
          body: Stack(
            children: [
              Positioned.fill(
                child: GestureDetector(
                  behavior: HitTestBehavior.opaque,
                  onTap: () => underlyingTapped = true,
                  child: const SizedBox.expand(),
                ),
              ),
              Center(
                child: PlayerGlassPanel(
                  width: 220,
                  child: PlayerMenuOption(
                    label: '实时诊断浮层',
                    onTap: () {},
                  ),
                ),
              ),
              Positioned(
                left: 0,
                right: 0,
                bottom: 0,
                child: BiliProgressBar(
                  position: const Duration(seconds: 30),
                  duration: const Duration(seconds: 100),
                  buffered: const Duration(seconds: 60),
                  onSeek: (d) => seekedTo = d,
                ),
              ),
            ],
          ),
        ),
      ),
    );

    await tester.tap(find.text('实时诊断浮层'));
    await tester.pump(const Duration(milliseconds: 350));
    expect(underlyingTapped, isFalse);

    expect(formatPlayerTime(const Duration(seconds: 72)), '01:12');
    expect(formatPlayerTime(const Duration(seconds: 3665)), '1:01:05');

    final barBox = tester.getRect(find.byType(BiliProgressBar));
    await tester.tapAt(Offset(barBox.left + barBox.width * 0.5, barBox.center.dy));
    await tester.pump(const Duration(milliseconds: 350));
    expect(seekedTo, isNotNull);
    expect(seekedTo!.inSeconds, inInclusiveRange(45, 55));
    expect(underlyingTapped, isFalse);
  });

  test('LocalAppState persists Task 4.8 player preferences with safe defaults', () {
    final defaults = LocalAppState.fromJson(const {});
    expect(defaults.showMiniProgressWhenHidden, isFalse);
    expect(defaults.preferredSubtitleLang, 'zh');
    expect(defaults.autoPlayNextEpisode, isTrue);

    final invalidLang = LocalAppState.fromJson(const {
      'preferred_subtitle_lang': 'unknown-lang',
    });
    expect(invalidLang.preferredSubtitleLang, 'zh');

    const custom = LocalAppState(
      showMiniProgressWhenHidden: true,
      preferredSubtitleLang: 'ja',
      autoPlayNextEpisode: false,
    );
    final roundtrip = LocalAppState.fromJson(custom.toJson());
    expect(roundtrip.showMiniProgressWhenHidden, isTrue);
    expect(roundtrip.preferredSubtitleLang, 'ja');
    expect(roundtrip.autoPlayNextEpisode, isFalse);
  });

  test('SubtitleMatcher honors preferredLang and keeps series memory priority', () {
    const embeddedTracks = [
      MediaTrackInfo(id: '1', title: 'English', language: 'eng'),
      MediaTrackInfo(id: '2', title: '日本語', language: 'jpn'),
      MediaTrackInfo(id: '3', title: '简体中文', language: 'zh-CN'),
    ];
    const siblingSubs = [
      OpenListEntry(name: 'Ep01.eng.srt', size: 100, isDir: false, modified: '', type: 0),
    ];

    expect(
      SubtitleMatcher.pickAutoSubtitle(
        videoFileName: 'Ep01.mkv',
        embeddedTracks: embeddedTracks,
        siblingSubtitles: siblingSubs,
        preferredLang: 'off',
      ).disableSubtitle,
      isTrue,
    );
    expect(
      SubtitleMatcher.pickAutoSubtitle(
        videoFileName: 'Ep01.mkv',
        embeddedTracks: embeddedTracks,
        siblingSubtitles: siblingSubs,
        preferredLang: 'auto',
      ).embeddedTrackId,
      '1',
    );
    expect(
      SubtitleMatcher.pickAutoSubtitle(
        videoFileName: 'Ep01.mkv',
        embeddedTracks: embeddedTracks,
        siblingSubtitles: siblingSubs,
        preferredLang: 'en',
      ).externalSubtitle?.name,
      'Ep01.eng.srt',
    );
    expect(
      SubtitleMatcher.pickAutoSubtitle(
        videoFileName: 'Ep01.mkv',
        embeddedTracks: embeddedTracks,
        siblingSubtitles: siblingSubs,
        preferredLang: 'ja',
      ).embeddedTrackId,
      '2',
    );

    // 同目录手动记忆优先于全局偏好 `off`
    const prefZh = SeriesSubtitlePref(
      sourceType: 'embedded',
      language: 'zh-CN',
      title: '简体中文',
      updatedAtEpochMs: 1,
    );
    expect(
      SubtitleMatcher.pickAutoSubtitle(
        videoFileName: 'Ep01.mkv',
        embeddedTracks: embeddedTracks,
        siblingSubtitles: siblingSubs,
        seriesPref: prefZh,
        preferredLang: 'off',
      ).embeddedTrackId,
      '3',
    );
  });

  test('MediaUtils naturalCompare sorts episodes accurately', () {
    final names = [
      'Show.S01E10.mkv',
      'Show.S01E02.mkv',
      'Show.S01E1.mkv',
      '第10集.mp4',
      '第2集.mp4',
      '10.mkv',
      '2.mkv',
    ];
    final sorted = names
        .map((n) => OpenListEntry(name: n, size: 1, isDir: false, modified: '', type: 0))
        .toList();
    final result = MediaUtils.sortVideosNaturally(sorted).map((e) => e.name).toList();
    expect(result, [
      '2.mkv',
      '10.mkv',
      'Show.S01E1.mkv',
      'Show.S01E02.mkv',
      'Show.S01E10.mkv',
      '第2集.mp4',
      '第10集.mp4',
    ]);
    expect(MediaUtils.findEpisodeIndex(MediaUtils.sortVideosNaturally(sorted), 'Show.S01E02.mkv'), 3);
  });

  testWidgets(
      'EpisodeListPanel renders compact 5-col grid, fires tap immediately, and segments long series',
      (tester) async {
    int? selectedIndex;
    var underlyingTapped = false;
    final episodes = List.generate(
      4,
      (i) => PlayerEpisodeItem(
        filePath: '/Anime/Anime.S01E0${i + 1}.1080p.mkv',
        fileName: 'Anime.S01E0${i + 1}.1080p.mkv',
        sizeBytes: 1000,
        episodeNumber: i + 1,
      ),
    );

    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.dark),
        home: Scaffold(
          body: Stack(
            children: [
              Positioned.fill(
                child: GestureDetector(
                  behavior: HitTestBehavior.opaque,
                  onTap: () => underlyingTapped = true,
                ),
              ),
              Center(
                child: EpisodeListPanel(
                  episodes: episodes,
                  currentIndex: 0,
                  progressMap: const {
                    '/Anime/Anime.S01E02.1080p.mkv': PlaybackProgress(
                      filePath: '/Anime/Anime.S01E02.1080p.mkv',
                      positionMs: 950,
                      durationMs: 1000,
                      updatedAtEpochMs: 100,
                    ),
                  },
                  onSelect: (idx) => selectedIndex = idx,
                ),
              ),
            ],
          ),
        ),
      ),
    );

    expect(find.text('选集'), findsOneWidget);
    expect(find.text('共 4 集'), findsOneWidget);
    // 隐藏文件名与重复 1080p 标签，仅展示等宽集号
    expect(find.text('Anime.S01E03.1080p.mkv'), findsNothing);
    expect(find.text('1080p'), findsNothing);
    const key1 = ValueKey<String>('panel-episode-cell:/Anime/Anime.S01E01.1080p.mkv');
    const key2 = ValueKey<String>('panel-episode-cell:/Anime/Anime.S01E02.1080p.mkv');
    const key3 = ValueKey<String>('panel-episode-cell:/Anime/Anime.S01E03.1080p.mkv');
    expect(find.byKey(key1), findsOneWidget);
    expect(find.byKey(key3), findsOneWidget);

    final tooltip1 = tester.widget<Tooltip>(
      find.descendant(
        of: find.byKey(key1),
        matching: find.byType(Tooltip),
      ),
    );
    expect(tooltip1.message, contains('正在播放'));
    expect(tooltip1.message, contains('Anime.S01E01.1080p.mkv'));

    final tooltip2 = tester.widget<Tooltip>(
      find.descendant(
        of: find.byKey(key2),
        matching: find.byType(Tooltip),
      ),
    );
    expect(tooltip2.message, contains('已看完'));

    await tester.tap(find.byKey(key3));
    // 仅 pump 1 帧（无需等待 300ms kDoubleTapTimeout），验证 0 延迟即时响应且不穿透
    await tester.pump();
    expect(selectedIndex, 2);
    expect(underlyingTapped, isFalse);

    // 单季 > 30 集自动分段并默认定位到当前播放集所在段（第 45 集 → 31-60）
    final longEpisodes = List.generate(
      73,
      (i) => PlayerEpisodeItem(
        filePath: '/Long/Long.EP${(i + 1).toString().padLeft(2, '0')}.mkv',
        fileName: 'Long.EP${(i + 1).toString().padLeft(2, '0')}.mkv',
        sizeBytes: 1000,
        episodeNumber: i + 1,
      ),
    );
    selectedIndex = null;
    await tester.pumpWidget(
      MaterialApp(
        theme: buildRwTheme(RwThemeTokens.dark),
        home: Scaffold(
          body: Center(
            child: EpisodeListPanel(
              episodes: longEpisodes,
              currentIndex: 44, // 第 45 集
              progressMap: const {},
              onSelect: (idx) => selectedIndex = idx,
            ),
          ),
        ),
      ),
    );
    expect(find.text('共 73 集'), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('panel-episode-segment:0')), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('panel-episode-segment:1')), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('panel-episode-segment:2')), findsOneWidget);
    expect(find.text('1-30'), findsOneWidget);
    expect(find.text('31-60'), findsOneWidget);
    expect(find.text('61-73'), findsOneWidget);
    expect(find.byKey(const ValueKey<String>('panel-episode-cell:/Long/Long.EP45.mkv')), findsOneWidget);

    await tester.tap(find.byKey(const ValueKey<String>('panel-episode-segment:2')));
    await tester.pump();
    await tester.tap(find.byKey(const ValueKey<String>('panel-episode-cell:/Long/Long.EP73.mkv')));
    await tester.pump();
    expect(selectedIndex, 72);
  });
}
