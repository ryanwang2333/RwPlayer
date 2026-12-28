import 'package:flutter/material.dart';

import '../../../core/catalog/catalog_service.dart';
import '../../../core/security/crypto_store.dart';
import '../../../core/music/music_audio_cache.dart';
import '../../../core/music/music_tag_cache.dart';
import '../../../core/network/openlist_api.dart';
import '../../../core/network/proxy_bridge.dart';
import '../../../models/source_config.dart';
import '../../theme/rw_glass.dart';
import '../../theme/rw_theme_tokens.dart';
import '../../../core/utils/media_utils.dart';
import '../cache/poster_cache.dart';
import 'sources_page.dart';
import '../cache/thumb_cache.dart';

/// 桌面端精简设置页：仅保留 `通用与外观`、`OpenList 连接`、`播放与字幕`、`存储与数据` 4 组必要项。
class SettingsPage extends StatelessWidget {
  static const String _appVersion = 'v0.1.0';

  final bool isLightTheme;
  final ValueChanged<bool> onToggleTheme;
  final bool showMiniProgressWhenHidden;
  final ValueChanged<bool> onShowMiniProgressChanged;
  final String preferredSubtitleLang;
  final ValueChanged<String> onPreferredSubtitleLangChanged;
  final String preferredAudioLang;
  final ValueChanged<String>? onPreferredAudioLangChanged;
  final double subtitleScale;
  final ValueChanged<double>? onSubtitleScaleChanged;
  final String hwdecMode;
  final ValueChanged<String>? onHwdecModeChanged;
  final bool autoPlayNextEpisode;
  final ValueChanged<bool> onAutoPlayNextEpisodeChanged;
  final OpenListSource? connection;
  final String catalogUrl;
  final String catalogToken;
  final int catalogItemCount;
  final DateTime? catalogSyncedAt;
  final CatalogSourceKind catalogSourceKind;
  final bool catalogSyncing;
  final Future<CatalogSyncResult> Function({
    required String catalogUrl,
    required String catalogToken,
  })? onTestAndSyncCatalog;
  final Future<void> Function({
    required String catalogUrl,
    required String catalogToken,
  })? onCatalogConfigChanged;
  final String musicRootPath;
  final Future<void> Function(String rootPath)? onMusicRootChanged;
  final int musicAudioCacheLimitMb;
  final Future<void> Function(int limitMb)? onMusicAudioCacheLimitChanged;
  final Future<void> Function()? onClearCaches;
  final OpenListApiClient api;
  final ProxyBridge? proxy;
  final String? proxyInitError;
  final Future<void> Function(OpenListSource? next) onConnectionChanged;
  final Future<CatalogSyncResult> Function(OpenListSource next)?
      onSaveConnectionAndSync;
  final Future<void> Function(ConnectionExportBundle bundle)? onImportFull;
  final Future<void> Function()? onResetAllLocalData;

  const SettingsPage({
    super.key,
    required this.isLightTheme,
    required this.onToggleTheme,
    this.showMiniProgressWhenHidden = false,
    required this.onShowMiniProgressChanged,
    this.preferredSubtitleLang = 'zh',
    required this.onPreferredSubtitleLangChanged,
    this.preferredAudioLang = LocalAppState.defaultPreferredAudioLang,
    this.onPreferredAudioLangChanged,
    this.subtitleScale = LocalAppState.defaultSubtitleScale,
    this.onSubtitleScaleChanged,
    this.hwdecMode = LocalAppState.defaultHwdecMode,
    this.onHwdecModeChanged,
    this.autoPlayNextEpisode = true,
    required this.onAutoPlayNextEpisodeChanged,
    required this.connection,
    this.catalogUrl = '',
    this.catalogToken = '',
    this.catalogItemCount = 0,
    this.catalogSyncedAt,
    this.catalogSourceKind = CatalogSourceKind.none,
    this.catalogSyncing = false,
    this.onTestAndSyncCatalog,
    this.onCatalogConfigChanged,
    this.musicRootPath = LocalAppState.defaultMusicRootPath,
    this.onMusicRootChanged,
    this.musicAudioCacheLimitMb = LocalAppState.defaultMusicAudioCacheLimitMb,
    this.onMusicAudioCacheLimitChanged,
    this.onClearCaches,
    required this.api,
    required this.proxy,
    this.proxyInitError,
    required this.onConnectionChanged,
    this.onSaveConnectionAndSync,
    this.onImportFull,
    this.onResetAllLocalData,
  });

  static const List<({String code, String label})> _audioLangOptions = [
    (code: 'auto', label: '跟随片源默认'),
    (code: 'zh', label: '中文优先'),
    (code: 'en', label: '英文优先'),
    (code: 'ja', label: '日文优先'),
  ];

  static const List<({String code, String label})> _subtitleLangOptions = [
    (code: 'zh', label: '中文优先（默认）'),
    (code: 'en', label: '英文优先'),
    (code: 'ja', label: '日文优先'),
    (code: 'auto', label: '跟随片源默认'),
    (code: 'off', label: '默认关闭字幕'),
  ];

  static const List<({double value, String label})> _subtitleScaleOptions = [
    (value: 0.85, label: '小 (0.85x)'),
    (value: 1.0, label: '标准 (1.0x)'),
    (value: 1.2, label: '大 (1.2x)'),
    (value: 1.4, label: '特大 (1.4x)'),
  ];

  static const List<({String code, String label})> _hwdecOptions = [
    (code: 'auto', label: '自动硬解（默认）'),
    (code: 'copy', label: '兼容硬解 (Copy)'),
    (code: 'no', label: '仅软件解码'),
  ];

  static const List<({int mb, String label})> _audioCacheLimitOptions = [
    (mb: 0, label: '关闭'),
    (mb: 512, label: '512 MB'),
    (mb: 1024, label: '1 GB（默认）'),
    (mb: 2048, label: '2 GB'),
    (mb: 4096, label: '4 GB'),
  ];

  static const List<String> _resetItems = [
    'OpenList 连接配置（服务器地址、账号、密码与 Token）',
    '观看历史与 16:9 缩略图',
    '本地收藏',
    '红心歌单',
    '海报墙索引与海报图缓存',
    '音乐标签/封面与本地音频缓存',
  ];

  Future<void> _confirmResetAllLocalData(BuildContext context) async {
    final t = context.rwTokens;
    final dangerBg = t.isDark ? const Color(0xFFDC2626) : const Color(0xFFBA1A1A);
    final dangerText = t.isDark ? const Color(0xFFFF8A8A) : const Color(0xFFBA1A1A);

    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialogCtx) => AlertDialog(
        title: Row(
          children: [
            Icon(Icons.warning_amber_rounded, color: dangerText, size: 22),
            const SizedBox(width: 10),
            const Text('清除全部本地数据'),
          ],
        ),
        content: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 440),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                '以下全部本机数据将被彻底清空，并还原为初始安装状态：',
                style: RwTypography.bodySm(t.onSurface),
              ),
              const SizedBox(height: 12),
              Container(
                width: double.infinity,
                padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                decoration: BoxDecoration(
                  color: t.surfaceContainerHigh
                      .withValues(alpha: t.isDark ? 0.55 : 0.8),
                  borderRadius: BorderRadius.circular(RwRadii.md),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    for (final item in _resetItems)
                      Padding(
                        padding: const EdgeInsets.symmetric(vertical: 3),
                        child: Row(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              '•  ',
                              style: RwTypography.bodySm(
                                dangerText,
                                weight: FontWeight.w600,
                              ),
                            ),
                            Expanded(
                              child: Text(
                                item,
                                style: RwTypography.bodySm(t.onSurfaceVariant),
                              ),
                            ),
                          ],
                        ),
                      ),
                  ],
                ),
              ),
              const SizedBox(height: 12),
              Container(
                width: double.infinity,
                padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
                decoration: BoxDecoration(
                  color: dangerBg.withValues(alpha: t.isDark ? 0.16 : 0.08),
                  borderRadius: BorderRadius.circular(RwRadii.base),
                ),
                child: Text(
                  '此操作仅清除本机数据，不会影响网盘上的任何文件，且不可撤销。',
                  style: RwTypography.bodySm(
                    dangerText,
                    weight: FontWeight.w600,
                  ),
                ),
              ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(dialogCtx).pop(false),
            child: const Text('取消'),
          ),
          FilledButton(
            key: const ValueKey<String>('confirm-reset-all-data-button'),
            style: FilledButton.styleFrom(
              backgroundColor: dangerBg,
              foregroundColor: Colors.white,
            ),
            onPressed: () => Navigator.of(dialogCtx).pop(true),
            child: const Text('确认清除并重置'),
          ),
        ],
      ),
    );
    if (confirmed == true) {
      await onResetAllLocalData?.call();
    }
  }

  Widget _buildDropdown<T>({
    Key? key,
    required RwThemeTokens t,
    required T value,
    required List<DropdownMenuItem<T>> items,
    required ValueChanged<T?>? onChanged,
  }) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10),
      decoration: BoxDecoration(
        color: t.surfaceContainerHigh.withValues(alpha: t.isDark ? 0.65 : 0.9),
        borderRadius: BorderRadius.circular(RwRadii.base),
        border: Border.all(color: t.rimBorderStrong),
      ),
      child: DropdownButtonHideUnderline(
        child: DropdownButton<T>(
          key: key,
          value: value,
          dropdownColor: t.surfaceContainerHigh,
          borderRadius: BorderRadius.circular(RwRadii.md),
          isDense: true,
          style: RwTypography.bodySm(t.onSurface),
          items: items,
          onChanged: onChanged,
        ),
      ),
    );
  }

  double _resolvedSubtitleScale() {
    for (final opt in _subtitleScaleOptions) {
      if ((opt.value - subtitleScale).abs() < 0.01) {
        return opt.value;
      }
    }
    return LocalAppState.defaultSubtitleScale;
  }

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final proxyOnline = proxy?.isStarted == true;

    return SingleChildScrollView(
      padding: const EdgeInsets.all(RwSpacing.xl),
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 896),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              // 顶部标题
              Text('设置', style: RwTypography.headlineLg(t.onSurface)),
              const SizedBox(height: 4),
              Text(
                '外观、服务连接、播放偏好与本地存储',
                style: RwTypography.bodySm(t.onSurfaceVariant),
              ),
              const SizedBox(height: RwSpacing.xl),

              // Group 1: 通用与外观
              const _SectionHeader(title: '通用与外观'),
              const SizedBox(height: RwSpacing.sm),
              _SettingsRow(
                icon: isLightTheme
                    ? Icons.light_mode_outlined
                    : Icons.dark_mode_outlined,
                title: '外观主题',
                subtitle: isLightTheme
                    ? '当前：日光磨砂（Frosted Daylight）'
                    : '当前：暗夜影院（Cinema Dark）',
                trailing: SegmentedButton<bool>(
                  showSelectedIcon: false,
                  style: SegmentedButton.styleFrom(
                    visualDensity: VisualDensity.compact,
                    side: BorderSide(color: t.rimBorderStrong),
                    backgroundColor: Colors.transparent,
                    selectedBackgroundColor: t.primaryContainer,
                    selectedForegroundColor: t.onPrimaryContainer,
                    foregroundColor: t.onSurfaceVariant,
                  ),
                  segments: const [
                    ButtonSegment<bool>(
                      value: false,
                      icon: Icon(Icons.dark_mode_outlined, size: 15),
                      label: Text('暗夜'),
                    ),
                    ButtonSegment<bool>(
                      value: true,
                      icon: Icon(Icons.light_mode_outlined, size: 15),
                      label: Text('日光'),
                    ),
                  ],
                  selected: {isLightTheme},
                  onSelectionChanged: (s) => onToggleTheme(s.first),
                ),
              ),
              const SizedBox(height: RwSpacing.xl),

              // Group 2: OpenList 连接
              const _SectionHeader(title: 'OpenList 连接'),
              const SizedBox(height: RwSpacing.sm),
              OpenListConnectionCard(
                connection: connection,
                catalogUrl: catalogUrl,
                catalogToken: catalogToken,
                catalogItemCount: catalogItemCount,
                catalogSyncedAt: catalogSyncedAt,
                catalogSourceKind: catalogSourceKind,
                catalogSyncing: catalogSyncing,
                api: api,
                onConnectionChanged: onConnectionChanged,
                onSaveConnectionAndSync: onSaveConnectionAndSync,
                onCatalogConfigChanged: onCatalogConfigChanged,
                onTestAndSyncCatalog: onTestAndSyncCatalog,
                onImportFull: onImportFull,
              ),
              const SizedBox(height: RwSpacing.xl),

              // Group 3: 播放与字幕
              const _SectionHeader(title: '播放与字幕'),
              const SizedBox(height: RwSpacing.sm),
              _SettingsRow(
                icon: Icons.audiotrack_outlined,
                title: '音轨优先语言',
                subtitle: '新影片默认自动匹配的音轨语言偏好。',
                trailing: _buildDropdown<String>(
                  key: const ValueKey<String>('settings-audio-lang-dropdown'),
                  t: t,
                  value: _audioLangOptions.any(
                          (o) => o.code == preferredAudioLang)
                      ? preferredAudioLang
                      : LocalAppState.defaultPreferredAudioLang,
                  items: _audioLangOptions
                      .map(
                        (o) => DropdownMenuItem<String>(
                          value: o.code,
                          child: Text(o.label),
                        ),
                      )
                      .toList(),
                  onChanged: (v) {
                    if (v != null) onPreferredAudioLangChanged?.call(v);
                  },
                ),
              ),
              const SizedBox(height: RwSpacing.sm),
              _SettingsRow(
                icon: Icons.subtitles_outlined,
                title: '字幕优先语言',
                subtitle: '同剧集目录手动切换的字幕仍优先记忆。',
                trailing: _buildDropdown<String>(
                  key: const ValueKey<String>('settings-subtitle-lang-dropdown'),
                  t: t,
                  value: _subtitleLangOptions.any(
                          (o) => o.code == preferredSubtitleLang)
                      ? preferredSubtitleLang
                      : 'zh',
                  items: _subtitleLangOptions
                      .map(
                        (o) => DropdownMenuItem<String>(
                          value: o.code,
                          child: Text(o.label),
                        ),
                      )
                      .toList(),
                  onChanged: (v) {
                    if (v != null) onPreferredSubtitleLangChanged(v);
                  },
                ),
              ),
              const SizedBox(height: RwSpacing.sm),
              _SettingsRow(
                icon: Icons.format_size_rounded,
                title: '字幕缩放',
                subtitle: '调整文本字幕默认字号，ASS 特效字幕保留原有样式。',
                trailing: _buildDropdown<double>(
                  key: const ValueKey<String>('settings-subtitle-scale-dropdown'),
                  t: t,
                  value: _resolvedSubtitleScale(),
                  items: _subtitleScaleOptions
                      .map(
                        (o) => DropdownMenuItem<double>(
                          value: o.value,
                          child: Text(o.label),
                        ),
                      )
                      .toList(),
                  onChanged: (v) {
                    if (v != null) onSubtitleScaleChanged?.call(v);
                  },
                ),
              ),
              const SizedBox(height: RwSpacing.sm),
              _SettingsRow(
                icon: Icons.memory_rounded,
                title: '硬件解码',
                subtitle: '出现黑屏、花屏或色彩异常时可切换兼容硬解或仅软解。',
                trailing: _buildDropdown<String>(
                  key: const ValueKey<String>('settings-hwdec-dropdown'),
                  t: t,
                  value: _hwdecOptions.any((o) => o.code == hwdecMode)
                      ? hwdecMode
                      : LocalAppState.defaultHwdecMode,
                  items: _hwdecOptions
                      .map(
                        (o) => DropdownMenuItem<String>(
                          value: o.code,
                          child: Text(o.label),
                        ),
                      )
                      .toList(),
                  onChanged: (v) {
                    if (v != null) onHwdecModeChanged?.call(v);
                  },
                ),
              ),
              const SizedBox(height: RwSpacing.sm),
              _SettingsRow(
                icon: Icons.skip_next_rounded,
                title: '剧集播完自动连播下一集',
                subtitle: '同目录多集视频播完后倒计时 5 秒自动切集。',
                trailing: Switch(
                  value: autoPlayNextEpisode,
                  onChanged: onAutoPlayNextEpisodeChanged,
                ),
              ),
              const SizedBox(height: RwSpacing.sm),
              _SettingsRow(
                icon: Icons.linear_scale_rounded,
                title: '控制栏隐藏时显示底部细进度条',
                subtitle: '开启后控制栏收起时会在底边保留 2px 进度线。',
                trailing: Switch(
                  value: showMiniProgressWhenHidden,
                  onChanged: onShowMiniProgressChanged,
                ),
              ),
              const SizedBox(height: RwSpacing.xl),

              // Group 4: 存储与数据
              const _SectionHeader(title: '存储与数据'),
              const SizedBox(height: RwSpacing.sm),
              _MusicRootRow(
                musicRootPath: musicRootPath,
                onMusicRootChanged: onMusicRootChanged,
              ),
              const SizedBox(height: RwSpacing.sm),
              _SettingsRow(
                icon: Icons.library_music_outlined,
                title: '音乐本地缓存上限',
                subtitle: '超出上限时自动淘汰非红心曲目（红心曲目免淘汰）。',
                trailing: _buildDropdown<int>(
                  key: const ValueKey<String>(
                    'settings-music-cache-limit-dropdown',
                  ),
                  t: t,
                  value: _audioCacheLimitOptions.any(
                    (o) => o.mb == musicAudioCacheLimitMb,
                  )
                      ? musicAudioCacheLimitMb
                      : LocalAppState.defaultMusicAudioCacheLimitMb,
                  items: _audioCacheLimitOptions
                      .map(
                        (o) => DropdownMenuItem<int>(
                          value: o.mb,
                          child: Text(o.label),
                        ),
                      )
                      .toList(),
                  onChanged: (v) {
                    if (v != null) onMusicAudioCacheLimitChanged?.call(v);
                  },
                ),
              ),
              const SizedBox(height: RwSpacing.sm),
              _CacheUsageRow(onClearCaches: onClearCaches),
              const SizedBox(height: RwSpacing.sm),
              _SettingsRow(
                icon: Icons.delete_forever_outlined,
                iconColor:
                    t.isDark ? const Color(0xFFFF8A8A) : const Color(0xFFBA1A1A),
                title: '清除本地数据',
                subtitle: '清空全部本机配置、历史、收藏、歌单与缓存并还原初始状态。',
                trailing: FilledButton.icon(
                  key: const ValueKey<String>('reset-all-data-button'),
                  style: FilledButton.styleFrom(
                    backgroundColor: t.isDark
                        ? const Color(0xFFDC2626)
                        : const Color(0xFFBA1A1A),
                    foregroundColor: Colors.white,
                  ),
                  onPressed: () => _confirmResetAllLocalData(context),
                  icon: const Icon(Icons.restart_alt_rounded, size: 17),
                  label: const Text('清除并重置'),
                ),
              ),
              const SizedBox(height: RwSpacing.xl),

              // 页尾极简一行状态
              Center(
                child: RwPillBadge(
                  leading: RwStatusDot(online: proxyOnline, size: 7),
                  label: proxyOnline
                      ? 'RwPlayer $_appVersion · 本地加密隔离 · 代理在线 :${proxy!.port}'
                      : 'RwPlayer $_appVersion · 本地加密隔离 · 代理离线'
                          '${proxyInitError != null ? "（$proxyInitError）" : ""}',
                  backgroundColor:
                      t.surfaceContainerLow.withValues(alpha: 0.72),
                  foregroundColor: t.onSurfaceVariant,
                  borderColor: t.rimBorder,
                  fontSize: 12,
                  padding: const EdgeInsets.symmetric(
                    horizontal: 14,
                    vertical: 7,
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _MusicRootRow extends StatefulWidget {
  final String musicRootPath;
  final Future<void> Function(String rootPath)? onMusicRootChanged;

  const _MusicRootRow({
    required this.musicRootPath,
    this.onMusicRootChanged,
  });

  @override
  State<_MusicRootRow> createState() => _MusicRootRowState();
}

class _MusicRootRowState extends State<_MusicRootRow> {
  late final TextEditingController _ctrl;
  final FocusNode _focusNode = FocusNode();
  bool _saving = false;

  String get _normalizedProp {
    final trimmed = widget.musicRootPath.trim();
    return trimmed.isEmpty
        ? LocalAppState.defaultMusicRootPath
        : LocalAppState.normalizePath(trimmed);
  }

  @override
  void initState() {
    super.initState();
    _ctrl = TextEditingController(text: _normalizedProp);
    _focusNode.addListener(() {
      if (!_focusNode.hasFocus) {
        _commitIfChanged();
      }
    });
  }

  @override
  void didUpdateWidget(covariant _MusicRootRow oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.musicRootPath != widget.musicRootPath &&
        !_focusNode.hasFocus &&
        _ctrl.text != _normalizedProp) {
      _ctrl.text = _normalizedProp;
    }
  }

  Future<void> _commitIfChanged() async {
    final onChanged = widget.onMusicRootChanged;
    if (onChanged == null || _saving) return;
    final raw = _ctrl.text.trim();
    final next = raw.isEmpty
        ? LocalAppState.defaultMusicRootPath
        : LocalAppState.normalizePath(raw);
    if (_ctrl.text != next) {
      _ctrl.text = next;
    }
    if (next == _normalizedProp) return;
    setState(() => _saving = true);
    try {
      await onChanged(next);
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  @override
  void dispose() {
    _focusNode.dispose();
    _ctrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    return _SettingsRow(
      icon: Icons.folder_outlined,
      title: '音乐库根目录',
      subtitle: '失焦或回车即保存，默认为 /音乐。',
      trailing: SizedBox(
        width: 220,
        child: TextField(
          key: const ValueKey<String>('settings-music-root-field'),
          controller: _ctrl,
          focusNode: _focusNode,
          textInputAction: TextInputAction.done,
          style: RwTypography.bodySm(t.onSurface),
          decoration: InputDecoration(
            isDense: true,
            hintText: LocalAppState.defaultMusicRootPath,
            contentPadding: const EdgeInsets.symmetric(
              horizontal: 12,
              vertical: 10,
            ),
            suffixIcon: _saving
                ? const Padding(
                    padding: EdgeInsets.all(10),
                    child: SizedBox(
                      width: 14,
                      height: 14,
                      child: CircularProgressIndicator(strokeWidth: 2),
                    ),
                  )
                : null,
          ),
          onSubmitted: (_) => _commitIfChanged(),
        ),
      ),
    );
  }
}

class _CacheUsageRow extends StatefulWidget {
  final Future<void> Function()? onClearCaches;

  const _CacheUsageRow({this.onClearCaches});

  @override
  State<_CacheUsageRow> createState() => _CacheUsageRowState();
}

class _CacheUsageRowState extends State<_CacheUsageRow> {
  int _totalBytes = 0;
  bool _loading = true;
  bool _clearing = false;

  @override
  void initState() {
    super.initState();
    _refreshStats();
  }

  Future<void> _refreshStats() async {
    try {
      final results = await Future.wait<int>([
        PosterCache.getTotalBytes(),
        HistoryThumbCache.getTotalBytes(),
        MusicTagCache.getTotalBytes(),
        MusicAudioCache.getStats().then((s) => s.totalBytes),
      ]);
      if (!mounted) return;
      setState(() {
        _totalBytes = results.fold(0, (a, b) => a + b);
        _loading = false;
      });
    } catch (_) {
      if (mounted) setState(() => _loading = false);
    }
  }

  Future<void> _handleClear() async {
    if (_clearing) return;
    setState(() => _clearing = true);
    try {
      if (widget.onClearCaches != null) {
        await widget.onClearCaches!();
      } else {
        await PosterCache.clearAll();
        await HistoryThumbCache.clearAll();
        await MusicTagCache.clearAll();
        await MusicAudioCache.clearAll();
      }
      if (!mounted) return;
      setState(() => _totalBytes = 0);
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('已清空本地缓存（账号、历史与收藏未受影响）')),
      );
    } finally {
      if (mounted) setState(() => _clearing = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final sizeText = _loading ? '计算中…' : MediaUtils.formatBytes(_totalBytes);
    return _SettingsRow(
      icon: Icons.cleaning_services_outlined,
      title: '本地缓存占用',
      subtitle: '已用 $sizeText（海报图 · 缩略图 · 音乐标签与音频），清理不影响账号、历史与收藏。',
      trailing: OutlinedButton.icon(
        key: const ValueKey<String>('settings-clear-caches-button'),
        onPressed: _clearing ? null : _handleClear,
        icon: _clearing
            ? const SizedBox(
                width: 14,
                height: 14,
                child: CircularProgressIndicator(strokeWidth: 2),
              )
            : const Icon(Icons.delete_outline_rounded, size: 16),
        label: const Text('清空缓存'),
      ),
    );
  }
}

class _SectionHeader extends StatelessWidget {
  final String title;
  const _SectionHeader({required this.title});

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 4),
      child: Text(title, style: RwTypography.labelMd(t.onSurfaceVariant)),
    );
  }
}

class _SettingsRow extends StatelessWidget {
  final IconData icon;
  final Color? iconColor;
  final String title;
  final String subtitle;
  final Widget trailing;

  const _SettingsRow({
    required this.icon,
    this.iconColor,
    required this.title,
    required this.subtitle,
    required this.trailing,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final resolvedIconColor = iconColor ?? t.primary;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
      decoration: BoxDecoration(
        color: t.surfaceContainerLow.withValues(alpha: t.isDark ? 0.78 : 0.92),
        borderRadius: BorderRadius.circular(RwRadii.lg),
        border: Border.all(color: t.rimBorder),
      ),
      child: Row(
        children: [
          Container(
            width: 36,
            height: 36,
            decoration: BoxDecoration(
              color: iconColor != null
                  ? resolvedIconColor.withValues(alpha: t.isDark ? 0.14 : 0.10)
                  : t.surfaceContainerHigh
                      .withValues(alpha: t.isDark ? 0.7 : 0.85),
              borderRadius: BorderRadius.circular(RwRadii.base),
            ),
            child: Icon(icon, size: 19, color: resolvedIconColor),
          ),
          const SizedBox(width: 14),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  title,
                  style: RwTypography.bodyMd(
                    t.onSurface,
                    weight: FontWeight.w500,
                  ),
                ),
                const SizedBox(height: 2),
                Text(subtitle, style: RwTypography.bodySm(t.onSurfaceVariant)),
              ],
            ),
          ),
          const SizedBox(width: 16),
          trailing,
        ],
      ),
    );
  }
}
