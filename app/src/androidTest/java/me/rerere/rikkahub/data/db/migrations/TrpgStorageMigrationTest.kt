package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.sqlite.db.SupportSQLiteDatabase
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrpgStorageMigrationTest {
    private val databaseName = "trpg-storage-migration-test"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun freshRoomDatabaseHasAllTrpgTablesAndGuards() {
        val name = "trpg-storage-fresh-test"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(name)
        val database = AppDatabaseFactory.create(context, name)
        try {
            val tables = database.openHelper.writableDatabase.query(
                "SELECT name FROM sqlite_master WHERE type='table' AND name LIKE 'trpg_%' ORDER BY name",
            ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }
            assertEquals(18, tables.size)
            val guardCount = database.openHelper.writableDatabase.query(
                "SELECT name FROM sqlite_master WHERE type='trigger' AND name LIKE 'trpg_%'",
            ).use { cursor -> cursor.count }
            assertTrue("fresh database must install TRPG guards", guardCount >= 20)
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun version48UpgradesThroughAllThreeHandWrittenSteps() {
        helper.createDatabase(databaseName, 48).close()
        val database = helper.runMigrationsAndValidate(
            databaseName,
            51,
            true,
            Migration_48_49,
            Migration_49_50,
            Migration_50_51,
        )
        val tables = database.query(
            "SELECT name FROM sqlite_master WHERE type='table' AND name LIKE 'trpg_%'",
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }
        assertEquals(18, tables.size)
        val violations = database.query("PRAGMA foreign_key_check").use { cursor -> cursor.count }
        assertEquals(0, violations)
        val contractIndexes = database.query(
            "SELECT name FROM sqlite_master WHERE type='index' AND name IN ('index_trpg_commit_save_id_op_id', 'index_trpg_turn_turn_id_save_id', 'index_trpg_pc_ledger_pc_id_op_id')",
        ).use { cursor -> cursor.count }
        assertEquals(3, contractIndexes)
        database.close()
    }

    @Test
    fun guardsRejectInvalidForeignKeysTurnStatesAndImmutableCommits() {
        helper.createDatabase(databaseName, 48).close()
        val database = helper.runMigrationsAndValidate(
            databaseName,
            51,
            true,
            Migration_48_49,
            Migration_49_50,
            Migration_50_51,
        )
        try {
            database.expectFailure {
                execSQL(
                    "INSERT INTO trpg_save (save_id, story_card_id, story_revision, pc_id, pc_revision, root_lineage_id, origin_play_no, initial_projection_json, active_projection_json, state_json, state_hash, head_seq, difficulty, status, created_at, updated_at) VALUES ('bad', 'missing-story', 1, 'missing-pc', 1, 'bad', 0, '{}', '{}', '{}', zeroblob(32), 0, 'STANDARD', 'ACTIVE', 1, 1)",
                )
            }
            database.expectFailure {
                execSQL("INSERT INTO trpg_draft (save_id, draft_rev, observed_head_seq, text, digest, state, updated_at) VALUES ('missing-save', 1, 0, 'draft', zeroblob(32), 'EDITING', 1)")
            }
            database.execSQL("INSERT INTO trpg_story_card (story_card_id, owner, title, status, reward_namespace, created_at, updated_at) VALUES ('story', 'LOCAL', 'Story', 'DRAFT', 'reward', 1, 1)")
            database.execSQL("INSERT INTO trpg_story_revision (story_card_id, revision, definition_json, definition_hash, ruleset_id, ruleset_version, formula_version, assets_hash, validation_report_json, status, created_at) VALUES ('story', 1, '{}', zeroblob(32), 'rules', 1, 'v1', zeroblob(32), '{}', 'PUBLISHED', 1)")
            database.execSQL("UPDATE trpg_story_card SET current_revision=1, status='PUBLISHED' WHERE story_card_id='story'")
            database.execSQL("INSERT INTO trpg_pc (pc_id, name, profession_id, archived, head_revision, ledger_head_seq, created_at, updated_at) VALUES ('pc', 'PC', 'guard', 0, 1, 0, 1, 1)")
            database.execSQL("INSERT INTO trpg_pc_revision (pc_id, revision, build_json, build_hash, source, ruleset_family, formula_version, created_at) VALUES ('pc', 1, '{}', zeroblob(32), 'CREATE', 'rules', 'v1', 1)")
            database.execSQL("INSERT INTO trpg_save (save_id, story_card_id, story_revision, pc_id, pc_revision, root_lineage_id, origin_play_no, initial_projection_json, active_projection_json, state_json, state_hash, head_seq, memory_epoch, memory_min_seq, difficulty, status, created_at, updated_at) VALUES ('save', 'story', 1, 'pc', 1, 'save', 0, '{}', '{}', '{}', zeroblob(32), 0, 0, 1, 'STANDARD', 'ACTIVE', 1, 1)")
            database.expectFailure {
                execSQL("INSERT INTO trpg_turn (turn_id, save_id, action_id, draft_rev, draft_digest, base_seq, base_hash, phase, run_epoch, route_hash, active_slot, created_at, updated_at) VALUES ('bad-turn', 'save', 'action', 1, zeroblob(32), 0, zeroblob(32), 'UNKNOWN', 1, zeroblob(32), 1, 1, 1)")
            }
            database.execSQL("INSERT INTO trpg_commit (save_id, seq, kind, op_id, after_hash, formula_version, ruleset_version, created_at) VALUES ('save', 0, 'BASE', 'base-op', zeroblob(32), 'v1', 1, 1)")
            database.execSQL("INSERT INTO trpg_state_snapshot (save_id, seq, state_json, state_hash, checkpoint_kind, schema_version, created_at) VALUES ('save', 0, '{}', zeroblob(32), 'BASE', 1, 1)")
            database.expectFailure { execSQL("UPDATE trpg_commit SET op_id='changed' WHERE save_id='save' AND seq=0") }
            database.expectFailure { execSQL("DELETE FROM trpg_state_snapshot WHERE save_id='save' AND seq=0") }
            database.expectFailure {
                execSQL("INSERT INTO trpg_memory (save_id, source_seq, source_kind, memory_epoch, source_digest, status, updated_at) VALUES ('save', 0, 'PLAY', 1, zeroblob(32), 'PENDING', 1)")
            }
            database.execSQL("PRAGMA foreign_keys=ON")
            database.execSQL("DELETE FROM trpg_save WHERE save_id='save'")
            assertEquals(
                0,
                database.query("SELECT count(*) FROM trpg_commit WHERE save_id='save'").use { cursor ->
                    if (cursor.moveToFirst()) cursor.getInt(0) else -1
                },
            )
            database.execSQL("INSERT INTO trpg_story_card (story_card_id, owner, title, status, reward_namespace, created_at, updated_at) VALUES ('story2', 'LOCAL', 'Story 2', 'DRAFT', 'reward2', 1, 1)")
            database.execSQL("INSERT INTO trpg_story_revision (story_card_id, revision, definition_json, definition_hash, ruleset_id, ruleset_version, formula_version, assets_hash, validation_report_json, status, created_at) VALUES ('story2', 1, '{}', zeroblob(32), 'rules', 1, 'v1', zeroblob(32), '{}', 'PUBLISHED', 1)")
            database.execSQL("UPDATE trpg_story_card SET current_revision=1, status='PUBLISHED' WHERE story_card_id='story2'")
            database.execSQL("INSERT INTO trpg_save (save_id, story_card_id, story_revision, pc_id, pc_revision, root_lineage_id, origin_play_no, initial_projection_json, active_projection_json, state_json, state_hash, head_seq, memory_epoch, memory_min_seq, difficulty, status, created_at, updated_at) VALUES ('save2', 'story2', 1, 'pc', 1, 'save2', 0, '{}', '{}', '{}', zeroblob(32), 0, 0, 1, 'STANDARD', 'ACTIVE', 1, 1)")
            database.execSQL("INSERT INTO trpg_commit (save_id, seq, kind, op_id, after_hash, formula_version, ruleset_version, created_at) VALUES ('save2', 0, 'BASE', 'base-op2', zeroblob(32), 'v1', 1, 1)")
            database.expectFailure { execSQL("DELETE FROM trpg_commit WHERE save_id='save2' AND seq=0") }
            database.expectFailure { execSQL("UPDATE trpg_commit SET op_id='x' WHERE save_id='save2' AND seq=0") }
        } finally {
            database.close()
        }
    }

    private fun SupportSQLiteDatabase.expectFailure(block: SupportSQLiteDatabase.() -> Unit) {
        var failed = false
        try {
            block()
        } catch (_: Exception) {
            failed = true
        }
        assertTrue("expected SQL constraint/trigger rejection", failed)
    }
}
