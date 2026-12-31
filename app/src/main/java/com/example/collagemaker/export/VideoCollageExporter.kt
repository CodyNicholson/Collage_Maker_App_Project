package com.example.collagemaker.export

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult as Media3ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.example.collagemaker.history.CollageDocument
import com.example.collagemaker.layout.LayoutTemplateRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@UnstableApi
class VideoCollageExporter(
    context: Context,
    layoutRepository: LayoutTemplateRepository
) {
    private val appContext = context.applicationContext
    private val compositionBuilder = VideoCompositionBuilder(appContext, layoutRepository)
    private val exportDir = File(appContext.cacheDir, "video_exports").apply { mkdirs() }

    suspend fun export(
        document: CollageDocument,
        config: VideoExportConfig,
        onProgress: (Float) -> Unit = {}
    ): ExportResult = withContext(Dispatchers.IO) {
        try {
            exportWithTier(document, config, config.tier, usedOomFallback = false, onProgress = onProgress)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            if (config.tier == VideoResolutionTier.ULTRA_HD_4K) {
                System.gc()
                try {
                    exportWithTier(
                        document = document,
                        config = config.copy(tier = VideoResolutionTier.FULL_HD_1080P),
                        tier = VideoResolutionTier.FULL_HD_1080P,
                        usedOomFallback = true,
                        onProgress = onProgress
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (retryErr: Throwable) {
                    ExportResult.Failure(retryErr.message ?: "Video export failed.", retryErr)
                }
            } else {
                ExportResult.Failure(t.message ?: "Video export failed.", t)
            }
        }
    }

    private suspend fun exportWithTier(
        document: CollageDocument,
        config: VideoExportConfig,
        tier: VideoResolutionTier,
        usedOomFallback: Boolean,
        onProgress: (Float) -> Unit
    ): ExportResult {
        val (outW, outH) = document.aspectRatio.videoDimensionsForLongEdge(tier.longEdgePx)
        val plan = VideoTimelinePlanner.plan(
            document = document,
            policy = config.durationPolicy,
            muteAllAudio = config.muteAllAudio
        )
        if (plan.slotPlans.isEmpty()) {
            return ExportResult.Failure("No video clips found in collage.")
        }

        // Chunk video slots (<= 4 per pass) to stay safely under hardware MediaCodec decoder limits.
        val chunks = plan.slotPlans.chunked(MAX_CONCURRENT_VIDEO_DECODERS)
        val intermediateFiles = ArrayList<File>(chunks.size)
        var pendingUri: Uri? = null

        try {
            var currentBaseVideo: File? = null
            chunks.forEachIndexed { passIndex, chunk ->
                val isFirstPass = passIndex == 0
                val passOutput = File(exportDir, "pass_${passIndex}_${UUID.randomUUID()}.mp4")
                intermediateFiles.add(passOutput)

                val built = compositionBuilder.build(
                    document = document,
                    plan = plan,
                    slotBatch = chunk,
                    outW = outW,
                    outH = outH,
                    frameRate = config.frameRate,
                    baseVideoFile = currentBaseVideo,
                    includePhotosInBase = isFirstPass,
                    muteAllAudio = config.muteAllAudio
                )
                try {
                    runTransformerPass(
                        composition = built.composition,
                        outputPath = passOutput.absolutePath,
                        codecMimeType = config.codec.mimeType
                    ) { passProgress ->
                        val total = (passIndex + passProgress) / chunks.size.toFloat()
                        onProgress((total * 0.9f).coerceIn(0f, 0.9f))
                    }
                } finally {
                    built.cleanup()
                }
                currentBaseVideo = passOutput
            }

            val finalFile = currentBaseVideo ?: throw IOException("Video export produced no output file.")

            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val displayName = "Collage_${timestamp}_${outW}x${outH}.mp4"
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, RELATIVE_EXPORT_PATH)
                put(MediaStore.Video.Media.WIDTH, outW)
                put(MediaStore.Video.Media.HEIGHT, outH)
                put(MediaStore.Video.Media.DURATION, plan.totalDurationMs)
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }

            val resolver = appContext.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Unable to create MediaStore video entry.")
            pendingUri = uri

            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(finalFile).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: throw IOException("Unable to open output stream for video.")

            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) },
                null,
                null
            )
            pendingUri = null
            onProgress(1f)

            return ExportResult.Success(
                contentUri = uri,
                widthPx = outW,
                heightPx = outH,
                tierUsed = if (tier == VideoResolutionTier.ULTRA_HD_4K) ExportQualityTier.ULTRA_HD else ExportQualityTier.HD,
                usedOomFallback = usedOomFallback,
                mimeType = "video/mp4"
            )
        } catch (t: Throwable) {
            val uriToDelete = pendingUri
            if (uriToDelete != null) {
                withContext(NonCancellable) {
                    runCatching { appContext.contentResolver.delete(uriToDelete, null, null) }
                }
            }
            throw t
        } finally {
            for (file in intermediateFiles) {
                runCatching { file.delete() }
            }
        }
    }

    private suspend fun runTransformerPass(
        composition: Composition,
        outputPath: String,
        codecMimeType: String,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.Main) {
        val progressHolder = ProgressHolder()
        val transformer = Transformer.Builder(appContext)
            .setVideoMimeType(codecMimeType)
            .build()

        val pollJob = launch {
            while (isActive) {
                val state = transformer.getProgress(progressHolder)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress((progressHolder.progress / 100f).coerceIn(0f, 1f))
                }
                delay(100L)
            }
        }

        try {
            suspendCancellableCoroutine<Unit> { cont ->
                transformer.addListener(object : Transformer.Listener {
                    override fun onCompleted(
                        composition: Composition,
                        exportResult: Media3ExportResult
                    ) {
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: Media3ExportResult,
                        exportException: ExportException
                    ) {
                        if (cont.isActive) cont.resumeWithException(exportException)
                    }
                })

                cont.invokeOnCancellation {
                    transformer.cancel()
                }
                transformer.start(composition, outputPath)
            }
            onProgress(1f)
        } finally {
            pollJob.cancel()
        }
    }

    companion object {
        val RELATIVE_EXPORT_PATH: String = "${Environment.DIRECTORY_MOVIES}/CollageMaker"
        private const val MAX_CONCURRENT_VIDEO_DECODERS = 4
    }
}
