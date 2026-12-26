import 'dart:ui';

import 'package:flutter/material.dart';

import 'rw_theme_tokens.dart';

/// 通用磨砂玻璃容器组件（BackdropFilter + 半透明层级色 + 极淡描边，严禁硬 1px 实线分割）。
class RwGlassContainer extends StatelessWidget {
  final Widget child;
  final double borderRadius;
  final double blurSigma;
  final Color? color;
  final Color? borderColor;
  final Border? border;
  final EdgeInsetsGeometry? padding;
  final List<BoxShadow>? boxShadow;

  const RwGlassContainer({
    super.key,
    required this.child,
    this.borderRadius = RwRadii.lg,
    this.blurSigma = 24,
    this.color,
    this.borderColor,
    this.border,
    this.padding,
    this.boxShadow,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final radius = BorderRadius.circular(borderRadius);
    final inner = Container(
      padding: padding,
      decoration: BoxDecoration(
        color: color ?? t.glassFill,
        borderRadius: radius,
        border: border ?? Border.all(color: borderColor ?? t.rimBorder),
      ),
      child: child,
    );

    return DecoratedBox(
      decoration: BoxDecoration(
        borderRadius: radius,
        boxShadow: boxShadow,
      ),
      child: ClipRRect(
        borderRadius: radius,
        child: blurSigma > 0
            ? BackdropFilter(
                filter: ImageFilter.blur(sigmaX: blurSigma, sigmaY: blurSigma),
                child: inner,
              )
            : inner,
      ),
    );
  }
}

/// 状态指示圆点（在线状态严格使用 `#34D399`）。
class RwStatusDot extends StatelessWidget {
  final bool online;
  final double size;

  const RwStatusDot({
    super.key,
    required this.online,
    this.size = 8,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final dotColor = online ? t.statusOnline : t.error;
    return Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        shape: BoxShape.circle,
        color: dotColor,
        boxShadow: online
            ? [
                BoxShadow(
                  color: dotColor.withValues(alpha: 0.45),
                  blurRadius: 6,
                ),
              ]
            : null,
      ),
    );
  }
}

/// 等宽胶囊标签（画质徽标、状态胶囊、版本号等）。
class RwPillBadge extends StatelessWidget {
  final String label;
  final Color? backgroundColor;
  final Color? foregroundColor;
  final Color? borderColor;
  final Widget? leading;
  final bool isMono;
  final double fontSize;
  final EdgeInsetsGeometry padding;

  const RwPillBadge({
    super.key,
    required this.label,
    this.backgroundColor,
    this.foregroundColor,
    this.borderColor,
    this.leading,
    this.isMono = true,
    this.fontSize = 11,
    this.padding = const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final fg = foregroundColor ?? t.onSurfaceVariant;
    final bg = backgroundColor ??
        t.surfaceContainerHigh.withValues(alpha: t.isDark ? 0.72 : 0.85);
    return Container(
      padding: padding,
      decoration: BoxDecoration(
        color: bg,
        borderRadius: BorderRadius.circular(RwRadii.pill),
        border: Border.all(color: borderColor ?? t.rimBorder),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          if (leading != null) ...[
            leading!,
            const SizedBox(width: 6),
          ],
          Text(
            label,
            style: isMono
                ? RwTypography.monoSm(fg, fontSize: fontSize)
                : RwTypography.labelMd(fg).copyWith(fontSize: fontSize),
          ),
        ],
      ),
    );
  }
}

/// 筛选胶囊按钮（对齐 Stitch 历史/收藏页的 `inverseSurface` 选中态）。
class RwFilterPill extends StatelessWidget {
  final String label;
  final bool selected;
  final VoidCallback onTap;

  const RwFilterPill({
    super.key,
    required this.label,
    required this.selected,
    required this.onTap,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    return Material(
      color: Colors.transparent,
      child: InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(RwRadii.pill),
        hoverColor: selected ? null : t.hoverFill,
        child: AnimatedContainer(
          duration: const Duration(milliseconds: 150),
          curve: Curves.easeOut,
          constraints: const BoxConstraints(minHeight: 32),
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 6),
          decoration: BoxDecoration(
            color: selected
                ? t.inverseSurface
                : t.isDark
                    ? t.surfaceContainerHigh.withValues(alpha: 0.6)
                    : t.surfaceContainerLow,
            borderRadius: BorderRadius.circular(RwRadii.pill),
            border: selected ? null : Border.all(color: t.rimBorder),
          ),
          child: Text(
            label,
            style: RwTypography.labelMd(
              selected ? t.inverseOnSurface : t.onSurfaceVariant,
            ),
          ),
        ),
      ),
    );
  }
}

/// 统一的极简空态/引导卡片（用于电影/剧集/动漫/音乐占位页以及无记录状态）。
class RwEmptyState extends StatelessWidget {
  final IconData icon;
  final String title;
  final String subtitle;
  final String? badgeText;
  final Widget? primaryAction;
  final Widget? secondaryAction;

  const RwEmptyState({
    super.key,
    required this.icon,
    required this.title,
    required this.subtitle,
    this.badgeText,
    this.primaryAction,
    this.secondaryAction,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    return Center(
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 460),
        child: SingleChildScrollView(
          child: Container(
            padding: const EdgeInsets.symmetric(horizontal: 32, vertical: 28),
            decoration: BoxDecoration(
              color: t.surfaceContainerLow.withValues(alpha: t.isDark ? 0.72 : 0.9),
              borderRadius: BorderRadius.circular(RwRadii.lg),
              border: Border.all(color: t.rimBorder),
              boxShadow: t.cardShadow,
            ),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Container(
                  width: 56,
                  height: 56,
                  decoration: BoxDecoration(
                    color: t.primary.withValues(alpha: t.isDark ? 0.14 : 0.1),
                    borderRadius: BorderRadius.circular(RwRadii.lg),
                  ),
                  child: Icon(icon, size: 28, color: t.primary),
                ),
                if (badgeText != null) ...[
                  const SizedBox(height: 14),
                  RwPillBadge(
                    label: badgeText!,
                    foregroundColor: t.primary,
                    backgroundColor: t.primary.withValues(alpha: 0.12),
                    borderColor: t.primary.withValues(alpha: 0.22),
                    isMono: false,
                  ),
                ],
                const SizedBox(height: 14),
                Text(
                  title,
                  textAlign: TextAlign.center,
                  style: RwTypography.headlineMd(t.onSurface),
                ),
                const SizedBox(height: 8),
                Text(
                  subtitle,
                  textAlign: TextAlign.center,
                  style: RwTypography.bodySm(t.onSurfaceVariant),
                ),
                if (primaryAction != null || secondaryAction != null) ...[
                  const SizedBox(height: 20),
                  Wrap(
                    spacing: 12,
                    runSpacing: 8,
                    alignment: WrapAlignment.center,
                    children: [
                      if (primaryAction != null) primaryAction!,
                      if (secondaryAction != null) secondaryAction!,
                    ],
                  ),
                ],
              ],
            ),
          ),
        ),
      ),
    );
  }
}
