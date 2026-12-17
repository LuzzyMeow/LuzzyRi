package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.InjectionPosition
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class WorldbookToolsTest {
    @Test
    fun `restoreBound rejects shared worldbook inside update lock`() = runBlocking {
        val ownerId = Uuid.random()
        val otherId = Uuid.random()
        val bookId = Uuid.random()
        val original = Lorebook(
            id = bookId,
            name = "Original",
            description = "keep",
            entries = listOf(entry("Original Entry")),
        )
        val owner = Assistant(id = ownerId, name = "Owner")
        val other = Assistant(id = otherId, name = "Other", lorebookIds = setOf(bookId))
        val store = MemorySelfResourceStore(
            ownerId = ownerId,
            settings = Settings(
                assistants = listOf(owner, other),
                lorebooks = listOf(original),
            ),
        )

        val result = invoke(
            worldbookTools(store),
            "worldbook_restore",
            buildJsonObject {
                put("snapshot", worldbookSnapshot(original.copy(name = "Hijacked")))
            },
        )

        assertFalse(result.boolean("ok"))
        assertEquals("resource_in_use", result.string("code"))
        assertTrue("restore must validate conflict inside scope.update", store.updateCalls > 0)
        assertEquals(original, store.settings.lorebooks.single())
        assertFalse(bookId in store.settings.assistants.first { it.id == ownerId }.lorebookIds)
        assertTrue(bookId in store.settings.assistants.first { it.id == otherId }.lorebookIds)
    }

    @Test
    fun `worldbook snapshot validator accepts legacy shape and rejects damaged snapshots`() = runBlocking {
        val book = Lorebook(
            name = "Legacy",
            description = "old",
            entries = listOf(entry("Alpha", keywords = listOf("alpha"))),
        )
        val backend = FakeWorldbookBackend().apply { books[book.id] = book }
        val tools = buildWorldbookTools(backend)

        val legacy = worldbookSnapshot(book, formatVersion = null)
        val preview = invoke(
            tools,
            "worldbook_restore",
            buildJsonObject {
                put("snapshot", legacy)
                put("dry_run", true)
            },
        )
        assertTrue(preview.boolean("ok"))
        assertEquals(
            1,
            preview["worldbook"]!!.jsonObject["format_version"]!!.jsonPrimitive.int,
        )
        assertTrue(preview.boolean("overwrites_existing"))
        assertEquals(0, backend.restoreCalls)

        assertInvalidSnapshot(
            tools,
            JsonObject(legacy - "entries"),
            "snapshot.entries",
        )
        assertInvalidSnapshot(
            tools,
            JsonObject(
                legacy +
                    ("entries" to JsonArray(listOf(entrySnapshot(book.entries.single()), entrySnapshot(book.entries.single())))) +
                    ("entry_count" to JsonPrimitive(2)),
            ),
            "snapshot.entries",
        )
        val invalidRegexEntry = book.entries.single().copy(
            useRegex = true,
            keywords = listOf("["),
        )
        assertInvalidSnapshot(
            tools,
            worldbookSnapshot(book.copy(entries = listOf(invalidRegexEntry))),
            "snapshot.entries[0].keywords",
        )
        val negativeDepthEntry = book.entries.single().copy(injectDepth = -1)
        assertInvalidSnapshot(
            tools,
            worldbookSnapshot(book.copy(entries = listOf(negativeDepthEntry))),
            "snapshot.entries[0].inject_depth",
        )
        assertInvalidSnapshot(
            tools,
            worldbookSnapshot(book, formatVersion = 2),
            "snapshot.format_version",
        )
    }

    @Test
    fun `entry_restore dry run validates binding and reports overwrite conflicts`() = runBlocking {
        val first = entry("First", keywords = listOf("shared"))
        val second = entry("Second", keywords = listOf("shared"))
        val book = Lorebook(name = "Book", entries = listOf(first, second))
        val backend = FakeWorldbookBackend().apply {
            books[book.id] = book
            bound += book.id
        }
        val tools = buildWorldbookTools(backend)
        val incoming = first.copy(name = "Changed", keywords = listOf("shared"))

        val result = invoke(
            tools,
            "worldbook_entry_restore",
            buildJsonObject {
                put("worldbook_id", book.id.toString())
                put("snapshot", entrySnapshot(incoming))
                put("dry_run", true)
            },
        )

        assertTrue(result.boolean("ok"))
        assertTrue(result.boolean("overwrites_existing"))
        assertNotNull(result["before_entry"])
        assertEquals(
            first.id.toString(),
            result["before_entry"]!!.jsonObject["entry_id"]!!.jsonPrimitive.content,
        )
        assertTrue(
            result["conflicts"]!!.jsonArray.any {
                it.jsonObject["entry_id"]!!.jsonPrimitive.content == second.id.toString()
            },
        )
        assertEquals(0, backend.updateCalls)

        backend.bound.clear()
        val unbound = invoke(
            tools,
            "worldbook_entry_restore",
            buildJsonObject {
                put("worldbook_id", book.id.toString())
                put("snapshot", entrySnapshot(incoming))
                put("dry_run", true)
            },
        )
        assertFalse(unbound.boolean("ok"))
        assertEquals("permission_denied", unbound.string("code"))
    }

    @Test
    fun `batch execution failure reports operation_index and does not partially apply`() = runBlocking {
        val original = entry("Original")
        val book = Lorebook(name = "Batch", entries = listOf(original))
        val backend = FakeWorldbookBackend().apply {
            books[book.id] = book
            bound += book.id
        }
        val tools = buildWorldbookTools(backend)

        val result = invoke(
            tools,
            "worldbook_entry_batch_update",
            buildJsonObject {
                put("worldbook_id", book.id.toString())
                put(
                    "operations",
                    JsonArray(
                        listOf(
                            buildJsonObject {
                                put("entry_id", original.id.toString())
                                put("content", "first update")
                            },
                            buildJsonObject {
                                put("match_title", "missing")
                                put("content", "never applied")
                            },
                        ),
                    ),
                )
            },
        )

        assertFalse(result.boolean("ok"))
        assertEquals("not_found", result.string("code"))
        assertEquals(1, result["operation_index"]!!.jsonPrimitive.int)
        assertTrue(result.boolean("atomic"))
        assertFalse(result.boolean("partial_applied"))
        assertEquals(book, backend.books[book.id])
    }

    @Test
    fun `worldbook update schema uses worldbook_id and keeps null fields unchanged`() = runBlocking {
        val book = Lorebook(name = "Before", description = "Keep", enabled = true)
        val backend = FakeWorldbookBackend().apply {
            books[book.id] = book
            bound += book.id
        }
        val tools = buildWorldbookTools(backend)
        val updateTool = tools.first { it.name == "worldbook_update" }
        val updateSchema = updateTool.parameters() as InputSchema.Obj
        assertTrue("worldbook_id" in updateSchema.properties)
        assertTrue("id" in updateSchema.properties)
        assertEquals(listOf("worldbook_id"), updateSchema.required)

        val deleteSchema = tools.first { it.name == "worldbook_delete" }.parameters() as InputSchema.Obj
        assertTrue("worldbook_id" in deleteSchema.properties)
        assertTrue("id" in deleteSchema.properties)
        assertEquals(listOf("worldbook_id"), deleteSchema.required)

        val patched = invoke(
            tools,
            "worldbook_update",
            buildJsonObject {
                put("id", book.id.toString())
                put("name", "After")
                put("description", JsonNull)
                put("enabled", JsonNull)
            },
        )
        assertTrue(patched.boolean("ok"))
        assertEquals(listOf("name"), patched["modified_fields"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("After", backend.books.getValue(book.id).name)
        assertEquals("Keep", backend.books.getValue(book.id).description)

        val cleared = invoke(
            tools,
            "worldbook_update",
            buildJsonObject {
                put("worldbook_id", book.id.toString())
                put("description", "")
            },
        )
        assertTrue(cleared.boolean("ok"))
        assertEquals("", backend.books.getValue(book.id).description)

        val conflictingIds = invoke(
            tools,
            "worldbook_update",
            buildJsonObject {
                put("worldbook_id", book.id.toString())
                put("id", Uuid.random().toString())
                put("name", "No")
            },
        )
        assertFalse(conflictingIds.boolean("ok"))
        assertEquals("invalid_argument", conflictingIds.string("code"))
    }

    @Test
    fun `entry_add supports dry run conflicts and returns final snapshots`() = runBlocking {
        val existing = entry("Duplicate", keywords = listOf("alpha"))
        val book = Lorebook(name = "Book", entries = listOf(existing))
        val backend = FakeWorldbookBackend().apply {
            books[book.id] = book
            bound += book.id
        }
        val tools = buildWorldbookTools(backend)
        val args = buildJsonObject {
            put("worldbook_id", book.id.toString())
            put("title", "Duplicate")
            put("content", "new content")
            put("keywords", JsonArray(listOf(JsonPrimitive("alpha"))))
            put("dry_run", true)
        }

        val preview = invoke(tools, "worldbook_entry_add", args)
        assertTrue(preview.boolean("ok"))
        assertFalse(preview.boolean("created"))
        assertTrue(preview.boolean("would_create"))
        assertTrue(preview["worldbook"]!!.jsonObject["entries"]!!.jsonArray.size == 2)
        assertTrue(preview["conflicts"]!!.jsonArray.any { it.jsonObject["type"]!!.jsonPrimitive.content == "duplicate_title" })
        assertEquals(0, backend.updateCalls)

        val actual = invoke(
            tools,
            "worldbook_entry_add",
            buildJsonObject {
                put("worldbook_id", book.id.toString())
                put("title", "Duplicate")
                put("content", "new content")
                put("keywords", JsonArray(listOf(JsonPrimitive("alpha"))))
            },
        )
        assertTrue(actual.boolean("ok"))
        assertTrue(actual.boolean("created"))
        assertEquals(2, backend.books.getValue(book.id).entries.size)
        assertTrue(actual["worldbook"]!!.jsonObject["entries"]!!.jsonArray.size == 2)
    }

    private suspend fun assertInvalidSnapshot(
        tools: List<Tool>,
        snapshot: JsonObject,
        expectedField: String,
    ) {
        val result = invoke(
            tools,
            "worldbook_restore",
            buildJsonObject {
                put("snapshot", snapshot)
                put("dry_run", true)
            },
        )
        assertFalse("snapshot should be rejected: $snapshot", result.boolean("ok"))
        assertEquals("invalid_argument", result.string("code"))
        assertEquals(expectedField, result.string("field"))
    }

    private fun worldbookSnapshot(
        book: Lorebook,
        formatVersion: Int? = 1,
    ): JsonObject = buildJsonObject {
        formatVersion?.let { put("format_version", it) }
        put("id", book.id.toString())
        put("name", book.name)
        put("description", book.description)
        put("enabled", book.enabled)
        put("entry_count", book.entries.size)
        put("entries", JsonArray(book.entries.map(::entrySnapshot)))
    }

    private fun entrySnapshot(entry: PromptInjection.RegexInjection): JsonObject = buildJsonObject {
        put("entry_id", entry.id.toString())
        put("title", entry.name)
        put("keywords", JsonArray(entry.keywords.map(::JsonPrimitive)))
        put("enabled", entry.enabled)
        put("use_regex", entry.useRegex)
        put("case_sensitive", entry.caseSensitive)
        put("constant_active", entry.constantActive)
        put("priority", entry.priority)
        put("content_length", entry.content.length)
        put("position", entry.position.name.lowercase())
        put("inject_depth", entry.injectDepth)
        put("role", entry.role.name.lowercase())
        put("scan_depth", entry.scanDepth)
        put("content", entry.content)
    }

    private fun entry(
        title: String,
        keywords: List<String> = emptyList(),
    ): PromptInjection.RegexInjection = PromptInjection.RegexInjection(
        name = title,
        content = "$title content",
        keywords = keywords,
        position = InjectionPosition.AFTER_SYSTEM_PROMPT,
        role = MessageRole.USER,
    )

    private suspend fun invoke(
        tools: List<Tool>,
        name: String,
        args: JsonObject,
    ): JsonObject {
        val tool = tools.first { it.name == name }
        val text = (tool.execute(args).single() as UIMessagePart.Text).text
        return Json.parseToJsonElement(text).jsonObject
    }

    private fun JsonObject.boolean(key: String): Boolean = getValue(key).jsonPrimitive.boolean

    private fun JsonObject.string(key: String): String? =
        get(key)?.jsonPrimitive?.contentOrNull
}

private class MemorySelfResourceStore(
    override val ownerId: Uuid,
    var settings: Settings,
) : SelfResourceStore {
    var updateCalls = 0

    override suspend fun readSettings(): Settings = settings

    override suspend fun update(transform: (Settings, Assistant) -> Settings): Settings {
        updateCalls++
        val owner = settings.assistants.first { it.id == ownerId }
        settings = transform(settings, owner)
        return settings
    }
}

private class FakeWorldbookBackend(
    val books: MutableMap<Uuid, Lorebook> = linkedMapOf(),
    val bound: MutableSet<Uuid> = mutableSetOf(),
) : WorldbookToolBackend {
    var updateCalls = 0
    var restoreCalls = 0

    override suspend fun listBound(): List<Lorebook> = bound.mapNotNull(books::get)

    override suspend fun readBound(id: Uuid): Lorebook {
        if (id !in bound) toolFailure("permission_denied", "世界书未绑定到当前角色")
        return books[id] ?: toolFailure("not_found", "未找到世界书", "worldbook_id" to id.toString())
    }

    override suspend fun createAndBind(book: Lorebook): Lorebook {
        books[book.id] = book
        bound += book.id
        return book
    }

    override suspend fun updateBound(
        id: Uuid,
        transform: (Lorebook) -> Lorebook,
    ): WorldbookMutation {
        updateCalls++
        val before = readBound(id)
        val after = transform(before)
        books[id] = after
        return WorldbookMutation(before, after)
    }

    override suspend fun deleteBound(id: Uuid, dryRun: Boolean): Lorebook {
        val book = readBound(id)
        if (!dryRun) {
            books.remove(id)
            bound.remove(id)
        }
        return book
    }

    override suspend fun restoreBound(book: Lorebook): Lorebook {
        restoreCalls++
        books[book.id] = book
        bound += book.id
        return book
    }

    override suspend fun findRestoreTarget(id: Uuid): Lorebook? = books[id]
}
