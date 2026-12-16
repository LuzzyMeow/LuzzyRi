package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Preserve existing conversation titles as user-owned before enabling periodic automatic refresh. */
val Migration_43_44 = object : Migration(43, 44) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_43_44_STATEMENTS.forEach(db::execSQL)
    }
}

internal val MIGRATION_43_44_STATEMENTS = listOf(
    "ALTER TABLE conversationentity ADD COLUMN title_manually_edited INTEGER NOT NULL DEFAULT 1",
    "UPDATE conversationentity SET title_manually_edited = 0 WHERE trim(title) = ''",
)
