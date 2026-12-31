package com.example.collagemaker.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.graphics.withSave
import com.example.collagemaker.canvas.CellMatrixEngine
import com.example.collagemaker.canvas.toAndroidMatrix
import com.example.collagemaker.history.CollageDocument
import com.example.collagemaker.layout.CollageLayoutResolver
import com.example.collagemaker.layout.LayoutTemplateRepository
import com.example.collagemaker.layout.toAndroidPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class CollageExporter(
    context: Context,
    private val layoutRepository: LayoutTemplateRepository,
    private val cellDecoder: ExportCellDecoder = ExportCellDecoder(context)
) {
    private val appContext = context.applicationContext

    suspend fun export(
        document: CollageDocument,
        config: ExportConfig,
        onProgress: (Float) -> Unit = {}
    ): ExportResult = withContext(Dispatchers.IO) {
        try {
            exportWithTier(
                document = document,
                tier = config.tier,
                config = config,
                usedOomFallback = false,
                onProgress = onProgress
            )
        } catch (oom: OutOfMemoryError) {
            if (config.tier == ExportQualityTier.ULTRA_HD) {
                System.gc()
                try {
                    exportWithTier(
                        document = document,
                        tier = ExportQualityTier.HD,
                        config = config,
                        usedOomFallback = true,
                        onProgress = onProgress
                    )
                } catch (retryOom: OutOfMemoryError) {
                    ExportResult.Failure("Not enough memory to export collage.", retryOom)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    ExportResult.Failure(t.message ?: "Export failed after fallback.", t)
                }
            } else {
                ExportResult.Failure("Not enough memory to export collage.", oom)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            ExportResult.Failure(t.message ?: "Export failed.", t)
        }
    }

    private suspend fun exportWithTier(
        document: CollageDocument,
        tier: ExportQualityTier,
        config: ExportConfig,
        usedOomFallback: Boolean,
        onProgress: (Float) -> Unit
    ): ExportResult {
        val (outW, outH) = document.aspectRatio.dimensionsForLongEdge(tier.longEdgePx)
        val template = layoutRepository.resolveTemplate(
            templateId = document.templateId,
            photoCount = document.photoCount.coerceAtLeast(1),
            aspectRatio = document.aspectRatio
        )
        val resolved = CollageLayoutResolver.resolve(
            template = template,
            canvasWidth = outW.toFloat(),
            canvasHeight = outH.toFloat(),
            style = document.style,
            splitWeightOverrides = document.splitWeightOverrides,
            polygonVertexOverrides = document.polygonVertexOverrides
        )

        var outputBitmap: Bitmap? = null
        var pendingUri: Uri? = null

        try {
            outputBitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(outputBitmap)
            drawBackdrop(canvas, outW.toFloat(), outH.toFloat(), document.background)

            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val matrix = Matrix()
            val clipPath = Path()
            val totalCells = resolved.cells.size.coerceAtLeast(1)

            // Single-cell residency invariant: decode -> clip -> draw -> recycle immediately.
            resolved.cells.forEachIndexed { index, cell ->
                coroutineContext.ensureActive()
                val media = document.slotMedia.getOrNull(cell.slotIndex)
                if (media != null) {
                    val transform = document.transformFor(cell.slotIndex)
                    var cellBitmap: Bitmap? = null
                    try {
                        cellBitmap = cellDecoder.decodeForExport(media, cell.bounds, transform)
                        if (cellBitmap != null && !cellBitmap.isRecycled) {
                            val m2d = CellMatrixEngine.buildMatrix(
                                transform = transform,
                                cellRect = cell.bounds,
                                bitmapWidth = cellBitmap.width.toFloat(),
                                bitmapHeight = cellBitmap.height.toFloat()
                            )
                            m2d.toAndroidMatrix(matrix)
                            cell.shape.toAndroidPath(clipPath)
                            canvas.withSave {
                                clipPath(clipPath)
                                drawBitmap(cellBitmap, matrix, paint)
                            }
                        }
                    } finally {
                        if (cellBitmap != null && !cellBitmap.isRecycled) {
                            cellBitmap.recycle()
                        }
                    }
                }
                onProgress(((index + 1).toFloat() / totalCells.toFloat()) * 0.85f)
            }

            coroutineContext.ensureActive()

            val resolver = appContext.contentResolver
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val displayName = "Collage_${timestamp}_${outW}x${outH}.${config.format.extension}"

            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, config.format.mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, RELATIVE_EXPORT_PATH)
                put(MediaStore.Images.Media.WIDTH, outW)
                put(MediaStore.Images.Media.HEIGHT, outH)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }

            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Unable to create MediaStore entry.")
            pendingUri = uri

            val quality = config.quality.coerceIn(1, 100)
            val compressOk = resolver.openOutputStream(uri)?.use { stream ->
                outputBitmap.compress(config.format.toCompressFormat(), quality, stream)
            } ?: false
            if (!compressOk) {
                throw IOException("Failed to write encoded image to MediaStore.")
            }

            coroutineContext.ensureActive()

            val finishValues = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(uri, finishValues, null, null)
            pendingUri = null

            onProgress(1f)

            return ExportResult.Success(
                contentUri = uri,
                widthPx = outW,
                heightPx = outH,
                tierUsed = tier,
                usedOomFallback = usedOomFallback,
                mimeType = config.format.mimeType
            )
        } catch (t: Throwable) {
            val uriToDelete = pendingUri
            if (uriToDelete != null) {
                withContext(NonCancellable) {
                    runCatching {
                        appContext.contentResolver.delete(uriToDelete, null, null)
                    }
                }
            }
            throw t
        } finally {
            if (outputBitmap != null && !outputBitmap.isRecycled) {
                outputBitmap.recycle()
            }
        }
    }

    private fun drawBackdrop(
        canvas: Canvas,
        width: Float,
        height: Float,
        background: CollageBackground
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        when (background) {
            is CollageBackground.Solid -> paint.color = background.argb.toInt()
            is CollageBackground.LinearGradient -> {
                val rad = Math.toRadians(background.angleDegrees.toDouble())
                val dx = cos(rad).toFloat()
                val dy = sin(rad).toFloat()
                val halfDiag = hypot(width, height) * 0.5f
                val cx = width * 0.5f
                val cy = height * 0.5f
                paint.shader = LinearGradient(
                    cx - dx * halfDiag,
                    cy - dy * halfDiag,
                    cx + dx * halfDiag,
                    cy + dy * halfDiag,
                    background.startArgb.toInt(),
                    background.endArgb.toInt(),
                    Shader.TileMode.CLAMP
                )
            }
        }
        canvas.drawRect(0f, 0f, width, height, paint)
    }

    companion object {
        val RELATIVE_EXPORT_PATH: String = "${Environment.DIRECTORY_PICTURES}/CollageMaker"
    }
}
