import 'dart:async';
import 'dart:ui';

import 'package:flutter/material.dart';

import '../../../models/catalog_models.dart';
import '../../../models/source_config.dart';
import '../../theme/rw_glass.dart';
import '../../theme/rw_theme_tokens.dart';
import '../../../core/utils/media_utils.dart';
import '../cache/poster_cache.dart';

/// 桌面端影视海报墙视图（对齐 Stitch `rw_player_1` / `rw_player_3`）。
/// 保留完整 Hero Banner 不销毁，采用 `SliverPersistentHeader(pinned: true)` 磨砂吸顶分类栏
/// 与丝滑滚动定位动画，严格遵循日/夜双主题与零 1px 硬实线分割原则。
class LibraryWallPage extends StatefulWidget {
  /// `'movie'` | `'series'` | `'anime'`
  final String mediaType;
  final RwCatalog catalog;
  final Map<String, PlaybackProgress> progressMap;
  final String globalSearchQuery;
  final String? catalogToken;
  final Uri? catalogOriginUri;
  final bool hasConnection;
  final bool isSyncing;
  final ValueChanged<CatalogItem> onOpenDetail;
  final ValueChanged<CatalogItem> onQuickPlay;
  final VoidCallback? onClearSearch;
  final VoidCallback onGoFiles;
  final VoidCallback onGoSettings;

  const LibraryWallPage({
    super.key,
    required this.mediaType,
    required this.catalog,
    required this.progressMap,
    this.globalSearchQuery = '',
    this.catalogToken,
    this.catalogOriginUri,
    required this.hasConnection,
    this.isSyncing = false,
    required this.onOpenDetail,
    required this.onQuickPlay,
    this.onClearSearch,
    required this.onGoFiles,
    required this.onGoSettings,
  });

  @override
  State<LibraryWallPage> createState() => _LibraryWallPageState();
}

class _LibraryWallPageState extends State<LibraryWallPage>
    with SingleTickerProviderStateMixin {
  static const double _heroTopPadding = RwSpacing.sm;
  static const double _defaultHeroHeight = 372.0;
  static const double _heroBottomGap = RwSpacing.md;

  final GlobalKey _heroMeasureKey = GlobalKey();
  final ScrollController _scrollCtrl = ScrollController();
  Timer? _prefetchTimer;
  String? _lastPrefetchSignature;
  late final AnimationController _gridAnimCtrl = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 200),
    value: 1.0,
  );
  late final Animation<double> _gridAnim = CurvedAnimation(
    parent: _gridAnimCtrl,
    curve: Curves.easeOutCubic,
  );

  String _selectedGenre = '全部';
  String _selectedRegion = '全部地区';

  ({String title, String sectionTitle, IconData icon, String emptyTitle})
      get _meta => switch (widget.mediaType) {
            'series' => (
                title: '剧集',
                sectionTitle: '剧集库',
                icon: Icons.tv_outlined,
                emptyTitle: '剧集海报墙暂无索引内容',
              ),
            'anime' => (
                title: '动漫',
                sectionTitle: '动漫库',
                icon: Icons.auto_awesome_outlined,
                emptyTitle: '动漫海报墙暂无索引内容',
              ),
            _ => (
                title: '电影',
                sectionTitle: '影视库',
                icon: Icons.movie_outlined,
                emptyTitle: '电影海报墙暂无索引内容',
              ),
          };

  @override
  void initState() {
    super.initState();
    _scheduleBackdropPrefetch();
  }

  @override
  void dispose() {
    _prefetchTimer?.cancel();
    _gridAnimCtrl.dispose();
    _scrollCtrl.dispose();
    super.dispose();
  }

  @override
  void didUpdateWidget(covariant LibraryWallPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.mediaType != widget.mediaType) {
      _selectedGenre = '全部';
      _selectedRegion = '全部地区';
      if (_scrollCtrl.hasClients && _scrollCtrl.offset != 0) {
        _scrollCtrl.jumpTo(0);
      }
      _gridAnimCtrl.value = 1.0;
      _scheduleBackdropPrefetch();
      return;
    }

    final items = widget.catalog.itemsForType(widget.mediaType);
    if (_selectedGenre != '全部') {
      final genres = RwCatalog.collectGenres(items);
      if (!genres.contains(_selectedGenre)) {
        _selectedGenre = '全部';
      }
    }
    if (_selectedRegion != '全部地区') {
      final regions = RwCatalog.collectRegions(items);
      if (!regions.contains(_selectedRegion)) {
        _selectedRegion = '全部地区';
      }
    }

    if (oldWidget.catalog != widget.catalog ||
        oldWidget.catalogToken != widget.catalogToken ||
        oldWidget.catalogOriginUri != widget.catalogOriginUri) {
      _scheduleBackdropPrefetch();
    }
  }

  /// 首屏渲染稳定后，低优先级静默预取当前分类影片的 `backdrop`（不抢前台海报带宽）。
  void _scheduleBackdropPrefetch() {
    final items = widget.catalog.itemsForType(widget.mediaType);
    if (items.isEmpty) {
      _prefetchTimer?.cancel();
      _lastPrefetchSignature = null;
      return;
    }

    final authToken = _resolveAuthToken() ?? '';
    final signature =
        '${widget.mediaType}:${items.length}:${items.first.id}:${items.last.id}:$authToken';
    if (signature == _lastPrefetchSignature) return;
    _lastPrefetchSignature = signature;

    _prefetchTimer?.cancel();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      _prefetchTimer = Timer(const Duration(milliseconds: 900), () {
        if (!mounted) return;
        final urls = <String>[];
        for (final item in widget.catalog.itemsForType(widget.mediaType)) {
          final url = widget.catalog.resolveImageUrl(item.backdrop);
          if (url != null && url.isNotEmpty) {
            urls.add(url);
          }
        }
        if (urls.isEmpty) return;
        PosterCache.prefetchUrls(
          urls,
          bearerToken: _resolveAuthToken(),
          authOriginUri: widget.catalogOriginUri ?? widget.catalog.catalogUri,
        );
      });
    });
  }

  String? _resolveAuthToken() {
    final tok = widget.catalogToken?.trim();
    return (tok != null && tok.isNotEmpty) ? tok : null;
  }

  /// 动态测量 Hero 区域实际占位高度（含上下间距），避免硬编码偏移。
  double _measureHeroScrollOffset() {
    final renderObj = _heroMeasureKey.currentContext?.findRenderObject();
    if (renderObj is RenderBox && renderObj.hasSize) {
      return renderObj.size.height + _heroTopPadding + _heroBottomGap;
    }
    return _defaultHeroHeight + _heroTopPadding + _heroBottomGap;
  }

  void _scheduleScrollForFilter({required bool hasHero}) {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !_scrollCtrl.hasClients) return;
      final isAllReset =
          _selectedGenre == '全部' && _selectedRegion == '全部地区';
      if (isAllReset) {
        if (_scrollCtrl.offset > 0) {
          _scrollCtrl.animateTo(
            0,
            duration: const Duration(milliseconds: 320),
            curve: Curves.easeOutCubic,
          );
        }
        return;
      }
      if (!hasHero) return;
      final heroOffset = _measureHeroScrollOffset();
      final maxExtent = _scrollCtrl.position.maxScrollExtent;
      final target = heroOffset.clamp(0.0, maxExtent);
      if (_scrollCtrl.offset < target - 0.5) {
        _scrollCtrl.animateTo(
          target,
          duration: const Duration(milliseconds: 320),
          curve: Curves.easeOutCubic,
        );
      }
    });
  }

  void _selectGenre(String genre, {required bool hasHero}) {
    if (_selectedGenre != genre) {
      setState(() => _selectedGenre = genre);
      _gridAnimCtrl.forward(from: 0.0);
    }
    _scheduleScrollForFilter(hasHero: hasHero);
  }

  void _selectRegion(String region, {required bool hasHero}) {
    if (_selectedRegion != region) {
      setState(() => _selectedRegion = region);
      _gridAnimCtrl.forward(from: 0.0);
    }
    _scheduleScrollForFilter(hasHero: hasHero);
  }

  void _resetFilters({required bool hasHero}) {
    final changed = _selectedGenre != '全部' || _selectedRegion != '全部地区';
    if (changed) {
      setState(() {
        _selectedGenre = '全部';
        _selectedRegion = '全部地区';
      });
      _gridAnimCtrl.forward(from: 0.0);
    }
    widget.onClearSearch?.call();
    _scheduleScrollForFilter(hasHero: hasHero);
  }

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final meta = _meta;
    final allCategoryItems = widget.catalog.itemsForType(widget.mediaType);

    if (allCategoryItems.isEmpty) {
      return Padding(
        padding: const EdgeInsets.fromLTRB(
          RwSpacing.xl,
          RwSpacing.xl,
          RwSpacing.xl,
          RwSpacing.xl,
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Text(meta.title, style: RwTypography.displayLg(t.onSurface)),
                if (widget.isSyncing) ...[
                  const SizedBox(width: 14),
                  SizedBox(
                    width: 18,
                    height: 18,
                    child: CircularProgressIndicator(
                      strokeWidth: 2,
                      valueColor: AlwaysStoppedAnimation<Color>(t.primary),
                    ),
                  ),
                ],
              ],
            ),
            const SizedBox(height: RwSpacing.lg),
            Expanded(
              child: RwEmptyState(
                icon: meta.icon,
                badgeText:
                    widget.isSyncing ? '正在同步索引...' : 'rw_catalog.json v1',
                title: meta.emptyTitle,
                subtitle: widget.hasConnection
                    ? '未检测到该分类的索引条目。可在「设置 → 海报墙索引」配置 rw_catalog.json 地址，或在网盘根目录部署索引文件。\n当前也可直接前往「文件」浏览并播放视频。'
                    : '请先在「设置 → OpenList 连接」配置服务器地址，并按需配置海报墙索引地址。',
                primaryAction: FilledButton.icon(
                  onPressed: widget.hasConnection
                      ? widget.onGoFiles
                      : widget.onGoSettings,
                  icon: Icon(
                    widget.hasConnection
                        ? Icons.folder_open_rounded
                        : Icons.settings_rounded,
                    size: 18,
                  ),
                  label: Text(widget.hasConnection ? '前往文件浏览' : '去设置配置'),
                ),
                secondaryAction: widget.hasConnection
                    ? OutlinedButton.icon(
                        onPressed: widget.onGoSettings,
                        icon: const Icon(Icons.auto_stories_outlined, size: 18),
                        label: const Text('配置索引地址'),
                      )
                    : null,
              ),
            ),
          ],
        ),
      );
    }

    final genres = RwCatalog.collectGenres(allCategoryItems, maxCount: 9);
    final regions = RwCatalog.collectRegions(allCategoryItems);
    final query = widget.globalSearchQuery.trim();
    final filteredItems = RwCatalog.filterItems(
      allCategoryItems,
      genre: _selectedGenre == '全部' ? null : _selectedGenre,
      region: _selectedRegion == '全部地区' ? null : _selectedRegion,
      query: query,
    );

    final heroSelection = RwCatalog.pickHeroItem(
      allCategoryItems,
      widget.progressMap,
    );
    final hasHero = heroSelection != null;
    final authOrigin = widget.catalogOriginUri ?? widget.catalog.catalogUri;
    final authToken = _resolveAuthToken();
    final hasPillsRow = genres.isNotEmpty || regions.isNotEmpty;
    final stickyBarExtent = hasPillsRow ? 104.0 : 58.0;

    return LayoutBuilder(
      builder: (context, viewportConstraints) {
        final viewportHeight = viewportConstraints.maxHeight;
        const fallbackHeroExtent =
            _defaultHeroHeight + _heroTopPadding + _heroBottomGap;

        return CustomScrollView(
          controller: _scrollCtrl,
          slivers: [
            // 顶部全幅宽屏 Hero Banner（切换分类或地区时始终保留不销毁）
            if (heroSelection != null)
              SliverPadding(
                padding: const EdgeInsets.fromLTRB(
                  RwSpacing.xl,
                  _heroTopPadding,
                  RwSpacing.xl,
                  _heroBottomGap,
                ),
                sliver: SliverToBoxAdapter(
                  child: KeyedSubtree(
                    key: _heroMeasureKey,
                    child: _HeroBanner(
                      key: ValueKey<String>('hero:${heroSelection.item.id}'),
                      height: _defaultHeroHeight,
                      item: heroSelection.item,
                      resume: heroSelection.resume,
                      backdropUrl: widget.catalog.resolveImageUrl(
                        heroSelection.item.backdrop ??
                            heroSelection.item.poster,
                      ),
                      bearerToken: authToken,
                      authOriginUri: authOrigin,
                      fallbackIcon: meta.icon,
                      onPlay: () => widget.onQuickPlay(heroSelection.item),
                      onDetail: () => widget.onOpenDetail(heroSelection.item),
                    ),
                  ),
                ),
              ),

            // 磨砂吸顶分类栏（零 1px 硬实线）
            SliverPersistentHeader(
              pinned: true,
              delegate: _StickyFilterBarDelegate(
                extent: stickyBarExtent,
                sectionTitle: meta.sectionTitle,
                itemCount: filteredItems.length,
                query: query,
                isSyncing: widget.isSyncing,
                genres: genres,
                regions: regions,
                selectedGenre: _selectedGenre,
                selectedRegion: _selectedRegion,
                tokens: t,
                onClearSearch: widget.onClearSearch,
                onSelectGenre: (g) => _selectGenre(g, hasHero: hasHero),
                onSelectRegion: (r) => _selectRegion(r, hasHero: hasHero),
              ),
            ),

            // 响应式 5 列无边框 2:3 竖版海报网格（轻微 0.92 -> 1.0 过渡，消除闪黑）
            if (filteredItems.isEmpty)
              SliverPadding(
                padding: const EdgeInsets.fromLTRB(
                  RwSpacing.xl,
                  RwSpacing.md,
                  RwSpacing.xl,
                  RwSpacing.xl,
                ),
                sliver: SliverToBoxAdapter(
                  child: AnimatedBuilder(
                    animation: _gridAnim,
                    builder: (context, child) => Opacity(
                      opacity: 0.92 + 0.08 * _gridAnim.value,
                      child: child,
                    ),
                    child: RwEmptyState(
                      icon: Icons.search_off_rounded,
                      title: '没有匹配的影片',
                      subtitle: '当前筛选条件下没有结果，可以清空搜索词或切回「全部」。',
                      primaryAction: FilledButton.icon(
                        onPressed: () => _resetFilters(hasHero: hasHero),
                        icon: const Icon(Icons.filter_alt_off_rounded, size: 18),
                        label: const Text('重置筛选'),
                      ),
                    ),
                  ),
                ),
              )
            else
              SliverPadding(
                padding: const EdgeInsets.fromLTRB(
                  RwSpacing.xl,
                  RwSpacing.sm,
                  RwSpacing.xl,
                  RwSpacing.xl,
                ),
                sliver: SliverLayoutBuilder(
                  builder: (context, constraints) {
                    final w = constraints.crossAxisExtent;
                    final crossAxisCount = w >= 920
                        ? 5
                        : (w >= 700 ? 4 : (w >= 500 ? 3 : 2));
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
                          final item = filteredItems[index];
                          final lastEp = item.isSeriesLike
                              ? RwCatalog.lastWatchedEpisodeNumber(
                                  item,
                                  widget.progressMap,
                                )
                              : null;
                          return AnimatedBuilder(
                            animation: _gridAnim,
                            builder: (context, child) {
                              final v = _gridAnim.value;
                              return Opacity(
                                opacity: 0.92 + 0.08 * v,
                                child: Transform.translate(
                                  offset: Offset(0, 6 * (1 - v)),
                                  child: child,
                                ),
                              );
                            },
                            child: _PosterCard(
                              key: ValueKey<String>('poster:${item.id}'),
                              item: item,
                              posterUrl:
                                  widget.catalog.resolveImageUrl(item.poster),
                              backdropUrl:
                                  widget.catalog.resolveImageUrl(item.backdrop),
                              bearerToken: authToken,
                              authOriginUri: authOrigin,
                              fallbackIcon: meta.icon,
                              lastWatchedEpisode: lastEp,
                              onTap: () => widget.onOpenDetail(item),
                            ),
                          );
                        },
                        childCount: filteredItems.length,
                      ),
                    );
                  },
                ),
              ),

            // 动态底部补足占位：确保即使只有 1 张海报也能平稳吸顶且绝不强行弹回顶部
            if (hasHero && viewportHeight.isFinite)
              SliverLayoutBuilder(
                builder: (context, constraints) {
                  final measuredHero = _measureHeroScrollOffset();
                  final heroOffset =
                      measuredHero > 0 ? measuredHero : fallbackHeroExtent;
                  final targetTotalExtent = heroOffset + viewportHeight;
                  final neededSpacer =
                      (targetTotalExtent - constraints.precedingScrollExtent)
                          .clamp(0.0, double.infinity);
                  return SliverToBoxAdapter(
                    child: SizedBox(height: neededSpacer),
                  );
                },
              ),
          ],
        );
      },
    );
  }
}

class _StickyFilterBarDelegate extends SliverPersistentHeaderDelegate {
  final double extent;
  final String sectionTitle;
  final int itemCount;
  final String query;
  final bool isSyncing;
  final List<String> genres;
  final List<String> regions;
  final String selectedGenre;
  final String selectedRegion;
  final RwThemeTokens tokens;
  final VoidCallback? onClearSearch;
  final ValueChanged<String> onSelectGenre;
  final ValueChanged<String> onSelectRegion;

  const _StickyFilterBarDelegate({
    required this.extent,
    required this.sectionTitle,
    required this.itemCount,
    required this.query,
    required this.isSyncing,
    required this.genres,
    required this.regions,
    required this.selectedGenre,
    required this.selectedRegion,
    required this.tokens,
    this.onClearSearch,
    required this.onSelectGenre,
    required this.onSelectRegion,
  });

  @override
  double get minExtent => extent;

  @override
  double get maxExtent => extent;

  @override
  Widget build(
    BuildContext context,
    double shrinkOffset,
    bool overlapsContent,
  ) {
    final t = context.rwTokens;
    final isPinned = shrinkOffset > 0.5 || overlapsContent;
    final hasPillsRow = genres.isNotEmpty || regions.isNotEmpty;

    final content = Container(
      padding: const EdgeInsets.fromLTRB(
        RwSpacing.xl,
        10,
        RwSpacing.xl,
        10,
      ),
      decoration: BoxDecoration(
        color: isPinned
            ? t.background.withValues(alpha: t.isDark ? 0.78 : 0.84)
            : t.background.withValues(alpha: 0.0),
        boxShadow: isPinned
            ? [
                BoxShadow(
                  color: Colors.black.withValues(alpha: t.isDark ? 0.28 : 0.06),
                  blurRadius: 18,
                  offset: const Offset(0, 6),
                ),
              ]
            : null,
      ),
      child: Column(
        mainAxisAlignment: MainAxisAlignment.center,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Text(
                sectionTitle,
                style: RwTypography.headlineLg(t.onSurface),
              ),
              const SizedBox(width: 10),
              RwPillBadge(
                label: '$itemCount',
                fontSize: 12,
                foregroundColor: t.onSurfaceVariant,
                backgroundColor: t.surfaceContainerHigh
                    .withValues(alpha: t.isDark ? 0.55 : 0.8),
              ),
              if (query.isNotEmpty) ...[
                const SizedBox(width: 10),
                _SearchChip(
                  query: query,
                  onClear: onClearSearch,
                ),
              ],
              const Spacer(),
              if (isSyncing)
                Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    SizedBox(
                      width: 13,
                      height: 13,
                      child: CircularProgressIndicator(
                        strokeWidth: 1.8,
                        valueColor: AlwaysStoppedAnimation<Color>(t.primary),
                      ),
                    ),
                    const SizedBox(width: 6),
                    Text(
                      '同步中',
                      style: RwTypography.labelMd(t.onSurfaceVariant),
                    ),
                  ],
                ),
            ],
          ),
          if (hasPillsRow) ...[
            const SizedBox(height: 12),
            Row(
              children: [
                if (genres.isNotEmpty)
                  Expanded(
                    child: SingleChildScrollView(
                      scrollDirection: Axis.horizontal,
                      child: Row(
                        children: [
                          for (final g in ['全部', ...genres]) ...[
                            RwFilterPill(
                              label: g,
                              selected: selectedGenre == g,
                              onTap: () => onSelectGenre(g),
                            ),
                            const SizedBox(width: RwSpacing.sm),
                          ],
                        ],
                      ),
                    ),
                  )
                else
                  const Spacer(),
                if (regions.isNotEmpty) ...[
                  const SizedBox(width: RwSpacing.md),
                  _RegionSwitcher(
                    regions: regions,
                    selectedRegion: selectedRegion,
                    onSelect: onSelectRegion,
                  ),
                ],
              ],
            ),
          ],
        ],
      ),
    );

    if (!isPinned) return content;
    return ClipRect(
      child: BackdropFilter(
        filter: ImageFilter.blur(sigmaX: 24, sigmaY: 24),
        child: content,
      ),
    );
  }

  @override
  bool shouldRebuild(covariant _StickyFilterBarDelegate oldDelegate) {
    return oldDelegate.extent != extent ||
        oldDelegate.sectionTitle != sectionTitle ||
        oldDelegate.itemCount != itemCount ||
        oldDelegate.query != query ||
        oldDelegate.isSyncing != isSyncing ||
        oldDelegate.selectedGenre != selectedGenre ||
        oldDelegate.selectedRegion != selectedRegion ||
        oldDelegate.tokens != tokens ||
        !_listEquals(oldDelegate.genres, genres) ||
        !_listEquals(oldDelegate.regions, regions);
  }

  bool _listEquals(List<String> a, List<String> b) {
    if (identical(a, b)) return true;
    if (a.length != b.length) return false;
    for (var i = 0; i < a.length; i++) {
      if (a[i] != b[i]) return false;
    }
    return true;
  }
}

class _RegionSwitcher extends StatelessWidget {
  final List<String> regions;
  final String selectedRegion;
  final ValueChanged<String> onSelect;

  const _RegionSwitcher({
    required this.regions,
    required this.selectedRegion,
    required this.onSelect,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final options = ['全部地区', ...regions];
    return Container(
      padding: const EdgeInsets.all(3),
      decoration: BoxDecoration(
        color: t.isDark
            ? t.surfaceContainerHigh.withValues(alpha: 0.55)
            : t.surfaceContainerLow,
        borderRadius: BorderRadius.circular(RwRadii.pill),
        border: Border.all(color: t.rimBorder),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          for (final r in options)
            _RegionPillItem(
              label: r,
              selected: selectedRegion == r,
              onTap: () => onSelect(r),
            ),
        ],
      ),
    );
  }
}

class _RegionPillItem extends StatelessWidget {
  final String label;
  final bool selected;
  final VoidCallback onTap;

  const _RegionPillItem({
    required this.label,
    required this.selected,
    required this.onTap,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    return GestureDetector(
      onTap: onTap,
      behavior: HitTestBehavior.opaque,
      child: AnimatedContainer(
        duration: const Duration(milliseconds: 160),
        curve: Curves.easeOut,
        padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 4),
        decoration: BoxDecoration(
          color: selected ? t.inverseSurface : Colors.transparent,
          borderRadius: BorderRadius.circular(RwRadii.pill),
        ),
        child: Text(
          label,
          style: RwTypography.labelMd(
            selected ? t.inverseOnSurface : t.onSurfaceVariant,
          ).copyWith(fontSize: 12),
        ),
      ),
    );
  }
}

class _HeroBanner extends StatelessWidget {
  static const Color _cinemaBg = Color(0xFF12141E);
  static const Color _pillBg = Color(0x991A1E2D);
  static const Color _pillBorder = Color(0x2EFFFFFF);
  static const Color _accentLight = Color(0xFFB4C5FF);

  final double height;
  final CatalogItem item;
  final CatalogResumeInfo? resume;
  final String? backdropUrl;
  final String? bearerToken;
  final Uri? authOriginUri;
  final IconData fallbackIcon;
  final VoidCallback onPlay;
  final VoidCallback onDetail;

  const _HeroBanner({
    super.key,
    required this.height,
    required this.item,
    required this.resume,
    required this.backdropUrl,
    required this.bearerToken,
    required this.authOriginUri,
    required this.fallbackIcon,
    required this.onPlay,
    required this.onDetail,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final hasResume = resume != null && !resume!.isCompleted;
    final quality = item.primaryQualityBadge;
    final rating = item.rating;
    final year = item.year;

    final String? statusPillText;
    if (hasResume) {
      final rem = MediaUtils.formatRemaining(
        resume!.progress.positionMs,
        resume!.progress.durationMs,
      );
      if (resume!.episode != null && resume!.episode!.episodeNumber > 0) {
        statusPillText = '继续观看 第 ${resume!.episode!.episodeNumber} 集 · $rem';
      } else {
        statusPillText = '继续观看 · $rem';
      }
    } else if (item.poolLabel != null) {
      statusPillText = item.poolLabel;
    } else {
      statusPillText = '最新入库';
    }

    return Container(
      height: height,
      decoration: BoxDecoration(
        color: _cinemaBg,
        borderRadius: BorderRadius.circular(20),
        boxShadow: t.isDark
            ? const [
                BoxShadow(
                  color: Color(0x80000000),
                  blurRadius: 42,
                  spreadRadius: -10,
                  offset: Offset(0, 20),
                ),
              ]
            : const [
                BoxShadow(
                  color: Color(0x3312141E),
                  blurRadius: 36,
                  spreadRadius: -8,
                  offset: Offset(0, 18),
                ),
                BoxShadow(
                  color: Color(0x1412141E),
                  blurRadius: 12,
                  spreadRadius: -2,
                  offset: Offset(0, 4),
                ),
              ],
      ),
      child: ClipRRect(
        borderRadius: BorderRadius.circular(20),
        child: Stack(
          fit: StackFit.expand,
          children: [
            // 深色影院底色（日/夜双主题统一 #12141E，严禁白雾蒙版）
            const ColoredBox(color: _cinemaBg),
            // 右图左文融合构图：高清 backdrop 占右侧 70% 宽度，接近 16:9 原比例
            FractionallySizedBox(
              widthFactor: 0.70,
              alignment: Alignment.centerRight,
              child: RwCachedImage(
                key: ValueKey<String>('hero-img:${backdropUrl ?? item.id}'),
                url: backdropUrl,
                bearerToken: bearerToken,
                authOriginUri: authOriginUri,
                fallbackIcon: fallbackIcon,
                isBackdrop: true,
                darkBackdrop: true,
                alignment: const Alignment(0, -0.35),
              ),
            ),
            // 左侧 32% 纯净 #12141E 向右侧平滑羽化至全透明（保留右侧 100% 原色剧照）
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
            // 底边极轻暗角，衬托细进度条与左下边缘层次
            const DecoratedBox(
              decoration: BoxDecoration(
                gradient: LinearGradient(
                  begin: Alignment.bottomCenter,
                  end: Alignment.topCenter,
                  stops: [0.0, 0.28, 1.0],
                  colors: [
                    Color(0x7A12141E),
                    Color(0x2112141E),
                    Colors.transparent,
                  ],
                ),
              ),
            ),
            // 左侧高对比前景内容叠加区
            Positioned(
              left: RwSpacing.xl,
              right: RwSpacing.xl,
              bottom: RwSpacing.lg,
              child: ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 520),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Wrap(
                      spacing: RwSpacing.sm,
                      runSpacing: RwSpacing.xs,
                      children: [
                        if (statusPillText != null)
                          _FrostedHeroPill(
                            label: statusPillText,
                            bg: _pillBg,
                            border: const Color(0x38FFFFFF),
                            fg: Colors.white,
                            isMono: false,
                          ),
                        if (year != null)
                          _FrostedHeroPill(
                            label: '$year',
                            bg: _pillBg,
                            border: _pillBorder,
                            fg: const Color(0xFFE8EBF5),
                          ),
                        if (rating != null)
                          _FrostedHeroPill(
                            label: '★ ${rating.toStringAsFixed(1)}',
                            bg: _pillBg,
                            border: _pillBorder,
                            fg: const Color(0xFFE8EBF5),
                          ),
                        if (quality != null)
                          _FrostedHeroPill(
                            label: quality,
                            bg: _pillBg,
                            border: _pillBorder,
                            fg: _accentLight,
                          ),
                      ],
                    ),
                    const SizedBox(height: 14),
                    Text(
                      item.title,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: RwTypography.displayLg(Colors.white),
                    ),
                    if (item.overview.isNotEmpty) ...[
                      const SizedBox(height: 10),
                      Text(
                        item.overview,
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style: RwTypography.bodyMd(
                          const Color(0xFFD6DAE8),
                        ).copyWith(height: 1.55),
                      ),
                    ],
                    const SizedBox(height: 18),
                    Wrap(
                      spacing: 12,
                      runSpacing: 8,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        FilledButton.icon(
                          onPressed: onPlay,
                          style: FilledButton.styleFrom(
                            backgroundColor: Colors.white,
                            foregroundColor: _cinemaBg,
                            elevation: 0,
                            padding: const EdgeInsets.symmetric(
                              horizontal: 24,
                              vertical: 13,
                            ),
                          ),
                          icon: const Icon(Icons.play_arrow_rounded, size: 20),
                          label: Text(
                            hasResume ? '继续播放' : '立即播放',
                            style: RwTypography.labelLg(
                              _cinemaBg,
                              weight: FontWeight.w600,
                            ),
                          ),
                        ),
                        OutlinedButton.icon(
                          onPressed: onDetail,
                          style: OutlinedButton.styleFrom(
                            backgroundColor: const Color(0x661A1E2D),
                            foregroundColor: Colors.white,
                            side: const BorderSide(color: Color(0x47FFFFFF)),
                            padding: const EdgeInsets.symmetric(
                              horizontal: 20,
                              vertical: 13,
                            ),
                          ),
                          icon: const Icon(Icons.info_outline_rounded, size: 18),
                          label: Text(
                            '影片详情',
                            style: RwTypography.labelLg(Colors.white),
                          ),
                        ),
                      ],
                    ),
                    if (hasResume) ...[
                      const SizedBox(height: 16),
                      SizedBox(
                        width: 280,
                        height: 4,
                        child: ClipRRect(
                          borderRadius: BorderRadius.circular(RwRadii.pill),
                          child: LinearProgressIndicator(
                            value: resume!.ratio,
                            backgroundColor: const Color(0x42FFFFFF),
                            valueColor: const AlwaysStoppedAnimation<Color>(
                              _accentLight,
                            ),
                          ),
                        ),
                      ),
                    ],
                  ],
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _FrostedHeroPill extends StatelessWidget {
  final String label;
  final Color bg;
  final Color border;
  final Color fg;
  final bool isMono;

  const _FrostedHeroPill({
    required this.label,
    required this.bg,
    required this.border,
    required this.fg,
    this.isMono = true,
  });

  @override
  Widget build(BuildContext context) {
    return ClipRRect(
      borderRadius: BorderRadius.circular(RwRadii.pill),
      child: BackdropFilter(
        filter: ImageFilter.blur(sigmaX: 16, sigmaY: 16),
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 5),
          decoration: BoxDecoration(
            color: bg,
            borderRadius: BorderRadius.circular(RwRadii.pill),
            border: Border.all(color: border),
          ),
          child: Text(
            label,
            style: isMono
                ? RwTypography.monoSm(fg, fontSize: 12)
                : RwTypography.labelMd(fg),
          ),
        ),
      ),
    );
  }
}

class _PosterCard extends StatefulWidget {
  final CatalogItem item;
  final String? posterUrl;
  final String? backdropUrl;
  final String? bearerToken;
  final Uri? authOriginUri;
  final IconData fallbackIcon;
  final int? lastWatchedEpisode;
  final VoidCallback onTap;

  const _PosterCard({
    super.key,
    required this.item,
    required this.posterUrl,
    this.backdropUrl,
    required this.bearerToken,
    required this.authOriginUri,
    required this.fallbackIcon,
    this.lastWatchedEpisode,
    required this.onTap,
  });

  @override
  State<_PosterCard> createState() => _PosterCardState();
}

class _PosterCardState extends State<_PosterCard> {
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

    final topLeftStatus = item.isSeriesLike
        ? switch (item.seriesStatus) {
            'ongoing' => (
                label: '连载中',
                bg: const Color(0xC2131E33),
                border: const Color(0x66B4C5FF),
                fg: const Color(0xFFC5D2FF),
              ),
            'filling' => (
                label: '补齐中',
                bg: const Color(0xC2241C11),
                border: const Color(0x66E6B86A),
                fg: const Color(0xFFF0CB8A),
              ),
            _ => null,
          }
        : null;

    final bottomLeftBadge = item.isSeriesLike
        ? (widget.lastWatchedEpisode != null
            ? '已看至第 ${widget.lastWatchedEpisode} 集'
            : item.posterEpisodeBadgeLabel)
        : null;

    final metaParts = <String>[
      if (item.year != null) '${item.year}',
      if (displayGenres.isNotEmpty)
        displayGenres.first
      else if (item.isSeriesLike && item.posterEpisodeBadgeLabel != null)
        item.posterEpisodeBadgeLabel!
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
                            'poster-img:${widget.posterUrl ?? item.id}',
                          ),
                          url: widget.posterUrl,
                          bearerToken: widget.bearerToken,
                          authOriginUri: widget.authOriginUri,
                          fallbackIcon: widget.fallbackIcon,
                        ),
                        if (topLeftStatus != null)
                          Positioned(
                            top: 8,
                            left: 8,
                            child: _PosterMicroBadge(
                              label: topLeftStatus.label,
                              isMono: false,
                              backgroundColor: topLeftStatus.bg,
                              borderColor: topLeftStatus.border,
                              foregroundColor: topLeftStatus.fg,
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
                            bottom: 8,
                            child: _PosterMicroBadge(
                              label: bottomLeftBadge,
                              isMono: false,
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
                subtitle.isNotEmpty ? subtitle : (item.originalTitle),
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

class _PosterMicroBadge extends StatelessWidget {
  final String label;
  final bool isMono;
  final Color? backgroundColor;
  final Color? borderColor;
  final Color? foregroundColor;

  const _PosterMicroBadge({
    required this.label,
    this.isMono = true,
    this.backgroundColor,
    this.borderColor,
    this.foregroundColor,
  });

  @override
  Widget build(BuildContext context) {
    final fg = foregroundColor ?? const Color(0xFFE1E2ED);
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
        color: backgroundColor ?? const Color(0xB80C0E16),
        borderRadius: BorderRadius.circular(RwRadii.pill),
        border: Border.all(color: borderColor ?? const Color(0x2EFFFFFF)),
      ),
      child: Text(
        label,
        style: isMono
            ? RwTypography.monoSm(fg, fontSize: 11)
            : RwTypography.labelMd(fg).copyWith(fontSize: 11),
      ),
    );
  }
}

class _SearchChip extends StatelessWidget {
  final String query;
  final VoidCallback? onClear;

  const _SearchChip({required this.query, this.onClear});

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
      decoration: BoxDecoration(
        color: t.primary.withValues(alpha: t.isDark ? 0.16 : 0.12),
        borderRadius: BorderRadius.circular(RwRadii.pill),
        border: Border.all(color: t.primary.withValues(alpha: 0.28)),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(Icons.search_rounded, size: 13, color: t.primary),
          const SizedBox(width: 4),
          Text('关键词：$query', style: RwTypography.labelMd(t.primary)),
          if (onClear != null) ...[
            const SizedBox(width: 6),
            GestureDetector(
              onTap: onClear,
              child: Icon(Icons.close_rounded, size: 13, color: t.primary),
            ),
          ],
        ],
      ),
    );
  }
}
