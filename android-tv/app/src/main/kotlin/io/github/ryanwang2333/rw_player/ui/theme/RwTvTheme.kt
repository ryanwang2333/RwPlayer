package io.github.ryanwang2333.rw_player.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

/**
 * 1:1 对齐 Windows 桌面端 `app/lib/ui/theme/rw_theme_tokens.dart` 的 Cinema Dark 暗黑影院色阶。
 * 深炭黑阶梯表面（杜绝灰蒙蒙或旧版青蓝底）、克制高对比文字层级与微透明描边。
 */
object RwTvColors {
    val Background = Color(0xFF11131B)
    val CinemaStageBg = Color(0xFF12141E) // 桌面端 Hero / 详情头图专用深色影院舞台底色
    val SurfaceLowest = Color(0xFF0C0E16)
    val SurfaceLow = Color(0xFF191B23)
    val Surface = Color(0xFF1D1F27)
    val SurfaceHigh = Color(0xFF282A32)
    val SurfaceHighest = Color(0xFF32343D)

    val SidebarBg = Color(0xBF191B23) // 桌面端 surfaceContainerLow @ 75%
    val SidebarExpandedBg = Color(0xF2191B23)
    val ActiveNavBg = Color(0xD9282A32) // 桌面端 surfaceContainerHigh @ 85%
    val HoverFill = Color(0x66282A32)

    val Primary = Color(0xFFB4C5FF)
    val OnPrimary = Color(0xFF002A78)
    val Accent = Color(0xFF2563EB)
    val OnAccent = Color(0xFFEEEFFF)
    val StatusOnline = Color(0xFF34D399)
    val StatusOnlineLight = Color(0xFF6EE7B7)
    val Tertiary = Color(0xFFFFB596)
    val WarningSoft = Color(0xFFF0CB8A)
    val WarningBg = Color(0xC2241C11)
    val WarningBorder = Color(0x66E6B86A)
    val OngoingBg = Color(0xC2131E33)
    val OngoingBorder = Color(0x66B4C5FF)
    val OngoingFg = Color(0xFFC5D2FF)
    val Error = Color(0xFFFFB4AB)
    val ErrorStrong = Color(0xFFF87171)

    val OnSurface = Color(0xFFE1E2ED)
    val OnSurfaceVariant = Color(0xFFC3C6D7)
    val TextMuted = Color(0xFF8D90A0)
    val HeroSubtitle = Color(0xFFD6DAE8)
    val HeroMeta = Color(0xFFBDC4DA)

    val InverseSurface = Color(0xFFE1E2ED)
    val InverseOnSurface = Color(0xFF2E3039)

    val RimBorder = Color(0x1AFFFFFF) // rgba(255,255,255,0.10)
    val RimBorderStrong = Color(0x2EFFFFFF) // rgba(255,255,255,0.18)
    val OutlineVariant = Color(0xFF434655)
    val CardFocusedBorder = Color(0xFFE1E2ED)

    val HeroPillBg = Color(0x991A1E2D)
    val HeroPillBorder = Color(0x2EFFFFFF)
    val PosterBadgeBg = Color(0xB80C0E16)
}

/**
 * 1:1 对齐桌面端 `RwRadii` 圆角常量。
 */
object RwTvRadii {
    const val SM = 6
    const val BASE = 10
    const val MD = 12
    const val LG = 16
    const val HERO = 20
    const val PILL = 999
}

/**
 * 全站统一无衬线等宽数字样式（禁止回退到发虚稀疏的 Monospace 字体）。
 */
fun tabularTextStyle(
    fontWeight: FontWeight = FontWeight.Medium,
): TextStyle = TextStyle(
    fontFeatureSettings = "tnum",
    fontWeight = fontWeight,
)

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RwPlayerCinemaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = RwTvColors.Primary,
            onPrimary = RwTvColors.OnPrimary,
            primaryContainer = RwTvColors.Accent,
            onPrimaryContainer = RwTvColors.OnAccent,
            secondary = RwTvColors.Primary,
            tertiary = RwTvColors.Tertiary,
            background = RwTvColors.Background,
            surface = RwTvColors.SurfaceLow,
            onBackground = RwTvColors.OnSurface,
            onSurface = RwTvColors.OnSurface,
            onSurfaceVariant = RwTvColors.OnSurfaceVariant,
            error = RwTvColors.Error,
        ),
        content = content,
    )
}
