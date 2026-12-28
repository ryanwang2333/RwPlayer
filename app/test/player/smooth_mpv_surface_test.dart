import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mpv_kit_video/mpv_kit_video.dart';
import 'package:rw_player/ui/desktop/player/smooth_mpv_surface.dart';

void main() {
  group('computeFixedMpvTextureSize', () {
    test('falls back to 1920x1080 when video params are not ready', () {
      expect(
        computeFixedMpvTextureSize(
          videoParams: null,
          displayPhysicalSize: const Size(2560, 1440),
        ),
        const Size(1920, 1080),
      );
      expect(
        computeFixedMpvTextureSize(
          videoParams: const MpvVideoParams(width: 0, height: 0),
          displayPhysicalSize: const Size(3840, 2160),
          isFullScreen: true,
        ),
        const Size(1920, 1080),
      );
    });

    test('keeps 1080p variants crisp with exact aspect ratio and no black bars', () {
      expect(
        computeFixedMpvTextureSize(
          videoParams: const MpvVideoParams(width: 1920, height: 1080),
        ),
        const Size(1920, 1080),
      );
      expect(
        computeFixedMpvTextureSize(
          videoParams: const MpvVideoParams(width: 1920, height: 804),
        ),
        const Size(1920, 804),
      );
      expect(
        computeFixedMpvTextureSize(
          videoParams: const MpvVideoParams(width: 1440, height: 1080),
        ),
        const Size(1440, 1080),
      );
    });

    test('scales 720p up to 1080p baseline for sharp libass subtitles', () {
      expect(
        computeFixedMpvTextureSize(
          videoParams: const MpvVideoParams(width: 1280, height: 720),
        ),
        const Size(1920, 1080),
      );
    });

    test('caps 4K to 1080p in windowed mode and upgrades to display size in fullscreen', () {
      const params4k = MpvVideoParams(width: 3840, height: 2160);
      expect(
        computeFixedMpvTextureSize(
          videoParams: params4k,
          displayPhysicalSize: const Size(3840, 2160),
          isFullScreen: false,
        ),
        const Size(1920, 1080),
      );
      expect(
        computeFixedMpvTextureSize(
          videoParams: params4k,
          displayPhysicalSize: const Size(3840, 2160),
          isFullScreen: true,
        ),
        const Size(3840, 2160),
      );
      expect(
        computeFixedMpvTextureSize(
          videoParams: params4k,
          displayPhysicalSize: const Size(2560, 1440),
          isFullScreen: true,
        ),
        const Size(2560, 1440),
      );
      // 1080p display: windowed and fullscreen produce the exact same size (zero rebuild)
      expect(
        computeFixedMpvTextureSize(
          videoParams: params4k,
          displayPhysicalSize: const Size(1920, 1080),
          isFullScreen: true,
        ),
        const Size(1920, 1080),
      );
    });

    test('respects SAR aspect override and rotation with even pixel alignment', () {
      expect(
        computeFixedMpvTextureSize(
          videoParams: const MpvVideoParams(
            width: 1440,
            height: 1080,
            aspect: 16 / 9,
          ),
        ),
        const Size(1920, 1080),
      );
      final rotated = computeFixedMpvTextureSize(
        videoParams: const MpvVideoParams(
          width: 1920,
          height: 1080,
          rotate: 90,
        ),
        displayPhysicalSize: const Size(1920, 1080),
      );
      expect(rotated, const Size(608, 1080));
      expect(rotated.width.toInt().isEven, isTrue);
      expect(rotated.height.toInt().isEven, isTrue);
    });
  });

  test('parseManualAspectRatio parses supported ratios only', () {
    expect(parseManualAspectRatio('auto'), isNull);
    expect(parseManualAspectRatio('stretch'), isNull);
    expect(parseManualAspectRatio('16:9'), closeTo(16 / 9, 1e-6));
    expect(parseManualAspectRatio('4:3'), closeTo(4 / 3, 1e-6));
    expect(parseManualAspectRatio('21:9'), closeTo(21 / 9, 1e-6));
  });

  testWidgets(
      'MpvTextureViewport scales GPU texture continuously without clipping across resizes',
      (tester) async {
    const texSize = Size(1920, 804); // 2.39:1 wide cinema

    tester.view.devicePixelRatio = 1.0;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
    });

    Future<void> pumpAtSize(
      Size windowSize, {
      BoxFit fit = BoxFit.contain,
      double? aspectRatio,
    }) async {
      tester.view.physicalSize = windowSize;
      await tester.pumpWidget(
        WidgetsApp(
          color: const Color(0xFF000000),
          builder: (_, __) => MpvTextureViewport(
            textureId: 1,
            textureSize: texSize,
            fit: fit,
            aspectRatio: aspectRatio,
          ),
        ),
      );
      await tester.pump();
    }

    // 1. 拉大、缩小、极端窄高、极端宽扁连续缩放：始终严格居中贴合且不越界
    for (final win in const [
      Size(1280, 720),
      Size(1600, 900),
      Size(640, 480),
      Size(500, 800),
      Size(1920, 400),
    ]) {
      await pumpAtSize(win);
      final texRect = tester.getRect(find.byType(Texture));
      expect(texRect.left, greaterThanOrEqualTo(-0.5));
      expect(texRect.top, greaterThanOrEqualTo(-0.5));
      expect(texRect.right, lessThanOrEqualTo(win.width + 0.5));
      expect(texRect.bottom, lessThanOrEqualTo(win.height + 0.5));
      expect(texRect.center.dx, closeTo(win.width / 2, 0.5));
      expect(texRect.center.dy, closeTo(win.height / 2, 0.5));
      expect(texRect.width / texRect.height, closeTo(1920 / 804, 0.02));
      expect(tester.takeException(), isNull);
    }

    // 2. 手动比例 4:3 与 21:9：严格按目标比例居中贴合
    await pumpAtSize(const Size(1280, 720), aspectRatio: 4 / 3);
    final rect43 = tester.getRect(find.byType(Texture));
    expect(rect43.width / rect43.height, closeTo(4 / 3, 0.02));
    expect(rect43.center.dx, closeTo(640, 0.5));
    expect(rect43.center.dy, closeTo(360, 0.5));

    await pumpAtSize(const Size(1280, 720), aspectRatio: 21 / 9);
    final rect219 = tester.getRect(find.byType(Texture));
    expect(rect219.width / rect219.height, closeTo(21 / 9, 0.02));
    expect(rect219.center.dx, closeTo(640, 0.5));
    expect(rect219.center.dy, closeTo(360, 0.5));

    // 3. 铺满 stretch 模式：严丝合缝填满窗口
    await pumpAtSize(const Size(1000, 600), fit: BoxFit.fill);
    final rectFill = tester.getRect(find.byType(Texture));
    expect(rectFill.size.width, closeTo(1000, 0.5));
    expect(rectFill.size.height, closeTo(600, 0.5));
  });
}
