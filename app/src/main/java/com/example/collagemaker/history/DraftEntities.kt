package com.example.collagemaker.history

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "collage_drafts",
    indices = [
        Index(value = ["updated_at_epoch_ms"])
    ]
)
data class CollageDraftEntity(
    @PrimaryKey
    @ColumnInfo(name = "draft_id")
    val draftId: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "schema_version")
    val schemaVersion: Int,
    @ColumnInfo(name = "aspect_ratio")
    val aspectRatio: String,
    @ColumnInfo(name = "photo_count")
    val photoCount: Int,
    @ColumnInfo(name = "thumbnail_path")
    val thumbnailPath: String?,
    @ColumnInfo(name = "document_json")
    val documentJson: String,
    @ColumnInfo(name = "created_at_epoch_ms")
    val createdAtEpochMs: Long,
    @ColumnInfo(name = "updated_at_epoch_ms")
    val updatedAtEpochMs: Long,
    @ColumnInfo(name = "has_video", defaultValue = "0")
    val hasVideo: Boolean = false,
    @ColumnInfo(name = "duration_ms", defaultValue = "0")
    val durationMs: Long = 0L
)

@Entity(tableName = "draft_media_assets")
data class DraftMediaAssetEntity(
    @PrimaryKey
    @ColumnInfo(name = "asset_hash")
    val assetHash: String,
    @ColumnInfo(name = "local_file_path")
    val localFilePath: String,
    @ColumnInfo(name = "mime_type")
    val mimeType: String,
    @ColumnInfo(name = "width_px")
    val widthPx: Int,
    @ColumnInfo(name = "height_px")
    val heightPx: Int,
    @ColumnInfo(name = "byte_size")
    val byteSize: Long,
    @ColumnInfo(name = "created_at_epoch_ms")
    val createdAtEpochMs: Long,
    @ColumnInfo(name = "media_type", defaultValue = "'IMAGE'")
    val mediaType: String = "IMAGE",
    @ColumnInfo(name = "duration_ms", defaultValue = "0")
    val durationMs: Long = 0L,
    @ColumnInfo(name = "has_audio", defaultValue = "0")
    val hasAudio: Boolean = false
)

@Entity(
    tableName = "draft_asset_cross_ref",
    primaryKeys = ["draft_id", "asset_hash"],
    foreignKeys = [
        ForeignKey(
            entity = CollageDraftEntity::class,
            parentColumns = ["draft_id"],
            childColumns = ["draft_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = DraftMediaAssetEntity::class,
            parentColumns = ["asset_hash"],
            childColumns = ["asset_hash"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["draft_id"]),
        Index(value = ["asset_hash"])
    ]
)
data class DraftAssetCrossRefEntity(
    @ColumnInfo(name = "draft_id")
    val draftId: String,
    @ColumnInfo(name = "asset_hash")
    val assetHash: String
)
