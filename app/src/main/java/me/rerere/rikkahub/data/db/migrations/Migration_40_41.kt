package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 40 → 41：`knowledge_chunk` 的唯一索引从 `(item_id, ordinal)` 改成 `(item_id, generation, ordinal)`。
 *
 * 为什么手写而不是 `AutoMigration`：Room 对这次「只改索引」的改动生成的是**整表重建**
 * （`CREATE _new_knowledge_chunk` → `INSERT ... SELECT` → `DROP TABLE knowledge_chunk` → `RENAME`）。
 * `knowledge_embedding.chunk_id` 上带着 `ON DELETE CASCADE`，只要迁移时连接开了
 * `PRAGMA foreign_keys = ON`，`DROP TABLE` 就会把**所有向量**级联删光——chunk 还在、向量没了，
 * 每个已建好的知识库升级后都会变成「召回永远 0 命中」，且没有任何报错。
 * （实测：同一套 SQL 在 `foreign_keys=ON` 下 2 条 embedding → 0 条，`defer_foreign_keys` 也挡不住，
 * 因为 CASCADE 是立即动作而非约束延迟校验；`foreign_keys=OFF` 下才保留。）
 * 迁移期外键是否开启取决于底层 SQLite 实现，不该赌；整表重建还要把全部 chunk 正文抄一遍。
 *
 * 这里只动索引：40 与 41 的表结构逐字相同（见 `41.json` 的 `createSql`），换掉唯一索引即可，
 * 既不碰数据也不触发级联。
 *
 * 旧索引 `(item_id, ordinal)` 唯一 ⇒ 同一 `item_id` 下 `ordinal` 不重复 ⇒ 新索引
 * `(item_id, generation, ordinal)` 必然也不重复，建索引不会因存量数据失败。
 *
 * SQL 以 [MIGRATION_40_41_STATEMENTS] 暴露，单测拿它和 `41.json` 声明的索引核对，防止漂移。
 */
val Migration_40_41 = object : Migration(40, 41) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_40_41_STATEMENTS.forEach(db::execSQL)
    }
}

/** 迁移实际执行的 SQL，顺序有意义（先删旧唯一索引再建新的）。 */
internal val MIGRATION_40_41_STATEMENTS: List<String> = listOf(
    "DROP INDEX IF EXISTS `index_knowledge_chunk_item_id_ordinal`",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_knowledge_chunk_item_id_generation_ordinal` " +
        "ON `knowledge_chunk` (`item_id`, `generation`, `ordinal`)",
)
