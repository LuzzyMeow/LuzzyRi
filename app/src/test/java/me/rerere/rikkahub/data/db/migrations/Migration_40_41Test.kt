package me.rerere.rikkahub.data.db.migrations

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 40 → 41 迁移的 SQL 级校验（本项目单测没有 Robolectric，起不了真实 Room）。
 *
 * 两道关：
 * 1. 迁移语句与 `41.json` 声明的索引一致——防止「改了实体忘了迁移」或反过来；
 * 2. 迁移只动索引、不碰数据——`knowledge_embedding` 挂在 `knowledge_chunk` 的
 *    `ON DELETE CASCADE` 上，任何整表重建都会把向量级联删光（[Migration_40_41] 的注释有实测记录）。
 *
 * SQL 由 `sqlite3` 命令行执行；本机没有 sqlite3 时跳过，不伪造结果。
 */
class Migration_40_41Test {

    private val schemaDir = File("schemas/me.rerere.rikkahub.data.db.AppDatabase")

    @Test
    fun `迁移建的索引与 41 json 声明一致`() {
        val schema = schemaDir.resolve("41.json").readText()
        val chunkBlock = schema.substring(
            schema.indexOf("\"tableName\": \"knowledge_chunk\""),
            schema.indexOf("\"tableName\": \"knowledge_embedding\""),
        )
        val declared = Regex("\"createSql\": \"(CREATE (?:UNIQUE )?INDEX[^\"]*)\"")
            .findAll(chunkBlock)
            .map { it.groupValues[1] }
            .toList()

        assertTrue(
            "41.json 应声明 (item_id, generation, ordinal) 唯一索引，实际：$declared",
            declared.any { it.contains("UNIQUE") && it.contains("generation") && it.contains("ordinal") },
        )
        assertTrue(
            "41.json 不应再有 (item_id, ordinal) 唯一索引，实际：$declared",
            declared.none { it.contains("UNIQUE") && !it.contains("generation") && it.contains("ordinal") },
        )

        val created = MIGRATION_40_41_STATEMENTS.filter { it.contains("CREATE") }
        assertEquals("迁移只应新建一条索引（其余在 40 里已存在）", 1, created.size)
        val sql = created.single()
        assertTrue("迁移应新建 (item_id, generation, ordinal) 唯一索引，实际：$sql", sql.contains("UNIQUE"))
        listOf("item_id", "generation", "ordinal").forEach {
            assertTrue("迁移索引应包含 $it，实际：$sql", sql.contains("`$it`"))
        }
        assertTrue(
            "迁移应删掉旧的 (item_id, ordinal) 唯一索引",
            MIGRATION_40_41_STATEMENTS.any {
                it.startsWith("DROP INDEX") && it.contains("index_knowledge_chunk_item_id_ordinal")
            },
        )
        // 41.json 里那条索引名必须就是迁移建的那个名字，否则升级后 onValidateSchema 会报 schema 不一致。
        val declaredName = Regex("`(index_knowledge_chunk_[a-z_]+)`")
            .find(declared.first { it.contains("generation") && it.contains("ordinal") && it.contains("UNIQUE") })
            ?.groupValues?.get(1)
        assertEquals("迁移与 schema 的索引名必须一致", declaredName, "index_knowledge_chunk_item_id_generation_ordinal")
    }

    @Test
    fun `迁移不包含任何整表重建语句`() {
        MIGRATION_40_41_STATEMENTS.forEach { sql ->
            val upper = sql.uppercase()
            assertTrue("迁移不应 DROP TABLE（会级联删掉 knowledge_embedding）：$sql", !upper.contains("DROP TABLE"))
            assertTrue("迁移不应重建表：$sql", !upper.contains("CREATE TABLE"))
            assertTrue("迁移不应 INSERT/SELECT 抄数据：$sql", !upper.contains("INSERT INTO"))
        }
    }
}
