import 'dart:ui' show PointerDeviceKind;

import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:rw_player/core/music/music_library_service.dart';
import 'package:rw_player/core/network/openlist_api.dart';
import 'package:rw_player/models/catalog_models.dart';
import 'package:rw_player/models/music_models.dart';
import 'package:rw_player/models/player_episode_item.dart';
import 'package:rw_player/models/source_config.dart';
import 'package:rw_player/player/audio_player_controller.dart';
import 'package:rw_player/ui/desktop/library/media_detail_page.dart';
import 'package:rw_player/ui/desktop/music/music_bottom_dock.dart';
import 'package:rw_player/ui/desktop/player/player_controls.dart';
import 'package:rw_player/ui/theme/rw_theme_tokens.dart';

class _StubAudioController extends AudioPlayerController {
  _StubAudioController({
    Duration position = const Duration(hours: 1, minutes: 23, seconds: 45),
    Duration duration = const Duration(hours: 2, minutes: 10, seconds: 5),
  })  : _pos = position,
        _dur = duration;

  final Duration _pos;
  final Duration _dur;

  final MusicTrack _track = const MusicTrack(
    filePath: '/音乐/Live.flac',
    fileName: 'Live.flac',
    albumDir: '/音乐',
    title: '超长 Live',
    artist: 'Test',
    album: 'Concert',
    sizeBytes: 1000,
    formatLabel: 'FLAC',
  );

  @override
  List<MusicTrack> get queue => [_track];

  @override
  int get currentIndex => 0;

  @override
  MusicTrack? get currentTrack => _track;

  @override
  bool get hasActiveTrack => true;

  @override
  bool get isPlaying => true;

  @override
  Duration get position => _pos;

  @override
  Duration get duration => _dur;

  @override
  String get displayTitle => _track.title;

  @override
  String get displayArtist => _track.artist;

  @override
  String get displayAlbum => _track.album;
}

void main() {
  testWidgets(
    'BiliProgressBar hover preview bubble keeps >=1h time on a single line',
    (tester) async {
      await tester.pumpWidget(
        MaterialApp(
          theme: buildRwTheme(RwThemeTokens.dark),
          home: Scaffold(
            body: Center(
              child: SizedBox(
                width: 600,
                height: 120,
                child: Align(
                  alignment: Alignment.bottomCenter,
                  child: BiliProgressBar(
                    position: const Duration(hours: 1, minutes: 23, seconds: 45),
                    duration: const Duration(hours: 12, minutes: 34, seconds: 56),
                    buffered: const Duration(hours: 2),
                    onSeek: (_) {},
                  ),
                ),
              ),
            ),
          ),
        ),
      );

      final barFinder = find.byType(BiliProgressBar);
      final barRect = tester.getRect(barFinder);

      final gesture = await tester.createGesture(
        kind: PointerDeviceKind.mouse,
      );
      await gesture.addPointer(location: barRect.center);
      addTearDown(gesture.removePointer);
      await tester.pump();
      // Move to right side so preview time is >= 10:00:00
      await gesture.moveTo(Offset(barRect.left + barRect.width * 0.9, barRect.center.dy));
      await tester.pump(const Duration(milliseconds: 200));

      final timeFinder = find.byWidgetPredicate(
        (w) => w is Text && (w.data ?? '').contains(':') && (w.data ?? '').split(':').length == 3,
      );
      expect(timeFinder, findsOneWidget);

      final renderParagraph = tester.renderObject(timeFinder);
      final lines = (renderParagraph as dynamic).getBoxesForSelection(
        TextSelection(
          baseOffset: 0,
          extentOffset: (tester.widget<Text>(timeFinder).data ?? '').length,
        ),
      ) as List;
      final distinctTops = lines.map((b) => (b.top as double).round()).toSet();
      expect(
        distinctTops.length,
        1,
        reason: 'Preview bubble time "${tester.widget<Text>(timeFinder).data}" wrapped onto ${distinctTops.length} lines',
      );
    },
  );

  testWidgets(
    'MusicBottomDock keeps >=1h position and duration on a single line',
    (tester) async {
      tester.view.physicalSize = const Size(1280, 720);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
      });

      final api = OpenListApiClient();
      addTearDown(api.dispose);
      final service = MusicLibraryService(api: api);
      final controller = _StubAudioController();

      await tester.pumpWidget(
        MaterialApp(
          theme: buildRwTheme(RwThemeTokens.dark),
          home: Scaffold(
            body: Align(
              alignment: Alignment.bottomCenter,
              child: MusicBottomDock(
                controller: controller,
                musicService: service,
                connection: const OpenListSource(
                  mode: SourceMode.openlistApi,
                  baseUrl: 'https://example.com',
                ),
                likedPathSet: const {},
                onExpand: () {},
                onClose: () {},
              ),
            ),
          ),
        ),
      );
      await tester.pump();

      for (final text in ['1:23:45', '2:10:05']) {
        final finder = find.text(text);
        expect(finder, findsOneWidget);
        final renderParagraph = tester.renderObject(finder);
        final boxes = (renderParagraph as dynamic).getBoxesForSelection(
          TextSelection(baseOffset: 0, extentOffset: text.length),
        ) as List;
        final distinctTops = boxes.map((b) => (b.top as double).round()).toSet();
        expect(
          distinctTops.length,
          1,
          reason: 'Dock time "$text" wrapped onto ${distinctTops.length} lines',
        );
      }
    },
  );

  test(
    'LocalAppState persists playerVolume, musicVolume, and musicPlayMode with safe defaults',
    () {
      const defaults = LocalAppState();
      expect(defaults.playerVolume, 100.0);
      expect(defaults.musicVolume, 85.0);
      expect(defaults.musicPlayMode, 'sequence');

      final legacy = LocalAppState.fromJson(const {});
      expect(legacy.playerVolume, 100.0);
      expect(legacy.musicVolume, 85.0);
      expect(legacy.musicPlayMode, 'sequence');

      final updated = defaults.copyWith(
        playerVolume: 42.5,
        musicVolume: 63.0,
        musicPlayMode: 'shuffle',
      );
      final restored = LocalAppState.fromJson(updated.toJson());
      expect(restored.playerVolume, 42.5);
      expect(restored.musicVolume, 63.0);
      expect(restored.musicPlayMode, 'shuffle');

      final clamped = LocalAppState.fromJson(const {
        'player_volume': 180,
        'music_volume': -10,
        'music_play_mode': 'invalid',
      });
      expect(clamped.playerVolume, 100.0);
      expect(clamped.musicVolume, 0.0);
      expect(clamped.musicPlayMode, 'sequence');
    },
  );

  test(
    'AudioPlayerController restores initial volume/mode and flushes pending volume on dispose',
    () {
      final savedVolumes = <double>[];
      final savedModes = <MusicPlayMode>[];
      final controller = AudioPlayerController(
        initialVolume: 37.0,
        initialPlayMode: MusicPlayMode.repeatOne,
        onVolumeChanged: savedVolumes.add,
        onPlayModeChanged: savedModes.add,
      );

      expect(controller.volume, 37.0);
      expect(controller.playMode, MusicPlayMode.repeatOne);

      controller.setPlayMode(MusicPlayMode.shuffle);
      expect(savedModes, [MusicPlayMode.shuffle]);

      controller.setVolume(58.0);
      expect(controller.volume, 58.0);
      // 尚未过防抖时间
      expect(savedVolumes, isEmpty);

      controller.dispose();
      // dispose 立即刷盘
      expect(savedVolumes, [58.0]);
    },
  );

  testWidgets(
    'EpisodeListPanel preserves catalog order, uses real episode numbers, marks duplicates, and keeps unique keys',
    (tester) async {
      final episodes = [
        const PlayerEpisodeItem(
          filePath: '/QuarkTV/剧集/示例剧集 (2026)/HOT_tmdb_100001_示例剧集.S01E01.mkv',
          fileName: 'HOT_tmdb_100001_示例剧集.S01E01.mkv',
          episodeNumber: 1,
        ),
        const PlayerEpisodeItem(
          filePath: '/QuarkTV/剧集/示例剧集 (2026)/示例剧集.S01E01.mkv',
          fileName: '示例剧集.S01E01.mkv',
          episodeNumber: 1,
        ),
        const PlayerEpisodeItem(
          filePath: '/QuarkTV/剧集/示例剧集 (2026)/HOT_tmdb_100001_示例剧集.S01E02.mkv',
          fileName: 'HOT_tmdb_100001_示例剧集.S01E02.mkv',
          episodeNumber: 2,
        ),
      ];

      expect(
        PlayerEpisodeItem.findIndexByPath(
          episodes,
          '/QuarkTV/剧集/示例剧集 (2026)/示例剧集.S01E01.mkv',
        ),
        1,
      );
      expect(PlayerEpisodeItem.findDuplicateEpisodeNumbers(episodes), {1});

      await tester.pumpWidget(
        MaterialApp(
          theme: buildRwTheme(RwThemeTokens.dark),
          home: Scaffold(
            body: Center(
              child: EpisodeListPanel(
                episodes: episodes,
                currentIndex: 1,
                progressMap: const {},
                onSelect: (_) {},
              ),
            ),
          ),
        ),
      );
      await tester.pump();

      expect(find.text('含重复集号'), findsOneWidget);
      expect(find.text('重'), findsNWidgets(2));
      expect(
        find.byKey(
          const ValueKey<String>(
            'panel-episode-cell:/QuarkTV/剧集/示例剧集 (2026)/示例剧集.S01E01.mkv',
          ),
        ),
        findsOneWidget,
      );
      final dupTooltip = tester.widget<Tooltip>(
        find.descendant(
          of: find.byKey(
            const ValueKey<String>(
              'panel-episode-cell:/QuarkTV/剧集/示例剧集 (2026)/示例剧集.S01E01.mkv',
            ),
          ),
          matching: find.byType(Tooltip),
        ),
      );
      expect(dupTooltip.message, contains('第 1 集'));
      expect(dupTooltip.message, contains('重复集号'));
      expect(dupTooltip.message, contains('正在播放'));
    },
  );

  testWidgets(
    'MediaDetailPage renders duplicate episode numbers with unique keys and duplicate badge',
    (tester) async {
      tester.view.physicalSize = const Size(1280, 900);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
      });

      const item = CatalogItem(
        id: 'series-dup',
        mediaType: 'series',
        title: '示例剧集',
        dirPath: '/QuarkTV/剧集/示例剧集 (2026)',
        seasons: [
          CatalogSeason(
            seasonNumber: 1,
            name: '第 1 季',
            episodes: [
              CatalogEpisode(
                episodeNumber: 1,
                title: '第 1 集',
                filePath: '/QuarkTV/剧集/示例剧集 (2026)/HOT_tmdb_100001_示例剧集.S01E01.mkv',
                fileName: 'HOT_tmdb_100001_示例剧集.S01E01.mkv',
              ),
              CatalogEpisode(
                episodeNumber: 1,
                title: '第 1 集',
                filePath: '/QuarkTV/剧集/示例剧集 (2026)/示例剧集.S01E01.mkv',
                fileName: '示例剧集.S01E01.mkv',
              ),
              CatalogEpisode(
                episodeNumber: 2,
                title: '第 2 集',
                filePath: '/QuarkTV/剧集/示例剧集 (2026)/示例剧集.S01E02.mkv',
                fileName: '示例剧集.S01E02.mkv',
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

      expect(find.text('重'), findsNWidgets(2));
      expect(
        find.byKey(
          const ValueKey<String>(
            'episode-tile:1:/QuarkTV/剧集/示例剧集 (2026)/HOT_tmdb_100001_示例剧集.S01E01.mkv',
          ),
        ),
        findsOneWidget,
      );
      expect(
        find.byKey(
          const ValueKey<String>(
            'episode-tile:1:/QuarkTV/剧集/示例剧集 (2026)/示例剧集.S01E01.mkv',
          ),
        ),
        findsOneWidget,
      );

      // 切换到列表视图确认「重复」徽标与唯一 card key
      await tester.tap(find.byKey(const ValueKey<String>('episode-view-toggle')));
      await tester.pump();
      expect(find.text('重复'), findsNWidgets(2));
    },
  );

  testWidgets(
    'VerticalVolumeSlider handles wheel scroll independently',
    (tester) async {
      final deltas = <double>[];
      await tester.pumpWidget(
        MaterialApp(
          theme: buildRwTheme(RwThemeTokens.dark),
          home: Scaffold(
            body: Center(
              child: VerticalVolumeSlider(
                volume: 50,
                muted: false,
                onChanged: (_) {},
                onScroll: deltas.add,
              ),
            ),
          ),
        ),
      );

      final rect = tester.getRect(find.byType(VerticalVolumeSlider));
      final pointer = TestPointer(1, PointerDeviceKind.mouse);
      await tester.sendEventToBinding(pointer.hover(rect.center));
      await tester.sendEventToBinding(
        pointer.scroll(const Offset(0, -120)),
      );
      await tester.pump();
      await tester.sendEventToBinding(
        pointer.scroll(const Offset(0, 120)),
      );
      await tester.pump();

      expect(deltas, [5.0, -5.0]);
    },
  );
}
