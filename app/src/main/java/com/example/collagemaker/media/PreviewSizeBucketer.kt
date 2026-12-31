package com.example.collagemaker.media

object PreviewSizeBucketer {
    val BUCKETS: IntArray = intArrayOf(256, 512, 768, 1024, 1536)

    fun bucketFor(requestedLongEdgePx: Int): Int {
        val target = requestedLongEdgePx.coerceAtLeast(1)
        for (bucket in BUCKETS) {
            if (target <= bucket) return bucket
        }
        return BUCKETS.last()
    }
}
