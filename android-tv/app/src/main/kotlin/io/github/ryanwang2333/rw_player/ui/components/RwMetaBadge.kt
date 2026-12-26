package io.github.ryanwang2333.rw_player.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.RwTvRadii
import io.github.ryanwang2333.rw_player.ui.theme.tabularTextStyle

enum class RwBadgeTone {
    NEUTRAL,
    ACCENT,
    QUALITY,
    ONLINE,
    RATING,
    ONGOING,
    FILLING,
    HERO,
}

/**
 * 1:1 对齐 Windows 桌面端 `RwPillBadge` / `_PosterMicroBadge` / `_FrostedHeroPill` 胶囊规格：
 * 全站统一胶囊圆角（999.dp）、统一高度（22.dp）、水平内边距（9.dp）、1.dp 微透明描边与无衬线 `tnum` 数字。
 */
@Composable
fun RwMetaBadge(
    text: String,
    tone: RwBadgeTone = RwBadgeTone.NEUTRAL,
    modifier: Modifier = Modifier,
) {
    if (text.isBlank()) return
    val bg: Color
    val fg: Color
    val border: Color
    when (tone) {
        RwBadgeTone.NEUTRAL -> {
            bg = RwTvColors.PosterBadgeBg
            fg = RwTvColors.OnSurface
            border = RwTvColors.RimBorderStrong
        }
        RwBadgeTone.HERO -> {
            bg = RwTvColors.HeroPillBg
            fg = Color(0xFFE8EBF5)
            border = RwTvColors.HeroPillBorder
        }
        RwBadgeTone.ACCENT -> {
            bg = RwTvColors.Primary.copy(alpha = 0.16f)
            fg = RwTvColors.Primary
            border = RwTvColors.Primary.copy(alpha = 0.34f)
        }
        RwBadgeTone.QUALITY -> {
            bg = RwTvColors.PosterBadgeBg
            fg = RwTvColors.Primary
            border = RwTvColors.RimBorderStrong
        }
        RwBadgeTone.ONLINE -> {
            bg = RwTvColors.StatusOnline.copy(alpha = 0.16f)
            fg = RwTvColors.StatusOnlineLight
            border = RwTvColors.StatusOnline.copy(alpha = 0.38f)
        }
        RwBadgeTone.RATING -> {
            bg = RwTvColors.PosterBadgeBg
            fg = Color(0xFFE8EBF5)
            border = RwTvColors.RimBorderStrong
        }
        RwBadgeTone.ONGOING -> {
            bg = RwTvColors.OngoingBg
            fg = RwTvColors.OngoingFg
            border = RwTvColors.OngoingBorder
        }
        RwBadgeTone.FILLING -> {
            bg = RwTvColors.WarningBg
            fg = RwTvColors.WarningSoft
            border = RwTvColors.WarningBorder
        }
    }

    val shape = RoundedCornerShape(RwTvRadii.PILL.dp)
    Box(
        modifier = modifier
            .height(22.dp)
            .clip(shape)
            .background(bg)
            .border(width = 1.dp, color = border, shape = shape)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 11.sp,
            style = tabularTextStyle(FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
