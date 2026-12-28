import 'package:flutter/material.dart';

import '../../theme/rw_glass.dart';
import '../../theme/rw_theme_tokens.dart';

/// 桌面端导航视图枚举（与 Stitch v1 侧边栏结构一一对应）。
enum DesktopNavTab {
  movies,
  series,
  anime,
  music,
  favorites,
  history,
  files,
  settings,
}

/// Phase 1.6 / 1.7 数据接入前的引导空态页面（`电影 / 剧集 / 动漫 / 音乐`）。
/// 严格遵循 Stitch v1 设计系统，支持直达 `文件` 或 `设置 → OpenList 连接`。
class LibraryPlaceholderPage extends StatelessWidget {
  final DesktopNavTab tab;
  final bool hasConnection;
  final VoidCallback onGoFiles;
  final VoidCallback onGoSettings;

  const LibraryPlaceholderPage({
    super.key,
    required this.tab,
    required this.hasConnection,
    required this.onGoFiles,
    required this.onGoSettings,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final meta = switch (tab) {
      DesktopNavTab.movies => (
          title: '电影',
          icon: Icons.movie_outlined,
          badge: 'Phase 1.6 海报墙规划中',
          emptyTitle: '电影海报墙尚未接入索引',
          subtitle: hasConnection
              ? '后续支持直读云盘 rw_catalog.json 或同目录 .nfo 与海报。\n当前可先通过「文件」浏览并直接播放 OpenList 视频。'
              : '请先在「设置 → OpenList 连接」配置服务器地址，即可浏览并播放云盘影片。',
        ),
      DesktopNavTab.series => (
          title: '剧集',
          icon: Icons.tv_outlined,
          badge: 'Phase 1.6 海报墙规划中',
          emptyTitle: '剧集分集墙尚未接入索引',
          subtitle: hasConnection
              ? '后续自动聚合剧集季/集信息并保留同目录字幕偏好。\n当前可先前往「文件」选集观看。'
              : '请先在「设置 → OpenList 连接」配置服务器地址，即可浏览并播放云盘剧集。',
        ),
      DesktopNavTab.anime => (
          title: '动漫',
          icon: Icons.auto_awesome_outlined,
          badge: 'Phase 1.6 海报墙规划中',
          emptyTitle: '动漫库尚未接入索引',
          subtitle: hasConnection
              ? '后续支持 ASS/SSA 特效字幕与番剧海报墙视图。\n当前可先前往「文件」直接起播番剧原盘。'
              : '请先在「设置 → OpenList 连接」配置服务器地址，即可浏览并播放云盘动漫。',
        ),
      DesktopNavTab.music => (
          title: '音乐',
          icon: Icons.music_note_outlined,
          badge: 'Phase 1.7 无损音乐库规划中',
          emptyTitle: '无损音乐库与迷你播放器即将就绪',
          subtitle: hasConnection
              ? '后续将复用本地分片代理直连播放 FLAC / ALAC / WAV / DSF，支持本地歌单与底部悬浮迷你播放器。'
              : '请先在「设置 → OpenList 连接」配置服务器地址，以便后续指定音乐根目录。',
        ),
      _ => (
          title: '媒体库',
          icon: Icons.video_library_outlined,
          badge: null,
          emptyTitle: '暂无内容',
          subtitle: '可前往「文件」浏览 OpenList 目录。',
        ),
    };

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
          Text(meta.title, style: RwTypography.displayLg(t.onSurface)),
          const SizedBox(height: RwSpacing.lg),
          Expanded(
            child: RwEmptyState(
              icon: meta.icon,
              badgeText: meta.badge,
              title: meta.emptyTitle,
              subtitle: meta.subtitle,
              primaryAction: FilledButton.icon(
                onPressed: hasConnection ? onGoFiles : onGoSettings,
                icon: Icon(
                  hasConnection ? Icons.folder_open_rounded : Icons.settings_rounded,
                  size: 18,
                ),
                label: Text(hasConnection ? '前往文件浏览' : '配置 OpenList 连接'),
              ),
              secondaryAction: hasConnection
                  ? OutlinedButton.icon(
                      onPressed: onGoSettings,
                      icon: const Icon(Icons.dns_outlined, size: 18),
                      label: const Text('连接设置'),
                    )
                  : null,
            ),
          ),
        ],
      ),
    );
  }
}
