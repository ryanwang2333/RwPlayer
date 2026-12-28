package io.github.ryanwang2333.rw_player.player

import android.graphics.Bitmap
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.text.Cue
import androidx.media3.common.util.Consumer
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.text.pgs.PgsParser
import java.util.zip.Inflater
import kotlin.math.roundToInt

/**
 * 单个 PGS 渲染输出对象（纯 Kotlin，无 Android 依赖，便于 JVM 单元测试逐像素断言）。
 */
data class PgsDecodedObject(
    val objectId: Int,
    val windowId: Int,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val planeWidth: Int,
    val planeHeight: Int,
    val argbPixels: IntArray,
)

/**
 * 单个 PGS Display Set 在收到 `END (0x80)` 后产生的完整一帧结果。
 * `objects` 为空列表时表示清屏（空 PCS）。
 */
data class PgsDecodedFrame(
    val compositionNumber: Int,
    val planeWidth: Int,
    val planeHeight: Int,
    val objects: List<PgsDecodedObject>,
)

/**
 * 严格遵循蓝光 HDMV PGS（Presentation Graphic Stream）规范的纯 Kotlin 状态机解码器。
 *
 * 相比 Media3 `1.11.2` 原生 `PgsParser`（单 `CueBuilder`、忽视 `objectId`/`paletteId`/裁剪框/
 * `WDS`/Epoch 状态机并在每次 `END` 后清零）的增强：
 * - `PCS (0x16)`：完整支持 `Epoch Start (0x80)` / `Acquisition Point (0x40)` / `Normal Case (0x00)`、
 *   `paletteUpdateFlag` 及全部 `numCompositionObjects`（含可选 `cropping` 裁剪框）；
 * - `WDS (0x17)`：按 `windowId` 缓存窗口矩形，渲染时对越界输出做安全边界裁剪；
 * - `PDS (0x14)`：按 `paletteId` 缓存多调色板（支持同 Epoch 增量更新与 LRU 淘汰），
 *   高清片源（`planeHeight > 576`）使用 BT.709 Limited Range 转换，标清使用 BT.601 Limited Range；
 * - `ODS (0x15)`：按 `objectId` 缓存多个对象，完整支持单段 (`0xC0`) 与跨段分片重组
 *   (`first 0x80` / `continuation 0x00` / `last 0x40`) 及安全边界校验的 RLE 解码；
 * - `END (0x80)`：输出当前 Display Set 全部可见对象（同 `objectId` 多裁剪框或多 `objectId` 均全部保留）；
 *   若本批字节不含 `END` 段则不发射帧，避免拆包流误清屏。
 */
class PgsDecoder {
    companion object {
        const val SEGMENT_PDS = 0x14
        const val SEGMENT_ODS = 0x15
        const val SEGMENT_PCS = 0x16
        const val SEGMENT_WDS = 0x17
        const val SEGMENT_END = 0x80

        private const val MAX_PALETTES = 32
        private const val MAX_OBJECTS = 64
        private const val MAX_WINDOWS = 64
        private const val MAX_OBJECT_PIXELS = 4096 * 2160
        private const val MAX_SINGLE_OBJECT_RLE_BYTES = 8 * 1024 * 1024
        private const val MAX_TOTAL_OBJECT_RLE_BYTES = 16 * 1024 * 1024
        private const val MAX_FRAME_PIXELS = 4096 * 2160
        private const val MAX_RENDER_OBJECTS_PER_FRAME = 64
        private const val HD_MIN_HEIGHT = 577

        /**
         * YCbCr Limited Range (Y: 16..235, Cb/Cr: 16..240) -> ARGB 转换。
         * `useBt709 == true` 对应高清蓝光 HDMV 标准（BT.709），`false` 对应标清（BT.601）。
         */
        fun ycbcrToArgb(yRaw: Int, crRaw: Int, cbRaw: Int, alpha: Int, useBt709: Boolean): Int {
            val a = alpha and 0xFF
            if (a == 0) return 0
            val y = 1.16438356 * ((yRaw and 0xFF) - 16)
            val cr = (crRaw and 0xFF) - 128
            val cb = (cbRaw and 0xFF) - 128
            val r: Int
            val g: Int
            val b: Int
            if (useBt709) {
                r = (y + 1.79274107 * cr).roundToInt().coerceIn(0, 255)
                g = (y - 0.21324861 * cb - 0.53290933 * cr).roundToInt().coerceIn(0, 255)
                b = (y + 2.11240179 * cb).roundToInt().coerceIn(0, 255)
            } else {
                r = (y + 1.59602678 * cr).roundToInt().coerceIn(0, 255)
                g = (y - 0.39176229 * cb - 0.81296764 * cr).roundToInt().coerceIn(0, 255)
                b = (y + 2.01723214 * cb).roundToInt().coerceIn(0, 255)
            }
            return (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        /**
         * 将 HDMV PGS RLE 数据解码为 0..255 调色板索引数组（严格防越界与错行）。
         */
        internal fun decodeRleIndices(rle: ByteArray, rleLength: Int, width: Int, height: Int): ByteArray {
            val totalPixels = width * height
            val out = ByteArray(totalPixels)
            if (totalPixels <= 0 || rleLength <= 0) return out

            var pos = 0
            val limit = rleLength.coerceAtMost(rle.size)
            var row = 0
            var col = 0

            while (pos < limit && row < height) {
                val b = rle[pos++].toInt() and 0xFF
                if (b != 0) {
                    if (col < width) {
                        out[row * width + col] = b.toByte()
                        col++
                    } else if (row + 1 < height) {
                        // 某些非标编码器未写 EOL 换行，直接写入下一行
                        row++
                        col = 0
                        out[row * width + col] = b.toByte()
                        col++
                    } else {
                        break
                    }
                } else {
                    if (pos >= limit) break
                    val flags = rle[pos++].toInt() and 0xFF
                    if (flags == 0) {
                        // End-of-line: 仅当当前行已经输出过像素时推进到下一行，避免行满后紧跟 00 00 产生隔行
                        if (col > 0) {
                            row++
                            col = 0
                        }
                        continue
                    }
                    val runLength = if ((flags and 0x40) == 0) {
                        flags and 0x3F
                    } else {
                        if (pos >= limit) break
                        ((flags and 0x3F) shl 8) or (rle[pos++].toInt() and 0xFF)
                    }
                    val colorIdx = if ((flags and 0x80) == 0) {
                        0
                    } else {
                        if (pos >= limit) break
                        rle[pos++].toInt() and 0xFF
                    }
                    val colorByte = colorIdx.toByte()
                    var remaining = runLength
                    while (remaining > 0 && row < height) {
                        if (col >= width) {
                            row++
                            col = 0
                            if (row >= height) break
                        }
                        val canWrite = minOf(remaining, width - col)
                        val startIdx = row * width + col
                        if (colorIdx != 0) {
                            out.fill(colorByte, startIdx, startIdx + canWrite)
                        }
                        col += canWrite
                        remaining -= canWrite
                    }
                }
            }
            return out
        }
    }

    private data class PgsWindow(
        val id: Int,
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
    )

    private class PgsPalette(val id: Int) {
        var version: Int = -1
        private val rawY = ByteArray(256)
        private val rawCr = ByteArray(256)
        private val rawCb = ByteArray(256)
        private val rawAlpha = ByteArray(256)
        private var cachedBt709: IntArray? = null
        private var cachedBt601: IntArray? = null

        fun setEntry(entryId: Int, y: Int, cr: Int, cb: Int, alpha: Int) {
            val idx = entryId and 0xFF
            rawY[idx] = y.toByte()
            rawCr[idx] = cr.toByte()
            rawCb[idx] = cb.toByte()
            rawAlpha[idx] = alpha.toByte()
            cachedBt709 = null
            cachedBt601 = null
        }

        fun resolveArgbTable(useBt709: Boolean): IntArray {
            val cached = if (useBt709) cachedBt709 else cachedBt601
            if (cached != null) return cached
            val table = IntArray(256)
            for (i in 0 until 256) {
                table[i] = ycbcrToArgb(
                    rawY[i].toInt() and 0xFF,
                    rawCr[i].toInt() and 0xFF,
                    rawCb[i].toInt() and 0xFF,
                    rawAlpha[i].toInt() and 0xFF,
                    useBt709,
                )
            }
            if (useBt709) {
                cachedBt709 = table
            } else {
                cachedBt601 = table
            }
            return table
        }
    }

    private class PgsObjectData(
        val id: Int,
        val version: Int,
        val width: Int,
        val height: Int,
        val expectedLength: Int,
    ) {
        val rleBuffer: ByteArray = ByteArray(expectedLength)
        var writtenBytes: Int = 0
        var complete: Boolean = false
        var decodedIndices: ByteArray? = null

        fun append(src: ByteArray, offset: Int, length: Int) {
            if (length <= 0 || writtenBytes >= expectedLength) return
            val copyLen = minOf(length, expectedLength - writtenBytes, src.size - offset)
            if (copyLen <= 0) return
            System.arraycopy(src, offset, rleBuffer, writtenBytes, copyLen)
            writtenBytes += copyLen
        }

        fun getOrDecodeIndices(): ByteArray? {
            if (!complete || width <= 0 || height <= 0) return null
            decodedIndices?.let { return it }
            val decoded = decodeRleIndices(rleBuffer, writtenBytes, width, height)
            decodedIndices = decoded
            return decoded
        }
    }

    private data class CompositionObject(
        val objectId: Int,
        val windowId: Int,
        val x: Int,
        val y: Int,
        val cropped: Boolean,
        val cropX: Int,
        val cropY: Int,
        val cropWidth: Int,
        val cropHeight: Int,
    )

    private data class CompositionState(
        val planeWidth: Int,
        val planeHeight: Int,
        val compositionNumber: Int,
        val paletteId: Int,
        val objects: List<CompositionObject>,
    )

    private val palettes = object : LinkedHashMap<Int, PgsPalette>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, PgsPalette>?): Boolean =
            size > MAX_PALETTES
    }

    private val objects = LinkedHashMap<Int, PgsObjectData>(16, 0.75f, true)
    private var totalObjectRleBytes: Long = 0L

    private val windows = LinkedHashMap<Int, PgsWindow>(16, 0.75f, true)
    private var activeComposition: CompositionState? = null
    private var pendingEndRender: Boolean = false

    fun reset() {
        palettes.clear()
        objects.clear()
        totalObjectRleBytes = 0L
        windows.clear()
        activeComposition = null
        pendingEndRender = false
    }

    /**
     * 解析一批 PGS segment（无 `PG` 2 字节头与 8 字节时间戳，直接 `type(1B) + size(2B) + payload`）。
     * 返回本批内所有由 `END (0x80)` 触发的完整帧列表。
     */
    fun parsePacket(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): List<PgsDecodedFrame> {
        if (length < 3 || offset < 0 || offset + length > data.size) return emptyList()
        val frames = mutableListOf<PgsDecodedFrame>()
        var pos = offset
        val limit = offset + length

        while (pos + 3 <= limit) {
            val type = data[pos].toInt() and 0xFF
            val size = readU16(data, pos + 1)
            val payloadStart = pos + 3
            val payloadEnd = payloadStart + size
            if (payloadEnd > limit) {
                break
            }
            when (type) {
                SEGMENT_PCS -> parsePcs(data, payloadStart, size)
                SEGMENT_WDS -> parseWds(data, payloadStart, size)
                SEGMENT_PDS -> parsePds(data, payloadStart, size)
                SEGMENT_ODS -> parseOds(data, payloadStart, size)
                SEGMENT_END -> {
                    val frame = buildCurrentFrame()
                    if (frame != null) {
                        frames.add(frame)
                    }
                    pendingEndRender = false
                }
            }
            pos = payloadEnd
        }
        return frames
    }

    private fun parsePcs(data: ByteArray, start: Int, size: Int) {
        if (size < 11) return
        val planeWidth = readU16(data, start)
        val planeHeight = readU16(data, start + 2)
        // start + 4: frameRate (ignored)
        val compositionNumber = readU16(data, start + 5)
        val compositionState = data[start + 7].toInt() and 0xFF
        val paletteUpdateFlag = (data[start + 8].toInt() and 0xFF) == 0x80
        val paletteId = data[start + 9].toInt() and 0xFF
        val numObjects = data[start + 10].toInt() and 0xFF

        val isEpochStart = (compositionState and 0x80) != 0
        if (isEpochStart) {
            palettes.clear()
            objects.clear()
            totalObjectRleBytes = 0L
            windows.clear()
            activeComposition = null
        }

        val parsedObjects = mutableListOf<CompositionObject>()
        var pos = start + 11
        val end = start + size
        for (i in 0 until numObjects) {
            if (pos + 8 > end) break
            val objectId = readU16(data, pos)
            val windowId = data[pos + 2].toInt() and 0xFF
            val croppedFlag = (data[pos + 3].toInt() and 0xFF) != 0
            val x = readU16(data, pos + 4)
            val y = readU16(data, pos + 6)
            pos += 8
            var cropX = 0
            var cropY = 0
            var cropW = 0
            var cropH = 0
            if (croppedFlag) {
                if (pos + 8 > end) break
                cropX = readU16(data, pos)
                cropY = readU16(data, pos + 2)
                cropW = readU16(data, pos + 4)
                cropH = readU16(data, pos + 6)
                pos += 8
            }
            parsedObjects.add(
                CompositionObject(
                    objectId = objectId,
                    windowId = windowId,
                    x = x,
                    y = y,
                    cropped = croppedFlag,
                    cropX = cropX,
                    cropY = cropY,
                    cropWidth = cropW,
                    cropHeight = cropH,
                ),
            )
        }

        val prev = activeComposition
        val effectiveObjects = if (paletteUpdateFlag && parsedObjects.isEmpty() && prev != null) {
            prev.objects
        } else {
            parsedObjects
        }

        activeComposition = CompositionState(
            planeWidth = if (planeWidth > 0) planeWidth else (prev?.planeWidth ?: 0),
            planeHeight = if (planeHeight > 0) planeHeight else (prev?.planeHeight ?: 0),
            compositionNumber = compositionNumber,
            paletteId = paletteId,
            objects = effectiveObjects,
        )
        pendingEndRender = true
    }

    private fun parseWds(data: ByteArray, start: Int, size: Int) {
        if (size < 1) return
        val numWindows = data[start].toInt() and 0xFF
        var pos = start + 1
        val end = start + size
        for (i in 0 until numWindows) {
            if (pos + 9 > end) break
            val id = data[pos].toInt() and 0xFF
            val x = readU16(data, pos + 1)
            val y = readU16(data, pos + 3)
            val w = readU16(data, pos + 5)
            val h = readU16(data, pos + 7)
            pos += 9
            if (windows.size >= MAX_WINDOWS && !windows.containsKey(id)) {
                val eldest = windows.keys.firstOrNull()
                if (eldest != null) windows.remove(eldest)
            }
            windows[id] = PgsWindow(id, x, y, w, h)
        }
    }

    private fun parsePds(data: ByteArray, start: Int, size: Int) {
        if (size < 2 || (size - 2) % 5 != 0) return
        val paletteId = data[start].toInt() and 0xFF
        val version = data[start + 1].toInt() and 0xFF
        val palette = palettes.getOrPut(paletteId) { PgsPalette(paletteId) }
        palette.version = version

        var pos = start + 2
        val end = start + size
        while (pos + 5 <= end) {
            val entryId = data[pos].toInt() and 0xFF
            val y = data[pos + 1].toInt() and 0xFF
            val cr = data[pos + 2].toInt() and 0xFF
            val cb = data[pos + 3].toInt() and 0xFF
            val alpha = data[pos + 4].toInt() and 0xFF
            palette.setEntry(entryId, y, cr, cb, alpha)
            pos += 5
        }
    }

    private fun parseOds(data: ByteArray, start: Int, size: Int) {
        if (size < 4) return
        val objectId = readU16(data, start)
        val version = data[start + 2].toInt() and 0xFF
        val seqFlag = data[start + 3].toInt() and 0xFF
        val isFirst = (seqFlag and 0x80) != 0
        val isLast = (seqFlag and 0x40) != 0
        var pos = start + 4
        var remaining = size - 4

        val obj: PgsObjectData
        if (isFirst) {
            if (remaining < 7) return
            val objectDataLength = readU24(data, pos)
            val width = readU16(data, pos + 3)
            val height = readU16(data, pos + 5)
            pos += 7
            remaining -= 7

            val rleLength = objectDataLength - 4
            if (width <= 0 || height <= 0 || rleLength <= 0) return
            if (width.toLong() * height.toLong() > MAX_OBJECT_PIXELS) return
            if (rleLength > MAX_SINGLE_OBJECT_RLE_BYTES) return

            removeObject(objectId)
            evictObjectsForBytes(rleLength.toLong())
            obj = PgsObjectData(
                id = objectId,
                version = version,
                width = width,
                height = height,
                expectedLength = rleLength,
            )
            objects[objectId] = obj
            totalObjectRleBytes += obj.expectedLength.toLong()
        } else {
            obj = objects[objectId] ?: return
        }

        if (remaining > 0) {
            obj.append(data, pos, remaining)
        }
        if (isLast) {
            obj.complete = obj.writtenBytes > 0
            obj.decodedIndices = null
        }
    }

    private fun removeObject(objectId: Int) {
        val removed = objects.remove(objectId) ?: return
        totalObjectRleBytes = (totalObjectRleBytes - removed.expectedLength.toLong()).coerceAtLeast(0L)
    }

    private fun evictObjectsForBytes(incomingBytes: Long) {
        val iterator = objects.entries.iterator()
        while (iterator.hasNext() &&
            (objects.size >= MAX_OBJECTS || totalObjectRleBytes + incomingBytes > MAX_TOTAL_OBJECT_RLE_BYTES)
        ) {
            val entry = iterator.next()
            totalObjectRleBytes = (totalObjectRleBytes - entry.value.expectedLength.toLong()).coerceAtLeast(0L)
            iterator.remove()
        }
    }

    private fun buildCurrentFrame(): PgsDecodedFrame? {
        val comp = activeComposition ?: return null
        if (!pendingEndRender && comp.objects.isEmpty()) return null
        if (comp.planeWidth <= 0 || comp.planeHeight <= 0) return null

        if (comp.objects.isEmpty()) {
            return PgsDecodedFrame(
                compositionNumber = comp.compositionNumber,
                planeWidth = comp.planeWidth,
                planeHeight = comp.planeHeight,
                objects = emptyList(),
            )
        }

        val palette = palettes[comp.paletteId] ?: return PgsDecodedFrame(
            compositionNumber = comp.compositionNumber,
            planeWidth = comp.planeWidth,
            planeHeight = comp.planeHeight,
            objects = emptyList(),
        )
        val useBt709 = comp.planeHeight >= HD_MIN_HEIGHT
        val argbTable = palette.resolveArgbTable(useBt709)

        val rendered = mutableListOf<PgsDecodedObject>()
        var framePixelsUsed = 0L

        for (co in comp.objects.take(MAX_RENDER_OBJECTS_PER_FRAME)) {
            val srcObj = objects[co.objectId] ?: continue
            val indices = srcObj.getOrDecodeIndices() ?: continue
            val srcW = srcObj.width
            val srcH = srcObj.height

            // 1. 裁剪源区域（默认整图；若 cropped=true 按 crop 矩形与源图求交）
            var srcX = if (co.cropped) co.cropX else 0
            var srcY = if (co.cropped) co.cropY else 0
            var drawW = if (co.cropped) co.cropWidth else srcW
            var drawH = if (co.cropped) co.cropHeight else srcH
            var dstX = co.x
            var dstY = co.y

            if (srcX < 0) {
                val shift = -srcX
                srcX = 0
                dstX += shift
                drawW -= shift
            }
            if (srcY < 0) {
                val shift = -srcY
                srcY = 0
                dstY += shift
                drawH -= shift
            }
            if (srcX + drawW > srcW) {
                drawW = srcW - srcX
            }
            if (srcY + drawH > srcH) {
                drawH = srcH - srcY
            }
            if (drawW <= 0 || drawH <= 0) continue

            // 2. 若 WDS 定义了有效窗口，对越界输出矩形做安全裁剪
            val win = windows[co.windowId]
            if (win != null && win.width > 0 && win.height > 0) {
                val clipLeft = maxOf(dstX, win.x)
                val clipTop = maxOf(dstY, win.y)
                val clipRight = minOf(dstX + drawW, win.x + win.width)
                val clipBottom = minOf(dstY + drawH, win.y + win.height)
                if (clipRight <= clipLeft || clipBottom <= clipTop) continue
                srcX += (clipLeft - dstX)
                srcY += (clipTop - dstY)
                dstX = clipLeft
                dstY = clipTop
                drawW = clipRight - clipLeft
                drawH = clipBottom - clipTop
            }

            // 3. 与视频字幕平面 [0, 0, planeWidth, planeHeight] 求交集
            if (dstX < 0) {
                val shift = -dstX
                srcX += shift
                dstX = 0
                drawW -= shift
            }
            if (dstY < 0) {
                val shift = -dstY
                srcY += shift
                dstY = 0
                drawH -= shift
            }
            if (dstX + drawW > comp.planeWidth) {
                drawW = comp.planeWidth - dstX
            }
            if (dstY + drawH > comp.planeHeight) {
                drawH = comp.planeHeight - dstY
            }
            if (drawW <= 0 || drawH <= 0) continue

            val pixelsNeeded = drawW.toLong() * drawH.toLong()
            if (framePixelsUsed + pixelsNeeded > MAX_FRAME_PIXELS) continue

            val argb = IntArray(drawW * drawH)
            var hasVisiblePixel = false
            for (row in 0 until drawH) {
                val srcRowOffset = (srcY + row) * srcW + srcX
                val dstRowOffset = row * drawW
                for (col in 0 until drawW) {
                    val color = argbTable[indices[srcRowOffset + col].toInt() and 0xFF]
                    argb[dstRowOffset + col] = color
                    if ((color ushr 24) != 0) {
                        hasVisiblePixel = true
                    }
                }
            }
            if (!hasVisiblePixel) continue

            framePixelsUsed += pixelsNeeded
            rendered.add(
                PgsDecodedObject(
                    objectId = co.objectId,
                    windowId = co.windowId,
                    x = dstX,
                    y = dstY,
                    width = drawW,
                    height = drawH,
                    planeWidth = comp.planeWidth,
                    planeHeight = comp.planeHeight,
                    argbPixels = argb,
                ),
            )
        }

        return PgsDecodedFrame(
            compositionNumber = comp.compositionNumber,
            planeWidth = comp.planeWidth,
            planeHeight = comp.planeHeight,
            objects = rendered,
        )
    }

    private fun readU16(data: ByteArray, pos: Int): Int =
        ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)

    private fun readU24(data: ByteArray, pos: Int): Int =
        ((data[pos].toInt() and 0xFF) shl 16) or
            ((data[pos + 1].toInt() and 0xFF) shl 8) or
            (data[pos + 2].toInt() and 0xFF)
}

/**
 * Media3 `SubtitleParser` 适配器：将 `PgsDecoder` 产生的多个可见对象按精准归一化坐标
 * 输出为多个 `Cue.bitmap`（`SubtitlePainter` 为每个 `Cue` 独立 `drawBitmap`，无碰撞、无截断）。
 */
@OptIn(UnstableApi::class)
class RwPgsSubtitleParser : SubtitleParser {
    private val decoder = PgsDecoder()
    private val buffer = ParsableByteArray()
    private val inflatedBuffer = ParsableByteArray()
    private var inflater: Inflater? = null

    override fun getCueReplacementBehavior(): Int = PgsParser.CUE_REPLACEMENT_BEHAVIOR

    override fun reset() {
        decoder.reset()
    }

    override fun parse(
        data: ByteArray,
        offset: Int,
        length: Int,
        outputOptions: SubtitleParser.OutputOptions,
        output: Consumer<CuesWithTiming>,
    ) {
        if (length <= 0 || offset < 0 || offset + length > data.size) return
        buffer.reset(data, offset + length)
        buffer.position = offset
        val inf = inflater ?: Inflater().also { inflater = it }
        val targetBytes: ByteArray
        val targetOffset: Int
        val targetLength: Int
        if (Util.maybeInflate(buffer, inflatedBuffer, inf)) {
            targetBytes = inflatedBuffer.data
            targetOffset = 0
            targetLength = inflatedBuffer.limit()
        } else {
            targetBytes = data
            targetOffset = offset
            targetLength = length
        }

        val frames = try {
            decoder.parsePacket(targetBytes, targetOffset, targetLength)
        } catch (err: Throwable) {
            Log.e("RwPgsSubtitleParser", "PGS packet decode error: ${err.message}", err)
            return
        }
        if (frames.isEmpty()) return

        for (frame in frames) {
            val cues = ArrayList<Cue>(frame.objects.size)
            for (obj in frame.objects) {
                if (obj.width <= 0 || obj.height <= 0 || obj.planeWidth <= 0 || obj.planeHeight <= 0) continue
                val bitmap = Bitmap.createBitmap(
                    obj.argbPixels,
                    obj.width,
                    obj.height,
                    Bitmap.Config.ARGB_8888,
                )
                cues.add(
                    Cue.Builder()
                        .setBitmap(bitmap)
                        .setPosition(obj.x.toFloat() / obj.planeWidth.toFloat())
                        .setPositionAnchor(Cue.ANCHOR_TYPE_START)
                        .setLine(obj.y.toFloat() / obj.planeHeight.toFloat(), Cue.LINE_TYPE_FRACTION)
                        .setLineAnchor(Cue.ANCHOR_TYPE_START)
                        .setSize(obj.width.toFloat() / obj.planeWidth.toFloat())
                        .setBitmapHeight(obj.height.toFloat() / obj.planeHeight.toFloat())
                        .build(),
                )
            }
            output.accept(CuesWithTiming(cues, C.TIME_UNSET, C.TIME_UNSET))
        }
    }
}

/**
 * 统一字幕解析路由工厂：
 * - `application/pgs` → `RwPgsSubtitleParser`（完整蓝光 HDMV 状态机与多对象支持）；
 * - 其他 MIME（含 `text/x-ssa` → `ass-media`、`application/x-subrip` → `SubripParser` 等）→ 原样委托给 `delegate`。
 */
@OptIn(UnstableApi::class)
class RwSubtitleParserFactory(
    private val delegate: SubtitleParser.Factory,
) : SubtitleParser.Factory {
    companion object {
        fun wrap(factory: SubtitleParser.Factory): SubtitleParser.Factory =
            if (factory is RwSubtitleParserFactory) factory else RwSubtitleParserFactory(factory)
    }

    override fun supportsFormat(format: Format): Boolean =
        format.sampleMimeType == MimeTypes.APPLICATION_PGS || delegate.supportsFormat(format)

    override fun getCueReplacementBehavior(format: Format): Int =
        if (format.sampleMimeType == MimeTypes.APPLICATION_PGS) {
            PgsParser.CUE_REPLACEMENT_BEHAVIOR
        } else {
            delegate.getCueReplacementBehavior(format)
        }

    override fun create(format: Format): SubtitleParser =
        if (format.sampleMimeType == MimeTypes.APPLICATION_PGS) {
            RwPgsSubtitleParser()
        } else {
            delegate.create(format)
        }
}
