import '../core/utils/media_utils.dart';
import 'source_config.dart';
import '../core/network/openlist_api.dart';

/// `rw_catalog.json` v1 协议单集模型。
class CatalogEpisode {
  final int episodeNumber;
  final String title;
  final String filePath;
  final String fileName;
  final int sizeBytes;
  final List<String> qualityBadges;

  const CatalogEpisode({
    required this.episodeNumber,
    required this.title,
    required this.filePath,
    required this.fileName,
    this.sizeBytes = 0,
    this.qualityBadges = const [],
  });

  String get normalizedPath => LocalAppState.normalizePath(filePath);

  String? get primaryQualityBadge {
    if (qualityBadges.isNotEmpty) return qualityBadges.first;
    return MediaUtils.detectQualityBadge(fileName);
  }

  OpenListEntry toOpenListEntry() => OpenListEntry(
        name: fileName.isNotEmpty
            ? fileName
            : MediaUtils.fileNameFromPath(normalizedPath),
        size: sizeBytes,
        isDir: false,
        modified: '',
        type: 0,
      );

  static CatalogEpisode? tryFromJson(dynamic raw) {
    if (raw is! Map) return null;
    final json = raw.cast<String, dynamic>();
    final rawPath = _asString(json['file_path']);
    if (rawPath.isEmpty) return null;
    final normPath = LocalAppState.normalizePath(rawPath);
    final rawName = _asString(json['file_name']);
    final fileName =
        rawName.isNotEmpty ? rawName : MediaUtils.fileNameFromPath(normPath);
    final epNum = _asInt(json['episode_number']);
    final rawTitle = _asString(json['title']);
    return CatalogEpisode(
      episodeNumber: epNum,
      title: rawTitle.isNotEmpty
          ? rawTitle
          : (epNum > 0 ? '第 $epNum 集' : MediaUtils.splitName(fileName).stem),
      filePath: normPath,
      fileName: fileName,
      sizeBytes: _asInt(json['size_bytes']),
      qualityBadges: _asStringList(json['quality_badges']),
    );
  }
}

/// `rw_catalog.json` v1 协议分季模型。
class CatalogSeason {
  final int seasonNumber;
  final String name;
  final List<CatalogEpisode> episodes;

  const CatalogSeason({
    required this.seasonNumber,
    required this.name,
    this.episodes = const [],
  });

  static CatalogSeason? tryFromJson(dynamic raw, {int fallbackIndex = 1}) {
    if (raw is! Map) return null;
    final json = raw.cast<String, dynamic>();
    final rawEpisodes = json['episodes'];
    final episodes = <CatalogEpisode>[];
    if (rawEpisodes is List) {
      for (final item in rawEpisodes) {
        final ep = CatalogEpisode.tryFromJson(item);
        if (ep != null) episodes.add(ep);
      }
    }
    episodes.sort((a, b) {
      if (a.episodeNumber > 0 &&
          b.episodeNumber > 0 &&
          a.episodeNumber != b.episodeNumber) {
        return a.episodeNumber.compareTo(b.episodeNumber);
      }
      return MediaUtils.naturalCompare(a.fileName, b.fileName);
    });
    final seasonNum = _asInt(json['season_number'], fallback: fallbackIndex);
    final rawName = _asString(json['name']);
    return CatalogSeason(
      seasonNumber: seasonNum,
      name: rawName.isNotEmpty ? rawName : '第 $seasonNum 季',
      episodes: List.unmodifiable(episodes),
    );
  }
}

/// `rw_catalog.json` v1 协议影片/剧集/动漫条目模型。
class CatalogItem {
  final String id;
  /// `'movie'` | `'series'` | `'anime'`
  final String mediaType;
  final String title;
  final String originalTitle;
  final int? year;
  final double? rating;
  final List<String> genres;
  final String region;
  final String overview;
  final String? poster;
  final String? backdrop;
  final List<String> qualityBadges;
  /// `'rolling'` | `'permanent'` | `'normal'`
  final String pool;
  final DateTime? addedAt;
  final String? dirPath;
  final String? filePath;
  final int sizeBytes;
  final List<CatalogSeason> seasons;
  /// `'completed'` | `'ongoing'` | `'filling'` | `null`（剧集更新状态）
  final String? seriesStatus;
  /// 后端标注的总集数（对应 `total_episodes`），区别于本地已入库集数 [totalEpisodes]。
  final int? remoteTotalEpisodes;
  /// 后端生成的集数文案（例如 `"全 24 集"`、`"更至 15 集"`、`"已收 20/24 集"`）。
  final String? episodeBadge;
  /// TMDB 每季总集数映射（`seasonNumber -> episodeCount`，来自 `tmdb_season_counts`）。
  final Map<int, int> tmdbSeasonCounts;

  const CatalogItem({
    required this.id,
    required this.mediaType,
    required this.title,
    this.originalTitle = '',
    this.year,
    this.rating,
    this.genres = const [],
    this.region = '',
    this.overview = '',
    this.poster,
    this.backdrop,
    this.qualityBadges = const [],
    this.pool = 'normal',
    this.addedAt,
    this.dirPath,
    this.filePath,
    this.sizeBytes = 0,
    this.seasons = const [],
    this.seriesStatus,
    this.remoteTotalEpisodes,
    this.episodeBadge,
    this.tmdbSeasonCounts = const {},
  });

  bool get isSingleVideo =>
      seasons.isEmpty && filePath != null && filePath!.isNotEmpty;
  bool get isMovie => mediaType == 'movie' || isSingleVideo;
  bool get isSeriesLike =>
      (mediaType == 'series' || mediaType == 'anime') && !isSingleVideo;

  int get totalEpisodes {
    var total = 0;
    for (final s in seasons) {
      total += s.episodes.length;
    }
    return total;
  }

  List<CatalogEpisode> get allEpisodes => [
        for (final s in seasons) ...s.episodes,
      ];

  String? get primaryQualityBadge {
    if (qualityBadges.isNotEmpty) return qualityBadges.first;
    final fp = filePath ?? '';
    if (fp.isNotEmpty) {
      return MediaUtils.detectQualityBadge(MediaUtils.fileNameFromPath(fp));
    }
    for (final s in seasons) {
      for (final e in s.episodes) {
        final b = e.primaryQualityBadge;
        if (b != null) return b;
      }
    }
    return null;
  }

  String? get poolLabel => switch (pool) {
        'permanent' => '永久收藏',
        'rolling' => '滚动库',
        _ => null,
      };

  /// 剧集状态中文标签（仅对 `completed` / `ongoing` / `filling` 返回文案）。
  String? get seriesStatusLabel => switch (seriesStatus) {
        'ongoing' => '连载中',
        'completed' => '已完结',
        'filling' => '补齐中',
        _ => null,
      };

  CatalogSeason? get _latestNonEmptySeason {
    for (var i = seasons.length - 1; i >= 0; i--) {
      if (seasons[i].episodes.isNotEmpty) return seasons[i];
    }
    return null;
  }

  int _latestEpisodeNumber(CatalogSeason season) {
    var maxEp = 0;
    for (final ep in season.episodes) {
      if (ep.episodeNumber > maxEp) maxEp = ep.episodeNumber;
    }
    return maxEp > 0 ? maxEp : season.episodes.length;
  }

  bool get _isMultiSeasonUpdating =>
      seasons.length > 1 &&
      (seriesStatus == 'ongoing' || seriesStatus == 'filling') &&
      _latestNonEmptySeason != null;

  /// 海报卡片未观看时的集数胶囊文案：
  /// - 多季连载/补齐中：显示 `更至第 X 季第 Y 集`；
  /// - 其他情况优先 `episode_badge`，平滑回退「共 XX 集」。
  String? get posterEpisodeBadgeLabel {
    if (_isMultiSeasonUpdating) {
      final lastSeason = _latestNonEmptySeason!;
      final lastEp = _latestEpisodeNumber(lastSeason);
      return '更至第 ${lastSeason.seasonNumber} 季第 $lastEp 集';
    }
    final badge = episodeBadge?.trim();
    if (badge != null && badge.isNotEmpty) return badge;
    if (totalEpisodes > 0) return '共 $totalEpisodes 集';
    return null;
  }

  /// 详情页动态集数文案：
  /// - 多季连载/补齐中：有当季总集数且未齐时显示 `更至第 X 季第 Y / Z 集`，否则 `更至第 X 季第 Y 集`；
  /// - 单季 `ongoing` 且 `total_episodes > localEps` 时显示 `更至 {localEps} / {total_episodes} 集`；
  /// - 否则优先使用 `episode_badge`，平滑回退「共 {localEps} 集」。
  String? get detailEpisodeCountLabel {
    if (_isMultiSeasonUpdating) {
      final lastSeason = _latestNonEmptySeason!;
      final lastEp = _latestEpisodeNumber(lastSeason);
      final seasonTotal = tmdbSeasonCounts[lastSeason.seasonNumber];
      if (seasonTotal != null && seasonTotal > lastEp) {
        return '更至第 ${lastSeason.seasonNumber} 季第 $lastEp / $seasonTotal 集';
      }
      return '更至第 ${lastSeason.seasonNumber} 季第 $lastEp 集';
    }
    final localEps = totalEpisodes;
    final total = remoteTotalEpisodes;
    if (seriesStatus == 'ongoing' && total != null && total > localEps) {
      return '更至 $localEps / $total 集';
    }
    final badge = episodeBadge?.trim();
    if (badge != null && badge.isNotEmpty) return badge;
    if (localEps > 0) return '共 $localEps 集';
    return null;
  }

  /// 详情页多季选集栏当前季的集数/进度胶囊文案。
  String seasonCountBadgeLabel(CatalogSeason season) {
    final localCount = season.episodes.length;
    final seasonTotal = tmdbSeasonCounts[season.seasonNumber];
    if (seasonTotal != null && seasonTotal > localCount) {
      return '更至 $localCount / $seasonTotal 集';
    }
    return '共 $localCount 集';
  }

  /// 用于本地收藏的主路径（电影收藏 `file_path`，剧集/动漫收藏 `dir_path`）。
  String? get favoritePath {
    if (isMovie && filePath != null && filePath!.isNotEmpty) {
      return LocalAppState.normalizePath(filePath!);
    }
    if (dirPath != null && dirPath!.isNotEmpty) {
      return LocalAppState.normalizePath(dirPath!);
    }
    if (filePath != null && filePath!.isNotEmpty) {
      return LocalAppState.normalizePath(filePath!);
    }
    final firstEp = allEpisodes.firstOrNull;
    if (firstEp != null) {
      return MediaUtils.parentPath(firstEp.normalizedPath);
    }
    return null;
  }

  bool get favoriteIsDir {
    if (isMovie && filePath != null && filePath!.isNotEmpty) return false;
    return true;
  }

  /// 判断本地收藏记录是否对应当前条目。
  ///
  /// - 默认匹配 [favoritePath]；
  /// - 对单文件动漫剧场版额外兼容旧协议遗留的独立 `dir_path` 收藏。
  bool matchesFavorite(FavoriteEntry fav, {bool allowLegacyDirPath = true}) {
    final normFav = LocalAppState.normalizePath(fav.path);
    if (normFav == '/') return false;
    final primary = favoritePath;
    if (primary != null && normFav == primary) return true;
    if (allowLegacyDirPath && isSingleVideo && mediaType == 'anime') {
      final rawDir = dirPath?.trim() ?? '';
      if (rawDir.isNotEmpty) {
        final normDir = LocalAppState.normalizePath(rawDir);
        if (normDir != '/' && normFav == normDir) return true;
      }
    }
    return false;
  }

  /// 归一化后的纯中文题材列表（去重且保留原始顺序，兼容旧缓存中的英文 TMDB 标签）。
  List<String> get displayGenres => RwCatalog.normalizeGenres(genres);

  bool matchesQuery(String lowerQuery) {
    if (lowerQuery.isEmpty) return true;
    if (title.toLowerCase().contains(lowerQuery)) return true;
    if (originalTitle.toLowerCase().contains(lowerQuery)) return true;
    if (region.isNotEmpty && region.toLowerCase().contains(lowerQuery)) {
      return true;
    }
    for (final g in displayGenres) {
      if (g.toLowerCase().contains(lowerQuery)) return true;
    }
    return false;
  }

  static CatalogItem? tryFromJson(dynamic raw) {
    if (raw is! Map) return null;
    final json = raw.cast<String, dynamic>();
    final title = _asString(json['title']);
    final originalTitle = _asString(json['original_title']);
    final rawFilePath = _asString(json['file_path']);
    final rawDirPath = _asString(json['dir_path']);
    final displayTitle = title.isNotEmpty
        ? title
        : (originalTitle.isNotEmpty
            ? originalTitle
            : (rawFilePath.isNotEmpty
                ? MediaUtils.splitName(MediaUtils.fileNameFromPath(rawFilePath))
                    .stem
                : (rawDirPath.isNotEmpty
                    ? MediaUtils.fileNameFromPath(rawDirPath)
                    : '')));
    if (displayTitle.isEmpty) return null;

    final rawType = _asString(json['media_type']).toLowerCase();
    final mediaType = switch (rawType) {
      'movie' || 'film' => 'movie',
      'anime' => 'anime',
      'series' || 'tv' || 'show' => 'series',
      _ => (json['seasons'] is List && (json['seasons'] as List).isNotEmpty)
          ? 'series'
          : 'movie',
    };

    final rawPool = _asString(json['pool']).toLowerCase();
    final pool = switch (rawPool) {
      'rolling' => 'rolling',
      'permanent' => 'permanent',
      _ => 'normal',
    };

    final rawSeasons = json['seasons'];
    final seasons = <CatalogSeason>[];
    if (rawSeasons is List) {
      for (var i = 0; i < rawSeasons.length; i++) {
        final s = CatalogSeason.tryFromJson(rawSeasons[i], fallbackIndex: i + 1);
        if (s != null) seasons.add(s);
      }
    }
    seasons.sort((a, b) => a.seasonNumber.compareTo(b.seasonNumber));

    final rawYear = json['year'];
    final year = rawYear is num
        ? rawYear.toInt()
        : int.tryParse(_asString(rawYear));
    final rawRating = json['rating'];
    final rating = rawRating is num
        ? rawRating.toDouble()
        : double.tryParse(_asString(rawRating));
    final rawAddedAt = _asString(json['added_at']);
    final addedAt =
        rawAddedAt.isNotEmpty ? DateTime.tryParse(rawAddedAt) : null;
    final rawPoster = _asString(json['poster']);
    final rawBackdrop = _asString(json['backdrop']);
    final rawId = _asString(json['id']);
    final rawSeriesStatus = _asString(json['series_status']).toLowerCase();
    final seriesStatus = switch (rawSeriesStatus) {
      'completed' || 'ongoing' || 'filling' => rawSeriesStatus,
      _ => null,
    };
    final rawTotalEpisodes = json['total_episodes'];
    final parsedTotalEpisodes = rawTotalEpisodes is num
        ? rawTotalEpisodes.toInt()
        : int.tryParse(_asString(rawTotalEpisodes));
    final remoteTotalEpisodes =
        (parsedTotalEpisodes != null && parsedTotalEpisodes > 0)
            ? parsedTotalEpisodes
            : null;
    final rawEpisodeBadge = _asString(json['episode_badge']);
    final episodeBadge = rawEpisodeBadge.isNotEmpty ? rawEpisodeBadge : null;
    final rawSeasonCounts = json['tmdb_season_counts'];
    final seasonCounts = <int, int>{};
    if (rawSeasonCounts is Map) {
      for (final entry in rawSeasonCounts.entries) {
        final sNum = entry.key is num
            ? (entry.key as num).toInt()
            : int.tryParse(entry.key.toString());
        final count = entry.value is num
            ? (entry.value as num).toInt()
            : int.tryParse(entry.value?.toString() ?? '');
        if (sNum != null && sNum > 0 && count != null && count > 0) {
          seasonCounts[sNum] = count;
        }
      }
    }

    return CatalogItem(
      id: rawId.isNotEmpty ? rawId : '$mediaType:${rawDirPath.isNotEmpty ? rawDirPath : rawFilePath}:$displayTitle',
      mediaType: mediaType,
      title: displayTitle,
      originalTitle: originalTitle,
      year: (year != null && year > 0) ? year : null,
      rating: (rating != null && rating > 0) ? rating : null,
      genres: List.unmodifiable(
        RwCatalog.normalizeGenres(_asStringList(json['genres'])),
      ),
      region: _asString(json['region']),
      overview: _asString(json['overview']),
      poster: rawPoster.isNotEmpty ? rawPoster : null,
      backdrop: rawBackdrop.isNotEmpty ? rawBackdrop : null,
      qualityBadges: List.unmodifiable(_asStringList(json['quality_badges'])),
      pool: pool,
      addedAt: addedAt,
      dirPath: rawDirPath.isNotEmpty
          ? LocalAppState.normalizePath(rawDirPath)
          : null,
      filePath: rawFilePath.isNotEmpty
          ? LocalAppState.normalizePath(rawFilePath)
          : null,
      sizeBytes: _asInt(json['size_bytes']),
      seasons: List.unmodifiable(seasons),
      seriesStatus: seriesStatus,
      remoteTotalEpisodes: remoteTotalEpisodes,
      episodeBadge: episodeBadge,
      tmdbSeasonCounts: Map.unmodifiable(seasonCounts),
    );
  }
}

/// 续播匹配结果。
class CatalogResumeInfo {
  final CatalogItem item;
  final CatalogSeason? season;
  final CatalogEpisode? episode;
  final PlaybackProgress progress;

  const CatalogResumeInfo({
    required this.item,
    this.season,
    this.episode,
    required this.progress,
  });

  double get ratio => progress.durationMs > 0
      ? (progress.positionMs / progress.durationMs).clamp(0.0, 1.0)
      : 0.0;

  bool get isCompleted => RwCatalog.isCompleted(progress);
}

/// `rw_catalog.json` v1 只读索引根模型。
class RwCatalog {
  final int version;
  final DateTime? generatedAt;
  final String imageBaseUrl;
  final List<CatalogItem> items;
  final Uri? catalogUri;

  const RwCatalog({
    this.version = 1,
    this.generatedAt,
    this.imageBaseUrl = '',
    this.items = const [],
    this.catalogUri,
  });

  static const RwCatalog empty = RwCatalog();

  bool get isEmpty => items.isEmpty;
  bool get isNotEmpty => items.isNotEmpty;

  RwCatalog copyWith({Uri? catalogUri}) => RwCatalog(
        version: version,
        generatedAt: generatedAt,
        imageBaseUrl: imageBaseUrl,
        items: items,
        catalogUri: catalogUri ?? this.catalogUri,
      );

  /// 宽容反序列化 `rw_catalog.json` v1（单条异常条目自动跳过，不影响整库）。
  factory RwCatalog.fromJson(
    Map<String, dynamic> json, {
    Uri? catalogUri,
  }) {
    final rawItems = json['items'];
    final parsed = <CatalogItem>[];
    if (rawItems is List) {
      for (final raw in rawItems) {
        final item = CatalogItem.tryFromJson(raw);
        if (item != null) parsed.add(item);
      }
    }
    final rawGenAt = _asString(json['generated_at']);
    return RwCatalog(
      version: _asInt(json['version'], fallback: 1),
      generatedAt: rawGenAt.isNotEmpty ? DateTime.tryParse(rawGenAt) : null,
      imageBaseUrl: _asString(json['image_base_url']),
      items: List.unmodifiable(parsed),
      catalogUri: catalogUri,
    );
  }

  /// 解析海报或背景图完整 URL：
  /// 1. 若 `raw` 已是 `http://` / `https://` 完整地址，直接返回；
  /// 2. 否则拼接 `imageBaseUrl`；若 `imageBaseUrl` 本身是相对路径（如 `/images/`），
  ///    基于 `catalogUri`（默认取当前对象的 `this.catalogUri`）的 origin 自动补全。
  String? resolveImageUrl(String? raw, {Uri? catalogUri}) {
    final trimmed = raw?.trim() ?? '';
    if (trimmed.isEmpty) return null;
    if (_isAbsoluteHttpUrl(trimmed)) return trimmed;

    final effectiveCatalogUri = catalogUri ?? this.catalogUri;
    final base = imageBaseUrl.trim();
    final relPath = trimmed.startsWith('/') ? trimmed.substring(1) : trimmed;

    if (base.isNotEmpty) {
      if (_isAbsoluteHttpUrl(base)) {
        final normalizedBase = base.endsWith('/') ? base : '$base/';
        final baseUri = Uri.tryParse(normalizedBase);
        if (baseUri == null) return null;
        return baseUri.resolve(relPath).toString();
      }
      if (effectiveCatalogUri != null) {
        final baseWithSlash = base.endsWith('/') ? base : '$base/';
        final Uri baseUri;
        if (baseWithSlash.startsWith('/')) {
          baseUri = Uri(
            scheme: effectiveCatalogUri.scheme,
            host: effectiveCatalogUri.host,
            port: effectiveCatalogUri.hasPort ? effectiveCatalogUri.port : null,
            path: baseWithSlash,
          );
        } else {
          baseUri = effectiveCatalogUri.resolve(baseWithSlash);
        }
        return baseUri.resolve(relPath).toString();
      }
      return null;
    }

    if (effectiveCatalogUri != null) {
      return effectiveCatalogUri.resolve(trimmed).toString();
    }
    return null;
  }

  /// 按 `media_type` 获取对应分类条目（`movie` / `series` / `anime`）。
  List<CatalogItem> itemsForType(String mediaType) {
    final target = mediaType.toLowerCase();
    return items.where((item) => item.mediaType == target).toList();
  }

  /// 判断单条进度是否已看完（与历史页口径保持一致：≥ 92%）。
  static bool isCompleted(PlaybackProgress? p) {
    if (p == null || p.durationMs <= 0) return false;
    return p.positionMs / p.durationMs >= 0.92;
  }

  static const Map<String, String> _genreEnToZh = {
    'sci-fi & fantasy': '科幻',
    'science fiction': '科幻',
    'sci-fi': '科幻',
    'action & adventure': '动作',
    'war & politics': '历史',
    'action': '动作',
    'adventure': '冒险',
    'animation': '动画',
    'comedy': '喜剧',
    'crime': '犯罪',
    'documentary': '纪录片',
    'drama': '剧情',
    'family': '家庭',
    'fantasy': '奇幻',
    'history': '历史',
    'horror': '恐怖',
    'music': '音乐',
    'mystery': '悬疑',
    'romance': '爱情',
    'thriller': '惊悚',
    'war': '战争',
    'western': '西部',
    'kids': '儿童',
    'reality': '真人秀',
    'news': '新闻',
    'soap': '肥皂剧',
    'talk': '脱口秀',
    'tv movie': '电视电影',
  };

  /// 纯中文题材归一化兜底（兼容旧缓存中的英文 TMDB 标签）。
  static String normalizeGenre(String raw) {
    final trimmed = raw.trim();
    if (trimmed.isEmpty) return '';
    return _genreEnToZh[trimmed.toLowerCase()] ?? trimmed;
  }

  /// 批量归一化题材标签并去重保序。
  static List<String> normalizeGenres(Iterable<String> rawGenres) {
    final out = <String>[];
    final seen = <String>{};
    for (final g in rawGenres) {
      final norm = normalizeGenre(g);
      if (norm.isNotEmpty && seen.add(norm)) {
        out.add(norm);
      }
    }
    return out;
  }

  /// 提取当前分类下的高频纯中文题材胶囊（按影片数量降序，最多返回 [maxCount] 个）。
  static List<String> collectGenres(
    Iterable<CatalogItem> items, {
    int maxCount = 9,
  }) {
    final counts = <String, int>{};
    for (final item in items) {
      for (final g in item.displayGenres) {
        counts[g] = (counts[g] ?? 0) + 1;
      }
    }
    final list = counts.entries.toList()
      ..sort((a, b) {
        final countCmp = b.value.compareTo(a.value);
        if (countCmp != 0) return countCmp;
        return a.key.compareTo(b.key);
      });
    final capped = maxCount > 0 && list.length > maxCount
        ? list.sublist(0, maxCount)
        : list;
    return capped.map((e) => e.key).toList();
  }

  /// 提取当前分类下的地区列表（仅在存在 `region` 数据时返回；按常用顺序排列）。
  static List<String> collectRegions(Iterable<CatalogItem> items) {
    const preferredOrder = ['国产', '欧美', '日韩'];
    final counts = <String, int>{};
    for (final item in items) {
      final r = item.region.trim();
      if (r.isNotEmpty) {
        counts[r] = (counts[r] ?? 0) + 1;
      }
    }
    if (counts.isEmpty) return const [];
    final keys = counts.keys.toList()
      ..sort((a, b) {
        final ia = preferredOrder.indexOf(a);
        final ib = preferredOrder.indexOf(b);
        if (ia >= 0 && ib >= 0) return ia.compareTo(ib);
        if (ia >= 0) return -1;
        if (ib >= 0) return 1;
        final c = counts[b]!.compareTo(counts[a]!);
        if (c != 0) return c;
        return a.compareTo(b);
      });
    return keys;
  }

  /// 按类型胶囊、地区与搜索关键词过滤条目（匹配片名 / 原名 / 归一化类型 / 地区）。
  static List<CatalogItem> filterItems(
    Iterable<CatalogItem> items, {
    String? genre,
    String? region,
    String? query,
  }) {
    final targetGenre = normalizeGenre(genre ?? '');
    final targetRegion = region?.trim() ?? '';
    final lowerQuery = query?.trim().toLowerCase() ?? '';
    return items.where((item) {
      if (targetGenre.isNotEmpty &&
          targetGenre != '全部' &&
          !item.displayGenres.contains(targetGenre)) {
        return false;
      }
      if (targetRegion.isNotEmpty &&
          targetRegion != '全部' &&
          targetRegion != '全部地区' &&
          item.region.trim() != targetRegion) {
        return false;
      }
      return item.matchesQuery(lowerQuery);
    }).toList();
  }

  /// 匹配某部影片/剧集最近一次本地观看记录。
  static CatalogResumeInfo? matchResumeForItem(
    CatalogItem item,
    Map<String, PlaybackProgress> progressMap,
  ) {
    if (progressMap.isEmpty) return null;
    if (item.isMovie && item.filePath != null && item.filePath!.isNotEmpty) {
      final key = LocalAppState.progressKey(item.filePath!);
      final prog = progressMap[key];
      if (prog != null) {
        return CatalogResumeInfo(item: item, progress: prog);
      }
      return null;
    }

    CatalogResumeInfo? best;
    for (final season in item.seasons) {
      for (final ep in season.episodes) {
        final prog = progressMap[LocalAppState.progressKey(ep.normalizedPath)];
        if (prog == null) continue;
        if (best == null ||
            prog.updatedAtEpochMs > best.progress.updatedAtEpochMs) {
          best = CatalogResumeInfo(
            item: item,
            season: season,
            episode: ep,
            progress: prog,
          );
        }
      }
    }
    return best;
  }

  /// 返回剧集/动漫最近观看的集号（用于海报左下角 `已看至第 X 集` 徽标）。
  static int? lastWatchedEpisodeNumber(
    CatalogItem item,
    Map<String, PlaybackProgress> progressMap,
  ) {
    final info = matchResumeForItem(item, progressMap);
    final ep = info?.episode;
    if (ep == null || ep.episodeNumber <= 0) return null;
    return ep.episodeNumber;
  }

  /// 选择当前分类 Hero Banner 推荐条目：
  /// 1. 优先返回最近观看且未看完（进度 < 92%）的条目；
  /// 2. 否则按 `added_at` 最新优先、高评分优先返回。
  static ({CatalogItem item, CatalogResumeInfo? resume})? pickHeroItem(
    List<CatalogItem> items,
    Map<String, PlaybackProgress> progressMap,
  ) {
    if (items.isEmpty) return null;

    CatalogResumeInfo? bestResume;
    for (final item in items) {
      final r = matchResumeForItem(item, progressMap);
      if (r == null || r.isCompleted || r.progress.positionMs <= 0) continue;
      if (bestResume == null ||
          r.progress.updatedAtEpochMs > bestResume.progress.updatedAtEpochMs) {
        bestResume = r;
      }
    }
    if (bestResume != null) {
      return (item: bestResume.item, resume: bestResume);
    }

    final sorted = List<CatalogItem>.from(items)
      ..sort((a, b) {
        final ta = a.addedAt?.millisecondsSinceEpoch ?? 0;
        final tb = b.addedAt?.millisecondsSinceEpoch ?? 0;
        if (ta != tb) return tb.compareTo(ta);
        final ra = a.rating ?? 0;
        final rb = b.rating ?? 0;
        if (ra != rb) return rb.compareTo(ra);
        return a.title.compareTo(b.title);
      });
    return (item: sorted.first, resume: null);
  }

  static bool _isAbsoluteHttpUrl(String value) {
    final lower = value.toLowerCase();
    return lower.startsWith('http://') || lower.startsWith('https://');
  }
}

String _asString(dynamic v) => v == null ? '' : v.toString().trim();

int _asInt(dynamic v, {int fallback = 0}) {
  if (v is int) return v;
  if (v is num) return v.toInt();
  if (v is String) return int.tryParse(v.trim()) ?? fallback;
  return fallback;
}

List<String> _asStringList(dynamic v) {
  if (v is! List) return const [];
  final out = <String>[];
  for (final e in v) {
    final s = _asString(e);
    if (s.isNotEmpty) out.add(s);
  }
  return out;
}
