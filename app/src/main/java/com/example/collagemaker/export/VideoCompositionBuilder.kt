package com.example.collagemaker.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.net.Uri
import androidx.core.graphics.withSave
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.VideoCompositorSettings
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.example.collagemaker.canvas.CellMatrixEngine
import com.example.collagemaker.canvas.toAndroidMatrix
import com.example.collagemaker.history.CollageDocument
import com.example.collagemaker.history.SlotMedia
import com.example.collagemaker.layout.CollageLayoutResolver
import com.example.collagemaker.layout.LayoutTemplateRepository
import com.example.collagemaker.layout.ResolvedLayout
import com.example.collagemaker.layout.toAndroidPath
import com.example.collagemaker.media.MediaMetadataHelper
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@UnstableApi
class BuiltComposition(
    val composition: Composition,
    val totalDurationMs: Long,
    val widthPx: Int,
    val heightPx: Int,
    private val tempFiles: List<File>
) {
    fun cleanup() {
        for (file in tempFiles) {
            runCatching { file.delete() }
        }
    }
}

/**
 * Shared Media3 [Composition] builder used by both live `CompositionPlayer` preview
 * and multi-pass `Transformer` export so video framing, masks, HDR-to-SDR tone mapping,
 * looping, and audio mixing match identically.
 *
 * NOTE: Media3's `DefaultCompositorGlProgram.drawFrame` draws inputs in reverse order
 * (`size - 1` down to `0`, so index `0` is on TOP and the LAST index is on BOTTOM):
 * - Pass 1 / Live Preview (`baseVideoFile == null`): Sequence `0` is the static backdrop + photos
 *   layer with anti-aliased **transparent cutouts (`PorterDuff.Mode.CLEAR`)** punched for every
 *   video/GIF cell so Sequence `0` drives total duration while revealing all live clips underneath.
 * - Pass 2+ (`baseVideoFile != null`): The new video batch occupies Sequences `0..M-1` (transparent
 *   outside each cell mask) and the opaque prior-pass MP4 sits LAST (bottom layer).
 */
@UnstableApi
class VideoCompositionBuilder(
    context: Context,
    private val layoutRepository: LayoutTemplateRepository,
    private val imageCellDecoder: ExportCellDecoder = ExportCellDecoder(context)
) {
    private val appContext = context.applicationContext
    private val tempDir = File(appContext.cacheDir, "video_tmp").apply { mkdirs() }

    fun build(
        document: CollageDocument,
        plan: VideoTimelinePlan,
        slotBatch: List<VideoSlotPlan>,
        outW: Int,
        outH: Int,
        frameRate: Int,
        baseVideoFile: File? = null,
        includePhotosInBase: Boolean = true,
        muteAllAudio: Boolean = false
    ): BuiltComposition {
        val tempFiles = ArrayList<File>()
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

        val sequences = ArrayList<EditedMediaItemSequence>(slotBatch.size + 1)

        if (baseVideoFile == null) {
            // Pass 1 / Live Preview: Sequence 0 = backdrop + static photos with transparent video cutouts.
            val basePng = renderStaticBaseLayerPng(
                document = document,
                resolved = resolved,
                outW = outW,
                outH = outH,
                includePhotos = includePhotosInBase,
                videoCutoutSlots = document.slotMedia
                    .mapIndexedNotNull { idx, m -> if (m.isVideo) idx else null }
                    .toSet()
            )
            tempFiles.add(basePng)
            val durationMs = plan.totalDurationMs.coerceAtLeast(500L)
            val baseMediaItem = MediaItem.Builder()
                .setUri(Uri.fromFile(basePng))
                .setMimeType(MimeTypes.IMAGE_PNG)
                .setImageDurationMs(durationMs)
                .build()
            val editedBase = EditedMediaItem.Builder(baseMediaItem)
                .setDurationUs(durationMs * 1000L)
                .setFrameRate(frameRate)
                .setRemoveAudio(true)
                .build()
            sequences.add(
                EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_VIDEO))
                    .addItem(editedBase)
                    .build()
            )

            // Sequences 1..K: Video / GIF cells drawn underneath the cutout stencil.
            for (slotPlan in slotBatch) {
                buildVideoSequence(
                    document = document,
                    resolved = resolved,
                    plan = plan,
                    slotPlan = slotPlan,
                    outW = outW,
                    outH = outH,
                    frameRate = frameRate,
                    muteAllAudio = muteAllAudio,
                    isPrimarySequence = false,
                    tempFiles = tempFiles
                )?.let { sequences.add(it) }
            }
        } else {
            // Pass 2+: Place new masked video batch on TOP (indices 0..M-1)
            // and opaque prior-pass baseVideoFile at the BOTTOM (last index).
            slotBatch.forEachIndexed { batchIdx, slotPlan ->
                buildVideoSequence(
                    document = document,
                    resolved = resolved,
                    plan = plan,
                    slotPlan = slotPlan,
                    outW = outW,
                    outH = outH,
                    frameRate = frameRate,
                    muteAllAudio = muteAllAudio,
                    isPrimarySequence = batchIdx == 0,
                    tempFiles = tempFiles
                )?.let { sequences.add(it) }
            }

            if (baseVideoFile.exists()) {
                val baseItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(baseVideoFile)))
                    .setRemoveAudio(muteAllAudio)
                    .build()
                val baseTracks = if (muteAllAudio) {
                    setOf(C.TRACK_TYPE_VIDEO)
                } else {
                    setOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO)
                }
                sequences.add(
                    EditedMediaItemSequence.Builder(baseTracks)
                        .addItem(baseItem)
                        .build()
                )
            }
        }

        val compositorSettings = object : VideoCompositorSettings {
            override fun getOutputSize(inputSizes: List<Size>): Size = Size(outW, outH)

            override fun getOverlaySettings(
                inputId: Int,
                presentationTimeUs: Long
            ) = StaticOverlaySettings.Builder().build()
        }

        val composition = Composition.Builder(sequences)
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .setVideoCompositorSettings(compositorSettings)
            .build()

        return BuiltComposition(
            composition = composition,
            totalDurationMs = plan.totalDurationMs,
            widthPx = outW,
            heightPx = outH,
            tempFiles = tempFiles
        )
    }

    private fun buildVideoSequence(
        document: CollageDocument,
        resolved: ResolvedLayout,
        plan: VideoTimelinePlan,
        slotPlan: VideoSlotPlan,
        outW: Int,
        outH: Int,
        frameRate: Int,
        muteAllAudio: Boolean,
        isPrimarySequence: Boolean,
        tempFiles: MutableList<File>
    ): EditedMediaItemSequence? {
        val media = document.slotMedia.getOrNull(slotPlan.slotIndex) ?: return null
        val cell = resolved.cellForSlot(slotPlan.slotIndex) ?: return null
        val transform = document.transformFor(slotPlan.slotIndex)
        val mediaUri = resolvePlayableUri(media)

        val audioProcessors: List<AudioProcessor> = if (!muteAllAudio && slotPlan.includeAudio) {
            listOf(buildGainAudioProcessor(slotPlan.gain))
        } else {
            emptyList()
        }

        val videoEffects = listOf(
            CellFramingGlEffect(
                cell = cell,
                transform = transform,
                outputWidth = outW,
                outputHeight = outH
            )
        )

        val trackTypes = if (!muteAllAudio && slotPlan.includeAudio) {
            setOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO)
        } else {
            setOf(C.TRACK_TYPE_VIDEO)
        }

        val seqBuilder = EditedMediaItemSequence.Builder(trackTypes)
        val clipDurationMs = (slotPlan.clipEndMs - slotPlan.clipStartMs)
            .coerceAtLeast(media.effectiveDurationMs)
            .coerceAtLeast(200L)

        fun buildItem(startMs: Long, endMs: Long, itemDurMs: Long): EditedMediaItem {
            val clipConfig = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(startMs.coerceAtLeast(0L))
                .apply {
                    if (media.durationMs > 0L && endMs in (startMs + 1L)..media.durationMs) {
                        setEndPositionMs(endMs)
                    }
                }
                .build()
            val videoMediaItem = MediaItem.Builder()
                .setUri(mediaUri)
                .setClippingConfiguration(clipConfig)
                .build()
            return EditedMediaItem.Builder(videoMediaItem)
                .setDurationUs(itemDurMs * 1000L)
                .setRemoveAudio(muteAllAudio || !slotPlan.includeAudio)
                .setEffects(Effects(audioProcessors, videoEffects))
                .build()
        }

        if (isPrimarySequence && slotPlan.loop) {
            // Sequence 0 cannot use setIsLooping(true) in Media3; repeat explicitly to match totalDurationMs.
            val repeatCount = ceil(plan.totalDurationMs.toDouble() / clipDurationMs.toDouble()).toInt().coerceAtLeast(1)
            var remainingMs = plan.totalDurationMs
            for (r in 0 until repeatCount) {
                val segMs = minOf(clipDurationMs, remainingMs).coerceAtLeast(50L)
                val segEnd = slotPlan.clipStartMs + segMs
                seqBuilder.addItem(buildItem(slotPlan.clipStartMs, segEnd, segMs))
                remainingMs -= segMs
                if (remainingMs <= 0L) break
            }
        } else {
            seqBuilder.addItem(buildItem(slotPlan.clipStartMs, slotPlan.clipEndMs, clipDurationMs))
            if (slotPlan.loop) {
                seqBuilder.setIsLooping(true)
            } else if (slotPlan.freezeTailMs > 33L) {
                val lastFramePng = extractLastFramePng(media, slotPlan.clipEndMs, outW, outH)
                if (lastFramePng != null) {
                    tempFiles.add(lastFramePng)
                    val freezeItem = EditedMediaItem.Builder(
                        MediaItem.Builder()
                            .setUri(Uri.fromFile(lastFramePng))
                            .setMimeType(MimeTypes.IMAGE_PNG)
                            .setImageDurationMs(slotPlan.freezeTailMs)
                            .build()
                    )
                        .setDurationUs(slotPlan.freezeTailMs * 1000L)
                        .setFrameRate(frameRate)
                        .setRemoveAudio(true)
                        .setEffects(Effects(emptyList(), videoEffects))
                        .build()
                    seqBuilder.addItem(freezeItem)
                }
            }
        }

        return seqBuilder.build()
    }

    private fun buildGainAudioProcessor(gain: Float): AudioProcessor {
        val g = gain.coerceIn(0f, 1f)
        return ChannelMixingAudioProcessor().apply {
            putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(2, 2).scaleBy(g))
            val monoToStereo = ChannelMixingMatrix(1, 2, floatArrayOf(g, g))
            putChannelMixingMatrix(monoToStereo)
            putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(1, 1).scaleBy(g))
        }
    }

    private fun resolvePlayableUri(media: SlotMedia): Uri {
        val localFile = media.localFilePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        return if (localFile != null) Uri.fromFile(localFile) else Uri.parse(media.sourceUri)
    }

    private fun renderStaticBaseLayerPng(
        document: CollageDocument,
        resolved: ResolvedLayout,
        outW: Int,
        outH: Int,
        includePhotos: Boolean,
        videoCutoutSlots: Set<Int>
    ): File {
        val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val outFile = File(tempDir, "base_${UUID.randomUUID()}.png")
        try {
            val canvas = Canvas(bitmap)
            drawBackdrop(canvas, outW.toFloat(), outH.toFloat(), document.background)

            val path = Path()

            if (includePhotos) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                val matrix = Matrix()

                for (cell in resolved.cells) {
                    val media = document.slotMedia.getOrNull(cell.slotIndex) ?: continue
                    if (media.isVideo) continue
                    val transform = document.transformFor(cell.slotIndex)
                    var photoBmp: Bitmap? = null
                    try {
                        photoBmp = runCatching {
                            imageCellDecoder.decodeForExport(media, cell.bounds, transform)
                        }.getOrNull() ?: decodeFallbackPhoto(media)

                        if (photoBmp != null && !photoBmp.isRecycled) {
                            val m2d = CellMatrixEngine.buildMatrix(
                                transform = transform,
                                cellRect = cell.bounds,
                                bitmapWidth = photoBmp.width.toFloat(),
                                bitmapHeight = photoBmp.height.toFloat()
                            )
                            m2d.toAndroidMatrix(matrix)
                            cell.shape.toAndroidPath(path)
                            canvas.withSave {
                                clipPath(path)
                                drawBitmap(photoBmp, matrix, paint)
                            }
                        }
                    } finally {
                        if (photoBmp != null && !photoBmp.isRecycled) {
                            photoBmp.recycle()
                        }
                    }
                }
            }

            // Punch transparent anti-aliased cutouts so live videos/GIFs underneath shine through.
            if (videoCutoutSlots.isNotEmpty()) {
                val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                    style = Paint.Style.FILL
                }
                for (cell in resolved.cells) {
                    if (cell.slotIndex in videoCutoutSlots) {
                        cell.shape.toAndroidPath(path)
                        canvas.drawPath(path, clearPaint)
                    }
                }
            }

            FileOutputStream(outFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally {
            bitmap.recycle()
        }
        return outFile
    }

    private fun decodeFallbackPhoto(media: SlotMedia): Bitmap? {
        val localFile = media.localFilePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        return runCatching {
            if (localFile != null) {
                BitmapFactory.decodeFile(localFile.absolutePath)
            } else {
                appContext.contentResolver.openInputStream(Uri.parse(media.sourceUri))?.use {
                    BitmapFactory.decodeStream(it)
                }
            }
        }.getOrNull()
    }

    private fun extractLastFramePng(
        media: SlotMedia,
        clipEndMs: Long,
        maxW: Int,
        maxH: Int
    ): File? {
        val timeUs = (clipEndMs - 50L).coerceAtLeast(0L) * 1000L
        val frame = MediaMetadataHelper.extractVideoFrame(
            context = appContext,
            media = media,
            timeUs = timeUs,
            maxLongEdgePx = maxOf(maxW, maxH)
        ) ?: return null
        val outFile = File(tempDir, "freeze_${UUID.randomUUID()}.png")
        return try {
            FileOutputStream(outFile).use { out ->
                frame.compress(Bitmap.CompressFormat.PNG, 95, out)
            }
            outFile
        } catch (_: Throwable) {
            outFile.delete()
            null
        } finally {
            if (!frame.isRecycled) frame.recycle()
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
}
