import '../core/network/openlist_api.dart';
import '../core/utils/media_utils.dart';
import 'catalog_models.dart';

/// 播放器与选集面板统一的剧集条目模型（保留真实 `filePath` 与 `episodeNumber`）。
class PlayerEpisodeItem {
  final String filePath;
  final String fileName;
  final int sizeBytes;
  /// `> 0` 表示来自索引的真实集号；`<= 0` 表示缺失，展示时回退 `index + 1`。
  final int episodeNumber;
  final String title;
  final int seasonNumber;

  const PlayerEpisodeItem({
    required this.filePath,
    required this.fileName,
    this.sizeBytes = 0,
    this.episodeNumber = 0,
    this.title = '',
    this.seasonNumber = 0,
  });

  String get normalizedPath => LocalAppState.normalizePath(filePath);

  String get displayName => fileName.isNotEmpty
      ? fileName
      : MediaUtils.fileNameFromPath(normalizedPath);

  /// 优先返回真实集号（`> 0`），否则回退列表下标 `index + 1`。
  int displayNumber(int index) => episodeNumber > 0 ? episodeNumber : index + 1;

  OpenListEntry toOpenListEntry() => OpenListEntry(
        name: displayName,
        size: sizeBytes,
        isDir: false,
        modified: '',
        type: 0,
      );

  PlayerEpisodeItem copyWith({
    String? filePath,
    String? fileName,
    int? sizeBytes,
    int? episodeNumber,
    String? title,
    int? seasonNumber,
  }) =>
      PlayerEpisodeItem(
        filePath: filePath ?? this.filePath,
        fileName: fileName ?? this.fileName,
        sizeBytes: sizeBytes ?? this.sizeBytes,
        episodeNumber: episodeNumber ?? this.episodeNumber,
        title: title ?? this.title,
        seasonNumber: seasonNumber ?? this.seasonNumber,
      );

  factory PlayerEpisodeItem.fromCatalogEpisode(
    CatalogEpisode episode, {
    int seasonNumber = 0,
  }) {
    final normPath = episode.normalizedPath;
    final name = episode.fileName.isNotEmpty
        ? episode.fileName
        : MediaUtils.fileNameFromPath(normPath);
    return PlayerEpisodeItem(
      filePath: normPath,
      fileName: name,
      sizeBytes: episode.sizeBytes,
      episodeNumber: episode.episodeNumber,
      title: episode.title,
      seasonNumber: seasonNumber,
    );
  }

  factory PlayerEpisodeItem.fromOpenListEntry(
    OpenListEntry entry, {
    required String dirPath,
  }) {
    final normDir = LocalAppState.normalizePath(dirPath);
    final prefix = normDir == '/' ? '' : normDir;
    final normPath = LocalAppState.normalizePath('$prefix/${entry.name}');
    return PlayerEpisodeItem(
      filePath: normPath,
      fileName: entry.name,
      sizeBytes: entry.size,
      episodeNumber: 0,
      title: MediaUtils.splitName(entry.name).stem,
      seasonNumber: 0,
    );
  }

  /// 按归一化 `filePath` 查找当前集下标；未找到返回 `-1`。
  static int findIndexByPath(
    List<PlayerEpisodeItem> episodes,
    String filePath,
  ) {
    final target = LocalAppState.normalizePath(filePath);
    return episodes.indexWhere((e) => e.normalizedPath == target);
  }

  /// 计算列表中重复出现的有效集号（仅统计 `episodeNumber > 0`）。
  static Set<int> findDuplicateEpisodeNumbers(
    Iterable<PlayerEpisodeItem> episodes,
  ) {
    final counts = <int, int>{};
    for (final ep in episodes) {
      if (ep.episodeNumber <= 0) continue;
      counts[ep.episodeNumber] = (counts[ep.episodeNumber] ?? 0) + 1;
    }
    return {
      for (final entry in counts.entries)
        if (entry.value > 1) entry.key,
    };
  }

  /// 计算 `CatalogEpisode` 列表中重复出现的有效集号（仅统计 `episodeNumber > 0`）。
  static Set<int> findDuplicateCatalogEpisodeNumbers(
    Iterable<CatalogEpisode> episodes,
  ) {
    final counts = <int, int>{};
    for (final ep in episodes) {
      if (ep.episodeNumber <= 0) continue;
      counts[ep.episodeNumber] = (counts[ep.episodeNumber] ?? 0) + 1;
    }
    return {
      for (final entry in counts.entries)
        if (entry.value > 1) entry.key,
    };
  }
}
