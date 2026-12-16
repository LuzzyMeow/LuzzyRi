package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 44 → 45：新增独立的本地 Markdown 笔记表组。
 *
 * 只新建 note_folder / note / note_tag / note_link / note_attachment 及其索引，不触碰任何既有
 * 会话、记忆或知识库表；知识库导入笔记时使用自己的 knowledge_note 副本，升级不会改写它们。
 */
val Migration_44_45 = object : Migration(44, 45) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_44_45_STATEMENTS.forEach(db::execSQL)
    }
}

internal val MIGRATION_44_45_STATEMENTS: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS `note_folder` (" +
        "`id` TEXT NOT NULL, " +
        "`parent_id` TEXT, " +
        "`name` TEXT NOT NULL, " +
        "`sort_order` INTEGER NOT NULL DEFAULT 0, " +
        "`created_at` INTEGER NOT NULL, " +
        "`updated_at` INTEGER NOT NULL, " +
        "PRIMARY KEY(`id`))",
    "CREATE INDEX IF NOT EXISTS `index_note_folder_parent_id` ON `note_folder` (`parent_id`)",
    "CREATE INDEX IF NOT EXISTS `index_note_folder_sort_order` ON `note_folder` (`sort_order`)",
    "CREATE TABLE IF NOT EXISTS `note` (" +
        "`id` TEXT NOT NULL, " +
        "`folder_id` TEXT, " +
        "`title` TEXT NOT NULL, " +
        "`markdown` TEXT NOT NULL, " +
        "`excerpt` TEXT NOT NULL, " +
        "`is_pinned` INTEGER NOT NULL DEFAULT 0, " +
        "`is_trashed` INTEGER NOT NULL DEFAULT 0, " +
        "`trashed_at` INTEGER, " +
        "`created_at` INTEGER NOT NULL, " +
        "`updated_at` INTEGER NOT NULL, " +
        "PRIMARY KEY(`id`))",
    "CREATE INDEX IF NOT EXISTS `index_note_folder_id` ON `note` (`folder_id`)",
    "CREATE INDEX IF NOT EXISTS `index_note_updated_at` ON `note` (`updated_at`)",
    "CREATE INDEX IF NOT EXISTS `index_note_is_trashed` ON `note` (`is_trashed`)",
    "CREATE INDEX IF NOT EXISTS `index_note_is_pinned` ON `note` (`is_pinned`)",
    "CREATE TABLE IF NOT EXISTS `note_tag` (" +
        "`note_id` TEXT NOT NULL, " +
        "`tag` TEXT NOT NULL, " +
        "`created_at` INTEGER NOT NULL, " +
        "PRIMARY KEY(`note_id`, `tag`), " +
        "FOREIGN KEY(`note_id`) REFERENCES `note`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_note_tag_tag` ON `note_tag` (`tag`)",
    "CREATE TABLE IF NOT EXISTS `note_link` (" +
        "`id` TEXT NOT NULL, " +
        "`source_note_id` TEXT NOT NULL, " +
        "`target_note_id` TEXT, " +
        "`target_title` TEXT NOT NULL, " +
        "`target_heading` TEXT, " +
        "`created_at` INTEGER NOT NULL, " +
        "PRIMARY KEY(`id`), " +
        "FOREIGN KEY(`source_note_id`) REFERENCES `note`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
        "FOREIGN KEY(`target_note_id`) REFERENCES `note`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
    "CREATE INDEX IF NOT EXISTS `index_note_link_source_note_id` ON `note_link` (`source_note_id`)",
    "CREATE INDEX IF NOT EXISTS `index_note_link_target_note_id` ON `note_link` (`target_note_id`)",
    "CREATE INDEX IF NOT EXISTS `index_note_link_target_title` ON `note_link` (`target_title`)",
    "CREATE TABLE IF NOT EXISTS `note_attachment` (" +
        "`id` TEXT NOT NULL, " +
        "`note_id` TEXT NOT NULL, " +
        "`display_name` TEXT NOT NULL, " +
        "`mime` TEXT, " +
        "`size_bytes` INTEGER NOT NULL DEFAULT 0, " +
        "`relative_path` TEXT NOT NULL, " +
        "`created_at` INTEGER NOT NULL, " +
        "PRIMARY KEY(`id`), " +
        "FOREIGN KEY(`note_id`) REFERENCES `note`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_note_attachment_note_id` ON `note_attachment` (`note_id`)",
)
