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
 * 42 → 43 迁移的校验：新增 `knowledge_base_assistant`（知识库 ↔ 角色多对多绑定）。
 *
 * 两道关：
 * 1. 语句级：只有 `CREATE TABLE` + `CREATE INDEX`，**没有任何** `DROP TABLE` / `INSERT` /
 *    `ALTER TABLE`——本轮已有两次实测证明，动 `knowledge_base` 会顺着
 *    `knowledge_item → knowledge_chunk → knowledge_embedding` 的 CASCADE 把向量删光。
 * 2. 真实 SQLite：用 `42.json` 的建表 SQL 造一份带数据的库 → 执行迁移 → 核对
 *    所有既有表的行数、正文、向量逐字不变，新表的列 / 主键 / 外键 / 索引与 `43.json` 一致，
 *    并且删库时绑定确实被 CASCADE 删掉、`foreign_key_check` 无违规。
 *
 * 用 `sqlite3` 命令行执行；本机没有 sqlite3 时跳过，不伪造结果。
 */
class Migration_42_43Test {

    private val schemaDir = File("schemas/me.rerere.rikkahub.data.db.AppDatabase")

    @Test
    fun `迁移只建新表与新索引`() {
        assertEquals("应只执行两条语句（建表 + 建索引）", 2, MIGRATION_42_43_STATEMENTS.size)
        assertTrue(
            "第一条应是 CREATE TABLE knowledge_base_assistant，实际：${MIGRATION_42_43_STATEMENTS[0]}",
            MIGRATION_42_43_STATEMENTS[0].startsWith("CREATE TABLE IF NOT EXISTS `knowledge_base_assistant`"),
        )
        assertTrue(
            "第二条应是 assistant_id 单列索引，实际：${MIGRATION_42_43_STATEMENTS[1]}",
            MIGRATION_42_43_STATEMENTS[1].startsWith(
                "CREATE INDEX IF NOT EXISTS `index_knowledge_base_assistant_assistant_id`"
            ),
        )
        MIGRATION_42_43_STATEMENTS.forEach { sql ->
            val upper = sql.uppercase()
            assertTrue("迁移不应 DROP TABLE：$sql", !upper.contains("DROP TABLE"))
            assertTrue("迁移不应 ALTER 已有表：$sql", !upper.contains("ALTER TABLE"))
            assertTrue("迁移不应 INSERT/SELECT 抄数据：$sql", !upper.contains("INSERT INTO"))
            assertTrue("迁移不应改已有表的索引：$sql", !upper.contains("DROP INDEX"))
        }
    }

    @Test
    fun `迁移建的表与索引与 43 json 声明逐字一致`() {
        val schema = ReadSchema(schemaDir.resolve("43.json").readText())
        val declaredCreate = schema.createSql("knowledge_base_assistant")
            .replace("\${TABLE_NAME}", "knowledge_base_assistant")
        assertEquals(
            "迁移建表 SQL 必须与 43.json 逐字一致，否则 onValidateSchema 会报 schema 不一致",
            declaredCreate,
            MIGRATION_42_43_STATEMENTS[0],
        )
        val declaredIndex = schema.indexSql("knowledge_base_assistant")
        assertEquals(
            "迁移索引必须与 43.json 逐字一致",
            declaredIndex,
            listOf(MIGRATION_42_43_STATEMENTS[1]),
        )
        // 新 schema 里 42 已有的表一个不少、列一个不多。
        assertTrue(
            "43.json 应保留 8 张既有 knowledge_* 表",
            listOf(
                "knowledge_base_group", "knowledge_base", "knowledge_item", "knowledge_note",
                "knowledge_url_snapshot", "knowledge_chunk", "knowledge_embedding", "knowledge_index_run",
            ).all { schema.hasTable(it) },
        )
        assertTrue(
            "42.json 不应包含 knowledge_base_assistant（它是 43 才引入的表）",
            !ReadSchema(schemaDir.resolve("42.json").readText()).hasTable("knowledge_base_assistant"),
        )
    }

    @Test
    fun `真实 sqlite 执行迁移后既有表数据一行不少`() {
        val sqlite = findSqlite3()
        assumeTrue("本机没有 sqlite3，跳过真实执行校验", sqlite != null)

        val script = File.createTempFile("migration_42_43", ".sql")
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
        assertTrue("缺少 ok 标记：\n$output", output.contains("OK data-preserved"))
        assertTrue("缺少 ok 标记：\n$output", output.contains("OK new-table-shape"))
        assertTrue("缺少 ok 标记：\n$output", output.contains("OK cascade"))
        assertTrue("缺少 ok 标记：\n$output", output.contains("OK fk-check"))
    }

    private fun buildScript(): String {
        val schema = ReadSchema(schemaDir.resolve("42.json").readText())
        return buildString {
            appendLine("PRAGMA foreign_keys = ON;")

            // ---- 用 42.json 的 DDL 建一份 v42 的库（全部表 + 索引，避免漏掉外键父表）----
            schema.allTables().forEach { table ->
                appendLine(schema.createSql(table).replace("\${TABLE_NAME}", table) + ";")
                schema.indexSql(table).forEach { index ->
                    appendLine(index.replace("\${TABLE_NAME}", table) + ";")
                }
            }

            // ---- 造数据：两个库、各自条目 / 分块 / 向量 / 运行记录 ----
            appendLine(
                "INSERT INTO knowledge_base (id,name,group_id,embedding_model_id,embedding_provider_id," +
                    "dimensions,chunk_size,chunk_overlap,chunk_strategy,chunk_separator,top_k,threshold," +
                    "hybrid_search,status,generation,item_count,created_at,updated_at) VALUES " +
                    "('b1','TestKB',NULL,'m1','p1',768,1024,200,'structured',char(10)||char(10),6,0.0,0," +
                    "'idle',1,1,100,200), ('b2','OtherKB',NULL,'m1','p1',768,1024,200,'structured'," +
                    "char(10)||char(10),6,0.0,0,'idle',1,1,300,400);"
            )
            appendLine(
                "INSERT INTO knowledge_item (id,base_id,parent_id,type,title,source_uri,relative_path,mime," +
                    "size_bytes,content_hash,status,error_code,error_message,chunk_count,indexed_generation," +
                    "sort_order,created_at,updated_at) VALUES " +
                    "('i1','b1',NULL,'note','笔记一',NULL,NULL,NULL,0,'h1','completed',NULL,NULL,1,1,0,100,100)," +
                    "('i2','b2',NULL,'note','笔记二',NULL,NULL,NULL,0,'h2','completed',NULL,NULL,1,1,0,300,300);"
            )
            appendLine(
                "INSERT INTO knowledge_chunk (id,item_id,base_id,ordinal,text,token_estimate,start_offset," +
                    "end_offset,heading,content_hash,generation,created_at) VALUES " +
                    "('c1','i1','b1',0,'向量检索的正文片段 A','4',0,10,'小节','h1',1,100)," +
                    "('c2','i2','b2',0,'另一个库的正文片段 B','4',0,10,NULL,'h2',1,300);"
            )
            appendLine(
                "INSERT INTO knowledge_embedding (chunk_id,model_id,dimensions,vector_q,scale,content_hash," +
                    "updated_at) VALUES ('c1','m1',4,'AQIDBA==',0.125,'h1',100)," +
                    "('c2','m1',4,'BAUGBw==',0.25,'h2',300);"
            )
            appendLine(
                "INSERT INTO knowledge_index_run (id,base_id,generation,phase,total_items,done_items," +
                    "failed_items,current_item_id,cancel_requested,started_at,finished_at,error_message) VALUES " +
                    "('r1','b1',1,'commit',1,1,0,NULL,0,100,200,NULL);"
            )
            appendLine(
                "INSERT INTO knowledge_note (item_id,markdown,updated_at) VALUES ('i1','# 笔记一',100);"
            )

            // ---- 迁移前指纹 ----
            appendLine(
                "CREATE TABLE _before AS SELECT " +
                    "'base=' || (SELECT count(*) FROM knowledge_base) || " +
                    "' item=' || (SELECT count(*) FROM knowledge_item) || " +
                    "' chunk=' || (SELECT count(*) FROM knowledge_chunk) || " +
                    "' emb=' || (SELECT count(*) FROM knowledge_embedding) || " +
                    "' run=' || (SELECT count(*) FROM knowledge_index_run) || " +
                    "' note=' || (SELECT count(*) FROM knowledge_note) AS fp, " +
                    "(SELECT vector_q || '/' || scale FROM knowledge_embedding WHERE chunk_id='c1') AS vec, " +
                    "(SELECT text FROM knowledge_chunk WHERE id='c1') AS txt;"
            )

            // ---- 真正执行的迁移 ----
            MIGRATION_42_43_STATEMENTS.forEach { appendLine(it + ";") }

            // ---- 校验 1：既有表数据一行不少、内容逐字不变 ----
            appendLine(
                "SELECT CASE WHEN (SELECT fp FROM _before) = (" +
                    "SELECT 'base=' || (SELECT count(*) FROM knowledge_base) || " +
                    "' item=' || (SELECT count(*) FROM knowledge_item) || " +
                    "' chunk=' || (SELECT count(*) FROM knowledge_chunk) || " +
                    "' emb=' || (SELECT count(*) FROM knowledge_embedding) || " +
                    "' run=' || (SELECT count(*) FROM knowledge_index_run) || " +
                    "' note=' || (SELECT count(*) FROM knowledge_note)) " +
                    "AND (SELECT vec FROM _before) = (SELECT vector_q || '/' || scale FROM knowledge_embedding WHERE chunk_id='c1') " +
                    "AND (SELECT txt FROM _before) = (SELECT text FROM knowledge_chunk WHERE id='c1') " +
                    "THEN 'OK data-preserved' ELSE 'FAIL data changed' END;"
            )

            // ---- 校验 2：新表列 / 主键 / 外键 / 索引与 43.json 一致 ----
            appendLine(
                "SELECT CASE WHEN (SELECT group_concat(name || ':' || type || ':' || \"notnull\", ',') " +
                    "FROM (SELECT * FROM pragma_table_info('knowledge_base_assistant') ORDER BY cid)) = " +
                    "'base_id:TEXT:1,assistant_id:TEXT:1,created_at:INTEGER:1' " +
                    "THEN 'OK new-table-shape' ELSE 'FAIL new table columns: ' || " +
                    "(SELECT group_concat(name || ':' || type, ',') FROM pragma_table_info('knowledge_base_assistant')) END;"
            )
            appendLine(
                "SELECT CASE WHEN " +
                    "(SELECT pk FROM pragma_table_info('knowledge_base_assistant') WHERE name='base_id') = 1 " +
                    "AND (SELECT pk FROM pragma_table_info('knowledge_base_assistant') WHERE name='assistant_id') = 2 " +
                    "AND (SELECT pk FROM pragma_table_info('knowledge_base_assistant') WHERE name='created_at') = 0 " +
                    "THEN 'OK pk' ELSE 'FAIL pk' END;"
            )
            appendLine(
                "SELECT CASE WHEN EXISTS (SELECT 1 FROM pragma_foreign_key_list('knowledge_base_assistant') " +
                    "WHERE \"table\"='knowledge_base' AND \"from\"='base_id' AND \"to\"='id' AND on_delete='CASCADE') " +
                    "THEN 'OK fk' ELSE 'FAIL fk' END;"
            )
            appendLine(
                "SELECT CASE WHEN EXISTS (SELECT 1 FROM pragma_index_list('knowledge_base_assistant') " +
                    "WHERE name='index_knowledge_base_assistant_assistant_id') " +
                    "THEN 'OK index' ELSE 'FAIL index' END;"
            )

            // ---- 校验 3：绑定写入 + 删库时 CASCADE 生效，另一个库的绑定不受影响 ----
            appendLine(
                "INSERT INTO knowledge_base_assistant (base_id,assistant_id,created_at) VALUES " +
                    "('b1','a1',1),('b1','a2',2),('b2','a2',3);"
            )
            appendLine(
                "SELECT CASE WHEN (SELECT count(*) FROM knowledge_base_assistant) = 3 THEN 'OK insert' ELSE 'FAIL insert' END;"
            )
            appendLine("DELETE FROM knowledge_base WHERE id='b1';")
            appendLine(
                "SELECT CASE WHEN (SELECT count(*) FROM knowledge_base_assistant WHERE base_id='b1') = 0 " +
                    "AND (SELECT count(*) FROM knowledge_base_assistant WHERE base_id='b2') = 1 " +
                    "THEN 'OK cascade' ELSE 'FAIL cascade: ' || (SELECT count(*) FROM knowledge_base_assistant) END;"
            )

            // ---- 校验 4：整个库外键完整性 ----
            appendLine("SELECT CASE WHEN NOT EXISTS (SELECT 1 FROM pragma_foreign_key_check) THEN 'OK fk-check' ELSE 'FAIL fk-check' END;")
        }
    }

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

/** 极简读取 Room 导出的 schema json：只要建表/建索引语句与表名。 */
private class ReadSchema(private val raw: String) {
    private val entities = JsonInstant.parseToJsonElement(raw).jsonObject["database"]!!
        .jsonObject["entities"]!!.jsonArray.map { it.jsonObject }

    fun allTables(): List<String> = entities.map { it["tableName"]!!.jsonPrimitive.content }

    fun hasTable(name: String): Boolean = allTables().contains(name)

    fun createSql(table: String): String =
        entities.first { it["tableName"]!!.jsonPrimitive.content == table }["createSql"]!!.jsonPrimitive.content

    fun indexSql(table: String): List<String> {
        val entity = entities.first { it["tableName"]!!.jsonPrimitive.content == table }
        return entity["indices"]?.jsonArray?.map {
            it.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)
        }.orEmpty()
    }
}
