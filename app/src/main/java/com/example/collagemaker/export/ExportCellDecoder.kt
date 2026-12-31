package com.example.collagemaker.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import com.example.collagemaker.canvas.CellMatrixEngine
import com.example.collagemaker.canvas.CellTransform
import com.example.collagemaker.history.SlotMedia
import com.example.collagemaker.layout.CellRect
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Software-only, sRGB-normalized cell decoder for export.
 * Sizes each cell decode to exact rotation-aware `reqW / reqH * userScale`
 * (never upscaling > 1f) and caps pixels at [MAX_CELL_PIXELS].
 */
class ExportCellDecoder(context: Context) {
    private val appContext = context.applicationContext

    fun decodeForExport(
        media: SlotMedia,
        cellRect: CellRect,
        transform: CellTransform
    ): Bitmap? {
        val localFile = media.localFilePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        val source = if (localFile != null) {
            ImageDecoder.createSource(localFile)
        } else {
            runCatching {
                ImageDecoder.createSource(appContext.contentResolver, Uri.parse(media.sourceUri))
            }.getOrNull() ?: return null
        }

        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            decoder.isMutableRequired = false

            val srcW = info.size.width.coerceAtLeast(1)
            val srcH = info.size.height.coerceAtLeast(1)

            val metrics = CellMatrixEngine.computeFillMetrics(
                cellWidth = cellRect.width,
                cellHeight = cellRect.height,
                bitmapWidth = srcW.toFloat(),
                bitmapHeight = srcH.toFloat(),
                rotationDegrees = transform.rotationDegrees,
                scale = transform.scale
            )

            // Exact rotation-aware fill scale multiplied by user zoom, never upscaling beyond source size.
            val reqScale = max(
                metrics.reqWidth / srcW.toFloat(),
                metrics.reqHeight / srcH.toFloat()
            ) * transform.scale.coerceIn(CellTransform.MIN_SCALE, CellTransform.MAX_SCALE)

            var dstW = (srcW * min(1f, reqScale)).roundToInt().coerceAtLeast(1)
            var dstH = (srcH * min(1f, reqScale)).roundToInt().coerceAtLeast(1)

            val totalPixels = dstW.toLong() * dstH.toLong()
            if (totalPixels > MAX_CELL_PIXELS) {
                val capFactor = sqrt(MAX_CELL_PIXELS.toDouble() / totalPixels.toDouble()).toFloat()
                dstW = (dstW * capFactor).roundToInt().coerceAtLeast(1)
                dstH = (dstH * capFactor).roundToInt().coerceAtLeast(1)
            }

            if (dstW != srcW || dstH != srcH) {
                decoder.setTargetSize(dstW, dstH)
            }
        }
    }

    companion object {
        const val MAX_CELL_PIXELS = 12_000_000L
    }
}
