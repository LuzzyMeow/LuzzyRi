package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 41 → 42：`knowledge_base` 删掉重排相关两列 `rerank_model_id` / `rerank_enabled`。
 *
 * ## 为什么是 `DROP COLUMN`，而不是「建新表 + INSERT SELECT + DROP + RENAME」
 *
 * 这是本轮唯一**安全**的写法，原因是外键级联与 Room 的事务包裹：
 *
 * `knowledge_base` 有两张子表带 `ON DELETE CASCADE`（`knowledge_item.base_id`、
 * `knowledge_index_run.base_id`），而 `knowledge_item → knowledge_chunk → knowledge_embedding`
 * 又逐级级联。任何 `DROP TABLE knowledge_base` 都会顺着这条链把**条目、chunk 和全部向量**
 * 一起删光——库还在、向量没了，召回永远 0 命中且不报错。
 *
 * 通常的补救是迁移期 `PRAGMA foreign_keys = OFF`，但 **Room 把每个迁移放在事务里执行**，
 * 而 `PRAGMA foreign_keys` 在事务进行中是 **no-op**（SQLite 官方语义）。实测（sqlite3 3.53.4）：
 *
 * | 场景 | 结果 |
 * |---|---|
 * | 事务内 `PRAGMA foreign_keys=OFF` 后 `DROP TABLE` | 子表 **被清空**，事务内读回该 pragma 仍是 1 |
 * | `PRAGMA defer_foreign_keys=ON` + 重建 | 同样清空（CASCADE 是立即动作，不是延迟校验） |
 * | 事务内 `ALTER TABLE ... DROP COLUMN` | 子表 **完整保留**，`foreign_key_check` 无违规 |
 *
 * 所以「12 步重建」在这个 schema 上必然丢数据，不能用；`DROP COLUMN` 才是保数据的那个。
 *
 * ## API 26 能不能用 `DROP COLUMN`（需要 SQLite 3.35+）
 *
 * 能。应用 **不使用系统 SQLite**：`SQLiteConfiguration` 用
 * `RequerySQLiteOpenHelperFactory`（`com.github.rikkahub:sqlite-android`）打开数据库，
 * AAR 里为四个 ABI 都打包了 `libsqlite3x.so`，`SQLiteDatabase` 启动时 `System.loadLibrary("sqlite3x")`，
 * 没有回退到 `android.database.sqlite` 的分支。实测该 `libsqlite3x.so` 的版本串是 **3.50.4**，
 * 远高于 3.35。`AppDatabaseFactory.create` 是唯一的生产打开路径（`DataSourceModule`、
 * `BackupManager`、`LuzzyConfigMigration` 都走它），androidTest 也直接指定
 * `RequerySQLiteOpenHelperFactory`，因此 **minSdk 26 也不会落到系统 SQLite**。
 *
 * 另外两条前提也已核对：这两列没有被任何索引、外键或生成列引用（SQLite 会拒绝这种删除）；
 * `DROP COLUMN` 只改写建表语句，其余列的亲和性、NOT NULL、默认值（含 `chunk_separator`
 * 的两个换行）与 `group_id` 外键逐字节保留，索引仍然存在。
 *
 * 语句以 [MIGRATION_41_42_STATEMENTS] 暴露，单测用真实 `sqlite3` 执行它并核对
 * 「两列已删、其余列与默认值不变、索引与外键仍在、子表行数不变」。
 */
val Migration_41_42 = object : Migration(41, 42) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_41_42_STATEMENTS.forEach(db::execSQL)
    }
}

/** 迁移实际执行的 SQL，顺序有意义（先删两列，再核对没有留下违规）。 */
internal val MIGRATION_41_42_STATEMENTS: List<String> = listOf(
    "ALTER TABLE `knowledge_base` DROP COLUMN `rerank_model_id`",
    "ALTER TABLE `knowledge_base` DROP COLUMN `rerank_enabled`",
)
