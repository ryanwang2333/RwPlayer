import 'dart:async';
import 'dart:io';
import 'dart:ui';

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:window_manager/window_manager.dart';

import '../../../core/music/music_library_service.dart';
import '../../../core/network/openlist_api.dart';
import '../../../models/lrc_parser.dart';
import '../../../models/music_models.dart';
import '../../../models/source_config.dart';
import '../../../player/audio_player_controller.dart';
import '../../theme/rw_theme_tokens.dart';
import 'music_cover.dart';
import '../player/player_controls.dart';
import '../shell/window_caption_buttons.dart';

/// 网易云风格全幅沉浸式音乐详情页（由 `DesktopShell` 顶层 `Stack` 托管，支持平滑上下展开/收起）。
///
/// 视觉语言与 `DesktopPlayerPage` 100% 统一：
/// - 底层封面高斯模糊氛围背景 + 深色磨砂遮罩；
/// - `48px` 顶栏（`∨ 收起`、曲名/艺术家、实时格式/码率/采样率胶囊、窗口拖拽与三键）；
/// - 中央主舞台（左侧 1:1 封面 + 当前句高亮歌词 + 等宽大号时间码与音质参数条；右侧可滚动点击 Seek 同步歌词）；
/// - 底部复用 `BiliProgressBar`、`PlayerGlassPanel` 与 `VerticalVolumeSlider`；
/// - 接收外部传入的 `AudioPlayerController`（收起仅回调 `onCollapse`，不停止、不释放引擎）。
class DesktopMusicPlayerPage extends StatefulWidget {
  final AudioPlayerController controller;
  final MusicLibraryService musicService;
  final OpenListSource? source;
  final List<String> likedMusicPaths;
  final bool isExpanded;
  final VoidCallback? onCollapse;
  final ValueChanged<String>? onToggleLike;
  final Future<void> Function(String token)? onTokenRefreshed;

  const DesktopMusicPlayerPage({
    super.key,
    required this.controller,
    required this.musicService,
    required this.source,
    this.likedMusicPaths = const [],
    this.isExpanded = true,
    this.onCollapse,
    this.onToggleLike,
    this.onTokenRefreshed,
  });

  @override
  State<DesktopMusicPlayerPage> createState() => _DesktopMusicPlayerPageState();
}

class _DesktopMusicPlayerPageState extends State<DesktopMusicPlayerPage> {
  static const Color _cinemaBg = Color(0xFF0E1018);
  static const Color _fgPrimary = Color(0xFFE1E2ED);
  static const Color _fgMuted = Color(0xB3C3C6D7);
  static const Color _accentSoft = Color(0xFFB4C5FF);
  static const Color _likedRed = Color(0xFFFF5C7C);

  AudioPlayerController get _controller => widget.controller;
  late Set<String> _likedPaths;
  final FocusNode _focusNode = FocusNode();
  final ScrollController _lyricScrollCtrl = ScrollController();

  bool _showLyricsPanel = true;
  bool _showPlaylistDrawer = false;
  bool _showVolumePopover = false;
  bool _userScrollingLyrics = false;

  int _lastActiveLyricIndex = -1;
  String? _lastTrackPath;
  Timer? _volumeCloseTimer;
  Timer? _lyricResumeTimer;
  Timer? _osdTimer;
  String? _osdText;
  List<GlobalKey> _lyricKeys = const [];

  bool get _isDesktop =>
      Platform.isWindows || Platform.isMacOS || Platform.isLinux;

  @override
  void initState() {
    super.initState();
    _likedPaths = widget.likedMusicPaths
        .map(LocalAppState.normalizePath)
        .toSet();
    _lastTrackPath = widget.controller.currentTrack?.filePath;
    widget.controller.addListener(_onControllerChanged);
    if (widget.isExpanded) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted && widget.isExpanded) _focusNode.requestFocus();
      });
    }
  }

  @override
  void didUpdateWidget(covariant DesktopMusicPlayerPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.controller != widget.controller) {
      oldWidget.controller.removeListener(_onControllerChanged);
      widget.controller.addListener(_onControllerChanged);
      _lastTrackPath = widget.controller.currentTrack?.filePath;
      _lastActiveLyricIndex = -1;
    }
    if (!listEquals(oldWidget.likedMusicPaths, widget.likedMusicPaths)) {
      _likedPaths = widget.likedMusicPaths
          .map(LocalAppState.normalizePath)
          .toSet();
    }
    if (oldWidget.isExpanded != widget.isExpanded) {
      if (widget.isExpanded) {
        _userScrollingLyrics = false;
        WidgetsBinding.instance.addPostFrameCallback((_) {
          if (!mounted || !widget.isExpanded) return;
          _focusNode.requestFocus();
          final lyrics = _controller.lyrics;
          if (lyrics.isSynced && _showLyricsPanel) {
            final idx =
                findActiveLyricIndex(lyrics.lines, _controller.position);
            if (idx >= 0) {
              _lastActiveLyricIndex = idx;
              _scrollLyricToCenter(idx);
            }
          }
        });
      } else {
        _showPlaylistDrawer = false;
        _showVolumePopover = false;
        _focusNode.unfocus();
      }
    }
  }

  void _onControllerChanged() {
    if (!mounted) return;
    final trackPath = _controller.currentTrack?.filePath;
    if (trackPath != _lastTrackPath) {
      _lastTrackPath = trackPath;
      _lastActiveLyricIndex = -1;
      _userScrollingLyrics = false;
      if (_lyricScrollCtrl.hasClients) {
        _lyricScrollCtrl.jumpTo(0);
      }
    }

    final lyrics = _controller.lyrics;
    if (_lyricKeys.length != lyrics.lines.length) {
      _lyricKeys = List.generate(lyrics.lines.length, (_) => GlobalKey());
    }

    if (widget.isExpanded &&
        lyrics.isSynced &&
        _showLyricsPanel &&
        !_userScrollingLyrics) {
      final activeIdx = findActiveLyricIndex(lyrics.lines, _controller.position);
      if (activeIdx != _lastActiveLyricIndex && activeIdx >= 0) {
        _lastActiveLyricIndex = activeIdx;
        WidgetsBinding.instance.addPostFrameCallback((_) {
          _scrollLyricToCenter(activeIdx);
        });
      }
    }
  }

  void _scrollLyricToCenter(int index) {
    if (!mounted || !_lyricScrollCtrl.hasClients) return;
    if (index < 0 || index >= _lyricKeys.length) return;
    final ctx = _lyricKeys[index].currentContext;
    if (ctx == null) return;
    Scrollable.ensureVisible(
      ctx,
      alignment: 0.45,
      duration: const Duration(milliseconds: 360),
      curve: Curves.easeOutCubic,
    );
  }

  void _onUserLyricScroll() {
    _userScrollingLyrics = true;
    _lyricResumeTimer?.cancel();
    _lyricResumeTimer = Timer(const Duration(seconds: 3), () {
      if (!mounted) return;
      _userScrollingLyrics = false;
      final idx = findActiveLyricIndex(
        _controller.lyrics.lines,
        _controller.position,
      );
      if (idx >= 0) {
        _lastActiveLyricIndex = idx;
        _scrollLyricToCenter(idx);
      }
    });
  }

  bool _isCurrentLiked(MusicTrack? track) {
    if (track == null) return false;
    return _likedPaths.contains(LocalAppState.normalizePath(track.filePath));
  }

  void _toggleLikeCurrent() {
    final track = _controller.currentTrack;
    if (track == null) return;
    final norm = LocalAppState.normalizePath(track.filePath);
    final added = !_likedPaths.contains(norm);
    setState(() {
      if (added) {
        _likedPaths.add(norm);
      } else {
        _likedPaths.remove(norm);
      }
    });
    _controller.updateLikedMusicPaths(_likedPaths);
    widget.onToggleLike?.call(norm);
    _showOsd(added ? '已喜欢' : '已取消喜欢');
  }

  void _showOsd(String text) {
    _osdTimer?.cancel();
    if (mounted) setState(() => _osdText = text);
    _osdTimer = Timer(const Duration(milliseconds: 1100), () {
      if (mounted) setState(() => _osdText = null);
    });
  }

  void _collapsePlayer() {
    if (_showPlaylistDrawer) {
      setState(() => _showPlaylistDrawer = false);
    }
    if (widget.onCollapse != null) {
      widget.onCollapse!();
    } else if (mounted) {
      Navigator.of(context).maybePop();
    }
  }

  void _togglePlaylistDrawer() {
    setState(() {
      _showPlaylistDrawer = !_showPlaylistDrawer;
      if (_showPlaylistDrawer) _showVolumePopover = false;
    });
  }

  void _scheduleCloseVolume() {
    _volumeCloseTimer?.cancel();
    _volumeCloseTimer = Timer(const Duration(milliseconds: 220), () {
      if (mounted && _showVolumePopover) {
        setState(() => _showVolumePopover = false);
      }
    });
  }

  void _cancelCloseVolume() {
    _volumeCloseTimer?.cancel();
  }

  void _seekRelative(Duration delta) {
    final target = _controller.position + delta;
    final clamped = target.isNegative ? Duration.zero : target;
    unawaited(_controller.seek(clamped));
    final s = delta.inSeconds;
    _showOsd(s >= 0 ? '快进 ${s}s' : '快退 ${s.abs()}s');
  }

  void _adjustVolume(double delta) {
    final current = _controller.isMuted ? 0.0 : _controller.volume;
    final next = (current + delta).clamp(0.0, 100.0);
    _controller.setVolume(next);
    _showOsd(next <= 0 ? '静音' : '音量 ${next.round()}%');
  }

  KeyEventResult _handleKeyEvent(FocusNode node, KeyEvent event) {
    if (!widget.isExpanded) {
      return KeyEventResult.ignored;
    }
    if (event is! KeyDownEvent && event is! KeyRepeatEvent) {
      return KeyEventResult.ignored;
    }
    final key = event.logicalKey;

    if (key == LogicalKeyboardKey.space && event is KeyDownEvent) {
      _controller.togglePlayPause();
      _showOsd(_controller.isPlaying ? '播放' : '暂停');
      return KeyEventResult.handled;
    }
    if (key == LogicalKeyboardKey.arrowLeft) {
      _seekRelative(const Duration(seconds: -5));
      return KeyEventResult.handled;
    }
    if (key == LogicalKeyboardKey.arrowRight) {
      _seekRelative(const Duration(seconds: 5));
      return KeyEventResult.handled;
    }
    if (key == LogicalKeyboardKey.arrowUp) {
      _adjustVolume(5);
      return KeyEventResult.handled;
    }
    if (key == LogicalKeyboardKey.arrowDown) {
      _adjustVolume(-5);
      return KeyEventResult.handled;
    }
    if (key == LogicalKeyboardKey.pageUp && event is KeyDownEvent) {
      unawaited(_controller.previous());
      _showOsd('上一首');
      return KeyEventResult.handled;
    }
    if (key == LogicalKeyboardKey.pageDown && event is KeyDownEvent) {
      unawaited(_controller.next());
      _showOsd('下一首');
      return KeyEventResult.handled;
    }
    if (key == LogicalKeyboardKey.keyM && event is KeyDownEvent) {
      _controller.toggleMute();
      _showOsd(_controller.isMuted ? '静音' : '取消静音');
      return KeyEventResult.handled;
    }
    if (key == LogicalKeyboardKey.keyL && event is KeyDownEvent) {
      _toggleLikeCurrent();
      return KeyEventResult.handled;
    }
    if (key == LogicalKeyboardKey.escape && event is KeyDownEvent) {
      if (_showPlaylistDrawer) {
        setState(() => _showPlaylistDrawer = false);
        return KeyEventResult.handled;
      }
      _collapsePlayer();
      return KeyEventResult.handled;
    }
    return KeyEventResult.ignored;
  }

  IconData _modeIcon(MusicPlayMode mode) => switch (mode) {
        MusicPlayMode.sequence => Icons.repeat_rounded,
        MusicPlayMode.repeatOne => Icons.repeat_one_rounded,
        MusicPlayMode.shuffle => Icons.shuffle_rounded,
      };

  @override
  void dispose() {
    _volumeCloseTimer?.cancel();
    _lyricResumeTimer?.cancel();
    _osdTimer?.cancel();
    widget.controller.removeListener(_onControllerChanged);
    _lyricScrollCtrl.dispose();
    _focusNode.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: _cinemaBg,
      body: Focus(
        focusNode: _focusNode,
        autofocus: widget.isExpanded,
        onKeyEvent: _handleKeyEvent,
        child: ListenableBuilder(
          listenable: _controller,
          builder: (context, _) {
            final track = _controller.currentTrack;
            final lyrics = _controller.lyrics;
            final hasLyrics = lyrics.isNotEmpty;
            final activeLyricIdx = lyrics.isSynced
                ? findActiveLyricIndex(lyrics.lines, _controller.position)
                : -1;
            final showSplitLyrics = hasLyrics && _showLyricsPanel;

            return Stack(
              fit: StackFit.expand,
              children: [
                // 1. 封面高斯模糊氛围背景
                _AmbientBackdrop(
                  embeddedBytes: _controller.embeddedCoverBytes,
                  coverPath: track?.coverPath,
                  seedText: track?.albumDir ?? track?.filePath ?? 'music',
                  musicService: widget.musicService,
                  connection: widget.source,
                  onTokenRefreshed: widget.onTokenRefreshed,
                ),

                // 2. 顶栏（48px）+ 中央主舞台 + 底栏
                Column(
                  children: [
                    _buildTopBar(track),
                    Expanded(
                      child: Padding(
                        padding: const EdgeInsets.fromLTRB(32, 12, 32, 12),
                        child: LayoutBuilder(
                          builder: (context, constraints) {
                            final isWide = constraints.maxWidth >= 780;
                            if (showSplitLyrics && isWide) {
                              return Row(
                                crossAxisAlignment: CrossAxisAlignment.center,
                                children: [
                                  Expanded(
                                    flex: 46,
                                    child: Center(
                                      child: _buildCoverStage(
                                        track: track,
                                        lyrics: lyrics,
                                        activeLyricIdx: activeLyricIdx,
                                        maxHeight: constraints.maxHeight,
                                      ),
                                    ),
                                  ),
                                  const SizedBox(width: 40),
                                  Expanded(
                                    flex: 54,
                                    child: _buildLyricPanel(
                                      lyrics: lyrics,
                                      activeLyricIdx: activeLyricIdx,
                                    ),
                                  ),
                                ],
                              );
                            }
                            return Center(
                              child: _buildCoverStage(
                                track: track,
                                lyrics: lyrics,
                                activeLyricIdx: activeLyricIdx,
                                maxHeight: constraints.maxHeight,
                              ),
                            );
                          },
                        ),
                      ),
                    ),
                    _buildBottomBar(hasLyrics: hasLyrics),
                  ],
                ),

                // 3. 错误提示条
                if (_controller.lastError != null)
                  Positioned(
                    top: 60,
                    left: 20,
                    child: PlayerGlassPanel(
                      borderRadius: 10,
                      padding: const EdgeInsets.symmetric(
                        horizontal: 12,
                        vertical: 8,
                      ),
                      constraints: const BoxConstraints(maxWidth: 460),
                      child: Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          const Icon(
                            Icons.warning_amber_rounded,
                            color: Colors.orangeAccent,
                            size: 16,
                          ),
                          const SizedBox(width: 8),
                          Flexible(
                            child: Text(
                              _controller.lastError!,
                              style: RwTypography.bodySm(_fgPrimary),
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),

                // 4. 轻量 OSD 胶囊
                if (_osdText != null)
                  Positioned(
                    top: 60,
                    left: 20,
                    child: IgnorePointer(
                      child: PlayerGlassPanel(
                        borderRadius: 10,
                        padding: const EdgeInsets.symmetric(
                          horizontal: 12,
                          vertical: 7,
                        ),
                        child: Text(
                          _osdText!,
                          style: RwTypography.labelMd(_fgPrimary),
                        ),
                      ),
                    ),
                  ),

                // 5. 播放列表右侧滑出抽屉（样式对齐视频页选集浮层）
                if (_showPlaylistDrawer)
                  Positioned.fill(
                    child: GestureDetector(
                      behavior: HitTestBehavior.opaque,
                      onTap: () => setState(() => _showPlaylistDrawer = false),
                      child: const SizedBox.expand(),
                    ),
                  ),
                AnimatedPositioned(
                  duration: const Duration(milliseconds: 220),
                  curve: Curves.easeOutCubic,
                  top: 56,
                  bottom: 92,
                  right: _showPlaylistDrawer ? 16 : -360,
                  width: 340,
                  child: IgnorePointer(
                    ignoring: !_showPlaylistDrawer,
                    child: _buildPlaylistDrawer(),
                  ),
                ),

                // 6. 竖向音量悬停浮层
                if (_showVolumePopover)
                  Positioned(
                    right: 60,
                    bottom: 66,
                    child: MouseRegion(
                      onEnter: (_) => _cancelCloseVolume(),
                      onExit: (_) => _scheduleCloseVolume(),
                      child: ExcludeFocus(
                        child: VerticalVolumeSlider(
                          volume: _controller.volume,
                          muted: _controller.isMuted,
                          onScroll: _adjustVolume,
                          onChanged: (v) {
                            _cancelCloseVolume();
                            _controller.setVolume(v);
                          },
                        ),
                      ),
                    ),
                  ),
              ],
            );
          },
        ),
      ),
    );
  }

  Widget _buildTopBar(MusicTrack? track) {
    final title = _controller.displayTitle;
    final artist = _controller.displayArtist;
    final bitrate = _controller.audioBitrateLabel;
    final sampleRate = _controller.sampleRateLabel;

    return Container(
      width: double.infinity,
      height: 48,
      padding: EdgeInsets.only(left: 14, right: _isDesktop ? 0 : 14),
      decoration: const BoxDecoration(
        gradient: LinearGradient(
          begin: Alignment.topCenter,
          end: Alignment.bottomCenter,
          colors: [Color(0x99090B11), Colors.transparent],
        ),
      ),
      child: Row(
        children: [
          PlayerBarButton(
            tooltip: '收起 (Esc)',
            onTap: _collapsePlayer,
            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                const Icon(
                  Icons.keyboard_arrow_down_rounded,
                  color: _fgPrimary,
                  size: 20,
                ),
                const SizedBox(width: 2),
                Text('收起', style: RwTypography.labelMd(_fgPrimary)),
              ],
            ),
          ),
          const SizedBox(width: 10),
          // 标题区与空白拖拽区共用单一 Expanded，避免 Flexible + Expanded 同 flex 平分宽度导致三键错位
          Expanded(
            child: Stack(
              alignment: Alignment.centerLeft,
              children: [
                if (_isDesktop)
                  const Positioned.fill(
                    child: DragToMoveArea(child: SizedBox.expand()),
                  ),
                IgnorePointer(
                  child: Row(
                    children: [
                      Flexible(
                        child: Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Flexible(
                              child: Text(
                                title.isNotEmpty ? title : '音乐播放器',
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: RwTypography.titleMd(_fgPrimary),
                              ),
                            ),
                            if (artist.isNotEmpty) ...[
                              const SizedBox(width: 8),
                              Flexible(
                                child: Text(
                                  artist,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: RwTypography.bodySm(_fgMuted),
                                ),
                              ),
                            ],
                          ],
                        ),
                      ),
                      const SizedBox(width: 10),
                      if (track != null && track.formatLabel.isNotEmpty)
                        _TopBadge(label: track.formatLabel),
                      if (bitrate.isNotEmpty) ...[
                        const SizedBox(width: 6),
                        _TopBadge(label: bitrate, mono: true),
                      ],
                      if (sampleRate.isNotEmpty) ...[
                        const SizedBox(width: 6),
                        _TopBadge(label: sampleRate, mono: true),
                      ],
                    ],
                  ),
                ),
              ],
            ),
          ),
          if (_isDesktop)
            const WindowCaptionButtons(
              height: 48,
              forceDarkForeground: true,
            ),
        ],
      ),
    );
  }

  Widget _buildCoverStage({
    required MusicTrack? track,
    required ParsedLyrics lyrics,
    required int activeLyricIdx,
    required double maxHeight,
  }) {
    final coverSize = (maxHeight * 0.56).clamp(180.0, 340.0);
    final activeLine = (lyrics.isSynced &&
            activeLyricIdx >= 0 &&
            activeLyricIdx < lyrics.lines.length)
        ? lyrics.lines[activeLyricIdx]
        : null;
    final paramsLine = _controller.qualityParamsLine;
    final artist = _controller.displayArtist;
    final album = _controller.displayAlbum;

    return SingleChildScrollView(
      child: ConstrainedBox(
        constraints: BoxConstraints(maxWidth: coverSize + 120),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            // 1:1 高清专辑封面（16px 圆角 + 柔和阴影）
            SizedBox(
              width: coverSize,
              height: coverSize,
              child: DecoratedBox(
                decoration: BoxDecoration(
                  borderRadius: BorderRadius.circular(RwRadii.lg),
                  boxShadow: const [
                    BoxShadow(
                      color: Color(0x99000000),
                      blurRadius: 44,
                      spreadRadius: -10,
                      offset: Offset(0, 20),
                    ),
                  ],
                  border: Border.all(color: const Color(0x1FFFFFFF)),
                ),
                child: MusicCoverArt(
                  embeddedBytes: _controller.embeddedCoverBytes,
                  coverPath: track?.coverPath,
                  seedText: track?.albumDir ?? track?.filePath ?? 'music',
                  musicService: widget.musicService,
                  connection: widget.source,
                  onTokenRefreshed: widget.onTokenRefreshed,
                  borderRadius: RwRadii.lg,
                  iconSize: 72,
                  forceDarkFallback: true,
                ),
              ),
            ),
            const SizedBox(height: 22),

            // 曲名 / 艺术家 / 专辑
            Text(
              _controller.displayTitle,
              textAlign: TextAlign.center,
              maxLines: 2,
              overflow: TextOverflow.ellipsis,
              style: RwTypography.headlineLg(_fgPrimary).copyWith(
                fontSize: 22,
                height: 1.28,
              ),
            ),
            if (artist.isNotEmpty || album.isNotEmpty) ...[
              const SizedBox(height: 6),
              Text(
                [
                  if (artist.isNotEmpty) artist,
                  if (album.isNotEmpty) album,
                ].join(' · '),
                textAlign: TextAlign.center,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: RwTypography.bodyMd(_fgMuted),
              ),
            ],

            // PotPlayer 风格封面下方当前句高亮歌词（无同步歌词时隐藏）
            if (lyrics.isSynced && activeLine != null) ...[
              const SizedBox(height: 16),
              AnimatedSwitcher(
                duration: const Duration(milliseconds: 220),
                child: Column(
                  key: ValueKey('mini-lyric-$activeLyricIdx'),
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Text(
                      activeLine.text,
                      textAlign: TextAlign.center,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: RwTypography.titleMd(_accentSoft).copyWith(
                        fontSize: 16,
                        fontWeight: FontWeight.w600,
                        shadows: const [
                          Shadow(
                            color: Color(0x882563EB),
                            blurRadius: 12,
                          ),
                        ],
                      ),
                    ),
                    if (activeLine.translation != null &&
                        activeLine.translation!.isNotEmpty) ...[
                      const SizedBox(height: 4),
                      Text(
                        activeLine.translation!,
                        textAlign: TextAlign.center,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: RwTypography.bodySm(_fgMuted),
                      ),
                    ],
                  ],
                ),
              ),
            ],

            const SizedBox(height: 18),

            // 大号等宽当前时间码 + 总时长
            Row(
              mainAxisAlignment: MainAxisAlignment.center,
              crossAxisAlignment: CrossAxisAlignment.baseline,
              textBaseline: TextBaseline.alphabetic,
              children: [
                Text(
                  formatPlayerTime(_controller.position),
                  style: RwTypography.monoSm(
                    _fgPrimary,
                    fontSize: 28,
                    weight: FontWeight.w600,
                  ),
                ),
                const SizedBox(width: 8),
                Text(
                  '/ ${formatPlayerTime(_controller.duration)}',
                  style: RwTypography.monoSm(
                    _fgMuted,
                    fontSize: 14,
                    weight: FontWeight.w500,
                  ),
                ),
              ],
            ),

            // 实时音质参数条（FLAC · 710.1 kbps · 44.1 kHz）
            if (paramsLine.isNotEmpty) ...[
              const SizedBox(height: 8),
              Text(
                paramsLine,
                textAlign: TextAlign.center,
                style: RwTypography.monoSm(
                  const Color(0x99C3C6D7),
                  fontSize: 12,
                ),
              ),
            ],
          ],
        ),
      ),
    );
  }

  Widget _buildLyricPanel({
    required ParsedLyrics lyrics,
    required int activeLyricIdx,
  }) {
    if (_lyricKeys.length != lyrics.lines.length) {
      _lyricKeys = List.generate(lyrics.lines.length, (_) => GlobalKey());
    }

    return ShaderMask(
      shaderCallback: (rect) => const LinearGradient(
        begin: Alignment.topCenter,
        end: Alignment.bottomCenter,
        colors: [
          Colors.transparent,
          Colors.white,
          Colors.white,
          Colors.transparent,
        ],
        stops: [0.0, 0.12, 0.88, 1.0],
      ).createShader(rect),
      blendMode: BlendMode.dstIn,
      child: NotificationListener<ScrollNotification>(
        onNotification: (n) {
          if (n is ScrollStartNotification && n.dragDetails != null) {
            _onUserLyricScroll();
          } else if (n is UserScrollNotification) {
            _onUserLyricScroll();
          }
          return false;
        },
        child: SingleChildScrollView(
          controller: _lyricScrollCtrl,
          padding: const EdgeInsets.symmetric(vertical: 140, horizontal: 16),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              for (var i = 0; i < lyrics.lines.length; i++)
                _LyricRow(
                  key: _lyricKeys[i],
                  line: lyrics.lines[i],
                  isActive: i == activeLyricIdx,
                  onTap: lyrics.lines[i].time != null
                      ? () {
                          _userScrollingLyrics = false;
                          _lyricResumeTimer?.cancel();
                          unawaited(_controller.seek(lyrics.lines[i].time!));
                        }
                      : null,
                ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildBottomBar({required bool hasLyrics}) {
    final queue = _controller.queue;
    final liked = _isCurrentLiked(_controller.currentTrack);
    return Container(
      padding: const EdgeInsets.fromLTRB(18, 14, 18, 12),
      decoration: const BoxDecoration(
        gradient: LinearGradient(
          begin: Alignment.bottomCenter,
          end: Alignment.topCenter,
          colors: [Color(0xE6080A10), Colors.transparent],
        ),
      ),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          // 第一行：全宽智能进度条（缓冲条 + 悬停增粗 + 时间预览气泡）
          BiliProgressBar(
            position: _controller.position,
            duration: _controller.duration,
            buffered: _controller.bufferedPosition,
            onSeek: (target) => unawaited(_controller.seek(target)),
          ),
          const SizedBox(height: 6),
          // 第二行：控制按钮行
          Row(
            children: [
              // 左区：上一首 / 播放暂停 / 下一首 / 停止 + 等宽时间码
              PlayerBarButton(
                tooltip: '上一首 (PgUp)',
                onTap: () => unawaited(_controller.previous()),
                padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 5),
                child: const Icon(
                  Icons.skip_previous_rounded,
                  color: _fgPrimary,
                  size: 22,
                ),
              ),
              PlayerBarButton(
                tooltip: _controller.isPlaying ? '暂停 (Space)' : '播放 (Space)',
                onTap: _controller.togglePlayPause,
                padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 5),
                child: (_controller.isLoading && !_controller.isPlaying)
                    ? const SizedBox(
                        width: 20,
                        height: 20,
                        child: CircularProgressIndicator(
                          strokeWidth: 2,
                          valueColor: AlwaysStoppedAnimation<Color>(_fgPrimary),
                        ),
                      )
                    : Icon(
                        _controller.isPlaying
                            ? Icons.pause_rounded
                            : Icons.play_arrow_rounded,
                        color: _fgPrimary,
                        size: 28,
                      ),
              ),
              PlayerBarButton(
                tooltip: '下一首 (PgDn)',
                onTap: () => unawaited(_controller.next()),
                padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 5),
                child: const Icon(
                  Icons.skip_next_rounded,
                  color: _fgPrimary,
                  size: 22,
                ),
              ),
              PlayerBarButton(
                tooltip: '停止',
                onTap: _controller.stop,
                padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 5),
                child: const Icon(
                  Icons.stop_rounded,
                  color: _fgMuted,
                  size: 20,
                ),
              ),
              const SizedBox(width: 8),
              Text(
                '${formatPlayerTime(_controller.position)} / ${formatPlayerTime(_controller.duration)}',
                maxLines: 1,
                softWrap: false,
                style: RwTypography.monoSm(_fgPrimary, fontSize: 12.5),
              ),
              const Spacer(),

              // 右区：红心 / 播放模式 / 歌词开关 / 音量浮层 / 播放列表抽屉
              PlayerBarButton(
                tooltip: liked ? '取消喜欢 (L)' : '我喜欢 (L)',
                active: liked,
                onTap: _controller.currentTrack != null
                    ? _toggleLikeCurrent
                    : null,
                padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 5),
                child: Icon(
                  liked
                      ? Icons.favorite_rounded
                      : Icons.favorite_border_rounded,
                  color: liked ? _likedRed : _fgPrimary,
                  size: 19,
                ),
              ),
              const SizedBox(width: 2),
              PlayerBarButton(
                tooltip: '播放模式：${_controller.playMode.label}',
                active: _controller.playMode != MusicPlayMode.sequence,
                onTap: () {
                  _controller.cyclePlayMode();
                  _showOsd(_controller.playMode.label);
                },
                padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 5),
                child: Icon(
                  _modeIcon(_controller.playMode),
                  color: _controller.playMode == MusicPlayMode.sequence
                      ? _fgPrimary
                      : _accentSoft,
                  size: 19,
                ),
              ),
              const SizedBox(width: 2),
              PlayerBarButton(
                tooltip: _showLyricsPanel ? '切换纯净封面模式' : '显示分栏歌词',
                enabled: hasLyrics,
                active: hasLyrics && _showLyricsPanel,
                onTap: () => setState(() => _showLyricsPanel = !_showLyricsPanel),
                padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 5),
                child: Icon(
                  Icons.lyrics_outlined,
                  color: (hasLyrics && _showLyricsPanel)
                      ? _accentSoft
                      : _fgPrimary,
                  size: 19,
                ),
              ),
              const SizedBox(width: 2),
              PlayerBarButton(
                tooltip: _controller.isMuted ? '取消静音 (M)' : '静音 (M)',
                onTap: _controller.toggleMute,
                onHover: (hovering) {
                  if (hovering) {
                    _cancelCloseVolume();
                    if (!_showVolumePopover) {
                      setState(() => _showVolumePopover = true);
                    }
                  } else {
                    _scheduleCloseVolume();
                  }
                },
                padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 5),
                child: Icon(
                  _controller.isMuted || _controller.volume <= 0
                      ? Icons.volume_off_rounded
                      : _controller.volume < 50
                          ? Icons.volume_down_rounded
                          : Icons.volume_up_rounded,
                  color: _fgPrimary,
                  size: 20,
                ),
              ),
              const SizedBox(width: 2),
              PlayerBarButton(
                tooltip: '播放列表 (${queue.length})',
                active: _showPlaylistDrawer,
                onTap: _togglePlaylistDrawer,
                padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 5),
                child: Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Icon(
                      Icons.queue_music_rounded,
                      color: _showPlaylistDrawer ? _accentSoft : _fgPrimary,
                      size: 20,
                    ),
                    const SizedBox(width: 4),
                    Text(
                      '${queue.length}',
                      style: RwTypography.monoSm(
                        _showPlaylistDrawer ? _accentSoft : _fgMuted,
                        fontSize: 11.5,
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildPlaylistDrawer() {
    final queue = _controller.queue;
    final activeIdx = _controller.currentIndex;

    return PlayerGlassPanel(
      borderRadius: 16,
      padding: const EdgeInsets.fromLTRB(14, 14, 10, 12),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Text('播放列表', style: RwTypography.titleMd(_fgPrimary)),
              const SizedBox(width: 8),
              Text(
                '${queue.length} 首',
                style: RwTypography.monoSm(_fgMuted, fontSize: 11.5),
              ),
              const Spacer(),
              IconButton(
                tooltip: '收起',
                onPressed: () => setState(() => _showPlaylistDrawer = false),
                iconSize: 18,
                constraints:
                    const BoxConstraints.tightFor(width: 28, height: 28),
                padding: EdgeInsets.zero,
                icon: const Icon(Icons.close_rounded, color: _fgMuted),
              ),
            ],
          ),
          const SizedBox(height: 8),
          Expanded(
            child: ListView.builder(
              itemCount: queue.length,
              itemBuilder: (context, idx) {
                final item = queue[idx];
                final isCurrent = idx == activeIdx;
                return MouseRegion(
                  cursor: SystemMouseCursors.click,
                  child: GestureDetector(
                    behavior: HitTestBehavior.opaque,
                    onTap: () => unawaited(_controller.playAt(idx)),
                    child: Container(
                      margin: const EdgeInsets.only(bottom: 3),
                      padding: const EdgeInsets.symmetric(
                        horizontal: 10,
                        vertical: 8,
                      ),
                      decoration: BoxDecoration(
                        color: isCurrent
                            ? const Color(0x3D2563EB)
                            : Colors.transparent,
                        borderRadius: BorderRadius.circular(10),
                      ),
                      child: Row(
                        children: [
                          SizedBox(
                            width: 24,
                            child: isCurrent
                                ? const Icon(
                                    Icons.graphic_eq_rounded,
                                    size: 16,
                                    color: _accentSoft,
                                  )
                                : Text(
                                    (idx + 1).toString().padLeft(2, '0'),
                                    style: RwTypography.monoSm(
                                      const Color(0x80C3C6D7),
                                      fontSize: 11,
                                    ),
                                  ),
                          ),
                          const SizedBox(width: 8),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  item.title,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: RwTypography.bodySm(
                                    isCurrent ? _accentSoft : _fgPrimary,
                                    weight: isCurrent
                                        ? FontWeight.w600
                                        : FontWeight.w500,
                                  ),
                                ),
                                Text(
                                  [
                                    if (item.artist.isNotEmpty) item.artist,
                                    item.formatLabel,
                                  ].join(' · '),
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: RwTypography.labelMd(
                                    const Color(0x99C3C6D7),
                                  ).copyWith(fontSize: 11),
                                ),
                              ],
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                );
              },
            ),
          ),
        ],
      ),
    );
  }
}

class _TopBadge extends StatelessWidget {
  final String label;
  final bool mono;

  const _TopBadge({required this.label, this.mono = false});

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
        color: const Color(0xBF282A32),
        borderRadius: BorderRadius.circular(RwRadii.pill),
        border: Border.all(color: const Color(0x28FFFFFF)),
      ),
      child: Text(
        label,
        style: mono
            ? RwTypography.monoSm(
                const Color(0xFFB4C5FF),
                fontSize: 10.5,
              )
            : RwTypography.labelMd(
                const Color(0xFFB4C5FF),
                weight: FontWeight.w600,
              ).copyWith(fontSize: 10.5),
      ),
    );
  }
}

class _LyricRow extends StatefulWidget {
  final LyricLine line;
  final bool isActive;
  final VoidCallback? onTap;

  const _LyricRow({
    super.key,
    required this.line,
    required this.isActive,
    this.onTap,
  });

  @override
  State<_LyricRow> createState() => _LyricRowState();
}

class _LyricRowState extends State<_LyricRow> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    final canSeek = widget.onTap != null;
    final primaryColor = widget.isActive
        ? Colors.white
        : _hovered
            ? const Color(0xDDE1E2ED)
            : const Color(0x70C3C6D7);

    return MouseRegion(
      cursor: canSeek ? SystemMouseCursors.click : SystemMouseCursors.basic,
      onEnter: (_) => setState(() => _hovered = true),
      onExit: (_) => setState(() => _hovered = false),
      child: GestureDetector(
        behavior: HitTestBehavior.opaque,
        onTap: widget.onTap,
        child: Padding(
          padding: const EdgeInsets.symmetric(vertical: 10),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.center,
            children: [
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    AnimatedDefaultTextStyle(
                      duration: const Duration(milliseconds: 220),
                      curve: Curves.easeOutCubic,
                      style: RwTypography.titleMd(primaryColor).copyWith(
                        fontSize: widget.isActive ? 22 : 16,
                        fontWeight:
                            widget.isActive ? FontWeight.w700 : FontWeight.w400,
                        height: 1.4,
                      ),
                      child: Text(widget.line.text),
                    ),
                    if (widget.line.translation != null &&
                        widget.line.translation!.isNotEmpty) ...[
                      const SizedBox(height: 4),
                      AnimatedDefaultTextStyle(
                        duration: const Duration(milliseconds: 220),
                        style: RwTypography.bodySm(
                          widget.isActive
                              ? const Color(0xD9B4C5FF)
                              : const Color(0x55C3C6D7),
                        ).copyWith(fontSize: widget.isActive ? 14 : 12.5),
                        child: Text(widget.line.translation!),
                      ),
                    ],
                  ],
                ),
              ),
              if (_hovered && widget.line.time != null) ...[
                const SizedBox(width: 12),
                Text(
                  formatPlayerTime(widget.line.time!),
                  style: RwTypography.monoSm(
                    const Color(0xB3B4C5FF),
                    fontSize: 11,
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

class _AmbientBackdrop extends StatelessWidget {
  final Uint8List? embeddedBytes;
  final String? coverPath;
  final String seedText;
  final MusicLibraryService musicService;
  final OpenListSource? connection;
  final Future<void> Function(String token)? onTokenRefreshed;

  const _AmbientBackdrop({
    required this.embeddedBytes,
    required this.coverPath,
    required this.seedText,
    required this.musicService,
    required this.connection,
    this.onTokenRefreshed,
  });

  @override
  Widget build(BuildContext context) {
    final hasEmbedded = embeddedBytes != null && embeddedBytes!.isNotEmpty;
    final hasRemote = coverPath != null && coverPath!.isNotEmpty;

    return ClipRect(
      child: Stack(
        fit: StackFit.expand,
        children: [
          // 无封面时的 Cinema Dark 优雅渐变底
          const DecoratedBox(
            decoration: BoxDecoration(
              gradient: RadialGradient(
                center: Alignment(-0.35, -0.35),
                radius: 1.35,
                colors: [
                  Color(0xFF1D2740),
                  Color(0xFF11131B),
                  Color(0xFF090B11),
                ],
              ),
            ),
          ),
          if (hasEmbedded || hasRemote)
            Positioned.fill(
              child: Transform.scale(
                scale: 1.18,
                child: ImageFiltered(
                  imageFilter: ImageFilter.blur(sigmaX: 38, sigmaY: 38),
                  child: Opacity(
                    opacity: 0.42,
                    child: MusicCoverArt(
                      embeddedBytes: embeddedBytes,
                      coverPath: coverPath,
                      seedText: seedText,
                      musicService: musicService,
                      connection: connection,
                      onTokenRefreshed: onTokenRefreshed,
                      borderRadius: 0,
                      iconSize: 0,
                      forceDarkFallback: true,
                    ),
                  ),
                ),
              ),
            ),
          // 深色磨砂渐变遮罩，保证文字与控件高对比可读
          const DecoratedBox(
            decoration: BoxDecoration(
              gradient: LinearGradient(
                begin: Alignment.topCenter,
                end: Alignment.bottomCenter,
                colors: [
                  Color(0xAA0C0E16),
                  Color(0x9911131B),
                  Color(0xCC090B11),
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }
}
