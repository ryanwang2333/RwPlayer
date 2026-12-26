import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

/// 从音频文件头部提取的内嵌封面与标签元数据。
class EmbeddedAudioTags {
  final Uint8List? coverBytes;
  final String? coverMimeType;
  final String? lyrics;
  final String? title;
  final String? artist;
  final String? album;

  const EmbeddedAudioTags({
    this.coverBytes,
    this.coverMimeType,
    this.lyrics,
    this.title,
    this.artist,
    this.album,
  });

  static const EmbeddedAudioTags empty = EmbeddedAudioTags();

  bool get hasCover => coverBytes != null && coverBytes!.isNotEmpty;
  bool get hasAnyTag =>
      hasCover ||
      (lyrics != null && lyrics!.isNotEmpty) ||
      (title != null && title!.isNotEmpty) ||
      (artist != null && artist!.isNotEmpty) ||
      (album != null && album!.isNotEmpty);
}

/// 纯 Dart 轻量音频内嵌标签读取器（零新依赖）。
///
/// 仅通过本地 `core-proxy` 流地址发一次 `Range: bytes=0-1048575`（命中首片缓存），
/// 容错提取：
/// - **FLAC** `METADATA_BLOCK_PICTURE`（block type 6）与 `VORBIS_COMMENT`（block type 4）；
/// - **MP3** `ID3v2.3 / ID3v2.4` 的 `APIC` 封面（并顺手读取 `USLT`/`TIT2`/`TPE1`/`TALB`）。
class AudioTagReader {
  static const int maxProbeBytes = 1048576; // 1 MiB
  static const Duration requestTimeout = Duration(seconds: 6);

  /// 从本地代理流 URL 读取前 1 MiB 并解析内嵌封面/标签。
  /// 任何网络、超时或格式异常均静默返回 `null`，绝不阻塞播放。
  static Future<EmbeddedAudioTags?> readFromStreamUrl(String streamUrl) async {
    final uri = Uri.tryParse(streamUrl.trim());
    if (uri == null || (uri.scheme != 'http' && uri.scheme != 'https')) {
      return null;
    }

    final client = HttpClient()..connectionTimeout = requestTimeout;
    try {
      final req = await client.getUrl(uri).timeout(requestTimeout);
      req.headers.set(HttpHeaders.rangeHeader, 'bytes=0-${maxProbeBytes - 1}');
      final resp = await req.close().timeout(requestTimeout);
      if (resp.statusCode != HttpStatus.ok &&
          resp.statusCode != HttpStatus.partialContent) {
        await resp.drain<void>().catchError((_) {});
        return null;
      }

      final builder = BytesBuilder(copy: false);
      final completer = Completer<void>();
      late final StreamSubscription<List<int>> sub;
      sub = resp.listen(
        (chunk) {
          final remaining = maxProbeBytes - builder.length;
          if (remaining <= 0) return;
          if (chunk.length <= remaining) {
            builder.add(chunk);
          } else {
            builder.add(chunk.sublist(0, remaining));
          }
          if (builder.length >= maxProbeBytes && !completer.isCompleted) {
            completer.complete();
            unawaited(sub.cancel().catchError((_) {}));
          }
        },
        onError: (_) {
          if (!completer.isCompleted) completer.complete();
        },
        onDone: () {
          if (!completer.isCompleted) completer.complete();
        },
        cancelOnError: true,
      );

      await completer.future.timeout(
        requestTimeout,
        onTimeout: () {
          unawaited(sub.cancel().catchError((_) {}));
        },
      );

      final bytes = builder.takeBytes();
      if (bytes.length < 4) return null;
      return parseFromBytes(bytes);
    } catch (_) {
      return null;
    } finally {
      client.close(force: true);
    }
  }

  /// 纯函数：从音频头部字节中解析 FLAC 或 ID3v2 内嵌封面与标签。
  static EmbeddedAudioTags? parseFromBytes(Uint8List bytes) {
    if (bytes.length < 10) return null;
    try {
      // FLAC magic: "fLaC"
      if (bytes[0] == 0x66 &&
          bytes[1] == 0x4C &&
          bytes[2] == 0x61 &&
          bytes[3] == 0x43) {
        return _parseFlac(bytes);
      }
      // ID3v2 magic: "ID3"
      if (bytes[0] == 0x49 && bytes[1] == 0x44 && bytes[2] == 0x33) {
        return _parseId3v2(bytes);
      }
      return null;
    } catch (_) {
      return null;
    }
  }

  static int _readU32BE(Uint8List b, int offset) =>
      ((b[offset] << 24) |
          (b[offset + 1] << 16) |
          (b[offset + 2] << 8) |
          b[offset + 3]) >>>
      0;

  static int _readU32LE(Uint8List b, int offset) =>
      (b[offset] |
          (b[offset + 1] << 8) |
          (b[offset + 2] << 16) |
          (b[offset + 3] << 24)) >>>
      0;

  static int _readU24BE(Uint8List b, int offset) =>
      (b[offset] << 16) | (b[offset + 1] << 8) | b[offset + 2];

  static int _readSyncSafe32(Uint8List b, int offset) =>
      ((b[offset] & 0x7F) << 21) |
      ((b[offset + 1] & 0x7F) << 14) |
      ((b[offset + 2] & 0x7F) << 7) |
      (b[offset + 3] & 0x7F);

  static EmbeddedAudioTags? _parseFlac(Uint8List bytes) {
    var offset = 4;
    Uint8List? coverBytes;
    String? coverMime;
    var bestPicScore = -1;
    String? lyrics;
    String? title;
    String? artist;
    String? album;

    while (offset + 4 <= bytes.length) {
      final header = bytes[offset];
      final isLast = (header & 0x80) != 0;
      final blockType = header & 0x7F;
      final blockLen = _readU24BE(bytes, offset + 1);
      final dataStart = offset + 4;
      final dataEnd = dataStart + blockLen;

      if (dataEnd > bytes.length) {
        // Range 截断，若已提取到任意标签则返回，避免丢失已完成 block
        break;
      }

      if (blockType == 4) {
        // VORBIS_COMMENT
        final comments = _parseVorbisComment(bytes, dataStart, dataEnd);
        lyrics ??= _firstNonEmpty(comments, const [
          'lyrics',
          'unsyncedlyrics',
          'lyric',
        ]);
        title ??= _firstNonEmpty(comments, const ['title']);
        artist ??= _firstNonEmpty(comments, const ['artist', 'albumartist']);
        album ??= _firstNonEmpty(comments, const ['album']);
      } else if (blockType == 6) {
        // METADATA_BLOCK_PICTURE
        final pic = _parseFlacPicture(bytes, dataStart, dataEnd);
        if (pic != null) {
          // pictureType 3 = Front Cover，优先级最高
          final score = pic.type == 3 ? 2 : 1;
          if (score > bestPicScore) {
            bestPicScore = score;
            coverBytes = pic.data;
            coverMime = pic.mime;
          }
        }
      }

      offset = dataEnd;
      if (isLast) break;
    }

    final tags = EmbeddedAudioTags(
      coverBytes: coverBytes,
      coverMimeType: coverMime,
      lyrics: lyrics,
      title: title,
      artist: artist,
      album: album,
    );
    return tags.hasAnyTag ? tags : null;
  }

  static Map<String, String> _parseVorbisComment(
    Uint8List bytes,
    int start,
    int end,
  ) {
    final map = <String, String>{};
    var pos = start;
    if (pos + 4 > end) return map;
    final vendorLen = _readU32LE(bytes, pos);
    pos += 4;
    if (vendorLen > end - pos) return map;
    pos += vendorLen;

    if (pos + 4 > end) return map;
    final count = _readU32LE(bytes, pos);
    pos += 4;

    for (var i = 0; i < count; i++) {
      if (pos + 4 > end) break;
      final len = _readU32LE(bytes, pos);
      pos += 4;
      if (len > end - pos) break;
      final raw = utf8.decode(
        bytes.sublist(pos, pos + len),
        allowMalformed: true,
      );
      pos += len;
      final eq = raw.indexOf('=');
      if (eq <= 0) continue;
      final key = raw.substring(0, eq).trim().toLowerCase();
      final val = raw.substring(eq + 1).trim();
      if (val.isNotEmpty) {
        // 仅保留首个非空值，避免重复覆盖
        map.putIfAbsent(key, () => val);
      }
    }
    return map;
  }

  static ({int type, String mime, Uint8List data})? _parseFlacPicture(
    Uint8List bytes,
    int start,
    int end,
  ) {
    var pos = start;
    if (pos + 8 > end) return null;
    final picType = _readU32BE(bytes, pos);
    pos += 4;
    final mimeLen = _readU32BE(bytes, pos);
    pos += 4;
    if (mimeLen > end - pos) return null;
    final mime = latin1.decode(bytes.sublist(pos, pos + mimeLen));
    pos += mimeLen;

    if (pos + 4 > end) return null;
    final descLen = _readU32BE(bytes, pos);
    pos += 4;
    if (descLen > end - pos) return null;
    pos += descLen;

    // width(4) + height(4) + colorDepth(4) + colorsUsed(4) + dataLen(4) = 20
    if (pos + 20 > end) return null;
    pos += 16;
    final dataLen = _readU32BE(bytes, pos);
    pos += 4;
    if (dataLen <= 0 || dataLen > end - pos) return null;
    final data = Uint8List.fromList(bytes.sublist(pos, pos + dataLen));
    return (type: picType, mime: mime, data: data);
  }

  static EmbeddedAudioTags? _parseId3v2(Uint8List bytes) {
    final majorVersion = bytes[3];
    if (majorVersion != 3 && majorVersion != 4) return null;
    final flags = bytes[5];
    final hasExtHeader = (flags & 0x40) != 0;
    final tagSize = _readSyncSafe32(bytes, 6);
    final tagEnd = (10 + tagSize) <= bytes.length ? (10 + tagSize) : bytes.length;

    var pos = 10;
    if (hasExtHeader) {
      if (pos + 4 > tagEnd) return null;
      if (majorVersion == 4) {
        final extSize = _readSyncSafe32(bytes, pos);
        pos += extSize;
      } else {
        final extSize = _readU32BE(bytes, pos);
        pos += 4 + extSize;
      }
      if (pos > tagEnd) return null;
    }

    Uint8List? coverBytes;
    String? coverMime;
    var bestPicScore = -1;
    String? lyrics;
    String? title;
    String? artist;
    String? album;

    while (pos + 10 <= tagEnd) {
      // 遇到 padding 全 0，结束解析
      if (bytes[pos] == 0 &&
          bytes[pos + 1] == 0 &&
          bytes[pos + 2] == 0 &&
          bytes[pos + 3] == 0) {
        break;
      }
      final frameId = latin1.decode(bytes.sublist(pos, pos + 4));
      final frameSize = majorVersion == 4
          ? _readSyncSafe32(bytes, pos + 4)
          : _readU32BE(bytes, pos + 4);
      final dataStart = pos + 10;
      final dataEnd = dataStart + frameSize;

      if (frameSize <= 0 || dataEnd > tagEnd) {
        break;
      }

      if (frameId == 'APIC') {
        final pic = _parseId3Apic(bytes, dataStart, dataEnd);
        if (pic != null) {
          final score = pic.type == 3 ? 2 : 1;
          if (score > bestPicScore) {
            bestPicScore = score;
            coverBytes = pic.data;
            coverMime = pic.mime;
          }
        }
      } else if (frameId == 'USLT' && lyrics == null) {
        final text = _parseId3Uslt(bytes, dataStart, dataEnd);
        if (text != null && text.isNotEmpty) lyrics = text;
      } else if (frameId == 'TIT2' && title == null) {
        title = _parseId3TextFrame(bytes, dataStart, dataEnd);
      } else if (frameId == 'TPE1' && artist == null) {
        artist = _parseId3TextFrame(bytes, dataStart, dataEnd);
      } else if (frameId == 'TALB' && album == null) {
        album = _parseId3TextFrame(bytes, dataStart, dataEnd);
      }

      pos = dataEnd;
    }

    final tags = EmbeddedAudioTags(
      coverBytes: coverBytes,
      coverMimeType: coverMime,
      lyrics: lyrics,
      title: title,
      artist: artist,
      album: album,
    );
    return tags.hasAnyTag ? tags : null;
  }

  static ({int type, String mime, Uint8List data})? _parseId3Apic(
    Uint8List bytes,
    int start,
    int end,
  ) {
    var pos = start;
    if (pos + 2 > end) return null;
    final encoding = bytes[pos++];

    // MIME type (null-terminated ISO-8859-1)
    final mimeEnd = _indexOfByte(bytes, 0x00, pos, end);
    if (mimeEnd < 0) return null;
    final mime = latin1.decode(bytes.sublist(pos, mimeEnd)).trim();
    pos = mimeEnd + 1;

    if (pos + 1 > end) return null;
    final picType = bytes[pos++];

    // Description (null-terminated, depends on text encoding)
    final descNext = _skipEncodedNullTerminated(bytes, encoding, pos, end);
    if (descNext < 0 || descNext >= end) return null;
    pos = descNext;

    final data = Uint8List.fromList(bytes.sublist(pos, end));
    if (data.isEmpty) return null;
    return (type: picType, mime: mime, data: data);
  }

  static String? _parseId3TextFrame(Uint8List bytes, int start, int end) {
    if (start + 1 >= end) return null;
    final encoding = bytes[start];
    final decoded = _decodeId3String(bytes, encoding, start + 1, end).trim();
    return decoded.isEmpty ? null : decoded;
  }

  static String? _parseId3Uslt(Uint8List bytes, int start, int end) {
    if (start + 4 >= end) return null;
    final encoding = bytes[start];
    // 跳过 3 字节 language
    final pos = _skipEncodedNullTerminated(bytes, encoding, start + 4, end);
    if (pos < 0 || pos >= end) return null;
    final decoded = _decodeId3String(bytes, encoding, pos, end).trim();
    return decoded.isEmpty ? null : decoded;
  }

  static int _indexOfByte(Uint8List bytes, int value, int start, int end) {
    for (var i = start; i < end; i++) {
      if (bytes[i] == value) return i;
    }
    return -1;
  }

  static int _skipEncodedNullTerminated(
    Uint8List bytes,
    int encoding,
    int start,
    int end,
  ) {
    if (encoding == 1 || encoding == 2) {
      // UTF-16 / UTF-16BE: double null byte on 2-byte boundary
      for (var i = start; i + 1 < end; i += 2) {
        if (bytes[i] == 0x00 && bytes[i + 1] == 0x00) {
          return i + 2;
        }
      }
      return -1;
    }
    final idx = _indexOfByte(bytes, 0x00, start, end);
    return idx < 0 ? -1 : idx + 1;
  }

  static String _decodeId3String(
    Uint8List bytes,
    int encoding,
    int start,
    int end,
  ) {
    if (start >= end) return '';
    final slice = bytes.sublist(start, end);
    switch (encoding) {
      case 0: // ISO-8859-1
        return latin1.decode(slice).replaceAll('\u0000', '');
      case 1: // UTF-16 with BOM
        return _decodeUtf16(slice, bigEndian: null);
      case 2: // UTF-16BE without BOM
        return _decodeUtf16(slice, bigEndian: true);
      case 3: // UTF-8
      default:
        return utf8.decode(slice, allowMalformed: true).replaceAll('\u0000', '');
    }
  }

  static String _decodeUtf16(Uint8List slice, {required bool? bigEndian}) {
    if (slice.length < 2) return '';
    var offset = 0;
    var be = bigEndian ?? false;
    if (bigEndian == null) {
      if (slice[0] == 0xFE && slice[1] == 0xFF) {
        be = true;
        offset = 2;
      } else if (slice[0] == 0xFF && slice[1] == 0xFE) {
        be = false;
        offset = 2;
      }
    }
    final units = <int>[];
    for (var i = offset; i + 1 < slice.length; i += 2) {
      final code = be
          ? ((slice[i] << 8) | slice[i + 1])
          : (slice[i] | (slice[i + 1] << 8));
      if (code == 0) break;
      units.add(code);
    }
    return String.fromCharCodes(units);
  }

  static String? _firstNonEmpty(Map<String, String> map, List<String> keys) {
    for (final k in keys) {
      final v = map[k];
      if (v != null && v.trim().isNotEmpty) return v.trim();
    }
    return null;
  }
}
