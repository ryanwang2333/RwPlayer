import 'dart:io';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:rw_player/core/music/music_tag_cache.dart';

void main() {
  late Directory tempDir;

  setUp(() async {
    tempDir = await Directory.systemTemp.createTemp('rw_music_tag_cache_test_');
    MusicTagCache.setCacheDirForTesting(tempDir);
  });

  tearDown(() async {
    MusicTagCache.setCacheDirForTesting(null);
    if (await tempDir.exists()) {
      await tempDir.delete(recursive: true);
    }
  });

  group('MusicTagCache', () {
    test('saves and loads metadata + cover bytes from memory and disk', () async {
      final cover = Uint8List.fromList([0xFF, 0xD8, 0xFF, 0xE0, 1, 2, 3, 0xFF, 0xD9]);
      await MusicTagCache.save(
        filePath: '\\音乐\\周杰伦\\01 - 夜曲.flac',
        sizeBytes: 32100000,
        title: '夜曲',
        artist: '周杰伦',
        album: '十一月的萧邦',
        lyrics: '[00:01.00]一群嗜血的蚂蚁\n[00:04.00]被腐肉所吸引',
        formatLabel: 'FLAC',
        sampleRateLabel: '44.1 kHz',
        bitDepthLabel: '16-bit',
        audioBitrateKbps: 892.4,
        durationMs: 226500,
        coverBytes: cover,
      );

      // 1. 命中内存缓存（路径归一化等价）
      final memHit = await MusicTagCache.load(
        '/音乐/周杰伦/01 - 夜曲.flac',
        expectedSizeBytes: 32100000,
      );
      expect(memHit, isNotNull);
      expect(memHit!.title, '夜曲');
      expect(memHit.artist, '周杰伦');
      expect(memHit.album, '十一月的萧邦');
      expect(memHit.formatLabel, 'FLAC');
      expect(memHit.sampleRateLabel, '44.1 kHz');
      expect(memHit.bitDepthLabel, '16-bit');
      expect(memHit.audioBitrateKbps, 892.4);
      expect(memHit.durationMs, 226500);
      expect(memHit.lyrics, contains('一群嗜血的蚂蚁'));
      expect(memHit.coverBytes, equals(cover));

      // 2. 验证磁盘文件真实存在且为 SHA-1.json + SHA-1.cover
      final hash = MusicTagCache.hashKey('/音乐/周杰伦/01 - 夜曲.flac');
      expect(hash.length, 40);
      expect(
        await File('${tempDir.path}${Platform.pathSeparator}$hash.json').exists(),
        isTrue,
      );
      expect(
        await File('${tempDir.path}${Platform.pathSeparator}$hash.cover').exists(),
        isTrue,
      );

      // 3. 清空内存缓存后从磁盘完整恢复
      MusicTagCache.clearMemoryCacheForTesting();
      final diskHit = await MusicTagCache.load(
        '/音乐/周杰伦/01 - 夜曲.flac',
        expectedSizeBytes: 32100000,
      );
      expect(diskHit, isNotNull);
      expect(diskHit!.title, '夜曲');
      expect(diskHit.coverBytes, equals(cover));
    });

    test('invalidates cache when sizeBytes changes and replaces cover cleanly', () async {
      final oldCover = Uint8List.fromList([1, 2, 3, 4]);
      await MusicTagCache.save(
        filePath: '/音乐/demo.flac',
        sizeBytes: 1000,
        title: 'Old Title',
        coverBytes: oldCover,
      );

      // 内存与磁盘都应将 sizeBytes 不一致视为过期
      expect(
        await MusicTagCache.load('/音乐/demo.flac', expectedSizeBytes: 2000),
        isNull,
      );
      MusicTagCache.clearMemoryCacheForTesting();
      expect(
        await MusicTagCache.load('/音乐/demo.flac', expectedSizeBytes: 2000),
        isNull,
      );

      // 用新 sizeBytes 且无封面回写时，应清理旧封面而非保留过期封面
      await MusicTagCache.save(
        filePath: '/音乐/demo.flac',
        sizeBytes: 2000,
        title: 'New Title',
      );
      MusicTagCache.clearMemoryCacheForTesting();
      final reloaded = await MusicTagCache.load(
        '/音乐/demo.flac',
        expectedSizeBytes: 2000,
      );
      expect(reloaded, isNotNull);
      expect(reloaded!.title, 'New Title');
      expect(reloaded.coverBytes, isNull);
    });

    test('preserves existing cover/tags when updating partial metadata with same sizeBytes', () async {
      final cover = Uint8List.fromList([9, 8, 7, 6]);
      await MusicTagCache.save(
        filePath: '/音乐/keep.flac',
        sizeBytes: 5000,
        title: 'Keep Me',
        coverBytes: cover,
      );

      await MusicTagCache.save(
        filePath: '/音乐/keep.flac',
        sizeBytes: 5000,
        durationMs: 180000,
        audioBitrateKbps: 710.1,
      );

      MusicTagCache.clearMemoryCacheForTesting();
      final merged = await MusicTagCache.load(
        '/音乐/keep.flac',
        expectedSizeBytes: 5000,
      );
      expect(merged, isNotNull);
      expect(merged!.title, 'Keep Me');
      expect(merged.durationMs, 180000);
      expect(merged.audioBitrateKbps, 710.1);
      expect(merged.coverBytes, equals(cover));
    });

    test('reuses original coverBytes reference when saving identical bytes for same sizeBytes', () async {
      final initialCover = Uint8List.fromList([0xFF, 0xD8, 0xFF, 0xE0, 1, 2, 3, 4]);
      final first = await MusicTagCache.save(
        filePath: '/音乐/no_flicker.flac',
        sizeBytes: 8888,
        title: 'No Flicker',
        coverBytes: initialCover,
      );

      // 构造一份内容完全相同但引用不同的新 Uint8List 模拟二次 save
      final duplicateBytes = Uint8List.fromList([0xFF, 0xD8, 0xFF, 0xE0, 1, 2, 3, 4]);
      expect(identical(first.coverBytes, duplicateBytes), isFalse);

      final second = await MusicTagCache.save(
        filePath: '/音乐/no_flicker.flac',
        sizeBytes: 8888,
        title: 'No Flicker',
        audioBitrateKbps: 912.3,
        coverBytes: duplicateBytes,
      );

      expect(identical(first.coverBytes, second.coverBytes), isTrue);
      expect(second.audioBitrateKbps, 912.3);
    });

    test('pruneDirectory only deletes removed files directly inside dirPath', () async {
      final cover = Uint8List.fromList([0xAA, 0xBB]);
      // 目标目录 /音乐 中的两首：keep 保留、deleted 删除
      await MusicTagCache.save(
        filePath: '/音乐/keep.flac',
        sizeBytes: 100,
        title: 'Keep',
        coverBytes: cover,
      );
      await MusicTagCache.save(
        filePath: '/音乐/deleted.flac',
        sizeBytes: 200,
        title: 'Deleted',
        coverBytes: cover,
      );
      // 子目录 /音乐/专辑A 中的文件：绝不能被 /音乐 清理误删
      await MusicTagCache.save(
        filePath: '/音乐/专辑A/sub.flac',
        sizeBytes: 300,
        title: 'Sub',
        coverBytes: cover,
      );
      // 兄弟目录 /音乐备份 中的文件：绝不能被误删
      await MusicTagCache.save(
        filePath: '/音乐备份/other.flac',
        sizeBytes: 400,
        title: 'Other',
        coverBytes: cover,
      );

      final pruned = await MusicTagCache.pruneDirectory(
        '\\音乐\\',
        {'/音乐/keep.flac'},
      );
      expect(pruned, 1);

      final deletedHash = MusicTagCache.hashKey('/音乐/deleted.flac');
      expect(
        await File('${tempDir.path}${Platform.pathSeparator}$deletedHash.json').exists(),
        isFalse,
      );
      expect(
        await File('${tempDir.path}${Platform.pathSeparator}$deletedHash.cover').exists(),
        isFalse,
      );
      expect(await MusicTagCache.load('/音乐/deleted.flac'), isNull);

      // 其余三个目录/文件全部完整保留
      expect(await MusicTagCache.load('/音乐/keep.flac'), isNotNull);
      expect(await MusicTagCache.load('/音乐/专辑A/sub.flac'), isNotNull);
      expect(await MusicTagCache.load('/音乐备份/other.flac'), isNotNull);

      // 清空内存后再次校验磁盘保留情况
      MusicTagCache.clearMemoryCacheForTesting();
      expect(await MusicTagCache.load('/音乐/keep.flac'), isNotNull);
      expect(await MusicTagCache.load('/音乐/专辑A/sub.flac'), isNotNull);
      expect(await MusicTagCache.load('/音乐备份/other.flac'), isNotNull);
    });
  });
}
