package com.example.collagemaker.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.webkit.MimeTypeMap
import com.example.collagemaker.history.SlotMedia
import com.example.collagemaker.history.SlotMediaType
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

data class ProbedMediaMetadata(
    val mediaType: SlotMediaType,
    val mimeType: String,
    val widthPx: Int,
    val heightPx: Int,
    val durationMs: Long,
    val hasAudio: Boolean
)

object MediaMetadataHelper {

    private val VIDEO_EXTENSIONS = setOf("mp4", "mov", "m4v", "mkv", "webm", "3gp", "3gpp", "ts", "mts", "avi")

    fun isGifUri(context: Context, uri: Uri): Boolean {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        if (mime.equals("image/gif", ignoreCase = true)) return true
        val path = uri.toString().substringBefore('?').lowercase()
        return path.endsWith(".gif")
    }

    fun classifyMimeType(
        context: Context,
        uri: Uri
    ): Pair<SlotMediaType, String?> {
        val resolved = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        if (resolved != null) {
            return when {
                resolved.startsWith("video/", ignoreCase = true) -> SlotMediaType.VIDEO to resolved
                resolved.startsWith("image/", ignoreCase = true) -> SlotMediaType.IMAGE to resolved
                else -> guessFromExtension(uri.toString()) to resolved
            }
        }
        val ext = MimeTypeMap.getFileExtensionFromUrl(uri.toString())?.lowercase()
        val guessedMime = ext?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
        val mediaType = when {
            guessedMime?.startsWith("video/", ignoreCase = true) == true -> SlotMediaType.VIDEO
            ext in VIDEO_EXTENSIONS -> SlotMediaType.VIDEO
            else -> SlotMediaType.IMAGE
        }
        return mediaType to guessedMime
    }

    fun probeVideo(
        context: Context,
        sourceUri: String,
        localFilePath: String? = null
    ): ProbedMediaMetadata? {
        val retriever = MediaMetadataRetriever()
        return try {
            val localFile = localFilePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
            if (localFile != null) {
                retriever.setDataSource(localFile.absolutePath)
            } else {
                retriever.setDataSource(context.applicationContext, Uri.parse(sourceUri))
            }

            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                .equals("yes", ignoreCase = true)
            val mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE) ?: "video/mp4"

            // Swap dimensions for 90°/270° rotated videos so framing math matches display orientation.
            val swapped = rotation == 90 || rotation == 270
            val displayW = if (swapped) rawH else rawW
            val displayH = if (swapped) rawW else rawH

            ProbedMediaMetadata(
                mediaType = SlotMediaType.VIDEO,
                mimeType = mime,
                widthPx = displayW.coerceAtLeast(0),
                heightPx = displayH.coerceAtLeast(0),
                durationMs = durationMs.coerceAtLeast(0L),
                hasAudio = hasAudio
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun extractVideoFrame(
        context: Context,
        media: SlotMedia,
        timeUs: Long = media.trimStartMs.coerceAtLeast(0L) * 1000L,
        maxLongEdgePx: Int = 1024
    ): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            val localFile = media.localFilePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
            if (localFile != null) {
                retriever.setDataSource(localFile.absolutePath)
            } else {
                retriever.setDataSource(context.applicationContext, Uri.parse(media.sourceUri))
            }

            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val swapped = rotation == 90 || rotation == 270
            val dispW = if (swapped) rawH else rawW
            val dispH = if (swapped) rawW else rawH

            val frame = if (dispW > 0 && dispH > 0 && maxLongEdgePx > 0) {
                val srcLong = max(dispW, dispH)
                val scale = minOf(1f, maxLongEdgePx.toFloat() / srcLong.toFloat())
                val dstW = (dispW * scale).roundToInt().coerceAtLeast(1)
                val dstH = (dispH * scale).roundToInt().coerceAtLeast(1)
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    dstW,
                    dstH
                )
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
            frame ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun guessFromExtension(path: String): SlotMediaType {
        val ext = path.substringAfterLast('.', "").substringBefore('?').lowercase()
        return if (ext in VIDEO_EXTENSIONS) SlotMediaType.VIDEO else SlotMediaType.IMAGE
    }
}
