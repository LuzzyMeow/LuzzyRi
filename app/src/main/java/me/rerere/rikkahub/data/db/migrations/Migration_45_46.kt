package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val Migration_45_46 = object : Migration(45, 46) {
    override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_45_46_STATEMENTS.forEach(db::execSQL) }
}

internal val MIGRATION_45_46_STATEMENTS = listOf(
    "CREATE TABLE IF NOT EXISTS `subagent_team` (`id` TEXT NOT NULL, `conversation_id` TEXT NOT NULL, `assistant_id` TEXT NOT NULL, `enabled` INTEGER NOT NULL DEFAULT 1, `status` TEXT NOT NULL DEFAULT 'active', `max_concurrent_runs` INTEGER NOT NULL DEFAULT 2, `max_total_runs` INTEGER NOT NULL DEFAULT 8, `max_depth` INTEGER NOT NULL DEFAULT 1, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, `revision` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_subagent_team_conversation_id` ON `subagent_team` (`conversation_id`)",
    "CREATE TABLE IF NOT EXISTS `subagent_run` (`id` TEXT NOT NULL, `team_id` TEXT NOT NULL, `parent_run_id` TEXT, `name` TEXT NOT NULL, `display_name` TEXT NOT NULL, `role` TEXT, `context_mode` TEXT NOT NULL, `model_id` TEXT, `agent_type` TEXT, `workspace_cwd` TEXT, `depth` INTEGER NOT NULL DEFAULT 0, `status` TEXT NOT NULL DEFAULT 'queued', `prompt` TEXT NOT NULL, `result_text` TEXT, `diagnostic` TEXT, `stop_reason` TEXT, `error_code` TEXT, `error_message` TEXT, `max_steps` INTEGER NOT NULL DEFAULT 64, `timeout_ms` INTEGER NOT NULL DEFAULT 600000, `token_budget` INTEGER, `used_tokens` INTEGER, `started_at` INTEGER, `finished_at` INTEGER, `cancel_requested_at` INTEGER, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, `revision` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`), FOREIGN KEY(`team_id`) REFERENCES `subagent_team`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
    "CREATE INDEX IF NOT EXISTS `index_subagent_run_team_id` ON `subagent_run` (`team_id`)",
    "CREATE INDEX IF NOT EXISTS `index_subagent_run_parent_run_id` ON `subagent_run` (`parent_run_id`)",
    "CREATE INDEX IF NOT EXISTS `index_subagent_run_status` ON `subagent_run` (`status`)",
    "CREATE INDEX IF NOT EXISTS `index_subagent_run_created_at` ON `subagent_run` (`created_at`)",
    "CREATE TABLE IF NOT EXISTS `subagent_message` (`id` TEXT NOT NULL, `team_id` TEXT NOT NULL, `sender_run_id` TEXT NOT NULL, `target_run_id` TEXT, `channel` TEXT NOT NULL, `reply_to_id` TEXT, `content_json` TEXT NOT NULL, `status` TEXT NOT NULL DEFAULT 'queued', `created_at` INTEGER NOT NULL, `delivered_at` INTEGER, `read_at` INTEGER, `error_message` TEXT, PRIMARY KEY(`id`), FOREIGN KEY(`team_id`) REFERENCES `subagent_team`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
    "CREATE INDEX IF NOT EXISTS `index_subagent_message_team_id_created_at` ON `subagent_message` (`team_id`, `created_at`)",
    "CREATE INDEX IF NOT EXISTS `index_subagent_message_target_run_id_status` ON `subagent_message` (`target_run_id`, `status`)",
    "CREATE TABLE IF NOT EXISTS `subagent_task` (`id` TEXT NOT NULL, `team_id` TEXT NOT NULL, `revision` INTEGER NOT NULL DEFAULT 1, `subject` TEXT NOT NULL, `description` TEXT NOT NULL, `status` TEXT NOT NULL DEFAULT 'pending', `owner_run_id` TEXT, `owner_name` TEXT, `blocked_by_json` TEXT NOT NULL DEFAULT '[]', `write_scopes_json` TEXT NOT NULL DEFAULT '[]', `result_summary` TEXT, `error_message` TEXT, `created_by_run_id` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, `completed_at` INTEGER, PRIMARY KEY(`id`), FOREIGN KEY(`team_id`) REFERENCES `subagent_team`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
    "CREATE INDEX IF NOT EXISTS `index_subagent_task_team_id_status` ON `subagent_task` (`team_id`, `status`)",
    "CREATE INDEX IF NOT EXISTS `index_subagent_task_owner_run_id` ON `subagent_task` (`owner_run_id`)",
    "CREATE INDEX IF NOT EXISTS `index_subagent_task_created_at` ON `subagent_task` (`created_at`)",
)
