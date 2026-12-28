import 'dart:io';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:rw_player/core/security/crypto_store.dart';
import 'package:rw_player/core/music/music_audio_cache.dart';
import 'package:rw_player/core/network/openlist_api.dart';
import 'package:rw_player/models/music_models.dart';
import 'package:rw_player/models/source_config.dart';

void main() {
  late Directory tempDir;
  HttpServer? server;

  setUp(() async {
    tempDir = await Directory.systemTemp.createTemp('rw_music_audio_cache_test_');
    MusicAudioCache.setCacheDirForTesting(tempDir);
  });

  tearDown(() async {
    await server?.close(force: true);
    server = null;
    MusicAudioCache.setCacheDirForTesting(null);
    if (await tempDir.exists()) {
      await tempDir.delete(recursive: true);
    }
  });

  Future<({Uri baseUri, void Function(List<int> body) setPayload})>
      startServer() async {
    List<int> payload = const [];
    final srv = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
    server = srv;
    srv.listen((req) async {
      req.response.statusCode = HttpStatus.ok;
      req.response.contentLength = payload.length;
      req.response.add(payload);
      await req.response.close();
    });
    return (
      baseUri: Uri.parse('http://127.0.0.1:${srv.port}'),
      setPayload: (List<int> body) {
        payload = body;
      },
    );
  }

  group('MusicAudioCache', () {
    test('caches atomically, hits locally, invalidates on size mismatch, and rejects truncated .tmp', () async {
      final fullBytes = Uint8List.fromList(List.generate(4096, (i) => i & 0xFF));

      // 1. 使用原始 ServerSocket 稳定模拟断网截断（声明 4096 仅发 1024 后立即关闭）
      final rawServer = await ServerSocket.bind(InternetAddress.loopbackIPv4, 0);
      rawServer.listen((socket) async {
        // 读掉客户端请求头
        await socket.first;
        final header = 'HTTP/1.1 200 OK\r\n'
            'Content-Length: ${fullBytes.length}\r\n'
            'Connection: close\r\n\r\n';
        socket.add(header.codeUnits);
        socket.add(fullBytes.sublist(0, 1024));
        await socket.flush();
        await socket.close();
      });

      final track = MusicTrack.fromFile(
        filePath: '\\音乐\\song.flac',
        fileName: 'song.flac',
        sizeBytes: fullBytes.length,
      );

      final bad = await MusicAudioCache.cacheFromStreamUrl(
        streamUrl: 'http://127.0.0.1:${rawServer.port}/song.flac',
        track: track,
        maxBytes: 1024 * 1024,
        pinnedPaths: const {},
      );
      await rawServer.close();

      expect(bad, isNull);
      final hash = MusicAudioCache.hashKey('/音乐/song.flac');
      expect(
        await File('${tempDir.path}${Platform.pathSeparator}$hash.tmp').exists(),
        isFalse,
      );
      expect(await MusicAudioCache.lookupLocalFile('/音乐/song.flac'), isNull);

      // 2. 完整下载原子落盘并命中
      final info = await startServer();
      info.setPayload(fullBytes);
      final cached = await MusicAudioCache.cacheFromStreamUrl(
        streamUrl: '${info.baseUri}/song.flac',
        track: track,
        maxBytes: 1024 * 1024,
        pinnedPaths: const {},
      );
      expect(cached, isNotNull);
      expect(cached!.path.endsWith('$hash.flac'), isTrue);
      expect(await cached.readAsBytes(), equals(fullBytes));

      // 模拟重启（清内存索引）后从 index.json 命中
      MusicAudioCache.resetMemoryIndexForTesting();
      final hit = await MusicAudioCache.lookupLocalFile(
        '/音乐/song.flac',
        expectedSizeBytes: fullBytes.length,
      );
      expect(hit, isNotNull);
      expect(hit!.path, cached.path);
      expect(
        MusicAudioCache.isCachedSync(
          '/音乐/song.flac',
          expectedSizeBytes: fullBytes.length,
        ),
        isTrue,
      );

      // 3. sizeBytes 不一致视为过期并清理文件
      final stale = await MusicAudioCache.lookupLocalFile(
        '/音乐/song.flac',
        expectedSizeBytes: fullBytes.length + 100,
      );
      expect(stale, isNull);
      expect(await cached.exists(), isFalse);
    });

    test('evicts oldest non-liked tracks under LRU and strictly protects pinnedPaths', () async {
      final info = await startServer();
      final data = Uint8List.fromList(List.filled(1000, 0x42));
      info.setPayload(data);

      final tLikedOld = MusicTrack.fromFile(
        filePath: '/音乐/liked_old.flac',
        fileName: 'liked_old.flac',
        sizeBytes: data.length,
      );
      final tOld = MusicTrack.fromFile(
        filePath: '/音乐/old.flac',
        fileName: 'old.flac',
        sizeBytes: data.length,
      );
      final tNew = MusicTrack.fromFile(
        filePath: '/音乐/new.flac',
        fileName: 'new.flac',
        sizeBytes: data.length,
      );

      final url = '${info.baseUri}/a.flac';
      final pinned = {'\\音乐\\liked_old.flac'};

      // 依次写入 liked_old(最早，但红心) -> old(次早) -> new(最新)
      await MusicAudioCache.cacheFromStreamUrl(
        streamUrl: url,
        track: tLikedOld,
        maxBytes: 10000,
        pinnedPaths: pinned,
      );
      await Future<void>.delayed(const Duration(milliseconds: 15));
      await MusicAudioCache.cacheFromStreamUrl(
        streamUrl: url,
        track: tOld,
        maxBytes: 10000,
        pinnedPaths: pinned,
      );
      await Future<void>.delayed(const Duration(milliseconds: 15));
      // 触发上限 2000 字节：应淘汰 old（最久未听的非红心），保留 liked_old 与 new
      await MusicAudioCache.cacheFromStreamUrl(
        streamUrl: url,
        track: tNew,
        maxBytes: 2000,
        pinnedPaths: pinned,
      );

      expect(await MusicAudioCache.lookupLocalFile('/音乐/liked_old.flac'), isNotNull);
      expect(await MusicAudioCache.lookupLocalFile('/音乐/new.flac'), isNotNull);
      expect(await MusicAudioCache.lookupLocalFile('/音乐/old.flac'), isNull);
    });

    test('pruneDirectory only cleans removed files directly in dirPath and clearAll wipes everything', () async {
      final info = await startServer();
      final data = Uint8List.fromList(List.filled(512, 0x7A));
      info.setPayload(data);
      final url = '${info.baseUri}/track.flac';

      for (final p in [
        '/音乐/keep.flac',
        '/音乐/deleted.flac',
        '/音乐/专辑A/sub.flac',
        '/音乐备份/other.flac',
      ]) {
        final name = p.split('/').last;
        await MusicAudioCache.cacheFromStreamUrl(
          streamUrl: url,
          track: MusicTrack.fromFile(
            filePath: p,
            fileName: name,
            sizeBytes: data.length,
          ),
          maxBytes: 100000,
          pinnedPaths: const {},
        );
      }

      final pruned = await MusicAudioCache.pruneDirectory(
        '\\音乐\\',
        {'/音乐/keep.flac'},
      );
      expect(pruned, 1);
      expect(await MusicAudioCache.lookupLocalFile('/音乐/deleted.flac'), isNull);
      expect(await MusicAudioCache.lookupLocalFile('/音乐/keep.flac'), isNotNull);
      expect(await MusicAudioCache.lookupLocalFile('/音乐/专辑A/sub.flac'), isNotNull);
      expect(await MusicAudioCache.lookupLocalFile('/音乐备份/other.flac'), isNotNull);

      final statsBefore = await MusicAudioCache.getStats();
      expect(statsBefore.fileCount, 3);
      expect(statsBefore.totalBytes, 3 * 512);

      await MusicAudioCache.clearAll();
      final statsAfter = await MusicAudioCache.getStats();
      expect(statsAfter.fileCount, 0);
      expect(statsAfter.totalBytes, 0);
    });
  });

  group('LocalAppState.musicAudioCacheLimitMb compatibility', () {
    test('defaults to 1024, validates options, and excludes from connection export', () async {
      const def = LocalAppState();
      expect(def.musicAudioCacheLimitMb, 1024);

      expect(
        LocalAppState.fromJson(const {'v': 2}).musicAudioCacheLimitMb,
        1024,
      );
      expect(
        LocalAppState.fromJson(const {'v': 2, 'music_audio_cache_limit_mb': 9999})
            .musicAudioCacheLimitMb,
        1024,
      );

      final custom = def.copyWith(musicAudioCacheLimitMb: 2048);
      expect(LocalAppState.fromJson(custom.toJson()).musicAudioCacheLimitMb, 2048);

      final disabled = def.copyWith(musicAudioCacheLimitMb: 0);
      expect(LocalAppState.fromJson(disabled.toJson()).musicAudioCacheLimitMb, 0);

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
      expect(uri.contains('music_audio_cache_limit_mb'), isFalse);
    });
  });
}
