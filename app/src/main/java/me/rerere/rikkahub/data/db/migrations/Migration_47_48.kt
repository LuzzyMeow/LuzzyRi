package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** 新增群聊运行态表（成员与群聊级设置保存在 Settings.assistants 的同级群聊记录中）。 */
val Migration_47_48 = object : Migration(47, 48) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_47_48_STATEMENTS.forEach(db::execSQL)
    }
}

internal val MIGRATION_47_48_STATEMENTS = listOf(
    "DROP TABLE IF EXISTS `group_chat_run`",
    "CREATE TABLE IF NOT EXISTS `group_chat_run` (" +
        "`id` TEXT NOT NULL, `conversation_id` TEXT NOT NULL, `group_id` TEXT NOT NULL, " +
        "`user_node_id` TEXT NOT NULL, `status` TEXT NOT NULL, `speaking_mode` TEXT NOT NULL, " +
        "`speaker_sequence_json` TEXT NOT NULL, `cursor` INTEGER NOT NULL, " +
        "`round_index` INTEGER NOT NULL, `speaker_index` INTEGER NOT NULL, " +
        "`guard_count` INTEGER NOT NULL, `last_error` TEXT, " +
        "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    "CREATE INDEX IF NOT EXISTS `index_group_chat_run_conversation_id` ON `group_chat_run` (`conversation_id`)",
    "CREATE INDEX IF NOT EXISTS `index_group_chat_run_status` ON `group_chat_run` (`status`)",
    // 2.4.1 子代理对齐 DSH：记录路由、推理强度、任务说明与完成上下文
    "ALTER TABLE `subagent_run` ADD COLUMN `provider_id` TEXT",
    "ALTER TABLE `subagent_run` ADD COLUMN `reasoning_effort` TEXT",
    "ALTER TABLE `subagent_run` ADD COLUMN `task_description` TEXT",
    "ALTER TABLE `subagent_run` ADD COLUMN `completed_context_json` TEXT",
)
