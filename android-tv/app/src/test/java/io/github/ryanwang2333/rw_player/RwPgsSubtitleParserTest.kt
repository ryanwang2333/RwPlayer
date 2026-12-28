package io.github.ryanwang2333.rw_player

import io.github.ryanwang2333.rw_player.player.PgsDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class RwPgsSubtitleParserTest {
    private data class CompObjSpec(
        val objectId: Int,
        val windowId: Int,
        val x: Int,
        val y: Int,
        val cropX: Int? = null,
        val cropY: Int? = null,
        val cropW: Int? = null,
        val cropH: Int? = null,
    )

    private data class PaletteEntrySpec(
        val id: Int,
        val y: Int,
        val cr: Int,
        val cb: Int,
        val alpha: Int,
    )

    private fun segment(type: Int, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(type and 0xFF)
        out.write((payload.size ushr 8) and 0xFF)
        out.write(payload.size and 0xFF)
        out.write(payload)
        return out.toByteArray()
    }

    private fun writeU16(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeU24(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun pcsSegment(
        planeW: Int,
        planeH: Int,
        compositionNumber: Int,
        compositionState: Int,
        paletteUpdateFlag: Int,
        paletteId: Int,
        objects: List<CompObjSpec>,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        writeU16(out, planeW)
        writeU16(out, planeH)
        out.write(0x10) // frameRate
        writeU16(out, compositionNumber)
        out.write(compositionState and 0xFF)
        out.write(paletteUpdateFlag and 0xFF)
        out.write(paletteId and 0xFF)
        out.write(objects.size and 0xFF)
        for (obj in objects) {
            writeU16(out, obj.objectId)
            out.write(obj.windowId and 0xFF)
            val cropped = obj.cropX != null && obj.cropY != null && obj.cropW != null && obj.cropH != null
            out.write(if (cropped) 0x80 else 0x00)
            writeU16(out, obj.x)
            writeU16(out, obj.y)
            if (cropped) {
                writeU16(out, obj.cropX)
                writeU16(out, obj.cropY)
                writeU16(out, obj.cropW)
                writeU16(out, obj.cropH)
            }
        }
        return segment(PgsDecoder.SEGMENT_PCS, out.toByteArray())
    }

    private fun wdsSegment(windows: List<IntArray>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(windows.size and 0xFF)
        for (w in windows) {
            out.write(w[0] and 0xFF) // id
            writeU16(out, w[1]) // x
            writeU16(out, w[2]) // y
            writeU16(out, w[3]) // width
            writeU16(out, w[4]) // height
        }
        return segment(PgsDecoder.SEGMENT_WDS, out.toByteArray())
    }

    private fun pdsSegment(paletteId: Int, version: Int, entries: List<PaletteEntrySpec>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(paletteId and 0xFF)
        out.write(version and 0xFF)
        for (e in entries) {
            out.write(e.id and 0xFF)
            out.write(e.y and 0xFF)
            out.write(e.cr and 0xFF)
            out.write(e.cb and 0xFF)
            out.write(e.alpha and 0xFF)
        }
        return segment(PgsDecoder.SEGMENT_PDS, out.toByteArray())
    }

    private fun odsFirstOrComplete(
        objectId: Int,
        version: Int,
        seqFlag: Int,
        totalRleLength: Int,
        width: Int,
        height: Int,
        rleChunk: ByteArray,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        writeU16(out, objectId)
        out.write(version and 0xFF)
        out.write(seqFlag and 0xFF)
        writeU24(out, totalRleLength + 4) // includes width(2) + height(2)
        writeU16(out, width)
        writeU16(out, height)
        out.write(rleChunk)
        return segment(PgsDecoder.SEGMENT_ODS, out.toByteArray())
    }

    private fun odsContinuation(
        objectId: Int,
        version: Int,
        seqFlag: Int,
        rleChunk: ByteArray,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        writeU16(out, objectId)
        out.write(version and 0xFF)
        out.write(seqFlag and 0xFF)
        out.write(rleChunk)
        return segment(PgsDecoder.SEGMENT_ODS, out.toByteArray())
    }

    private fun endSegment(): ByteArray = segment(PgsDecoder.SEGMENT_END, ByteArray(0))

    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (p in parts) out.write(p)
        return out.toByteArray()
    }

    /** 构造简单实心 RLE（每行 `colorIndex` 连续 `width` 次 + EOL `00 00`）。 */
    private fun solidRle(width: Int, height: Int, colorIndex: Int): ByteArray {
        val out = ByteArrayOutputStream()
        for (r in 0 until height) {
            if (width <= 63) {
                out.write(0x00)
                out.write(0x80 or width)
                out.write(colorIndex and 0xFF)
            } else {
                out.write(0x00)
                out.write(0xC0 or ((width ushr 8) and 0x3F))
                out.write(width and 0xFF)
                out.write(colorIndex and 0xFF)
            }
            out.write(0x00)
            out.write(0x00)
        }
        return out.toByteArray()
    }

    @Test
    fun singleDisplaySetWithTwoObjectsRetainsBothPositionsAndColors() {
        val decoder = PgsDecoder()
        val rleTop = solidRle(width = 4, height = 2, colorIndex = 1)
        val rleBottom = solidRle(width = 6, height = 2, colorIndex = 2)

        val packet = concat(
            pcsSegment(
                planeW = 1920,
                planeH = 1080,
                compositionNumber = 1,
                compositionState = 0x80, // Epoch Start
                paletteUpdateFlag = 0x00,
                paletteId = 0,
                objects = listOf(
                    CompObjSpec(objectId = 1, windowId = 0, x = 200, y = 80),
                    CompObjSpec(objectId = 2, windowId = 1, x = 300, y = 920),
                ),
            ),
            wdsSegment(
                listOf(
                    intArrayOf(0, 180, 60, 100, 60),
                    intArrayOf(1, 280, 900, 100, 60),
                ),
            ),
            pdsSegment(
                paletteId = 0,
                version = 0,
                entries = listOf(
                    PaletteEntrySpec(id = 0, y = 16, cr = 128, cb = 128, alpha = 0),
                    PaletteEntrySpec(id = 1, y = 235, cr = 128, cb = 128, alpha = 255), // White
                    PaletteEntrySpec(id = 2, y = 210, cr = 146, cb = 16, alpha = 255), // Yellow-ish
                ),
            ),
            odsFirstOrComplete(1, 0, 0xC0, rleTop.size, 4, 2, rleTop),
            odsFirstOrComplete(2, 0, 0xC0, rleBottom.size, 6, 2, rleBottom),
            endSegment(),
        )

        val frames = decoder.parsePacket(packet)
        assertEquals(1, frames.size)
        val frame = frames[0]
        assertEquals(2, frame.objects.size)

        val topObj = frame.objects[0]
        assertEquals(1, topObj.objectId)
        assertEquals(200, topObj.x)
        assertEquals(80, topObj.y)
        assertEquals(4, topObj.width)
        assertEquals(2, topObj.height)
        assertEquals(0xFFFFFFFF.toInt(), topObj.argbPixels[0])

        val bottomObj = frame.objects[1]
        assertEquals(2, bottomObj.objectId)
        assertEquals(300, bottomObj.x)
        assertEquals(920, bottomObj.y)
        assertEquals(6, bottomObj.width)
        assertEquals(2, bottomObj.height)
        val expectedYellow = PgsDecoder.ycbcrToArgb(210, 146, 16, 255, useBt709 = true)
        assertEquals(expectedYellow, bottomObj.argbPixels[0])
        assertEquals(expectedYellow, bottomObj.argbPixels.last())
    }

    @Test
    fun fragmentedOdsReassemblesAcrossFirstContinuationAndLastSegments() {
        val decoder = PgsDecoder()
        val fullRle = solidRle(width = 8, height = 3, colorIndex = 1)
        assertTrue(fullRle.size >= 9)
        val part1 = fullRle.copyOfRange(0, 3)
        val part2 = fullRle.copyOfRange(3, 7)
        val part3 = fullRle.copyOfRange(7, fullRle.size)

        // 先发 PCS/PDS 与 first+continuation（无 END 不得提前发射或清屏）
        val chunkA = concat(
            pcsSegment(1920, 1080, 10, 0x80, 0x00, 0, listOf(CompObjSpec(7, 0, 100, 500))),
            pdsSegment(0, 0, listOf(PaletteEntrySpec(1, 82, 240, 90, 255))), // BT.709 Red
            odsFirstOrComplete(7, 0, 0x80, fullRle.size, 8, 3, part1),
            odsContinuation(7, 0, 0x00, part2),
        )
        assertTrue(decoder.parsePacket(chunkA).isEmpty())

        // 再发 last 分片 + END
        val chunkB = concat(
            odsContinuation(7, 0, 0x40, part3),
            endSegment(),
        )
        val frames = decoder.parsePacket(chunkB)
        assertEquals(1, frames.size)
        val obj = frames[0].objects.single()
        assertEquals(7, obj.objectId)
        assertEquals(8, obj.width)
        assertEquals(3, obj.height)
        val expectedRed = PgsDecoder.ycbcrToArgb(82, 240, 90, 255, useBt709 = true)
        assertTrue(obj.argbPixels.all { it == expectedRed })
    }

    @Test
    fun croppingAndMultiplePalettesWorkWithinSameEpochAndNormalCaseReusesCache() {
        val decoder = PgsDecoder()
        // 构造 4x4 图像：前 2 行索引 1（palette 0 绿色 / palette 1 蓝色），后 2 行索引 2（红色）
        val row1 = byteArrayOf(0x00, 0x84.toByte(), 1, 0x00, 0x00)
        val row2 = byteArrayOf(0x00, 0x84.toByte(), 2, 0x00, 0x00)
        val rle = concat(row1, row1, row2, row2)

        // Epoch Start：同一 objectId=5 通过两个裁剪框拆成上下两个独立字幕对象，使用调色板 0
        val epochStart = concat(
            pcsSegment(
                planeW = 1920,
                planeH = 1080,
                compositionNumber = 1,
                compositionState = 0x80,
                paletteUpdateFlag = 0x00,
                paletteId = 0,
                objects = listOf(
                    CompObjSpec(5, 0, x = 100, y = 200, cropX = 0, cropY = 0, cropW = 4, cropH = 2),
                    CompObjSpec(5, 0, x = 100, y = 850, cropX = 0, cropY = 2, cropW = 4, cropH = 2),
                ),
            ),
            pdsSegment(
                paletteId = 0,
                version = 0,
                entries = listOf(
                    PaletteEntrySpec(1, 173, 42, 26, 255), // BT.709 Green
                    PaletteEntrySpec(2, 82, 240, 90, 255), // BT.709 Red
                ),
            ),
            pdsSegment(
                paletteId = 1,
                version = 0,
                entries = listOf(
                    PaletteEntrySpec(1, 41, 110, 240, 255), // BT.709 Blue
                    PaletteEntrySpec(2, 235, 128, 128, 255), // White
                ),
            ),
            odsFirstOrComplete(5, 0, 0xC0, rle.size, 4, 4, rle),
            endSegment(),
        )

        val f1 = decoder.parsePacket(epochStart).single()
        assertEquals(2, f1.objects.size)
        assertEquals(200, f1.objects[0].y)
        assertEquals(850, f1.objects[1].y)
        val green = PgsDecoder.ycbcrToArgb(173, 42, 26, 255, useBt709 = true)
        val red = PgsDecoder.ycbcrToArgb(82, 240, 90, 255, useBt709 = true)
        assertTrue(f1.objects[0].argbPixels.all { it == green })
        assertTrue(f1.objects[1].argbPixels.all { it == red })

        // Normal Case（不重发 ODS/PDS）：切换到已缓存的 palette 1，保留同一对象并移动 Y 坐标
        val normalCase = concat(
            pcsSegment(
                planeW = 1920,
                planeH = 1080,
                compositionNumber = 2,
                compositionState = 0x00,
                paletteUpdateFlag = 0x00,
                paletteId = 1,
                objects = listOf(
                    CompObjSpec(5, 0, x = 150, y = 260, cropX = 0, cropY = 0, cropW = 4, cropH = 2),
                    CompObjSpec(5, 0, x = 150, y = 900, cropX = 0, cropY = 2, cropW = 4, cropH = 2),
                ),
            ),
            endSegment(),
        )

        val f2 = decoder.parsePacket(normalCase).single()
        assertEquals(2, f2.objects.size)
        assertEquals(150, f2.objects[0].x)
        assertEquals(260, f2.objects[0].y)
        assertEquals(900, f2.objects[1].y)
        val blue = PgsDecoder.ycbcrToArgb(41, 110, 240, 255, useBt709 = true)
        val white = PgsDecoder.ycbcrToArgb(235, 128, 128, 255, useBt709 = true)
        assertTrue(f2.objects[0].argbPixels.all { it == blue })
        assertTrue(f2.objects[1].argbPixels.all { it == white })
    }

    @Test
    fun emptyPcsClearsScreenAndEpochStartDropsOldCache() {
        val decoder = PgsDecoder()
        val rle = solidRle(width = 4, height = 2, colorIndex = 1)
        val show = concat(
            pcsSegment(1920, 1080, 1, 0x80, 0x00, 0, listOf(CompObjSpec(1, 0, 50, 50))),
            pdsSegment(0, 0, listOf(PaletteEntrySpec(1, 235, 128, 128, 255))),
            odsFirstOrComplete(1, 0, 0xC0, rle.size, 4, 2, rle),
            endSegment(),
        )
        assertEquals(1, decoder.parsePacket(show).single().objects.size)

        // 空 PCS -> 清屏帧（objects 为空列表）
        val clear = concat(
            pcsSegment(1920, 1080, 2, 0x00, 0x00, 0, emptyList()),
            endSegment(),
        )
        val clearFrames = decoder.parsePacket(clear)
        assertEquals(1, clearFrames.size)
        assertTrue(clearFrames[0].objects.isEmpty())

        // 新的 Epoch Start 未携带 PDS/ODS 时，不能泄漏上一个 Epoch 的缓存对象
        val newEpoch = concat(
            pcsSegment(1920, 1080, 3, 0x80, 0x00, 0, listOf(CompObjSpec(1, 0, 50, 50))),
            endSegment(),
        )
        val newEpochFrames = decoder.parsePacket(newEpoch)
        assertEquals(1, newEpochFrames.size)
        assertTrue(newEpochFrames[0].objects.isEmpty())
    }
}
