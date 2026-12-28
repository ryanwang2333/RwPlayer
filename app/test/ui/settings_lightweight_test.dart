import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:rw_player/core/network/openlist_api.dart';
import 'package:rw_player/ui/desktop/settings/settings_page.dart';
import 'package:rw_player/ui/theme/rw_theme_tokens.dart';

void main() {
  group('LocalAppState lightweight playback preferences', () {
    test('defaults and round-trips hwdecMode, preferredAudioLang, subtitleScale',
        () {
      const defaults = LocalAppState();
      expect(defaults.hwdecMode, 'auto');
      expect(defaults.preferredAudioLang, 'auto');
      expect(defaults.subtitleScale, 1.0);

      final updated = defaults.copyWith(
        hwdecMode: 'copy',
        preferredAudioLang: 'ja',
        subtitleScale: 1.2,
      );
      final json = updated.toJson();
      final restored = LocalAppState.fromJson(json);

      expect(restored.hwdecMode, 'copy');
      expect(restored.preferredAudioLang, 'ja');
      expect(restored.subtitleScale, 1.2);
    });

    test('falls back safely on legacy missing or invalid values', () {
      final legacy = LocalAppState.fromJson(const {});
      expect(legacy.hwdecMode, 'auto');
      expect(legacy.preferredAudioLang, 'auto');
      expect(legacy.subtitleScale, 1.0);

      final invalid = LocalAppState.fromJson(const {
        'hwdec_mode': 'bogus',
        'preferred_audio_lang': 'klingon',
        'subtitle_scale': 99.0,
      });
      expect(invalid.hwdecMode, 'auto');
      expect(invalid.preferredAudioLang, 'auto');
      expect(invalid.subtitleScale, 2.0);
    });
  });

  group('SettingsPage lightweight interactions', () {
    testWidgets(
        'triggers audio lang, subtitle scale, hwdec, music root and clear caches callbacks',
        (tester) async {
      tester.view.physicalSize = const Size(1440, 1200);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
      });

      final api = OpenListApiClient();
      addTearDown(api.dispose);

      String? pickedAudio;
      double? pickedScale;
      String? pickedHwdec;
      String? savedMusicRoot;
      var clearCacheCount = 0;

      await tester.pumpWidget(
        MaterialApp(
          theme: buildRwTheme(RwThemeTokens.dark),
          home: Scaffold(
            body: SettingsPage(
              isLightTheme: false,
              onToggleTheme: (_) {},
              onShowMiniProgressChanged: (_) {},
              onPreferredSubtitleLangChanged: (_) {},
              onPreferredAudioLangChanged: (v) => pickedAudio = v,
              onSubtitleScaleChanged: (v) => pickedScale = v,
              onHwdecModeChanged: (v) => pickedHwdec = v,
              onAutoPlayNextEpisodeChanged: (_) {},
              onMusicRootChanged: (v) async => savedMusicRoot = v,
              onClearCaches: () async => clearCacheCount++,
              connection: null,
              api: api,
              proxy: null,
              onConnectionChanged: (_) async {},
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // 切换音轨优先语言
      await tester.tap(
        find.byKey(const ValueKey<String>('settings-audio-lang-dropdown')),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.text('日文优先').last);
      await tester.pumpAndSettle();
      expect(pickedAudio, 'ja');

      // 切换字幕缩放
      await tester.tap(
        find.byKey(const ValueKey<String>('settings-subtitle-scale-dropdown')),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.text('大 (1.2x)').last);
      await tester.pumpAndSettle();
      expect(pickedScale, 1.2);

      // 切换硬件解码
      await tester.tap(
        find.byKey(const ValueKey<String>('settings-hwdec-dropdown')),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.text('仅软件解码').last);
      await tester.pumpAndSettle();
      expect(pickedHwdec, 'no');

      // 回车保存音乐库根目录
      final musicField =
          find.byKey(const ValueKey<String>('settings-music-root-field'));
      await tester.ensureVisible(musicField);
      await tester.enterText(musicField, '/Audio');
      await tester.testTextInput.receiveAction(TextInputAction.done);
      await tester.pumpAndSettle();
      expect(savedMusicRoot, '/Audio');

      // 清空缓存（不触发重置全部数据）
      final clearBtn =
          find.byKey(const ValueKey<String>('settings-clear-caches-button'));
      await tester.ensureVisible(clearBtn);
      await tester.tap(clearBtn);
      await tester.pumpAndSettle();
      expect(clearCacheCount, 1);
    });
  });
}
