package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import me.rerere.rikkahub.data.db.entity.TrpgAssetEntity
import me.rerere.rikkahub.data.db.entity.TrpgAssetRefEntity
import me.rerere.rikkahub.data.db.entity.TrpgCommitEntity
import me.rerere.rikkahub.data.db.entity.TrpgDraftEntity
import me.rerere.rikkahub.data.db.entity.TrpgGrowthSyncReceiptEntity
import me.rerere.rikkahub.data.db.entity.TrpgMemoryEntity
import me.rerere.rikkahub.data.db.entity.TrpgPcEntity
import me.rerere.rikkahub.data.db.entity.TrpgPcLedgerEntity
import me.rerere.rikkahub.data.db.entity.TrpgPcRevisionEntity
import me.rerere.rikkahub.data.db.entity.TrpgProviderAttemptEntity
import me.rerere.rikkahub.data.db.entity.TrpgRewardIdentityEntity
import me.rerere.rikkahub.data.db.entity.TrpgSaveEntity
import me.rerere.rikkahub.data.db.entity.TrpgStateSnapshotEntity
import me.rerere.rikkahub.data.db.entity.TrpgStoryCardEntity
import me.rerere.rikkahub.data.db.entity.TrpgStoryRevisionEntity
import me.rerere.rikkahub.data.db.entity.TrpgToolExecutionEntity
import me.rerere.rikkahub.data.db.entity.TrpgTurnEntity
import me.rerere.rikkahub.data.db.entity.TrpgTurnStepEntity

@Dao
interface TrpgStorageDao {
    @Transaction
    suspend fun insertSaveWithBase(save: TrpgSaveEntity, baseCommit: TrpgCommitEntity, baseSnapshot: TrpgStateSnapshotEntity) {
        require(save.headSeq == 0 && baseCommit.saveId == save.saveId && baseCommit.sequence == 0 && baseCommit.kind == "BASE")
        require(baseSnapshot.saveId == save.saveId && baseSnapshot.sequence == 0 && baseSnapshot.checkpointKind == "BASE")
        require(save.stateHash.contentEquals(baseCommit.afterHash) && baseCommit.afterHash.contentEquals(baseSnapshot.stateHash))
        insertSave(save)
        insertCommit(baseCommit)
        insertSnapshot(baseSnapshot)
    }

    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertSave(row: TrpgSaveEntity)
    @Query("SELECT * FROM trpg_save WHERE save_id = :saveId") suspend fun getSave(saveId: String): TrpgSaveEntity?
    @Query("UPDATE trpg_save SET state_json = :stateJson, state_hash = :stateHash, head_seq = :newHeadSeq, updated_at = :updatedAt WHERE save_id = :saveId AND head_seq = :expectedHeadSeq AND state_hash = :expectedStateHash") suspend fun compareAndSetSaveHead(saveId: String, expectedHeadSeq: Int, expectedStateHash: ByteArray, newHeadSeq: Int, stateJson: String, stateHash: ByteArray, updatedAt: Long): Int

    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertDraft(row: TrpgDraftEntity)
    @Query("SELECT * FROM trpg_draft WHERE save_id = :saveId ORDER BY draft_rev DESC LIMIT 1") suspend fun getLatestDraft(saveId: String): TrpgDraftEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertTurn(row: TrpgTurnEntity)
    @Query("SELECT * FROM trpg_turn WHERE turn_id = :turnId") suspend fun getTurn(turnId: String): TrpgTurnEntity?
    @Query("SELECT * FROM trpg_turn WHERE save_id = :saveId AND active_slot = 1 LIMIT 1") suspend fun getActiveTurn(saveId: String): TrpgTurnEntity?
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertStep(row: TrpgTurnStepEntity)
    @Query("SELECT * FROM trpg_turn_step WHERE turn_id = :turnId ORDER BY step_no") suspend fun getSteps(turnId: String): List<TrpgTurnStepEntity>
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertToolExecution(row: TrpgToolExecutionEntity)
    @Query("SELECT * FROM trpg_tool_execution WHERE call_key = :callKey") suspend fun getToolExecution(callKey: String): TrpgToolExecutionEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertProviderAttempt(row: TrpgProviderAttemptEntity)
    @Query("SELECT * FROM trpg_provider_attempt WHERE scope_id = :scopeId AND step_no = :stepNumber ORDER BY physical_no") suspend fun getProviderAttempts(scopeId: String, stepNumber: Int): List<TrpgProviderAttemptEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertCommit(row: TrpgCommitEntity)
    @Query("SELECT * FROM trpg_commit WHERE save_id = :saveId AND seq = :sequence") suspend fun getCommit(saveId: String, sequence: Int): TrpgCommitEntity?
    // Return only sequence numbers. Large saves must not load every state snapshot into memory.
    @Query("""
        SELECT seq FROM trpg_commit WHERE save_id = :saveId AND kind = 'PLAY'
        AND instr(public_result_json, '"awardCandidates"') > 0
        AND instr(public_result_json, '"awardCandidates":[]') = 0
        ORDER BY seq
    """)
    suspend fun rewardCommitSequences(saveId: String): List<Int>
    @Query("SELECT * FROM trpg_commit WHERE save_id = :saveId ORDER BY seq DESC LIMIT :limit") suspend fun getCommits(saveId: String, limit: Int): List<TrpgCommitEntity>
    @Query("SELECT * FROM trpg_commit WHERE save_id = :saveId AND seq < :beforeSeq ORDER BY seq DESC LIMIT :limit") suspend fun getCommitsBefore(saveId: String, beforeSeq: Int, limit: Int): List<TrpgCommitEntity>
    @Query("SELECT EXISTS(SELECT 1 FROM trpg_commit WHERE save_id = :saveId AND kind = 'PLAY' AND seq < :beforeSeq)") suspend fun hasPlayCommitBefore(saveId: String, beforeSeq: Int): Boolean
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertSnapshot(row: TrpgStateSnapshotEntity)
    @Query("SELECT * FROM trpg_state_snapshot WHERE save_id = :saveId AND seq = :sequence") suspend fun getSnapshot(saveId: String, sequence: Int): TrpgStateSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertStoryCard(row: TrpgStoryCardEntity)
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertStoryRevision(row: TrpgStoryRevisionEntity)
    @Query("UPDATE trpg_story_revision SET status = :status WHERE story_card_id = :storyCardId AND revision = :revision") suspend fun updateStoryRevisionStatus(storyCardId: String, revision: Int, status: String): Int
    @Query("UPDATE trpg_story_card SET current_revision = :revision, status = :status, updated_at = :updatedAt WHERE story_card_id = :storyCardId") suspend fun publishStoryCard(storyCardId: String, revision: Int, status: String, updatedAt: Long): Int
    @Query("UPDATE trpg_story_card SET title = :title, status = :status, updated_at = :updatedAt WHERE story_card_id = :storyCardId") suspend fun updateStoryCardDraft(storyCardId: String, title: String, status: String, updatedAt: Long): Int
    @Query("SELECT * FROM trpg_story_card WHERE story_card_id = :storyCardId") suspend fun getStoryCard(storyCardId: String): TrpgStoryCardEntity?
    @Query("SELECT * FROM trpg_story_revision WHERE story_card_id = :storyCardId AND revision = :revision") suspend fun getStoryRevision(storyCardId: String, revision: Int): TrpgStoryRevisionEntity?
    @Query("SELECT * FROM trpg_story_card WHERE status = 'PUBLISHED' ORDER BY title COLLATE NOCASE, story_card_id") suspend fun getPublishedStoryCards(): List<TrpgStoryCardEntity>
    @Query("SELECT * FROM trpg_story_card ORDER BY updated_at DESC, story_card_id") suspend fun getAllStoryCards(): List<TrpgStoryCardEntity>
    @Query("SELECT * FROM trpg_story_revision WHERE story_card_id = :storyCardId ORDER BY revision DESC") suspend fun getStoryRevisions(storyCardId: String): List<TrpgStoryRevisionEntity>
    @Query("SELECT MAX(revision) FROM trpg_story_revision WHERE story_card_id = :storyCardId") suspend fun getLatestStoryRevisionNumber(storyCardId: String): Int?
    @Query("DELETE FROM trpg_story_card WHERE story_card_id = :storyCardId AND NOT EXISTS(SELECT 1 FROM trpg_save s WHERE s.story_card_id = :storyCardId)") suspend fun deleteUnusedStoryCard(storyCardId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertPc(row: TrpgPcEntity)
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertPcRevision(row: TrpgPcRevisionEntity)
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertPcLedgerEntry(row: TrpgPcLedgerEntity)
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertRewardIdentity(row: TrpgRewardIdentityEntity)
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertGrowthSyncReceipt(row: TrpgGrowthSyncReceiptEntity)
    @Query("SELECT * FROM trpg_pc_revision WHERE pc_id = :pcId AND revision = :revision") suspend fun getPcRevision(pcId: String, revision: Int): TrpgPcRevisionEntity?
    @Query("SELECT * FROM trpg_pc WHERE pc_id = :pcId") suspend fun getPc(pcId: String): TrpgPcEntity?
    @Query("SELECT * FROM trpg_pc_ledger WHERE pc_id = :pcId ORDER BY seq") suspend fun getPcLedger(pcId: String): List<TrpgPcLedgerEntity>
    @Query("SELECT * FROM trpg_pc ORDER BY archived, updated_at DESC, pc_id") suspend fun getAllPcs(): List<TrpgPcEntity>
    @Query("SELECT * FROM trpg_pc_revision WHERE pc_id = :pcId ORDER BY revision DESC") suspend fun getPcRevisions(pcId: String): List<TrpgPcRevisionEntity>
    @Query("SELECT MAX(revision) FROM trpg_pc_revision WHERE pc_id = :pcId") suspend fun getLatestPcRevisionNumber(pcId: String): Int?
    @Query("UPDATE trpg_pc SET name = :name, profession_id = :professionId, archived = :archived, head_revision = :headRevision, ledger_head_seq = :ledgerHeadSequence, updated_at = :updatedAt WHERE pc_id = :pcId") suspend fun updatePcHead(pcId: String, name: String, professionId: String, archived: Boolean, headRevision: Int, ledgerHeadSequence: Int, updatedAt: Long): Int
    @Query("SELECT * FROM trpg_growth_sync_receipt WHERE save_id = :saveId AND source_play_seq = :sourcePlaySeq") suspend fun getGrowthSyncReceipt(saveId: String, sourcePlaySeq: Int): TrpgGrowthSyncReceiptEntity?

    @Query("SELECT * FROM trpg_save WHERE story_card_id = :storyCardId ORDER BY updated_at DESC, save_id") suspend fun getSavesOfStory(storyCardId: String): List<TrpgSaveEntity>
    @Query("SELECT * FROM trpg_save WHERE pc_id = :pcId ORDER BY updated_at DESC, save_id") suspend fun getSavesOfPc(pcId: String): List<TrpgSaveEntity>
    @Query("SELECT * FROM trpg_save WHERE pc_id = :pcId AND EXISTS(SELECT 1 FROM trpg_turn t WHERE t.save_id = trpg_save.save_id AND t.active_slot = 1)") suspend fun getActiveSavesOfPc(pcId: String): List<TrpgSaveEntity>
    @Query("SELECT * FROM trpg_save ORDER BY updated_at DESC, save_id") suspend fun getAllSaves(): List<TrpgSaveEntity>
    @Query("DELETE FROM trpg_save WHERE save_id = :saveId AND NOT EXISTS(SELECT 1 FROM trpg_turn t WHERE t.save_id = :saveId AND t.active_slot = 1)") suspend fun deleteSave(saveId: String): Int
    @Query("UPDATE trpg_save SET status = :status, updated_at = :updatedAt WHERE save_id = :saveId") suspend fun updateSaveStatus(saveId: String, status: String, updatedAt: Long): Int
    @Query("UPDATE trpg_commit SET reward_receipt_json = :receipt WHERE save_id = :saveId AND seq = :sequence") suspend fun setCommitRewardReceipt(saveId: String, sequence: Int, receipt: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertMemory(row: TrpgMemoryEntity)
    @Query("SELECT * FROM trpg_memory WHERE save_id = :saveId AND source_seq = :sourceSeq AND source_kind = 'PLAY' LIMIT 1") suspend fun getPlayMemory(saveId: String, sourceSeq: Int): TrpgMemoryEntity?
    @Query("UPDATE trpg_memory SET summary_text = :summaryText, updated_at = :updatedAt WHERE save_id = :saveId AND source_seq = :sourceSeq AND source_kind = 'PLAY'") suspend fun updatePlayMemorySummary(saveId: String, sourceSeq: Int, summaryText: String, updatedAt: Long): Int
    @Query("SELECT * FROM trpg_memory WHERE save_id = :saveId AND source_seq >= (SELECT memory_min_seq FROM trpg_save WHERE save_id = :saveId) AND memory_epoch >= (SELECT memory_epoch FROM trpg_save WHERE save_id = :saveId) ORDER BY source_seq") suspend fun getCurrentMemory(saveId: String): List<TrpgMemoryEntity>
    @Transaction
    suspend fun clearSaveMemory(saveId: String): Int {
        if (advanceSaveMemoryFence(saveId) == 0) return 0
        return deleteSaveMemoryRows(saveId)
    }
    @Query("UPDATE trpg_save SET memory_epoch = memory_epoch + 1, memory_min_seq = max(memory_min_seq, head_seq + 1), updated_at = updated_at WHERE save_id = :saveId AND memory_epoch < 2147483647") suspend fun advanceSaveMemoryFence(saveId: String): Int
    @Query("DELETE FROM trpg_memory WHERE save_id = :saveId") suspend fun deleteSaveMemoryRows(saveId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertAsset(row: TrpgAssetEntity)
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertAssetRef(row: TrpgAssetRefEntity)
    @Query("SELECT * FROM trpg_asset WHERE asset_id = :assetId") suspend fun getAsset(assetId: ByteArray): TrpgAssetEntity?
    @Query("SELECT * FROM trpg_asset_ref WHERE owner_type = :ownerType AND owner_id = :ownerId ORDER BY slot, ordinal") suspend fun getAssetRefs(ownerType: String, ownerId: String): List<TrpgAssetRefEntity>
}
