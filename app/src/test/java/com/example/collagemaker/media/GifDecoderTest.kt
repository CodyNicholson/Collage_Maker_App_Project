package com.example.collagemaker.media

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream

class GifDecoderTest {

    @Test
    fun detectsAndDecodesTwoFrameAnimatedGifWithExactDelaysAndColors() {
        val bytes = buildTestGif(
            frameColors = listOf(0xFFFF0000.toInt(), 0xFF0000FF.toInt()),
            delaysCs = listOf(12, 18) // 120ms, 180ms
        )

        assertTrue(GifDecoder.isGifHeader(bytes))
        assertTrue(GifDecoder.isAnimatedGif(bytes))

        val decoded = GifDecoder.decode(bytes)
        assertNotNull(decoded)
        val gif = decoded!!
        assertEquals(2, gif.width)
        assertEquals(2, gif.height)
        assertEquals(2, gif.frames.size)
        assertEquals(300L, gif.totalDurationMs)
        assertEquals(120, gif.frames[0].delayMs)
        assertEquals(180, gif.frames[1].delayMs)
        assertEquals(0xFFFF0000.toInt(), gif.frames[0].argb[0])
        assertEquals(0xFF0000FF.toInt(), gif.frames[1].argb[0])
    }

    @Test
    fun singleFrameGifIsNotMarkedAnimated() {
        val bytes = buildTestGif(
            frameColors = listOf(0xFF00FF00.toInt()),
            delaysCs = listOf(10)
        )

        assertTrue(GifDecoder.isGifHeader(bytes))
        assertFalse(GifDecoder.isAnimatedGif(bytes))
    }

    /**
     * Synthesizes a minimal valid 2x2 GIF89a with uncompressed LZW codes (minCodeSize=2).
     */
    private fun buildTestGif(frameColors: List<Int>, delaysCs: List<Int>): ByteArray {
        val out = ByteArrayOutputStream()
        // Header: GIF89a
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        // Logical Screen Descriptor (2x2, GCT flag=1, size=2 bits -> 4 colors)
        out.write(byteArrayOf(2, 0, 2, 0, 0x91.toByte(), 0, 0))
        // Global Color Table: 4 RGB entries (index 0=red, 1=green, 2=blue, 3=white)
        out.write(
            byteArrayOf(
                0xFF.toByte(), 0, 0,
                0, 0xFF.toByte(), 0,
                0, 0, 0xFF.toByte(),
                0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()
            )
        )

        frameColors.forEachIndexed { idx, color ->
            val colorIndex = when (color) {
                0xFFFF0000.toInt() -> 0
                0xFF00FF00.toInt() -> 1
                0xFF0000FF.toInt() -> 2
                else -> 3
            }
            val delay = delaysCs.getOrElse(idx) { 10 }
            // Graphic Control Extension
            out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0, (delay and 0xFF).toByte(), ((delay shr 8) and 0xFF).toByte(), 0, 0))
            // Image Descriptor (2x2 at 0,0, no LCT, not interlaced)
            out.write(byteArrayOf(0x2C, 0, 0, 0, 0, 2, 0, 2, 0, 0))
            // LZW min code size = 2 (clear=4, eoi=5, 3-bit codes)
            out.write(2)
            // Pack 6 x 3-bit codes: [clear(4), c, c, c, c, eoi(5)]
            val codes = intArrayOf(4, colorIndex, colorIndex, colorIndex, colorIndex, 5)
            val packed = ByteArrayOutputStream()
            var bits = 0
            var acc = 0
            for (code in codes) {
                acc = acc or (code shl bits)
                bits += 3
                while (bits >= 8) {
                    packed.write(acc and 0xFF)
                    acc = acc ushr 8
                    bits -= 8
                }
            }
            if (bits > 0) packed.write(acc and 0xFF)
            val block = packed.toByteArray()
            out.write(block.size)
            out.write(block)
            out.write(0) // Block terminator
        }

        // Trailer
        out.write(0x3B)
        return out.toByteArray()
    }
}
