package me.rerere.rikkahub.data.db.migrations

import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Migration_45_46Test {
    private val schemaDir = File("schemas/me.rerere.rikkahub.data.db.AppDatabase")

    @Test
    fun `45 to 46 migration only creates subagent tables and indices`() {
        MIGRATION_45_46_STATEMENTS.forEach { sql ->
            val upper = sql.uppercase()
            assertTrue(
                sql.startsWith("CREATE TABLE IF NOT EXISTS") ||
                    sql.startsWith("CREATE INDEX IF NOT EXISTS") ||
                    sql.startsWith("CREATE UNIQUE INDEX IF NOT EXISTS"),
            )
            assertFalse("migration must not drop tables: $sql", upper.contains("DROP TABLE"))
            assertFalse("migration must not alter existing tables: $sql", upper.contains("ALTER TABLE"))
            assertFalse("migration must not insert rows: $sql", upper.contains("INSERT INTO"))
            assertFalse("migration must not drop indices: $sql", upper.contains("DROP INDEX"))
        }
        listOf("subagent_team", "subagent_run", "subagent_message", "subagent_task").forEach { table ->
            assertTrue(
                "missing create for $table",
                MIGRATION_45_46_STATEMENTS.any { it.contains("CREATE TABLE IF NOT EXISTS `$table`") },
            )
        }
    }

    @Test
    fun `migration statements match room schema 46`() {
        fun entityIn(raw: String, table: String): JsonObject {
            val database = JsonInstant.parseToJsonElement(raw).jsonObject["database"]!!.jsonObject
            return database["entities"]!!.jsonArray.map { it.jsonObject }
                .first { it["tableName"]!!.jsonPrimitive.content == table }
        }
        val schema46 = schemaDir.resolve("46.json").readText()
        val schema45 = schemaDir.resolve("45.json").readText()
        val tables45 = JsonInstant.parseToJsonElement(schema45).jsonObject["database"]!!
            .jsonObject["entities"]!!.jsonArray.map {
                it.jsonObject["tableName"]!!.jsonPrimitive.content
            }.toSet()
        listOf("subagent_team", "subagent_run", "subagent_message", "subagent_task").forEach { table ->
            val entity = entityIn(schema46, table)
            val indices = entity["indices"]?.jsonArray.orEmpty().map {
                it.jsonObject["name"]!!.jsonPrimitive.content
            }
            indices.forEach { indexName ->
                assertTrue(
                    "migration missing index $indexName",
                    MIGRATION_45_46_STATEMENTS.any { it.contains("`$indexName`") },
                )
            }
            assertTrue(
                "migration create table mismatch for $table",
                MIGRATION_45_46_STATEMENTS.any {
                    it.startsWith("CREATE TABLE IF NOT EXISTS `$table`")
                },
            )
            assertFalse(
                "45 schema must not contain $table",
                table in tables45,
            )
        }
        assertEquals(14, MIGRATION_45_46_STATEMENTS.size)
    }
}
