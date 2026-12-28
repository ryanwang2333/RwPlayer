import 'dart:io';
import 'dart:ui';

import 'package:flutter/material.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:window_manager/window_manager.dart';

import 'core/network/proxy_bridge.dart';
import 'models/source_config.dart';
import 'ui/desktop/shell/desktop_shell.dart';
import 'ui/theme/rw_theme_tokens.dart';

/// RW Player Flutter 跨端入口（Windows / Android TV / Mobile）。
/// 启动本地 Rust 分片代理内核，根据运行平台路由至对应形态 UI，并在退出时清理代理端口。
Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  if (Platform.isWindows || Platform.isMacOS || Platform.isLinux) {
    await windowManager.ensureInitialized();
    const windowOptions = WindowOptions(
      size: Size(1280, 720),
      minimumSize: Size(960, 600),
      center: true,
      backgroundColor: Color(0xFF11131B),
      skipTaskbar: false,
      title: 'RwPlayer',
      titleBarStyle: TitleBarStyle.hidden,
      windowButtonVisibility: false,
    );
    windowManager.waitUntilReadyToShow(windowOptions, () async {
      await windowManager.show();
      await windowManager.focus();
    });
  }
  runApp(const RwPlayerApp());
}

class RwPlayerApp extends StatefulWidget {
  const RwPlayerApp({super.key});

  @override
  State<RwPlayerApp> createState() => _RwPlayerAppState();
}

class _RwPlayerAppState extends State<RwPlayerApp> {
  ProxyBridge? _proxy;
  String? _proxyError;
  late final AppLifecycleListener _lifecycleListener;
  final ValueNotifier<ThemeMode> _themeMode = ValueNotifier(ThemeMode.dark);
  late final ThemeData _lightTheme = buildRwTheme(RwThemeTokens.light);
  late final ThemeData _darkTheme = buildRwTheme(RwThemeTokens.dark);

  bool get _isDesktop =>
      Platform.isWindows || Platform.isMacOS || Platform.isLinux;

  @override
  void initState() {
    super.initState();
    _startProxy();
    _lifecycleListener = AppLifecycleListener(
      onExitRequested: () async {
        _proxy?.stop();
        return AppExitResponse.exit;
      },
      onDetach: () => _proxy?.stop(),
    );
  }

  void _startProxy() {
    try {
      final bridge = ProxyBridge();
      final config = _isDesktop
          ? ProxyRuntimeConfig.desktop()
          : ProxyRuntimeConfig.tv();
      bridge.start(config);
      _proxy = bridge;
    } catch (e) {
      _proxyError = e.toString();
    }
  }

  void _handleThemeModeChanged(ThemeMode mode) {
    if (_themeMode.value != mode) {
      _themeMode.value = mode;
    }
  }

  @override
  void dispose() {
    _lifecycleListener.dispose();
    _themeMode.dispose();
    _proxy?.stop();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return ValueListenableBuilder<ThemeMode>(
      valueListenable: _themeMode,
      builder: (context, mode, _) {
        return MaterialApp(
          title: 'RwPlayer',
          debugShowCheckedModeBanner: false,
          locale: const Locale('zh', 'CN'),
          supportedLocales: const [Locale('zh', 'CN')],
          localizationsDelegates: GlobalMaterialLocalizations.delegates,
          theme: _lightTheme,
          darkTheme: _darkTheme,
          themeMode: mode,
          themeAnimationDuration: const Duration(milliseconds: 180),
          home: _isDesktop
              ? DesktopShell(
                  proxy: _proxy,
                  proxyInitError: _proxyError,
                  onThemeModeChanged: _handleThemeModeChanged,
                )
              : _MobileOrTvPlaceholder(
                  proxy: _proxy,
                  proxyError: _proxyError,
                  onThemeModeChanged: _handleThemeModeChanged,
                ),
        );
      },
    );
  }
}

class _MobileOrTvPlaceholder extends StatelessWidget {
  final ProxyBridge? proxy;
  final String? proxyError;
  final ValueChanged<ThemeMode> onThemeModeChanged;

  const _MobileOrTvPlaceholder({
    this.proxy,
    this.proxyError,
    required this.onThemeModeChanged,
  });

  @override
  Widget build(BuildContext context) {
    return DesktopShell(
      proxy: proxy,
      proxyInitError: proxyError,
      onThemeModeChanged: onThemeModeChanged,
    );
  }
}
