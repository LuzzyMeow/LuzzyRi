package me.rerere.rikkahub.data.repository

import android.database.sqlite.SQLiteBlobTooBigException
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.map
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.ConversationSortOrder
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.dao.ConversationDAO
import me.rerere.rikkahub.data.db.dao.FavoriteDAO
import me.rerere.rikkahub.data.db.dao.MessageNodeDAO
import me.rerere.rikkahub.data.db.entity.ConversationEntity
import me.rerere.rikkahub.data.db.entity.MessageNodeEntity
import me.rerere.rikkahub.data.db.fts.MessageFtsManager
import me.rerere.rikkahub.data.db.fts.MessageSearchResult
import me.rerere.rikkahub.data.db.fts.MessageSearchSort
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationConfig
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.shouldInheritAssistantBinding
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.utils.timedHistoryPerf
import java.time.Instant
import kotlin.uuid.Uuid

class ConversationRepository(
    private val conversationDAO: ConversationDAO,
    private val messageNodeDAO: MessageNodeDAO,
    private val favoriteDAO: FavoriteDAO,
    private val database: AppDatabase,
    private val filesManager: FilesManager,
    private val messageFtsManager: MessageFtsManager,
) {
    companion object {
        private const val PAGE_SIZE = 20
        private const val INITIAL_LOAD_SIZE = 40
    }

    suspend fun hasFileReference(fileUrl: String): Boolean =
        messageNodeDAO.hasFileReference(JsonInstant.encodeToString(fileUrl))

    suspend fun getRecentConversations(assistantId: Uuid, limit: Int = 10): List<Conversation> {
        return conversationDAO.getRecentConversationsOfAssistant(
            assistantId = assistantId.toString(),
            limit = limit
        ).map { entity ->
            val nodes = loadMessageNodes(entity.id)
            conversationEntityToConversation(entity, nodes)
        }
    }

    suspend fun getLatestConversationWithMessages(assistantId: Uuid, limit: Int = 20): Conversation? {
        conversationDAO.getRecentConversationsOfAssistant(assistantId.toString(), limit).forEach { entity ->
            val conversation = conversationEntityToConversation(entity, loadMessageNodes(entity.id))
            if (conversation.messageNodes.isNotEmpty()) return conversation
        }
        return null
    }

    fun getConversationsOfAssistant(assistantId: Uuid): Flow<List<Conversation>> {
        return conversationDAO
            .getConversationsOfAssistant(assistantId.toString())
            .map { flow ->
                flow.map { entity ->
                    // 列表视图不需要完整的 nodes，使用空列表
                    conversationEntityToConversation(entity, emptyList())
                }
            }
    }

    suspend fun getTitlesOfAssistant(assistantId: Uuid): Set<String> =
        conversationDAO.getTitlesOfAssistant(assistantId.toString()).toSet()

    fun getConversationsOfAssistantPaging(assistantId: Uuid): Flow<PagingData<Conversation>> = Pager(
        config = PagingConfig(
            pageSize = PAGE_SIZE,
            initialLoadSize = INITIAL_LOAD_SIZE,
            enablePlaceholders = false
        ),
        pagingSourceFactory = { conversationDAO.getConversationsOfAssistantPaging(assistantId.toString()) }
    ).flow.map { pagingData ->
        pagingData.map { entity ->
            conversationSummaryToConversation(entity)
        }
    }

    fun getUnfiledConversationsOfAssistantPaging(
        assistantId: Uuid,
        sortOrder: ConversationSortOrder = ConversationSortOrder.UPDATE_TIME,
    ): Flow<PagingData<Conversation>> = Pager(
        config = PagingConfig(
            pageSize = PAGE_SIZE,
            initialLoadSize = INITIAL_LOAD_SIZE,
            enablePlaceholders = false
        ),
        pagingSourceFactory = {
            conversationDAO.getUnfiledConversationsOfAssistantPaging(
                assistantId = assistantId.toString(),
                sortByCreateTime = sortOrder == ConversationSortOrder.CREATE_TIME,
            )
        }
    ).flow.map { pagingData ->
        pagingData.map { entity ->
            conversationSummaryToConversation(entity)
        }
    }

    fun getConversationsOfFolderPaging(
        folderId: Uuid,
        sortOrder: ConversationSortOrder = ConversationSortOrder.UPDATE_TIME,
    ): Flow<PagingData<Conversation>> = Pager(
        config = PagingConfig(
            pageSize = PAGE_SIZE,
            initialLoadSize = INITIAL_LOAD_SIZE,
            enablePlaceholders = false
        ),
        pagingSourceFactory = {
            conversationDAO.getConversationsOfFolderPaging(
                folderId = folderId.toString(),
                sortByCreateTime = sortOrder == ConversationSortOrder.CREATE_TIME,
            )
        }
    ).flow.map { pagingData ->
        pagingData.map { entity ->
            conversationSummaryToConversation(entity)
        }
    }

    suspend fun getConversationsOfAssistantPage(
        assistantId: Uuid,
        offset: Int,
        limit: Int,
    ): ConversationPageResult {
        val pagingSource = conversationDAO.getConversationsOfAssistantPaging(assistantId.toString())
        return try {
            when (
                val result = pagingSource.load(
                    PagingSource.LoadParams.Refresh(
                        key = if (offset == 0) null else offset,
                        loadSize = limit,
                        placeholdersEnabled = false
                    )
                )
            ) {
                is PagingSource.LoadResult.Page -> ConversationPageResult(
                    items = result.data.map { entity ->
                        conversationSummaryToConversation(entity)
                    },
                    nextOffset = result.nextKey
                )

                is PagingSource.LoadResult.Error -> throw result.throwable
                is PagingSource.LoadResult.Invalid -> ConversationPageResult(emptyList(), null)
            }
        } finally {
            pagingSource.invalidate()
        }
    }

    suspend fun searchConversationsOfAssistantPage(
        assistantId: Uuid,
        titleKeyword: String,
        offset: Int,
        limit: Int,
    ): ConversationPageResult {
        val pagingSource = conversationDAO.searchConversationsOfAssistantPaging(
            assistantId = assistantId.toString(),
            searchText = titleKeyword
        )
        return try {
            when (
                val result = pagingSource.load(
                    PagingSource.LoadParams.Refresh(
                        key = if (offset == 0) null else offset,
                        loadSize = limit,
                        placeholdersEnabled = false
                    )
                )
            ) {
                is PagingSource.LoadResult.Page -> ConversationPageResult(
                    items = result.data.map { entity ->
                        conversationSummaryToConversation(entity)
                    },
                    nextOffset = result.nextKey
                )

                is PagingSource.LoadResult.Error -> throw result.throwable
                is PagingSource.LoadResult.Invalid -> ConversationPageResult(emptyList(), null)
            }
        } finally {
            pagingSource.invalidate()
        }
    }

    suspend fun getUnfiledConversationsOfAssistantPage(
        assistantId: Uuid,
        offset: Int,
        limit: Int,
    ): ConversationPageResult = loadConversationPage(
        conversationDAO.getUnfiledConversationsOfAssistantPaging(assistantId.toString(), sortByCreateTime = false),
        offset,
        limit,
    )

    suspend fun getConversationsOfFolderPage(
        folderId: Uuid,
        offset: Int,
        limit: Int,
    ): ConversationPageResult = loadConversationPage(
        conversationDAO.getConversationsOfFolderPaging(folderId.toString(), sortByCreateTime = false),
        offset,
        limit,
    )

    private suspend fun loadConversationPage(
        pagingSource: PagingSource<Int, LightConversationEntity>,
        offset: Int,
        limit: Int,
    ): ConversationPageResult {
        return try {
            when (
                val result = pagingSource.load(
                    PagingSource.LoadParams.Refresh(
                        key = if (offset == 0) null else offset,
                        loadSize = limit,
                        placeholdersEnabled = false
                    )
                )
            ) {
                is PagingSource.LoadResult.Page -> ConversationPageResult(
                    items = result.data.map { entity ->
                        conversationSummaryToConversation(entity)
                    },
                    nextOffset = result.nextKey
                )

                is PagingSource.LoadResult.Error -> throw result.throwable
                is PagingSource.LoadResult.Invalid -> ConversationPageResult(emptyList(), null)
            }
        } finally {
            pagingSource.invalidate()
        }
    }

    fun searchConversations(titleKeyword: String): Flow<List<Conversation>> {
        val pattern = escapeLikePattern(titleKeyword)
        return conversationDAO
            .searchConversations(pattern)
            .map { flow ->
                flow.map { entity ->
                    conversationEntityToConversation(entity, emptyList())
                }
            }
    }

    fun searchConversationsPaging(titleKeyword: String): Flow<PagingData<Conversation>> = Pager(
        config = PagingConfig(
            pageSize = PAGE_SIZE,
            initialLoadSize = INITIAL_LOAD_SIZE,
            enablePlaceholders = false
        ),
        pagingSourceFactory = { conversationDAO.searchConversationsPaging(escapeLikePattern(titleKeyword)) }
    ).flow.map { pagingData ->
        pagingData.map { entity ->
            conversationSummaryToConversation(entity)
        }
    }

    fun searchConversationsOfAssistant(assistantId: Uuid, titleKeyword: String): Flow<List<Conversation>> {
        val pattern = escapeLikePattern(titleKeyword)
        return conversationDAO
            .searchConversationsOfAssistant(assistantId.toString(), pattern)
            .map { flow ->
                flow.map { entity ->
                    conversationEntityToConversation(entity, emptyList())
                }
            }
    }

    fun searchConversationsOfAssistantPaging(assistantId: Uuid, titleKeyword: String): Flow<PagingData<Conversation>> =
        Pager(
            config = PagingConfig(
                pageSize = PAGE_SIZE,
                initialLoadSize = INITIAL_LOAD_SIZE,
                enablePlaceholders = false
            ),
            pagingSourceFactory = {
                conversationDAO.searchConversationsOfAssistantPaging(
                    assistantId.toString(),
                    escapeLikePattern(titleKeyword)
                )
            }
        ).flow.map { pagingData ->
            pagingData.map { entity ->
                conversationSummaryToConversation(entity)
            }
        }

    suspend fun getConversationById(uuid: Uuid): Conversation? = withContext(Dispatchers.IO) {
        var found = false
        var nodeCount = 0L
        var messageCount = 0L
        timedHistoryPerf(
            name = "history.repository.get_conversation_by_id",
            fields = {
                mapOf(
                    "found" to if (found) 1L else 0L,
                    "nodes" to nodeCount,
                    "messages" to messageCount,
                )
            },
        ) {
            val entity = conversationDAO.getConversationById(uuid.toString())
            found = entity != null
            if (entity != null) {
                val nodes = loadMessageNodes(entity.id)
                nodeCount = nodes.size.toLong()
                messageCount = nodes.sumOf { it.messages.size.toLong() }
                conversationEntityToConversation(entity, nodes)
            } else {
                null
            }
        }
    }

    suspend fun searchMessages(
        keyword: String,
        conversationId: Uuid,
    ): List<MessageSearchResult> =
        messageFtsManager.search(keyword, conversationId = conversationId.toString())

    suspend fun getAllConversationIds(): List<String> = conversationDAO.getAllIds()

    /**
     * 角色设置页改动预设/世界书绑定时同步到已有会话。
     *
     * 会话一旦落库会固定一份绑定；这里只覆盖仍然沿用旧助手绑定的会话，
     * 在聊天页里单独改过绑定的会话保持原样。
     */
    suspend fun syncAssistantInjectionBindings(
        assistantId: Uuid,
        previousModeInjectionIds: Set<Uuid>,
        newModeInjectionIds: Set<Uuid>,
        previousLorebookIds: Set<Uuid>,
        newLorebookIds: Set<Uuid>,
    ) {
        if (previousModeInjectionIds == newModeInjectionIds && previousLorebookIds == newLorebookIds) {
            return
        }
        conversationDAO.getAllOfAssistant(assistantId.toString()).forEach { row ->
            val modeIds = runCatching {
                JsonInstant.decodeFromString<Set<Uuid>>(row.modeInjectionIds)
            }.getOrDefault(emptySet())
            val lorebookIds = runCatching {
                JsonInstant.decodeFromString<Set<Uuid>>(row.lorebookIds)
            }.getOrDefault(emptySet())
            val inheritsMode = shouldInheritAssistantBinding(modeIds, previousModeInjectionIds)
            val inheritsLorebook = shouldInheritAssistantBinding(lorebookIds, previousLorebookIds)
            if (!inheritsMode && !inheritsLorebook) return@forEach
            conversationDAO.updateInjectionBindings(
                id = row.id,
                modeInjectionIds = JsonInstant.encodeToString(
                    if (inheritsMode) newModeInjectionIds else modeIds
                ),
                lorebookIds = JsonInstant.encodeToString(
                    if (inheritsLorebook) newLorebookIds else lorebookIds
                ),
            )
        }
    }

    /**
     * Skill 在应用内改名后同步该角色会话快照里的 enabledSkills。
     * 只替换仍包含旧名称的会话；未落盘会话配置或无法解析的旧数据保持不动。
     */
    suspend fun syncAssistantSkillRename(
        assistantId: Uuid,
        previousName: String,
        newName: String,
    ) {
        if (previousName == newName) return
        conversationDAO.getAllOfAssistant(assistantId.toString()).forEach { row ->
            if (row.config.isBlank()) return@forEach
            val config = runCatching {
                JsonInstant.decodeFromString<ConversationConfig>(row.config)
            }.getOrNull() ?: return@forEach
            if (previousName !in config.enabledSkills) return@forEach
            val updated = config.copy(
                enabledSkills = (config.enabledSkills - previousName) + newName,
            )
            conversationDAO.updateConversationConfig(
                id = row.id,
                config = JsonInstant.encodeToString(updated),
            )
        }
    }

    suspend fun existsConversationById(uuid: Uuid): Boolean {
        return conversationDAO.existsById(uuid.toString())
    }

    suspend fun countConversations(): Int {
        return conversationDAO.countAll()
    }

    suspend fun countConversationsByAssistant(): Map<Uuid, Int> {
        return conversationDAO.countByAssistant().mapNotNull { row ->
            runCatching { Uuid.parse(row.assistantId) }.getOrNull()?.let { it to row.count }
        }.toMap()
    }

    suspend fun insertConversation(conversation: Conversation) {
        database.withTransaction {
            conversationDAO.insert(
                conversationToConversationEntity(conversation)
            )
            saveMessageNodes(conversation.id.toString(), conversation.messageNodes)
        }
        messageFtsManager.indexConversation(conversation)
    }

    suspend fun updateConversation(conversation: Conversation) {
        database.withTransaction {
            conversationDAO.update(
                conversationToConversationEntity(conversation)
            )
            // 删除旧的节点，插入新的节点
            messageNodeDAO.deleteByConversation(conversation.id.toString())
            saveMessageNodes(conversation.id.toString(), conversation.messageNodes)
        }
        messageFtsManager.indexConversation(conversation)
    }

    suspend fun deleteConversation(conversation: Conversation) {
        // 获取完整的 Conversation（包含 messageNodes）以正确清理文件
        val fullConversation = if (conversation.messageNodes.isEmpty()) {
            getConversationById(conversation.id) ?: conversation
        } else {
            conversation
        }
        val conversationId = conversation.id.toString()
        messageFtsManager.deleteConversation(conversationId)
        database.withTransaction {
            // 收藏表和会话没有外键，要单独删
            favoriteDAO.deleteNodeFavoritesOfConversation(conversationId)
            // message_node 会通过 CASCADE 自动删除
            conversationDAO.delete(
                conversationToConversationEntity(conversation)
            )
        }
        filesManager.deleteChatFiles(fullConversation.files)
    }

    /** 删除这些节点的收藏，节点从会话里移除后调用 */
    suspend fun deleteNodeFavorites(conversationId: Uuid, nodeIds: Collection<Uuid>) {
        nodeIds
            .map { NodeFavoriteAdapter.buildRefKey(conversationId.toString(), it.toString()) }
            .chunked(500)
            .forEach { favoriteDAO.deleteByRefKeys(it) }
    }

    suspend fun searchMessages(
        keyword: String,
        sort: MessageSearchSort = MessageSearchSort.RELEVANCE,
        assistantId: Uuid? = null,
        limit: Int = 50,
        offset: Int = 0,
    ) = messageFtsManager.search(
        keyword = keyword,
        sort = sort,
        assistantIds = assistantId?.let { listOf(it.toString()) },
        limit = limit,
        offset = offset,
    )

    /** 只在 [assistantIds] 这些助手的对话里搜索 */
    suspend fun searchMessagesOfAssistants(keyword: String, assistantIds: Set<Uuid>) =
        messageFtsManager.search(keyword, MessageSearchSort.RELEVANCE, assistantIds.map { it.toString() })

    /** 加载某角色的全部会话及消息，供语义检索按需构建候选集。 */
    suspend fun getAllConversationsOfAssistantWithMessages(assistantId: Uuid): List<Conversation> {
        return conversationDAO.getAllOfAssistant(assistantId.toString()).map { entity ->
            val nodes = loadMessageNodes(entity.id)
            conversationEntityToConversation(entity, nodes)
        }
    }

    /** 首次升级后 FTS 表可能为空；有历史会话时后台自动补建一次索引。 */
    suspend fun ensureMessageSearchIndex(
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> },
    ): Boolean {
        if (!messageFtsManager.isEmpty()) return false
        if (conversationDAO.getAllIds().isEmpty()) return false
        rebuildAllIndexes(onProgress)
        return true
    }

    suspend fun rebuildAllIndexes(onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }) {
        messageFtsManager.deleteAll()
        val allIds = conversationDAO.getAllIds()
        val total = allIds.size
        allIds.forEachIndexed { index, id ->
            val entity = conversationDAO.getConversationById(id) ?: return@forEachIndexed
            val nodes = loadMessageNodes(entity.id)
            val conversation = conversationEntityToConversation(entity, nodes)
            messageFtsManager.indexConversation(conversation)
            onProgress(index + 1, total)
        }
    }

    private fun escapeLikePattern(keyword: String): String = buildString {
        append('%')
        keyword.forEach { ch ->
            when (ch) {
                '\\', '%', '_' -> {
                    append('\\')
                    append(ch)
                }
                else -> append(ch)
            }
        }
        append('%')
    }

    fun conversationToConversationEntity(conversation: Conversation): ConversationEntity {
        require(conversation.messageNodes.none { it.messages.any { message -> message.hasBase64Part() } })
        return ConversationEntity(
            id = conversation.id.toString(),
            title = conversation.title,
            titleManuallyEdited = conversation.titleManuallyEdited,
            nodes = "[]", // nodes 现在存储在单独的表中
            createAt = conversation.createAt.toEpochMilli(),
            updateAt = conversation.updateAt.toEpochMilli(),
            assistantId = conversation.assistantId.toString(),
            chatSuggestions = JsonInstant.encodeToString(conversation.chatSuggestions),
            isPinned = conversation.isPinned,
            customSystemPrompt = conversation.customSystemPrompt ?: "",
            modeInjectionIds = JsonInstant.encodeToString(conversation.modeInjectionIds),
            lorebookIds = JsonInstant.encodeToString(conversation.lorebookIds),
            workspaceCwd = conversation.workspaceCwd ?: "",
            folderId = conversation.folderId?.toString() ?: "",
            config = conversation.config?.let { JsonInstant.encodeToString(it) } ?: "",
        )
    }

    fun conversationEntityToConversation(
        conversationEntity: ConversationEntity,
        messageNodes: List<MessageNode>
    ): Conversation {
        return Conversation(
            id = Uuid.parse(conversationEntity.id),
            title = conversationEntity.title,
            titleManuallyEdited = conversationEntity.titleManuallyEdited,
            messageNodes = messageNodes.filter { it.messages.isNotEmpty() },
            createAt = Instant.ofEpochMilli(conversationEntity.createAt),
            updateAt = Instant.ofEpochMilli(conversationEntity.updateAt),
            assistantId = Uuid.parse(conversationEntity.assistantId),
            chatSuggestions = JsonInstant.decodeFromString(conversationEntity.chatSuggestions),
            isPinned = conversationEntity.isPinned,
            customSystemPrompt = conversationEntity.customSystemPrompt.ifEmpty { null },
            modeInjectionIds = JsonInstant.decodeFromString(conversationEntity.modeInjectionIds),
            lorebookIds = JsonInstant.decodeFromString(conversationEntity.lorebookIds),
            workspaceCwd = conversationEntity.workspaceCwd.ifEmpty { null },
            folderId = conversationEntity.folderId.ifEmpty { null }?.let { Uuid.parse(it) },
            config = conversationEntity.config.ifEmpty { null }?.let { JsonInstant.decodeFromString(it) },
        )
    }

    fun getPinnedConversations(): Flow<List<Conversation>> {
        return conversationDAO
            .getPinnedConversations()
            .map { flow ->
                flow.map { entity ->
                    conversationEntityToConversation(entity, emptyList())
                }
            }
    }

    suspend fun updatePinStatus(conversationId: Uuid, isPinned: Boolean) {
        conversationDAO.updatePinStatus(
            id = conversationId.toString(),
            isPinned = isPinned,
        )
    }

    suspend fun updateConversationAssistant(conversationId: Uuid, assistantId: Uuid) {
        conversationDAO.updateAssistantId(conversationId.toString(), assistantId.toString())
    }

    /**
     * 只更新会话持有的配置（含注入绑定和工作目录），不重写消息节点。
     */
    suspend fun updateConversationConfig(conversation: Conversation) {
        conversationDAO.updateConfig(
            id = conversation.id.toString(),
            config = conversation.config?.let { JsonInstant.encodeToString(it) } ?: "",
            modeInjectionIds = JsonInstant.encodeToString(conversation.modeInjectionIds),
            lorebookIds = JsonInstant.encodeToString(conversation.lorebookIds),
            workspaceCwd = conversation.workspaceCwd ?: "",
        )
    }

    suspend fun updateTitle(conversationId: Uuid, title: String, manuallyEdited: Boolean? = null) {
        val current = conversationDAO.getConversationById(conversationId.toString())
        conversationDAO.updateTitle(
            conversationId.toString(),
            title,
            manuallyEdited ?: current?.titleManuallyEdited ?: true,
        )
    }

    suspend fun updateCustomSystemPrompt(conversationId: Uuid, customSystemPrompt: String?) {
        conversationDAO.updateCustomSystemPrompt(conversationId.toString(), customSystemPrompt ?: "")
    }

    suspend fun updateChatSuggestions(conversationId: Uuid, chatSuggestions: List<String>) {
        conversationDAO.updateChatSuggestions(
            id = conversationId.toString(),
            chatSuggestions = JsonInstant.encodeToString(chatSuggestions),
        )
    }

    /**
     * 单列更新会话的文件夹归属，folderId 为 null 表示移出文件夹（未归类）。
     */
    suspend fun updateConversationFolderId(conversationId: Uuid, folderId: Uuid?) {
        conversationDAO.updateFolderId(
            id = conversationId.toString(),
            folderId = folderId?.toString() ?: ""
        )
    }

    private fun conversationSummaryToConversation(entity: LightConversationEntity): Conversation {
        return Conversation(
            id = Uuid.parse(entity.id),
            assistantId = Uuid.parse(entity.assistantId),
            title = entity.title,
            isPinned = entity.isPinned,
            createAt = Instant.ofEpochMilli(entity.createAt),
            updateAt = Instant.ofEpochMilli(entity.updateAt),
            messageNodes = emptyList(),
            folderId = entity.folderId.ifEmpty { null }?.let { Uuid.parse(it) },
        )
    }

    private suspend fun loadMessageNodes(conversationId: String): List<MessageNode> = withContext(Dispatchers.IO) {
        var favoriteCount = 0L
        val favoriteNodeIds = timedHistoryPerf(
            name = "history.repository.load_message_nodes_favorites",
            fields = { mapOf("favorites" to favoriteCount) },
        ) {
            favoriteDAO
                .getFavoriteNodeIdsOfConversation(conversationId)
                .mapNotNull { runCatching { Uuid.parse(it) }.getOrNull() }
                .toSet()
                .also { favoriteCount = it.size.toLong() }
        }

        var totalNodes = 0L
        var totalPages = 0L
        var skippedPages = 0L
        var totalJsonChars = 0L
        timedHistoryPerf(
            name = "history.repository.load_message_nodes",
            fields = {
                mapOf(
                    "nodes" to totalNodes,
                    "pages" to totalPages,
                    "skipped_pages" to skippedPages,
                    "json_chars" to totalJsonChars,
                    "json_bytes_upper" to totalJsonChars * 2,
                    "favorite_ids" to favoriteNodeIds.size.toLong(),
                )
            },
        ) {
            database.withTransaction {
                val nodes = mutableListOf<MessageNode>()
                var offset = 0
                // null 时按 offset 读取第一页/异常回溯页，之后用 (conversation_id, node_index) 复合索引做 keyset 续读。
                var cursorNodeIndex: Int? = null
                var pageIndex = 0
                val pageSize = 64
                while (true) {
                    val queryOffset = offset
                    val queryAfterNodeIndex = cursorNodeIndex
                    var pageRows = 0L
                    var pageChars = 0L
                    val page = timedHistoryPerf(
                        name = "history.repository.load_message_nodes_page_query",
                        fields = {
                            mapOf(
                                "page" to pageIndex.toLong(),
                                "offset" to queryOffset.toLong(),
                                "limit" to pageSize.toLong(),
                                "rows" to pageRows,
                                "json_bytes_upper" to pageChars * 2,
                                "keyset" to if (queryAfterNodeIndex != null) 1L else 0L,
                            )
                        },
                    ) {
                        try {
                            val result = if (queryAfterNodeIndex == null) {
                                messageNodeDAO.getNodesOfConversationPaged(conversationId, pageSize, offset)
                            } else {
                                messageNodeDAO.getNodesOfConversationAfter(
                                    conversationId,
                                    queryAfterNodeIndex,
                                    pageSize,
                                )
                            }
                            pageRows = result.size.toLong()
                            pageChars = result.sumOf { it.messages.length.toLong() }
                            result
                        } catch (e: SQLiteBlobTooBigException) {
                            e.printStackTrace()
                            offset += pageSize
                            cursorNodeIndex = null
                            pageRows = -1L
                            emptyList()
                        } catch (e: CancellationException) {
                            // CancellationException 是 IllegalStateException 的子类，必须先重新抛出，否则取消后会在事务内无限循环
                            throw e
                        } catch (e: IllegalStateException) {
                            e.printStackTrace()
                            offset += pageSize
                            cursorNodeIndex = null
                            pageRows = -1L
                            emptyList()
                        }
                    }
                    if (pageRows < 0L) {
                        skippedPages++
                        pageIndex++
                        continue
                    }
                    totalPages++
                    if (page.isEmpty()) break
                    var decodedMessages = 0L
                    timedHistoryPerf(
                        name = "history.repository.load_message_nodes_page_decode",
                        fields = {
                            mapOf(
                                "page" to pageIndex.toLong(),
                                "rows" to page.size.toLong(),
                                "json_chars" to pageChars,
                                "json_bytes_upper" to pageChars * 2,
                                "messages" to decodedMessages,
                            )
                        },
                    ) {
                        page.forEach { entity ->
                            val messages = JsonInstant.decodeFromString<List<UIMessage>>(entity.messages)
                            decodedMessages += messages.size
                            val nodeId = Uuid.parse(entity.id)
                            nodes.add(
                                MessageNode(
                                    id = nodeId,
                                    messages = messages,
                                    selectIndex = entity.selectIndex,
                                    isFavorite = favoriteNodeIds.contains(nodeId)
                                )
                            )
                        }
                    }
                    totalNodes = nodes.size.toLong()
                    totalJsonChars += pageChars
                    offset += page.size
                    cursorNodeIndex = page.last().nodeIndex
                    pageIndex++
                }
                nodes
            }
        }
    }

    private suspend fun saveMessageNodes(conversationId: String, nodes: List<MessageNode>) {
        val entities = nodes.mapIndexed { index, node ->
            MessageNodeEntity(
                id = node.id.toString(),
                conversationId = conversationId,
                nodeIndex = index,
                messages = JsonInstant.encodeToString(node.messages),
                selectIndex = node.selectIndex
            )
        }
        messageNodeDAO.insertAll(entities)
    }
}

/**
 * 轻量级的会话查询结果，不包含 nodes 和 suggestions 字段
 */
data class LightConversationEntity(
    val id: String,
    val assistantId: String,
    val title: String,
    val isPinned: Boolean,
    val createAt: Long,
    val updateAt: Long,
    val folderId: String = "",
)

data class ConversationPageResult(
    val items: List<Conversation>,
    val nextOffset: Int?,
)
