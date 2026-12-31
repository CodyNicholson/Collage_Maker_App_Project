package com.example.collagemaker.media

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.util.LruCache
import kotlin.math.abs

data class PreviewCacheKey(
    val mediaKey: String,
    val bucketPx: Int
)

class PreviewBitmapCache {

    private val maxBytes: Long = (Runtime.getRuntime().maxMemory() / 8L)
        .coerceIn(MIN_CACHE_BYTES, MAX_CACHE_BYTES)
    private val maxSizeKb: Int = (maxBytes / 1024L).toInt().coerceAtLeast(1)

    private val cache = object : LruCache<PreviewCacheKey, Bitmap>(maxSizeKb) {
        override fun sizeOf(key: PreviewCacheKey, value: Bitmap): Int {
            return (value.allocationByteCount / 1024).coerceAtLeast(1)
        }

        // Never call bitmap.recycle() here: Compose RenderThread may still hold a frame reference.
    }

    fun get(key: PreviewCacheKey): Bitmap? {
        val bmp = cache.get(key)
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    fun put(key: PreviewCacheKey, bitmap: Bitmap) {
        if (!bitmap.isRecycled) {
            cache.put(key, bitmap)
        }
    }

    /**
     * Returns the exact bucket match if present, otherwise the closest cached bucket
     * for [mediaKey] (preferring equal/larger resolution on ties) to prevent blank flicker.
     */
    fun getBestAvailable(mediaKey: String, preferredBucket: Int): Bitmap? {
        get(PreviewCacheKey(mediaKey, preferredBucket))?.let { return it }
        val snapshot = cache.snapshot()
        var best: Bitmap? = null
        var bestDelta = Int.MAX_VALUE
        var bestBucket = -1
        for ((key, bitmap) in snapshot) {
            if (key.mediaKey != mediaKey || bitmap.isRecycled) continue
            val delta = abs(key.bucketPx - preferredBucket)
            val isBetter = delta < bestDelta || (delta == bestDelta && key.bucketPx > bestBucket)
            if (isBetter) {
                best = bitmap
                bestDelta = delta
                bestBucket = key.bucketPx
            }
        }
        return best
    }

    @Suppress("DEPRECATION")
    fun onTrimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> cache.evictAll()
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE -> cache.trimToSize(maxSizeKb / 2)
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> cache.trimToSize((maxSizeKb * 3) / 4)
        }
    }

    fun evictAll() {
        cache.evictAll()
    }

    companion object {
        private const val MIN_CACHE_BYTES = 16L * 1024L * 1024L
        private const val MAX_CACHE_BYTES = 48L * 1024L * 1024L
    }
}
