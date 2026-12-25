package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "trpg_save", foreignKeys = [ForeignKey(entity = TrpgStoryRevisionEntity::class, parentColumns = ["story_card_id", "revision"], childColumns = ["story_card_id", "story_revision"], onDelete = ForeignKey.RESTRICT), ForeignKey(entity = TrpgPcRevisionEntity::class, parentColumns = ["pc_id", "revision"], childColumns = ["pc_id", "pc_revision"], onDelete = ForeignKey.RESTRICT)], indices = [Index("story_card_id", "story_revision"), Index("pc_id", "pc_revision"), Index("parent_save_id")])
data class TrpgSaveEntity(
    @PrimaryKey @ColumnInfo("save_id") val saveId: String,
    @ColumnInfo("story_card_id") val storyCardId: String, @ColumnInfo("story_revision") val storyRevision: Int,
    @ColumnInfo("pc_id") val pcId: String, @ColumnInfo("pc_revision") val pcRevision: Int,
    @ColumnInfo("root_lineage_id") val rootLineageId: String,
    @ColumnInfo("parent_save_id") val parentSaveId: String? = null, @ColumnInfo("fork_from_seq") val forkFromSeq: Int? = null,
    @ColumnInfo("source_state_hash") val sourceStateHash: ByteArray? = null, @ColumnInfo("fork_op_id") val forkOpId: String? = null,
    @ColumnInfo("fork_input_hash") val forkInputHash: ByteArray? = null, @ColumnInfo("forked_at") val forkedAt: Long? = null,
    @ColumnInfo("origin_play_no") val originPlayNo: Int, @ColumnInfo("source_memory_epoch") val sourceMemoryEpoch: Int? = null,
    @ColumnInfo("source_memory_floor") val sourceMemoryFloor: Int? = null,
    @ColumnInfo("initial_projection_json") val initialProjectionJson: String, @ColumnInfo("active_projection_json") val activeProjectionJson: String,
    @ColumnInfo("state_json") val stateJson: String, @ColumnInfo("state_hash") val stateHash: ByteArray,
    @ColumnInfo("head_seq") val headSeq: Int, @ColumnInfo("memory_epoch", defaultValue = "0") val memoryEpoch: Int = 0,
    @ColumnInfo("memory_min_seq", defaultValue = "1") val memoryMinSeq: Int = 1,
    @ColumnInfo("difficulty") val difficulty: String, @ColumnInfo("status") val status: String,
    @ColumnInfo("created_at") val createdAt: Long, @ColumnInfo("updated_at") val updatedAt: Long,
)
@Entity(tableName = "trpg_draft", primaryKeys = ["save_id", "draft_rev"], foreignKeys = [ForeignKey(entity = TrpgSaveEntity::class, parentColumns = ["save_id"], childColumns = ["save_id"], onDelete = ForeignKey.CASCADE)])
data class TrpgDraftEntity(
    @ColumnInfo("save_id") val saveId: String, @ColumnInfo("draft_rev") val draftRevision: Int,
    @ColumnInfo("action_id") val actionId: String? = null, @ColumnInfo("observed_head_seq") val observedHeadSeq: Int,
    @ColumnInfo("observed_head_hash") val observedHeadHash: ByteArray? = null, @ColumnInfo("text") val text: String,
    @ColumnInfo("selection_json") val selectionJson: String? = null, @ColumnInfo("digest") val digest: ByteArray,
    @ColumnInfo("state") val state: String, @ColumnInfo("updated_at") val updatedAt: Long,
)

@Entity(tableName = "trpg_turn", foreignKeys = [ForeignKey(entity = TrpgSaveEntity::class, parentColumns = ["save_id"], childColumns = ["save_id"], onDelete = ForeignKey.CASCADE), ForeignKey(entity = TrpgCommitEntity::class, parentColumns = ["save_id", "seq", "turn_id"], childColumns = ["save_id", "committed_seq", "turn_id"], onDelete = ForeignKey.NO_ACTION)], indices = [Index("save_id"), Index("save_id", "committed_seq", "turn_id"), Index(value = ["turn_id", "save_id"], unique = true)])
data class TrpgTurnEntity(
    @PrimaryKey @ColumnInfo("turn_id") val turnId: String, @ColumnInfo("save_id") val saveId: String,
    @ColumnInfo("action_id") val actionId: String, @ColumnInfo("draft_rev") val draftRevision: Int,
    @ColumnInfo("draft_digest") val draftDigest: ByteArray, @ColumnInfo("base_seq") val baseSeq: Int,
    @ColumnInfo("base_hash") val baseHash: ByteArray, @ColumnInfo("phase") val phase: String,
    @ColumnInfo("run_epoch") val runEpoch: Int, @ColumnInfo("route_hash") val routeHash: ByteArray,
    @ColumnInfo("terminal_code") val terminalCode: String? = null, @ColumnInfo("active_slot") val activeSlot: Int? = 1,
    @ColumnInfo("committed_seq") val committedSeq: Int? = null, @ColumnInfo("created_at") val createdAt: Long, @ColumnInfo("updated_at") val updatedAt: Long,
)

@Entity(tableName = "trpg_turn_step", primaryKeys = ["turn_id", "step_no"], foreignKeys = [ForeignKey(entity = TrpgTurnEntity::class, parentColumns = ["turn_id"], childColumns = ["turn_id"], onDelete = ForeignKey.CASCADE)], indices = [Index("turn_id")])
data class TrpgTurnStepEntity(
    @ColumnInfo("turn_id") val turnId: String, @ColumnInfo("step_no") val stepNumber: Int,
    @ColumnInfo("request_manifest") val requestManifest: String? = null, @ColumnInfo("manifest_hash") val manifestHash: ByteArray? = null,
    @ColumnInfo("wire_body") val wireBody: ByteArray? = null, @ColumnInfo("body_hash") val bodyHash: ByteArray? = null,
    @ColumnInfo("payload_redacted") val payloadRedacted: Boolean, @ColumnInfo("sealed_envelope") val sealedEnvelope: String? = null,
    @ColumnInfo("envelope_hash") val envelopeHash: ByteArray? = null, @ColumnInfo("finish_reason") val finishReason: String? = null,
    @ColumnInfo("status") val status: String, @ColumnInfo("created_at") val createdAt: Long, @ColumnInfo("sealed_at") val sealedAt: Long? = null,
)

@Entity(tableName = "trpg_tool_execution", primaryKeys = ["turn_id", "step_no", "ordinal"], foreignKeys = [ForeignKey(entity = TrpgTurnStepEntity::class, parentColumns = ["turn_id", "step_no"], childColumns = ["turn_id", "step_no"], onDelete = ForeignKey.CASCADE)], indices = [Index("turn_id", "step_no"), Index(value = ["call_key"], unique = true)])
data class TrpgToolExecutionEntity(
    @ColumnInfo("turn_id") val turnId: String, @ColumnInfo("step_no") val stepNumber: Int, @ColumnInfo("ordinal") val ordinal: Int,
    @ColumnInfo("call_key") val callKey: String, @ColumnInfo("tool_name") val toolName: String, @ColumnInfo("validated_args") val validatedArgs: String,
    @ColumnInfo("check_ref") val checkRef: String? = null, @ColumnInfo("result_json") val resultJson: String? = null,
    @ColumnInfo("result_digest") val resultDigest: ByteArray? = null, @ColumnInfo("status") val status: String,
    @ColumnInfo("created_at") val createdAt: Long, @ColumnInfo("settled_at") val settledAt: Long? = null,
)

@Entity(tableName = "trpg_provider_attempt", primaryKeys = ["scope_id", "step_no", "physical_no"], indices = [Index("scope_id", "step_no"), Index("state")])
data class TrpgProviderAttemptEntity(
    @ColumnInfo("scope_id") val scopeId: String, @ColumnInfo("step_no") val stepNumber: Int, @ColumnInfo("physical_no") val physicalNumber: Int,
    @ColumnInfo("run_epoch") val runEpoch: Int, @ColumnInfo("provider_id") val providerId: String, @ColumnInfo("key_id") val keyId: String? = null,
    @ColumnInfo("route_hash") val routeHash: ByteArray, @ColumnInfo("state") val state: String, @ColumnInfo("usage_status") val usageStatus: String,
    @ColumnInfo("reserved_units") val reservedUnits: Long, @ColumnInfo("settled_units") val settledUnits: Long? = null,
    @ColumnInfo("input_digest") val inputDigest: ByteArray, @ColumnInfo("output_digest") val outputDigest: ByteArray? = null,
    @ColumnInfo("error_code") val errorCode: String? = null, @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("dispatched_at") val dispatchedAt: Long? = null, @ColumnInfo("settled_at") val settledAt: Long? = null,
)

@Entity(tableName = "trpg_commit", primaryKeys = ["save_id", "seq"], foreignKeys = [ForeignKey(entity = TrpgSaveEntity::class, parentColumns = ["save_id"], childColumns = ["save_id"], onDelete = ForeignKey.CASCADE), ForeignKey(entity = TrpgTurnEntity::class, parentColumns = ["turn_id", "save_id"], childColumns = ["turn_id", "save_id"], onDelete = ForeignKey.NO_ACTION)], indices = [Index("save_id"), Index(value = ["save_id", "op_id"], unique = true), Index(value = ["save_id", "seq", "turn_id"], unique = true), Index("turn_id", "save_id")])
data class TrpgCommitEntity(
    @ColumnInfo("save_id") val saveId: String, @ColumnInfo("seq") val sequence: Int, @ColumnInfo("kind") val kind: String,
    @ColumnInfo("op_id") val operationId: String, @ColumnInfo("turn_id") val turnId: String? = null,
    @ColumnInfo("base_hash") val baseHash: ByteArray? = null, @ColumnInfo("after_hash") val afterHash: ByteArray,
    @ColumnInfo("patch_json") val patchJson: String? = null, @ColumnInfo("public_result_json") val publicResultJson: String? = null,
    @ColumnInfo("reward_receipt_json") val rewardReceiptJson: String? = null, @ColumnInfo("formula_version") val formulaVersion: String,
    @ColumnInfo("ruleset_version") val rulesetVersion: Int, @ColumnInfo("created_at") val createdAt: Long,
)

@Entity(tableName = "trpg_state_snapshot", primaryKeys = ["save_id", "seq"], foreignKeys = [ForeignKey(entity = TrpgCommitEntity::class, parentColumns = ["save_id", "seq"], childColumns = ["save_id", "seq"], onDelete = ForeignKey.CASCADE)], indices = [Index("save_id", "seq")])
data class TrpgStateSnapshotEntity(
    @ColumnInfo("save_id") val saveId: String, @ColumnInfo("seq") val sequence: Int, @ColumnInfo("state_json") val stateJson: String,
    @ColumnInfo("state_hash") val stateHash: ByteArray, @ColumnInfo("checkpoint_kind") val checkpointKind: String,
    @ColumnInfo("schema_version") val schemaVersion: Int, @ColumnInfo("created_at") val createdAt: Long,
)

@Entity(tableName = "trpg_story_card", indices = [Index("status"), Index("updated_at")])
data class TrpgStoryCardEntity(
    @PrimaryKey @ColumnInfo("story_card_id") val storyCardId: String,
    @ColumnInfo("owner", defaultValue = "'LOCAL'") val owner: String = "LOCAL", @ColumnInfo("title") val title: String,
    @ColumnInfo("current_revision") val currentRevision: Int? = null, @ColumnInfo("status", defaultValue = "'DRAFT'") val status: String = "DRAFT",
    @ColumnInfo("reward_namespace", defaultValue = "''") val rewardNamespace: String = "",
    @ColumnInfo("created_at", defaultValue = "0") val createdAt: Long = 0, @ColumnInfo("updated_at", defaultValue = "0") val updatedAt: Long = 0,
)

@Entity(tableName = "trpg_story_revision", primaryKeys = ["story_card_id", "revision"], foreignKeys = [ForeignKey(entity = TrpgStoryCardEntity::class, parentColumns = ["story_card_id"], childColumns = ["story_card_id"], onDelete = ForeignKey.CASCADE)], indices = [Index("story_card_id", "revision")])
data class TrpgStoryRevisionEntity(
    @ColumnInfo("story_card_id") val storyCardId: String, @ColumnInfo("revision") val revision: Int,
    @ColumnInfo("definition_json", defaultValue = "'{}'") val definitionJson: String = "{}",
    @ColumnInfo("definition_hash", defaultValue = "X'0000000000000000000000000000000000000000000000000000000000000000'") val definitionHash: ByteArray = ByteArray(32),
    @ColumnInfo("ruleset_id", defaultValue = "''") val rulesetId: String = "", @ColumnInfo("ruleset_version", defaultValue = "0") val rulesetVersion: Int = 0,
    @ColumnInfo("formula_version", defaultValue = "''") val formulaVersion: String = "",
    @ColumnInfo("assets_hash", defaultValue = "X'0000000000000000000000000000000000000000000000000000000000000000'") val assetsHash: ByteArray = ByteArray(32),
    @ColumnInfo("validation_report_json", defaultValue = "'{}'") val validationReportJson: String = "{}",
    @ColumnInfo("status", defaultValue = "'DRAFT'") val status: String = "DRAFT", @ColumnInfo("created_at", defaultValue = "0") val createdAt: Long = 0,
)

@Entity(tableName = "trpg_pc")
data class TrpgPcEntity(
    @PrimaryKey @ColumnInfo("pc_id") val pcId: String, @ColumnInfo("name", defaultValue = "''") val name: String = "",
    @ColumnInfo("profession_id", defaultValue = "''") val professionId: String = "", @ColumnInfo("archived", defaultValue = "0") val archived: Boolean = false,
    @ColumnInfo("head_revision", defaultValue = "1") val headRevision: Int = 1, @ColumnInfo("ledger_head_seq", defaultValue = "0") val ledgerHeadSequence: Int = 0,
    @ColumnInfo("created_at", defaultValue = "0") val createdAt: Long = 0, @ColumnInfo("updated_at", defaultValue = "0") val updatedAt: Long = 0,
)

@Entity(tableName = "trpg_pc_revision", primaryKeys = ["pc_id", "revision"], foreignKeys = [ForeignKey(entity = TrpgPcEntity::class, parentColumns = ["pc_id"], childColumns = ["pc_id"], onDelete = ForeignKey.CASCADE)], indices = [Index("pc_id", "build_hash", "revision", unique = true)])
data class TrpgPcRevisionEntity(
    @ColumnInfo("pc_id") val pcId: String, @ColumnInfo("revision") val revision: Int,
    @ColumnInfo("build_json", defaultValue = "'{}'") val buildJson: String = "{}",
    @ColumnInfo("build_hash", defaultValue = "X'0000000000000000000000000000000000000000000000000000000000000000'") val buildHash: ByteArray = ByteArray(32),
    @ColumnInfo("source", defaultValue = "'MIGRATION'") val source: String = "MIGRATION",
    @ColumnInfo("ruleset_family", defaultValue = "''") val rulesetFamily: String = "", @ColumnInfo("formula_version", defaultValue = "''") val formulaVersion: String = "",
    @ColumnInfo("created_at", defaultValue = "0") val createdAt: Long = 0,
)

@Entity(tableName = "trpg_pc_ledger", primaryKeys = ["pc_id", "seq"], foreignKeys = [ForeignKey(entity = TrpgPcEntity::class, parentColumns = ["pc_id"], childColumns = ["pc_id"], onDelete = ForeignKey.RESTRICT)], indices = [Index(value = ["pc_id", "op_id"], unique = true)])
data class TrpgPcLedgerEntity(
    @ColumnInfo("pc_id") val pcId: String, @ColumnInfo("seq") val sequence: Int, @ColumnInfo("op_id") val operationId: String,
    @ColumnInfo("entry_kind") val entryKind: String, @ColumnInfo("ruleset_family") val rulesetFamily: String, @ColumnInfo("formula_version") val formulaVersion: String,
    @ColumnInfo("currency_delta_units") val currencyDeltaUnits: Long, @ColumnInfo("input_json") val inputJson: String,
    @ColumnInfo("reward_namespace") val rewardNamespace: String? = null, @ColumnInfo("reward_unit") val rewardUnit: String? = null,
    @ColumnInfo("award_slot") val awardSlot: String? = null, @ColumnInfo("source_save_id") val sourceSaveId: String? = null,
    @ColumnInfo("source_play_seq") val sourcePlaySequence: Int? = null, @ColumnInfo("source_commit_hash") val sourceCommitHash: ByteArray? = null,
    @ColumnInfo("source_state_hash") val sourceStateHash: ByteArray? = null, @ColumnInfo("source_action_id") val sourceActionId: String? = null,
    @ColumnInfo("source_story_card_id") val sourceStoryCardId: String? = null, @ColumnInfo("source_story_revision") val sourceStoryRevision: Int? = null,
    @ColumnInfo("allocation_json") val allocationJson: String? = null, @ColumnInfo("root_lineage_id") val rootLineageId: String? = null,
    @ColumnInfo("created_at") val createdAt: Long,
)

@Entity(tableName = "trpg_reward_identity", primaryKeys = ["publisher_id", "mechanics_hash"], indices = [Index(value = ["reward_namespace"], unique = true)])
data class TrpgRewardIdentityEntity(
    @ColumnInfo("publisher_id") val publisherId: String, @ColumnInfo("mechanics_fingerprint_json") val mechanicsFingerprintJson: String,
    @ColumnInfo("mechanics_hash") val mechanicsHash: ByteArray, @ColumnInfo("reward_namespace") val rewardNamespace: String, @ColumnInfo("created_at") val createdAt: Long,
)

@Entity(tableName = "trpg_memory", primaryKeys = ["save_id", "source_seq", "source_kind"], foreignKeys = [ForeignKey(entity = TrpgCommitEntity::class, parentColumns = ["save_id", "seq"], childColumns = ["save_id", "source_seq"], onDelete = ForeignKey.CASCADE), ForeignKey(entity = TrpgSaveEntity::class, parentColumns = ["save_id"], childColumns = ["save_id"], onDelete = ForeignKey.CASCADE)], indices = [Index("save_id", "source_seq")])
data class TrpgMemoryEntity(
    @ColumnInfo("save_id") val saveId: String, @ColumnInfo("source_seq") val sourceSequence: Int, @ColumnInfo("source_kind") val sourceKind: String,
    @ColumnInfo("memory_epoch") val memoryEpoch: Int, @ColumnInfo("source_digest") val sourceDigest: ByteArray,
    @ColumnInfo("summary_text") val summaryText: String? = null, @ColumnInfo("embedding") val embedding: ByteArray? = null,
    @ColumnInfo("embedding_model_id") val embeddingModelId: String? = null, @ColumnInfo("status") val status: String, @ColumnInfo("updated_at") val updatedAt: Long,
)

@Entity(tableName = "trpg_asset")
data class TrpgAssetEntity(
    @PrimaryKey @ColumnInfo("asset_id") val assetId: ByteArray, @ColumnInfo("mime") val mime: String, @ColumnInfo("byte_count") val byteCount: Long,
    @ColumnInfo("license_status") val licenseStatus: String, @ColumnInfo("attribution") val attribution: String? = null,
    @ColumnInfo("local_only") val localOnly: Boolean, @ColumnInfo("origin_json") val originJson: String, @ColumnInfo("created_at") val createdAt: Long,
)

@Entity(tableName = "trpg_asset_ref", primaryKeys = ["owner_type", "owner_id", "slot", "ordinal"], foreignKeys = [ForeignKey(entity = TrpgAssetEntity::class, parentColumns = ["asset_id"], childColumns = ["asset_id"], onDelete = ForeignKey.RESTRICT)], indices = [Index("asset_id"), Index(value = ["owner_type", "owner_id", "slot"], unique = true)])
data class TrpgAssetRefEntity(
    @ColumnInfo("owner_type") val ownerType: String, @ColumnInfo("owner_id") val ownerId: String, @ColumnInfo("asset_id") val assetId: ByteArray,
    @ColumnInfo("slot") val slot: String, @ColumnInfo("ordinal") val ordinal: Int, @ColumnInfo("pinned_hash") val pinnedHash: ByteArray,
    @ColumnInfo("source_kind") val sourceKind: String, @ColumnInfo("source_id") val sourceId: String? = null,
    @ColumnInfo("source_content_hash") val sourceContentHash: ByteArray? = null, @ColumnInfo("license_status") val licenseStatus: String,
    @ColumnInfo("attribution_snapshot") val attributionSnapshot: String? = null, @ColumnInfo("imported_at") val importedAt: Long, @ColumnInfo("created_at") val createdAt: Long,
)

@Entity(tableName = "trpg_growth_sync_receipt", primaryKeys = ["save_id", "source_play_seq"], foreignKeys = [ForeignKey(entity = TrpgCommitEntity::class, parentColumns = ["save_id", "seq"], childColumns = ["save_id", "source_play_seq"], onDelete = ForeignKey.RESTRICT), ForeignKey(entity = TrpgCommitEntity::class, parentColumns = ["save_id", "seq"], childColumns = ["save_id", "new_commit_seq"], onDelete = ForeignKey.RESTRICT), ForeignKey(entity = TrpgPcRevisionEntity::class, parentColumns = ["pc_id", "revision"], childColumns = ["pc_id", "pc_revision"], onDelete = ForeignKey.RESTRICT)], indices = [Index(value = ["op_id"], unique = true), Index("save_id", "source_play_seq"), Index("save_id", "new_commit_seq"), Index("pc_id", "pc_revision")])
data class TrpgGrowthSyncReceiptEntity(
    @ColumnInfo("save_id") val saveId: String, @ColumnInfo("source_play_seq") val sourcePlaySequence: Int,
    @ColumnInfo("op_id") val operationId: String, @ColumnInfo("input_digest") val inputDigest: ByteArray,
    @ColumnInfo("new_commit_seq") val newCommitSequence: Int, @ColumnInfo("pc_id") val pcId: String,
    @ColumnInfo("pc_revision") val pcRevision: Int, @ColumnInfo("created_at") val createdAt: Long,
)
