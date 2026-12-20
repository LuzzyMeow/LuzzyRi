package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 移除已下线的本地 Markdown 笔记表组；知识库自身的 `knowledge_note` 属于知识库条目，
 * 不在此次删除范围内。
 */
val Migration_46_47 = object : Migration(46, 47) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_46_47_STATEMENTS.forEach(db::execSQL)
    }
}

internal val MIGRATION_46_47_STATEMENTS = listOf(
    "DROP TABLE IF EXISTS `note_attachment`",
    "DROP TABLE IF EXISTS `note_link`",
    "DROP TABLE IF EXISTS `note_tag`",
    "DROP TABLE IF EXISTS `note`",
    "DROP TABLE IF EXISTS `note_folder`",
)
