package com.example.collagemaker.history

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.StatFs
import com.example.collagemaker.media.GifDecoder
import com.example.collagemaker.media.GifToMp4Encoder
import com.example.collagemaker.media.MediaMetadataHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

data class IngestedMediaAsset(
    val assetHash: String,
    val localFilePath: String,
    val mimeType: String,
    val widthPx: Int,
    val heightPx: Int,
    val byteSize: Long,
    val mediaType: SlotMediaType = SlotMediaType.IMAGE,
    val durationMs: Long = 0L,
    val hasAudio: Boolean = false
)

class DraftMediaStore(context: Context) {
    private val appContext = context.applicationContext
    private val mediaDir = File(appContext.filesDir, MEDIA_DIR_NAME).apply { mkdirs() }
    private val thumbnailsDir = File(appContext.filesDir, THUMBNAILS_DIR_NAME).apply { mkdirs() }

    /**
     * Streams a picked image or video URI into an atomic SHA-256 content-addressed file under
     * `filesDir/draft_media/<sha256>.img` / `.vid` for deduplication across slots & drafts.
     */
    suspend fun ingest(
        sourceUriString: String,
        hintMediaType: SlotMediaType? = null
    ): IngestedMediaAsset? = withContext(Dispatchers.IO) {
        if (!hasEnoughStorageHeadroom()) return@withContext null

        val existingLocal = if (sourceUriString.startsWith("/")) File(sourceUriString) else null
        if (existingLocal != null && existingLocal.exists() && existingLocal.length() > 0L) {
            return@withContext ingestLocalFile(existingLocal, hintMediaType)
        }

        val uri = Uri.parse(sourceUriString)
        val (classifiedType, resolvedMime) = MediaMetadataHelper.classifyMimeType(appContext, uri)
        val mediaType = hintMediaType ?: classifiedType
        val extension = if (mediaType == SlotMediaType.VIDEO) "vid" else "img"

        val tempFile = File(mediaDir, "tmp_${UUID.randomUUID()}.part")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L

            val inputStream = appContext.contentResolver.openInputStream(uri) ?: return@withContext null
            inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(STREAM_BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        totalBytes += read
                    }
                    output.fd.sync()
                }
            }

            if (totalBytes <= 0L) {
                tempFile.delete()
                return@withContext null
            }

            val hash = digest.digest().toHexString()
            val finalFile = File(mediaDir, "$hash.$extension")
            if (finalFile.exists() && finalFile.length() == totalBytes) {
                tempFile.delete()
            } else {
                if (finalFile.exists()) finalFile.delete()
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                }
            }

            if (mediaType == SlotMediaType.VIDEO) {
                val meta = MediaMetadataHelper.probeVideo(appContext, sourceUriString, finalFile.absolutePath)
                IngestedMediaAsset(
                    assetHash = hash,
                    localFilePath = finalFile.absolutePath,
                    mimeType = meta?.mimeType ?: resolvedMime ?: "video/mp4",
                    widthPx = meta?.widthPx ?: 0,
                    heightPx = meta?.heightPx ?: 0,
                    byteSize = finalFile.length(),
                    mediaType = SlotMediaType.VIDEO,
                    durationMs = meta?.durationMs ?: 0L,
                    hasAudio = meta?.hasAudio ?: false
                )
            } else {
                // Transcode animated GIFs to cached silent H.264 MP4 so they loop smoothly in preview & export.
                tryTranscodeAnimatedGif(hash, finalFile)?.let { return@withContext it }

                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(finalFile.absolutePath, boundsOpts)
                val mimeType = boundsOpts.outMimeType ?: resolvedMime ?: "image/jpeg"

                IngestedMediaAsset(
                    assetHash = hash,
                    localFilePath = finalFile.absolutePath,
                    mimeType = mimeType,
                    widthPx = boundsOpts.outWidth.coerceAtLeast(0),
                    heightPx = boundsOpts.outHeight.coerceAtLeast(0),
                    byteSize = finalFile.length(),
                    mediaType = SlotMediaType.IMAGE
                )
            }
        } catch (_: Throwable) {
            tempFile.delete()
            null
        }
    }

    private fun ingestLocalFile(file: File, hintMediaType: SlotMediaType?): IngestedMediaAsset? {
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(STREAM_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val hash = digest.digest().toHexString()
            val mediaType = hintMediaType
                ?: MediaMetadataHelper.classifyMimeType(appContext, Uri.fromFile(file)).first
            val extension = if (mediaType == SlotMediaType.VIDEO) "vid" else "img"
            val finalFile = File(mediaDir, "$hash.$extension")
            if (file.canonicalPath != finalFile.canonicalPath && !finalFile.exists()) {
                file.copyTo(finalFile, overwrite = true)
            }

            if (mediaType == SlotMediaType.VIDEO) {
                val meta = MediaMetadataHelper.probeVideo(appContext, Uri.fromFile(finalFile).toString(), finalFile.absolutePath)
                IngestedMediaAsset(
                    assetHash = hash,
                    localFilePath = finalFile.absolutePath,
                    mimeType = meta?.mimeType ?: "video/mp4",
                    widthPx = meta?.widthPx ?: 0,
                    heightPx = meta?.heightPx ?: 0,
                    byteSize = finalFile.length(),
                    mediaType = SlotMediaType.VIDEO,
                    durationMs = meta?.durationMs ?: 0L,
                    hasAudio = meta?.hasAudio ?: false
                )
            } else {
                tryTranscodeAnimatedGif(hash, finalFile)?.let { return@runCatching it }

                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(finalFile.absolutePath, boundsOpts)
                IngestedMediaAsset(
                    assetHash = hash,
                    localFilePath = finalFile.absolutePath,
                    mimeType = boundsOpts.outMimeType ?: "image/jpeg",
                    widthPx = boundsOpts.outWidth.coerceAtLeast(0),
                    heightPx = boundsOpts.outHeight.coerceAtLeast(0),
                    byteSize = finalFile.length(),
                    mediaType = SlotMediaType.IMAGE
                )
            }
        }.getOrNull()
    }

    private fun tryTranscodeAnimatedGif(hash: String, gifFile: File): IngestedMediaAsset? {
        if (gifFile.length() > MAX_GIF_BYTES) return null
        val header = ByteArray(6)
        val readHeader = runCatching {
            gifFile.inputStream().use { it.read(header) }
        }.getOrDefault(0)
        if (readHeader < 6 || !GifDecoder.isGifHeader(header)) return null

        val cachedMp4 = File(mediaDir, "${hash}_gif.mp4")
        if (cachedMp4.exists() && cachedMp4.length() > 0L) {
            val meta = MediaMetadataHelper.probeVideo(
                appContext,
                Uri.fromFile(cachedMp4).toString(),
                cachedMp4.absolutePath
            )
            if (meta != null && meta.widthPx > 0 && meta.heightPx > 0) {
                return IngestedMediaAsset(
                    assetHash = hash,
                    localFilePath = cachedMp4.absolutePath,
                    mimeType = "video/mp4",
                    widthPx = meta.widthPx,
                    heightPx = meta.heightPx,
                    byteSize = cachedMp4.length(),
                    mediaType = SlotMediaType.VIDEO,
                    durationMs = meta.durationMs,
                    hasAudio = false
                )
            }
        }

        val bytes = runCatching { gifFile.readBytes() }.getOrNull() ?: return null
        if (!GifDecoder.isAnimatedGif(bytes)) return null
        val decoded = GifDecoder.decode(bytes) ?: return null

        val tempMp4 = File(mediaDir, "tmp_gif_${UUID.randomUUID()}.mp4")
        val dims = GifToMp4Encoder.encode(decoded, tempMp4) ?: run {
            tempMp4.delete()
            return null
        }

        if (cachedMp4.exists()) cachedMp4.delete()
        if (!tempMp4.renameTo(cachedMp4)) {
            tempMp4.copyTo(cachedMp4, overwrite = true)
            tempMp4.delete()
        }

        return IngestedMediaAsset(
            assetHash = hash,
            localFilePath = cachedMp4.absolutePath,
            mimeType = "video/mp4",
            widthPx = dims.first,
            heightPx = dims.second,
            byteSize = cachedMp4.length(),
            mediaType = SlotMediaType.VIDEO,
            durationMs = decoded.totalDurationMs,
            hasAudio = false
        )
    }

    private fun hasEnoughStorageHeadroom(): Boolean {
        return runCatching {
            val stat = StatFs(appContext.filesDir.absolutePath)
            stat.availableBytes >= MIN_FREE_SPACE_BYTES
        }.getOrDefault(true)
    }

    suspend fun saveThumbnail(draftId: String, bitmap: Bitmap): String? = withContext(Dispatchers.IO) {
        val target = thumbnailFile(draftId)
        val temp = File(thumbnailsDir, "${draftId}_${UUID.randomUUID()}.part")
        try {
            FileOutputStream(temp).use { out ->
                val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
                if (!ok) {
                    temp.delete()
                    return@withContext null
                }
                out.fd.sync()
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            target.absolutePath
        } catch (_: Throwable) {
            temp.delete()
            null
        }
    }

    suspend fun copyThumbnail(sourcePath: String?, newDraftId: String): String? =
        withContext(Dispatchers.IO) {
            if (sourcePath.isNullOrBlank()) return@withContext null
            val source = File(sourcePath)
            if (!source.exists() || source.length() == 0L) return@withContext null
            val target = thumbnailFile(newDraftId)
            runCatching {
                source.copyTo(target, overwrite = true)
                target.absolutePath
            }.getOrNull()
        }

    suspend fun deleteThumbnail(path: String?) = withContext(Dispatchers.IO) {
        if (!path.isNullOrBlank()) {
            runCatching { File(path).delete() }
        }
    }

    suspend fun deleteMediaFile(path: String) = withContext(Dispatchers.IO) {
        runCatching { File(path).delete() }
    }

    private fun thumbnailFile(draftId: String): File = File(thumbnailsDir, "$draftId.jpg")

    private fun ByteArray.toHexString(): String {
        val chars = CharArray(size * 2)
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            chars[i * 2] = HEX_CHARS[v ushr 4]
            chars[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(chars)
    }

    companion object {
        private const val MEDIA_DIR_NAME = "draft_media"
        private const val THUMBNAILS_DIR_NAME = "draft_thumbnails"
        private const val STREAM_BUFFER_SIZE = 64 * 1024
        private const val MIN_FREE_SPACE_BYTES = 128L * 1024L * 1024L
        private const val MAX_GIF_BYTES = 24L * 1024L * 1024L
        private val HEX_CHARS = "0123456789abcdef".toCharArray()
    }
}
