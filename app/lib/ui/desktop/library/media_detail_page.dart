import 'dart:ui';

import 'package:flutter/material.dart';

import '../../../core/network/openlist_api.dart';
import '../../../models/catalog_models.dart';
import '../../../models/player_episode_item.dart';
import '../../../models/source_config.dart';
import '../../theme/rw_glass.dart';
import '../../theme/rw_theme_tokens.dart';
import '../../../core/utils/media_utils.dart';
import '../cache/poster_cache.dart';

/// 桌面端影片/剧集/动漫详情页（对齐 Stitch `rw_player_6` / `rw_player_14`）。
/// 顶部宽屏 Backdrop 渐变头图 + 2:3 海报 + 完整简介 + 本地收藏 + 剧集分季选集区。
class MediaDetailPage extends StatefulWidget {
  final CatalogItem item;
  final RwCatalog catalog;
  final Map<String, PlaybackProgress> progressMap;
  final List<FavoriteEntry> favorites;
  final String? catalogToken;
  final Uri? catalogOriginUri;
  final VoidCallback onBack;
  final VoidCallback onToggleFavorite;
  final VoidCallback onPlayMovie;
  final void Function(CatalogSeason season, CatalogEpisode episode) onPlayEpisode;
  final ValueChanged<String>? onOpenFolder;

  const MediaDetailPage({
    super.key,
    required this.item,
    required this.catalog,
    required this.progressMap,
    required this.favorites,
    this.catalogToken,
    this.catalogOriginUri,
    required this.onBack,
    required this.onToggleFavorite,
    required this.onPlayMovie,
    required this.onPlayEpisode,
    this.onOpenFolder,
  });

  @override
  State<MediaDetailPage> createState() => _MediaDetailPageState();
}

class _MediaDetailPageState extends State<MediaDetailPage> {
  static const Color _cinemaBg = Color(0xFF12141E);
  static const Color _pillBg = Color(0x991A1E2D);
  static const Color _pillBorder = Color(0x2EFFFFFF);
  static const Color _accentLight = Color(0xFFB4C5FF);
  static const Color _statusOnlineLight = Color(0xFF6EE7B7);

  static const int _segmentSize = 30;

  int _selectedSeasonIdx = 0;
  int _selectedSegmentIdx = 0;
  bool _reverseOrder = false;
  bool _listViewMode = false;

  @override
  void initState() {
    super.initState();
    _syncInitialSeasonAndSegment();
  }

  @override
  void didUpdateWidget(covariant MediaDetailPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.item.id != widget.item.id) {
      _reverseOrder = false;
      _listViewMode = false;
      _syncInitialSeasonAndSegment();
    } else if (widget.item.seasons.isNotEmpty) {
      final safeIdx = _selectedSeasonIdx.clamp(0, widget.item.seasons.length - 1);
      if (safeIdx != _selectedSeasonIdx) {
        _selectedSeasonIdx = safeIdx;
        _syncSegmentForSeason(widget.item.seasons[safeIdx]);
      }
    }
  }

  void _syncInitialSeasonAndSegment() {
    final seasons = widget.item.seasons;
    if (seasons.isEmpty) {
      _selectedSeasonIdx = 0;
      _selectedSegmentIdx = 0;
      return;
    }
    final resume =
        RwCatalog.matchResumeForItem(widget.item, widget.progressMap);
    if (resume?.season != null) {
      final idx = seasons.indexWhere(
        (s) => s.seasonNumber == resume!.season!.seasonNumber,
      );
      if (idx >= 0) {
        _selectedSeasonIdx = idx;
        _syncSegmentForSeason(seasons[idx], preferredEpisode: resume?.episode);
        return;
      }
    }
    _selectedSeasonIdx = 0;
    _syncSegmentForSeason(seasons.first);
  }

  void _syncSegmentForSeason(
    CatalogSeason season, {
    CatalogEpisode? preferredEpisode,
  }) {
    final episodes = season.episodes;
    if (episodes.length <= _segmentSize) {
      _selectedSegmentIdx = 0;
      return;
    }
    final targetIdx = _findLatestWatchedIndex(
      episodes,
      preferredEpisode: preferredEpisode,
    );
    if (targetIdx >= 0) {
      _selectedSegmentIdx = targetIdx ~/ _segmentSize;
    } else {
      _selectedSegmentIdx = 0;
    }
  }

  int _findLatestWatchedIndex(
    List<CatalogEpisode> episodes, {
    CatalogEpisode? preferredEpisode,
  }) {
    if (preferredEpisode != null) {
      final prefPath = preferredEpisode.normalizedPath;
      final idx = episodes.indexWhere((e) => e.normalizedPath == prefPath);
      if (idx >= 0) return idx;
    }
    var bestIdx = -1;
    var bestTs = -1;
    for (var i = 0; i < episodes.length; i++) {
      final prog = widget.progressMap[
          LocalAppState.progressKey(episodes[i].normalizedPath)];
      if (prog != null && prog.durationMs > 0 && prog.positionMs > 0) {
        if (prog.updatedAtEpochMs > bestTs) {
          bestTs = prog.updatedAtEpochMs;
          bestIdx = i;
        }
      }
    }
    return bestIdx;
  }

  List<_EpisodeSegment> _buildSegments(List<CatalogEpisode> episodes) {
    final count = episodes.length;
    if (count == 0) return const [];
    final segCount = (count + _segmentSize - 1) ~/ _segmentSize;
    final segments = <_EpisodeSegment>[];
    for (var s = 0; s < segCount; s++) {
      final start = s * _segmentSize;
      final end = (start + _segmentSize).clamp(0, count);
      final firstEp = episodes[start];
      final lastEp = episodes[end - 1];
      final startNum = firstEp.episodeNumber > 0 ? firstEp.episodeNumber : start + 1;
      final endNum = lastEp.episodeNumber > 0 ? lastEp.episodeNumber : end;
      final label = startNum == endNum ? '$startNum' : '$startNum-$endNum';
      segments.add(_EpisodeSegment(
        index: s,
        start: start,
        end: end,
        label: label,
      ));
    }
    return segments;
  }

  bool get _isFavorited {
    final favPath = widget.item.favoritePath;
    if (favPath == null) return false;
    final norm = LocalAppState.normalizePath(favPath);
    return widget.favorites
        .any((f) => LocalAppState.normalizePath(f.path) == norm);
  }

  String? _resolveAuthToken() {
    final tok = widget.catalogToken?.trim();
    return (tok != null && tok.isNotEmpty) ? tok : null;
  }

  void _handlePrimaryPlay() {
    final item = widget.item;
    if (item.isMovie) {
      widget.onPlayMovie();
      return;
    }
    final resume = RwCatalog.matchResumeForItem(item, widget.progressMap);
    if (resume?.season != null && resume?.episode != null) {
      widget.onPlayEpisode(resume!.season!, resume.episode!);
      return;
    }
    if (item.seasons.isNotEmpty) {
      final safeIdx = _selectedSeasonIdx.clamp(0, item.seasons.length - 1);
      final season = item.seasons[safeIdx];
      if (season.episodes.isNotEmpty) {
        widget.onPlayEpisode(season, season.episodes.first);
        return;
      }
      for (final s in item.seasons) {
        if (s.episodes.isNotEmpty) {
          widget.onPlayEpisode(s, s.episodes.first);
          return;
        }
      }
    }
    widget.onPlayMovie();
  }

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final item = widget.item;
    final authToken = _resolveAuthToken();
    final authOrigin = widget.catalogOriginUri ?? widget.catalog.catalogUri;
    final backdropUrl = widget.catalog.resolveImageUrl(
      item.backdrop ?? item.poster,
    );
    final posterUrl = widget.catalog.resolveImageUrl(item.poster);
    final resume = RwCatalog.matchResumeForItem(item, widget.progressMap);
    final hasIncompleteResume = resume != null && !resume.isCompleted;
    final favorited = _isFavorited;
    final canFavorite = item.favoritePath != null;

    final String primaryCtaLabel;
    if (hasIncompleteResume) {
      if (resume.episode != null && resume.episode!.episodeNumber > 0) {
        primaryCtaLabel = '继续观看 第 ${resume.episode!.episodeNumber} 集';
      } else {
        primaryCtaLabel = '继续观看';
      }
    } else {
      primaryCtaLabel = '立即播放';
    }

    final seasons = item.seasons;
    final activeSeason = seasons.isNotEmpty
        ? seasons[_selectedSeasonIdx.clamp(0, seasons.length - 1)]
        : null;

    final hasBackdropUrl = backdropUrl != null && backdropUrl.isNotEmpty;
    final hasPosterUrl = posterUrl != null && posterUrl.isNotEmpty;
    final backdropCachedSync =
        hasBackdropUrl && PosterCache.resolveCachedSync(backdropUrl) != null;

    return SingleChildScrollView(
      padding: const EdgeInsets.only(bottom: RwSpacing.xl),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          // 上半部头图舞台（方案 A：日/夜双主题统一 #12141E 深色影院舞台 + 右侧 70% 原色剧照）
          Container(
            height: 392,
            decoration: BoxDecoration(
              color: _cinemaBg,
              boxShadow: t.isDark
                  ? null
                  : const [
                      BoxShadow(
                        color: Color(0x2E12141E),
                        blurRadius: 32,
                        spreadRadius: -10,
                        offset: Offset(0, 14),
                      ),
                    ],
            ),
            child: ClipRect(
              child: Stack(
                fit: StackFit.expand,
                children: [
                  const ColoredBox(color: _cinemaBg),
                  // 右侧 70% 区域：未命中高清 backdrop 缓存时以模糊 poster 0ms 瞬时垫底，就绪后 250ms 淡入
                  FractionallySizedBox(
                    widthFactor: 0.70,
                    alignment: Alignment.centerRight,
                    child: ClipRect(
                      child: Stack(
                        fit: StackFit.expand,
                        children: [
                          if (hasPosterUrl && !backdropCachedSync) ...[
                            Transform.scale(
                              scale: 1.14,
                              child: ImageFiltered(
                                imageFilter:
                                    ImageFilter.blur(sigmaX: 26, sigmaY: 26),
                                child: RwCachedImage(
                                  key: ValueKey<String>(
                                    'detail-blur-poster:$posterUrl',
                                  ),
                                  url: posterUrl,
                                  bearerToken: authToken,
                                  authOriginUri: authOrigin,
                                  isBackdrop: true,
                                  darkBackdrop: true,
                                  transparentWhenLoading: true,
                                  transparentWhenEmpty: true,
                                  alignment: const Alignment(0, -0.2),
                                ),
                              ),
                            ),
                            const ColoredBox(color: Color(0x6612141E)),
                          ],
                          RwCachedImage(
                            key: ValueKey<String>(
                              'detail-backdrop:${backdropUrl ?? item.id}',
                            ),
                            url: backdropUrl,
                            bearerToken: authToken,
                            authOriginUri: authOrigin,
                            isBackdrop: true,
                            darkBackdrop: true,
                            transparentWhenLoading:
                                hasPosterUrl && !backdropCachedSync,
                            transparentWhenEmpty:
                                hasPosterUrl && !backdropCachedSync,
                            fadeInDuration: const Duration(milliseconds: 250),
                            alignment: const Alignment(0, -0.3),
                            fallbackIcon: item.isMovie
                                ? Icons.movie_outlined
                                : Icons.tv_outlined,
                          ),
                        ],
                      ),
                    ),
                  ),
                  // 左侧纯净 #12141E 向右侧平滑羽化至全透明（保留右侧 100% 原色剧照）
                  const DecoratedBox(
                    decoration: BoxDecoration(
                      gradient: LinearGradient(
                        begin: Alignment.centerLeft,
                        end: Alignment.centerRight,
                        stops: [0.0, 0.30, 0.44, 0.64, 0.84],
                        colors: [
                          _cinemaBg,
                          _cinemaBg,
                          Color(0xD112141E), // rgba(18,20,30,0.82)
                          Color(0x3312141E), // rgba(18,20,30,0.20)
                          Colors.transparent,
                        ],
                      ),
                    ),
                  ),
                  // 底部极轻暗角羽化，衬托信息区底边
                  const DecoratedBox(
                    decoration: BoxDecoration(
                      gradient: LinearGradient(
                        begin: Alignment.bottomCenter,
                        end: Alignment.topCenter,
                        stops: [0.0, 0.32, 1.0],
                        colors: [
                          Color(0xA612141E),
                          Color(0x2E12141E),
                          Colors.transparent,
                        ],
                      ),
                    ),
                  ),
                  // 左上角深色磨砂胶囊返回按钮
                  Positioned(
                    top: RwSpacing.md,
                    left: RwSpacing.xl,
                    child: ClipRRect(
                      borderRadius: BorderRadius.circular(RwRadii.pill),
                      child: BackdropFilter(
                        filter: ImageFilter.blur(sigmaX: 16, sigmaY: 16),
                        child: Material(
                          color: Colors.transparent,
                          child: InkWell(
                            onTap: widget.onBack,
                            borderRadius: BorderRadius.circular(RwRadii.pill),
                            child: Container(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 14,
                                vertical: 8,
                              ),
                              decoration: BoxDecoration(
                                color: _pillBg,
                                borderRadius:
                                    BorderRadius.circular(RwRadii.pill),
                                border: Border.all(
                                  color: const Color(0x38FFFFFF),
                                ),
                              ),
                              child: Row(
                                mainAxisSize: MainAxisSize.min,
                                children: [
                                  const Icon(
                                    Icons.arrow_back_rounded,
                                    size: 16,
                                    color: Colors.white,
                                  ),
                                  const SizedBox(width: 6),
                                  Text(
                                    '返回',
                                    style: RwTypography.labelMd(Colors.white),
                                  ),
                                ],
                              ),
                            ),
                          ),
                        ),
                      ),
                    ),
                  ),
                  // 左侧悬浮清晰 2:3 海报 + 暗底高对比核心信息
                  Positioned(
                    left: RwSpacing.xl,
                    right: RwSpacing.xl,
                    bottom: RwSpacing.lg,
                    child: Row(
                      crossAxisAlignment: CrossAxisAlignment.end,
                      children: [
                        // 2:3 竖版海报（带柔和阴影）
                        Container(
                          width: 184,
                          height: 276,
                          decoration: BoxDecoration(
                            borderRadius: BorderRadius.circular(RwRadii.lg),
                            boxShadow: const [
                              BoxShadow(
                                color: Color(0x99000000),
                                blurRadius: 34,
                                spreadRadius: -8,
                                offset: Offset(0, 16),
                              ),
                              BoxShadow(
                                color: Color(0x40000000),
                                blurRadius: 12,
                                offset: Offset(0, 4),
                              ),
                            ],
                          ),
                          child: ClipRRect(
                            borderRadius: BorderRadius.circular(RwRadii.lg),
                            child: RwCachedImage(
                              key: ValueKey<String>(
                                'detail-poster:${posterUrl ?? item.id}',
                              ),
                              url: posterUrl,
                              bearerToken: authToken,
                              authOriginUri: authOrigin,
                              fallbackIcon: item.isMovie
                                  ? Icons.movie_outlined
                                  : Icons.tv_outlined,
                            ),
                          ),
                        ),
                        const SizedBox(width: RwSpacing.xl),
                        // 暗底高对比文本信息与操作按钮
                        Expanded(
                          child: Column(
                            mainAxisSize: MainAxisSize.min,
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Wrap(
                                spacing: RwSpacing.sm,
                                runSpacing: RwSpacing.xs,
                                children: [
                                  if (item.poolLabel != null)
                                    RwPillBadge(
                                      label: item.poolLabel!,
                                      isMono: false,
                                      foregroundColor: item.pool == 'permanent'
                                          ? _statusOnlineLight
                                          : _accentLight,
                                      backgroundColor: (item.pool == 'permanent'
                                              ? _statusOnlineLight
                                              : _accentLight)
                                          .withValues(alpha: 0.18),
                                      borderColor: (item.pool == 'permanent'
                                              ? _statusOnlineLight
                                              : _accentLight)
                                          .withValues(alpha: 0.36),
                                    ),
                                  if (item.year != null)
                                    RwPillBadge(
                                      label: '${item.year}',
                                      foregroundColor: const Color(0xFFE8EBF5),
                                      backgroundColor: _pillBg,
                                      borderColor: _pillBorder,
                                    ),
                                  if (item.rating != null)
                                    RwPillBadge(
                                      label:
                                          '★ ${item.rating!.toStringAsFixed(1)}',
                                      foregroundColor: const Color(0xFFE8EBF5),
                                      backgroundColor: _pillBg,
                                      borderColor: _pillBorder,
                                    ),
                                  if (item.isSeriesLike &&
                                      item.seriesStatusLabel != null)
                                    RwPillBadge(
                                      label: item.seriesStatusLabel!,
                                      isMono: false,
                                      foregroundColor: switch (
                                          item.seriesStatus) {
                                        'ongoing' => _accentLight,
                                        'filling' => const Color(0xFFF0CB8A),
                                        _ => const Color(0xFFD6DAE8),
                                      },
                                      backgroundColor: switch (
                                          item.seriesStatus) {
                                        'ongoing' => _accentLight.withValues(
                                            alpha: 0.14,
                                          ),
                                        'filling' => const Color(0xFFE6B86A)
                                            .withValues(alpha: 0.14),
                                        _ => _pillBg,
                                      },
                                      borderColor: switch (item.seriesStatus) {
                                        'ongoing' => _accentLight.withValues(
                                            alpha: 0.48,
                                          ),
                                        'filling' => const Color(0xFFE6B86A)
                                            .withValues(alpha: 0.44),
                                        _ => _pillBorder,
                                      },
                                    ),
                                  for (final badge
                                      in item.qualityBadges.take(4))
                                    RwPillBadge(
                                      label: badge,
                                      foregroundColor: _accentLight,
                                      backgroundColor: _pillBg,
                                      borderColor: _pillBorder,
                                    ),
                                  if (item.qualityBadges.isEmpty &&
                                      item.primaryQualityBadge != null)
                                    RwPillBadge(
                                      label: item.primaryQualityBadge!,
                                      foregroundColor: _accentLight,
                                      backgroundColor: _pillBg,
                                      borderColor: _pillBorder,
                                    ),
                                ],
                              ),
                              const SizedBox(height: 12),
                              Text(
                                item.title,
                                maxLines: 2,
                                overflow: TextOverflow.ellipsis,
                                style: RwTypography.displayLg(Colors.white),
                              ),
                              if (item.originalTitle.isNotEmpty &&
                                  item.originalTitle != item.title) ...[
                                const SizedBox(height: 4),
                                Text(
                                  item.originalTitle,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: RwTypography.bodyMd(
                                    const Color(0xFFD6DAE8),
                                  ),
                                ),
                              ],
                              if (item.region.isNotEmpty ||
                                  item.displayGenres.isNotEmpty ||
                                  (item.isMovie && item.sizeBytes > 0) ||
                                  (item.isSeriesLike &&
                                      item.detailEpisodeCountLabel != null)) ...[
                                const SizedBox(height: 10),
                                Text(
                                  [
                                    if (item.region.isNotEmpty) item.region,
                                    if (item.displayGenres.isNotEmpty)
                                      item.displayGenres.join(' / '),
                                    if (item.isSeriesLike &&
                                        item.detailEpisodeCountLabel != null)
                                      item.seasons.length > 1
                                          ? '${item.seasons.length} 季 · ${item.detailEpisodeCountLabel}'
                                          : item.detailEpisodeCountLabel!,
                                    if (item.isMovie && item.sizeBytes > 0)
                                      MediaUtils.formatBytes(item.sizeBytes),
                                  ].join('  ·  '),
                                  style: RwTypography.bodySm(
                                    const Color(0xFFBDC4DA),
                                  ).copyWith(
                                    fontFeatures: RwTypography.tabular,
                                  ),
                                ),
                              ],
                              const SizedBox(height: 18),
                              Wrap(
                                spacing: 12,
                                runSpacing: 8,
                                crossAxisAlignment: WrapCrossAlignment.center,
                                children: [
                                  FilledButton.icon(
                                    onPressed: _handlePrimaryPlay,
                                    style: FilledButton.styleFrom(
                                      backgroundColor: Colors.white,
                                      foregroundColor: _cinemaBg,
                                      elevation: 0,
                                      padding: const EdgeInsets.symmetric(
                                        horizontal: 24,
                                        vertical: 13,
                                      ),
                                    ),
                                    icon: const Icon(
                                      Icons.play_arrow_rounded,
                                      size: 20,
                                    ),
                                    label: Text(
                                      primaryCtaLabel,
                                      style: RwTypography.labelLg(
                                        _cinemaBg,
                                        weight: FontWeight.w600,
                                      ),
                                    ),
                                  ),
                                  if (canFavorite)
                                    OutlinedButton.icon(
                                      onPressed: widget.onToggleFavorite,
                                      style: OutlinedButton.styleFrom(
                                        backgroundColor: favorited
                                            ? _accentLight.withValues(
                                                alpha: 0.22,
                                              )
                                            : const Color(0x661A1E2D),
                                        foregroundColor: favorited
                                            ? _accentLight
                                            : Colors.white,
                                        side: BorderSide(
                                          color: favorited
                                              ? _accentLight.withValues(
                                                  alpha: 0.55,
                                                )
                                              : const Color(0x47FFFFFF),
                                        ),
                                        padding: const EdgeInsets.symmetric(
                                          horizontal: 18,
                                          vertical: 13,
                                        ),
                                      ),
                                      icon: Icon(
                                        favorited
                                            ? Icons.favorite_rounded
                                            : Icons.favorite_border_rounded,
                                        size: 18,
                                      ),
                                      label: Text(
                                        favorited ? '已收藏' : '本地收藏',
                                        style: RwTypography.labelLg(
                                          favorited
                                              ? _accentLight
                                              : Colors.white,
                                        ),
                                      ),
                                    ),
                                  if (widget.onOpenFolder != null &&
                                      item.dirPath != null &&
                                      item.dirPath!.isNotEmpty)
                                    TextButton.icon(
                                      onPressed: () =>
                                          widget.onOpenFolder!(item.dirPath!),
                                      style: TextButton.styleFrom(
                                        foregroundColor:
                                            const Color(0xFFE0E6FA),
                                      ),
                                      icon: const Icon(
                                        Icons.folder_open_rounded,
                                        size: 18,
                                      ),
                                      label: Text(
                                        '定位目录',
                                        style: RwTypography.labelLg(
                                          const Color(0xFFE0E6FA),
                                        ),
                                      ),
                                    ),
                                ],
                              ),
                              if (hasIncompleteResume) ...[
                                const SizedBox(height: 12),
                                Row(
                                  mainAxisSize: MainAxisSize.min,
                                  children: [
                                    SizedBox(
                                      width: 220,
                                      height: 4,
                                      child: ClipRRect(
                                        borderRadius:
                                            BorderRadius.circular(RwRadii.pill),
                                        child: LinearProgressIndicator(
                                          value: resume.ratio,
                                          backgroundColor:
                                              const Color(0x42FFFFFF),
                                          valueColor:
                                              const AlwaysStoppedAnimation<
                                                  Color>(
                                            _accentLight,
                                          ),
                                        ),
                                      ),
                                    ),
                                    const SizedBox(width: 10),
                                    Text(
                                      MediaUtils.formatRemaining(
                                        resume.progress.positionMs,
                                        resume.progress.durationMs,
                                      ),
                                      style: RwTypography.bodySm(
                                        const Color(0xFFD6DAE8),
                                      ).copyWith(
                                        fontFeatures: RwTypography.tabular,
                                      ),
                                    ),
                                  ],
                                ),
                              ],
                            ],
                          ),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
          ),

          // 完整简介（严格跟随当前日/夜主题）
          if (item.overview.isNotEmpty)
            Padding(
              padding: const EdgeInsets.fromLTRB(
                RwSpacing.xl,
                RwSpacing.lg,
                RwSpacing.xl,
                0,
              ),
              child: ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 880),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text('剧情简介', style: RwTypography.headlineMd(t.onSurface)),
                    const SizedBox(height: RwSpacing.sm),
                    Text(
                      item.overview,
                      style: RwTypography.bodyMd(t.onSurfaceVariant)
                          .copyWith(height: 1.7),
                    ),
                  ],
                ),
              ),
            ),

          // 电影路径信息（极简只读展示）
          if (item.isMovie && item.filePath != null && item.filePath!.isNotEmpty)
            Padding(
              padding: const EdgeInsets.fromLTRB(
                RwSpacing.xl,
                RwSpacing.lg,
                RwSpacing.xl,
                0,
              ),
              child: Container(
                padding: const EdgeInsets.symmetric(
                  horizontal: 16,
                  vertical: 12,
                ),
                decoration: BoxDecoration(
                  color: t.surfaceContainerLow
                      .withValues(alpha: t.isDark ? 0.72 : 0.90),
                  borderRadius: BorderRadius.circular(RwRadii.lg),
                  border: Border.all(color: t.rimBorder),
                ),
                child: Row(
                  children: [
                    Icon(
                      Icons.insert_drive_file_outlined,
                      size: 18,
                      color: t.onSurfaceVariant,
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: Text(
                        item.filePath!,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: RwTypography.monoSm(
                          t.onSurfaceVariant,
                          fontSize: 12,
                        ),
                      ),
                    ),
                    if (item.sizeBytes > 0) ...[
                      const SizedBox(width: 12),
                      Text(
                        MediaUtils.formatBytes(item.sizeBytes),
                        style: RwTypography.monoSm(
                          t.onSurfaceVariant,
                          fontSize: 12,
                        ),
                      ),
                    ],
                  ],
                ),
              ),
            ),

          // 剧集 / 动漫 分季与选集区（B 站风格极简紧凑数字方格）
          if (seasons.isNotEmpty)
            Padding(
              padding: const EdgeInsets.fromLTRB(
                RwSpacing.xl,
                RwSpacing.xl,
                RwSpacing.xl,
                0,
              ),
              child: _buildEpisodesSection(t, seasons, activeSeason),
            ),
        ],
      ),
    );
  }

  Widget _buildEpisodesSection(
    RwThemeTokens t,
    List<CatalogSeason> seasons,
    CatalogSeason? activeSeason,
  ) {
    final safeSeasonIdx = _selectedSeasonIdx.clamp(0, seasons.length - 1);
    final episodes = activeSeason?.episodes ?? const <CatalogEpisode>[];
    final hasSegments = episodes.length > _segmentSize;
    final segments = hasSegments ? _buildSegments(episodes) : const <_EpisodeSegment>[];
    final safeSegIdx =
        hasSegments ? _selectedSegmentIdx.clamp(0, segments.length - 1) : 0;
    final displaySegments = _reverseOrder ? segments.reversed.toList() : segments;

    final int sliceStart = hasSegments ? segments[safeSegIdx].start : 0;
    final int sliceEnd = hasSegments ? segments[safeSegIdx].end : episodes.length;
    final visibleIndices = <int>[
      for (var i = sliceStart; i < sliceEnd; i++) i,
    ];
    if (_reverseOrder) {
      visibleIndices.setAll(0, visibleIndices.reversed.toList());
    }
    final latestWatchedIdx = _findLatestWatchedIndex(episodes);

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        // 顶栏：左侧「选集 + 分季胶囊 / 共 N 集」，右侧「正倒序 + 视图切换」
        Row(
          crossAxisAlignment: CrossAxisAlignment.center,
          children: [
            Expanded(
              child: Wrap(
                spacing: RwSpacing.md,
                runSpacing: RwSpacing.sm,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  Text(
                    '选集',
                    style: RwTypography.headlineMd(t.onSurface),
                  ),
                  if (seasons.length > 1) ...[
                    Wrap(
                      spacing: RwSpacing.sm,
                      runSpacing: RwSpacing.sm,
                      children: [
                        for (var i = 0; i < seasons.length; i++)
                          RwFilterPill(
                            label: seasons[i].name,
                            selected: i == safeSeasonIdx,
                            onTap: () => setState(() {
                              _selectedSeasonIdx = i;
                              _syncSegmentForSeason(seasons[i]);
                            }),
                          ),
                      ],
                    ),
                    if (activeSeason != null)
                      RwPillBadge(
                        label: widget.item.seasonCountBadgeLabel(activeSeason),
                        isMono: false,
                      ),
                  ] else if (activeSeason != null)
                    RwPillBadge(
                      label: widget.item.detailEpisodeCountLabel ??
                          '共 ${activeSeason.episodes.length} 集',
                      isMono: false,
                    ),
                ],
              ),
            ),
            const SizedBox(width: RwSpacing.sm),
            Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                _EpisodeHeaderIconButton(
                  key: const ValueKey<String>('episode-sort-toggle'),
                  icon: Icons.swap_vert_rounded,
                  tooltip: _reverseOrder
                      ? '倒序（N → 1），点击切换正序'
                      : '正序（1 → N），点击切换倒序',
                  active: _reverseOrder,
                  onTap: () {
                    setState(() {
                      _reverseOrder = !_reverseOrder;
                      if (hasSegments) {
                        _selectedSegmentIdx =
                            _reverseOrder ? segments.length - 1 : 0;
                      }
                    });
                  },
                ),
                const SizedBox(width: 6),
                _EpisodeHeaderIconButton(
                  key: const ValueKey<String>('episode-view-toggle'),
                  icon: _listViewMode
                      ? Icons.grid_view_rounded
                      : Icons.view_list_rounded,
                  tooltip: _listViewMode
                      ? '切换为紧凑数字方格'
                      : '切换为精简列表',
                  active: _listViewMode,
                  onTap: () => setState(() => _listViewMode = !_listViewMode),
                ),
              ],
            ),
          ],
        ),
        // 长剧自动分段 Tab（单季 > 30 集）
        if (hasSegments) ...[
          const SizedBox(height: 12),
          SingleChildScrollView(
            scrollDirection: Axis.horizontal,
            child: Row(
              children: [
                for (var i = 0; i < displaySegments.length; i++) ...[
                  if (i > 0) const SizedBox(width: 8),
                  _EpisodeSegmentPill(
                    key: ValueKey<String>(
                      'episode-segment:${displaySegments[i].index}:${displaySegments[i].label}',
                    ),
                    label: displaySegments[i].label,
                    selected: displaySegments[i].index == safeSegIdx,
                    onTap: () => setState(
                      () => _selectedSegmentIdx = displaySegments[i].index,
                    ),
                  ),
                ],
              ],
            ),
          ),
        ],
        const SizedBox(height: RwSpacing.md),
        if (activeSeason != null && episodes.isNotEmpty)
          Builder(
            builder: (context) {
              final duplicateEpNumbers =
                  PlayerEpisodeItem.findDuplicateCatalogEpisodeNumbers(
                episodes,
              );
              if (_listViewMode) {
                return LayoutBuilder(
                  builder: (context, constraints) {
                    final w = constraints.maxWidth;
                    final cols = w >= 980 ? 3 : (w >= 640 ? 2 : 1);
                    const gap = 14.0;
                    final cardWidth = (w - gap * (cols - 1)) / cols;
                    return Wrap(
                      spacing: gap,
                      runSpacing: gap,
                      children: [
                        for (final idx in visibleIndices)
                          SizedBox(
                            width: cardWidth,
                            child: _EpisodeCard(
                              key: ValueKey<String>(
                                'episode-card:${activeSeason.seasonNumber}:${episodes[idx].normalizedPath}',
                              ),
                              episode: episodes[idx],
                              isDuplicate: episodes[idx].episodeNumber > 0 &&
                                  duplicateEpNumbers.contains(
                                    episodes[idx].episodeNumber,
                                  ),
                              progress: widget.progressMap[
                                  LocalAppState.progressKey(
                                episodes[idx].normalizedPath,
                              )],
                              onTap: () => widget.onPlayEpisode(
                                activeSeason,
                                episodes[idx],
                              ),
                            ),
                          ),
                      ],
                    );
                  },
                );
              }
              return Wrap(
                spacing: 10,
                runSpacing: 10,
                children: [
                  for (final idx in visibleIndices)
                    _EpisodeGridTile(
                      key: ValueKey<String>(
                        'episode-tile:${activeSeason.seasonNumber}:${episodes[idx].normalizedPath}',
                      ),
                      displayNumber: episodes[idx].episodeNumber > 0
                          ? episodes[idx].episodeNumber
                          : idx + 1,
                      episode: episodes[idx],
                      isDuplicate: episodes[idx].episodeNumber > 0 &&
                          duplicateEpNumbers.contains(
                            episodes[idx].episodeNumber,
                          ),
                      progress: widget.progressMap[
                          LocalAppState.progressKey(
                        episodes[idx].normalizedPath,
                      )],
                      isLatestResume: idx == latestWatchedIdx,
                      onTap: () => widget.onPlayEpisode(
                        activeSeason,
                        episodes[idx],
                      ),
                    ),
                ],
              );
            },
          )
        else
          const RwEmptyState(
            icon: Icons.video_file_outlined,
            title: '当前季暂无分集',
            subtitle: '索引中未包含此季的视频文件条目。',
          ),
      ],
    );
  }
}

class _EpisodeSegment {
  final int index;
  final int start;
  final int end;
  final String label;

  const _EpisodeSegment({
    required this.index,
    required this.start,
    required this.end,
    required this.label,
  });
}

class _EpisodeHeaderIconButton extends StatefulWidget {
  final IconData icon;
  final String tooltip;
  final bool active;
  final VoidCallback onTap;

  const _EpisodeHeaderIconButton({
    super.key,
    required this.icon,
    required this.tooltip,
    required this.active,
    required this.onTap,
  });

  @override
  State<_EpisodeHeaderIconButton> createState() =>
      _EpisodeHeaderIconButtonState();
}

class _EpisodeHeaderIconButtonState extends State<_EpisodeHeaderIconButton> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final fg = widget.active
        ? t.primary
        : (_hovered ? t.onSurface : t.onSurfaceVariant);
    final bg = widget.active
        ? t.primary.withValues(alpha: t.isDark ? 0.16 : 0.10)
        : (_hovered
            ? (t.isDark
                ? t.surfaceContainerHigh.withValues(alpha: 0.90)
                : t.surfaceContainerHigh.withValues(alpha: 0.85))
            : t.surfaceContainerLow.withValues(alpha: t.isDark ? 0.72 : 0.90));
    final borderColor = widget.active
        ? t.primary.withValues(alpha: t.isDark ? 0.42 : 0.34)
        : (_hovered ? t.rimBorderStrong : t.rimBorder);

    return Tooltip(
      message: widget.tooltip,
      waitDuration: const Duration(milliseconds: 280),
      child: MouseRegion(
        cursor: SystemMouseCursors.click,
        onEnter: (_) => setState(() => _hovered = true),
        onExit: (_) => setState(() => _hovered = false),
        child: GestureDetector(
          behavior: HitTestBehavior.opaque,
          onTap: widget.onTap,
          child: AnimatedContainer(
            duration: const Duration(milliseconds: 140),
            curve: Curves.easeOut,
            width: 34,
            height: 34,
            alignment: Alignment.center,
            decoration: BoxDecoration(
              color: bg,
              borderRadius: BorderRadius.circular(10),
              border: Border.all(color: borderColor),
            ),
            child: Icon(widget.icon, size: 18, color: fg),
          ),
        ),
      ),
    );
  }
}

class _EpisodeSegmentPill extends StatefulWidget {
  final String label;
  final bool selected;
  final VoidCallback onTap;

  const _EpisodeSegmentPill({
    super.key,
    required this.label,
    required this.selected,
    required this.onTap,
  });

  @override
  State<_EpisodeSegmentPill> createState() => _EpisodeSegmentPillState();
}

class _EpisodeSegmentPillState extends State<_EpisodeSegmentPill> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final bg = widget.selected
        ? t.primary.withValues(alpha: t.isDark ? 0.18 : 0.12)
        : (_hovered
            ? t.surfaceContainerHigh.withValues(alpha: t.isDark ? 0.85 : 0.90)
            : t.surfaceContainerLow.withValues(alpha: t.isDark ? 0.65 : 0.88));
    final borderColor = widget.selected
        ? t.primary.withValues(alpha: t.isDark ? 0.55 : 0.45)
        : (_hovered ? t.rimBorderStrong : t.rimBorder);
    final fg = widget.selected
        ? t.primary
        : (_hovered ? t.onSurface : t.onSurfaceVariant);

    return MouseRegion(
      cursor: SystemMouseCursors.click,
      onEnter: (_) => setState(() => _hovered = true),
      onExit: (_) => setState(() => _hovered = false),
      child: GestureDetector(
        behavior: HitTestBehavior.opaque,
        onTap: widget.onTap,
        child: AnimatedContainer(
          duration: const Duration(milliseconds: 140),
          curve: Curves.easeOut,
          height: 30,
          padding: const EdgeInsets.symmetric(horizontal: 12),
          alignment: Alignment.center,
          decoration: BoxDecoration(
            color: bg,
            borderRadius: BorderRadius.circular(RwRadii.pill),
            border: Border.all(color: borderColor),
          ),
          child: Text(
            widget.label,
            style: RwTypography.monoSm(
              fg,
              fontSize: 12,
              weight: widget.selected ? FontWeight.w600 : FontWeight.w500,
            ),
          ),
        ),
      ),
    );
  }
}

class _EpisodeGridTile extends StatefulWidget {
  final int displayNumber;
  final CatalogEpisode episode;
  final PlaybackProgress? progress;
  final bool isLatestResume;
  final bool isDuplicate;
  final VoidCallback onTap;

  const _EpisodeGridTile({
    super.key,
    required this.displayNumber,
    required this.episode,
    required this.progress,
    required this.isLatestResume,
    this.isDuplicate = false,
    required this.onTap,
  });

  @override
  State<_EpisodeGridTile> createState() => _EpisodeGridTileState();
}

class _EpisodeGridTileState extends State<_EpisodeGridTile> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final ep = widget.episode;
    final prog = widget.progress;
    final hasProgress = prog != null && prog.durationMs > 0 && prog.positionMs > 0;
    final ratio = hasProgress
        ? (prog.positionMs / prog.durationMs).clamp(0.0, 1.0)
        : 0.0;
    final completed = RwCatalog.isCompleted(prog);
    final inProgress = hasProgress && !completed;

    final statusLabel = completed
        ? '已看完'
        : inProgress
            ? MediaUtils.formatRemaining(prog.positionMs, prog.durationMs)
            : '未观看';
    final tooltipParts = <String>[
      '第 ${widget.displayNumber} 集',
      if (widget.isDuplicate) '重复集号',
      statusLabel,
      if (ep.sizeBytes > 0) MediaUtils.formatBytes(ep.sizeBytes),
      if (ep.fileName.isNotEmpty) ep.fileName,
    ];

    final Color bg;
    final Color borderColor;
    final Color textColor;
    final double borderWidth;

    if (inProgress) {
      bg = t.primary.withValues(
        alpha: _hovered
            ? (t.isDark ? 0.24 : 0.16)
            : (t.isDark ? 0.16 : 0.10),
      );
      borderColor = t.primary.withValues(
        alpha: _hovered
            ? (t.isDark ? 0.85 : 0.72)
            : (widget.isLatestResume
                ? (t.isDark ? 0.75 : 0.62)
                : (t.isDark ? 0.52 : 0.44)),
      );
      borderWidth = widget.isLatestResume ? 1.2 : 1.0;
      textColor = t.primary;
    } else if (completed) {
      bg = _hovered
          ? (t.isDark
              ? t.surfaceContainerHigh.withValues(alpha: 0.90)
              : t.surfaceContainerLowest)
          : t.surfaceContainerLow.withValues(alpha: t.isDark ? 0.58 : 0.82);
      borderColor = _hovered
          ? t.statusOnline.withValues(alpha: 0.45)
          : t.rimBorder;
      borderWidth = 1.0;
      textColor = _hovered
          ? t.onSurface
          : t.onSurface.withValues(alpha: t.isDark ? 0.42 : 0.45);
    } else {
      bg = _hovered
          ? (t.isDark
              ? t.surfaceContainerHigh.withValues(alpha: 0.95)
              : t.surfaceContainerLowest)
          : (t.isDark
              ? t.surfaceContainerHigh.withValues(alpha: 0.56)
              : t.surfaceContainerLow);
      borderColor = _hovered
          ? t.primary.withValues(alpha: t.isDark ? 0.48 : 0.38)
          : t.rimBorder;
      borderWidth = 1.0;
      textColor = _hovered ? t.primary : t.onSurface;
    }

    return Tooltip(
      message: tooltipParts.join(' · '),
      waitDuration: const Duration(milliseconds: 280),
      child: MouseRegion(
        cursor: SystemMouseCursors.click,
        onEnter: (_) => setState(() => _hovered = true),
        onExit: (_) => setState(() => _hovered = false),
        child: GestureDetector(
          behavior: HitTestBehavior.opaque,
          onTap: widget.onTap,
          child: AnimatedContainer(
            duration: const Duration(milliseconds: 140),
            curve: Curves.easeOut,
            width: 68,
            height: 44,
            decoration: BoxDecoration(
              color: bg,
              borderRadius: BorderRadius.circular(10),
              border: Border.all(color: borderColor, width: borderWidth),
              boxShadow: _hovered
                  ? [
                      BoxShadow(
                        color: (inProgress ? t.primary : Colors.black)
                            .withValues(alpha: t.isDark ? 0.22 : 0.08),
                        blurRadius: 12,
                        offset: const Offset(0, 4),
                      ),
                    ]
                  : null,
            ),
            child: ClipRRect(
              borderRadius: BorderRadius.circular(9),
              child: Stack(
                fit: StackFit.expand,
                children: [
                  Center(
                    child: Text(
                      '${widget.displayNumber}',
                      style: RwTypography.monoSm(
                        textColor,
                        fontSize: 13.5,
                        weight: inProgress
                            ? (widget.isLatestResume
                                ? FontWeight.w700
                                : FontWeight.w600)
                            : FontWeight.w500,
                      ),
                    ),
                  ),
                  if (widget.isDuplicate)
                    Positioned(
                      top: 3,
                      left: 4,
                      child: Container(
                        padding: const EdgeInsets.symmetric(
                          horizontal: 3,
                          vertical: 0.5,
                        ),
                        decoration: BoxDecoration(
                          color: const Color(0x40F59E0B),
                          borderRadius: BorderRadius.circular(3),
                        ),
                        child: Text(
                          '重',
                          style: TextStyle(
                            fontSize: 8.5,
                            height: 1.1,
                            fontWeight: FontWeight.w700,
                            color: t.isDark
                                ? const Color(0xFFFCD34D)
                                : const Color(0xFFB45309),
                          ),
                        ),
                      ),
                    ),
                  if (completed)
                    Positioned(
                      top: 6,
                      right: 6,
                      child: Container(
                        width: 5,
                        height: 5,
                        decoration: BoxDecoration(
                          color: t.statusOnline,
                          shape: BoxShape.circle,
                        ),
                      ),
                    ),
                  if (inProgress)
                    Positioned(
                      left: 0,
                      right: 0,
                      bottom: 0,
                      height: 2.5,
                      child: Stack(
                        fit: StackFit.expand,
                        children: [
                          ColoredBox(
                            color: t.primary.withValues(
                              alpha: t.isDark ? 0.22 : 0.16,
                            ),
                          ),
                          Align(
                            alignment: Alignment.centerLeft,
                            child: FractionallySizedBox(
                              widthFactor: ratio.clamp(0.04, 1.0),
                              child: ColoredBox(color: t.accent),
                            ),
                          ),
                        ],
                      ),
                    ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}

class _EpisodeCard extends StatefulWidget {
  final CatalogEpisode episode;
  final PlaybackProgress? progress;
  final bool isDuplicate;
  final VoidCallback onTap;

  const _EpisodeCard({
    super.key,
    required this.episode,
    required this.progress,
    this.isDuplicate = false,
    required this.onTap,
  });

  @override
  State<_EpisodeCard> createState() => _EpisodeCardState();
}

class _EpisodeCardState extends State<_EpisodeCard> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final ep = widget.episode;
    final prog = widget.progress;
    final hasProgress = prog != null && prog.durationMs > 0 && prog.positionMs > 0;
    final ratio = hasProgress
        ? (prog.positionMs / prog.durationMs).clamp(0.0, 1.0)
        : 0.0;
    final completed = RwCatalog.isCompleted(prog);
    final quality = ep.primaryQualityBadge;
    final epLabel = ep.episodeNumber > 0
        ? ep.episodeNumber.toString().padLeft(2, '0')
        : '•';

    return MouseRegion(
      cursor: SystemMouseCursors.click,
      onEnter: (_) => setState(() => _hovered = true),
      onExit: (_) => setState(() => _hovered = false),
      child: GestureDetector(
        onTap: widget.onTap,
        child: AnimatedContainer(
          duration: const Duration(milliseconds: 160),
          curve: Curves.easeOut,
          padding: const EdgeInsets.all(14),
          decoration: BoxDecoration(
            color: _hovered
                ? (t.isDark
                    ? t.surfaceContainerHigh
                    : t.surfaceContainerLowest)
                : t.surfaceContainerLow.withValues(alpha: t.isDark ? 0.78 : 0.90),
            borderRadius: BorderRadius.circular(RwRadii.lg),
            border: Border.all(
              color: _hovered ? t.primary.withValues(alpha: 0.35) : t.rimBorder,
            ),
            boxShadow: _hovered ? t.cardShadow : null,
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Container(
                    width: 36,
                    height: 36,
                    alignment: Alignment.center,
                    decoration: BoxDecoration(
                      color: completed
                          ? t.statusOnline.withValues(alpha: 0.14)
                          : (_hovered
                              ? t.primary.withValues(alpha: 0.18)
                              : t.surfaceContainerHigh
                                  .withValues(alpha: t.isDark ? 0.7 : 0.9)),
                      borderRadius: BorderRadius.circular(RwRadii.base),
                    ),
                    child: Text(
                      epLabel,
                      style: RwTypography.monoSm(
                        completed
                            ? t.statusOnline
                            : (_hovered ? t.primary : t.onSurface),
                        fontSize: 13,
                        weight: FontWeight.w600,
                      ),
                    ),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          ep.title,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: RwTypography.bodyMd(
                            t.onSurface,
                            weight: FontWeight.w500,
                          ),
                        ),
                        const SizedBox(height: 2),
                        Text(
                          ep.fileName,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: RwTypography.monoSm(
                            t.onSurfaceVariant.withValues(alpha: 0.8),
                            fontSize: 11,
                          ),
                        ),
                      ],
                    ),
                  ),
                  if (widget.isDuplicate) ...[
                    const SizedBox(width: 8),
                    RwPillBadge(
                      label: '重复',
                      isMono: false,
                      foregroundColor: t.isDark
                          ? const Color(0xFFFCD34D)
                          : const Color(0xFFB45309),
                      backgroundColor: const Color(0x28F59E0B),
                      borderColor: const Color(0x66F59E0B),
                      fontSize: 11,
                    ),
                  ],
                  if (completed) ...[
                    const SizedBox(width: 8),
                    RwPillBadge(
                      label: '已看完',
                      isMono: false,
                      foregroundColor: t.statusOnline,
                      backgroundColor: t.statusOnline.withValues(alpha: 0.12),
                      borderColor: t.statusOnline.withValues(alpha: 0.25),
                      fontSize: 11,
                    ),
                  ] else if (quality != null) ...[
                    const SizedBox(width: 8),
                    RwPillBadge(
                      label: quality,
                      fontSize: 11,
                      foregroundColor: t.onSurfaceVariant,
                    ),
                  ],
                ],
              ),
              const SizedBox(height: 10),
              Row(
                children: [
                  if (ep.sizeBytes > 0)
                    Text(
                      MediaUtils.formatBytes(ep.sizeBytes),
                      style: RwTypography.monoSm(
                        t.onSurfaceVariant,
                        fontSize: 11,
                      ),
                    ),
                  const Spacer(),
                  if (hasProgress && !completed)
                    Text(
                      '${(ratio * 100).round()}% · ${MediaUtils.formatRemaining(prog.positionMs, prog.durationMs)}',
                      style: RwTypography.labelMd(t.primary)
                          .copyWith(fontSize: 11, fontFeatures: RwTypography.tabular),
                    ),
                ],
              ),
              if (hasProgress) ...[
                const SizedBox(height: 6),
                SizedBox(
                  height: 3,
                  child: ClipRRect(
                    borderRadius: BorderRadius.circular(RwRadii.pill),
                    child: LinearProgressIndicator(
                      value: ratio,
                      backgroundColor:
                          t.surfaceContainerHighest.withValues(alpha: 0.6),
                      valueColor: AlwaysStoppedAnimation<Color>(
                        completed ? t.statusOnline : t.primary,
                      ),
                    ),
                  ),
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}
