import 'dart:math';

import '../core/network/openlist_api.dart';
import '../core/utils/media_utils.dart';

/// 音乐播放模式枚举。
enum MusicPlayMode {
  /// 列表循环
  sequence,

  /// 单曲循环
  repeatOne,

  /// 随机播放
  shuffle;

  String get label => switch (this) {
        MusicPlayMode.sequence => '列表循环',
        MusicPlayMode.repeatOne => '单曲循环',
        MusicPlayMode.shuffle => '随机播放',
      };

  MusicPlayMode get next => switch (this) {
        MusicPlayMode.sequence => MusicPlayMode.repeatOne,
        MusicPlayMode.repeatOne => MusicPlayMode.shuffle,
        MusicPlayMode.shuffle => MusicPlayMode.sequence,
      };
}

/// 支持的音频文件扩展名集合（全小写、不含前导点）。
const Set<String> kSupportedAudioExtensions = {
  'flac',
  'alac',
  'wav',
  'dsf',
  'dff',
  'ape',
  'mp3',
  'm4a',
  'aac',
  'ogg',
  'opus',
  'wv',
};

/// 支持的同目录专辑封面文件名主干（全小写）。
const Set<String> kCoverFileStems = {'cover', 'folder', 'front'};

/// 支持的专辑封面图片扩展名（全小写、不含前导点）。
const Set<String> kCoverImageExtensions = {'jpg', 'jpeg', 'png', 'webp'};

/// 判断文件名是否为支持的音频格式。
bool isAudioFileName(String fileName) {
  final dot = fileName.lastIndexOf('.');
  if (dot < 0 || dot == fileName.length - 1) return false;
  final ext = fileName.substring(dot + 1).toLowerCase();
  return kSupportedAudioExtensions.contains(ext);
}

/// 判断文件名是否为同目录专辑封面（`cover/folder/front.(jpg|jpeg|png|webp)`）。
bool isAlbumCoverFileName(String fileName) {
  final trimmed = fileName.trim();
  final dot = trimmed.lastIndexOf('.');
  if (dot <= 0 || dot == trimmed.length - 1) return false;
  final stem = trimmed.substring(0, dot).toLowerCase();
  final ext = trimmed.substring(dot + 1).toLowerCase();
  return kCoverFileStems.contains(stem) && kCoverImageExtensions.contains(ext);
}

/// 返回音频文件的标准大写格式标签（如 `FLAC`、`DSD`、`WAV`、`ALAC`、`APE`、`MP3`、`AAC`）。
String audioFormatLabelForFileName(String fileName) {
  final dot = fileName.lastIndexOf('.');
  if (dot < 0 || dot == fileName.length - 1) return 'AUDIO';
  final ext = fileName.substring(dot + 1).toLowerCase();
  return switch (ext) {
    'flac' => 'FLAC',
    'dsf' || 'dff' => 'DSD',
    'wav' => 'WAV',
    'alac' => 'ALAC',
    'ape' => 'APE',
    'mp3' => 'MP3',
    'aac' => 'AAC',
    'm4a' => 'M4A',
    'ogg' => 'OGG',
    'opus' => 'OPUS',
    'wv' => 'WV',
    _ => 'AUDIO',
  };
}

/// 剥离扩展名，返回文件主干名。
String _stripExtension(String fileName) {
  final dot = fileName.lastIndexOf('.');
  if (dot <= 0) return fileName.trim();
  return fileName.substring(0, dot).trim();
}

final RegExp _trailingYearRe = RegExp(r'^(.*?)\s*[\(\[（]((?:19|20)\d{2})[\)\]）]\s*$');
final RegExp _leadingTrackNumRe = RegExp(r'^(\d{1,3})\s*(?:[-–—.]|\s)\s*(.+)$');

/// 解析专辑目录名（兼容 `歌手 - 专辑名 (年份)`、`歌手 - 专辑名`、`专辑名 (年份)` 等命名）。
({String title, String artist, int? year}) parseAlbumDirName(String rawDirName) {
  var name = rawDirName.trim();
  if (name.isEmpty) {
    return (title: '未知专辑', artist: '', year: null);
  }

  int? year;
  final yearMatch = _trailingYearRe.firstMatch(name);
  if (yearMatch != null) {
    final candidateTitle = (yearMatch.group(1) ?? '').trim();
    final candidateYear = int.tryParse(yearMatch.group(2) ?? '');
    if (candidateTitle.isNotEmpty) {
      name = candidateTitle;
      year = candidateYear;
    }
  }

  // 按 " - " 分隔 `歌手 - 专辑名`
  final sepIdx = name.indexOf(' - ');
  if (sepIdx > 0 && sepIdx + 3 < name.length) {
    final artist = name.substring(0, sepIdx).trim();
    final title = name.substring(sepIdx + 3).trim();
    if (artist.isNotEmpty && title.isNotEmpty) {
      return (title: title, artist: artist, year: year);
    }
  }

  return (title: name, artist: '', year: year);
}

/// 解析音频文件名（兼容 `01 - 歌手 - 歌名.flac`、`01. 歌名.flac`、`歌手 - 歌名.flac`）。
({int? trackNumber, String title, String artist}) parseTrackFileName(
  String fileName, {
  String fallbackArtist = '',
}) {
  var stem = _stripExtension(fileName);
  if (stem.isEmpty) {
    return (trackNumber: null, title: fileName, artist: fallbackArtist);
  }

  int? trackNumber;
  final numMatch = _leadingTrackNumRe.firstMatch(stem);
  if (numMatch != null) {
    final parsedNum = int.tryParse(numMatch.group(1) ?? '');
    final rest = (numMatch.group(2) ?? '').trim();
    // 防止误拆纯年份开头如 "2024 巡演"
    if (parsedNum != null && parsedNum <= 999 && rest.isNotEmpty) {
      trackNumber = parsedNum;
      stem = rest;
    }
  }

  // 支持 `歌手 - 歌名`（仅当存在明确 " - " 分隔符时拆分）
  final sepIdx = stem.indexOf(' - ');
  if (sepIdx > 0 && sepIdx + 3 < stem.length) {
    final artist = stem.substring(0, sepIdx).trim();
    final title = stem.substring(sepIdx + 3).trim();
    if (artist.isNotEmpty && title.isNotEmpty) {
      return (trackNumber: trackNumber, title: title, artist: artist);
    }
  }

  return (trackNumber: trackNumber, title: stem, artist: fallbackArtist);
}

/// 从格式参数列表计算专辑代表性无损质量徽标。
String pickAlbumQualityBadge(Iterable<String> formatLabels) {
  const priority = [
    'DSD',
    'FLAC',
    'ALAC',
    'APE',
    'WAV',
    'WV',
    'M4A',
    'AAC',
    'OPUS',
    'OGG',
    'MP3',
  ];
  final present = formatLabels.map((e) => e.toUpperCase()).toSet();
  for (final fmt in priority) {
    if (present.contains(fmt)) return fmt;
  }
  return present.isNotEmpty ? present.first : 'AUDIO';
}

/// 将 mpv 的 `audio-params` 格式化为简洁胶囊文案（如 `24-bit / 96 kHz` 或 `44.1 kHz`）。
String formatAudioParamsSummary({
  String? sampleFormat,
  int? sampleRateHz,
  required String fallbackLabel,
}) {
  String? rateText;
  if (sampleRateHz != null && sampleRateHz > 0) {
    final khz = sampleRateHz / 1000.0;
    final formatted = khz == khz.roundToDouble()
        ? khz.round().toString()
        : khz.toStringAsFixed(1);
    rateText = '$formatted kHz';
  }

  final fmt = (sampleFormat ?? '').trim().toLowerCase();
  String? bitText;
  if (fmt == 's16' || fmt == 's16p') {
    bitText = '16-bit';
  } else if (fmt == 's24' || fmt == 's24p') {
    bitText = '24-bit';
  } else if (fmt == 's32' || fmt == 's32p') {
    bitText = '32-bit';
  } else if (fmt == 'u8' || fmt == 'u8p') {
    bitText = '8-bit';
  }

  if (bitText != null && rateText != null) {
    return '$bitText / $rateText';
  }
  if (rateText != null) {
    return rateText;
  }
  return fallbackLabel;
}

/// 根据当前下标与播放模式计算下一首下标（纯函数，便于单测）。
int resolveNextTrackIndex({
  required int queueLength,
  required int currentIndex,
  required MusicPlayMode mode,
  bool autoAdvance = false,
  Random? random,
}) {
  if (queueLength <= 0) return -1;
  if (queueLength == 1) return 0;
  final safeCurrent = currentIndex.clamp(0, queueLength - 1);

  if (mode == MusicPlayMode.repeatOne && autoAdvance) {
    return safeCurrent;
  }
  if (mode == MusicPlayMode.shuffle) {
    final rng = random ?? Random();
    final offset = 1 + rng.nextInt(queueLength - 1);
    return (safeCurrent + offset) % queueLength;
  }
  return (safeCurrent + 1) % queueLength;
}

/// 根据当前下标与播放模式计算上一首下标（纯函数，便于单测）。
int resolvePreviousTrackIndex({
  required int queueLength,
  required int currentIndex,
  required MusicPlayMode mode,
  Random? random,
}) {
  if (queueLength <= 0) return -1;
  if (queueLength == 1) return 0;
  final safeCurrent = currentIndex.clamp(0, queueLength - 1);

  if (mode == MusicPlayMode.shuffle) {
    final rng = random ?? Random();
    final offset = 1 + rng.nextInt(queueLength - 1);
    return (safeCurrent + offset) % queueLength;
  }
  return (safeCurrent - 1 + queueLength) % queueLength;
}

/// 单曲模型。
class MusicTrack {
  /// 归一化 OpenList 文件路径（全局主键）。
  final String filePath;
  final String fileName;
  final String title;
  final String artist;
  final String album;
  final String albumDir;
  final int sizeBytes;
  final String formatLabel;
  final String? coverPath;
  final String? lrcPath;

  const MusicTrack({
    required this.filePath,
    required this.fileName,
    required this.title,
    required this.artist,
    required this.album,
    required this.albumDir,
    required this.sizeBytes,
    required this.formatLabel,
    this.coverPath,
    this.lrcPath,
  });

  factory MusicTrack.fromFile({
    required String filePath,
    required String fileName,
    required int sizeBytes,
    String? albumDir,
    String? albumTitle,
    String? albumArtist,
    String? coverPath,
    String? lrcPath,
  }) {
    final normPath = LocalAppState.normalizePath(filePath);
    final normDir = LocalAppState.normalizePath(
      albumDir ?? MediaUtils.parentPath(normPath),
    );
    final resolvedFileName = fileName.trim().isNotEmpty
        ? fileName.trim()
        : MediaUtils.fileNameFromPath(normPath);

    final dirName = normDir == '/' ? '' : MediaUtils.fileNameFromPath(normDir);
    final parsedDir = dirName.isNotEmpty
        ? parseAlbumDirName(dirName)
        : (title: '单曲', artist: '', year: null);

    final resolvedAlbum = (albumTitle != null && albumTitle.trim().isNotEmpty)
        ? albumTitle.trim()
        : parsedDir.title;
    final fallbackArtist = (albumArtist != null && albumArtist.trim().isNotEmpty)
        ? albumArtist.trim()
        : parsedDir.artist;
    final parsedTrack = parseTrackFileName(
      resolvedFileName,
      fallbackArtist: fallbackArtist,
    );

    return MusicTrack(
      filePath: normPath,
      fileName: resolvedFileName,
      title: parsedTrack.title,
      artist: parsedTrack.artist,
      album: resolvedAlbum,
      albumDir: normDir,
      sizeBytes: sizeBytes < 0 ? 0 : sizeBytes,
      formatLabel: audioFormatLabelForFileName(resolvedFileName),
      coverPath: (coverPath != null && coverPath.trim().isNotEmpty)
          ? LocalAppState.normalizePath(coverPath)
          : null,
      lrcPath: (lrcPath != null && lrcPath.trim().isNotEmpty)
          ? LocalAppState.normalizePath(lrcPath)
          : null,
    );
  }

  MusicTrack copyWith({
    String? title,
    String? artist,
    String? album,
    String? albumDir,
    int? sizeBytes,
    String? formatLabel,
    String? coverPath,
    bool clearCoverPath = false,
    String? lrcPath,
    bool clearLrcPath = false,
  }) {
    return MusicTrack(
      filePath: filePath,
      fileName: fileName,
      title: title ?? this.title,
      artist: artist ?? this.artist,
      album: album ?? this.album,
      albumDir: albumDir ?? this.albumDir,
      sizeBytes: sizeBytes ?? this.sizeBytes,
      formatLabel: formatLabel ?? this.formatLabel,
      coverPath: clearCoverPath ? null : (coverPath ?? this.coverPath),
      lrcPath: clearLrcPath ? null : (lrcPath ?? this.lrcPath),
    );
  }

  Map<String, dynamic> toJson() => {
        'file_path': filePath,
        'file_name': fileName,
        'title': title,
        'artist': artist,
        'album': album,
        'album_dir': albumDir,
        'size_bytes': sizeBytes,
        'format_label': formatLabel,
        if (coverPath != null && coverPath!.isNotEmpty) 'cover_path': coverPath,
        if (lrcPath != null && lrcPath!.isNotEmpty) 'lrc_path': lrcPath,
      };

  factory MusicTrack.fromJson(Map<String, dynamic> json) {
    final normPath = LocalAppState.normalizePath(
      (json['file_path'] as String?) ?? '/',
    );
    final fileName = (json['file_name'] as String?)?.trim() ??
        MediaUtils.fileNameFromPath(normPath);
    final normDir = LocalAppState.normalizePath(
      (json['album_dir'] as String?) ?? MediaUtils.parentPath(normPath),
    );
    final rawCover = (json['cover_path'] as String?)?.trim();
    final rawLrc = (json['lrc_path'] as String?)?.trim();
    return MusicTrack(
      filePath: normPath,
      fileName: fileName,
      title: (json['title'] as String?)?.trim().isNotEmpty == true
          ? (json['title'] as String).trim()
          : _stripExtension(fileName),
      artist: (json['artist'] as String?)?.trim() ?? '',
      album: (json['album'] as String?)?.trim() ?? '单曲',
      albumDir: normDir,
      sizeBytes: (json['size_bytes'] as num?)?.toInt() ?? 0,
      formatLabel: (json['format_label'] as String?)?.trim().isNotEmpty == true
          ? (json['format_label'] as String).trim()
          : audioFormatLabelForFileName(fileName),
      coverPath: (rawCover != null && rawCover.isNotEmpty)
          ? LocalAppState.normalizePath(rawCover)
          : null,
      lrcPath: (rawLrc != null && rawLrc.isNotEmpty)
          ? LocalAppState.normalizePath(rawLrc)
          : null,
    );
  }

  @override
  bool operator ==(Object other) =>
      identical(this, other) ||
      other is MusicTrack && other.filePath == filePath;

  @override
  int get hashCode => filePath.hashCode;
}

/// 子目录入口模型（用于 `/音乐` 单层懒加载视图）。
class MusicFolderEntry {
  final String name;
  final String dirPath;
  final String title;
  final String artist;
  final int? year;

  const MusicFolderEntry({
    required this.name,
    required this.dirPath,
    required this.title,
    required this.artist,
    this.year,
  });

  factory MusicFolderEntry.fromDir({
    required String dirPath,
    required String name,
  }) {
    final normDir = LocalAppState.normalizePath(dirPath);
    final parsed = parseAlbumDirName(name);
    return MusicFolderEntry(
      name: name,
      dirPath: normDir,
      title: parsed.title,
      artist: parsed.artist,
      year: parsed.year,
    );
  }
}

/// 专辑模型（按目录聚合，曲目默认自然排序）。
class MusicAlbum {
  final String dirPath;
  final String title;
  final String artist;
  final String? coverPath;
  final List<MusicTrack> tracks;
  final String qualityBadge;

  MusicAlbum({
    required String dirPath,
    required this.title,
    required this.artist,
    this.coverPath,
    required List<MusicTrack> tracks,
    String? qualityBadge,
  })  : dirPath = LocalAppState.normalizePath(dirPath),
        tracks = List.unmodifiable(
          List<MusicTrack>.from(tracks)
            ..sort((a, b) => MediaUtils.naturalCompare(a.fileName, b.fileName)),
        ),
        qualityBadge = (qualityBadge != null && qualityBadge.trim().isNotEmpty)
            ? qualityBadge.trim()
            : pickAlbumQualityBadge(tracks.map((t) => t.formatLabel));
}
