import 'package:flutter_test/flutter_test.dart';
import 'package:rw_player/models/lrc_parser.dart';

void main() {
  group('parseLrc', () {
    test('parses standard [mm:ss.xx] and [mm:ss.xxx] timestamps', () {
      const raw = '''
\uFEFF[ti:测试曲]
[ar:歌手]
[00:01.50]第一句
[00:12.345]第二句
[01:05:20]第三句
''';
      final parsed = parseLrc(raw);
      expect(parsed.isSynced, isTrue);
      expect(parsed.lines.length, 3);
      expect(parsed.lines[0], const LyricLine(Duration(milliseconds: 1500), '第一句'));
      expect(parsed.lines[1], const LyricLine(Duration(milliseconds: 12345), '第二句'));
      expect(parsed.lines[2], const LyricLine(Duration(milliseconds: 65200), '第三句'));
    });

    test('expands multi-timestamp lines and sorts chronologically', () {
      const raw = '''
[00:20.00]副歌前
[00:10.00][00:30.00]重复副歌
''';
      final parsed = parseLrc(raw);
      expect(parsed.isSynced, isTrue);
      expect(parsed.lines.length, 3);
      expect(parsed.lines[0].time, const Duration(seconds: 10));
      expect(parsed.lines[0].text, '重复副歌');
      expect(parsed.lines[1].time, const Duration(seconds: 20));
      expect(parsed.lines[1].text, '副歌前');
      expect(parsed.lines[2].time, const Duration(seconds: 30));
      expect(parsed.lines[2].text, '重复副歌');
    });

    test('merges bilingual lines sharing the same timestamp', () {
      const raw = '''
[00:15.00]Hello world
[00:15.00]你好，世界
[00:20.00]Next line
''';
      final parsed = parseLrc(raw);
      expect(parsed.isSynced, isTrue);
      expect(parsed.lines.length, 2);
      expect(parsed.lines[0].text, 'Hello world');
      expect(parsed.lines[0].translation, '你好，世界');
      expect(parsed.lines[1].text, 'Next line');
      expect(parsed.lines[1].translation, isNull);
    });

    test('applies [offset:ms] (positive advances lyrics, negative delays)', () {
      const rawPos = '''
[offset:500]
[00:01.00]A
[00:00.20]B
''';
      final pos = parseLrc(rawPos);
      expect(pos.lines[0].time, Duration.zero);
      expect(pos.lines[0].text, 'B');
      expect(pos.lines[1].time, const Duration(milliseconds: 500));
      expect(pos.lines[1].text, 'A');

      const rawNeg = '''
[offset:-500]
[00:01.00]Delayed
''';
      final neg = parseLrc(rawNeg);
      expect(neg.lines[0].time, const Duration(milliseconds: 1500));
    });

    test('falls back to unsynced plain text when no timestamps exist', () {
      const raw = '''
[ti:纯文本歌]
第一行歌词

第二行歌词
''';
      final parsed = parseLrc(raw);
      expect(parsed.isSynced, isFalse);
      expect(parsed.lines.length, 2);
      expect(parsed.lines[0], const LyricLine(null, '第一行歌词'));
      expect(parsed.lines[1], const LyricLine(null, '第二行歌词'));
    });

    test('returns empty for blank input', () {
      expect(parseLrc('   \r\n  ').isEmpty, isTrue);
    });
  });

  group('findActiveLyricIndex', () {
    final lines = [
      const LyricLine(Duration(seconds: 5), 'Line 0'),
      const LyricLine(Duration(seconds: 12), 'Line 1'),
      const LyricLine(Duration(seconds: 25), 'Line 2'),
    ];

    test('returns -1 before first lyric or when empty/unsynced', () {
      expect(findActiveLyricIndex(const [], const Duration(seconds: 10)), -1);
      expect(findActiveLyricIndex([const LyricLine(null, 'plain')], Duration.zero), -1);
      expect(findActiveLyricIndex(lines, const Duration(seconds: 4)), -1);
    });

    test('returns matching active index across boundaries', () {
      expect(findActiveLyricIndex(lines, const Duration(seconds: 5)), 0);
      expect(findActiveLyricIndex(lines, const Duration(seconds: 11, milliseconds: 999)), 0);
      expect(findActiveLyricIndex(lines, const Duration(seconds: 12)), 1);
      expect(findActiveLyricIndex(lines, const Duration(seconds: 99)), 2);
    });
  });
}
