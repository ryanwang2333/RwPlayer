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
import io.github.ryanwang2333.rw_player.ui.theme.tabularTextStyle

enum class RwBadgeTone {
    NEUTRAL,
    ACCENT,
    QUALITY,
    ONLINE,
    RATING,
}

/**
 * 全站统一规格元数据胶囊（年份 / 评分 / 4K / HDR / 剧集连载状态 / 音频格式）。
 * 严格统一高度（22.dp）、水平内边距（8.dp）、圆角（6.dp）、1.dp 细边框与无衬线 tnum 数字。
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
            bg = Color(0x99191B23)
            fg = RwTvColors.OnSurface
            border = RwTvColors.RimBorderStrong
        }
        RwBadgeTone.ACCENT -> {
            bg = RwTvColors.Accent.copy(alpha = 0.24f)
            fg = RwTvColors.Primary
            border = RwTvColors.Primary.copy(alpha = 0.45f)
        }
        RwBadgeTone.QUALITY -> {
            bg = Color(0xB80C0E16)
            fg = RwTvColors.Primary
            border = RwTvColors.Primary.copy(alpha = 0.35f)
        }
        RwBadgeTone.ONLINE -> {
            bg = RwTvColors.StatusOnline.copy(alpha = 0.16f)
            fg = RwTvColors.StatusOnlineLight
            border = RwTvColors.StatusOnline.copy(alpha = 0.42f)
        }
        RwBadgeTone.RATING -> {
            bg = Color(0x33FBBF24)
            fg = Color(0xFFFCD34D)
            border = Color(0x66FBBF24)
        }
    }

    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .height(22.dp)
            .clip(shape)
            .background(bg)
            .border(width = 1.dp, color = border, shape = shape)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 11.sp,
            style = tabularTextStyle(FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
