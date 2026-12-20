package me.rerere.rikkahub.data.ai.tools.local

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.work.WorkManager
import kotlinx.coroutines.flow.first
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.ProviderManager
import me.rerere.rikkahub.data.bilibili.BilibiliDataSource
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.event.AppEventBus
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.knowledge.KnowledgeEmbeddingResolver
import me.rerere.rikkahub.data.knowledge.KnowledgeIndexWorker
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallTester
import me.rerere.rikkahub.data.knowledge.extensionOf
import me.rerere.rikkahub.data.knowledge.knowledgeImageMime
import me.rerere.rikkahub.data.repository.KnowledgeRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.phoneuse.PhoneUseManager
import me.rerere.rikkahub.phoneuse.isFloatingChatWindowOn
import me.rerere.rikkahub.phoneuse.isPhoneUseCheckedInSystem
import me.rerere.tts.provider.TTSManager
import java.io.File

class LocalTools(
    private val context: Context,
    private val eventBus: AppEventBus,
    private val ttsManager: TTSManager,
    private val settingsStore: SettingsStore,
    private val phoneUseManager: PhoneUseManager,
    private val filesManager: FilesManager,
    private val bilibiliDataSource: BilibiliDataSource,
    private val database: AppDatabase,
    private val providerManager: ProviderManager,
) {
    val javascriptTool by lazy { buildJavascriptTool() }

    val timeTool by lazy { buildTimeInfoTool() }

    val clipboardTool by lazy { buildClipboardTool(context) }

    val ttsTool by lazy { buildTextToSpeechTool(eventBus, ttsManager, settingsStore) }

    val askUserTool by lazy { buildAskUserTool() }

    val screenTimeTool by lazy { buildScreenTimeTool(context, eventBus) }

    val calendarQueryTool by lazy { buildCalendarQueryTool(context) }

    val calendarCreateTool by lazy { buildCalendarCreateTool(context) }

    val calendarDeleteTool by lazy { buildCalendarDeleteTool(context) }

    val calendarRestoreTool by lazy { buildCalendarRestoreTool(context) }

    val locationTool by lazy { buildLocationTool(context) }

    val chartDisplayTool by lazy { buildChartDisplayTool() }

    val phoneUseTool by lazy {
        buildPhoneUseTool(
            ownPackageName = context.packageName,
            manager = phoneUseManager,
            isFloatingWindowOn = { isFloatingChatWindowOn(context, settingsStore.settingsFlow.value) },
            isCheckedInSystem = { isPhoneUseCheckedInSystem(context) },
            saveScreenshot = { bytes ->
                filesManager.createChatFilesByByteArrays(
                    byteArrays = listOf(bytes),
                    displayName = "screenshot.jpg",
                    mimeType = "image/jpeg",
                ).first().toString()
            },
        )
    }

    val rpRandomTool by lazy { buildRpRandomTool() }

    val bilibiliTools by lazy {
        buildBilibiliTools(
            dataSource = bilibiliDataSource,
            saveSubtitleFile = { displayName, mimeType, text ->
                filesManager.createChatFilesByByteArrays(
                    byteArrays = listOf(text.toByteArray(Charsets.UTF_8)),
                    displayName = displayName,
                    mimeType = mimeType,
                ).firstOrNull()?.toString()
                    ?: error("无法保存字幕文件")
            },
            saveImage = { displayName, mimeType, bytes ->
                filesManager.createChatFilesByByteArrays(
                    byteArrays = listOf(bytes),
                    displayName = displayName,
                    mimeType = mimeType,
                ).firstOrNull()?.toString()
            },
        )
    }

    /**
     * 知识库数据层装配。
     *
     * 知识库的 DAO / Repository / 召回器没有注册进 Koin（`KnowledgeUiDeps` 里也是同样的 `remember` 装配），
     * 所以这里照同样的方式用已有的 `AppDatabase` + `ProviderManager` 拼出来并 `by lazy` 住。
     * 这是纯装配，不含业务逻辑；等 `di/` 放开后把这段换成注入即可。
     */
    private val knowledgeRepository: KnowledgeRepository by lazy {
        KnowledgeRepository(
            filesRoot = context.applicationContext.filesDir,
            groupDao = database.knowledgeBaseGroupDao(),
            baseDao = database.knowledgeBaseDao(),
            bindingDao = database.knowledgeBaseAssistantDao(),
            itemDao = database.knowledgeItemDao(),
            noteDao = database.knowledgeNoteDao(),
            urlSnapshotDao = database.knowledgeUrlSnapshotDao(),
            chunkDao = database.knowledgeChunkDao(),
            embeddingDao = database.knowledgeEmbeddingDao(),
            indexRunDao = database.knowledgeIndexRunDao(),
        )
    }

    private val knowledgeEmbeddingResolver: KnowledgeEmbeddingResolver by lazy {
        KnowledgeEmbeddingResolver(
            providerManager = providerManager,
            settingsStore = settingsStore,
        )
    }

    private val knowledgeRecallTester: KnowledgeRecallTester by lazy {
        KnowledgeRecallTester(
            repository = knowledgeRepository,
            resolver = knowledgeEmbeddingResolver,
            embeddingDao = database.knowledgeEmbeddingDao(),
            itemDao = database.knowledgeItemDao(),
        )
    }

    /**
     * 知识库工具。作用域在构造时按 `assistantId` 固定，工具本身没有任何换库参数。
     *
     * 每次 `getTools()` 都新建一份：`ChatToolFactory` 一次生成只建一次工具集，
     * 重建成本可以忽略，换来的是「用户刚在设置里解绑，下一次生成就失效」。
     */
    fun knowledgeBaseTools(
        assistantId: String,
        workspaceRepository: WorkspaceRepository? = null,
        preferredWorkspaceId: String? = null,
    ): List<Tool> = worldbookKnowledgeTools(
        assistantId = assistantId,
        workspaceRepository = workspaceRepository,
        preferredWorkspaceId = preferredWorkspaceId,
    )

    fun worldbookKnowledgeTools(
        assistantId: String,
        workspaceRepository: WorkspaceRepository? = null,
        preferredWorkspaceId: String? = null,
    ): List<Tool> = buildWorldbookKnowledgeTools(
        KnowledgeBaseToolScope(
            repository = knowledgeRepository,
            assistantId = assistantId,
            accessibleBaseIdsProvider = {
                val settings = settingsStore.awaitLoaded()
                val assistant = settings.assistants.firstOrNull { it.id.toString() == assistantId }
                val lorebookIds = assistant?.lorebookIds
                if (lorebookIds == null) {
                    knowledgeRepository.accessibleBaseIds(assistantId)
                } else {
                    val boundBooks = settings.lorebooks.filter { it.id in lorebookIds }
                    boundBooks.forEach { book ->
                        val baseId = book.id.toString()
                        val existing = knowledgeRepository.getBase(baseId)
                        if (existing == null) {
                            knowledgeRepository.ensureBaseForLorebook(
                                baseId = baseId,
                                name = book.name,
                                topK = book.knowledgeTopK,
                                threshold = book.knowledgeThreshold,
                            )
                        }
                        // 若库尚未绑定模型，先按世界书默认规则同步；已有绑定交给召回时检测并触发重建。
                        if (knowledgeRepository.getBase(baseId)?.embeddingModelId == null) {
                            knowledgeEmbeddingResolver.resolveForWorldbook(book, assistant).resolved?.let { resolved ->
                                knowledgeRepository.syncWorldbookEmbeddingBinding(
                                    baseId,
                                    resolved.modelId,
                                    resolved.providerId,
                                )
                            }
                        }
                    }
                    boundBooks.mapTo(mutableSetOf()) { it.id.toString() }
                }
            },
            updateWorldbookBinding = { baseId, bound ->
                val settings = settingsStore.awaitLoaded()
                val book = settings.lorebooks.firstOrNull { it.id.toString() == baseId }
                if (book == null) {
                    false
                } else {
                    settingsStore.update { latest ->
                        latest.copy(
                            assistants = latest.assistants.map { current ->
                                if (current.id.toString() == assistantId) {
                                    current.copy(
                                        lorebookIds = if (bound) {
                                            current.lorebookIds + book.id
                                        } else {
                                            current.lorebookIds - book.id
                                        }
                                    )
                                } else {
                                    current
                                }
                            }
                        )
                    }
                    true
                }
            },
            recall = { baseId, query, topK, threshold ->
                val settings = settingsStore.awaitLoaded()
                val assistant = settings.assistants.firstOrNull { it.id.toString() == assistantId }
                val book = settings.lorebooks.firstOrNull { it.id.toString() == baseId }
                if (book != null) {
                    knowledgeRecallTester.testForWorldbook(
                        book = book,
                        assistant = assistant,
                        query = query,
                        topK = topK,
                        threshold = threshold,
                        onModelChanged = { resolved ->
                            KnowledgeIndexWorker.enqueue(context, baseId, resolved)
                        },
                    )
                } else {
                    knowledgeRecallTester.test(baseId, query, topK, threshold)
                }
            },
            enqueueIndex = { baseId, itemId ->
                val settings = settingsStore.awaitLoaded()
                val assistant = settings.assistants.firstOrNull { it.id.toString() == assistantId }
                val book = settings.lorebooks.firstOrNull { it.id.toString() == baseId }
                if (book != null) {
                    val resolved = knowledgeEmbeddingResolver.resolveForWorldbook(book, assistant).resolved
                    if (resolved != null) {
                        val existing = knowledgeRepository.getBase(baseId)
                        val needsFullRebuild = existing == null ||
                            existing.embeddingModelId != resolved.modelId ||
                            existing.dimensions <= 0
                        knowledgeRepository.syncWorldbookEmbeddingBinding(
                            baseId,
                            resolved.modelId,
                            resolved.providerId,
                        )
                        if (needsFullRebuild || itemId == null) {
                            KnowledgeIndexWorker.enqueue(context, baseId, resolved)
                        } else {
                            KnowledgeIndexWorker.enqueueItem(context, baseId, itemId, resolved)
                        }
                    }
                } else if (itemId == null) {
                    KnowledgeIndexWorker.enqueue(context, baseId)
                } else {
                    KnowledgeIndexWorker.enqueueItem(context, baseId, itemId)
                }
            },
            diagnoseRecall = { baseId ->
                val settings = settingsStore.awaitLoaded()
                val assistant = settings.assistants.firstOrNull { it.id.toString() == assistantId }
                val book = settings.lorebooks.firstOrNull { it.id.toString() == baseId }
                if (book != null) {
                    knowledgeRecallTester.diagnoseForWorldbook(book, assistant)
                } else {
                    knowledgeRecallTester.diagnose(baseId)
                }
            },
            importFileResolver = { path ->
                resolveKnowledgeImportSource(
                    path = path,
                    workspaceRepository = workspaceRepository,
                    preferredWorkspaceId = preferredWorkspaceId,
                )
            },
            queryWorkState = { baseId -> queryKnowledgeWorkState(baseId) },
        )
    )

    /** 世界书被工具删除时同步清理对应知识内容与私有文件，避免重启迁移再创建孤儿世界书。 */
    suspend fun deleteWorldbookKnowledge(lorebookId: String) {
        knowledgeRepository.deleteBaseForLorebook(lorebookId)
    }

    private suspend fun queryKnowledgeWorkState(baseId: String): String? {
        val infos = runCatching {
            WorkManager.getInstance(context)
                .getWorkInfosForUniqueWorkFlow(KnowledgeIndexWorker.uniqueWorkName(baseId))
                .first()
        }.getOrNull().orEmpty()
        return when {
            infos.any { it.state == androidx.work.WorkInfo.State.RUNNING } ->
                androidx.work.WorkInfo.State.RUNNING.name
            infos.any { it.state == androidx.work.WorkInfo.State.ENQUEUED } ->
                androidx.work.WorkInfo.State.ENQUEUED.name
            infos.any { it.state == androidx.work.WorkInfo.State.BLOCKED } ->
                androidx.work.WorkInfo.State.BLOCKED.name
            else -> infos.lastOrNull()?.state?.name
        }
    }

    private suspend fun resolveKnowledgeImportSource(
        path: String,
        workspaceRepository: WorkspaceRepository?,
        preferredWorkspaceId: String?,
    ): KnowledgeImportSource? {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("content://")) {
            val copy = filesManager.createChatFileCopies(listOf(trimmed.toUri())).firstOrNull() ?: return null
            val file = copy.uri.path?.let(::File)?.takeIf { it.isFile } ?: return null
            return KnowledgeImportSource(
                file = file,
                displayName = copy.fileName,
                mime = copy.mimeType,
                sourceUri = trimmed,
            )
        }
        if (trimmed.startsWith("file://")) {
            val file = runCatching { Uri.parse(trimmed).path?.let(::File) }.getOrNull()
            if (file != null && file.isFile) {
                return KnowledgeImportSource(
                    file = file,
                    displayName = file.name,
                    mime = guessKnowledgeMime(file.name),
                    sourceUri = trimmed,
                )
            }
        }
        val direct = runCatching { File(trimmed) }.getOrNull()
        if (direct != null && direct.isAbsolute && direct.isFile) {
            return KnowledgeImportSource(
                file = direct,
                displayName = direct.name,
                mime = guessKnowledgeMime(direct.name),
                sourceUri = trimmed,
            )
        }
        val uploadName = trimmed.substringAfterLast('/').substringAfterLast('\\')
        val uploadFile = File(filesManager.uploadDirectory(), uploadName)
        if (uploadFile.isFile) {
            return KnowledgeImportSource(
                file = uploadFile,
                displayName = uploadName,
                mime = guessKnowledgeMime(uploadName),
                sourceUri = uploadFile.toUri().toString(),
            )
        }
        if (workspaceRepository != null) {
            val absolute = if (trimmed.startsWith("/")) trimmed else "/workspace/${trimmed.trimStart('/')}"
            val workspaceIds = buildList {
                preferredWorkspaceId?.takeIf { it.isNotBlank() }?.let { add(it) }
                runCatching { workspaceRepository.listFlow().first().map { it.id } }.getOrDefault(emptyList())
                    .forEach { if (it !in this) add(it) }
            }
            for (workspaceId in workspaceIds) {
                val file = runCatching {
                    workspaceRepository.resolveAbsoluteFile(workspaceId, absolute)
                }.getOrNull()
                if (file != null && file.isFile) {
                    return KnowledgeImportSource(
                        file = file,
                        displayName = file.name,
                        mime = guessKnowledgeMime(file.name),
                        sourceUri = absolute,
                    )
                }
            }
        }
        return null
    }

    private fun guessKnowledgeMime(fileName: String): String =
        knowledgeImageMime(fileName) ?: when (extensionOf(fileName)) {
            "txt", "text" -> "text/plain"
            "md", "markdown" -> "text/markdown"
            "csv", "tsv" -> "text/csv"
            "pdf" -> "application/pdf"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "epub" -> "application/epub+zip"
            else -> "application/octet-stream"
        }

    suspend fun getTools(
        options: List<LocalToolOption>,
        userName: String = "",
        characterName: String = "",
        rpGrepResultCount: Int = 5,
        assistantId: String = "",
        workspaceRepository: WorkspaceRepository? = null,
        preferredWorkspaceId: String? = null,
        conversationId: String = "",
        conversationImages: suspend () -> List<String> = { emptyList() },
        conversationReferencedImages: suspend () -> Set<String> = { emptySet() },
    ): List<Tool> {
        val tools = mutableListOf<Tool>()
        if (options.contains(LocalToolOption.JavascriptEngine)) {
            tools.add(javascriptTool)
        }
        if (options.contains(LocalToolOption.TimeInfo)) {
            tools.add(timeTool)
        }
        if (options.contains(LocalToolOption.Clipboard)) {
            tools.add(clipboardTool)
        }
        if (options.contains(LocalToolOption.Tts)) {
            tools.add(ttsTool)
        }
        if (options.contains(LocalToolOption.AskUser)) {
            tools.add(askUserTool)
        }
        if (options.contains(LocalToolOption.ScreenTime)) {
            tools.add(screenTimeTool)
        }
        if (options.contains(LocalToolOption.Calendar)) {
            tools.add(calendarQueryTool)
            tools.add(calendarCreateTool)
            tools.add(calendarDeleteTool)
            tools.add(calendarRestoreTool)
        }
        if (options.contains(LocalToolOption.Location)) {
            tools.add(locationTool)
        }
        if (options.contains(LocalToolOption.ChartDisplay)) {
            tools.add(chartDisplayTool)
        }
        // 不支持的渠道和系统版本上，之前在别处开过（比如导入的备份）也不提供
        if (options.contains(LocalToolOption.PhoneUse) && PhoneUseManager.isSupported) {
            tools.add(phoneUseTool)
        }
        if (options.contains(LocalToolOption.RpGrep)) {
            tools.add(buildRpGrepTool(userName, characterName, rpGrepResultCount))
        }
        if (options.contains(LocalToolOption.RpRandom)) {
            tools.add(rpRandomTool)
        }
        if (options.contains(LocalToolOption.BilibiliVideo)) {
            tools.addAll(bilibiliTools)
        }
        val worldbookKnowledgeEnabled = LocalToolOption.Worldbook in options ||
            LocalToolOption.KnowledgeBase in options
        if (worldbookKnowledgeEnabled && assistantId.isNotBlank()) {
            tools.addAll(
                worldbookKnowledgeTools(
                    assistantId = assistantId,
                    workspaceRepository = workspaceRepository,
                    preferredWorkspaceId = preferredWorkspaceId,
                )
            )
        }
        if (assistantId.isNotBlank()) {
            if (LocalToolOption.ThemeBuild in options) tools += buildThemeTools(settingsStore, assistantId)
            if (LocalToolOption.Drawing in options) tools += buildDrawingTools(
                store = settingsStore,
                providers = providerManager,
                files = filesManager,
                ownerId = assistantId,
                conversationId = conversationId,
                conversationImages = conversationImages,
                conversationReferencedImages = conversationReferencedImages,
            )
        }
        return tools
    }
}
