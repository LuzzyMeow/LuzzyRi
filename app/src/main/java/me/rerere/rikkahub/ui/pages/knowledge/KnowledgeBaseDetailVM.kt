package me.rerere.rikkahub.ui.pages.knowledge

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.knowledge.KnowledgeIndexWorker
import me.rerere.rikkahub.data.repository.KnowledgeRepository

/**
 * 库详情页的数据源：库本身 + 当前目录下的条目 + 索引运行状态。
 *
 * 目录下钻只换 `itemsFlow(baseId, parentId)` 的 `parentId`，不把整库条目读进内存
 * （`docs/knowledge-base-design.md` §3.2 的分层设计）。
 *
 * 与 [KnowledgeBaseListVM] 一样不继承 `ViewModel`：Koin 的 `viewModelModule` 不在本任务
 * 允许修改的文件内，改由页面用 `remember` + `rememberCoroutineScope` 持有。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KnowledgeBaseDetailVM(
    private val baseId: String,
    private val repository: KnowledgeRepository,
    private val context: Context,
    private val scope: CoroutineScope,
) {
    /** `KnowledgeIndexWorker.enqueue` 需要 `Context`；只留 application context，不持有 Activity。 */
    private val appContext: Context = context.applicationContext

    /** 目录栈：空表示库根。UI 用 [pushKnowledgeDirectory] / [popKnowledgeDirectory] 改它。 */
    private val directoryStack = MutableStateFlow<List<KnowledgeDirRef>>(emptyList())
    val stack: StateFlow<List<KnowledgeDirRef>> = directoryStack

    /** 批量选择。切换目录时清空（旧目录的选中项在新目录里没有意义）。 */
    private val selection = MutableStateFlow<Set<String>>(emptySet())
    val selected: StateFlow<Set<String>> = selection

    val base: StateFlow<KnowledgeBaseEntity?> = repository.basesFlow()
        .map { bases -> bases.firstOrNull { it.id == baseId } }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** 当前目录下的条目（目录在前、其余按 `sortOrder` 与创建时间）。 */
    val items: StateFlow<List<KnowledgeItemEntity>> = directoryStack
        .flatMapLatest { stack -> repository.itemsFlow(baseId, knowledgeCurrentParentId(stack)) }
        .map { list -> list.sortedWith(KNOWLEDGE_ITEM_ORDER) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * 索引运行状态。`getActiveIndexRun` 是挂起查询、没有 Flow，因此随条目变化重读一次：
     * Worker 每处理完一个条目都会写 `knowledge_index_run`，条目 Flow 变化即等于进度变化。
     */
    val run: StateFlow<KnowledgeIndexRunEntity?> = items
        .map { repository.getActiveIndexRun(baseId) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * 最近一次索引运行（不论是否已结束）。
     *
     * [run] 只认 `finished_at IS NULL` 的活动任务，失败时 Worker 的 `abort()` 会立刻把 run 标成已结束，
     * 于是详情页什么都显示不出来。失败原因要读这条最近记录，它同样随 [items] 变化重读，
     * 不额外轮询（`listIndexRuns` 已按 `started_at DESC` 排序，取首条即可）。
     */
    val lastRun: StateFlow<KnowledgeIndexRunEntity?> = items
        .map { repository.listIndexRuns(baseId).firstOrNull() }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** [run] 与 [lastRun] 一起进 [state]：`combine` 只有 5 个带类型的重载，这里先收成一对。 */
    private val indexRuns: Flow<Pair<KnowledgeIndexRunEntity?, KnowledgeIndexRunEntity?>> =
        combine(run, lastRun) { active, last -> active to last }

    /** 目录栈 + 条目 + 选中项 + 进度的合并快照，UI 一次订阅即可。 */
    val state: StateFlow<KnowledgeDetailState> = combine(
        base,
        items,
        directoryStack,
        selection,
        indexRuns,
    ) { base, items, stack, selected, runs ->
        KnowledgeDetailState(
            base = base,
            items = items,
            stack = stack,
            selection = selected,
            // 库状态一旦离开 indexing，旧 run 快照不得再显示为「仍在跑」（见 knowledgeVisibleIndexRun 注释）。
            run = knowledgeVisibleIndexRun(base, runs.first),
            lastRun = runs.second,
        )
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), KnowledgeDetailState())

    fun enterDirectory(item: KnowledgeItemEntity) {
        if (!knowledgeItemIsDirectory(item.type)) return
        directoryStack.value = pushKnowledgeDirectory(
            directoryStack.value,
            KnowledgeDirRef(id = item.id, name = item.title),
        )
        selection.value = emptySet()
    }

    /** 面包屑回退：`index` 为 0 表示回到库根。 */
    fun navigateToBreadcrumb(index: Int) {
        val stack = directoryStack.value
        directoryStack.value = if (index <= 0) emptyList() else stack.subList(0, minOf(index, stack.size))
        selection.value = emptySet()
    }

    fun back() {
        directoryStack.value = popKnowledgeDirectory(directoryStack.value)
        selection.value = emptySet()
    }

    fun toggleSelection(itemId: String) {
        val current = selection.value
        selection.value = if (itemId in current) current - itemId else current + itemId
    }

    fun clearSelection() {
        selection.value = emptySet()
    }

    fun deleteItem(item: KnowledgeItemEntity) {
        scope.launch {
            repository.deleteItem(item.id)
            selection.value = selection.value - item.id
        }
    }

    fun deleteSelected() {
        val ids = selection.value.toList()
        if (ids.isEmpty()) return
        scope.launch {
            repository.deleteItems(ids)
            selection.value = emptySet()
        }
    }

    /** 重试单个条目：把它退回 `idle` 再入队整库索引（Worker 只做未完成的条目）。 */
    fun retryItem(item: KnowledgeItemEntity) {
        scope.launch {
            repository.updateItem(
                item.copy(
                    status = KnowledgeItemEntity.STATUS_IDLE,
                    errorCode = null,
                    errorMessage = null,
                )
            )
            KnowledgeIndexWorker.enqueue(appContext, baseId)
        }
    }

    fun rebuildIndex() {
        scope.launch { KnowledgeIndexWorker.enqueue(appContext, baseId) }
    }

    /** 取消该库正在跑的索引任务（§4.1 的「取消」按钮）。 */
    fun cancelIndex() {
        androidx.work.WorkManager.getInstance(appContext)
            .cancelUniqueWork(KnowledgeIndexWorker.uniqueWorkName(baseId))
    }
}

data class KnowledgeDetailState(
    val base: KnowledgeBaseEntity? = null,
    val items: List<KnowledgeItemEntity> = emptyList(),
    val stack: List<KnowledgeDirRef> = emptyList(),
    val selection: Set<String> = emptySet(),
    val run: KnowledgeIndexRunEntity? = null,
    /** 最近一次运行（含已结束的）。库状态为 `failed` 时用它取失败原因。 */
    val lastRun: KnowledgeIndexRunEntity? = null,
) {
    val isRoot: Boolean get() = stack.isEmpty()
    val hasSelection: Boolean get() = selection.isNotEmpty()
}

/**
 * 条目排序：目录在前（方便进下一层），其余按 `sortOrder`，再按创建时间（旧的在先），
 * 最后用 id 兜底保证稳定（`LazyColumn` 的 key 复用依赖顺序稳定）。
 */
val KNOWLEDGE_ITEM_ORDER: Comparator<KnowledgeItemEntity> =
    compareBy<KnowledgeItemEntity> { if (knowledgeItemIsDirectory(it.type)) 0 else 1 }
        .thenBy { it.sortOrder }
        .thenBy { it.createdAt }
        .thenBy { it.id }
