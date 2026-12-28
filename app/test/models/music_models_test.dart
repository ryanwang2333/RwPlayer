import 'dart:math';

import 'package:flutter_test/flutter_test.dart';
import 'package:rw_player/core/security/crypto_store.dart';
import 'package:rw_player/core/music/music_library_service.dart';
import 'package:rw_player/core/network/openlist_api.dart';
import 'package:rw_player/models/music_models.dart';
import 'package:rw_player/models/source_config.dart';
import 'package:rw_player/core/utils/media_utils.dart';

void main() {
  group('Audio extension & format label detection', () {
    test('supports all required audio extensions', () {
      const files = [
        'a.flac',
        'b.alac',
        'c.wav',
        'd.dsf',
        'e.dff',
        'f.ape',
        'g.mp3',
        'h.m4a',
        'i.aac',
        'j.ogg',
        'k.opus',
        'l.wv',
      ];
      for (final f in files) {
        expect(isAudioFileName(f), isTrue, reason: f);
        expect(MediaUtils.isAudioFile(f), isTrue, reason: f);
        expect(MediaUtils.detectQualityBadge(f), isNotNull, reason: f);
      }
      expect(isAudioFileName('movie.mkv'), isFalse);
      expect(isAudioFileName('cover.jpg'), isFalse);
      expect(isAudioFileName('noext'), isFalse);
    });

    test('maps extensions to expected format labels', () {
      expect(audioFormatLabelForFileName('track.flac'), 'FLAC');
      expect(audioFormatLabelForFileName('track.DSF'), 'DSD');
      expect(audioFormatLabelForFileName('track.dff'), 'DSD');
      expect(audioFormatLabelForFileName('track.wav'), 'WAV');
      expect(audioFormatLabelForFileName('track.alac'), 'ALAC');
      expect(audioFormatLabelForFileName('track.ape'), 'APE');
      expect(audioFormatLabelForFileName('track.mp3'), 'MP3');
      expect(audioFormatLabelForFileName('track.aac'), 'AAC');
      expect(audioFormatLabelForFileName('track.m4a'), 'M4A');
      expect(audioFormatLabelForFileName('track.wv'), 'WV');
    });

    test('detects cover image filenames', () {
      expect(isAlbumCoverFileName('cover.jpg'), isTrue);
      expect(isAlbumCoverFileName('Folder.PNG'), isTrue);
      expect(isAlbumCoverFileName('FRONT.webp'), isTrue);
      expect(isAlbumCoverFileName('cover.jpeg'), isTrue);
      expect(isAlbumCoverFileName('back.jpg'), isFalse);
      expect(isAlbumCoverFileName('cover.flac'), isFalse);
    });

    test('formats mpv audio-params summary cleanly', () {
      expect(
        formatAudioParamsSummary(
          sampleFormat: 's24p',
          sampleRateHz: 96000,
          fallbackLabel: 'FLAC',
        ),
        '24-bit / 96 kHz',
      );
      expect(
        formatAudioParamsSummary(
          sampleFormat: 's16',
          sampleRateHz: 44100,
          fallbackLabel: 'WAV',
        ),
        '16-bit / 44.1 kHz',
      );
      expect(
        formatAudioParamsSummary(
          sampleFormat: 'floatp',
          sampleRateHz: 48000,
          fallbackLabel: 'AAC',
        ),
        '48 kHz',
      );
      expect(
        formatAudioParamsSummary(
          sampleFormat: null,
          sampleRateHz: null,
          fallbackLabel: 'DSD',
        ),
        'DSD',
      );
    });
  });

  group('Filename, directory & single-layer listing parsing', () {
    test('parses album directory names', () {
      final a = parseAlbumDirName('久石让 - 天空之城 (1986)');
      expect(a.artist, '久石让');
      expect(a.title, '天空之城');
      expect(a.year, 1986);

      final b = parseAlbumDirName('坂本龙一 - Async');
      expect(b.artist, '坂本龙一');
      expect(b.title, 'Async');
      expect(b.year, isNull);

      final c = parseAlbumDirName('Random Access Memories (2013)');
      expect(c.artist, '');
      expect(c.title, 'Random Access Memories');
      expect(c.year, 2013);
    });

    test('parses track filenames across common patterns', () {
      final p1 = parseTrackFileName('01 - 久石让 - 伴随着你.flac');
      expect(p1.trackNumber, 1);
      expect(p1.artist, '久石让');
      expect(p1.title, '伴随着你');

      final p2 = parseTrackFileName('02. 夜曲.wav', fallbackArtist: '周杰伦');
      expect(p2.trackNumber, 2);
      expect(p2.artist, '周杰伦');
      expect(p2.title, '夜曲');

      final p3 = parseTrackFileName('陈奕迅 - 十年.ape');
      expect(p3.trackNumber, isNull);
      expect(p3.artist, '陈奕迅');
      expect(p3.title, '十年');

      final p4 = parseTrackFileName('10_End Theme.mp3', fallbackArtist: 'OST');
      expect(p4.title, '10_End Theme');
      expect(p4.artist, 'OST');
    });

    test('parseDirectoryListing sorts folders and tracks naturally and detects cover', () {
      final entries = <OpenListEntry>[
        const OpenListEntry(name: 'Disc 10', size: 0, isDir: true, modified: '', type: 1),
        const OpenListEntry(name: '久石让 - 天空之城 (1986)', size: 0, isDir: true, modified: '', type: 1),
        const OpenListEntry(name: 'Disc 2', size: 0, isDir: true, modified: '', type: 1),
        const OpenListEntry(name: 'Folder.jpg', size: 12000, isDir: false, modified: '', type: 0),
        const OpenListEntry(name: 'notes.txt', size: 50, isDir: false, modified: '', type: 0),
        const OpenListEntry(name: '10. Finale.flac', size: 300, isDir: false, modified: '', type: 0),
        const OpenListEntry(name: '2. Intro.mp3', size: 100, isDir: false, modified: '', type: 0),
        const OpenListEntry(name: '2. intro.LRC', size: 120, isDir: false, modified: '', type: 0),
        const OpenListEntry(name: '1. Overture.dsf', size: 500, isDir: false, modified: '', type: 0),
        const OpenListEntry(name: 'clip.mkv', size: 9999, isDir: false, modified: '', type: 0),
      ];

      final listing = MusicLibraryService.parseDirectoryListing(
        dirPath: '\\音乐\\精选\\',
        entries: entries,
      );

      expect(listing.dirPath, '/音乐/精选');
      expect(listing.coverPath, '/音乐/精选/Folder.jpg');
      expect(listing.folders.map((f) => f.name).toList(), [
        'Disc 2',
        'Disc 10',
        '久石让 - 天空之城 (1986)',
      ]);
      expect(listing.folders.last.artist, '久石让');
      expect(listing.folders.last.title, '天空之城');
      expect(listing.folders.last.year, 1986);

      expect(listing.tracks.map((t) => t.fileName).toList(), [
        '1. Overture.dsf',
        '2. Intro.mp3',
        '10. Finale.flac',
      ]);
      expect(
        listing.tracks.every((t) => t.coverPath == '/音乐/精选/Folder.jpg'),
        isTrue,
      );
      expect(listing.tracks[0].lrcPath, isNull);
      expect(listing.tracks[1].lrcPath, '/音乐/精选/2. intro.LRC');
      expect(listing.tracks[2].lrcPath, isNull);
    });
  });

  group('LocalAppState default /音乐 root & legacy compatibility', () {
    test('defaults musicRootPath to /音乐 and restores custom path', () {
      const def = LocalAppState();
      expect(def.musicRootPath, '/音乐');

      final emptyFallback = def.copyWith(musicRootPath: '   ');
      expect(emptyFallback.musicRootPath, '/音乐');

      final custom = def.copyWith(musicRootPath: '\\Lossless\\HiRes\\');
      expect(custom.musicRootPath, '/Lossless/HiRes');

      final restored = LocalAppState.fromJson(custom.toJson());
      expect(restored.musicRootPath, '/Lossless/HiRes');
    });

    test('falls back to /音乐 when missing/empty and ignores legacy music_playlists', () {
      final legacyMissing = {
        'v': 2,
        'theme_mode': 'dark',
        'favorites': <dynamic>[],
        'progress': <String, dynamic>{},
      };
      expect(LocalAppState.fromJson(legacyMissing).musicRootPath, '/音乐');

      final legacyWithPlaylists = {
        'v': 2,
        'theme_mode': 'light',
        'music_root_path': '',
        'music_playlists': [
          {
            'id': 'pl-1',
            'name': '旧歌单',
            'track_paths': ['/音乐/a.flac'],
            'updated_at_epoch_ms': 1700000000000,
          },
        ],
      };
      final restored = LocalAppState.fromJson(legacyWithPlaylists);
      expect(restored.musicRootPath, '/音乐');
      expect(restored.themeMode, 'light');
      expect(restored.toJson().containsKey('music_playlists'), isFalse);
    });

    test('CryptoStore connection export does NOT include music fields', () async {
      final crypto = CryptoStore();
      const source = OpenListSource(
        id: 's1',
        name: 'Demo',
        mode: SourceMode.openlistApi,
        baseUrl: 'https://openlist.example.com',
        token: 'tok-123',
      );
      final uri = await crypto.exportConnectionBundle(
        connection: source,
        passphrase: 'secret-password',
      );
      expect(uri.contains('music_playlists'), isFalse);
      final imported = await crypto.importConnectionBundleFull(
        bundleUri: uri,
        passphrase: 'secret-password',
      );
      expect(imported.connection.baseUrl, source.baseUrl);
    });

    test('likedMusicPaths defaults empty, deduplicates, moves new likes to top, and excludes from export', () async {
      const def = LocalAppState();
      expect(def.likedMusicPaths, isEmpty);

      // 旧状态缺少 liked_music_paths 向后兼容
      final legacy = LocalAppState.fromJson(const {'v': 2, 'theme_mode': 'dark'});
      expect(legacy.likedMusicPaths, isEmpty);

      // 归一化 + 去重（保留首次出现顺序，即新红心置顶）
      final fromDup = LocalAppState.fromJson(const {
        'v': 2,
        'liked_music_paths': [
          '\\音乐\\a.flac',
          '/音乐/b.flac',
          '/音乐//a.flac/',
          '   ',
          '/音乐/c.flac',
        ],
      });
      expect(fromDup.likedMusicPaths, [
        '/音乐/a.flac',
        '/音乐/b.flac',
        '/音乐/c.flac',
      ]);

      // toggleLikedMusic 新红心置顶、再次点击取消
      final added = fromDup.toggleLikedMusic('\\音乐\\new.flac');
      expect(added.likedMusicPaths.first, '/音乐/new.flac');
      expect(added.isMusicLiked('/音乐/new.flac'), isTrue);
      final removed = added.toggleLikedMusic('/音乐/b.flac');
      expect(removed.isMusicLiked('/音乐/b.flac'), isFalse);

      // toJson -> fromJson 往返一致
      final roundTrip = LocalAppState.fromJson(removed.toJson());
      expect(roundTrip.likedMusicPaths, [
        '/音乐/new.flac',
        '/音乐/a.flac',
        '/音乐/c.flac',
      ]);

      // 连接导出不携带 liked_music_paths
      final crypto = CryptoStore();
      const source = OpenListSource(
        id: 's1',
        name: 'Demo',
        mode: SourceMode.openlistApi,
        baseUrl: 'https://openlist.example.com',
        token: 'tok-123',
      );
      final uri = await crypto.exportConnectionBundle(
        connection: source,
        passphrase: 'secret-password',
      );
      expect(uri.contains('liked_music_paths'), isFalse);
    });
  });

  group('Queue play mode pure logic', () {
    test('sequence mode wraps cleanly', () {
      expect(
        resolveNextTrackIndex(
          queueLength: 3,
          currentIndex: 0,
          mode: MusicPlayMode.sequence,
        ),
        1,
      );
      expect(
        resolveNextTrackIndex(
          queueLength: 3,
          currentIndex: 2,
          mode: MusicPlayMode.sequence,
        ),
        0,
      );
      expect(
        resolvePreviousTrackIndex(
          queueLength: 3,
          currentIndex: 0,
          mode: MusicPlayMode.sequence,
        ),
        2,
      );
    });

    test('repeatOne stays on current track on autoAdvance and advances on manual skip', () {
      expect(
        resolveNextTrackIndex(
          queueLength: 4,
          currentIndex: 2,
          mode: MusicPlayMode.repeatOne,
          autoAdvance: true,
        ),
        2,
      );
      expect(
        resolveNextTrackIndex(
          queueLength: 4,
          currentIndex: 2,
          mode: MusicPlayMode.repeatOne,
          autoAdvance: false,
        ),
        3,
      );
    });

    test('shuffle never repeats current track when queue length > 1', () {
      final rng = Random(42);
      for (var i = 0; i < 30; i++) {
        final next = resolveNextTrackIndex(
          queueLength: 5,
          currentIndex: 1,
          mode: MusicPlayMode.shuffle,
          random: rng,
        );
        expect(next, isNot(1));
        expect(next, inInclusiveRange(0, 4));
      }
    });

    test('handles empty and single-item queues safely', () {
      expect(
        resolveNextTrackIndex(
          queueLength: 0,
          currentIndex: 0,
          mode: MusicPlayMode.sequence,
        ),
        -1,
      );
      expect(
        resolveNextTrackIndex(
          queueLength: 1,
          currentIndex: 0,
          mode: MusicPlayMode.shuffle,
        ),
        0,
      );
      expect(
        resolvePreviousTrackIndex(
          queueLength: 1,
          currentIndex: 0,
          mode: MusicPlayMode.sequence,
        ),
        0,
      );
    });
  });
}
