package io.github.ryanwang2333.rw_player.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke

/**
 * 纯 Compose Canvas/Path 矢量播放器图标集：
 * 零额外图标库依赖、零字体缺字风险，在大屏 4K TV 上锐利清晰。
 */
@Composable
fun PlayIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.28f, h * 0.16f)
            lineTo(w * 0.84f, h * 0.50f)
            lineTo(w * 0.28f, h * 0.84f)
            close()
        }
        drawPath(path = path, color = color)
    }
}

@Composable
fun PauseIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val barW = w * 0.22f
        val barH = h * 0.66f
        val top = h * 0.17f
        val radius = CornerRadius(w * 0.06f, w * 0.06f)
        drawRoundRect(color = color, topLeft = Offset(w * 0.21f, top), size = Size(barW, barH), cornerRadius = radius)
        drawRoundRect(color = color, topLeft = Offset(w * 0.57f, top), size = Size(barW, barH), cornerRadius = radius)
    }
}

@Composable
fun SkipPrevIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.18f, h * 0.20f),
            size = Size(w * 0.12f, h * 0.60f),
            cornerRadius = CornerRadius(w * 0.04f, w * 0.04f),
        )
        val path = Path().apply {
            moveTo(w * 0.80f, h * 0.20f)
            lineTo(w * 0.34f, h * 0.50f)
            lineTo(w * 0.80f, h * 0.80f)
            close()
        }
        drawPath(path = path, color = color)
    }
}

@Composable
fun SkipNextIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.20f, h * 0.20f)
            lineTo(w * 0.66f, h * 0.50f)
            lineTo(w * 0.20f, h * 0.80f)
            close()
        }
        drawPath(path = path, color = color)
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.70f, h * 0.20f),
            size = Size(w * 0.12f, h * 0.60f),
            cornerRadius = CornerRadius(w * 0.04f, w * 0.04f),
        )
    }
}

@Composable
fun AudioTrackIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path().apply {
            moveTo(w * 0.42f, h * 0.68f)
            lineTo(w * 0.42f, h * 0.24f)
            lineTo(w * 0.80f, h * 0.16f)
            lineTo(w * 0.80f, h * 0.60f)
        }
        drawPath(path = path, color = color, style = stroke)
        drawCircle(color = color, radius = w * 0.13f, center = Offset(w * 0.31f, h * 0.71f))
        drawCircle(color = color, radius = w * 0.13f, center = Offset(w * 0.69f, h * 0.63f))
    }
}

@Composable
fun SubtitlesIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeW = w * 0.085f
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.10f, h * 0.20f),
            size = Size(w * 0.80f, h * 0.60f),
            cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
            style = Stroke(width = strokeW),
        )
        drawLine(color = color, start = Offset(w * 0.24f, h * 0.46f), end = Offset(w * 0.56f, h * 0.46f), strokeWidth = strokeW, cap = StrokeCap.Round)
        drawLine(color = color, start = Offset(w * 0.65f, h * 0.46f), end = Offset(w * 0.76f, h * 0.46f), strokeWidth = strokeW, cap = StrokeCap.Round)
        drawLine(color = color, start = Offset(w * 0.24f, h * 0.64f), end = Offset(w * 0.44f, h * 0.64f), strokeWidth = strokeW, cap = StrokeCap.Round)
        drawLine(color = color, start = Offset(w * 0.53f, h * 0.64f), end = Offset(w * 0.76f, h * 0.64f), strokeWidth = strokeW, cap = StrokeCap.Round)
    }
}

@Composable
fun SpeedIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeW = w * 0.09f
        drawArc(
            color = color,
            startAngle = 150f,
            sweepAngle = 240f,
            useCenter = false,
            topLeft = Offset(w * 0.12f, h * 0.16f),
            size = Size(w * 0.76f, h * 0.76f),
            style = Stroke(width = strokeW, cap = StrokeCap.Round),
        )
        drawLine(
            color = color,
            start = Offset(w * 0.50f, h * 0.56f),
            end = Offset(w * 0.72f, h * 0.34f),
            strokeWidth = strokeW,
            cap = StrokeCap.Round,
        )
        drawCircle(color = color, radius = w * 0.07f, center = Offset(w * 0.50f, h * 0.56f))
    }
}

@Composable
fun StatsIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val barW = w * 0.14f
        val radius = CornerRadius(w * 0.04f, w * 0.04f)
        drawRoundRect(color = color, topLeft = Offset(w * 0.16f, h * 0.52f), size = Size(barW, h * 0.30f), cornerRadius = radius)
        drawRoundRect(color = color, topLeft = Offset(w * 0.43f, h * 0.22f), size = Size(barW, h * 0.60f), cornerRadius = radius)
        drawRoundRect(color = color, topLeft = Offset(w * 0.70f, h * 0.38f), size = Size(barW, h * 0.44f), cornerRadius = radius)
    }
}

@Composable
fun ExternalPlayerIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val boxPath = Path().apply {
            moveTo(w * 0.48f, h * 0.22f)
            lineTo(w * 0.20f, h * 0.22f)
            lineTo(w * 0.20f, h * 0.80f)
            lineTo(w * 0.78f, h * 0.80f)
            lineTo(w * 0.78f, h * 0.52f)
        }
        drawPath(path = boxPath, color = color, style = stroke)
        drawLine(color = color, start = Offset(w * 0.46f, h * 0.54f), end = Offset(w * 0.82f, h * 0.18f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
        val arrowHead = Path().apply {
            moveTo(w * 0.58f, h * 0.18f)
            lineTo(w * 0.82f, h * 0.18f)
            lineTo(w * 0.82f, h * 0.42f)
        }
        drawPath(path = arrowHead, color = color, style = stroke)
    }
}

@Composable
fun EpisodesIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.10f
        for (i in 0..2) {
            val y = h * (0.26f + i * 0.24f)
            drawCircle(color = color, radius = w * 0.06f, center = Offset(w * 0.20f, y))
            drawLine(
                color = color,
                start = Offset(w * 0.36f, y),
                end = Offset(w * 0.84f, y),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
fun AspectIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.12f, h * 0.22f),
            size = Size(w * 0.76f, h * 0.56f),
            cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
            style = stroke,
        )
        drawRoundRect(
            color = color.copy(alpha = 0.45f),
            topLeft = Offset(w * 0.28f, h * 0.35f),
            size = Size(w * 0.44f, h * 0.30f),
            cornerRadius = CornerRadius(w * 0.05f, w * 0.05f),
            style = Stroke(width = w * 0.06f),
        )
    }
}
