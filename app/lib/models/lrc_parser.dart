/// 单行歌词数据模型。
class LyricLine {
  /// 歌词时间戳；纯文本降级歌词为 `null`。
  final Duration? time;

  /// 主歌词文本。
  final String text;

  /// 可选译文（同时间戳第二行自动合并）。
  final String? translation;

  const LyricLine(
    this.time,
    this.text, [
    this.translation,
  ]);

  @override
  bool operator ==(Object other) =>
      identical(this, other) ||
      other is LyricLine &&
          other.time == time &&
          other.text == text &&
          other.translation == translation;

  @override
  int get hashCode => Object.hash(time, text, translation);

  @override
  String toString() =>
      'LyricLine(time: $time, text: $text, translation: $translation)';
}

/// 解析后的歌词集合。
class ParsedLyrics {
  final List<LyricLine> lines;
  final bool isSynced;

  const ParsedLyrics(this.lines, this.isSynced);

  static const ParsedLyrics empty = ParsedLyrics([], false);

  bool get isEmpty => lines.isEmpty;
  bool get isNotEmpty => lines.isNotEmpty;
}

final RegExp _timestampRe = RegExp(r'\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?\]');
final RegExp _offsetRe = RegExp(r'^\[\s*offset\s*:\s*([+-]?\d+)\s*\]$', caseSensitive: false);
final RegExp _metaTagRe = RegExp(r'^\[\s*[a-zA-Z]{1,12}\s*:.*\]$');

/// 解析标准 LRC 同步歌词（零依赖纯函数）。
///
/// 支持：
/// - `[mm:ss.xx]` / `[mm:ss.xxx]` / `[mm:ss:xx]` / `[mm:ss]`
/// - 单行多时间戳展开（如 `[00:12.00][01:30.00]歌词`）
/// - 同时间戳双语行合并（原文 + 译文）
/// - `[offset:ms]` 偏移（正值提前歌词，负值延后歌词）
/// - 无时间戳纯文本自动降级（`isSynced = false`）
ParsedLyrics parseLrc(String raw) {
  final cleaned = raw
      .replaceFirst('\uFEFF', '')
      .replaceAll('\r\n', '\n')
      .replaceAll('\r', '\n');
  if (cleaned.trim().isEmpty) return ParsedLyrics.empty;

  final rawLines = cleaned.split('\n');
  int offsetMs = 0;

  // 第一遍先读取 [offset:ms]，保证其出现在任意位置都能生效
  for (final line in rawLines) {
    final trimmed = line.trim();
    if (trimmed.isEmpty) continue;
    final offMatch = _offsetRe.firstMatch(trimmed);
    if (offMatch != null) {
      offsetMs = int.tryParse(offMatch.group(1) ?? '') ?? 0;
    }
  }

  final entries = <({Duration time, int order, String text})>[];
  var order = 0;

  for (final line in rawLines) {
    final trimmed = line.trim();
    if (trimmed.isEmpty) continue;

    final matches = _timestampRe.allMatches(trimmed).toList();
    if (matches.isEmpty) continue;

    // 剥离所有前导/内嵌时间戳，取正文
    final text = trimmed.replaceAll(_timestampRe, '').trim();
    if (text.isEmpty) continue;

    for (final m in matches) {
      final min = int.tryParse(m.group(1) ?? '') ?? 0;
      final sec = int.tryParse(m.group(2) ?? '') ?? 0;
      final fracRaw = m.group(3);
      var ms = 0;
      if (fracRaw != null && fracRaw.isNotEmpty) {
        if (fracRaw.length == 1) {
          ms = (int.tryParse(fracRaw) ?? 0) * 100;
        } else if (fracRaw.length == 2) {
          ms = (int.tryParse(fracRaw) ?? 0) * 10;
        } else {
          ms = int.tryParse(fracRaw.substring(0, 3)) ?? 0;
        }
      }
      final rawMs = min * 60 * 1000 + sec * 1000 + ms;
      // LRC 规范：正 offset 表示歌词提前显示
      final adjustedMs = (rawMs - offsetMs).clamp(0, 1 << 50);
      entries.add((
        time: Duration(milliseconds: adjustedMs),
        order: order++,
        text: text,
      ));
    }
  }

  if (entries.isEmpty) {
    // 降级为纯文本歌词（过滤掉元数据标签行）
    final plain = <LyricLine>[];
    for (final line in rawLines) {
      final trimmed = line.trim();
      if (trimmed.isEmpty) continue;
      if (_offsetRe.hasMatch(trimmed) || _metaTagRe.hasMatch(trimmed)) continue;
      plain.add(LyricLine(null, trimmed));
    }
    return plain.isEmpty ? ParsedLyrics.empty : ParsedLyrics(plain, false);
  }

  // 按时间戳升序排序，同时间戳保留原始出现顺序
  entries.sort((a, b) {
    final cmp = a.time.compareTo(b.time);
    return cmp != 0 ? cmp : a.order.compareTo(b.order);
  });

  // 同时间戳双语合并（首行为原文，第二行为译文）
  final merged = <LyricLine>[];
  var i = 0;
  while (i < entries.length) {
    final curTime = entries[i].time;
    final groupTexts = <String>[entries[i].text];
    var j = i + 1;
    while (j < entries.length && entries[j].time == curTime) {
      if (entries[j].text != groupTexts.first) {
        groupTexts.add(entries[j].text);
      }
      j++;
    }
    if (groupTexts.length >= 2) {
      merged.add(LyricLine(curTime, groupTexts[0], groupTexts[1]));
    } else {
      merged.add(LyricLine(curTime, groupTexts[0]));
    }
    i = j;
  }

  return ParsedLyrics(List.unmodifiable(merged), true);
}

/// 查找当前播放位置对应的激活歌词行下标（二分查找）。
///
/// - 若歌词为空或无时间戳，返回 `-1`；
/// - 若 [position] 早于第一句时间戳，返回 `-1`。
int findActiveLyricIndex(List<LyricLine> lines, Duration position) {
  if (lines.isEmpty) return -1;

  var lo = 0;
  var hi = lines.length - 1;
  var result = -1;

  while (lo <= hi) {
    final mid = (lo + hi) >> 1;
    final t = lines[mid].time;
    if (t == null) {
      return -1;
    }
    if (t <= position) {
      result = mid;
      lo = mid + 1;
    } else {
      hi = mid - 1;
    }
  }
  return result;
}
