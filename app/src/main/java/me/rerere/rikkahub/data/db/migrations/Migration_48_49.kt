package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val Migration_48_49 = object : Migration(48, 49) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_48_49_STATEMENTS.forEach(db::execSQL)
        TrpgSqlGuards.core.forEach(db::execSQL)
    }
}

internal val MIGRATION_48_49_STATEMENTS = listOf(
    "CREATE TABLE IF NOT EXISTS trpg_story_card (story_card_id TEXT NOT NULL, title TEXT NOT NULL, PRIMARY KEY(story_card_id))",
    "CREATE TABLE IF NOT EXISTS trpg_story_revision (story_card_id TEXT NOT NULL, revision INTEGER NOT NULL, PRIMARY KEY(story_card_id, revision), FOREIGN KEY(story_card_id) REFERENCES trpg_story_card(story_card_id) ON UPDATE NO ACTION ON DELETE CASCADE)",
    "CREATE INDEX IF NOT EXISTS index_trpg_story_revision_story_card_id_revision ON trpg_story_revision(story_card_id, revision)",
    "CREATE TABLE IF NOT EXISTS trpg_pc (pc_id TEXT NOT NULL, PRIMARY KEY(pc_id))",
    "CREATE TABLE IF NOT EXISTS trpg_pc_revision (pc_id TEXT NOT NULL, revision INTEGER NOT NULL, PRIMARY KEY(pc_id, revision), FOREIGN KEY(pc_id) REFERENCES trpg_pc(pc_id) ON UPDATE NO ACTION ON DELETE CASCADE)",
    "CREATE TABLE IF NOT EXISTS trpg_save (save_id TEXT NOT NULL, story_card_id TEXT NOT NULL, story_revision INTEGER NOT NULL, pc_id TEXT NOT NULL, pc_revision INTEGER NOT NULL, root_lineage_id TEXT NOT NULL, origin_play_no INTEGER NOT NULL, initial_projection_json TEXT NOT NULL, active_projection_json TEXT NOT NULL, state_json TEXT NOT NULL, state_hash BLOB NOT NULL, head_seq INTEGER NOT NULL, difficulty TEXT NOT NULL, status TEXT NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY(save_id), FOREIGN KEY(story_card_id, story_revision) REFERENCES trpg_story_revision(story_card_id, revision) ON UPDATE NO ACTION ON DELETE RESTRICT, FOREIGN KEY(pc_id, pc_revision) REFERENCES trpg_pc_revision(pc_id, revision) ON UPDATE NO ACTION ON DELETE RESTRICT)",
    "CREATE INDEX IF NOT EXISTS index_trpg_save_story_card_id_story_revision ON trpg_save(story_card_id, story_revision)",
    "CREATE INDEX IF NOT EXISTS index_trpg_save_pc_id_pc_revision ON trpg_save(pc_id, pc_revision)",
    "CREATE TABLE IF NOT EXISTS trpg_draft (save_id TEXT NOT NULL, draft_rev INTEGER NOT NULL, action_id TEXT, observed_head_seq INTEGER NOT NULL, observed_head_hash BLOB, text TEXT NOT NULL, selection_json TEXT, digest BLOB NOT NULL, state TEXT NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY(save_id, draft_rev), FOREIGN KEY(save_id) REFERENCES trpg_save(save_id) ON UPDATE NO ACTION ON DELETE CASCADE)",
    "CREATE TABLE IF NOT EXISTS trpg_turn (turn_id TEXT NOT NULL, save_id TEXT NOT NULL, action_id TEXT NOT NULL, draft_rev INTEGER NOT NULL, draft_digest BLOB NOT NULL, base_seq INTEGER NOT NULL, base_hash BLOB NOT NULL, phase TEXT NOT NULL, run_epoch INTEGER NOT NULL, route_hash BLOB NOT NULL, terminal_code TEXT, active_slot INTEGER, committed_seq INTEGER, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY(turn_id), FOREIGN KEY(save_id) REFERENCES trpg_save(save_id) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(save_id, committed_seq, turn_id) REFERENCES trpg_commit(save_id, seq, turn_id) ON UPDATE NO ACTION ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED)",
    "CREATE INDEX IF NOT EXISTS index_trpg_turn_save_id ON trpg_turn(save_id)",
    "CREATE INDEX IF NOT EXISTS index_trpg_turn_save_id_committed_seq_turn_id ON trpg_turn(save_id, committed_seq, turn_id)",
    "CREATE UNIQUE INDEX IF NOT EXISTS index_trpg_turn_turn_id_save_id ON trpg_turn(turn_id, save_id)",
    "CREATE TABLE IF NOT EXISTS trpg_turn_step (turn_id TEXT NOT NULL, step_no INTEGER NOT NULL, request_manifest TEXT, manifest_hash BLOB, wire_body BLOB, body_hash BLOB, payload_redacted INTEGER NOT NULL, sealed_envelope TEXT, envelope_hash BLOB, finish_reason TEXT, status TEXT NOT NULL, created_at INTEGER NOT NULL, sealed_at INTEGER, PRIMARY KEY(turn_id, step_no), FOREIGN KEY(turn_id) REFERENCES trpg_turn(turn_id) ON UPDATE NO ACTION ON DELETE CASCADE)",
    "CREATE INDEX IF NOT EXISTS index_trpg_turn_step_turn_id ON trpg_turn_step(turn_id)",
    "CREATE TABLE IF NOT EXISTS trpg_tool_execution (turn_id TEXT NOT NULL, step_no INTEGER NOT NULL, ordinal INTEGER NOT NULL, call_key TEXT NOT NULL, tool_name TEXT NOT NULL, validated_args TEXT NOT NULL, check_ref TEXT, result_json TEXT, result_digest BLOB, status TEXT NOT NULL, created_at INTEGER NOT NULL, settled_at INTEGER, PRIMARY KEY(turn_id, step_no, ordinal), FOREIGN KEY(turn_id, step_no) REFERENCES trpg_turn_step(turn_id, step_no) ON UPDATE NO ACTION ON DELETE CASCADE)",
    "CREATE INDEX IF NOT EXISTS index_trpg_tool_execution_turn_id_step_no ON trpg_tool_execution(turn_id, step_no)",
    "CREATE UNIQUE INDEX IF NOT EXISTS index_trpg_tool_execution_call_key ON trpg_tool_execution(call_key)",
    "CREATE TABLE IF NOT EXISTS trpg_provider_attempt (scope_id TEXT NOT NULL, step_no INTEGER NOT NULL, physical_no INTEGER NOT NULL, run_epoch INTEGER NOT NULL, provider_id TEXT NOT NULL, key_id TEXT, route_hash BLOB NOT NULL, state TEXT NOT NULL, usage_status TEXT NOT NULL, reserved_units INTEGER NOT NULL, settled_units INTEGER, input_digest BLOB NOT NULL, output_digest BLOB, error_code TEXT, created_at INTEGER NOT NULL, dispatched_at INTEGER, settled_at INTEGER, PRIMARY KEY(scope_id, step_no, physical_no))",
    "CREATE INDEX IF NOT EXISTS index_trpg_provider_attempt_scope_id_step_no ON trpg_provider_attempt(scope_id, step_no)",
    "CREATE INDEX IF NOT EXISTS index_trpg_provider_attempt_state ON trpg_provider_attempt(state)",
    "CREATE TABLE IF NOT EXISTS trpg_commit (save_id TEXT NOT NULL, seq INTEGER NOT NULL, kind TEXT NOT NULL, op_id TEXT NOT NULL, turn_id TEXT, base_hash BLOB, after_hash BLOB NOT NULL, patch_json TEXT, public_result_json TEXT, reward_receipt_json TEXT, formula_version TEXT NOT NULL, ruleset_version INTEGER NOT NULL, created_at INTEGER NOT NULL, PRIMARY KEY(save_id, seq), FOREIGN KEY(save_id) REFERENCES trpg_save(save_id) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(turn_id, save_id) REFERENCES trpg_turn(turn_id, save_id) ON UPDATE NO ACTION ON DELETE NO ACTION)",
    "CREATE INDEX IF NOT EXISTS index_trpg_commit_save_id ON trpg_commit(save_id)",
    "CREATE UNIQUE INDEX IF NOT EXISTS index_trpg_commit_save_id_op_id ON trpg_commit(save_id, op_id)",
    "CREATE UNIQUE INDEX IF NOT EXISTS index_trpg_commit_save_id_seq_turn_id ON trpg_commit(save_id, seq, turn_id)",
    "CREATE INDEX IF NOT EXISTS index_trpg_commit_turn_id_save_id ON trpg_commit(turn_id, save_id)",
    "CREATE TABLE IF NOT EXISTS trpg_state_snapshot (save_id TEXT NOT NULL, seq INTEGER NOT NULL, state_json TEXT NOT NULL, state_hash BLOB NOT NULL, checkpoint_kind TEXT NOT NULL, schema_version INTEGER NOT NULL, created_at INTEGER NOT NULL, PRIMARY KEY(save_id, seq), FOREIGN KEY(save_id, seq) REFERENCES trpg_commit(save_id, seq) ON UPDATE NO ACTION ON DELETE CASCADE)",
    "CREATE INDEX IF NOT EXISTS index_trpg_state_snapshot_save_id_seq ON trpg_state_snapshot(save_id, seq)",
)
