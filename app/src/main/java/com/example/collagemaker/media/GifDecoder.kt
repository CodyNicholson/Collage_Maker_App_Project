package com.example.collagemaker.media

import java.io.ByteArrayOutputStream
import kotlin.math.min

data class GifFrame(
    val argb: IntArray,
    val delayMs: Int
)

data class DecodedGif(
    val width: Int,
    val height: Int,
    val frames: List<GifFrame>,
    val totalDurationMs: Long
)

/**
 * Pure-Kotlin GIF87a / GIF89a decoder supporting Global/Local color tables,
 * Graphic Control Extensions (transparency, disposal methods 0..3, frame delays),
 * interlaced passes, and LZW decompression.
 */
object GifDecoder {

    private const val MAX_PIXELS = 2_000_000
    private const val MIN_DELAY_MS = 20
    private const val DEFAULT_DELAY_MS = 100

    fun isGifHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 6) return false
        return bytes[0] == 'G'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == '8'.code.toByte() &&
            (bytes[4] == '7'.code.toByte() || bytes[4] == '9'.code.toByte()) &&
            bytes[5] == 'a'.code.toByte()
    }

    /**
     * Fast structural scan returning `true` when the GIF contains at least 2 image frames.
     */
    fun isAnimatedGif(bytes: ByteArray): Boolean {
        if (!isGifHeader(bytes) || bytes.size < 14) return false
        val reader = ByteReader(bytes, 6)
        reader.skip(4) // width, height
        val packed = reader.u8()
        reader.skip(2) // bgIndex, pixelAspect
        if ((packed and 0x80) != 0) {
            val gctSize = 3 * (1 shl ((packed and 0x07) + 1))
            reader.skip(gctSize)
        }

        var frameCount = 0
        while (reader.hasMore()) {
            when (reader.u8()) {
                0x21 -> { // Extension block
                    reader.skip(1) // extension label
                    reader.skipSubBlocks()
                }

                0x2C -> { // Image descriptor
                    if (!reader.hasBytes(9)) break
                    reader.skip(8) // left, top, width, height
                    val imgPacked = reader.u8()
                    if ((imgPacked and 0x80) != 0) {
                        val lctSize = 3 * (1 shl ((imgPacked and 0x07) + 1))
                        reader.skip(lctSize)
                    }
                    if (!reader.hasMore()) break
                    reader.skip(1) // LZW min code size
                    reader.skipSubBlocks()
                    frameCount++
                    if (frameCount >= 2) return true
                }

                0x3B -> break // Trailer
                else -> break
            }
        }
        return false
    }

    fun decode(bytes: ByteArray, maxFrames: Int = 240): DecodedGif? {
        if (!isGifHeader(bytes) || bytes.size < 14) return null
        val reader = ByteReader(bytes, 6)
        val canvasW = reader.u16()
        val canvasH = reader.u16()
        if (canvasW <= 0 || canvasH <= 0 || canvasW.toLong() * canvasH.toLong() > MAX_PIXELS) {
            return null
        }

        val lsdPacked = reader.u8()
        val bgColorIndex = reader.u8()
        reader.skip(1) // pixel aspect ratio

        val globalColorTable = if ((lsdPacked and 0x80) != 0) {
            val gctCount = 1 shl ((lsdPacked and 0x07) + 1)
            readColorTable(reader, gctCount) ?: return null
        } else {
            null
        }
        val bgColor = if (globalColorTable != null && bgColorIndex in globalColorTable.indices) {
            globalColorTable[bgColorIndex]
        } else {
            0xFF000000.toInt()
        }

        val canvas = IntArray(canvasW * canvasH) { 0xFFFFFFFF.toInt() }
        var previousCanvas: IntArray? = null
        var pendingDisposal = 0
        var prevRectX = 0
        var prevRectY = 0
        var prevRectW = 0
        var prevRectH = 0

        // Current Graphic Control Extension state
        var gceDisposal = 0
        var gceTransparentFlag = false
        var gceTransparentIndex = 0
        var gceDelayMs = DEFAULT_DELAY_MS

        val frames = ArrayList<GifFrame>()
        var totalDurationMs = 0L

        while (reader.hasMore() && frames.size < maxFrames) {
            when (reader.u8()) {
                0x21 -> { // Extension
                    if (!reader.hasMore()) break
                    val label = reader.u8()
                    if (label == 0xF9 && reader.hasMore()) { // Graphic Control Extension
                        val blockSize = reader.u8()
                        if (blockSize == 4 && reader.hasBytes(5)) {
                            val flags = reader.u8()
                            gceDisposal = (flags ushr 2) and 0x07
                            gceTransparentFlag = (flags and 0x01) != 0
                            val delayCs = reader.u16()
                            val rawMs = delayCs * 10
                            gceDelayMs = if (rawMs < MIN_DELAY_MS) DEFAULT_DELAY_MS else rawMs
                            gceTransparentIndex = reader.u8()
                            reader.skip(1) // block terminator
                        } else {
                            reader.skip(blockSize)
                            reader.skipSubBlocks()
                        }
                    } else {
                        reader.skipSubBlocks()
                    }
                }

                0x2C -> { // Image descriptor
                    if (!reader.hasBytes(9)) break
                    val left = reader.u16()
                    val top = reader.u16()
                    val width = reader.u16()
                    val height = reader.u16()
                    val imgPacked = reader.u8()

                    val hasLct = (imgPacked and 0x80) != 0
                    val interlaced = (imgPacked and 0x40) != 0
                    val colorTable = if (hasLct) {
                        val lctCount = 1 shl ((imgPacked and 0x07) + 1)
                        readColorTable(reader, lctCount) ?: break
                    } else {
                        globalColorTable ?: break
                    }

                    if (!reader.hasMore()) break
                    val minCodeSize = reader.u8()
                    val lzwBytes = reader.readSubBlocks()

                    // Apply disposal of previous frame before compositing current frame.
                    if (frames.isNotEmpty()) {
                        when (pendingDisposal) {
                            2 -> { // Restore to background
                                val fillColor = if (gceTransparentFlag) 0xFF000000.toInt() else bgColor
                                for (y in prevRectY until min(prevRectY + prevRectH, canvasH)) {
                                    val rowOff = y * canvasW
                                    for (x in prevRectX until min(prevRectX + prevRectW, canvasW)) {
                                        canvas[rowOff + x] = fillColor
                                    }
                                }
                            }

                            3 -> { // Restore to previous
                                previousCanvas?.let { prev ->
                                    System.arraycopy(prev, 0, canvas, 0, canvas.size)
                                }
                            }
                        }
                    } else {
                        // First frame: initialize canvas background to opaque color
                        canvas.fill(if (gceTransparentFlag) 0xFFFFFFFF.toInt() else bgColor)
                    }

                    val snapshotBeforeFrame = if (gceDisposal == 3) canvas.copyOf() else null

                    val pixelCount = width.toLong() * height.toLong()
                    if (width > 0 && height > 0 && pixelCount <= MAX_PIXELS) {
                        val indices = decodeLzw(lzwBytes, minCodeSize, pixelCount.toInt())
                        if (indices != null) {
                            compositeFrame(
                                canvas = canvas,
                                canvasW = canvasW,
                                canvasH = canvasH,
                                indices = indices,
                                colorTable = colorTable,
                                left = left,
                                top = top,
                                width = width,
                                height = height,
                                interlaced = interlaced,
                                transparentFlag = gceTransparentFlag,
                                transparentIndex = gceTransparentIndex
                            )
                        }
                    }

                    frames.add(GifFrame(argb = canvas.copyOf(), delayMs = gceDelayMs))
                    totalDurationMs += gceDelayMs

                    pendingDisposal = gceDisposal
                    previousCanvas = snapshotBeforeFrame
                    prevRectX = left.coerceIn(0, canvasW)
                    prevRectY = top.coerceIn(0, canvasH)
                    prevRectW = width.coerceAtLeast(0)
                    prevRectH = height.coerceAtLeast(0)

                    // Reset GCE state for next frame
                    gceDisposal = 0
                    gceTransparentFlag = false
                    gceTransparentIndex = 0
                    gceDelayMs = DEFAULT_DELAY_MS
                }

                0x3B -> break // Trailer
                else -> break
            }
        }

        if (frames.isEmpty()) return null
        return DecodedGif(
            width = canvasW,
            height = canvasH,
            frames = frames,
            totalDurationMs = totalDurationMs.coerceAtLeast(DEFAULT_DELAY_MS.toLong())
        )
    }

    private fun readColorTable(reader: ByteReader, count: Int): IntArray? {
        if (!reader.hasBytes(count * 3)) return null
        val table = IntArray(count)
        for (i in 0 until count) {
            val r = reader.u8()
            val g = reader.u8()
            val b = reader.u8()
            table[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return table
    }

    private fun decodeLzw(data: ByteArray, minCodeSize: Int, expectedPixels: Int): ByteArray? {
        if (minCodeSize < 1 || minCodeSize > 8 || expectedPixels <= 0) return null
        val maxStack = 4096
        val clearCode = 1 shl minCodeSize
        val eoiCode = clearCode + 1

        var codeSize = minCodeSize + 1
        var codeMask = (1 shl codeSize) - 1
        var available = clearCode + 2
        var oldCode = -1

        val prefix = IntArray(maxStack)
        val suffix = IntArray(maxStack)
        val pixelStack = ByteArray(maxStack + 1)

        for (i in 0 until clearCode) {
            prefix[i] = 0
            suffix[i] = i
        }

        val out = ByteArray(expectedPixels)
        var outPos = 0

        var dataPos = 0
        var bits = 0
        var datum = 0
        var top = 0
        var first = 0

        while (outPos < expectedPixels) {
            while (bits < codeSize) {
                if (dataPos >= data.size) {
                    return out
                }
                datum = datum or ((data[dataPos++].toInt() and 0xFF) shl bits)
                bits += 8
            }

            var code = datum and codeMask
            datum = datum ushr codeSize
            bits -= codeSize

            if (code == eoiCode) break
            if (code == clearCode) {
                codeSize = minCodeSize + 1
                codeMask = (1 shl codeSize) - 1
                available = clearCode + 2
                oldCode = -1
                continue
            }

            if (oldCode == -1) {
                if (code < maxStack) {
                    out[outPos++] = suffix[code].toByte()
                    oldCode = code
                    first = code
                }
                continue
            }

            val inCode = code
            if (code >= available) {
                if (top < pixelStack.size) pixelStack[top++] = first.toByte()
                code = oldCode
            }

            while (code >= clearCode && code < maxStack && top < maxStack) {
                pixelStack[top++] = suffix[code].toByte()
                code = prefix[code]
            }

            if (code < maxStack) {
                first = suffix[code] and 0xFF
                pixelStack[top++] = first.toByte()
            }

            while (top > 0 && outPos < expectedPixels) {
                out[outPos++] = pixelStack[--top]
            }

            if (available < maxStack) {
                prefix[available] = oldCode
                suffix[available] = first
                available++
                if ((available and codeMask) == 0 && available < maxStack && codeSize < 12) {
                    codeSize++
                    codeMask = (1 shl codeSize) - 1
                }
            }
            oldCode = inCode
        }
        return out
    }

    private fun compositeFrame(
        canvas: IntArray,
        canvasW: Int,
        canvasH: Int,
        indices: ByteArray,
        colorTable: IntArray,
        left: Int,
        top: Int,
        width: Int,
        height: Int,
        interlaced: Boolean,
        transparentFlag: Boolean,
        transparentIndex: Int
    ) {
        var pass = 1
        var inc = 8
        var iline = 0
        for (i in 0 until height) {
            var line = i
            if (interlaced) {
                if (iline >= height) {
                    pass++
                    when (pass) {
                        2 -> iline = 4
                        3 -> {
                            iline = 2
                            inc = 4
                        }
                        4 -> {
                            iline = 1
                            inc = 2
                        }
                    }
                }
                line = iline
                iline += inc
            }
            val dy = top + line
            if (dy !in 0 until canvasH) continue
            val rowOff = dy * canvasW
            val srcOff = i * width
            for (j in 0 until width) {
                val dx = left + j
                if (dx !in 0 until canvasW) continue
                val idxPos = srcOff + j
                if (idxPos >= indices.size) continue
                val colorIdx = indices[idxPos].toInt() and 0xFF
                if (transparentFlag && colorIdx == transparentIndex) continue
                if (colorIdx in colorTable.indices) {
                    canvas[rowOff + dx] = colorTable[colorIdx]
                }
            }
        }
    }

    private class ByteReader(private val data: ByteArray, private var pos: Int = 0) {
        fun hasMore(): Boolean = pos < data.size
        fun hasBytes(count: Int): Boolean = pos + count <= data.size
        fun u8(): Int = if (pos < data.size) data[pos++].toInt() and 0xFF else 0
        fun u16(): Int {
            val lo = u8()
            val hi = u8()
            return lo or (hi shl 8)
        }
        fun skip(count: Int) {
            pos = (pos + count).coerceAtMost(data.size)
        }
        fun skipSubBlocks() {
            while (pos < data.size) {
                val size = u8()
                if (size == 0) break
                skip(size)
            }
        }
        fun readSubBlocks(): ByteArray {
            val out = ByteArrayOutputStream()
            while (pos < data.size) {
                val size = u8()
                if (size == 0) break
                val available = (data.size - pos).coerceAtMost(size)
                if (available > 0) {
                    out.write(data, pos, available)
                    pos += available
                }
            }
            return out.toByteArray()
        }
    }
}
