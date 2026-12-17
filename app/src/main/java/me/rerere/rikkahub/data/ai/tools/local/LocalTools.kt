package me.rerere.rikkahub.data.ai.tools.local

import android.content.Context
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
import me.rerere.rikkahub.data.repository.KnowledgeRepository
import me.rerere.rikkahub.phoneuse.PhoneUseManager
import me.rerere.rikkahub.phoneuse.isFloatingChatWindowOn
import me.rerere.rikkahub.phoneuse.isPhoneUseCheckedInSystem
import me.rerere.tts.provider.TTSManager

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

    private val rpGrepContext = RpGrepContext()

    val rpGrepTool by lazy { buildRpGrepTool(rpGrepContext) }

    val rpRandomTool by lazy { buildRpRandomTool() }

    val bilibiliVideoTool by lazy {
        buildBilibiliVideoTool(bilibiliDataSource) { displayName, mimeType, text ->
            filesManager.createChatFilesByByteArrays(
                byteArrays = listOf(text.toByteArray(Charsets.UTF_8)),
                displayName = displayName,
                mimeType = mimeType,
            ).firstOrNull()?.toString()
                ?: error("无法保存字幕文件")
        }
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

    private val knowledgeRecallTester: KnowledgeRecallTester by lazy {
        KnowledgeRecallTester(
            repository = knowledgeRepository,
            resolver = KnowledgeEmbeddingResolver(
                providerManager = providerManager,
                settingsStore = settingsStore,
            ),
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
    fun knowledgeBaseTools(assistantId: String): List<Tool> = buildKnowledgeBaseTools(
        KnowledgeBaseToolScope(
            repository = knowledgeRepository,
            assistantId = assistantId,
            recall = { baseId, query, topK, threshold ->
                knowledgeRecallTester.test(baseId, query, topK, threshold)
            },
            enqueueIndex = { baseId, itemId ->
                if (itemId == null) {
                    KnowledgeIndexWorker.enqueue(context, baseId)
                } else {
                    KnowledgeIndexWorker.enqueueItem(context, baseId, itemId)
                }
            },
        )
    )

    suspend fun getTools(
        options: List<LocalToolOption>,
        userName: String = "",
        characterName: String = "",
        rpGrepResultCount: Int = 5,
        assistantId: String = "",
    ): List<Tool> {
        rpGrepContext.userName = userName.ifBlank { "用户" }
        rpGrepContext.characterName = characterName.ifBlank { "角色卡" }
        rpGrepContext.resultCount = rpGrepResultCount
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
        }
        if (options.contains(LocalToolOption.ChartDisplay)) {
            tools.add(chartDisplayTool)
        }
        // 不支持的渠道和系统版本上，之前在别处开过（比如导入的备份）也不提供
        if (options.contains(LocalToolOption.PhoneUse) && PhoneUseManager.isSupported) {
            tools.add(phoneUseTool)
        }
        if (options.contains(LocalToolOption.RpGrep)) {
            tools.add(rpGrepTool)
        }
        if (options.contains(LocalToolOption.RpRandom)) {
            tools.add(rpRandomTool)
        }
        if (options.contains(LocalToolOption.BilibiliVideo)) {
            tools.add(bilibiliVideoTool)
        }
        if (LocalToolOption.KnowledgeBase in options && assistantId.isNotBlank() &&
            knowledgeRepository.accessibleBaseIds(assistantId).isNotEmpty()
        ) {
            tools.addAll(knowledgeBaseTools(assistantId))
        }
        if (assistantId.isNotBlank()) {
            if (LocalToolOption.ThemeBuild in options) tools += buildThemeTools(settingsStore, assistantId)
            if (LocalToolOption.Drawing in options) tools += buildDrawingTool(settingsStore, providerManager, filesManager, assistantId)
        }
        return tools
    }
}
