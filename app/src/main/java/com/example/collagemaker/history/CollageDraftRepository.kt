package com.example.collagemaker.history

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.core.graphics.withSave
import com.example.collagemaker.canvas.CellMatrixEngine
import com.example.collagemaker.canvas.toAndroidMatrix
import com.example.collagemaker.export.CollageBackground
import com.example.collagemaker.export.VideoTimelinePlanner
import com.example.collagemaker.layout.CollageLayoutResolver
import com.example.collagemaker.layout.LayoutJson
import com.example.collagemaker.layout.LayoutTemplateRepository
import com.example.collagemaker.layout.toAndroidPath
import com.example.collagemaker.media.PreviewImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

data class SavedDraftResult(
    val draftId: String,
    val title: String,
    val updatedMediaBySourceUri: Map<String, SlotMedia>,
    val updatedDocument: CollageDocument
)

data class LoadedDraft(
    val draftId: String,
    val title: String,
    val createdAtEpochMs: Long,
    val document: CollageDocument
)

class CollageDraftRepository(
    private val dao: CollageDraftDao,
    private val mediaStore: DraftMediaStore,
    private val layoutRepository: LayoutTemplateRepository,
    private val previewImageLoader: PreviewImageLoader
) {
    fun observeAllDrafts(): Flow<List<CollageDraftEntity>> = dao.observeAllDrafts()

    @OptIn(FlowPreview::class)
    fun observeAutoSave(
        documentFlow: Flow<CollageDocument>,
        isInTransactionProvider: () -> Boolean
    ): Flow<CollageDocument> =
        documentFlow
            .filter { !isInTransactionProvider() }
            .distinctUntilChanged()
            .debounce(AUTO_SAVE_DEBOUNCE_MS)

    suspend fun loadDraft(draftId: String): LoadedDraft? = withContext(Dispatchers.IO) {
        val entity = dao.getDraftById(draftId) ?: return@withContext null
        val doc = runCatching {
            LayoutJson.decodeFromString(CollageDocument.serializer(), entity.documentJson)
        }.getOrNull() ?: return@withContext null
        LoadedDraft(
            draftId = entity.draftId,
            title = entity.title,
            createdAtEpochMs = entity.createdAtEpochMs,
            document = doc
        )
    }

    suspend fun saveDraft(
        draftId: String?,
        title: String,
        document: CollageDocument
    ): SavedDraftResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val resolvedDraftId = draftId ?: UUID.randomUUID().toString()
        val existing = dao.getDraftById(resolvedDraftId)
        val createdAt = existing?.createdAtEpochMs ?: now
        val safeTitle = title.trim().ifEmpty { EditorUiState.DEFAULT_DRAFT_TITLE }

        // Ingest any picker URIs not yet copied into durable content-addressed storage.
        val updatedMediaMap = HashMap<String, SlotMedia>()
        val assetEntities = ArrayList<DraftMediaAssetEntity>()
        val referencedHashes = LinkedHashSet<String>()

        for (slot in document.slotMedia) {
            val hasDurableFile = !slot.localFilePath.isNullOrBlank() &&
                !slot.assetHash.isNullOrBlank() &&
                java.io.File(slot.localFilePath).exists()

            if (hasDurableFile) {
                referencedHashes.add(slot.assetHash)
                continue
            }

            val ingested = mediaStore.ingest(slot.sourceUri, hintMediaType = slot.mediaType)
            if (ingested != null) {
                val updated = slot.copy(
                    localFilePath = ingested.localFilePath,
                    assetHash = ingested.assetHash,
                    widthPx = if (ingested.widthPx > 0) ingested.widthPx else slot.widthPx,
                    heightPx = if (ingested.heightPx > 0) ingested.heightPx else slot.heightPx,
                    mimeType = ingested.mimeType,
                    mediaType = ingested.mediaType,
                    durationMs = if (ingested.durationMs > 0L) ingested.durationMs else slot.durationMs,
                    hasAudio = ingested.hasAudio
                )
                updatedMediaMap[slot.sourceUri] = updated
                referencedHashes.add(ingested.assetHash)
                assetEntities.add(
                    DraftMediaAssetEntity(
                        assetHash = ingested.assetHash,
                        localFilePath = ingested.localFilePath,
                        mimeType = ingested.mimeType,
                        widthPx = updated.widthPx,
                        heightPx = updated.heightPx,
                        byteSize = ingested.byteSize,
                        createdAtEpochMs = now,
                        mediaType = ingested.mediaType.name,
                        durationMs = updated.durationMs,
                        hasAudio = updated.hasAudio
                    )
                )
            }
        }

        val durableDocument = document.withUpdatedMedia(updatedMediaMap)
        val thumbnailPath = renderAndSaveThumbnail(resolvedDraftId, durableDocument)
            ?: existing?.thumbnailPath

        val serialized = LayoutJson.encodeToString(CollageDocument.serializer(), durableDocument)
        val timelinePlan = if (durableDocument.hasVideo) {
            VideoTimelinePlanner.plan(durableDocument)
        } else {
            null
        }
        if (assetEntities.isNotEmpty()) {
            dao.insertAssets(assetEntities)
        }
        dao.upsertDraft(
            CollageDraftEntity(
                draftId = resolvedDraftId,
                title = safeTitle,
                schemaVersion = CollageDocument.CURRENT_SCHEMA_VERSION,
                aspectRatio = durableDocument.aspectRatio.label,
                photoCount = durableDocument.photoCount,
                thumbnailPath = thumbnailPath,
                documentJson = serialized,
                createdAtEpochMs = createdAt,
                updatedAtEpochMs = now,
                hasVideo = durableDocument.hasVideo,
                durationMs = timelinePlan?.totalDurationMs ?: 0L
            )
        )
        dao.replaceCrossRefs(resolvedDraftId, referencedHashes)

        SavedDraftResult(
            draftId = resolvedDraftId,
            title = safeTitle,
            updatedMediaBySourceUri = updatedMediaMap,
            updatedDocument = durableDocument
        )
    }

    suspend fun renameDraft(draftId: String, newTitle: String) = withContext(Dispatchers.IO) {
        val trimmed = newTitle.trim()
        if (trimmed.isNotEmpty()) {
            dao.renameDraft(draftId, trimmed)
        }
    }

    /**
     * Copies only the DB row, cross-ref links, and 360px thumbnail — zero full-res photo duplication.
     */
    suspend fun duplicateDraft(draftId: String): String? = withContext(Dispatchers.IO) {
        val source = dao.getDraftById(draftId) ?: return@withContext null
        val hashes = dao.getAssetHashesForDraft(draftId)
        val newId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val newThumbnail = mediaStore.copyThumbnail(source.thumbnailPath, newId)
        val copyTitle = "${source.title} (Copy)"

        dao.upsertDraft(
            source.copy(
                draftId = newId,
                title = copyTitle,
                thumbnailPath = newThumbnail,
                createdAtEpochMs = now,
                updatedAtEpochMs = now
            )
        )
        dao.replaceCrossRefs(newId, hashes)
        newId
    }

    suspend fun deleteDraftsAndSweepOrphans(draftIds: Collection<String>) = withContext(Dispatchers.IO) {
        if (draftIds.isEmpty()) return@withContext
        val idList = draftIds.distinct()
        val drafts = dao.getDraftsByIds(idList)
        dao.deleteDraftsByIds(idList)

        for (draft in drafts) {
            mediaStore.deleteThumbnail(draft.thumbnailPath)
        }

        val orphans = dao.findOrphanAssets()
        if (orphans.isNotEmpty()) {
            dao.deleteAssetsByHashes(orphans.map { it.assetHash })
            for (orphan in orphans) {
                mediaStore.deleteMediaFile(orphan.localFilePath)
            }
        }
    }

    private suspend fun renderAndSaveThumbnail(
        draftId: String,
        document: CollageDocument
    ): String? {
        val (thumbW, thumbH) = document.aspectRatio.dimensionsForLongEdge(THUMBNAIL_LONG_EDGE_PX)
        val template = layoutRepository.resolveTemplate(
            templateId = document.templateId,
            photoCount = document.photoCount.coerceAtLeast(1),
            aspectRatio = document.aspectRatio
        )
        val resolved = CollageLayoutResolver.resolve(
            template = template,
            canvasWidth = thumbW.toFloat(),
            canvasHeight = thumbH.toFloat(),
            style = document.style,
            splitWeightOverrides = document.splitWeightOverrides,
            polygonVertexOverrides = document.polygonVertexOverrides
        )

        val outBitmap = Bitmap.createBitmap(thumbW, thumbH, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(outBitmap)
            drawBackdrop(canvas, thumbW.toFloat(), thumbH.toFloat(), document.background)

            val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val matrix = Matrix()
            val path = Path()

            for (cell in resolved.cells) {
                val media = document.slotMedia.getOrNull(cell.slotIndex) ?: continue
                val preview = previewImageLoader.getBestCached(media, THUMBNAIL_LONG_EDGE_PX)
                    ?: previewImageLoader.load(media, THUMBNAIL_LONG_EDGE_PX)
                    ?: continue

                val drawBitmap = if (preview.config == Bitmap.Config.HARDWARE) {
                    preview.copy(Bitmap.Config.ARGB_8888, false)
                } else {
                    preview
                }
                try {
                    val m2d = CellMatrixEngine.buildMatrix(
                        transform = document.transformFor(cell.slotIndex),
                        cellRect = cell.bounds,
                        bitmapWidth = drawBitmap.width.toFloat(),
                        bitmapHeight = drawBitmap.height.toFloat()
                    )
                    m2d.toAndroidMatrix(matrix)
                    cell.shape.toAndroidPath(path)

                    canvas.withSave {
                        clipPath(path)
                        drawBitmap(drawBitmap, matrix, bitmapPaint)
                    }
                } finally {
                    if (drawBitmap !== preview && !drawBitmap.isRecycled) {
                        drawBitmap.recycle()
                    }
                }
            }

            mediaStore.saveThumbnail(draftId, outBitmap)
        } finally {
            outBitmap.recycle()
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
            is CollageBackground.Solid -> {
                paint.color = background.argb.toInt()
            }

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
        if (background is CollageBackground.Solid && Color.alpha(background.argb.toInt()) == 0) {
            canvas.drawColor(Color.WHITE)
        }
    }

    companion object {
        const val AUTO_SAVE_DEBOUNCE_MS = 1200L
        const val THUMBNAIL_LONG_EDGE_PX = 360
    }
}
