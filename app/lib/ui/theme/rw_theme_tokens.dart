import 'package:flutter/material.dart';

/// RW Player 全局圆角常量（对齐 Stitch v1 `rw_player_design_system.md`）。
abstract final class RwRadii {
  static const double sm = 6;
  static const double base = 10;
  static const double md = 12;
  static const double lg = 16; // 海报卡片、侧边栏面板
  static const double xl = 24; // 悬浮迷你音乐播放器
  static const double pill = 9999; // 胶囊按钮、筛选标签、搜索框、徽标
}

/// RW Player 全局间距常量。
abstract final class RwSpacing {
  static const double xs = 4;
  static const double sm = 8;
  static const double md = 16;
  static const double lg = 24;
  static const double xl = 32;
  static const double section = 40;
  static const double pageMargin = 32;
  static const double sidebarWidth = 220;
}

/// RW Player 统一字体栈（离线安全：优先 Inter / JetBrains Mono，自动回退本机清晰中文字体与等宽字体）。
abstract final class RwTypography {
  static const String sansFamily = 'Inter';
  static const List<String> sansFallback = [
    'Noto Sans SC',
    'Microsoft YaHei UI',
    'PingFang SC',
    'Microsoft YaHei',
    'Segoe UI',
    'sans-serif',
  ];

  static const String monoFamily = 'JetBrains Mono';
  static const List<String> monoFallback = [
    'Cascadia Mono',
    'Consolas',
    'Courier New',
    'monospace',
  ];

  static const List<FontFeature> tabular = [FontFeature.tabularFigures()];

  static TextStyle displayLg(Color color) => TextStyle(
        fontFamily: sansFamily,
        fontFamilyFallback: sansFallback,
        fontSize: 36,
        fontWeight: FontWeight.w700,
        height: 42 / 36,
        letterSpacing: -0.5,
        color: color,
      );

  static TextStyle headlineLg(Color color) => TextStyle(
        fontFamily: sansFamily,
        fontFamilyFallback: sansFallback,
        fontSize: 24,
        fontWeight: FontWeight.w600,
        height: 30 / 24,
        letterSpacing: -0.25,
        color: color,
      );

  static TextStyle headlineMd(Color color) => TextStyle(
        fontFamily: sansFamily,
        fontFamilyFallback: sansFallback,
        fontSize: 20,
        fontWeight: FontWeight.w600,
        height: 26 / 20,
        letterSpacing: -0.15,
        color: color,
      );

  static TextStyle titleMd(Color color) => TextStyle(
        fontFamily: sansFamily,
        fontFamilyFallback: sansFallback,
        fontSize: 16,
        fontWeight: FontWeight.w600,
        height: 22 / 16,
        color: color,
      );

  static TextStyle bodyMd(Color color, {FontWeight weight = FontWeight.w400}) =>
      TextStyle(
        fontFamily: sansFamily,
        fontFamilyFallback: sansFallback,
        fontSize: 14,
        fontWeight: weight,
        height: 22 / 14,
        color: color,
      );

  static TextStyle bodySm(Color color, {FontWeight weight = FontWeight.w400}) =>
      TextStyle(
        fontFamily: sansFamily,
        fontFamilyFallback: sansFallback,
        fontSize: 13,
        fontWeight: weight,
        height: 18 / 13,
        color: color,
      );

  static TextStyle labelLg(Color color, {FontWeight weight = FontWeight.w500}) =>
      TextStyle(
        fontFamily: sansFamily,
        fontFamilyFallback: sansFallback,
        fontSize: 14,
        fontWeight: weight,
        height: 20 / 14,
        color: color,
      );

  static TextStyle labelMd(Color color, {FontWeight weight = FontWeight.w500}) =>
      TextStyle(
        fontFamily: sansFamily,
        fontFamilyFallback: sansFallback,
        fontSize: 12,
        fontWeight: weight,
        height: 16 / 12,
        letterSpacing: 0.1,
        color: color,
      );

  static TextStyle monoSm(
    Color color, {
    double fontSize = 12,
    FontWeight weight = FontWeight.w500,
  }) =>
      TextStyle(
        fontFamily: monoFamily,
        fontFamilyFallback: monoFallback,
        fontSize: fontSize,
        fontWeight: weight,
        height: 16 / 12,
        fontFeatures: tabular,
        color: color,
      );
}

/// RW Player 双第一等主题 Design Tokens（ThemeExtension）。
/// - [Cinema Dark]：暗夜影院模式（`#11131B` / `#191B23` / `#1D1F27` / `#282A32`，主色 `#B4C5FF` / `#2563EB`）
/// - [Frosted Daylight]：日光磨砂模式（`#FAF8FF` / `#F3F3FE` / `#FFFFFF`，主色 `#004AC6` / `#2563EB`）
class RwThemeTokens extends ThemeExtension<RwThemeTokens> {
  final Brightness brightness;
  final Color statusOnline;
  final Color accent;
  final Color primary;
  final Color onPrimary;
  final Color primaryContainer;
  final Color onPrimaryContainer;
  final Color secondary;
  final Color tertiary;
  final Color error;

  final Color background;
  final Color surface;
  final Color surfaceContainerLowest;
  final Color surfaceContainerLow;
  final Color surfaceContainer;
  final Color surfaceContainerHigh;
  final Color surfaceContainerHighest;

  final Color onSurface;
  final Color onSurfaceVariant;
  final Color outline;
  final Color outlineVariant;
  final Color inverseSurface;
  final Color inverseOnSurface;

  /// 极淡半透明描边（用于磨砂面板与悬浮胶囊，替代 1px 实线硬分割线）。
  final Color rimBorder;
  final Color rimBorderStrong;
  final Color sidebarBg;
  final Color activeNavBg;
  final Color hoverFill;
  final Color glassFill;
  final List<BoxShadow> ambientShadow;
  final List<BoxShadow> cardShadow;

  const RwThemeTokens({
    required this.brightness,
    required this.statusOnline,
    required this.accent,
    required this.primary,
    required this.onPrimary,
    required this.primaryContainer,
    required this.onPrimaryContainer,
    required this.secondary,
    required this.tertiary,
    required this.error,
    required this.background,
    required this.surface,
    required this.surfaceContainerLowest,
    required this.surfaceContainerLow,
    required this.surfaceContainer,
    required this.surfaceContainerHigh,
    required this.surfaceContainerHighest,
    required this.onSurface,
    required this.onSurfaceVariant,
    required this.outline,
    required this.outlineVariant,
    required this.inverseSurface,
    required this.inverseOnSurface,
    required this.rimBorder,
    required this.rimBorderStrong,
    required this.sidebarBg,
    required this.activeNavBg,
    required this.hoverFill,
    required this.glassFill,
    required this.ambientShadow,
    required this.cardShadow,
  });

  bool get isDark => brightness == Brightness.dark;

  /// 暗夜影院主题（Cinema Dark）。
  static const RwThemeTokens dark = RwThemeTokens(
    brightness: Brightness.dark,
    statusOnline: Color(0xFF34D399),
    accent: Color(0xFF2563EB),
    primary: Color(0xFFB4C5FF),
    onPrimary: Color(0xFF002A78),
    primaryContainer: Color(0xFF2563EB),
    onPrimaryContainer: Color(0xFFEEEFFF),
    secondary: Color(0xFFB4C5FF),
    tertiary: Color(0xFFFFB596),
    error: Color(0xFFFFB4AB),
    background: Color(0xFF11131B),
    surface: Color(0xFF11131B),
    surfaceContainerLowest: Color(0xFF0C0E16),
    surfaceContainerLow: Color(0xFF191B23),
    surfaceContainer: Color(0xFF1D1F27),
    surfaceContainerHigh: Color(0xFF282A32),
    surfaceContainerHighest: Color(0xFF32343D),
    onSurface: Color(0xFFE1E2ED),
    onSurfaceVariant: Color(0xFFC3C6D7),
    outline: Color(0xFF8D90A0),
    outlineVariant: Color(0xFF434655),
    inverseSurface: Color(0xFFE1E2ED),
    inverseOnSurface: Color(0xFF2E3039),
    rimBorder: Color(0x1AFFFFFF), // rgba(255,255,255,0.10)
    rimBorderStrong: Color(0x2E434655),
    sidebarBg: Color(0xBF191B23), // surfaceContainerLow @ 75%
    activeNavBg: Color(0xD9282A32), // surfaceContainerHigh @ 85%
    hoverFill: Color(0x66282A32), // surfaceContainerHigh @ 40%
    glassFill: Color(0xBF282A32), // surfaceContainerHigh @ 75%
    ambientShadow: [
      BoxShadow(
        color: Color(0x73000000),
        blurRadius: 40,
        spreadRadius: -12,
        offset: Offset(0, 20),
      ),
    ],
    cardShadow: [
      BoxShadow(
        color: Color(0x66000000),
        blurRadius: 28,
        spreadRadius: -10,
        offset: Offset(0, 14),
      ),
    ],
  );

  /// 日光磨砂主题（Frosted Daylight）。
  static const RwThemeTokens light = RwThemeTokens(
    brightness: Brightness.light,
    statusOnline: Color(0xFF34D399),
    accent: Color(0xFF2563EB),
    primary: Color(0xFF004AC6),
    onPrimary: Color(0xFFFFFFFF),
    primaryContainer: Color(0xFF2563EB),
    onPrimaryContainer: Color(0xFFEEEFFF),
    secondary: Color(0xFF495C95),
    tertiary: Color(0xFF943700),
    error: Color(0xFFBA1A1A),
    background: Color(0xFFFAF8FF),
    surface: Color(0xFFFAF8FF),
    surfaceContainerLowest: Color(0xFFFFFFFF),
    surfaceContainerLow: Color(0xFFF3F3FE),
    surfaceContainer: Color(0xFFEDEDF9),
    surfaceContainerHigh: Color(0xFFE7E7F3),
    surfaceContainerHighest: Color(0xFFE1E2ED),
    onSurface: Color(0xFF191B23),
    onSurfaceVariant: Color(0xFF434655),
    outline: Color(0xFF737686),
    outlineVariant: Color(0xFFC3C6D7),
    inverseSurface: Color(0xFF2E3039),
    inverseOnSurface: Color(0xFFF0F0FB),
    rimBorder: Color(0x14191B23), // rgba(25,27,35,0.08)
    rimBorderStrong: Color(0x40C3C6D7),
    sidebarBg: Color(0xBFF3F3FE), // surfaceContainerLow @ 75%
    activeNavBg: Color(0xD9FFFFFF), // surfaceContainerLowest @ 85%
    hoverFill: Color(0x80E7E7F3), // surfaceContainerHigh @ 50%
    glassFill: Color(0xCCFFFFFF), // white @ 80%
    ambientShadow: [
      BoxShadow(
        color: Color(0x24191B23),
        blurRadius: 32,
        spreadRadius: -10,
        offset: Offset(0, 16),
      ),
    ],
    cardShadow: [
      BoxShadow(
        color: Color(0x1A191B23),
        blurRadius: 24,
        spreadRadius: -8,
        offset: Offset(0, 10),
      ),
    ],
  );

  @override
  RwThemeTokens copyWith({
    Brightness? brightness,
    Color? statusOnline,
    Color? accent,
    Color? primary,
    Color? onPrimary,
    Color? primaryContainer,
    Color? onPrimaryContainer,
    Color? secondary,
    Color? tertiary,
    Color? error,
    Color? background,
    Color? surface,
    Color? surfaceContainerLowest,
    Color? surfaceContainerLow,
    Color? surfaceContainer,
    Color? surfaceContainerHigh,
    Color? surfaceContainerHighest,
    Color? onSurface,
    Color? onSurfaceVariant,
    Color? outline,
    Color? outlineVariant,
    Color? inverseSurface,
    Color? inverseOnSurface,
    Color? rimBorder,
    Color? rimBorderStrong,
    Color? sidebarBg,
    Color? activeNavBg,
    Color? hoverFill,
    Color? glassFill,
    List<BoxShadow>? ambientShadow,
    List<BoxShadow>? cardShadow,
  }) {
    return RwThemeTokens(
      brightness: brightness ?? this.brightness,
      statusOnline: statusOnline ?? this.statusOnline,
      accent: accent ?? this.accent,
      primary: primary ?? this.primary,
      onPrimary: onPrimary ?? this.onPrimary,
      primaryContainer: primaryContainer ?? this.primaryContainer,
      onPrimaryContainer: onPrimaryContainer ?? this.onPrimaryContainer,
      secondary: secondary ?? this.secondary,
      tertiary: tertiary ?? this.tertiary,
      error: error ?? this.error,
      background: background ?? this.background,
      surface: surface ?? this.surface,
      surfaceContainerLowest:
          surfaceContainerLowest ?? this.surfaceContainerLowest,
      surfaceContainerLow: surfaceContainerLow ?? this.surfaceContainerLow,
      surfaceContainer: surfaceContainer ?? this.surfaceContainer,
      surfaceContainerHigh: surfaceContainerHigh ?? this.surfaceContainerHigh,
      surfaceContainerHighest:
          surfaceContainerHighest ?? this.surfaceContainerHighest,
      onSurface: onSurface ?? this.onSurface,
      onSurfaceVariant: onSurfaceVariant ?? this.onSurfaceVariant,
      outline: outline ?? this.outline,
      outlineVariant: outlineVariant ?? this.outlineVariant,
      inverseSurface: inverseSurface ?? this.inverseSurface,
      inverseOnSurface: inverseOnSurface ?? this.inverseOnSurface,
      rimBorder: rimBorder ?? this.rimBorder,
      rimBorderStrong: rimBorderStrong ?? this.rimBorderStrong,
      sidebarBg: sidebarBg ?? this.sidebarBg,
      activeNavBg: activeNavBg ?? this.activeNavBg,
      hoverFill: hoverFill ?? this.hoverFill,
      glassFill: glassFill ?? this.glassFill,
      ambientShadow: ambientShadow ?? this.ambientShadow,
      cardShadow: cardShadow ?? this.cardShadow,
    );
  }

  @override
  RwThemeTokens lerp(ThemeExtension<RwThemeTokens>? other, double t) {
    if (other is! RwThemeTokens) return this;
    return RwThemeTokens(
      brightness: t < 0.5 ? brightness : other.brightness,
      statusOnline: Color.lerp(statusOnline, other.statusOnline, t)!,
      accent: Color.lerp(accent, other.accent, t)!,
      primary: Color.lerp(primary, other.primary, t)!,
      onPrimary: Color.lerp(onPrimary, other.onPrimary, t)!,
      primaryContainer: Color.lerp(primaryContainer, other.primaryContainer, t)!,
      onPrimaryContainer:
          Color.lerp(onPrimaryContainer, other.onPrimaryContainer, t)!,
      secondary: Color.lerp(secondary, other.secondary, t)!,
      tertiary: Color.lerp(tertiary, other.tertiary, t)!,
      error: Color.lerp(error, other.error, t)!,
      background: Color.lerp(background, other.background, t)!,
      surface: Color.lerp(surface, other.surface, t)!,
      surfaceContainerLowest:
          Color.lerp(surfaceContainerLowest, other.surfaceContainerLowest, t)!,
      surfaceContainerLow:
          Color.lerp(surfaceContainerLow, other.surfaceContainerLow, t)!,
      surfaceContainer: Color.lerp(surfaceContainer, other.surfaceContainer, t)!,
      surfaceContainerHigh:
          Color.lerp(surfaceContainerHigh, other.surfaceContainerHigh, t)!,
      surfaceContainerHighest: Color.lerp(
          surfaceContainerHighest, other.surfaceContainerHighest, t)!,
      onSurface: Color.lerp(onSurface, other.onSurface, t)!,
      onSurfaceVariant: Color.lerp(onSurfaceVariant, other.onSurfaceVariant, t)!,
      outline: Color.lerp(outline, other.outline, t)!,
      outlineVariant: Color.lerp(outlineVariant, other.outlineVariant, t)!,
      inverseSurface: Color.lerp(inverseSurface, other.inverseSurface, t)!,
      inverseOnSurface: Color.lerp(inverseOnSurface, other.inverseOnSurface, t)!,
      rimBorder: Color.lerp(rimBorder, other.rimBorder, t)!,
      rimBorderStrong: Color.lerp(rimBorderStrong, other.rimBorderStrong, t)!,
      sidebarBg: Color.lerp(sidebarBg, other.sidebarBg, t)!,
      activeNavBg: Color.lerp(activeNavBg, other.activeNavBg, t)!,
      hoverFill: Color.lerp(hoverFill, other.hoverFill, t)!,
      glassFill: Color.lerp(glassFill, other.glassFill, t)!,
      ambientShadow: t < 0.5 ? ambientShadow : other.ambientShadow,
      cardShadow: t < 0.5 ? cardShadow : other.cardShadow,
    );
  }
}

/// 便捷读取当前 BuildContext 的 [RwThemeTokens]。
extension RwThemeContextExt on BuildContext {
  RwThemeTokens get rwTokens =>
      Theme.of(this).extension<RwThemeTokens>() ?? RwThemeTokens.dark;
}

/// 由 [RwThemeTokens] 构建完整的 Material 3 [ThemeData]（全局禁用硬分割线）。
ThemeData buildRwTheme(RwThemeTokens tokens) {
  final scheme = ColorScheme(
    brightness: tokens.brightness,
    primary: tokens.primary,
    onPrimary: tokens.onPrimary,
    primaryContainer: tokens.primaryContainer,
    onPrimaryContainer: tokens.onPrimaryContainer,
    secondary: tokens.secondary,
    onSecondary: tokens.onPrimary,
    tertiary: tokens.tertiary,
    onTertiary: tokens.onPrimary,
    error: tokens.error,
    onError: tokens.isDark ? const Color(0xFF690005) : Colors.white,
    surface: tokens.surface,
    onSurface: tokens.onSurface,
    surfaceContainerLowest: tokens.surfaceContainerLowest,
    surfaceContainerLow: tokens.surfaceContainerLow,
    surfaceContainer: tokens.surfaceContainer,
    surfaceContainerHigh: tokens.surfaceContainerHigh,
    surfaceContainerHighest: tokens.surfaceContainerHighest,
    onSurfaceVariant: tokens.onSurfaceVariant,
    outline: tokens.outline,
    outlineVariant: tokens.outlineVariant,
    inverseSurface: tokens.inverseSurface,
    onInverseSurface: tokens.inverseOnSurface,
  );

  return ThemeData(
    useMaterial3: true,
    brightness: tokens.brightness,
    colorScheme: scheme,
    scaffoldBackgroundColor: tokens.background,
    dividerColor: Colors.transparent,
    fontFamily: RwTypography.sansFamily,
    fontFamilyFallback: RwTypography.sansFallback,
    extensions: [tokens],
    dialogTheme: DialogThemeData(
      backgroundColor: tokens.surfaceContainerLow,
      surfaceTintColor: Colors.transparent,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(RwRadii.lg),
        side: BorderSide(color: tokens.rimBorder),
      ),
      titleTextStyle: RwTypography.headlineMd(tokens.onSurface),
    ),
    cardTheme: CardThemeData(
      color: tokens.surfaceContainerLow,
      surfaceTintColor: Colors.transparent,
      elevation: 0,
      margin: EdgeInsets.zero,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(RwRadii.lg),
        side: BorderSide(color: tokens.rimBorder),
      ),
    ),
    snackBarTheme: SnackBarThemeData(
      behavior: SnackBarBehavior.floating,
      backgroundColor: tokens.surfaceContainerHigh,
      contentTextStyle: RwTypography.bodySm(tokens.onSurface),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(RwRadii.md),
        side: BorderSide(color: tokens.rimBorder),
      ),
    ),
    inputDecorationTheme: InputDecorationTheme(
      filled: true,
      fillColor: tokens.isDark
          ? tokens.surfaceContainerHigh.withValues(alpha: 0.6)
          : tokens.surfaceContainerLowest.withValues(alpha: 0.9),
      border: OutlineInputBorder(
        borderRadius: BorderRadius.circular(RwRadii.md),
        borderSide: BorderSide(color: tokens.rimBorderStrong),
      ),
      enabledBorder: OutlineInputBorder(
        borderRadius: BorderRadius.circular(RwRadii.md),
        borderSide: BorderSide(color: tokens.rimBorderStrong),
      ),
      focusedBorder: OutlineInputBorder(
        borderRadius: BorderRadius.circular(RwRadii.md),
        borderSide: BorderSide(color: tokens.accent.withValues(alpha: 0.7), width: 1.5),
      ),
      contentPadding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
      labelStyle: RwTypography.bodySm(tokens.onSurfaceVariant),
      hintStyle: RwTypography.bodySm(tokens.onSurfaceVariant.withValues(alpha: 0.6)),
    ),
    popupMenuTheme: PopupMenuThemeData(
      color: tokens.surfaceContainerHigh,
      surfaceTintColor: Colors.transparent,
      elevation: 8,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(RwRadii.md),
        side: BorderSide(color: tokens.rimBorder),
      ),
      textStyle: RwTypography.bodySm(tokens.onSurface),
    ),
    tooltipTheme: TooltipThemeData(
      decoration: BoxDecoration(
        color: tokens.inverseSurface,
        borderRadius: BorderRadius.circular(RwRadii.sm),
      ),
      textStyle: RwTypography.labelMd(tokens.inverseOnSurface),
    ),
    scrollbarTheme: ScrollbarThemeData(
      thumbColor: WidgetStateProperty.all(
        tokens.outlineVariant.withValues(alpha: tokens.isDark ? 0.45 : 0.6),
      ),
      radius: const Radius.circular(RwRadii.pill),
      thickness: WidgetStateProperty.all(6),
    ),
    filledButtonTheme: FilledButtonThemeData(
      style: FilledButton.styleFrom(
        backgroundColor: tokens.primaryContainer,
        foregroundColor: tokens.onPrimaryContainer,
        elevation: 0,
        shape: const StadiumBorder(),
        textStyle: RwTypography.labelLg(tokens.onPrimaryContainer),
        padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 11),
      ),
    ),
    outlinedButtonTheme: OutlinedButtonThemeData(
      style: OutlinedButton.styleFrom(
        foregroundColor: tokens.onSurface,
        side: BorderSide(color: tokens.rimBorderStrong),
        shape: const StadiumBorder(),
        textStyle: RwTypography.labelLg(tokens.onSurface),
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 11),
      ),
    ),
    textButtonTheme: TextButtonThemeData(
      style: TextButton.styleFrom(
        foregroundColor: tokens.primary,
        shape: const StadiumBorder(),
        textStyle: RwTypography.labelLg(tokens.primary),
      ),
    ),
  );
}
