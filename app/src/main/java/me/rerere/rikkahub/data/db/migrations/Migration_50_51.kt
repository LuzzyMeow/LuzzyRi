package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val Migration_50_51 = object : Migration(50, 51) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_50_51_STATEMENTS.forEach(db::execSQL)
        TrpgSqlGuards.growthAndMemory.forEach(db::execSQL)
    }
}

internal val MIGRATION_50_51_STATEMENTS = listOf(
    "ALTER TABLE trpg_save ADD COLUMN parent_save_id TEXT",
    "ALTER TABLE trpg_save ADD COLUMN fork_from_seq INTEGER",
    "ALTER TABLE trpg_save ADD COLUMN source_state_hash BLOB",
    "ALTER TABLE trpg_save ADD COLUMN fork_op_id TEXT",
    "ALTER TABLE trpg_save ADD COLUMN fork_input_hash BLOB",
    "ALTER TABLE trpg_save ADD COLUMN forked_at INTEGER",
    "ALTER TABLE trpg_save ADD COLUMN source_memory_epoch INTEGER",
    "ALTER TABLE trpg_save ADD COLUMN source_memory_floor INTEGER",
    "ALTER TABLE trpg_save ADD COLUMN memory_epoch INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE trpg_save ADD COLUMN memory_min_seq INTEGER NOT NULL DEFAULT 1",
    "CREATE INDEX IF NOT EXISTS index_trpg_save_parent_save_id ON trpg_save(parent_save_id)",
    "ALTER TABLE trpg_pc ADD COLUMN name TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE trpg_pc ADD COLUMN profession_id TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE trpg_pc ADD COLUMN archived INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE trpg_pc ADD COLUMN head_revision INTEGER NOT NULL DEFAULT 1",
    "ALTER TABLE trpg_pc ADD COLUMN ledger_head_seq INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE trpg_pc ADD COLUMN created_at INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE trpg_pc ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE trpg_pc_revision ADD COLUMN build_json TEXT NOT NULL DEFAULT '{}'",
    "ALTER TABLE trpg_pc_revision ADD COLUMN build_hash BLOB NOT NULL DEFAULT X'0000000000000000000000000000000000000000000000000000000000000000'",
    "ALTER TABLE trpg_pc_revision ADD COLUMN source TEXT NOT NULL DEFAULT 'MIGRATION'",
    "ALTER TABLE trpg_pc_revision ADD COLUMN ruleset_family TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE trpg_pc_revision ADD COLUMN formula_version TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE trpg_pc_revision ADD COLUMN created_at INTEGER NOT NULL DEFAULT 0",
    "CREATE UNIQUE INDEX IF NOT EXISTS index_trpg_pc_revision_pc_id_build_hash_revision ON trpg_pc_revision(pc_id, build_hash, revision)",
    "CREATE TABLE IF NOT EXISTS trpg_pc_ledger (pc_id TEXT NOT NULL, seq INTEGER NOT NULL, op_id TEXT NOT NULL, entry_kind TEXT NOT NULL, ruleset_family TEXT NOT NULL, formula_version TEXT NOT NULL, currency_delta_units INTEGER NOT NULL, input_json TEXT NOT NULL, reward_namespace TEXT, reward_unit TEXT, award_slot TEXT, source_save_id TEXT, source_play_seq INTEGER, source_commit_hash BLOB, source_state_hash BLOB, source_action_id TEXT, source_story_card_id TEXT, source_story_revision INTEGER, allocation_json TEXT, root_lineage_id TEXT, created_at INTEGER NOT NULL, PRIMARY KEY(pc_id, seq), FOREIGN KEY(pc_id) REFERENCES trpg_pc(pc_id) ON UPDATE NO ACTION ON DELETE RESTRICT)",
    "CREATE UNIQUE INDEX IF NOT EXISTS index_trpg_pc_ledger_pc_id_op_id ON trpg_pc_ledger(pc_id, op_id)",
    "CREATE TABLE IF NOT EXISTS trpg_reward_identity (publisher_id TEXT NOT NULL, mechanics_fingerprint_json TEXT NOT NULL, mechanics_hash BLOB NOT NULL, reward_namespace TEXT NOT NULL, created_at INTEGER NOT NULL, PRIMARY KEY(publisher_id, mechanics_hash))",
    "CREATE UNIQUE INDEX IF NOT EXISTS index_trpg_reward_identity_reward_namespace ON trpg_reward_identity(reward_namespace)",
    "CREATE TABLE IF NOT EXISTS trpg_memory (save_id TEXT NOT NULL, source_seq INTEGER NOT NULL, source_kind TEXT NOT NULL, memory_epoch INTEGER NOT NULL, source_digest BLOB NOT NULL, summary_text TEXT, embedding BLOB, embedding_model_id TEXT, status TEXT NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY(save_id, source_seq, source_kind), FOREIGN KEY(save_id, source_seq) REFERENCES trpg_commit(save_id, seq) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(save_id) REFERENCES trpg_save(save_id) ON UPDATE NO ACTION ON DELETE CASCADE)",
    "CREATE INDEX IF NOT EXISTS index_trpg_memory_save_id_source_seq ON trpg_memory(save_id, source_seq)",
    "CREATE TABLE IF NOT EXISTS trpg_growth_sync_receipt (save_id TEXT NOT NULL, source_play_seq INTEGER NOT NULL, op_id TEXT NOT NULL, input_digest BLOB NOT NULL, new_commit_seq INTEGER NOT NULL, pc_id TEXT NOT NULL, pc_revision INTEGER NOT NULL, created_at INTEGER NOT NULL, PRIMARY KEY(save_id, source_play_seq), FOREIGN KEY(save_id, source_play_seq) REFERENCES trpg_commit(save_id, seq) ON UPDATE NO ACTION ON DELETE RESTRICT, FOREIGN KEY(save_id, new_commit_seq) REFERENCES trpg_commit(save_id, seq) ON UPDATE NO ACTION ON DELETE RESTRICT, FOREIGN KEY(pc_id, pc_revision) REFERENCES trpg_pc_revision(pc_id, revision) ON UPDATE NO ACTION ON DELETE RESTRICT)",
    "CREATE UNIQUE INDEX IF NOT EXISTS index_trpg_growth_sync_receipt_op_id ON trpg_growth_sync_receipt(op_id)",
    "CREATE INDEX IF NOT EXISTS index_trpg_growth_sync_receipt_save_id_source_play_seq ON trpg_growth_sync_receipt(save_id, source_play_seq)",
    "CREATE INDEX IF NOT EXISTS index_trpg_growth_sync_receipt_save_id_new_commit_seq ON trpg_growth_sync_receipt(save_id, new_commit_seq)",
    "CREATE INDEX IF NOT EXISTS index_trpg_growth_sync_receipt_pc_id_pc_revision ON trpg_growth_sync_receipt(pc_id, pc_revision)",
)
