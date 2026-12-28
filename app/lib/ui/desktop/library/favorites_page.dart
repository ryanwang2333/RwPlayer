import 'package:flutter/material.dart';

import '../../../core/network/openlist_api.dart';
import '../../../models/catalog_models.dart';
import '../../../models/source_config.dart';
import '../../theme/rw_glass.dart';
import '../../theme/rw_theme_tokens.dart';
import '../../../core/utils/media_utils.dart';
import '../cache/poster_cache.dart';

/// 命中海报墙索引的收藏项。
class MatchedCatalogFavorite {
  final FavoriteEntry favorite;
  final CatalogItem item;

  const MatchedCatalogFavorite({
    required this.favorite,
    required this.item,
  });
}

/// 收藏列表按海报墙索引拆分后的结果。
class PartitionedFavorites {
  final List<MatchedCatalogFavorite> media;
  final List<FavoriteEntry> files;

  const PartitionedFavorites({
    required this.media,
    required this.files,
  });
}

/// 纯函数：将每条 `FavoriteEntry` 按归一化 `path` 匹配到 `catalog.items`。
///
/// 命中优先级：`item.filePath` > 剧集/动漫分集 `episode.filePath` > `item.dirPath`。
/// 同一部 `CatalogItem` 自动去重，保留最近收藏顺序（同时间戳保持原输入顺序）。
PartitionedFavorites partitionFavoritesWithCatalog(
  List<FavoriteEntry> favorites,
  RwCatalog catalog,
) {
  if (favorites.isEmpty) {
    return const PartitionedFavorites(media: [], files: []);
  }
  if (catalog.items.isEmpty) {
    final sorted = _sortFavoritesByRecency(favorites);
    return PartitionedFavorites(
      media: const [],
      files: List.unmodifiable(sorted),
    );
  }

  final filePathIndex = <String, CatalogItem>{};
  final episodePathIndex = <String, CatalogItem>{};
  final dirPathIndex = <String, CatalogItem>{};

  for (final item in catalog.items) {
    final rawFile = item.filePath?.trim() ?? '';
    if (rawFile.isNotEmpty) {
      final normFile = LocalAppState.normalizePath(rawFile);
      if (normFile != '/') {
        filePathIndex.putIfAbsent(normFile, () => item);
      }
    }

    for (final season in item.seasons) {
      for (final ep in season.episodes) {
        final rawEp = ep.filePath.trim();
        if (rawEp.isNotEmpty) {
          final normEp = LocalAppState.normalizePath(rawEp);
          if (normEp != '/') {
            episodePathIndex.putIfAbsent(normEp, () => item);
          }
        }
      }
    }

    final rawDir = item.dirPath?.trim() ?? '';
    if (rawDir.isNotEmpty) {
      final normDir = LocalAppState.normalizePath(rawDir);
      if (normDir != '/') {
        dirPathIndex.putIfAbsent(normDir, () => item);
      }
    }
  }

  final sortedFavs = _sortFavoritesByRecency(favorites);
  final seenItemIds = <String>{};
  final media = <MatchedCatalogFavorite>[];
  final files = <FavoriteEntry>[];

  for (final fav in sortedFavs) {
    final normPath = LocalAppState.normalizePath(fav.path);
    final matched = filePathIndex[normPath] ??
        episodePathIndex[normPath] ??
        dirPathIndex[normPath];
    if (matched != null) {
      if (seenItemIds.add(matched.id)) {
        media.add(MatchedCatalogFavorite(favorite: fav, item: matched));
      }
    } else {
      files.add(fav);
    }
  }

  return PartitionedFavorites(
    media: List.unmodifiable(media),
    files: List.unmodifiable(files),
  );
}

List<FavoriteEntry> _sortFavoritesByRecency(List<FavoriteEntry> favorites) {
  final indexed = <(int, FavoriteEntry)>[
    for (var i = 0; i < favorites.length; i++) (i, favorites[i]),
  ];
  indexed.sort((a, b) {
    final timeCmp = b.$2.addedAtEpochMs.compareTo(a.$2.addedAtEpochMs);
    if (timeCmp != 0) return timeCmp;
    return a.$1.compareTo(b.$1);
  });
  return [for (final entry in indexed) entry.$2];
}

/// 桌面端收藏页面（2:3 海报墙模式 + 文件与目录收纳分组）。
/// 匹配到 `RwCatalog` 的收藏以与 `LibraryWallPage` 一致的无边框 2:3 海报墙展示，点击直达详情页；
/// 未命中的普通文件/目录收纳于下方「文件与目录」分组（若无则自动隐藏）。
class FavoritesPage extends StatefulWidget {
  final List<FavoriteEntry> favorites;
  final RwCatalog catalog;
  final Map<String, PlaybackProgress> progressMap;
  final String globalSearchQuery;
  final String? catalogToken;
  final Uri? catalogOriginUri;
  final ValueChanged<CatalogItem> onOpenDetail;
  final Future<void> Function(FavoriteEntry fav) onOpenFavorite;
  final Future<void> Function(FavoriteEntry fav) onToggleFavorite;
  final VoidCallback onGoFiles;

  const FavoritesPage({
    super.key,
    required this.favorites,
    required this.catalog,
    required this.progressMap,
    this.globalSearchQuery = '',
    this.catalogToken,
    this.catalogOriginUri,
    required this.onOpenDetail,
    required this.onOpenFavorite,
    required this.onToggleFavorite,
    required this.onGoFiles,
  });

  @override
  State<FavoritesPage> createState() => _FavoritesPageState();
}

enum _FavFilter { all, media, filesAndDirs }

class _FavoritesPageState extends State<FavoritesPage> {
  _FavFilter _filter = _FavFilter.all;

  String? _resolveAuthToken() {
    final tok = widget.catalogToken?.trim();
    return (tok != null && tok.isNotEmpty) ? tok : null;
  }

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final query = widget.globalSearchQuery.trim().toLowerCase();
    final partitioned =
        partitionFavoritesWithCatalog(widget.favorites, widget.catalog);

    final filteredMedia = partitioned.media.where((entry) {
      if (query.isEmpty) return true;
      return entry.item.matchesQuery(query) ||
          entry.favorite.name.toLowerCase().contains(query) ||
          entry.favorite.path.toLowerCase().contains(query);
    }).toList();

    final filteredFiles = partitioned.files.where((fav) {
      if (query.isEmpty) return true;
      return fav.name.toLowerCase().contains(query) ||
          fav.path.toLowerCase().contains(query);
    }).toList();

    final showMedia =
        (_filter == _FavFilter.all || _filter == _FavFilter.media) &&
            filteredMedia.isNotEmpty;
    final showFiles =
        (_filter == _FavFilter.all || _filter == _FavFilter.filesAndDirs) &&
            filteredFiles.isNotEmpty;

    final visibleCount = switch (_filter) {
      _FavFilter.all => filteredMedia.length + filteredFiles.length,
      _FavFilter.media => filteredMedia.length,
      _FavFilter.filesAndDirs => filteredFiles.length,
    };

    final authOrigin = widget.catalogOriginUri ?? widget.catalog.catalogUri;
    final authToken = _resolveAuthToken();

    return CustomScrollView(
      slivers: [
        SliverPadding(
          padding: const EdgeInsets.fromLTRB(
            RwSpacing.xl,
            RwSpacing.xl,
            RwSpacing.xl,
            RwSpacing.xl,
          ),
          sliver: SliverList(
            delegate: SliverChildListDelegate([
              Wrap(
                spacing: RwSpacing.md,
                runSpacing: RwSpacing.sm,
                alignment: WrapAlignment.spaceBetween,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  Row(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.baseline,
                    textBaseline: TextBaseline.alphabetic,
                    children: [
                      Text('我的收藏', style: RwTypography.displayLg(t.onSurface)),
                      const SizedBox(width: RwSpacing.md),
                      Text(
                        '$visibleCount 项',
                        style: RwTypography.monoSm(t.onSurfaceVariant),
                      ),
                    ],
                  ),
                  Wrap(
                    spacing: RwSpacing.sm,
                    runSpacing: RwSpacing.sm,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      RwFilterPill(
                        label: '全部',
                        selected: _filter == _FavFilter.all,
                        onTap: () => setState(() => _filter = _FavFilter.all),
                      ),
                      RwFilterPill(
                        label: '影视',
                        selected: _filter == _FavFilter.media,
                        onTap: () => setState(() => _filter = _FavFilter.media),
                      ),
                      RwFilterPill(
                        label: '文件与目录',
                        selected: _filter == _FavFilter.filesAndDirs,
                        onTap: () =>
                            setState(() => _filter = _FavFilter.filesAndDirs),
                      ),
                    ],
                  ),
                ],
              ),
              const SizedBox(height: RwSpacing.xl),
              if (!showMedia && !showFiles)
                Padding(
                  padding: const EdgeInsets.only(top: 48),
                  child: RwEmptyState(
                    icon: Icons.favorite_border_rounded,
                    title: widget.favorites.isEmpty
                        ? '还没有收藏内容'
                        : '没有符合筛选条件的收藏',
                    subtitle: widget.favorites.isEmpty
                        ? '在影片详情页点击「本地收藏」，或在「文件」浏览时收藏常用目录与视频，所有收藏仅保存在本机。'
                        : '尝试切换筛选标签或清空搜索关键词。',
                    primaryAction: widget.favorites.isEmpty
                        ? FilledButton.icon(
                            onPressed: widget.onGoFiles,
                            icon: const Icon(
                              Icons.folder_open_rounded,
                              size: 18,
                            ),
                            label: const Text('前往文件浏览'),
                          )
                        : null,
                  ),
                ),
            ]),
          ),
        ),
        if (showMedia) ...[
          if (showFiles)
            SliverPadding(
              padding: const EdgeInsets.fromLTRB(
                RwSpacing.xl,
                0,
                RwSpacing.xl,
                RwSpacing.md,
              ),
              sliver: SliverToBoxAdapter(
                child: _SectionTitle(
                  title: '影视',
                  count: filteredMedia.length,
                ),
              ),
            ),
          SliverPadding(
            padding: EdgeInsets.fromLTRB(
              RwSpacing.xl,
              0,
              RwSpacing.xl,
              showFiles ? RwSpacing.xl : RwSpacing.xl,
            ),
            sliver: SliverLayoutBuilder(
              builder: (context, constraints) {
                final w = constraints.crossAxisExtent;
                final crossAxisCount =
                    w >= 920 ? 5 : (w >= 700 ? 4 : (w >= 500 ? 3 : 2));
                const spacing = 20.0;
                final cellWidth =
                    (w - spacing * (crossAxisCount - 1)) / crossAxisCount;
                final posterHeight = cellWidth * 1.5; // 2:3 竖版海报
                const metaHeight = 52.0; // 底部最多 2 行元信息

                return SliverGrid(
                  gridDelegate: SliverGridDelegateWithFixedCrossAxisCount(
                    crossAxisCount: crossAxisCount,
                    crossAxisSpacing: spacing,
                    mainAxisSpacing: 24,
                    mainAxisExtent: posterHeight + 10 + metaHeight,
                  ),
                  delegate: SliverChildBuilderDelegate(
                    (context, index) {
                      final matched = filteredMedia[index];
                      final item = matched.item;
                      final resume = RwCatalog.matchResumeForItem(
                        item,
                        widget.progressMap,
                      );
                      final lastEp = item.isSeriesLike
                          ? (resume?.episode != null &&
                                  resume!.episode!.episodeNumber > 0
                              ? resume.episode!.episodeNumber
                              : null)
                          : null;
                      final fallbackIcon = switch (item.mediaType) {
                        'series' => Icons.tv_outlined,
                        'anime' => Icons.auto_awesome_outlined,
                        _ => Icons.movie_outlined,
                      };
                      return _FavoritePosterCard(
                        key: ValueKey<String>('fav-poster:${item.id}'),
                        item: item,
                        posterUrl: widget.catalog.resolveImageUrl(item.poster),
                        backdropUrl:
                            widget.catalog.resolveImageUrl(item.backdrop),
                        bearerToken: authToken,
                        authOriginUri: authOrigin,
                        fallbackIcon: fallbackIcon,
                        lastWatchedEpisode: lastEp,
                        resumeRatio: (resume != null &&
                                resume.progress.durationMs > 0 &&
                                resume.ratio > 0)
                            ? resume.ratio
                            : null,
                        onTap: () => widget.onOpenDetail(item),
                        onUnfavorite: () =>
                            widget.onToggleFavorite(matched.favorite),
                      );
                    },
                    childCount: filteredMedia.length,
                  ),
                );
              },
            ),
          ),
        ],
        if (showFiles) ...[
          SliverPadding(
            padding: const EdgeInsets.fromLTRB(
              RwSpacing.xl,
              0,
              RwSpacing.xl,
              RwSpacing.md,
            ),
            sliver: SliverToBoxAdapter(
              child: _SectionTitle(
                title: '文件与目录',
                count: filteredFiles.length,
              ),
            ),
          ),
          SliverPadding(
            padding: const EdgeInsets.fromLTRB(
              RwSpacing.xl,
              0,
              RwSpacing.xl,
              RwSpacing.xl,
            ),
            sliver: SliverToBoxAdapter(
              child: LayoutBuilder(
                builder: (context, constraints) {
                  final w = constraints.maxWidth;
                  final cols = w >= 1040 ? 5 : (w >= 820 ? 4 : (w >= 560 ? 3 : 2));
                  const gap = RwSpacing.lg;
                  final itemW = (w - gap * (cols - 1)) / cols;
                  return Wrap(
                    spacing: gap,
                    runSpacing: gap,
                    children: filteredFiles.map((fav) {
                      final prog = widget
                          .progressMap[LocalAppState.progressKey(fav.path)];
                      return SizedBox(
                        width: itemW,
                        child: _FavoriteFileCard(
                          key: ValueKey<String>('fav-file:${fav.path}'),
                          fav: fav,
                          progress: prog,
                          onTap: () => widget.onOpenFavorite(fav),
                          onUnfavorite: () => widget.onToggleFavorite(fav),
                        ),
                      );
                    }).toList(),
                  );
                },
              ),
            ),
          ),
        ],
      ],
    );
  }
}

class _SectionTitle extends StatelessWidget {
  final String title;
  final int count;

  const _SectionTitle({
    required this.title,
    required this.count,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    return Row(
      children: [
        Text(title, style: RwTypography.headlineMd(t.onSurface)),
        const SizedBox(width: 10),
        RwPillBadge(
          label: '$count',
          fontSize: 12,
          foregroundColor: t.onSurfaceVariant,
          backgroundColor: t.surfaceContainerHigh
              .withValues(alpha: t.isDark ? 0.55 : 0.8),
        ),
      ],
    );
  }
}

class _FavoritePosterCard extends StatefulWidget {
  final CatalogItem item;
  final String? posterUrl;
  final String? backdropUrl;
  final String? bearerToken;
  final Uri? authOriginUri;
  final IconData fallbackIcon;
  final int? lastWatchedEpisode;
  final double? resumeRatio;
  final VoidCallback onTap;
  final VoidCallback onUnfavorite;

  const _FavoritePosterCard({
    super.key,
    required this.item,
    required this.posterUrl,
    this.backdropUrl,
    required this.bearerToken,
    required this.authOriginUri,
    required this.fallbackIcon,
    this.lastWatchedEpisode,
    this.resumeRatio,
    required this.onTap,
    required this.onUnfavorite,
  });

  @override
  State<_FavoritePosterCard> createState() => _FavoritePosterCardState();
}

class _FavoritePosterCardState extends State<_FavoritePosterCard> {
  bool _hovered = false;

  void _onHoverEnter() {
    setState(() => _hovered = true);
    final bd = widget.backdropUrl?.trim();
    if (bd != null && bd.isNotEmpty) {
      PosterCache.prefetchUrls(
        [bd],
        bearerToken: widget.bearerToken,
        authOriginUri: widget.authOriginUri,
        prioritize: true,
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final item = widget.item;
    final displayGenres = item.displayGenres;
    final topRightBadge = item.primaryQualityBadge ??
        (item.rating != null ? '★ ${item.rating!.toStringAsFixed(1)}' : null);

    final bottomLeftBadge = item.isSeriesLike
        ? (widget.lastWatchedEpisode != null
            ? '已看至第 ${widget.lastWatchedEpisode} 集'
            : (item.totalEpisodes > 0 ? '共 ${item.totalEpisodes} 集' : null))
        : null;

    final hasProgress = widget.resumeRatio != null && widget.resumeRatio! > 0;

    final metaParts = <String>[
      if (item.year != null) '${item.year}',
      if (displayGenres.isNotEmpty)
        displayGenres.first
      else if (item.isSeriesLike && item.totalEpisodes > 0)
        '共 ${item.totalEpisodes} 集'
      else if (item.rating != null)
        '★ ${item.rating!.toStringAsFixed(1)}',
    ];
    final subtitle = metaParts.join(' · ');

    return MouseRegion(
      cursor: SystemMouseCursors.click,
      onEnter: (_) => _onHoverEnter(),
      onExit: (_) => setState(() => _hovered = false),
      child: GestureDetector(
        onTap: widget.onTap,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            AspectRatio(
              aspectRatio: 2 / 3,
              child: AnimatedScale(
                scale: _hovered ? 1.03 : 1.0,
                duration: const Duration(milliseconds: 240),
                curve: const Cubic(0.2, 0, 0, 1),
                child: AnimatedContainer(
                  duration: const Duration(milliseconds: 240),
                  curve: const Cubic(0.2, 0, 0, 1),
                  decoration: BoxDecoration(
                    borderRadius: BorderRadius.circular(RwRadii.lg),
                    boxShadow: _hovered
                        ? [
                            BoxShadow(
                              color: (t.isDark ? t.primary : t.accent)
                                  .withValues(alpha: t.isDark ? 0.22 : 0.16),
                              blurRadius: 28,
                              spreadRadius: -4,
                              offset: const Offset(0, 10),
                            ),
                            ...t.ambientShadow,
                          ]
                        : t.cardShadow,
                  ),
                  child: ClipRRect(
                    borderRadius: BorderRadius.circular(RwRadii.lg),
                    child: Stack(
                      fit: StackFit.expand,
                      children: [
                        RwCachedImage(
                          key: ValueKey<String>(
                            'fav-poster-img:${widget.posterUrl ?? item.id}',
                          ),
                          url: widget.posterUrl,
                          bearerToken: widget.bearerToken,
                          authOriginUri: widget.authOriginUri,
                          fallbackIcon: widget.fallbackIcon,
                        ),
                        if (hasProgress || bottomLeftBadge != null)
                          const Positioned(
                            left: 0,
                            right: 0,
                            bottom: 0,
                            height: 56,
                            child: IgnorePointer(
                              child: DecoratedBox(
                                decoration: BoxDecoration(
                                  gradient: LinearGradient(
                                    begin: Alignment.bottomCenter,
                                    end: Alignment.topCenter,
                                    colors: [
                                      Color(0x990C0E16),
                                      Colors.transparent,
                                    ],
                                  ),
                                ),
                              ),
                            ),
                          ),
                        // 左上角一键取消收藏按钮（点击不穿透触发打开详情页）
                        Positioned(
                          top: 8,
                          left: 8,
                          child: _UnfavoriteButton(
                            key: ValueKey<String>('fav-poster-unfav:${item.id}'),
                            highlighted: _hovered,
                            onTap: widget.onUnfavorite,
                          ),
                        ),
                        if (topRightBadge != null)
                          Positioned(
                            top: 8,
                            right: 8,
                            child: _PosterMicroBadge(label: topRightBadge),
                          ),
                        if (bottomLeftBadge != null)
                          Positioned(
                            left: 8,
                            bottom: hasProgress ? 11 : 8,
                            child: _PosterMicroBadge(
                              label: bottomLeftBadge,
                              isMono: false,
                            ),
                          ),
                        if (hasProgress)
                          Positioned(
                            left: 0,
                            right: 0,
                            bottom: 0,
                            child: IgnorePointer(
                              child: SizedBox(
                                height: 3.5,
                                child: LinearProgressIndicator(
                                  value: widget.resumeRatio!.clamp(0.0, 1.0),
                                  backgroundColor: const Color(0x59FFFFFF),
                                  valueColor:
                                      const AlwaysStoppedAnimation<Color>(
                                    Color(0xFFB4C5FF),
                                  ),
                                ),
                              ),
                            ),
                          ),
                      ],
                    ),
                  ),
                ),
              ),
            ),
            const SizedBox(height: 10),
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 2),
              child: Text(
                item.title,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: RwTypography.titleMd(
                  _hovered ? t.primary : t.onSurface,
                ),
              ),
            ),
            const SizedBox(height: 2),
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 2),
              child: Text(
                subtitle.isNotEmpty ? subtitle : item.originalTitle,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: RwTypography.bodySm(t.onSurfaceVariant).copyWith(
                  fontFeatures: RwTypography.tabular,
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _UnfavoriteButton extends StatelessWidget {
  final bool highlighted;
  final VoidCallback onTap;

  const _UnfavoriteButton({
    super.key,
    required this.highlighted,
    required this.onTap,
  });

  @override
  Widget build(BuildContext context) {
    return Tooltip(
      message: '取消收藏',
      child: AnimatedOpacity(
        opacity: highlighted ? 1.0 : 0.82,
        duration: const Duration(milliseconds: 160),
        child: GestureDetector(
          behavior: HitTestBehavior.opaque,
          onTap: onTap,
          child: Container(
            width: 28,
            height: 28,
            decoration: const BoxDecoration(
              color: Color(0xB80C0E16),
              shape: BoxShape.circle,
            ),
            child: Icon(
              Icons.favorite_rounded,
              size: 14,
              color: highlighted
                  ? const Color(0xFFFF8A9A)
                  : const Color(0xFFB4C5FF),
            ),
          ),
        ),
      ),
    );
  }
}

class _PosterMicroBadge extends StatelessWidget {
  final String label;
  final bool isMono;

  const _PosterMicroBadge({
    required this.label,
    this.isMono = true,
  });

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
        color: const Color(0xB80C0E16),
        borderRadius: BorderRadius.circular(RwRadii.pill),
      ),
      child: Text(
        label,
        style: isMono
            ? RwTypography.monoSm(const Color(0xFFE1E2ED), fontSize: 11)
            : RwTypography.labelMd(const Color(0xFFE1E2ED))
                .copyWith(fontSize: 11),
      ),
    );
  }
}

class _FavoriteFileCard extends StatefulWidget {
  final FavoriteEntry fav;
  final PlaybackProgress? progress;
  final VoidCallback onTap;
  final VoidCallback onUnfavorite;

  const _FavoriteFileCard({
    super.key,
    required this.fav,
    this.progress,
    required this.onTap,
    required this.onUnfavorite,
  });

  @override
  State<_FavoriteFileCard> createState() => _FavoriteFileCardState();
}

class _FavoriteFileCardState extends State<_FavoriteFileCard> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final fav = widget.fav;
    final quality = fav.isDir ? null : MediaUtils.detectQualityBadge(fav.name);
    final seed = fav.path.hashCode.abs();
    final hue = fav.isDir
        ? (215 + (seed % 25)).toDouble()
        : (235 + (seed % 70)).toDouble();
    final bgA = HSLColor.fromAHSL(
      1,
      hue,
      t.isDark ? 0.30 : 0.38,
      t.isDark ? 0.17 : 0.90,
    ).toColor();
    final bgB = HSLColor.fromAHSL(
      1,
      (hue + 24) % 360,
      t.isDark ? 0.38 : 0.34,
      t.isDark ? 0.12 : 0.82,
    ).toColor();

    final hasProgress =
        !fav.isDir && widget.progress != null && widget.progress!.durationMs > 0;
    final progressRatio = hasProgress
        ? (widget.progress!.positionMs / widget.progress!.durationMs)
            .clamp(0.0, 1.0)
        : 0.0;

    final subtitle = fav.isDir
        ? '目录'
        : (hasProgress
            ? MediaUtils.formatRemaining(
                widget.progress!.positionMs,
                widget.progress!.durationMs,
              )
            : '视频');

    return MouseRegion(
      cursor: SystemMouseCursors.click,
      onEnter: (_) => setState(() => _hovered = true),
      onExit: (_) => setState(() => _hovered = false),
      child: GestureDetector(
        onTap: widget.onTap,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            AnimatedScale(
              scale: _hovered ? 1.03 : 1.0,
              duration: const Duration(milliseconds: 240),
              curve: const Cubic(0.2, 0, 0, 1),
              child: AspectRatio(
                aspectRatio: 2 / 3,
                child: AnimatedContainer(
                  duration: const Duration(milliseconds: 240),
                  curve: const Cubic(0.2, 0, 0, 1),
                  decoration: BoxDecoration(
                    borderRadius: BorderRadius.circular(RwRadii.lg),
                    gradient: LinearGradient(
                      begin: Alignment.topLeft,
                      end: Alignment.bottomRight,
                      colors: [bgA, bgB],
                    ),
                    boxShadow: _hovered
                        ? [
                            BoxShadow(
                              color: (t.isDark ? t.primary : t.accent)
                                  .withValues(alpha: t.isDark ? 0.22 : 0.16),
                              blurRadius: 28,
                              spreadRadius: -4,
                              offset: const Offset(0, 10),
                            ),
                            ...t.ambientShadow,
                          ]
                        : t.cardShadow,
                  ),
                  clipBehavior: Clip.antiAlias,
                  child: Stack(
                    fit: StackFit.expand,
                    children: [
                      Center(
                        child: Icon(
                          fav.isDir
                              ? Icons.folder_rounded
                              : Icons.movie_creation_outlined,
                          size: 44,
                          color: t.onSurface.withValues(
                            alpha: t.isDark ? 0.38 : 0.45,
                          ),
                        ),
                      ),
                      Positioned(
                        top: 8,
                        left: 8,
                        child: _UnfavoriteButton(
                          highlighted: _hovered,
                          onTap: widget.onUnfavorite,
                        ),
                      ),
                      Positioned(
                        top: 8,
                        right: 8,
                        child: _PosterMicroBadge(
                          label: fav.isDir ? '目录' : (quality ?? '视频'),
                          isMono: !fav.isDir && quality != null,
                        ),
                      ),
                      if (hasProgress && progressRatio > 0)
                        Positioned(
                          left: 0,
                          right: 0,
                          bottom: 0,
                          child: IgnorePointer(
                            child: SizedBox(
                              height: 3.5,
                              child: LinearProgressIndicator(
                                value: progressRatio,
                                backgroundColor: const Color(0x59FFFFFF),
                                valueColor: const AlwaysStoppedAnimation<Color>(
                                  Color(0xFFB4C5FF),
                                ),
                              ),
                            ),
                          ),
                        ),
                    ],
                  ),
                ),
              ),
            ),
            const SizedBox(height: RwSpacing.sm),
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 2),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    fav.name,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: RwTypography.titleMd(
                      _hovered ? t.primary : t.onSurface,
                    ),
                  ),
                  const SizedBox(height: 2),
                  Text(
                    subtitle,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: RwTypography.bodySm(t.onSurfaceVariant),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}
