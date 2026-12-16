package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 42 → 43：新增 `knowledge_base_assistant`（知识库 ↔ 角色多对多绑定）。
 *
 * ## 为什么手写而不是 `AutoMigration`
 *
 * 这次改动本身只是「新增一张表 + 一条索引」，Room 的自动迁移也能做对。但本轮的教训是：
 * 同一版本号下只要还有一处结构变更落到 `knowledge_base`，Room 就会生成整表重建，而
 * `knowledge_item.base_id` / `knowledge_index_run.base_id` 带 `ON DELETE CASCADE`，
 * 一路级联到 `knowledge_chunk` → `knowledge_embedding`，`DROP TABLE knowledge_base` 会
 * 把**条目、分块和全部向量**删光（`Migration_40_41` 与 `Migration_41_42` 的注释里各有实测记录）。
 *
 * 所以这里的规则是固定的：**这个迁移只建新表，绝不碰任何已有表**。语句以
 * [MIGRATION_42_43_STATEMENTS] 暴露，单测拿它和 `43.json` 声明的 DDL 逐字核对，
 * 并用真实 SQLite 验证「升级前后 `knowledge_base` / `knowledge_item` / `knowledge_chunk` /
 * `knowledge_embedding` 的行数与内容一字不变」。
 *
 * ## 表结构
 *
 * - 联合主键 `(base_id, assistant_id)`：同一对绑定只能有一行。
 * - `base_id` 外键 `ON DELETE CASCADE`：删库时绑定自动消失。
 * - `assistant_id` **故意不加外键**：角色存在 DataStore 的 `Settings.assistants` JSON 里，
 *   数据库里没有可引用的父表。孤儿行由 `KnowledgeIndexRecovery.pruneAssistantBindings()`
 *   在应用启动时按当前角色列表清理。
 * - `assistant_id` 单列索引：工具侧每次调用都要「按角色查它能访问哪些库」，这是热路径。
 */
val Migration_42_43 = object : Migration(42, 43) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_42_43_STATEMENTS.forEach(db::execSQL)
    }
}

/** 迁移实际执行的 SQL。顺序有意义：先建表，再建索引。 */
internal val MIGRATION_42_43_STATEMENTS: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS `knowledge_base_assistant` (" +
        "`base_id` TEXT NOT NULL, " +
        "`assistant_id` TEXT NOT NULL, " +
        "`created_at` INTEGER NOT NULL, " +
        "PRIMARY KEY(`base_id`, `assistant_id`), " +
        "FOREIGN KEY(`base_id`) REFERENCES `knowledge_base`(`id`) " +
        "ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_knowledge_base_assistant_assistant_id` " +
        "ON `knowledge_base_assistant` (`assistant_id`)",
)
