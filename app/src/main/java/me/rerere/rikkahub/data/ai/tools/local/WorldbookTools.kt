package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale
import kotlin.uuid.Uuid
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.InjectionPosition
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection

private const val WORLDBOOK_BATCH_LIMIT = 100
private const val WORLDBOOK_SNAPSHOT_FORMAT_VERSION = 1
private val ENTRY_FIELD_NAMES = listOf(
    "title",
    "content",
    "keywords",
    "enabled",
    "use_regex",
    "case_sensitive",
    "constant_active",
    "priority",
    "position",
    "inject_depth",
    "role",
    "scan_depth",
)

internal data class WorldbookMutation(
    val before: Lorebook,
    val after: Lorebook,
)

internal interface WorldbookToolBackend {
    suspend fun listBound(): List<Lorebook>
    suspend fun readBound(id: Uuid): Lorebook
    suspend fun createAndBind(book: Lorebook): Lorebook
    suspend fun updateBound(id: Uuid, transform: (Lorebook) -> Lorebook): WorldbookMutation
    suspend fun deleteBound(id: Uuid, dryRun: Boolean): Lorebook
    suspend fun restoreBound(book: Lorebook): Lorebook
    suspend fun findRestoreTarget(id: Uuid): Lorebook? = null
    suspend fun restoreConflicts(id: Uuid): List<JsonObject> = emptyList()
}

private class ScopeWorldbookBackend(
    private val scope: SelfResourceStore,
) : WorldbookToolBackend {
    override suspend fun listBound(): List<Lorebook> {
        val settings = scope.readSettings()
        val owner = scope.owner(settings)
        return settings.lorebooks.filter { it.id in owner.lorebookIds }
    }

    override suspend fun readBound(id: Uuid): Lorebook {
        val settings = scope.readSettings()
        return findBoundWorldbook(settings, scope.owner(settings), id)
    }

    override suspend fun createAndBind(book: Lorebook): Lorebook {
        scope.update { settings, owner ->
            settings.copy(
                lorebooks = settings.lorebooks + book,
                assistants = settings.assistants.map {
                    if (it.id == owner.id) it.copy(lorebookIds = it.lorebookIds + book.id) else it
                },
            )
        }
        return book
    }

    override suspend fun updateBound(
        id: Uuid,
        transform: (Lorebook) -> Lorebook,
    ): WorldbookMutation {
        var before: Lorebook? = null
        var after: Lorebook? = null
        scope.update { settings, owner ->
            val current = findBoundWorldbook(settings, owner, id)
            val updated = transform(current)
            if (updated.id != id) {
                toolFailure("invalid_argument", "世界书 ID 不允许在更新中改变")
            }
            before = current
            after = updated
            settings.copy(
                lorebooks = settings.lorebooks.map { if (it.id == id) updated else it },
            )
        }
        return WorldbookMutation(checkNotNull(before), checkNotNull(after))
    }

    override suspend fun deleteBound(id: Uuid, dryRun: Boolean): Lorebook {
        if (dryRun) {
            val settings = scope.readSettings()
            val owner = scope.owner(settings)
            val book = findBoundWorldbook(settings, owner, id)
            rejectSharedWorldbookDelete(settings, owner, id)
            return book
        }
        var deleted: Lorebook? = null
        scope.update { settings, owner ->
            val book = findBoundWorldbook(settings, owner, id)
            rejectSharedWorldbookDelete(settings, owner, id)
            deleted = book
            settings.copy(
                lorebooks = settings.lorebooks.filterNot { it.id == id },
                assistants = settings.assistants.map { it.copy(lorebookIds = it.lorebookIds - id) },
            )
        }
        scope.onWorldbookDeleted(id)
        return checkNotNull(deleted)
    }

    override suspend fun restoreBound(book: Lorebook): Lorebook {
        val normalized = book.copy(name = book.name.trim())
        var restored: Lorebook? = null
        scope.update { settings, owner ->
            rejectSharedWorldbook(
                settings = settings,
                owner = owner,
                id = normalized.id,
                message = "世界书仍被其他角色绑定，无法覆盖或接管",
            )
            val existed = settings.lorebooks.any { it.id == normalized.id }
            restored = normalized
            settings.copy(
                lorebooks = if (existed) {
                    settings.lorebooks.map { if (it.id == normalized.id) normalized else it }
                } else {
                    settings.lorebooks + normalized
                },
                assistants = settings.assistants.map {
                    if (it.id == owner.id) it.copy(lorebookIds = it.lorebookIds + normalized.id) else it
                },
            )
        }
        return checkNotNull(restored)
    }

    override suspend fun findRestoreTarget(id: Uuid): Lorebook? {
        val settings = scope.readSettings()
        return settings.lorebooks.firstOrNull { it.id == id }
    }

    override suspend fun restoreConflicts(id: Uuid): List<JsonObject> {
        val settings = scope.readSettings()
        val owner = scope.owner(settings)
        return sharedWorldbookUsers(settings, owner, id).map(::assistantReference)
    }

    private fun rejectSharedWorldbookDelete(settings: Settings, owner: Assistant, id: Uuid) {
        rejectSharedWorldbook(
            settings = settings,
            owner = owner,
            id = id,
            message = "世界书仍被其他角色绑定，请先解除绑定",
        )
    }

    private fun rejectSharedWorldbook(
        settings: Settings,
        owner: Assistant,
        id: Uuid,
        message: String,
    ) {
        val users = sharedWorldbookUsers(settings, owner, id)
        if (users.isNotEmpty()) {
            val references = users.map(::assistantReference)
            toolFailure(
                "resource_in_use",
                message,
                "worldbook_id" to id.toString(),
                "used_by" to references,
                "referenced_by" to references,
            )
        }
    }

    private fun sharedWorldbookUsers(
        settings: Settings,
        owner: Assistant,
        id: Uuid,
    ): List<Assistant> = settings.assistants.filter { it.id != owner.id && id in it.lorebookIds }
}

internal fun worldbookTools(scope: SelfResourceStore): List<Tool> =
    buildWorldbookTools(ScopeWorldbookBackend(scope))

internal fun buildWorldbookTools(backend: WorldbookToolBackend): List<Tool> = listOf(
    jsonTool(
        name = "worldbook_list",
        description = "列出当前角色已绑定的世界书。默认仅返回书名、ID、启用状态与条目数；" +
            "include_entries=true 时才包含条目摘要，include_content 控制是否返回完整正文。",
        properties = mapOf(
            "include_entries" to boolField("是否包含每个世界书的条目摘要，默认 false"),
            "include_content" to boolField("与 include_entries 搭配时是否返回条目正文，默认 false"),
        ),
    ) { args ->
        val includeEntries = args.boolFieldValue("include_entries") ?: false
        val includeContent = args.boolFieldValue("include_content") ?: false
        val books = backend.listBound()
        obj(
            "worldbooks" to books.map { it.toSnapshot(includeEntries, includeContent) },
            "count" to books.size,
        )
    },
    jsonTool(
        name = "worldbook_create",
        description = "创建一个新的世界书并绑定到当前角色。",
        properties = mapOf(
            "name" to strField("世界书标题，默认「世界书」"),
            "description" to strField("世界书描述"),
            "enabled" to boolField("是否启用，默认 true"),
            "dry_run" to boolField("仅返回预览，不写入，默认 false"),
        ),
    ) { args ->
        val name = args.stringField("name")?.trim()?.takeIf { it.isNotEmpty() } ?: "世界书"
        val description = args.stringField("description").orEmpty()
        val enabled = args.boolFieldValue("enabled") ?: true
        val dryRun = args.boolFieldValue("dry_run") ?: false
        val preview = Lorebook(
            id = Uuid.random(),
            name = name,
            description = description,
            enabled = enabled,
        )
        val book = if (dryRun) preview else backend.createAndBind(preview)
        obj(
            "dry_run" to dryRun,
            "created" to !dryRun,
            "would_create" to dryRun,
            "changed" to !dryRun,
            "id" to book.id.toString(),
            "worldbook" to book.toSnapshot(includeEntries = true, includeContent = false),
            "modified_fields" to listOf("id", "name", "description", "enabled", "entries"),
        )
    },
    jsonTool(
        name = "worldbook_update",
        description = "按字段补丁修改已绑定的世界书。未传或传 null 的字段保持原值；" +
            "description 传空字符串可清空，name 不能为空；enabled 传 true/false。" +
            "worldbook_id 为正式参数，id 仅作旧版兼容别名。",
        properties = mapOf(
            "worldbook_id" to strField("世界书 UUID（正式参数）"),
            "id" to strField("旧版兼容别名；worldbook_id 优先，二者不能指向不同世界书"),
            "name" to strField("新标题；省略或 null 保持不变，空字符串非法"),
            "description" to strField("新描述；省略或 null 保持不变，空字符串表示清空"),
            "enabled" to boolField("是否启用；省略或 null 保持不变"),
            "dry_run" to boolField("仅返回修改前后预览，默认 false"),
        ),
        required = listOf("worldbook_id"),
    ) { args ->
        val id = args.requireWorldbookId()
        val name = args.stringField("name")
        val description = args.stringField("description")
        val enabled = args.boolFieldValue("enabled")
        if (name == null && description == null && enabled == null) {
            toolFailure("invalid_argument", "至少提供 name、description、enabled 中的一项")
        }
        if (name != null && name.trim().isEmpty()) {
            toolFailure("invalid_argument", "世界书标题不能为空", "field" to "name")
        }
        val dryRun = args.boolFieldValue("dry_run") ?: false
        val mutation = if (dryRun) {
            val before = backend.readBound(id)
            WorldbookMutation(before, applyBookPatch(before, name, description, enabled))
        } else {
            backend.updateBound(id) { applyBookPatch(it, name, description, enabled) }
        }
        obj(
            "dry_run" to dryRun,
            "updated" to (!dryRun && mutation.before != mutation.after),
            "id" to id.toString(),
            "changed" to (mutation.before != mutation.after),
            "modified_fields" to bookModifiedFields(mutation.before, mutation.after),
            "before" to mutation.before.toSnapshot(includeEntries = false, includeContent = false),
            "worldbook" to mutation.after.toSnapshot(includeEntries = true, includeContent = false),
        )
    },
    jsonTool(
        name = "worldbook_delete",
        description = "删除当前角色绑定的世界书。默认拒绝删除仍被其他角色绑定的世界书；" +
            "dry_run=true 只预览，实际删除会返回完整快照以便核对或恢复。" +
            "worldbook_id 为正式参数，id 仅作旧版兼容别名；不修改传入的其他字段。",
        properties = mapOf(
            "worldbook_id" to strField("世界书 UUID（正式参数）"),
            "id" to strField("旧版兼容别名；与 worldbook_id 同时传入时必须一致"),
            "dry_run" to boolField("仅预览删除对象，默认 false"),
        ),
        required = listOf("worldbook_id"),
    ) { args ->
        val id = args.requireWorldbookId()
        val dryRun = args.boolFieldValue("dry_run") ?: false
        val snapshot = backend.deleteBound(id, dryRun)
        obj(
            "dry_run" to dryRun,
            "deleted" to !dryRun,
            "would_delete" to dryRun,
            "changed" to !dryRun,
            "id" to id.toString(),
            "worldbook_id" to id.toString(),
            "snapshot" to snapshot.toSnapshot(includeEntries = true, includeContent = true),
            "modified_fields" to listOf("deleted"),
        )
    },
    jsonTool(
        name = "worldbook_entry_list",
        description = "列出已绑定世界书中的条目并返回 entry_id、标题、关键词与匹配设置。" +
            "keyword 会在标题、关键词和正文中做不区分大小写的模糊筛选；enabled 可筛选启用状态；" +
            "支持分页与按标题/优先级/启用状态/关键词数排序。",
        properties = mapOf(
            "worldbook_id" to strField("世界书 UUID"),
            "keyword" to strField("可选关键词/标题/正文筛选词"),
            "enabled" to boolField("可选，仅返回启用或停用的条目"),
            "include_content" to boolField("是否返回完整正文，默认 false"),
            "page" to intField("页码，从 1 开始，默认 1", minimum = 1),
            "page_size" to intField("每页条数，1-200，默认 50", minimum = 1, maximum = 200),
            "sort_by" to strField(
                "排序字段",
                enumValues = listOf("manifest", "title", "priority", "enabled", "keyword_count"),
            ),
            "sort_order" to strField("排序方向", enumValues = listOf("asc", "desc")),
        ),
        required = listOf("worldbook_id"),
    ) { args ->
        val bookId = args.requireWorldbookId()
        val keyword = args.stringField("keyword")?.trim()?.takeIf { it.isNotEmpty() }
        val enabled = args.boolFieldValue("enabled")
        val includeContent = args.boolFieldValue("include_content") ?: false
        val page = args.intFieldValue("page") ?: 1
        if (page < 1) toolFailure("invalid_argument", "page 必须大于等于 1", "field" to "page")
        val pageSize = args.intFieldValue("page_size") ?: 50
        if (pageSize !in 1..200) {
            toolFailure("invalid_argument", "page_size 必须在 1-200 之间", "field" to "page_size")
        }
        val sortBy = args.stringField("sort_by")?.lowercase() ?: "manifest"
        if (sortBy !in setOf("manifest", "title", "priority", "enabled", "keyword_count")) {
            toolFailure("invalid_argument", "sort_by 取值无效", "field" to "sort_by")
        }
        val sortOrder = args.stringField("sort_order")?.lowercase() ?: "asc"
        if (sortOrder !in setOf("asc", "desc")) {
            toolFailure("invalid_argument", "sort_order 必须为 asc 或 desc", "field" to "sort_order")
        }
        val book = backend.readBound(bookId)
        val filtered = book.entries.filter { entry ->
            (enabled == null || entry.enabled == enabled) && (keyword == null || entry.matchesFilter(keyword))
        }
        val comparator: Comparator<PromptInjection.RegexInjection> = when (sortBy) {
            "title" -> compareBy { it.name.lowercase() }
            "priority" -> compareBy { it.priority }
            "enabled" -> compareBy { it.enabled }
            "keyword_count" -> compareBy { it.keywords.size }
            else -> compareBy { book.entries.indexOf(it) }
        }
        val sorted = if (sortOrder == "desc") {
            filtered.sortedWith(comparator.reversed())
        } else {
            filtered.sortedWith(comparator)
        }
        val from = (page - 1) * pageSize
        val pageEntries = sorted.drop(from).take(pageSize)
        obj(
            "worldbook_id" to book.id.toString(),
            "worldbook_name" to book.name,
            "total" to book.entries.size,
            "matched" to sorted.size,
            "returned" to pageEntries.size,
            "page" to page,
            "page_size" to pageSize,
            "has_more" to (from + pageEntries.size < sorted.size),
            "sort_by" to sortBy,
            "sort_order" to sortOrder,
            "entries" to pageEntries.map { it.toSnapshot(includeContent) },
        )
    },
    jsonTool(
        name = "worldbook_entry_get",
        description = "读取单个条目的完整快照。可传 entry_id，或用 match_title / match_keyword " +
            "唯一定位；未提供 entry_id 时单独传 title 也按标题定位。",
        properties = entrySelectorProps(includeEntryId = true) + mapOf(
            "worldbook_id" to strField("世界书 UUID"),
            "include_content" to boolField("是否包含完整正文，默认 true"),
        ),
        required = listOf("worldbook_id"),
    ) { args ->
        val bookId = args.requireWorldbookId()
        val selector = parseEntrySelector(args, allowTitleFallback = true)
        val includeContent = args.boolFieldValue("include_content") ?: true
        val book = backend.readBound(bookId)
        val entry = resolveEntry(book.entries, selector)
        obj(
            "worldbook_id" to book.id.toString(),
            "entry_id" to entry.id.toString(),
            "entry" to entry.toSnapshot(includeContent),
        )
    },
    jsonTool(
        name = "worldbook_entry_add",
        description = "向已绑定世界书新增条目。keywords 会去空白、去重；use_regex=true 时会校验正则表达式。" +
            "dry_run=true 只返回待新增条目与冲突警告；实际写入返回最终条目与世界书快照。",
        properties = mapOf("worldbook_id" to strField("世界书 UUID")) + fullEntryProps + mapOf(
            "dry_run" to boolField("仅预览，不写入，默认 false"),
        ),
        required = listOf("worldbook_id"),
    ) { args ->
        val bookId = args.requireWorldbookId()
        val input = parseEntryInput(args)
        val normalized = normalizeKeywords(
            input.keywords,
            useRegex = input.useRegex,
            caseSensitive = input.caseSensitive,
        )
        if (input.useRegex) validateRegexKeywords(normalized.keywords, input.caseSensitive)
        val entry = PromptInjection.RegexInjection(
            name = input.title.trim().takeIf { it.isNotEmpty() }
                ?: toolFailure("invalid_argument", "title 不能为空", "field" to "title"),
            content = input.content,
            keywords = normalized.keywords,
            enabled = input.enabled,
            useRegex = input.useRegex,
            caseSensitive = input.caseSensitive,
            constantActive = input.constantActive,
            priority = input.priority,
            position = input.position,
            injectDepth = input.injectDepth,
            role = input.role,
            scanDepth = input.scanDepth,
        )
        val baseWarnings = buildList {
            if (normalized.droppedBlankKeywords > 0) {
                add("已忽略 ${normalized.droppedBlankKeywords} 个空白关键词")
            }
            if (normalized.skippedDuplicates.isNotEmpty()) {
                add("已忽略重复关键词：${normalized.skippedDuplicates.joinToString()}")
            }
            if (entry.keywords.isEmpty() && !entry.constantActive) {
                add("条目既没有关键词也未开启 constant_active，当前不会被触发")
            }
        }
        val dryRun = args.boolFieldValue("dry_run") ?: false
        var conflicts: List<JsonObject> = emptyList()
        val book = if (dryRun) {
            val current = backend.readBound(bookId)
            conflicts = findEntryConflicts(current.entries, entry)
            current.copy(entries = current.entries + entry)
        } else {
            backend.updateBound(bookId) { current ->
                conflicts = findEntryConflicts(current.entries, entry)
                current.copy(entries = current.entries + entry)
            }.after
        }
        val warnings = buildList {
            addAll(baseWarnings)
            if (conflicts.isNotEmpty()) {
                add("新增条目与 ${conflicts.mapNotNull { it["entry_id"] }.distinct().size} 个既有条目存在标题或关键词重叠")
            }
        }
        obj(
            "dry_run" to dryRun,
            "created" to !dryRun,
            "would_create" to dryRun,
            "changed" to !dryRun,
            "worldbook_id" to bookId.toString(),
            "id" to entry.id.toString(),
            "entry_id" to entry.id.toString(),
            "entry" to entry.toSnapshot(includeContent = true),
            "worldbook" to book.toSnapshot(includeEntries = true, includeContent = false),
            "modified_fields" to ENTRY_FIELD_NAMES,
            "skipped_duplicates" to normalized.skippedDuplicates,
            "conflicts" to conflicts,
            "warnings" to warnings,
        )
    },
    jsonTool(
        name = "worldbook_entry_update",
        description = "对已绑定世界书条目做字段补丁更新；未传字段保持原值。" +
            "优先用 entry_id 定位；没有 entry_id 时可用 match_title / match_keyword（也接受 original_keyword、old_keyword），" +
            "单独传 title 且无 entry_id 时 title 作为定位条件，此时如需改标题请用 new_title。" +
            "显式 null 与省略同义并保持原值；keywords 传空数组会清空关键词，content 传空字符串会清空正文。" +
            "匹配不唯一会返回候选列表且不修改。",
        properties = entrySelectorProps(includeEntryId = true) + fullEntryProps + mapOf(
            "worldbook_id" to strField("世界书 UUID"),
            "new_title" to strField("定位条目后要设置的新标题"),
            "dry_run" to boolField("仅返回差异和校验，默认 false"),
        ),
        required = listOf("worldbook_id"),
    ) { args ->
        val bookId = args.requireWorldbookId()
        val parsed = parseEntryPatchArgs(args)
        requireNonEmptyPatch(parsed.patch)
        val dryRun = args.boolFieldValue("dry_run") ?: false
        var outcome: EntryPatchOutcome? = null
        val book = if (dryRun) {
            val book = backend.readBound(bookId)
            outcome = applyEntryPatch(book.entries, parsed.selector, parsed.patch)
            book.copy(entries = checkNotNull(outcome).entries)
        } else {
            backend.updateBound(bookId) { book ->
                val result = applyEntryPatch(book.entries, parsed.selector, parsed.patch)
                outcome = result
                book.copy(entries = result.entries)
            }.after
        }
        val result = checkNotNull(outcome)
        obj(
            "dry_run" to dryRun,
            "updated" to (!dryRun && result.changed),
            "worldbook_id" to bookId.toString(),
            "entry_id" to result.after.id.toString(),
            "id" to result.after.id.toString(),
            "changed" to result.changed,
            "modified_fields" to result.modifiedFields,
            "changed_fields" to result.modifiedFields,
            "skipped_duplicates" to result.skippedDuplicates,
            "conflicts" to result.conflicts,
            "warnings" to result.warnings,
            "before_entry" to result.before.toSnapshot(includeContent = true),
            "entry" to result.after.toSnapshot(includeContent = true),
            "worldbook" to book.toSnapshot(includeEntries = true, includeContent = false),
        )
    },
    jsonTool(
        name = "worldbook_entry_keywords_append",
        description = "只向目标条目的 keywords 末尾增量追加关键词并自动去重，不改其他字段。" +
            "重复执行同一操作不会产生重复关键词；会检查与其他条目的关键词冲突，正则模式下会校验新增表达式。",
        properties = entrySelectorProps(includeEntryId = true) + mapOf(
            "worldbook_id" to strField("世界书 UUID"),
            "keywords" to arrayField("要追加的关键词数组"),
            "dry_run" to boolField("仅预览，不写入，默认 false"),
        ),
        required = listOf("worldbook_id", "keywords"),
    ) { args ->
        val bookId = args.requireWorldbookId()
        val selector = parseEntrySelector(args, allowTitleFallback = true)
        val additions = args.stringListField("keywords")
            ?: toolFailure("invalid_argument", "keywords 必填", "field" to "keywords")
        if (additions.none { it.isNotBlank() }) {
            toolFailure("invalid_argument", "keywords 至少包含一个非空字符串", "field" to "keywords")
        }
        val dryRun = args.boolFieldValue("dry_run") ?: false
        var outcome: EntryAppendOutcome? = null
        val book = if (dryRun) {
            val current = backend.readBound(bookId)
            val result = applyKeywordAppend(current.entries, selector, additions)
            outcome = result
            current
        } else {
            backend.updateBound(bookId) { current ->
                val result = applyKeywordAppend(current.entries, selector, additions)
                outcome = result
                current.copy(entries = result.entries)
            }.after
        }
        val result = checkNotNull(outcome)
        obj(
            "dry_run" to dryRun,
            "updated" to (!dryRun && result.changed),
            "worldbook_id" to book.id.toString(),
            "entry_id" to result.after.id.toString(),
            "id" to result.after.id.toString(),
            "changed" to result.changed,
            "modified_fields" to if (result.changed) listOf("keywords") else emptyList<String>(),
            "changed_fields" to if (result.changed) listOf("keywords") else emptyList<String>(),
            "before_keywords" to result.before.keywords,
            "after_keywords" to result.after.keywords,
            "added" to result.added,
            "skipped_duplicates" to result.skippedDuplicates,
            "conflicts" to result.conflicts,
            "warnings" to result.warnings,
            "before_entry" to result.before.toSnapshot(includeContent = true),
            "entry" to result.after.toSnapshot(includeContent = true),
            "worldbook" to book.toSnapshot(includeEntries = true, includeContent = false),
        )
    },
    jsonTool(
        name = "worldbook_entry_batch_update",
        description = "在同一世界书内原子批量更新条目。operations 中每项都支持 entry_id、match_title、" +
            "match_keyword（或 original_keyword/old_keyword）以及任意条目补丁字段；任一项失败则整批不写入。" +
            "dry_run=true 只做校验与预览。",
        properties = mapOf(
            "worldbook_id" to strField("世界书 UUID"),
            "operations" to arrayField(
                "更新操作数组，每项是一个对象，支持 entry_id/match_title/match_keyword/new_title 及条目补丁字段",
                objectField(
                    "单条更新操作",
                    entrySelectorProps(includeEntryId = true) + fullEntryProps + mapOf(
                        "new_title" to strField("定位后要设置的新标题"),
                    ),
                ),
            ),
            "dry_run" to boolField("仅预览，默认 false"),
        ),
        required = listOf("worldbook_id", "operations"),
    ) { args ->
        val bookId = args.requireWorldbookId()
        val operationsElement = args["operations"] as? JsonArray
            ?: toolFailure("invalid_argument", "operations 必须是数组", "field" to "operations")
        if (operationsElement.isEmpty()) {
            toolFailure("invalid_argument", "operations 不能为空", "field" to "operations")
        }
        if (operationsElement.size > WORLDBOOK_BATCH_LIMIT) {
            toolFailure(
                "invalid_argument",
                "单次最多 ${WORLDBOOK_BATCH_LIMIT} 条更新操作",
                "field" to "operations",
                "max" to WORLDBOOK_BATCH_LIMIT,
            )
        }
        val parsedOperations = operationsElement.mapIndexed { index, element ->
            val operation = element as? JsonObject
                ?: toolFailure(
                    "invalid_argument",
                    "operations[$index] 必须是对象",
                    "operation_index" to index,
                )
            val parsed = runCatching { parseEntryPatchArgs(operation) }.getOrElse { error ->
                if (error is SelfResourceToolException) {
                    throw SelfResourceToolException(
                        error.code,
                        error.message,
                        JsonObject(error.details + ("operation_index" to JsonPrimitive(index))),
                    )
                }
                throw error
            }
            if (parsed.patch.isEmpty()) {
                toolFailure(
                    "invalid_argument",
                    "operations[$index] 未提供任何可修改字段",
                    "operation_index" to index,
                )
            }
            parsed
        }
        val dryRun = args.boolFieldValue("dry_run") ?: false
        val outcome = try {
            runBatchUpdate(backend, bookId, parsedOperations, dryRun)
        } catch (e: SelfResourceToolException) {
            throw SelfResourceToolException(
                e.code,
                e.message,
                JsonObject(
                    e.details + mapOf(
                        "atomic" to JsonPrimitive(true),
                        "partial_applied" to JsonPrimitive(false),
                    ),
                ),
            )
        }
        obj(
            "dry_run" to dryRun,
            "atomic" to true,
            "partial_applied" to false,
            "worldbook_id" to bookId.toString(),
            "operation_count" to outcome.results.size,
            "changed_count" to outcome.results.count { it.changed },
            "modified_fields" to outcome.results.flatMap { it.modifiedFields }.distinct(),
            "changed_fields" to outcome.results.flatMap { it.modifiedFields }.distinct(),
            "operations" to outcome.results.mapIndexed { index, result ->
                obj(
                    "index" to index,
                    "operation_index" to index,
                    "entry_id" to result.after.id.toString(),
                    "title" to result.after.name,
                    "status" to if (result.changed) "updated" else "unchanged",
                    "changed" to result.changed,
                    "modified_fields" to result.modifiedFields,
                    "skipped_duplicates" to result.skippedDuplicates,
                    "conflicts" to result.conflicts,
                    "warnings" to result.warnings,
                    "before" to result.before.toSnapshot(includeContent = true),
                    "entry" to result.after.toSnapshot(includeContent = true),
                )
            },
            "before_worldbook" to outcome.before.toSnapshot(includeEntries = false, includeContent = false),
            "worldbook" to outcome.book.toSnapshot(includeEntries = true, includeContent = false),
        )
    },
    jsonTool(
        name = "worldbook_entry_delete",
        description = "删除已绑定世界书中的单个条目。支持 entry_id 或唯一条件定位；" +
            "dry_run=true 只预览；返回被删条目的完整快照、操作后的世界书快照与修改字段。",
        properties = entrySelectorProps(includeEntryId = true) + mapOf(
            "worldbook_id" to strField("世界书 UUID"),
            "dry_run" to boolField("仅预览，默认 false"),
        ),
        required = listOf("worldbook_id"),
    ) { args ->
        val bookId = args.requireWorldbookId()
        val selector = parseEntrySelector(args, allowTitleFallback = true)
        val dryRun = args.boolFieldValue("dry_run") ?: false
        val beforeBook: Lorebook
        val afterBook: Lorebook
        val entry: PromptInjection.RegexInjection
        if (dryRun) {
            beforeBook = backend.readBound(bookId)
            entry = resolveEntry(beforeBook.entries, selector)
            afterBook = beforeBook.copy(entries = beforeBook.entries.filterNot { it.id == entry.id })
        } else {
            var deleted: PromptInjection.RegexInjection? = null
            val mutation = backend.updateBound(bookId) { book ->
                val current = resolveEntry(book.entries, selector)
                deleted = current
                book.copy(entries = book.entries.filterNot { it.id == current.id })
            }
            beforeBook = mutation.before
            afterBook = mutation.after
            entry = checkNotNull(deleted)
        }
        obj(
            "dry_run" to dryRun,
            "deleted" to !dryRun,
            "would_delete" to dryRun,
            "changed" to !dryRun,
            "worldbook_id" to bookId.toString(),
            "entry_id" to entry.id.toString(),
            "id" to entry.id.toString(),
            "snapshot" to entry.toSnapshot(includeContent = true),
            "before_worldbook" to beforeBook.toSnapshot(includeEntries = false, includeContent = false),
            "worldbook" to afterBook.toSnapshot(includeEntries = true, includeContent = false),
            "modified_fields" to listOf("entries"),
            "changed_fields" to listOf("entries"),
        )
    },
    jsonTool(
        name = "worldbook_restore",
        description = "从 worldbook_delete 返回的 snapshot 恢复世界书（包含全部条目），并绑定到当前角色。" +
            "快照严格校验格式版本、必填字段、重复 entry_id、正则与深度；旧版无 format_version 的完整形状仍兼容。" +
            "相同 ID 的世界书会按快照覆盖，但若仍被其他角色绑定则拒绝覆盖或接管。dry_run=true 仅预览。",
        properties = mapOf(
            "snapshot" to objectField("worldbook_delete 返回的 snapshot 对象"),
            "dry_run" to boolField("仅预览，默认 false"),
        ),
        required = listOf("snapshot"),
    ) { args ->
        val snapshot = args["snapshot"] as? JsonObject
            ?: toolFailure("invalid_argument", "snapshot 必须是对象", "field" to "snapshot")
        val book = snapshot.toLorebookFromSnapshot()
        val dryRun = args.boolFieldValue("dry_run") ?: false
        val conflicts = if (dryRun) backend.restoreConflicts(book.id) else emptyList()
        if (dryRun && conflicts.isNotEmpty()) {
            toolFailure(
                "resource_in_use",
                "世界书仍被其他角色绑定，无法覆盖或接管",
                "worldbook_id" to book.id.toString(),
                "used_by" to conflicts,
                "referenced_by" to conflicts,
            )
        }
        val before = backend.findRestoreTarget(book.id)
        val restored = if (dryRun) book else backend.restoreBound(book)
        val modifiedFields = if (before == null) {
            listOf("id", "name", "description", "enabled", "entries")
        } else {
            worldbookRestoreModifiedFields(before, restored)
        }
        obj(
            "dry_run" to dryRun,
            "restored" to !dryRun,
            "would_restore" to dryRun,
            "changed" to (before != restored),
            "bound" to !dryRun,
            "worldbook_id" to restored.id.toString(),
            "overwrites_existing" to (before != null),
            "before_worldbook" to before?.toSnapshot(includeEntries = true, includeContent = true),
            "conflicts" to conflicts,
            "modified_fields" to modifiedFields,
            "changed_fields" to modifiedFields,
            "worldbook" to restored.toSnapshot(includeEntries = true, includeContent = true),
        )
    },
    jsonTool(
        name = "worldbook_entry_restore",
        description = "从 worldbook_entry_delete 返回的 snapshot 恢复条目；相同 entry_id 会按快照覆盖，" +
            "否则追加到世界书。dry_run=true 也会真实校验当前角色绑定和条目冲突，" +
            "返回 before_entry、是否覆盖和冲突列表。",
        properties = mapOf(
            "worldbook_id" to strField("世界书 UUID"),
            "snapshot" to objectField("worldbook_entry_delete 返回的 snapshot 对象"),
            "dry_run" to boolField("仅预览，默认 false"),
        ),
        required = listOf("worldbook_id", "snapshot"),
    ) { args ->
        val bookId = args.requireWorldbookId()
        val snapshot = args["snapshot"] as? JsonObject
            ?: toolFailure("invalid_argument", "snapshot 必须是对象", "field" to "snapshot")
        val entry = snapshot.toEntryFromSnapshot()
        val dryRun = args.boolFieldValue("dry_run") ?: false
        val beforeBook: Lorebook
        val afterBook: Lorebook
        if (dryRun) {
            beforeBook = backend.readBound(bookId)
            afterBook = restoreEntry(beforeBook, entry).after
        } else {
            val mutation = backend.updateBound(bookId) { current -> restoreEntry(current, entry).after }
            beforeBook = mutation.before
            afterBook = mutation.after
        }
        val beforeEntry = beforeBook.entries.firstOrNull { it.id == entry.id }
        val conflicts = findEntryConflicts(beforeBook.entries, entry)
        val overwritesExisting = beforeEntry != null
        val changed = beforeEntry != entry
        val modifiedFields = if (beforeEntry == null) {
            ENTRY_FIELD_NAMES
        } else {
            entryModifiedFields(beforeEntry, entry)
        }
        obj(
            "dry_run" to dryRun,
            "restored" to !dryRun,
            "would_restore" to dryRun,
            "changed" to changed,
            "worldbook_id" to bookId.toString(),
            "entry_id" to entry.id.toString(),
            "id" to entry.id.toString(),
            "overwrites_existing" to overwritesExisting,
            "before_entry" to beforeEntry?.toSnapshot(includeContent = true),
            "conflicts" to conflicts,
            "modified_fields" to modifiedFields,
            "changed_fields" to modifiedFields,
            "entry" to entry.toSnapshot(includeContent = true),
            "worldbook" to afterBook.toSnapshot(includeEntries = true, includeContent = false),
        )
    },
)

private data class BatchOutcome(
    val before: Lorebook,
    val book: Lorebook,
    val results: List<EntryPatchOutcome>,
)

private suspend fun runBatchUpdate(
    backend: WorldbookToolBackend,
    bookId: Uuid,
    operations: List<ParsedEntryPatch>,
    dryRun: Boolean,
): BatchOutcome {
    if (dryRun) {
        val book = backend.readBound(bookId)
        return applyBatch(book, operations)
    }
    var outcome: BatchOutcome? = null
    val mutation = backend.updateBound(bookId) { book ->
        val result = applyBatch(book, operations)
        outcome = result
        result.book
    }
    return outcome ?: BatchOutcome(mutation.before, mutation.after, emptyList())
}

private fun applyBatch(
    book: Lorebook,
    operations: List<ParsedEntryPatch>,
): BatchOutcome {
    var entries = book.entries
    val results = operations.mapIndexed { index, operation ->
        val result = try {
            applyEntryPatch(entries, operation.selector, operation.patch)
        } catch (error: SelfResourceToolException) {
            throw error.withDetail("operation_index", index)
        }
        entries = result.entries
        result
    }
    return BatchOutcome(book, book.copy(entries = entries), results)
}

private data class EntryInput(
    val title: String = "条目",
    val content: String = "",
    val keywords: List<String> = emptyList(),
    val enabled: Boolean = true,
    val useRegex: Boolean = false,
    val caseSensitive: Boolean = false,
    val constantActive: Boolean = false,
    val priority: Int = 100,
    val position: InjectionPosition = InjectionPosition.AFTER_SYSTEM_PROMPT,
    val injectDepth: Int = 4,
    val role: MessageRole = MessageRole.USER,
    val scanDepth: Int = 4,
)

private fun parseEntryInput(args: JsonObject): EntryInput = EntryInput(
    title = args.stringField("title") ?: "条目",
    content = args.stringField("content").orEmpty(),
    keywords = args.stringListField("keywords").orEmpty(),
    enabled = args.boolFieldValue("enabled") ?: true,
    useRegex = args.boolFieldValue("use_regex") ?: false,
    caseSensitive = args.boolFieldValue("case_sensitive") ?: false,
    constantActive = args.boolFieldValue("constant_active") ?: false,
    priority = args.intFieldValue("priority") ?: 100,
    position = parsePosition(args.stringField("position")) ?: InjectionPosition.AFTER_SYSTEM_PROMPT,
    injectDepth = (args.intFieldValue("inject_depth") ?: 4).also {
        if (it < 0) toolFailure("invalid_argument", "inject_depth 不能小于 0", "field" to "inject_depth")
    },
    role = parseRole(args.stringField("role")) ?: MessageRole.USER,
    scanDepth = (args.intFieldValue("scan_depth") ?: 4).also {
        if (it < 0) toolFailure("invalid_argument", "scan_depth 不能小于 0", "field" to "scan_depth")
    },
)

private data class EntryPatch(
    val title: String? = null,
    val content: String? = null,
    val keywords: List<String>? = null,
    val enabled: Boolean? = null,
    val useRegex: Boolean? = null,
    val caseSensitive: Boolean? = null,
    val constantActive: Boolean? = null,
    val priority: Int? = null,
    val position: InjectionPosition? = null,
    val injectDepth: Int? = null,
    val role: MessageRole? = null,
    val scanDepth: Int? = null,
) {
    fun isEmpty(): Boolean = title == null && content == null && keywords == null &&
        enabled == null && useRegex == null && caseSensitive == null && constantActive == null &&
        priority == null && position == null && injectDepth == null && role == null && scanDepth == null
}

private data class EntrySelector(
    val entryId: Uuid? = null,
    val matchTitle: String? = null,
    val matchKeyword: String? = null,
)

private data class ParsedEntryPatch(
    val selector: EntrySelector,
    val patch: EntryPatch,
)

private data class EntryPatchOutcome(
    val entries: List<PromptInjection.RegexInjection>,
    val before: PromptInjection.RegexInjection,
    val after: PromptInjection.RegexInjection,
    val modifiedFields: List<String>,
    val skippedDuplicates: List<String>,
    val conflicts: List<JsonObject>,
    val warnings: List<String>,
) {
    val changed: Boolean get() = before != after
}

private data class EntryAppendOutcome(
    val entries: List<PromptInjection.RegexInjection>,
    val before: PromptInjection.RegexInjection,
    val after: PromptInjection.RegexInjection,
    val added: List<String>,
    val skippedDuplicates: List<String>,
    val conflicts: List<JsonObject>,
    val warnings: List<String>,
) {
    val changed: Boolean get() = before != after
}

private fun parseEntrySelector(args: JsonObject, allowTitleFallback: Boolean): EntrySelector {
    val entryId = args.uuidFieldValue("entry_id")
    if (entryId != null) return EntrySelector(entryId = entryId)

    val matchTitle = firstNonBlankAlias(args, listOf("match_title", "original_title"))
    val matchKeyword = firstNonBlankAlias(
        args,
        listOf("match_keyword", "original_keyword", "old_keyword", "keyword"),
    )
    val fallbackTitle = if (
        allowTitleFallback &&
        matchTitle == null &&
        matchKeyword == null &&
        args.hasValue("title")
    ) {
        args.stringField("title")?.trim()
    } else {
        null
    }
    val selector = EntrySelector(
        matchTitle = matchTitle ?: fallbackTitle,
        matchKeyword = matchKeyword,
    )
    if (selector.matchTitle == null && selector.matchKeyword == null) {
        toolFailure(
            "invalid_argument",
            "必须提供 entry_id，或提供 match_title / match_keyword 中的至少一项",
        )
    }
    return selector
}

private fun firstNonBlankAlias(args: JsonObject, keys: List<String>): String? {
    val values = keys.mapNotNull { key ->
        if (!args.hasValue(key)) return@mapNotNull null
        val value = args.stringField(key)?.trim()
        if (value.isNullOrEmpty()) {
            toolFailure("invalid_argument", "$key 不能为空", "field" to key)
        }
        value
    }.distinct()
    if (values.size > 1) {
        toolFailure(
            "invalid_argument",
            "同一匹配条件传入了多个不一致的别名：${keys.joinToString("/")}",
        )
    }
    return values.firstOrNull()
}

private fun parseEntryPatchArgs(args: JsonObject): ParsedEntryPatch {
    val explicitSelector = args.hasValue("entry_id") ||
        args.hasValue("match_title") ||
        args.hasValue("match_keyword") ||
        args.hasValue("original_keyword") ||
        args.hasValue("old_keyword") ||
        args.hasValue("keyword") ||
        args.hasValue("original_title")
    val fallbackTitleUsed = !explicitSelector && args.hasValue("title")
    val selector = parseEntrySelector(args, allowTitleFallback = true)
    val newTitleAlias = args.stringField("new_title")?.trim()?.takeIf { it.isNotEmpty() }
    val directTitle = args.stringField("title")?.trim()?.takeIf { it.isNotEmpty() }
    if (args.hasValue("title") && directTitle == null) {
        toolFailure("invalid_argument", "title 不能为空", "field" to "title")
    }
    if (args.hasValue("new_title") && newTitleAlias == null) {
        toolFailure("invalid_argument", "new_title 不能为空", "field" to "new_title")
    }
    if (newTitleAlias != null && directTitle != null && !fallbackTitleUsed) {
        toolFailure(
            "invalid_argument",
            "已通过 match_* 定位时请使用 title 设置新标题，不要再同时传 new_title",
        )
    }
    val patchedTitle = when {
        newTitleAlias != null -> newTitleAlias
        fallbackTitleUsed -> null
        else -> directTitle
    }
    val injectDepth = args.intFieldValue("inject_depth")
    if (injectDepth != null && injectDepth < 0) {
        toolFailure("invalid_argument", "inject_depth 不能小于 0", "field" to "inject_depth")
    }
    val scanDepth = args.intFieldValue("scan_depth")
    if (scanDepth != null && scanDepth < 0) {
        toolFailure("invalid_argument", "scan_depth 不能小于 0", "field" to "scan_depth")
    }
    return ParsedEntryPatch(
        selector = selector,
        patch = EntryPatch(
            title = patchedTitle,
            content = args.stringField("content"),
            keywords = args.stringListField("keywords"),
            enabled = args.boolFieldValue("enabled"),
            useRegex = args.boolFieldValue("use_regex"),
            caseSensitive = args.boolFieldValue("case_sensitive"),
            constantActive = args.boolFieldValue("constant_active"),
            priority = args.intFieldValue("priority"),
            position = parsePosition(args.stringField("position")),
            injectDepth = injectDepth,
            role = parseRole(args.stringField("role")),
            scanDepth = scanDepth,
        ),
    )
}

private fun requireNonEmptyPatch(patch: EntryPatch) {
    if (patch.isEmpty()) {
        toolFailure("invalid_argument", "至少提供一个要修改的字段；定位条件本身不算修改")
    }
}

private fun resolveEntryIndex(
    entries: List<PromptInjection.RegexInjection>,
    selector: EntrySelector,
): Int {
    val entryId = selector.entryId
    if (entryId != null) {
        val index = entries.indexOfFirst { it.id == entryId }
        if (index >= 0) return index
        toolFailure("not_found", "未找到指定条目", "entry_id" to entryId.toString())
    }
    val title = selector.matchTitle
    val keyword = selector.matchKeyword
    val candidates = entries.filter { entry ->
        val titleMatches = title == null || entry.name.trim().equals(title, ignoreCase = true)
        val keywordMatches = keyword == null || entry.keywords.any {
            it.trim().equals(keyword, ignoreCase = true)
        }
        titleMatches && keywordMatches
    }
    if (candidates.isEmpty()) {
        toolFailure(
            "not_found",
            "没有唯一条件匹配的条目",
            "match_title" to title,
            "match_keyword" to keyword,
        )
    }
    if (candidates.size > 1) {
        toolFailure(
            "ambiguous_match",
            "匹配到 ${candidates.size} 个条目，请改用 entry_id 或更精确的条件",
            "candidates" to candidates.map { it.toCandidateSnapshot() },
        )
    }
    return entries.indexOf(candidates.single())
}

private fun resolveEntry(
    entries: List<PromptInjection.RegexInjection>,
    selector: EntrySelector,
): PromptInjection.RegexInjection = entries[resolveEntryIndex(entries, selector)]

private fun applyEntryPatch(
    entries: List<PromptInjection.RegexInjection>,
    selector: EntrySelector,
    patch: EntryPatch,
): EntryPatchOutcome {
    val index = resolveEntryIndex(entries, selector)
    val before = entries[index]
    val nextUseRegex = patch.useRegex ?: before.useRegex
    val nextCaseSensitive = patch.caseSensitive ?: before.caseSensitive
    val normalizedKeywords = patch.keywords?.let {
        normalizeKeywords(it, nextUseRegex, nextCaseSensitive)
    }
    val nextKeywords = normalizedKeywords?.keywords ?: before.keywords
    val validatesRegex = nextUseRegex &&
        (patch.keywords != null || (patch.useRegex == true && !before.useRegex))
    if (validatesRegex) validateRegexKeywords(nextKeywords, nextCaseSensitive)

    val after = before.copy(
        name = patch.title ?: before.name,
        content = patch.content ?: before.content,
        keywords = nextKeywords,
        enabled = patch.enabled ?: before.enabled,
        useRegex = nextUseRegex,
        caseSensitive = nextCaseSensitive,
        constantActive = patch.constantActive ?: before.constantActive,
        priority = patch.priority ?: before.priority,
        position = patch.position ?: before.position,
        injectDepth = patch.injectDepth ?: before.injectDepth,
        role = patch.role ?: before.role,
        scanDepth = patch.scanDepth ?: before.scanDepth,
    )
    val unchangedExistingKeys = before.keywords.map {
        keywordIdentity(it, before.useRegex, before.caseSensitive)
    }.toSet()
    val newKeywords = if (patch.keywords != null) {
        after.keywords.filterNot {
            keywordIdentity(it, after.useRegex, after.caseSensitive) in unchangedExistingKeys
        }
    } else {
        emptyList()
    }
    val conflicts = findKeywordConflicts(entries, before.id, newKeywords, after.caseSensitive)
    val warnings = buildList {
        if (normalizedKeywords != null && normalizedKeywords.droppedBlankKeywords > 0) {
            add("已忽略 ${normalizedKeywords.droppedBlankKeywords} 个空白关键词")
        }
        if (after.keywords.isEmpty() && !after.constantActive) {
            add("条目既没有关键词也未开启 constant_active，当前不会被触发")
        }
        if (validatesRegex && after.keywords.isNotEmpty()) {
            add("条目使用正则匹配；keywords 中的每一项都会按正则表达式解释")
        }
    }
    val updatedEntries = entries.toMutableList().also { it[index] = after }
    return EntryPatchOutcome(
        entries = updatedEntries,
        before = before,
        after = after,
        modifiedFields = entryModifiedFields(before, after),
        skippedDuplicates = normalizedKeywords?.skippedDuplicates.orEmpty(),
        conflicts = conflicts,
        warnings = warnings,
    )
}

private fun applyKeywordAppend(
    entries: List<PromptInjection.RegexInjection>,
    selector: EntrySelector,
    rawAdditions: List<String>,
): EntryAppendOutcome {
    val index = resolveEntryIndex(entries, selector)
    val before = entries[index]
    val existingKeys = before.keywords.map {
        keywordIdentity(it, before.useRegex, before.caseSensitive)
    }.toMutableSet()
    val added = mutableListOf<String>()
    val skipped = mutableListOf<String>()
    var droppedBlank = 0
    rawAdditions.forEach { raw ->
        val keyword = raw.trim()
        if (keyword.isEmpty()) {
            droppedBlank++
            return@forEach
        }
        val key = keywordIdentity(keyword, before.useRegex, before.caseSensitive)
        if (!existingKeys.add(key)) {
            skipped += keyword
        } else {
            added += keyword
        }
    }
    if (added.isEmpty() && skipped.isEmpty() && droppedBlank == rawAdditions.size) {
        toolFailure("invalid_argument", "keywords 至少包含一个非空字符串", "field" to "keywords")
    }
    if (before.useRegex && added.isNotEmpty()) validateRegexKeywords(added, before.caseSensitive)
    val after = before.copy(keywords = before.keywords + added)
    val conflicts = findKeywordConflicts(entries, before.id, added, before.caseSensitive)
    val warnings = buildList {
        if (droppedBlank > 0) add("已忽略 $droppedBlank 个空白关键词")
        if (before.useRegex && added.isNotEmpty()) {
            add("目标条目使用正则匹配；新增关键词会按正则表达式解释，原有匹配开关保持不变")
        }
        if (before.constantActive && added.isNotEmpty()) {
            add("目标条目已开启 constant_active；关闭常驻后新增关键词才会影响触发范围")
        }
        if (conflicts.isNotEmpty()) {
            add("新增关键词与 ${conflicts.map { it["entry_id"]?.toString() }.distinct().size} 个其他条目存在重叠")
        }
    }
    val updatedEntries = entries.toMutableList().also { it[index] = after }
    return EntryAppendOutcome(
        entries = updatedEntries,
        before = before,
        after = after,
        added = added,
        skippedDuplicates = skipped,
        conflicts = conflicts,
        warnings = warnings,
    )
}

private data class NormalizedKeywords(
    val keywords: List<String>,
    val skippedDuplicates: List<String>,
    val droppedBlankKeywords: Int,
)

private fun normalizeKeywords(
    raw: List<String>,
    useRegex: Boolean,
    caseSensitive: Boolean,
): NormalizedKeywords {
    val seen = mutableSetOf<String>()
    val keywords = mutableListOf<String>()
    val skipped = mutableListOf<String>()
    var dropped = 0
    raw.forEach { value ->
        val keyword = value.trim()
        if (keyword.isEmpty()) {
            dropped++
            return@forEach
        }
        val key = keywordIdentity(keyword, useRegex, caseSensitive)
        if (seen.add(key)) keywords += keyword else skipped += keyword
    }
    return NormalizedKeywords(keywords, skipped, dropped)
}

private fun keywordIdentity(keyword: String, useRegex: Boolean, caseSensitive: Boolean): String {
    val trimmed = keyword.trim()
    return if (!useRegex && !caseSensitive) trimmed.lowercase(Locale.ROOT) else trimmed
}

private fun validateRegexKeywords(keywords: List<String>, caseSensitive: Boolean) {
    val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
    keywords.forEach { keyword ->
        val error = runCatching { Regex(keyword, options) }.exceptionOrNull()
        if (error != null) {
            toolFailure(
                "invalid_argument",
                "关键词不是有效的正则表达式：$keyword（${error.message ?: "格式错误"}）",
                "field" to "keywords",
                "keyword" to keyword,
                "regex_error" to (error.message ?: "invalid regex"),
            )
        }
    }
}

private fun findKeywordConflicts(
    entries: List<PromptInjection.RegexInjection>,
    targetId: Uuid,
    candidateKeywords: List<String>,
    caseSensitive: Boolean,
): List<JsonObject> {
    if (candidateKeywords.isEmpty()) return emptyList()
    val conflicts = mutableListOf<JsonObject>()
    entries.forEach { entry ->
        if (entry.id == targetId) return@forEach
        entry.keywords.forEach { existing ->
            candidateKeywords.forEach { candidate ->
                val matches = existing.trim().equals(candidate.trim(), ignoreCase = !caseSensitive)
                if (matches) {
                    conflicts += obj(
                        "type" to "keyword_overlap",
                        "entry_id" to entry.id.toString(),
                        "title" to entry.name,
                        "keyword" to candidate.trim(),
                        "existing_keyword" to existing.trim(),
                    )
                }
            }
        }
    }
    return conflicts.distinctBy {
        listOf(it["type"], it["entry_id"], it["keyword"])
    }
}

private fun findEntryConflicts(
    entries: List<PromptInjection.RegexInjection>,
    incoming: PromptInjection.RegexInjection,
): List<JsonObject> {
    val keywordConflicts = findKeywordConflicts(
        entries = entries,
        targetId = incoming.id,
        candidateKeywords = incoming.keywords,
        caseSensitive = incoming.caseSensitive,
    )
    val titleConflicts = entries
        .filter { it.id != incoming.id && it.name.trim().equals(incoming.name.trim(), ignoreCase = true) }
        .map { entry ->
            obj(
                "type" to "duplicate_title",
                "entry_id" to entry.id.toString(),
                "title" to entry.name,
                "incoming_title" to incoming.name,
            )
        }
    return (titleConflicts + keywordConflicts).distinctBy {
        listOf(it["type"], it["entry_id"], it["keyword"])
    }
}

private fun restoreEntry(
    book: Lorebook,
    entry: PromptInjection.RegexInjection,
): WorldbookMutation {
    val existed = book.entries.any { it.id == entry.id }
    val entries = if (existed) {
        book.entries.map { if (it.id == entry.id) entry else it }
    } else {
        book.entries + entry
    }
    return WorldbookMutation(book, book.copy(entries = entries))
}

private fun entryModifiedFields(
    before: PromptInjection.RegexInjection,
    after: PromptInjection.RegexInjection,
): List<String> = buildList {
    if (before.name != after.name) add("title")
    if (before.content != after.content) add("content")
    if (before.keywords != after.keywords) add("keywords")
    if (before.enabled != after.enabled) add("enabled")
    if (before.useRegex != after.useRegex) add("use_regex")
    if (before.caseSensitive != after.caseSensitive) add("case_sensitive")
    if (before.constantActive != after.constantActive) add("constant_active")
    if (before.priority != after.priority) add("priority")
    if (before.position != after.position) add("position")
    if (before.injectDepth != after.injectDepth) add("inject_depth")
    if (before.role != after.role) add("role")
    if (before.scanDepth != after.scanDepth) add("scan_depth")
}

private fun bookModifiedFields(before: Lorebook, after: Lorebook): List<String> = buildList {
    if (before.name != after.name) add("name")
    if (before.description != after.description) add("description")
    if (before.enabled != after.enabled) add("enabled")
}

private fun worldbookRestoreModifiedFields(before: Lorebook, after: Lorebook): List<String> = buildList {
    if (before.name != after.name) add("name")
    if (before.description != after.description) add("description")
    if (before.enabled != after.enabled) add("enabled")
    if (before.entries != after.entries) add("entries")
}

private fun applyBookPatch(
    before: Lorebook,
    name: String?,
    description: String?,
    enabled: Boolean?,
): Lorebook = before.copy(
    name = name?.trim() ?: before.name,
    description = description ?: before.description,
    enabled = enabled ?: before.enabled,
)

private fun JsonObject.requireWorldbookId(): Uuid {
    val formal = uuidFieldValue("worldbook_id")
    val legacy = uuidFieldValue("id")
    if (formal != null && legacy != null && formal != legacy) {
        toolFailure(
            "invalid_argument",
            "worldbook_id 与兼容别名 id 指向不同的世界书",
            "worldbook_id" to formal.toString(),
            "id" to legacy.toString(),
        )
    }
    return formal ?: legacy
        ?: toolFailure("invalid_argument", "worldbook_id 必填（兼容旧参数 id）", "field" to "worldbook_id")
}

private fun SelfResourceToolException.withDetail(key: String, value: Any?): SelfResourceToolException {
    val element: JsonElement = when (value) {
        null -> JsonNull
        is JsonElement -> value
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        else -> JsonPrimitive(value.toString())
    }
    return SelfResourceToolException(code, message, JsonObject(details + (key to element)))
}

private fun parsePosition(raw: String?): InjectionPosition? {
    if (raw == null) return null
    return InjectionPosition.entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
        ?: toolFailure(
            "invalid_argument",
            "position 取值必须为 ${InjectionPosition.entries.joinToString { it.name.lowercase() }}",
            "field" to "position",
            "value" to raw,
        )
}

private fun parseRole(raw: String?): MessageRole? {
    if (raw == null) return null
    return MessageRole.entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
        ?: toolFailure(
            "invalid_argument",
            "role 取值必须为 ${MessageRole.entries.joinToString { it.name.lowercase() }}",
            "field" to "role",
            "value" to raw,
        )
}

private fun PromptInjection.RegexInjection.matchesFilter(keyword: String): Boolean =
    name.contains(keyword, ignoreCase = true) ||
        content.contains(keyword, ignoreCase = true) ||
        keywords.any { it.contains(keyword, ignoreCase = true) }

private fun PromptInjection.RegexInjection.toSnapshot(includeContent: Boolean): JsonObject = buildJsonObject {
    put("format_version", WORLDBOOK_SNAPSHOT_FORMAT_VERSION)
    put("entry_id", id.toString())
    put("title", name)
    put("keywords", JsonArray(keywords.map(::JsonPrimitive)))
    put("enabled", enabled)
    put("use_regex", useRegex)
    put("case_sensitive", caseSensitive)
    put("constant_active", constantActive)
    put("priority", priority)
    put("content_length", content.length)
    put("position", position.name.lowercase())
    put("inject_depth", injectDepth)
    put("role", role.name.lowercase())
    put("scan_depth", scanDepth)
    if (includeContent) put("content", content)
}

private fun PromptInjection.RegexInjection.toCandidateSnapshot(): JsonObject = obj(
    "entry_id" to id.toString(),
    "title" to name,
    "keywords" to keywords,
)

private fun JsonObject.toLorebookFromSnapshot(): Lorebook {
    validateSnapshotVersion("snapshot")
    val id = strictSnapshotUuid("snapshot", "id")
    val name = strictSnapshotString("snapshot", "name").trim()
    if (name.isEmpty()) {
        toolFailure("invalid_argument", "snapshot.name 不能为空", "field" to "snapshot.name")
    }
    val description = strictSnapshotString("snapshot", "description")
    val enabled = strictSnapshotBool("snapshot", "enabled")
    if (!containsKey("entries")) {
        toolFailure("invalid_argument", "snapshot.entries 必填且必须为数组", "field" to "snapshot.entries")
    }
    val entriesElement = get("entries")
    if (entriesElement is JsonNull) {
        toolFailure("invalid_argument", "snapshot.entries 不能为 null", "field" to "snapshot.entries")
    }
    val rawEntries = entriesElement as? JsonArray
        ?: toolFailure("invalid_argument", "snapshot.entries 必须是数组", "field" to "snapshot.entries")
    strictSnapshotInt("snapshot", "entry_count", required = false)?.let { declaredCount ->
        if (declaredCount < 0 || declaredCount != rawEntries.size) {
            toolFailure(
                "invalid_argument",
                "snapshot.entry_count 与实际 entries 数量不一致",
                "field" to "snapshot.entry_count",
                "expected" to rawEntries.size,
                "actual" to declaredCount,
            )
        }
    }
    val entries = rawEntries.mapIndexed { index, element ->
        val entry = element as? JsonObject
            ?: toolFailure(
                "invalid_argument",
                "snapshot.entries[$index] 必须是对象",
                "field" to "snapshot.entries[$index]",
            )
        entry.toEntryFromSnapshot("snapshot.entries[$index]")
    }
    val duplicates = entries.groupingBy { it.id }.eachCount().filterValues { it > 1 }.keys
    if (duplicates.isNotEmpty()) {
        toolFailure(
            "invalid_argument",
            "snapshot.entries 存在重复 entry_id",
            "field" to "snapshot.entries",
            "duplicate_entry_ids" to duplicates.map { it.toString() },
        )
    }
    return Lorebook(
        id = id,
        name = name,
        description = description,
        enabled = enabled,
        entries = entries,
    )
}

private fun JsonObject.toEntryFromSnapshot(path: String = "snapshot"): PromptInjection.RegexInjection {
    validateSnapshotVersion(path)
    val primaryId = if (containsKey("entry_id")) {
        strictSnapshotUuid(path, "entry_id")
    } else {
        null
    }
    val legacyId = if (containsKey("id")) {
        strictSnapshotUuid(path, "id")
    } else {
        null
    }
    if (primaryId != null && legacyId != null && primaryId != legacyId) {
        toolFailure(
            "invalid_argument",
            "$path.entry_id 与 $path.id 不一致",
            "field" to "$path.entry_id",
            "entry_id" to primaryId.toString(),
            "id" to legacyId.toString(),
        )
    }
    val id = primaryId ?: legacyId
        ?: toolFailure("invalid_argument", "$path.entry_id 必填", "field" to "$path.entry_id")
    val title = strictSnapshotString(path, "title").trim()
    if (title.isEmpty()) {
        toolFailure("invalid_argument", "$path.title 不能为空", "field" to "$path.title")
    }
    val content = strictSnapshotString(path, "content")
    strictSnapshotInt(path, "content_length", required = false)?.let { declaredLength ->
        if (declaredLength < 0 || declaredLength != content.length) {
            toolFailure(
                "invalid_argument",
                "$path.content_length 与 content 实际长度不一致",
                "field" to "$path.content_length",
                "expected" to content.length,
                "actual" to declaredLength,
            )
        }
    }
    val keywords = strictSnapshotStringList(path, "keywords")
    val enabled = strictSnapshotBool(path, "enabled")
    val useRegex = strictSnapshotBool(path, "use_regex")
    val caseSensitive = strictSnapshotBool(path, "case_sensitive")
    val constantActive = strictSnapshotBool(path, "constant_active")
    val priority = strictSnapshotRequiredInt(path, "priority")
    val positionRaw = strictSnapshotString(path, "position")
    val position = try {
        parsePosition(positionRaw)
    } catch (error: SelfResourceToolException) {
        throw error.withDetail("field", "$path.position")
    } ?: toolFailure("invalid_argument", "$path.position 无效", "field" to "$path.position")
    val injectDepth = strictSnapshotRequiredInt(path, "inject_depth")
    if (injectDepth < 0) {
        toolFailure(
            "invalid_argument",
            "$path.inject_depth 不能小于 0",
            "field" to "$path.inject_depth",
            "actual" to injectDepth,
        )
    }
    val roleRaw = strictSnapshotString(path, "role")
    val role = try {
        parseRole(roleRaw)
    } catch (error: SelfResourceToolException) {
        throw error.withDetail("field", "$path.role")
    } ?: toolFailure("invalid_argument", "$path.role 无效", "field" to "$path.role")
    val scanDepth = strictSnapshotRequiredInt(path, "scan_depth")
    if (scanDepth < 0) {
        toolFailure(
            "invalid_argument",
            "$path.scan_depth 不能小于 0",
            "field" to "$path.scan_depth",
            "actual" to scanDepth,
        )
    }
    if (useRegex) {
        try {
            validateRegexKeywords(keywords, caseSensitive)
        } catch (error: SelfResourceToolException) {
            throw error.withDetail("field", "$path.keywords")
        }
    }
    return PromptInjection.RegexInjection(
        id = id,
        name = title,
        content = content,
        keywords = keywords,
        enabled = enabled,
        useRegex = useRegex,
        caseSensitive = caseSensitive,
        constantActive = constantActive,
        priority = priority,
        position = position,
        injectDepth = injectDepth,
        role = role,
        scanDepth = scanDepth,
    )
}

private fun Lorebook.toSnapshot(includeEntries: Boolean, includeContent: Boolean): JsonObject = buildJsonObject {
    put("format_version", WORLDBOOK_SNAPSHOT_FORMAT_VERSION)
    put("id", id.toString())
    put("name", name)
    put("description", description)
    put("enabled", enabled)
    put("entry_count", entries.size)
    if (includeEntries) {
        put("entries", JsonArray(entries.map { it.toSnapshot(includeContent) }))
    }
}

private fun JsonObject.validateSnapshotVersion(path: String) {
    val versionKeys = listOf("format_version", "snapshot_version").filter { containsKey(it) }
    if (versionKeys.isEmpty()) return
    val versions = versionKeys.map { key -> strictSnapshotRequiredInt(path, key) }
    if (versions.distinct().size > 1 || versions.first() != WORLDBOOK_SNAPSHOT_FORMAT_VERSION) {
        toolFailure(
            "invalid_argument",
            "不支持的快照格式版本：${versions.first()}",
            "field" to "$path.format_version",
            "expected" to WORLDBOOK_SNAPSHOT_FORMAT_VERSION,
            "actual" to versions.first(),
        )
    }
}

private fun JsonObject.strictSnapshotString(path: String, key: String): String {
    val field = "$path.$key"
    if (!containsKey(key)) toolFailure("invalid_argument", "快照缺少必填字段 $field", "field" to field)
    if (get(key) is JsonNull) toolFailure("invalid_argument", "快照字段 $field 不能为 null", "field" to field)
    return try {
        stringField(key) ?: toolFailure("invalid_argument", "快照字段 $field 必须是字符串", "field" to field)
    } catch (error: SelfResourceToolException) {
        throw error.withDetail("field", field)
    }
}

private fun JsonObject.strictSnapshotBool(path: String, key: String): Boolean {
    val field = "$path.$key"
    if (!containsKey(key)) toolFailure("invalid_argument", "快照缺少必填字段 $field", "field" to field)
    if (get(key) is JsonNull) toolFailure("invalid_argument", "快照字段 $field 不能为 null", "field" to field)
    return try {
        boolFieldValue(key) ?: toolFailure("invalid_argument", "快照字段 $field 必须是布尔值", "field" to field)
    } catch (error: SelfResourceToolException) {
        throw error.withDetail("field", field)
    }
}

private fun JsonObject.strictSnapshotInt(
    path: String,
    key: String,
    required: Boolean = true,
): Int? {
    val field = "$path.$key"
    if (!containsKey(key)) {
        if (required) toolFailure("invalid_argument", "快照缺少必填字段 $field", "field" to field)
        return null
    }
    if (get(key) is JsonNull) toolFailure("invalid_argument", "快照字段 $field 不能为 null", "field" to field)
    return try {
        intFieldValue(key) ?: toolFailure("invalid_argument", "快照字段 $field 必须是整数", "field" to field)
    } catch (error: SelfResourceToolException) {
        throw error.withDetail("field", field)
    }
}

private fun JsonObject.strictSnapshotRequiredInt(path: String, key: String): Int =
    strictSnapshotInt(path, key, required = true)
        ?: toolFailure("invalid_argument", "快照缺少必填字段 $path.$key", "field" to "$path.$key")

private fun JsonObject.strictSnapshotUuid(path: String, key: String): Uuid {
    val field = "$path.$key"
    if (!containsKey(key)) toolFailure("invalid_argument", "快照缺少必填字段 $field", "field" to field)
    if (get(key) is JsonNull) toolFailure("invalid_argument", "快照字段 $field 不能为 null", "field" to field)
    return try {
        uuidFieldValue(key) ?: toolFailure("invalid_argument", "快照字段 $field 不是有效的 UUID", "field" to field)
    } catch (error: SelfResourceToolException) {
        throw error.withDetail("field", field)
    }
}

private fun JsonObject.strictSnapshotStringList(path: String, key: String): List<String> {
    val field = "$path.$key"
    if (!containsKey(key)) toolFailure("invalid_argument", "快照缺少必填字段 $field", "field" to field)
    val raw = get(key)
    if (raw is JsonNull) toolFailure("invalid_argument", "快照字段 $field 不能为 null", "field" to field)
    val array = raw as? JsonArray
        ?: toolFailure("invalid_argument", "快照字段 $field 必须是字符串数组", "field" to field)
    return array.mapIndexed { index, element ->
        val primitive = element as? JsonPrimitive
        if (primitive == null || !primitive.isString) {
            toolFailure(
                "invalid_argument",
                "快照字段 $field 的第 ${index + 1} 项必须是字符串",
                "field" to "$field[$index]",
            )
        }
        primitive.content
    }
}

private fun entrySelectorProps(includeEntryId: Boolean): Map<String, JsonObject> = buildMap {
    if (includeEntryId) put("entry_id", strField("条目 UUID"))
    put("match_title", strField("按条目标题精确匹配（不区分大小写）"))
    put("match_keyword", strField("按已有关键词精确匹配；也接受 original_keyword / old_keyword"))
}

private val fullEntryProps: Map<String, JsonObject> = mapOf(
    "title" to strField("条目标题"),
    "content" to strField("注入正文"),
    "keywords" to arrayField("触发关键词数组"),
    "enabled" to boolField("是否启用"),
    "use_regex" to boolField("关键词是否按正则表达式解释"),
    "case_sensitive" to boolField("是否区分大小写"),
    "constant_active" to boolField("是否常驻激活"),
    "priority" to intField("注入优先级"),
    "position" to strField(
        "注入位置",
        enumValues = InjectionPosition.entries.map { it.name.lowercase() },
    ),
    "inject_depth" to intField("AT_DEPTH 时的插入深度", minimum = 0),
    "role" to strField(
        "注入角色",
        enumValues = MessageRole.entries.map { it.name.lowercase() },
    ),
    "scan_depth" to intField("扫描最近消息条数", minimum = 0),
)
