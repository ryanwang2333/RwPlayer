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
 * 深炭黑阶梯表面（杜绝灰蒙蒙或高饱和渐变蓝底）、克制高对比文字层级与微透明描边。
 */
object RwTvColors {
    val Background = Color(0xFF11131B)
    val SurfaceLowest = Color(0xFF0C0E16)
    val SurfaceLow = Color(0xFF191B23)
    val Surface = Color(0xFF1D1F27)
    val SurfaceHigh = Color(0xFF282A32)
    val SurfaceHighest = Color(0xFF32343D)

    val SidebarBg = Color(0xEB151720)
    val ActiveNavBg = Color(0xFF282A32)

    val Primary = Color(0xFFB4C5FF)
    val OnPrimary = Color(0xFF002A78)
    val Accent = Color(0xFF2563EB)
    val OnAccent = Color(0xFFEEEFFF)
    val StatusOnline = Color(0xFF34D399)
    val StatusOnlineLight = Color(0xFF6EE7B7)
    val Tertiary = Color(0xFFFFB596)
    val Error = Color(0xFFFFB4AB)
    val ErrorStrong = Color(0xFFF87171)

    val OnSurface = Color(0xFFE1E2ED)
    val OnSurfaceVariant = Color(0xFFC3C6D7)
    val TextMuted = Color(0xFF8D90A0)

    val RimBorder = Color(0x1AFFFFFF) // rgba(255,255,255,0.10)
    val RimBorderStrong = Color(0x33FFFFFF) // rgba(255,255,255,0.20)
    val CardFocusedBorder = Color(0xFFE1E2ED)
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
