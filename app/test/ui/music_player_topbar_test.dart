import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:rw_player/core/music/music_library_service.dart';
import 'package:rw_player/core/network/openlist_api.dart';
import 'package:rw_player/models/music_models.dart';
import 'package:rw_player/models/source_config.dart';
import 'package:rw_player/player/audio_player_controller.dart';
import 'package:rw_player/ui/desktop/music/music_bottom_dock.dart';
import 'package:rw_player/ui/desktop/music/music_player_page.dart';
import 'package:rw_player/ui/desktop/shell/window_caption_buttons.dart';
import 'package:rw_player/ui/theme/rw_theme_tokens.dart';

class _FakeAudioPlayerController extends AudioPlayerController {
  List<MusicTrack> _fakeQueue = const [];
  int _fakeIndex = -1;
  bool _fakePlaying = false;
  Duration _fakePosition = Duration.zero;
  Duration _fakeDuration = Duration.zero;

  int stopCalled = 0;
  int stopAndCloseCalled = 0;

  void seedQueue(
    List<MusicTrack> tracks, {
    int startIndex = 0,
    bool playing = true,
    Duration position = const Duration(seconds: 42),
    Duration duration = const Duration(minutes: 3, seconds: 45),
  }) {
    _fakeQueue = List<MusicTrack>.from(tracks);
    _fakeIndex = tracks.isEmpty ? -1 : startIndex.clamp(0, tracks.length - 1);
    _fakePlaying = tracks.isNotEmpty && playing;
    _fakePosition = position;
    _fakeDuration = duration;
    notifyListeners();
  }

  @override
  List<MusicTrack> get queue => List.unmodifiable(_fakeQueue);

  @override
  int get currentIndex => _fakeIndex;

  @override
  MusicTrack? get currentTrack =>
      (_fakeIndex >= 0 && _fakeIndex < _fakeQueue.length)
          ? _fakeQueue[_fakeIndex]
          : null;

  @override
  bool get hasActiveTrack => currentTrack != null;

  @override
  bool get isPlaying => _fakePlaying;

  @override
  Duration get position => _fakePosition;

  @override
  Duration get duration => _fakeDuration;

  @override
  String get displayTitle => currentTrack?.title ?? '';

  @override
  String get displayArtist => currentTrack?.artist ?? '';

  @override
  String get displayAlbum => currentTrack?.album ?? '';

  @override
  Future<void> playQueue(List<MusicTrack> tracks, {int startIndex = 0}) async {
    seedQueue(tracks, startIndex: startIndex);
  }

  @override
  Future<void> playAt(int index) async {
    if (index < 0 || index >= _fakeQueue.length) return;
    _fakeIndex = index;
    _fakePlaying = true;
    _fakePosition = Duration.zero;
    notifyListeners();
  }

  @override
  Future<void> play() async {
    if (currentTrack == null) return;
    _fakePlaying = true;
    notifyListeners();
  }

  @override
  void pause() {
    _fakePlaying = false;
    notifyListeners();
  }

  @override
  void togglePlayPause() {
    _fakePlaying = !_fakePlaying;
    notifyListeners();
  }

  @override
  void stop() {
    stopCalled++;
    _fakePlaying = false;
    _fakePosition = Duration.zero;
    notifyListeners();
  }

  @override
  void stopAndClose() {
    stopAndCloseCalled++;
    _fakeQueue = const [];
    _fakeIndex = -1;
    _fakePlaying = false;
    _fakePosition = Duration.zero;
    _fakeDuration = Duration.zero;
    notifyListeners();
  }
}

void main() {
  Widget buildSubject({
    required _FakeAudioPlayerController controller,
    List<String> liked = const [],
    bool isExpanded = true,
    VoidCallback? onCollapse,
    ValueChanged<String>? onToggleLike,
  }) {
    final api = OpenListApiClient();
    addTearDown(api.dispose);
    final service = MusicLibraryService(api: api);
    return MaterialApp(
      theme: buildRwTheme(RwThemeTokens.dark),
      home: DesktopMusicPlayerPage(
        controller: controller,
        musicService: service,
        source: const OpenListSource(
          mode: SourceMode.openlistApi,
          baseUrl: 'https://example.com',
        ),
        likedMusicPaths: liked,
        isExpanded: isExpanded,
        onCollapse: onCollapse,
        onToggleLike: onToggleLike,
      ),
    );
  }

  for (final size in [const Size(1280, 720), const Size(1920, 1080)]) {
    testWidgets(
      'WindowCaptionButtons stays flush top-right at ${size.width.toInt()}x${size.height.toInt()} for short and long titles',
      (tester) async {
        tester.view.physicalSize = size;
        tester.view.devicePixelRatio = 1.0;
        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
        });

        final controller = _FakeAudioPlayerController();
        addTearDown(controller.dispose);

        // 1. 短标题（旧 Flexible + Expanded bug 复现场景）
        final shortTrack = MusicTrack.fromFile(
          filePath: '/音乐/夜曲.flac',
          fileName: '夜曲.flac',
          sizeBytes: 1000,
        );
        controller.seedQueue([shortTrack]);
        await tester.pumpWidget(buildSubject(controller: controller));
        await tester.pump();

        final shortCaptionRect =
            tester.getRect(find.byType(WindowCaptionButtons));
        expect(shortCaptionRect.right, closeTo(size.width, 0.01));
        expect(shortCaptionRect.top, closeTo(0.0, 0.01));

        // 2. 超长标题 + 艺术家（确保不挤压、不溢出、仍贴右）
        final longTrack = MusicTrack.fromFile(
          filePath:
              '/音乐/某位非常非常长名字的艺术家 - 这是一首名字非常非常非常非常非常非常非常非常非常非常非常非常长的交响诗曲目第一乐章.flac',
          fileName:
              '某位非常非常长名字的艺术家 - 这是一首名字非常非常非常非常非常非常非常非常非常非常非常非常长的交响诗曲目第一乐章.flac',
          sizeBytes: 2000,
        );
        controller.seedQueue([longTrack]);
        await tester.pump();

        final longCaptionRect =
            tester.getRect(find.byType(WindowCaptionButtons));
        expect(longCaptionRect.right, closeTo(size.width, 0.01));
        expect(longCaptionRect.top, closeTo(0.0, 0.01));
        expect(tester.takeException(), isNull);
      },
    );
  }

  testWidgets('toggles like via bottom bar heart icon and L shortcut',
      (tester) async {
    tester.view.physicalSize = const Size(1280, 720);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
    });

    final controller = _FakeAudioPlayerController();
    addTearDown(controller.dispose);
    final toggled = <String>[];
    final track = MusicTrack.fromFile(
      filePath: '/音乐/夜曲.flac',
      fileName: '夜曲.flac',
      sizeBytes: 1000,
    );
    controller.seedQueue([track]);

    await tester.pumpWidget(
      buildSubject(controller: controller, onToggleLike: toggled.add),
    );
    await tester.pump();

    expect(find.byIcon(Icons.favorite_border_rounded), findsOneWidget);
    await tester.tap(find.byIcon(Icons.favorite_border_rounded));
    await tester.pump();
    expect(toggled, ['/音乐/夜曲.flac']);
    expect(find.byIcon(Icons.favorite_rounded), findsOneWidget);

    await tester.sendKeyEvent(LogicalKeyboardKey.keyL);
    await tester.pump();
    expect(toggled, ['/音乐/夜曲.flac', '/音乐/夜曲.flac']);
    expect(find.byIcon(Icons.favorite_border_rounded), findsOneWidget);
  });

  testWidgets(
    'collapse button and Esc trigger onCollapse without stopping playback',
    (tester) async {
      tester.view.physicalSize = const Size(1280, 720);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
      });

      final controller = _FakeAudioPlayerController();
      addTearDown(controller.dispose);
      final track = MusicTrack.fromFile(
        filePath: '/音乐/晴天.flac',
        fileName: '晴天.flac',
        sizeBytes: 1200,
      );
      controller.seedQueue([track], playing: true);

      var collapseCount = 0;
      await tester.pumpWidget(
        buildSubject(
          controller: controller,
          onCollapse: () => collapseCount++,
        ),
      );
      await tester.pump();

      expect(find.text('收起'), findsOneWidget);
      expect(find.byIcon(Icons.keyboard_arrow_down_rounded), findsOneWidget);

      await tester.tap(find.text('收起'));
      await tester.pump();
      expect(collapseCount, 1);
      expect(controller.isPlaying, isTrue);
      expect(controller.hasActiveTrack, isTrue);
      expect(controller.stopCalled, 0);
      expect(controller.stopAndCloseCalled, 0);

      await tester.sendKeyEvent(LogicalKeyboardKey.escape);
      await tester.pump();
      expect(collapseCount, 2);
      expect(controller.isPlaying, isTrue);
      expect(controller.stopCalled, 0);
      expect(controller.stopAndCloseCalled, 0);
    },
  );

  for (final tokens in [RwThemeTokens.dark, RwThemeTokens.light]) {
    testWidgets(
      'MusicBottomDock expands, toggles like independently, and stops on close (${tokens.brightness.name})',
      (tester) async {
        tester.view.physicalSize = const Size(1280, 720);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
        });

        final api = OpenListApiClient();
        addTearDown(api.dispose);
        final service = MusicLibraryService(api: api);
        final controller = _FakeAudioPlayerController();
        addTearDown(controller.dispose);

        final track = MusicTrack.fromFile(
          filePath: '/音乐/七里香.flac',
          fileName: '七里香.flac',
          sizeBytes: 2400,
        );
        controller.seedQueue(
          [track],
          playing: true,
          position: const Duration(seconds: 65),
          duration: const Duration(minutes: 4, seconds: 59),
        );

        var expandCount = 0;
        final toggled = <String>[];

        await tester.pumpWidget(
          MaterialApp(
            theme: buildRwTheme(tokens),
            home: Scaffold(
              body: Column(
                mainAxisAlignment: MainAxisAlignment.end,
                children: [
                  MusicBottomDock(
                    controller: controller,
                    musicService: service,
                    connection: const OpenListSource(
                      mode: SourceMode.openlistApi,
                      baseUrl: 'https://example.com',
                    ),
                    likedPathSet: const {},
                    onExpand: () => expandCount++,
                    onClose: controller.stopAndClose,
                    onToggleLike: toggled.add,
                  ),
                ],
              ),
            ),
          ),
        );
        await tester.pump();

        expect(find.text('七里香'), findsOneWidget);
        expect(find.text('01:05'), findsOneWidget);
        expect(find.text('04:59'), findsOneWidget);
        expect(tester.takeException(), isNull);

        // 点击曲名区展开全幅详情页
        await tester.tap(find.text('七里香'));
        await tester.pump();
        expect(expandCount, 1);
        expect(controller.isPlaying, isTrue);

        // 独立点击红心不触发误触展开
        await tester.tap(find.byIcon(Icons.favorite_border_rounded));
        await tester.pump();
        expect(toggled, ['/音乐/七里香.flac']);
        expect(expandCount, 1);

        // 点击关闭停播按钮后才停止播放并隐藏底部条
        await tester.tap(find.byIcon(Icons.close_rounded));
        await tester.pump();
        expect(controller.stopAndCloseCalled, 1);
        expect(controller.isPlaying, isFalse);
        expect(controller.hasActiveTrack, isFalse);
        expect(find.text('七里香'), findsNothing);
      },
    );
  }

  testWidgets(
    'slide-up music sheet keeps playing across expand and collapse until closed',
    (tester) async {
      tester.view.physicalSize = const Size(1280, 720);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
      });

      final api = OpenListApiClient();
      addTearDown(api.dispose);
      final service = MusicLibraryService(api: api);
      final controller = _FakeAudioPlayerController();
      addTearDown(controller.dispose);
      final track = MusicTrack.fromFile(
        filePath: '/音乐/稻香.flac',
        fileName: '稻香.flac',
        sizeBytes: 3000,
      );
      controller.seedQueue([track], playing: true);

      var expanded = false;
      await tester.pumpWidget(
        StatefulBuilder(
          builder: (context, setState) {
            return MaterialApp(
              theme: buildRwTheme(RwThemeTokens.dark),
              home: Scaffold(
                body: Stack(
                  fit: StackFit.expand,
                  children: [
                    Column(
                      children: [
                        const Expanded(child: SizedBox.shrink()),
                        MusicBottomDock(
                          controller: controller,
                          musicService: service,
                          connection: const OpenListSource(
                            mode: SourceMode.openlistApi,
                            baseUrl: 'https://example.com',
                          ),
                          likedPathSet: const {},
                          onExpand: () => setState(() => expanded = true),
                          onClose: () {
                            controller.stopAndClose();
                            setState(() => expanded = false);
                          },
                        ),
                      ],
                    ),
                    Positioned.fill(
                      child: IgnorePointer(
                        ignoring: !expanded,
                        child: ExcludeFocus(
                          excluding: !expanded,
                          child: AnimatedSlide(
                            offset:
                                expanded ? Offset.zero : const Offset(0, 1),
                            duration: const Duration(milliseconds: 260),
                            curve: Curves.easeOutCubic,
                            child: AnimatedOpacity(
                              opacity: expanded ? 1.0 : 0.0,
                              duration: const Duration(milliseconds: 260),
                              curve: Curves.easeOutCubic,
                              child: TickerMode(
                                enabled: expanded,
                                child: DesktopMusicPlayerPage(
                                  controller: controller,
                                  musicService: service,
                                  source: const OpenListSource(
                                    mode: SourceMode.openlistApi,
                                    baseUrl: 'https://example.com',
                                  ),
                                  isExpanded: expanded,
                                  onCollapse: () =>
                                      setState(() => expanded = false),
                                ),
                              ),
                            ),
                          ),
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            );
          },
        ),
      );
      await tester.pumpAndSettle();

      // 1. 初始在底部条点击展开详情页，音频保持播放
      await tester.tap(find.text('稻香').first);
      await tester.pumpAndSettle();
      expect(expanded, isTrue);
      expect(controller.isPlaying, isTrue);

      // 2. 点击「∨ 收起」回到选歌页，音频保持播放不断流
      await tester.tap(find.text('收起'));
      await tester.pumpAndSettle();
      expect(expanded, isFalse);
      expect(controller.isPlaying, isTrue);
      expect(controller.hasActiveTrack, isTrue);

      // 3. 点击底部条关闭按钮后才彻底停播并隐藏底部条
      await tester.tap(
        find.descendant(
          of: find.byType(MusicBottomDock),
          matching: find.byIcon(Icons.close_rounded),
        ),
      );
      await tester.pumpAndSettle();
      expect(controller.isPlaying, isFalse);
      expect(controller.hasActiveTrack, isFalse);
      expect(controller.stopAndCloseCalled, 1);
    },
  );
}
