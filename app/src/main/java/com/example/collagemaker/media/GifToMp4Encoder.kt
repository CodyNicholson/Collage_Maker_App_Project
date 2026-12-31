package com.example.collagemaker.media

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Encodes a [DecodedGif] into a silent, looping-ready H.264 `.mp4` file using
 * hardware/software [MediaCodec] (`COLOR_FormatYUV420Flexible` via `getInputImage`)
 * and [MediaMuxer], preserving each frame's exact delay timestamp.
 */
object GifToMp4Encoder {

    private const val MAX_LONG_EDGE_PX = 720
    private const val MIME_TYPE = MediaFormat.MIMETYPE_VIDEO_AVC
    private const val TIMEOUT_US = 10_000L

    fun encode(gif: DecodedGif, outputFile: File): Pair<Int, Int>? {
        if (gif.frames.isEmpty() || gif.width <= 0 || gif.height <= 0) return null

        val srcLong = max(gif.width, gif.height)
        val scale = minOf(1f, MAX_LONG_EDGE_PX.toFloat() / srcLong.toFloat())
        val outW = (((gif.width * scale).roundToInt()) / 2 * 2).coerceAtLeast(16)
        val outH = (((gif.height * scale).roundToInt()) / 2 * 2).coerceAtLeast(16)

        val avgDelayMs = (gif.totalDurationMs / gif.frames.size).coerceAtLeast(33L)
        val fps = (1000L / avgDelayMs).toInt().coerceIn(5, 30)
        val bitrate = (outW * outH * 4).coerceIn(800_000, 4_000_000)

        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1

        try {
            val format = MediaFormat.createVideoFormat(MIME_TYPE, outW, outH).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
                )
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            codec = MediaCodec.createEncoderByType(MIME_TYPE)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val bufferInfo = MediaCodec.BufferInfo()
            val scaledArgb = IntArray(outW * outH)

            // Queue every frame at its cumulative presentation timestamp, plus a trailing hold frame.
            var ptsUs = 0L
            val totalFrames = gif.frames.size + 1
            for (frameIdx in 0 until totalFrames) {
                val frame = if (frameIdx < gif.frames.size) gif.frames[frameIdx] else gif.frames.last()
                scaleNearest(frame.argb, gif.width, gif.height, scaledArgb, outW, outH)

                val inputIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                if (inputIndex >= 0) {
                    val image = codec.getInputImage(inputIndex)
                    val inputBuffer = codec.getInputBuffer(inputIndex)
                    if (image != null) {
                        fillYuv420Image(image, scaledArgb, outW, outH)
                        codec.queueInputBuffer(inputIndex, 0, outW * outH * 3 / 2, ptsUs, 0)
                    } else if (inputBuffer != null) {
                        inputBuffer.clear()
                        fillI420Buffer(inputBuffer, scaledArgb, outW, outH)
                        codec.queueInputBuffer(inputIndex, 0, outW * outH * 3 / 2, ptsUs, 0)
                    }
                }

                if (frameIdx < gif.frames.size) {
                    ptsUs += frame.delayMs.toLong() * 1000L
                }

                val drained = drainEncoder(codec, muxer, bufferInfo, endOfStream = false, trackIndex = trackIndex, muxerStarted = muxerStarted)
                trackIndex = drained.first
                muxerStarted = drained.second
            }

            // Signal EOS
            val eosIndex = codec.dequeueInputBuffer(TIMEOUT_US)
            if (eosIndex >= 0) {
                codec.queueInputBuffer(eosIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            val finalDrain = drainEncoder(codec, muxer, bufferInfo, endOfStream = true, trackIndex = trackIndex, muxerStarted = muxerStarted)
            trackIndex = finalDrain.first
            muxerStarted = finalDrain.second

            return if (muxerStarted && outputFile.exists() && outputFile.length() > 0L) {
                outW to outH
            } else {
                null
            }
        } catch (_: Throwable) {
            runCatching { outputFile.delete() }
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }

    private fun drainEncoder(
        codec: MediaCodec,
        muxer: MediaMuxer,
        bufferInfo: MediaCodec.BufferInfo,
        endOfStream: Boolean,
        trackIndex: Int,
        muxerStarted: Boolean
    ): Pair<Int, Boolean> {
        var currentTrack = trackIndex
        var started = muxerStarted
        while (true) {
            val outIndex = codec.dequeueOutputBuffer(bufferInfo, if (endOfStream) TIMEOUT_US else 0L)
            when {
                outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) break
                }

                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!started) {
                        currentTrack = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        started = true
                    }
                }

                outIndex >= 0 -> {
                    val encoded = codec.getOutputBuffer(outIndex)
                    if (encoded != null && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0 && started) {
                        encoded.position(bufferInfo.offset)
                        encoded.limit(bufferInfo.offset + bufferInfo.size)
                        muxer.writeSampleData(currentTrack, encoded, bufferInfo)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        }
        return currentTrack to started
    }

    private fun scaleNearest(
        src: IntArray,
        srcW: Int,
        srcH: Int,
        dst: IntArray,
        dstW: Int,
        dstH: Int
    ) {
        if (srcW == dstW && srcH == dstH) {
            System.arraycopy(src, 0, dst, 0, minOf(src.size, dst.size))
            return
        }
        for (y in 0 until dstH) {
            val sy = ((y * srcH) / dstH).coerceIn(0, srcH - 1)
            val srcRow = sy * srcW
            val dstRow = y * dstW
            for (x in 0 until dstW) {
                val sx = ((x * srcW) / dstW).coerceIn(0, srcW - 1)
                dst[dstRow + x] = src[srcRow + sx]
            }
        }
    }

    private fun fillYuv420Image(image: Image, argb: IntArray, width: Int, height: Int) {
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixStride = vPlane.pixelStride

        for (y in 0 until height) {
            val argbRow = y * width
            val yBase = y * yRowStride
            val uvRow = y ushr 1
            val uBase = uvRow * uRowStride
            val vBase = uvRow * vRowStride

            for (x in 0 until width) {
                val c = argb[argbRow + x]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF

                val yVal = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(16, 235)
                yBuf.put(yBase + x * yPixStride, yVal.toByte())

                if ((y and 1) == 0 && (x and 1) == 0) {
                    val uVal = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(16, 240)
                    val vVal = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(16, 240)
                    val uvCol = x ushr 1
                    uBuf.put(uBase + uvCol * uPixStride, uVal.toByte())
                    vBuf.put(vBase + uvCol * vPixStride, vVal.toByte())
                }
            }
        }
    }

    private fun fillI420Buffer(buffer: java.nio.ByteBuffer, argb: IntArray, width: Int, height: Int) {
        val frameSize = width * height
        val uOffset = frameSize
        val vOffset = frameSize + (frameSize / 4)
        var uvIndex = 0
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val c = argb[row + x]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val yVal = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(16, 235)
                buffer.put(row + x, yVal.toByte())
                if ((y and 1) == 0 && (x and 1) == 0) {
                    val uVal = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(16, 240)
                    val vVal = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(16, 240)
                    buffer.put(uOffset + uvIndex, uVal.toByte())
                    buffer.put(vOffset + uvIndex, vVal.toByte())
                    uvIndex++
                }
            }
        }
    }
}
