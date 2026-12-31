package com.example.collagemaker.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import com.example.collagemaker.history.SlotMedia
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.roundToInt

class PreviewImageLoader(
    context: Context,
    private val cache: PreviewBitmapCache
) {
    private val appContext = context.applicationContext

    @OptIn(ExperimentalCoroutinesApi::class)
    private val decodeDispatcher = Dispatchers.IO.limitedParallelism(MAX_CONCURRENT_DECODES)
    private val loaderScope = CoroutineScope(SupervisorJob() + decodeDispatcher)
    private val inFlight = ConcurrentHashMap<PreviewCacheKey, Deferred<Bitmap?>>()

    fun getBestCached(media: SlotMedia, requestedLongEdgePx: Int): Bitmap? {
        val bucket = PreviewSizeBucketer.bucketFor(requestedLongEdgePx)
        return cache.getBestAvailable(media.preferredModelKey, bucket)
            ?: if (media.sourceUri != media.preferredModelKey) {
                cache.getBestAvailable(media.sourceUri, bucket)
            } else {
                null
            }
    }

    suspend fun load(
        media: SlotMedia,
        requestedLongEdgePx: Int
    ): Bitmap? {
        val bucket = PreviewSizeBucketer.bucketFor(requestedLongEdgePx)
        val key = PreviewCacheKey(media.preferredModelKey, bucket)

        cache.get(key)?.let { return it }

        val deferred = inFlight.computeIfAbsent(key) {
            loaderScope.async {
                try {
                    val decoded = decodeMedia(media, bucket)
                    if (decoded != null) {
                        cache.put(key, decoded)
                    }
                    decoded
                } finally {
                    inFlight.remove(key)
                }
            }
        }
        return deferred.await()
    }

    private fun decodeMedia(media: SlotMedia, bucketLongEdge: Int): Bitmap? {
        if (media.isVideo) {
            return MediaMetadataHelper.extractVideoFrame(
                context = appContext,
                media = media,
                timeUs = media.trimStartMs.coerceAtLeast(0L) * 1000L,
                maxLongEdgePx = bucketLongEdge
            )
        }

        val localFile = media.localFilePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        val source = if (localFile != null) {
            ImageDecoder.createSource(localFile)
        } else {
            runCatching {
                ImageDecoder.createSource(appContext.contentResolver, Uri.parse(media.sourceUri))
            }.getOrNull() ?: return null
        }

        return runCatching {
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_DEFAULT
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                decoder.setMemorySizePolicy(ImageDecoder.MEMORY_POLICY_LOW_RAM)

                val srcW = info.size.width.coerceAtLeast(1)
                val srcH = info.size.height.coerceAtLeast(1)
                val srcLong = max(srcW, srcH)
                if (srcLong > bucketLongEdge) {
                    val scale = bucketLongEdge.toFloat() / srcLong.toFloat()
                    val dstW = (srcW * scale).roundToInt().coerceAtLeast(1)
                    val dstH = (srcH * scale).roundToInt().coerceAtLeast(1)
                    decoder.setTargetSize(dstW, dstH)
                }
            }
        }.getOrNull()
    }

    companion object {
        private const val MAX_CONCURRENT_DECODES = 3
    }
}
