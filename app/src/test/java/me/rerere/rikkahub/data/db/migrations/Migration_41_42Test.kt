package me.rerere.rikkahub.data.db.migrations

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * 41 → 42 迁移的真实 SQLite 校验（本项目单测没有 Robolectric，起不了真实 Room）。
 *
 * 这轮的重点不是「列删掉了」，而是**子表一行都没少**：
 * `knowledge_base → knowledge_item → knowledge_chunk → knowledge_embedding` 全程
 * `ON DELETE CASCADE`，任何整表重建都会把向量级联删光（见 [Migration_41_42] 的实测记录）。
 *
 * 测试直接取 `41.json` 的建表 SQL 造一份带数据的库，执行迁移语句，再核对：
 * 1. 两列已删、其余列一个不少；
 * 2. 每列的亲和性 / NOT NULL / 默认值（含 `chunk_separator` 的两个换行）逐字节不变；
 * 3. 两条索引与 `group_id` 外键仍在；
 * 4. `knowledge_item` / `knowledge_chunk` / `knowledge_embedding` 行数不变，`foreign_key_check` 无违规。
 *
 * 用 `sqlite3` 命令行执行；本机没有 sqlite3 时跳过，不伪造结果。
 */
class Migration_41_42Test {

    private val schemaDir = File("schemas/me.rerere.rikkahub.data.db.AppDatabase")

    @Test
    fun `迁移只删两列且不重建表`() {
        assertEquals("应只执行两条 DROP COLUMN", 2, MIGRATION_41_42_STATEMENTS.size)
        MIGRATION_41_42_STATEMENTS.forEach { sql ->
            val upper = sql.uppercase()
            assertTrue("迁移只应删列：$sql", upper.contains("DROP COLUMN"))
            assertTrue("迁移不应 DROP TABLE（会级联删掉向量）：$sql", !upper.contains("DROP TABLE"))
            assertTrue("迁移不应重建表：$sql", !upper.contains("CREATE TABLE"))
            assertTrue("迁移不应 INSERT/SELECT 抄数据：$sql", !upper.contains("INSERT INTO"))
        }
        assertTrue(
            "应删 rerank_model_id",
            MIGRATION_41_42_STATEMENTS.any { it.contains("`rerank_model_id`") },
        )
        assertTrue(
            "应删 rerank_enabled",
            MIGRATION_41_42_STATEMENTS.any { it.contains("`rerank_enabled`") },
        )
    }

    @Test
    fun `迁移与 42 json 声明一致`() {
        val schema = schemaDir.resolve("42.json").readText()
        // 按「下一个 tableName」截取 knowledge_base 这一块：entity 在 json 里的先后顺序不稳定，
        // 不能假设 knowledge_base_group 一定排在它后面。
        val start = schema.indexOf("\"tableName\": \"knowledge_base\",")
        assertTrue("42.json 应声明 knowledge_base", start >= 0)
        val next = schema.indexOf("\"tableName\":", start + 20)
        val baseBlock = schema.substring(start, if (next > start) next else schema.length)
        assertTrue(
            "42.json 的 knowledge_base 不应再有 rerank_model_id",
            !baseBlock.contains("rerank_model_id"),
        )
        assertTrue(
            "42.json 的 knowledge_base 不应再有 rerank_enabled",
            !baseBlock.contains("rerank_enabled"),
        )
        assertTrue("42.json 应保留 embedding_model_id", baseBlock.contains("embedding_model_id"))
        assertTrue("42.json 应保留 dimensions", baseBlock.contains("dimensions"))
        // 知识库绑定角色关联表是 43 才引入的，不该出现在 42 的 schema 里。
        assertTrue(
            "42.json 不应包含 knowledge_base_assistant（那是 43 的表）",
            !schema.contains("\"tableName\": \"knowledge_base_assistant\""),
        )
    }

    @Test
    fun `真实 sqlite 执行迁移后子表与默认值都不变`() {
        val sqlite = findSqlite3()
        assumeTrue("本机没有 sqlite3，跳过真实执行校验", sqlite != null)

        val script = File.createTempFile("migration_41_42", ".sql")
        script.deleteOnExit()
        script.writeText(buildScript())

        val process = ProcessBuilder(sqlite, ":memory:", ".read ${script.absolutePath}")
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        assertTrue("sqlite3 超时", process.waitFor(60, TimeUnit.SECONDS))
        assertEquals("sqlite3 执行失败：\n$output", 0, process.exitValue())

        val failures = output.lines().filter { it.startsWith("FAIL ") }
        assertTrue("迁移校验失败：\n" + failures.joinToString("\n"), failures.isEmpty())
        assertTrue("缺少 ok 标记：\n$output", output.contains("OK columns"))
    }

    private fun buildScript(): String {
        val schema = schemaDir.resolve("41.json").readText()
        val entities = JsonInstant.parseToJsonElement(schema).jsonObject["database"]!!
            .jsonObject["entities"]!!.jsonArray.map { it.jsonObject }

        fun createSql(table: String): String {
            val entity = entities.first { it["tableName"]!!.jsonPrimitive.content == table }
            return entity["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)
        }

        fun indexSql(table: String): List<String> {
            val entity = entities.first { it["tableName"]!!.jsonPrimitive.content == table }
            val indices = entity["indices"]?.jsonArray ?: return emptyList()
            return indices.map {
                it.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)
            }
        }

        // 级联链上的全部真实表结构，直接用 41.json 的 createSql，避免测试自己抄错列。
        val tables = listOf(
            "knowledge_base_group",
            "knowledge_base",
            "knowledge_item",
            "knowledge_chunk",
            "knowledge_embedding",
        )

        return buildString {
            appendLine("PRAGMA foreign_keys=ON;")
            tables.forEach { table ->
                appendLine(createSql(table) + ";")
                indexSql(table).forEach { appendLine(it + ";") }
            }

            // 1 个分组、1 个库、2 个条目、4 个 chunk、4 条向量——覆盖每一级 CASCADE。
            appendLine("INSERT INTO knowledge_base_group VALUES('g1','默认',0,1,1);")
            appendLine(
                "INSERT INTO knowledge_base(`id`,`name`,`group_id`,`embedding_model_id`," +
                    "`embedding_provider_id`,`dimensions`,`rerank_model_id`,`rerank_enabled`," +
                    "`chunk_size`,`chunk_overlap`,`chunk_strategy`,`chunk_separator`,`top_k`," +
                    "`threshold`,`hybrid_search`,`status`,`generation`,`item_count`," +
                    "`created_at`,`updated_at`) VALUES(" +
                    "'b1','TestKB','g1','m1','p1',768,'r1',1,1024,200,'structured'," +
                    "'" + "\n\n" + "',6,0.5,0,'idle',0,0,100,200);",
            )
            appendLine(
                "INSERT INTO knowledge_item(`id`,`base_id`,`parent_id`,`type`,`title`," +
                    "`status`,`created_at`,`updated_at`) VALUES" +
                    "('i1','b1',NULL,'file','a','ready',1,1)," +
                    "('i2','b1',NULL,'file','b','ready',1,1);",
            )
            appendLine(
                "INSERT INTO knowledge_chunk(`id`,`item_id`,`base_id`,`ordinal`,`text`," +
                    "`token_estimate`,`content_hash`,`created_at`) VALUES" +
                    "('c1','i1','b1',0,'t1',1,'h1',1),('c2','i1','b1',1,'t2',1,'h2',1)," +
                    "('c3','i2','b1',0,'t3',1,'h3',1),('c4','i2','b1',1,'t4',1,'h4',1);",
            )
            appendLine(
                "INSERT INTO knowledge_embedding(`chunk_id`,`model_id`,`dimensions`,`vector_q`," +
                    "`scale`,`content_hash`,`updated_at`) VALUES" +
                    "('c1','m1',768,'v1',1.0,'h1',1),('c2','m1',768,'v2',1.0,'h2',1)," +
                    "('c3','m1',768,'v3',1.0,'h3',1),('c4','m1',768,'v4',1.0,'h4',1);",
            )

            appendLine(
                "CREATE TABLE _before_cols AS SELECT name, type, \"notnull\", dflt_value " +
                    "FROM pragma_table_info('knowledge_base');",
            )

            // ---- 真正执行的迁移 ----
            MIGRATION_41_42_STATEMENTS.forEach { appendLine(it + ";") }

            // ---- 断言：每条都输出 'OK xxx' 或 'FAIL xxx' ----
            appendLine(
                "SELECT CASE WHEN (SELECT count(*) FROM pragma_table_info('knowledge_base') " +
                    "WHERE name LIKE 'rerank%') = 0 THEN 'OK rerank-cols-gone' " +
                    "ELSE 'FAIL rerank cols still present' END;",
            )
            appendLine(
                "SELECT CASE WHEN (SELECT count(*) FROM pragma_table_info('knowledge_base')) = 18 " +
                    "THEN 'OK columns' ELSE 'FAIL column count ' || " +
                    "(SELECT count(*) FROM pragma_table_info('knowledge_base')) END;",
            )
            appendLine(
                "SELECT CASE WHEN NOT EXISTS (" +
                    "SELECT 1 FROM _before_cols b " +
                    "JOIN pragma_table_info('knowledge_base') a ON a.name = b.name " +
                    "WHERE b.name NOT LIKE 'rerank%' AND (" +
                    "ifnull(a.dflt_value,'<null>') <> ifnull(b.dflt_value,'<null>') " +
                    "OR a.\"notnull\" <> b.\"notnull\" OR a.type <> b.type)) " +
                    "THEN 'OK metadata' ELSE 'FAIL column metadata changed' END;",
            )
            appendLine(
                "SELECT CASE WHEN (SELECT count(*) FROM pragma_index_list('knowledge_base') " +
                    "WHERE name IN ('index_knowledge_base_group_id'," +
                    "'index_knowledge_base_updated_at')) = 2 " +
                    "THEN 'OK indexes' ELSE 'FAIL indexes missing' END;",
            )
            appendLine(
                "SELECT CASE WHEN (SELECT count(*) FROM pragma_foreign_key_list('knowledge_base') " +
                    "WHERE \"table\" = 'knowledge_base_group') = 1 " +
                    "THEN 'OK fk' ELSE 'FAIL group_id foreign key missing' END;",
            )
            appendLine(
                "SELECT CASE WHEN (SELECT count(*) FROM pragma_foreign_key_check) = 0 " +
                    "THEN 'OK fk-check' ELSE 'FAIL foreign_key_check violations' END;",
            )
            appendLine(
                "SELECT CASE WHEN (SELECT count(*) FROM knowledge_item) = 2 " +
                    "AND (SELECT count(*) FROM knowledge_chunk) = 4 " +
                    "AND (SELECT count(*) FROM knowledge_embedding) = 4 " +
                    "THEN 'OK children' ELSE 'FAIL child rows lost: items=' || " +
                    "(SELECT count(*) FROM knowledge_item) || ' chunks=' || " +
                    "(SELECT count(*) FROM knowledge_chunk) || ' embeddings=' || " +
                    "(SELECT count(*) FROM knowledge_embedding) END;",
            )
            appendLine(
                "SELECT CASE WHEN EXISTS (SELECT 1 FROM knowledge_base WHERE id='b1' " +
                    "AND name='TestKB' AND group_id='g1' AND embedding_model_id='m1' " +
                    "AND dimensions=768 AND created_at=100 AND updated_at=200) " +
                    "THEN 'OK row-data' ELSE 'FAIL row data changed' END;",
            )
            // chunk_separator 的默认值是两个换行，必须逐字节不变（hex 270A0A27）。
            appendLine(
                "SELECT CASE WHEN hex((SELECT dflt_value FROM pragma_table_info('knowledge_base') " +
                    "WHERE name='chunk_separator')) = '270A0A27' " +
                    "THEN 'OK separator' ELSE 'FAIL chunk_separator default: ' || " +
                    "hex((SELECT dflt_value FROM pragma_table_info('knowledge_base') " +
                    "WHERE name='chunk_separator')) END;",
            )
        }
    }

    /** 找 `sqlite3` 可执行文件；项目里 SDK 的 platform-tools 自带一份。 */
    private fun findSqlite3(): String? {
        val candidates = buildList {
            System.getenv("PATH")?.split(File.pathSeparator)?.forEach {
                add(File(it, "sqlite3.exe"))
                add(File(it, "sqlite3"))
            }
            add(File("D:/.Luzzy/Tool/Android/Sdk/platform-tools/sqlite3.exe"))
        }
        return candidates.firstOrNull { it.isFile }?.absolutePath
    }
}
