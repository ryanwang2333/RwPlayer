import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:rw_player/core/music/music_audio_cache.dart';
import 'package:rw_player/core/music/music_library_service.dart';
import 'package:rw_player/core/music/music_tag_cache.dart';
import 'package:rw_player/core/network/openlist_api.dart';
import 'package:rw_player/models/music_models.dart';
import 'package:rw_player/models/source_config.dart';
import 'package:rw_player/ui/desktop/music/music_page.dart';
import 'package:rw_player/ui/theme/rw_theme_tokens.dart';

class _FakeMusicLibraryService extends MusicLibraryService {
  final List<({String path, bool refresh})> calls = [];
  List<MusicTrack> tracks;

  _FakeMusicLibraryService({required this.tracks})
      : super(api: OpenListApiClient());

  @override
  Future<MusicDirectoryListing> loadDirectory({
    required OpenListSource source,
    required String path,
    bool refresh = false,
    Future<void> Function(String token)? onTokenRefreshed,
  }) async {
    calls.add((path: path, refresh: refresh));
    return MusicDirectoryListing(
      dirPath: path,
      folders: const [],
      tracks: tracks,
    );
  }
}

Future<void> _pumpUntil(
  WidgetTester tester,
  bool Function() predicate, {
  int maxTries = 40,
}) async {
  for (var i = 0; i < maxTries; i++) {
    if (predicate()) return;
    await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 25)));
    await tester.pump();
  }
}

void main() {
  late Directory tempDir;
  late Directory tempAudioDir;

  setUp(() async {
    tempDir = await Directory.systemTemp.createTemp('rw_music_auto_sync_test_');
    tempAudioDir = await Directory.systemTemp.createTemp('rw_music_auto_sync_audio_');
    MusicTagCache.setCacheDirForTesting(tempDir);
    MusicAudioCache.setCacheDirForTesting(tempAudioDir);
  });

  tearDown(() async {
    MusicTagCache.setCacheDirForTesting(null);
    MusicAudioCache.setCacheDirForTesting(null);
    if (await tempDir.exists()) {
      await tempDir.delete(recursive: true);
    }
    if (await tempAudioDir.exists()) {
      await tempAudioDir.delete(recursive: true);
    }
  });

  group('shouldAutoSyncMusic cooldown helper', () {
    test('respects 10-minute cooldown window strictly', () {
      final base = DateTime(2026, 12, 21, 17, 0, 0);
      expect(shouldAutoSyncMusic(lastSyncedAt: null, now: base), isTrue);
      expect(
        shouldAutoSyncMusic(
          lastSyncedAt: base,
          now: base.add(const Duration(minutes: 9, seconds: 59)),
        ),
        isFalse,
      );
      expect(
        shouldAutoSyncMusic(
          lastSyncedAt: base,
          now: base.add(const Duration(minutes: 10)),
        ),
        isTrue,
      );
      expect(
        shouldAutoSyncMusic(
          lastSyncedAt: base,
          now: base.add(const Duration(minutes: 15)),
        ),
        isTrue,
      );
    });
  });

  group('MusicPage initial prune and 10-min tab-switch auto-sync', () {
    testWidgets(
      'prunes deleted tracks on initial load, skips inside cooldown, auto-syncs after 10 min, and force-refreshes manually',
      (tester) async {
        var now = DateTime(2026, 12, 21, 17, 0, 0);
        const conn = OpenListSource(
          mode: SourceMode.openlistApi,
          baseUrl: 'https://example.com',
        );
        final keepTrack = MusicTrack.fromFile(
          filePath: '/音乐/keep.flac',
          fileName: 'keep.flac',
          sizeBytes: 1000,
        );
        // 预先种入：keep（保留）、deleted（应被首载自动清理）、子目录 sub（应保留）
        await tester.runAsync(() async {
          await MusicTagCache.save(
            filePath: '/音乐/keep.flac',
            sizeBytes: 1000,
            title: 'Keep Song',
          );
          await MusicTagCache.save(
            filePath: '/音乐/deleted.flac',
            sizeBytes: 2000,
            title: 'Deleted Song',
          );
          await MusicTagCache.save(
            filePath: '/音乐/专辑A/sub.flac',
            sizeBytes: 3000,
            title: 'Sub Song',
          );
        });

        final fakeService = _FakeMusicLibraryService(tracks: [keepTrack]);

        Widget build({
          required int refreshSignal,
          required int tabActivatedSignal,
        }) {
          return MaterialApp(
            theme: buildRwTheme(RwThemeTokens.dark),
            home: Scaffold(
              body: MusicPage(
                connection: conn,
                musicRootPath: '/音乐',
                refreshSignal: refreshSignal,
                tabActivatedSignal: tabActivatedSignal,
                musicService: fakeService,
                onPlayTracks: (_, __) {},
                onGoSettings: () {},
                nowProvider: () => now,
              ),
            ),
          );
        }

        // 1. 首次进入音乐页：加载目录并自动执行一次 pruneDirectory
        final deletedHash = MusicTagCache.hashKey('/音乐/deleted.flac');
        final deletedJsonFile =
            File('${tempDir.path}${Platform.pathSeparator}$deletedHash.json');
        await tester.pumpWidget(build(refreshSignal: 0, tabActivatedSignal: 0));
        await _pumpUntil(
          tester,
          () =>
              fakeService.calls.length == 1 &&
              !deletedJsonFile.existsSync() &&
              find.byType(LinearProgressIndicator).evaluate().isEmpty,
        );
        await tester.runAsync(
          () => Future<void>.delayed(const Duration(milliseconds: 50)),
        );
        await tester.pump();

        expect(fakeService.calls.length, 1);
        expect(fakeService.calls.first.path, '/音乐');
        expect(fakeService.calls.first.refresh, isFalse);
        final checkResult = await tester.runAsync(() async => (
              deleted: await MusicTagCache.load('/音乐/deleted.flac'),
              keep: await MusicTagCache.load('/音乐/keep.flac'),
              sub: await MusicTagCache.load('/音乐/专辑A/sub.flac'),
            ));
        expect(checkResult!.deleted, isNull);
        expect(checkResult.keep, isNotNull);
        expect(checkResult.sub, isNotNull);

        // 2. 冷却期内（+5 分钟）切回音乐 Tab：不触发重复请求
        now = now.add(const Duration(minutes: 5));
        await tester.pumpWidget(build(refreshSignal: 0, tabActivatedSignal: 1));
        await tester.runAsync(
          () => Future<void>.delayed(const Duration(milliseconds: 60)),
        );
        await tester.pump();
        expect(fakeService.calls.length, 1);

        // 3. 超过 10 分钟（再 +6 分钟，共 11 分钟）切回音乐 Tab：静默触发 refresh: true
        now = now.add(const Duration(minutes: 6));
        await tester.pumpWidget(build(refreshSignal: 0, tabActivatedSignal: 2));
        await _pumpUntil(tester, () => fakeService.calls.length == 2);
        await tester.runAsync(
          () => Future<void>.delayed(const Duration(milliseconds: 50)),
        );
        await tester.pump();
        expect(fakeService.calls.length, 2);
        expect(fakeService.calls.last.refresh, isTrue);

        // 4. 手动刷新（即使刚同步完 +10 秒）：无视冷却立即强刷
        now = now.add(const Duration(seconds: 10));
        await tester.pumpWidget(build(refreshSignal: 1, tabActivatedSignal: 2));
        await _pumpUntil(tester, () => fakeService.calls.length == 3);
        await tester.pump();
        expect(fakeService.calls.length, 3);
        expect(fakeService.calls.last.refresh, isTrue);
      },
    );
  });
}
