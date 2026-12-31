package com.example.collagemaker.export

import android.graphics.Bitmap
import android.net.Uri
import android.os.Build

enum class ExportFormat(
    val label: String,
    val mimeType: String,
    val extension: String,
    val supportsQuality: Boolean
) {
    JPEG("JPEG", "image/jpeg", "jpg", true),
    PNG("PNG", "image/png", "png", false),
    WEBP("WEBP", "image/webp", "webp", true);

    @Suppress("DEPRECATION")
    fun toCompressFormat(): Bitmap.CompressFormat = when (this) {
        JPEG -> Bitmap.CompressFormat.JPEG
        PNG -> Bitmap.CompressFormat.PNG
        WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }
    }
}

enum class ExportQualityTier(
    val label: String,
    val shortLabel: String,
    val longEdgePx: Int
) {
    HD("HD (2400 px)", "HD", 2400),
    ULTRA_HD("4K Ultra HD (3840 px)", "4K", 3840)
}

data class ExportConfig(
    val tier: ExportQualityTier = ExportQualityTier.HD,
    val format: ExportFormat = ExportFormat.JPEG,
    val quality: Int = 92
)

sealed interface ExportResult {
    data class Success(
        val contentUri: Uri,
        val widthPx: Int,
        val heightPx: Int,
        val tierUsed: ExportQualityTier,
        val usedOomFallback: Boolean,
        val mimeType: String
    ) : ExportResult

    data class Failure(
        val message: String,
        val cause: Throwable? = null
    ) : ExportResult
}
