package com.example.collagemaker.history

import com.example.collagemaker.canvas.CellTransform
import com.example.collagemaker.export.CollageBackground
import com.example.collagemaker.layout.CollageAspectRatio
import com.example.collagemaker.layout.LayoutStyle
import com.example.collagemaker.layout.NormPoint
import kotlinx.serialization.Serializable

@Serializable
enum class SlotMediaType {
    IMAGE,
    VIDEO
}

@Serializable
enum class VideoDurationPolicy(val label: String) {
    MATCH_LONGEST_LOOP("Loop Shorter"),
    MATCH_LONGEST_FREEZE("Hold Last Frame"),
    MATCH_SHORTEST("Match Shortest")
}

@Serializable
data class SlotMedia(
    val sourceUri: String,
    val localFilePath: String? = null,
    val assetHash: String? = null,
    val widthPx: Int = 0,
    val heightPx: Int = 0,
    val mimeType: String? = null,
    val mediaType: SlotMediaType = SlotMediaType.IMAGE,
    val durationMs: Long = 0L,
    val hasAudio: Boolean = false,
    val isMuted: Boolean = false,
    val volume: Float = 1f,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long? = null
) {
    val isVideo: Boolean
        get() = mediaType == SlotMediaType.VIDEO

    val effectiveDurationMs: Long
        get() {
            if (!isVideo) return 0L
            val end = (trimEndMs ?: durationMs).coerceAtMost(if (durationMs > 0L) durationMs else Long.MAX_VALUE)
            return (end - trimStartMs).coerceAtLeast(0L)
        }

    val effectiveVolume: Float
        get() = if (!isVideo || !hasAudio || isMuted) 0f else volume.coerceIn(0f, 1f)

    val preferredModelKey: String
        get() = assetHash ?: localFilePath ?: sourceUri
}

@Serializable
data class CollageDocument(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val templateId: String,
    val aspectRatio: CollageAspectRatio = CollageAspectRatio.PORTRAIT_4_5,
    val style: LayoutStyle = LayoutStyle(),
    val background: CollageBackground = CollageBackground.WHITE,
    val slotMedia: List<SlotMedia>,
    val cellTransforms: Map<Int, CellTransform> = emptyMap(),
    val splitWeightOverrides: Map<String, List<Float>> = emptyMap(),
    val polygonVertexOverrides: Map<String, NormPoint> = emptyMap(),
    val videoDurationPolicy: VideoDurationPolicy = VideoDurationPolicy.MATCH_LONGEST_LOOP
) {
    val photoCount: Int get() = slotMedia.size

    val hasVideo: Boolean
        get() = slotMedia.any { it.isVideo }

    val hasCustomProportions: Boolean
        get() = splitWeightOverrides.isNotEmpty() || polygonVertexOverrides.isNotEmpty()

    fun transformFor(slotIndex: Int): CellTransform =
        cellTransforms[slotIndex] ?: CellTransform.IDENTITY

    fun withUpdatedMedia(updates: Map<String, SlotMedia>): CollageDocument {
        if (updates.isEmpty()) return this
        var changed = false
        val updatedSlots = slotMedia.map { slot ->
            val replacement = updates[slot.sourceUri]
            if (replacement != null) {
                // Preserve editorial audio/trim state when background ingestion updates file paths.
                val merged = replacement.copy(
                    isMuted = slot.isMuted,
                    volume = slot.volume,
                    trimStartMs = slot.trimStartMs,
                    trimEndMs = slot.trimEndMs
                )
                if (merged != slot) {
                    changed = true
                    merged
                } else {
                    slot
                }
            } else {
                slot
            }
        }
        return if (changed) copy(slotMedia = updatedSlots) else this
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
    }
}
