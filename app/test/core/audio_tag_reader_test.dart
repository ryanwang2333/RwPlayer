import 'dart:convert';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:rw_player/core/music/audio_tag_reader.dart';

void _writeU32BE(BytesBuilder b, int v) {
  b.add([
    (v >> 24) & 0xFF,
    (v >> 16) & 0xFF,
    (v >> 8) & 0xFF,
    v & 0xFF,
  ]);
}

void _writeU32LE(BytesBuilder b, int v) {
  b.add([
    v & 0xFF,
    (v >> 8) & 0xFF,
    (v >> 16) & 0xFF,
    (v >> 24) & 0xFF,
  ]);
}

void _writeU24BE(BytesBuilder b, int v) {
  b.add([
    (v >> 16) & 0xFF,
    (v >> 8) & 0xFF,
    v & 0xFF,
  ]);
}

void _writeSyncSafe32(BytesBuilder b, int v) {
  b.add([
    (v >> 21) & 0x7F,
    (v >> 14) & 0x7F,
    (v >> 7) & 0x7F,
    v & 0x7F,
  ]);
}

Uint8List _buildFlacSample({
  required Uint8List imageBytes,
  required String mime,
  required List<String> comments,
}) {
  final file = BytesBuilder();
  file.add(ascii.encode('fLaC'));

  // Block 1: VORBIS_COMMENT (type 4, not last)
  final vc = BytesBuilder();
  final vendor = utf8.encode('test-encoder');
  _writeU32LE(vc, vendor.length);
  vc.add(vendor);
  _writeU32LE(vc, comments.length);
  for (final c in comments) {
    final encoded = utf8.encode(c);
    _writeU32LE(vc, encoded.length);
    vc.add(encoded);
  }
  final vcBytes = vc.takeBytes();
  file.addByte(4); // isLast=0, type=4
  _writeU24BE(file, vcBytes.length);
  file.add(vcBytes);

  // Block 2: METADATA_BLOCK_PICTURE (type 6, last)
  final pic = BytesBuilder();
  _writeU32BE(pic, 3); // Front Cover
  final mimeBytes = latin1.encode(mime);
  _writeU32BE(pic, mimeBytes.length);
  pic.add(mimeBytes);
  _writeU32BE(pic, 0); // description length
  _writeU32BE(pic, 100); // width
  _writeU32BE(pic, 100); // height
  _writeU32BE(pic, 24); // depth
  _writeU32BE(pic, 0); // colors
  _writeU32BE(pic, imageBytes.length);
  pic.add(imageBytes);
  final picBytes = pic.takeBytes();
  file.addByte(0x80 | 6); // isLast=1, type=6
  _writeU24BE(file, picBytes.length);
  file.add(picBytes);

  return file.takeBytes();
}

Uint8List _buildId3v2Sample({
  required int majorVersion,
  required Uint8List imageBytes,
  required String mime,
  String? title,
}) {
  final frames = BytesBuilder();

  if (title != null) {
    final payload = BytesBuilder()
      ..addByte(3) // UTF-8
      ..add(utf8.encode(title));
    final data = payload.takeBytes();
    frames.add(ascii.encode('TIT2'));
    if (majorVersion == 4) {
      _writeSyncSafe32(frames, data.length);
    } else {
      _writeU32BE(frames, data.length);
    }
    frames.add([0, 0]);
    frames.add(data);
  }

  final apic = BytesBuilder()
    ..addByte(0) // ISO-8859-1
    ..add(latin1.encode(mime))
    ..addByte(0) // mime null terminator
    ..addByte(3) // Front cover
    ..addByte(0) // empty description null terminator
    ..add(imageBytes);
  final apicBytes = apic.takeBytes();
  frames.add(ascii.encode('APIC'));
  if (majorVersion == 4) {
    _writeSyncSafe32(frames, apicBytes.length);
  } else {
    _writeU32BE(frames, apicBytes.length);
  }
  frames.add([0, 0]);
  frames.add(apicBytes);

  final body = frames.takeBytes();
  final out = BytesBuilder()
    ..add(ascii.encode('ID3'))
    ..add([majorVersion, 0, 0]);
  _writeSyncSafe32(out, body.length);
  out.add(body);
  return out.takeBytes();
}

void main() {
  group('AudioTagReader.parseFromBytes', () {
    test('extracts FLAC METADATA_BLOCK_PICTURE and VORBIS_COMMENT', () {
      final jpeg = Uint8List.fromList([0xFF, 0xD8, 0xFF, 0xE0, 1, 2, 3, 4, 0xFF, 0xD9]);
      final sample = _buildFlacSample(
        imageBytes: jpeg,
        mime: 'image/jpeg',
        comments: [
          'TITLE=夜曲',
          'ARTIST=周杰伦',
          'ALBUM=十一月的萧邦',
          'LYRICS=[00:01.00]一群嗜血的蚂蚁',
        ],
      );

      final tags = AudioTagReader.parseFromBytes(sample);
      expect(tags, isNotNull);
      expect(tags!.coverMimeType, 'image/jpeg');
      expect(tags.coverBytes, equals(jpeg));
      expect(tags.title, '夜曲');
      expect(tags.artist, '周杰伦');
      expect(tags.album, '十一月的萧邦');
      expect(tags.lyrics, '[00:01.00]一群嗜血的蚂蚁');
    });

    test('extracts MP3 ID3v2.3 APIC and TIT2', () {
      final png = Uint8List.fromList([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]);
      final sample = _buildId3v2Sample(
        majorVersion: 3,
        imageBytes: png,
        mime: 'image/png',
        title: 'ID3v23 Song',
      );

      final tags = AudioTagReader.parseFromBytes(sample);
      expect(tags, isNotNull);
      expect(tags!.coverMimeType, 'image/png');
      expect(tags.coverBytes, equals(png));
      expect(tags.title, 'ID3v23 Song');
    });

    test('extracts MP3 ID3v2.4 APIC with synchsafe frame size', () {
      final img = Uint8List.fromList(List.generate(200, (i) => i & 0xFF));
      final sample = _buildId3v2Sample(
        majorVersion: 4,
        imageBytes: img,
        mime: 'image/jpeg',
        title: 'ID3v24 Song',
      );

      final tags = AudioTagReader.parseFromBytes(sample);
      expect(tags, isNotNull);
      expect(tags!.coverMimeType, 'image/jpeg');
      expect(tags.coverBytes, equals(img));
      expect(tags.title, 'ID3v24 Song');
    });

    test('safely returns null on unknown or truncated bytes', () {
      expect(AudioTagReader.parseFromBytes(Uint8List(0)), isNull);
      expect(AudioTagReader.parseFromBytes(Uint8List.fromList([1, 2, 3, 4, 5, 6, 7, 8, 9, 10])), isNull);
      expect(
        AudioTagReader.parseFromBytes(
          Uint8List.fromList([...ascii.encode('fLaC'), 0x86, 0x01, 0x00, 0x00, 0x01, 0x02]),
        ),
        isNull,
      );
    });
  });
}
