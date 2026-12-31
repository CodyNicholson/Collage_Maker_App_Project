package com.example.collagemaker.history

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface CollageDraftDao {

    @Query("SELECT * FROM collage_drafts ORDER BY updated_at_epoch_ms DESC")
    fun observeAllDrafts(): Flow<List<CollageDraftEntity>>

    @Query("SELECT * FROM collage_drafts WHERE draft_id = :draftId LIMIT 1")
    suspend fun getDraftById(draftId: String): CollageDraftEntity?

    @Query("SELECT * FROM collage_drafts WHERE draft_id IN (:draftIds)")
    suspend fun getDraftsByIds(draftIds: List<String>): List<CollageDraftEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDraft(draft: CollageDraftEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAssets(assets: List<DraftMediaAssetEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCrossRefs(crossRefs: List<DraftAssetCrossRefEntity>)

    @Query("DELETE FROM draft_asset_cross_ref WHERE draft_id = :draftId")
    suspend fun deleteCrossRefsForDraft(draftId: String)

    @Query("SELECT asset_hash FROM draft_asset_cross_ref WHERE draft_id = :draftId")
    suspend fun getAssetHashesForDraft(draftId: String): List<String>

    @Transaction
    suspend fun replaceCrossRefs(draftId: String, assetHashes: Collection<String>) {
        deleteCrossRefsForDraft(draftId)
        if (assetHashes.isNotEmpty()) {
            insertCrossRefs(assetHashes.distinct().map { DraftAssetCrossRefEntity(draftId, it) })
        }
    }

    /**
     * Intentionally updates `title` only without bumping `updated_at_epoch_ms`.
     */
    @Query("UPDATE collage_drafts SET title = :newTitle WHERE draft_id = :draftId")
    suspend fun renameDraft(draftId: String, newTitle: String)

    @Query("DELETE FROM collage_drafts WHERE draft_id IN (:draftIds)")
    suspend fun deleteDraftsByIds(draftIds: List<String>)

    @Query(
        """
        SELECT a.* FROM draft_media_assets a
        LEFT JOIN draft_asset_cross_ref r ON a.asset_hash = r.asset_hash
        WHERE r.draft_id IS NULL
        """
    )
    suspend fun findOrphanAssets(): List<DraftMediaAssetEntity>

    @Query("DELETE FROM draft_media_assets WHERE asset_hash IN (:assetHashes)")
    suspend fun deleteAssetsByHashes(assetHashes: List<String>)
}
