package io.github.ryanwang2333.rw_player.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * 基于纯 Java `zxing:core` 的高对比度 QR 码视图（外带白边，确保电视屏幕上手机秒扫）。
 */
@Composable
fun RwQrCodeImage(
    content: String,
    modifier: Modifier = Modifier,
) {
    val matrix = remember(content) {
        runCatching {
            val hints = mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 1,
            )
            QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0, hints)
        }.getOrNull()
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .padding(12.dp),
    ) {
        if (matrix != null) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val w = matrix.width
                val h = matrix.height
                if (w > 0 && h > 0) {
                    val cellW = size.width / w.toFloat()
                    val cellH = size.height / h.toFloat()
                    for (y in 0 until h) {
                        for (x in 0 until w) {
                            if (matrix.get(x, y)) {
                                drawRect(
                                    color = Color(0xFF0C0E16),
                                    topLeft = Offset(x * cellW, y * cellH),
                                    size = Size(cellW + 0.5f, cellH + 0.5f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
