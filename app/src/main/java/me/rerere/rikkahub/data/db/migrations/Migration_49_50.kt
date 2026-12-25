package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val Migration_49_50 = object : Migration(49, 50) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_49_50_STATEMENTS.forEach(db::execSQL)
        TrpgSqlGuards.storyAndAssets.forEach(db::execSQL)
    }
}

internal val MIGRATION_49_50_STATEMENTS = listOf(
    "ALTER TABLE trpg_story_card ADD COLUMN owner TEXT NOT NULL DEFAULT 'LOCAL'",
    "ALTER TABLE trpg_story_card ADD COLUMN current_revision INTEGER",
    "ALTER TABLE trpg_story_card ADD COLUMN status TEXT NOT NULL DEFAULT 'DRAFT'",
    "ALTER TABLE trpg_story_card ADD COLUMN reward_namespace TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE trpg_story_card ADD COLUMN created_at INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE trpg_story_card ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
    "CREATE INDEX IF NOT EXISTS index_trpg_story_card_status ON trpg_story_card(status)",
    "CREATE INDEX IF NOT EXISTS index_trpg_story_card_updated_at ON trpg_story_card(updated_at)",
    "ALTER TABLE trpg_story_revision ADD COLUMN definition_json TEXT NOT NULL DEFAULT '{}'",
    "ALTER TABLE trpg_story_revision ADD COLUMN definition_hash BLOB NOT NULL DEFAULT X'0000000000000000000000000000000000000000000000000000000000000000'",
    "ALTER TABLE trpg_story_revision ADD COLUMN ruleset_id TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE trpg_story_revision ADD COLUMN ruleset_version INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE trpg_story_revision ADD COLUMN formula_version TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE trpg_story_revision ADD COLUMN assets_hash BLOB NOT NULL DEFAULT X'0000000000000000000000000000000000000000000000000000000000000000'",
    "ALTER TABLE trpg_story_revision ADD COLUMN validation_report_json TEXT NOT NULL DEFAULT '{}'",
    "ALTER TABLE trpg_story_revision ADD COLUMN status TEXT NOT NULL DEFAULT 'DRAFT'",
    "ALTER TABLE trpg_story_revision ADD COLUMN created_at INTEGER NOT NULL DEFAULT 0",
    "CREATE TABLE IF NOT EXISTS trpg_asset (asset_id BLOB NOT NULL, mime TEXT NOT NULL, byte_count INTEGER NOT NULL, license_status TEXT NOT NULL, attribution TEXT, local_only INTEGER NOT NULL, origin_json TEXT NOT NULL, created_at INTEGER NOT NULL, PRIMARY KEY(asset_id))",
    "CREATE TABLE IF NOT EXISTS trpg_asset_ref (owner_type TEXT NOT NULL, owner_id TEXT NOT NULL, asset_id BLOB NOT NULL, slot TEXT NOT NULL, ordinal INTEGER NOT NULL, pinned_hash BLOB NOT NULL, source_kind TEXT NOT NULL, source_id TEXT, source_content_hash BLOB, license_status TEXT NOT NULL, attribution_snapshot TEXT, imported_at INTEGER NOT NULL, created_at INTEGER NOT NULL, PRIMARY KEY(owner_type, owner_id, slot, ordinal), FOREIGN KEY(asset_id) REFERENCES trpg_asset(asset_id) ON UPDATE NO ACTION ON DELETE RESTRICT)",
    "CREATE INDEX IF NOT EXISTS index_trpg_asset_ref_asset_id ON trpg_asset_ref(asset_id)",
    "CREATE UNIQUE INDEX IF NOT EXISTS index_trpg_asset_ref_owner_type_owner_id_slot ON trpg_asset_ref(owner_type, owner_id, slot)",
)
