package me.rerere.rikkahub.data.knowledge

import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import me.rerere.rikkahub.data.model.quantizeEmbedding
import me.rerere.common.android.Logging
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.dao.KnowledgeItemDao
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeChunkEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeEmbeddingEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.repository.KnowledgeRepository
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.uuid.Uuid

/**
 * 一次索引运行的条目选取（纯函数，便于单测）。
 *
 * 对齐 `docs/knowledge-base-design.md` §8.3 的循环体与 §9 的「单次运行条目上限」：
 * 目录条目与 `deleting` 条目一律跳过；同一代次里已经 `completed` 的条目也跳过（续跑时不重复做）。
 */
object KnowledgeIndexPlanner {

    /** §8.1 / §9：单次运行最多处理 50 个条目，剩下的靠 `Result.retry()` 续跑。 */
    const val MAX_ITEMS_PER_RUN = 50

    data class Plan(
        /** 本次要处理的条目，顺序与传入的候选列表一致。 */
        val items: List<KnowledgeItemEntity>,
        /** 还有没排进本次的候选，调用方应 `Result.retry()` 续跑。 */
        val hasMore: Boolean,
        /** 过滤后剩余的候选总数（含本次已排入的）。 */
        val remainingCandidates: Int,
    ) {
        val isEmpty: Boolean get() = items.isEmpty()
    }

    /**
     * 该条目是否参与索引。
     *
     * - 目录条目只做容器，不产生 chunk（§3.2）；
     * - `deleting` 正在被删除，不能碰。
     */
    fun isCandidate(item: KnowledgeItemEntity): Boolean =
        item.type != KnowledgeItemEntity.TYPE_DIRECTORY &&
            item.status != KnowledgeItemEntity.STATUS_DELETING

    /**
     * @param targetGeneration 本次运行的目标代次；该代次里已经 `completed` 的条目跳过。
     *   传 null 表示不做「已做过」过滤。
     */
    fun plan(
        candidates: List<KnowledgeItemEntity>,
        maxItems: Int = MAX_ITEMS_PER_RUN,
        targetGeneration: Int? = null,
    ): Plan {
        require(maxItems > 0) { "maxItems must be positive, was $maxItems" }
        val pending = candidates.filter { item ->
            isCandidate(item) && !(targetGeneration != null &&
                item.status == KnowledgeItemEntity.STATUS_COMPLETED &&
                item.indexedGeneration == targetGeneration)
        }
        val selected = pending.take(maxItems)
        return Plan(
            items = selected,
            hasMore = pending.size > selected.size,
            remainingCandidates = pending.size,
        )
    }
}

/**
 * 知识库索引 Worker（`docs/knowledge-base-design.md` §8.1–§8.3）。
 *
 * 编排：建 run（generation = base.generation + 1）→ base 标 `indexing` → 逐条目
 * 「解析 → 分段 → 嵌入」→ 全部成功后单事务提交代次。旧代次在新代次提交前一直可检索，
 * 所以重建失败不会丢掉可用索引。
 *
 * 依赖在 [doWork] 里从 Koin 取 `AppDatabase` 后自行拼装 `KnowledgeRepository`：
 * 知识库 DAO 与 Repository 目前没有注册进 DI，而本次改动不允许修改已有文件。
 */
class KnowledgeIndexWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {

    companion object {
        private const val TAG = "KnowledgeIndexWorker"

        /** §8.1：唯一队列按库唯一，不同库可并行。 */
        const val UNIQUE_WORK_PREFIX = "knowledge-index-"

        const val INPUT_BASE_ID = "base_id"
        const val INPUT_ITEM_ID = "item_id"
        private const val INPUT_MODEL_ID = "model_id"
        private const val INPUT_PROVIDER_ID = "provider_id"
        const val PROGRESS_DONE_ITEMS = "done_items"
        const val PROGRESS_TOTAL_ITEMS = "total_items"
        const val PROGRESS_PHASE = "phase"

        /** §8.1：`IOException` / 网络类错误最多重试 3 次。 */
        const val MAX_ERROR_RETRIES = 3

        /** §8.1：指数退避，初始 30 秒。 */
        const val BACKOFF_SECONDS = 30L

        const val NOTIFICATION_ID = 2005

        private const val CANCELLED_MESSAGE = "索引任务已被取消"

        /**
         * 每个 run 的连续可重试错误计数。
         *
         * 用内存而不是落库，是因为 `KnowledgeIndexRunEntity` 没有对应列，而本次改动不允许改表。
         * 进程被杀后计数归零，最坏情况只是多重试几次，不影响数据一致性。
         */
        private val errorAttempts = ConcurrentHashMap<String, Int>()

        fun uniqueWorkName(baseId: String): String = "$UNIQUE_WORK_PREFIX$baseId"

        /**
         * 入队一个知识库的索引任务。
         *
         * `APPEND_OR_REPLACE` + 按库唯一名：同一库的重复请求排队执行，不同库互不影响。
         */
        fun enqueue(context: Context, baseId: String, embedding: ResolvedEmbeddingModel? = null): Operation =
            enqueue(context, baseId, null, embedding)

        fun enqueueItem(
            context: Context,
            baseId: String,
            itemId: String,
            embedding: ResolvedEmbeddingModel? = null,
        ) {
            enqueue(context, baseId, itemId, embedding)
        }

        private fun enqueue(context: Context, baseId: String, itemId: String?, embedding: ResolvedEmbeddingModel? = null): Operation {
            val inputData = workDataOf(
                INPUT_BASE_ID to baseId, INPUT_ITEM_ID to itemId,
                INPUT_MODEL_ID to embedding?.modelId, INPUT_PROVIDER_ID to embedding?.providerId,
            )
            val request = OneTimeWorkRequestBuilder<KnowledgeIndexWorker>()
                .setInputData(inputData)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
                .build()
            return WorkManager.getInstance(context).enqueueUniqueWork(
                uniqueWorkName(baseId),
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                request,
            )
        }
    }

    /** 一次运行需要的依赖。 */
    private class Deps(
        val repository: KnowledgeRepository,
        val itemDao: KnowledgeItemDao,
        val resolver: KnowledgeEmbeddingResolver,
        val indexer: KnowledgeItemIndexer,
    )

    override suspend fun doWork(): Result {
        val baseId = inputData.getString(INPUT_BASE_ID) ?: run {
            Logging.log(TAG, "缺少 $INPUT_BASE_ID 参数，无法索引")
            return Result.failure()
        }
        val itemId = inputData.getString(INPUT_ITEM_ID)
        return runCatching { index(baseId, itemId) }
            .getOrElse { error ->
                if (error is CancellationException) throw error
                Logging.log(TAG, "索引 $baseId 未捕获异常：${error.message}")
                if (error.isNetworkLike() && runAttemptCount < MAX_ERROR_RETRIES) return Result.retry()
                val deps = buildDeps(get<AppDatabase>())
                val base = deps.repository.getBase(baseId) ?: return Result.success()
                val run = deps.repository.getActiveIndexRun(baseId) ?: return Result.success()
                abort(deps, base, run, "索引失败：${error.message}")
            }
    }

    private fun buildDeps(db: AppDatabase): Deps {
        val repository = KnowledgeRepository(
            applicationContext,
            db.knowledgeBaseGroupDao(),
            db.knowledgeBaseDao(),
            db.knowledgeBaseAssistantDao(),
            db.knowledgeItemDao(),
            db.knowledgeNoteDao(),
            db.knowledgeUrlSnapshotDao(),
            db.knowledgeChunkDao(),
            db.knowledgeEmbeddingDao(),
            db.knowledgeIndexRunDao(),
        )
        val resolver = KnowledgeEmbeddingResolver(
            providerManager = get(),
            settingsStore = get(),
        )
        return Deps(
            repository = repository,
            itemDao = db.knowledgeItemDao(),
            resolver = resolver,
            indexer = KnowledgeItemIndexer(
                repository = repository,
                parser = KnowledgeParser(),
                localPdfOcr = LocalPdfOcr(),
                chunker = KnowledgeChunker(),
                embedder = KnowledgeEmbedder(resolver),
                mediaEmbedder = KnowledgeMediaEmbedder { file, mime, provider, emit ->
                    val api = resolver.gemini
                    KnowledgeMediaSlices().visit(file, mime) { location, sliceMime, bytes ->
                        emit(location, api.embedMedia(provider, api.mediaPart(sliceMime, bytes)))
                    }
                },
            ),
        )
    }

    private suspend fun index(baseId: String, targetItemId: String?): Result {
        val deps = buildDeps(get<AppDatabase>())

        val base = deps.repository.getBase(baseId) ?: run {
            Logging.log(TAG, "知识库 $baseId 不存在，放弃索引")
            return Result.success()
        }
        var effectiveTargetItemId = targetItemId
        if (effectiveTargetItemId != null) {
            val target = deps.repository.getItem(effectiveTargetItemId)
            if (target?.baseId != baseId || !KnowledgeIndexPlanner.isCandidate(target)) {
                return Result.success()
            }
            // An item-only index needs an already committed generation to attach to. On a new
            // library (or a library with no vectors yet) promote to a full library index.
            if (base.generation <= 0 || base.dimensions <= 0) {
                effectiveTargetItemId = null
            }
        }

        // ---- 1. run + 代次 ----
        val activeRun = deps.repository.getActiveIndexRun(baseId)
        if (activeRun != null && activeRun.id != id.toString()) {
            abort(deps, base, activeRun, "上一项索引任务已中断")
        }
        val run = if (activeRun != null && activeRun.id == id.toString() && activeRun.generation > base.generation) {
            // 续跑：复用未结束的 run，保住已完成条目的进度。
            activeRun
        } else {
            deps.repository.discardGeneration(baseId, base.generation + 1)
            KnowledgeIndexRunEntity(
                id = id.toString(),
                baseId = baseId,
                generation = base.generation + 1,
                phase = KnowledgeIndexRunEntity.PHASE_PREPARE,
                startedAt = System.currentTimeMillis(),
            ).also { deps.repository.upsertIndexRun(it) }
        }
        if (isStopped) return cancelled(deps, base, run)

        // ---- 2. 嵌入模型与维度（§6.2） ----
        val requestedModelId = inputData.getString(INPUT_MODEL_ID)
        val resolution = if (requestedModelId == null) {
            deps.resolver.resolveForBaseDetailed(base)
        } else {
            val found = deps.resolver.findEmbeddingModel(requestedModelId, inputData.getString(INPUT_PROVIDER_ID))
            val available = deps.resolver.availableEmbeddingModels()
            EmbeddingModelResolution(
                resolved = found,
                configuredModelId = requestedModelId,
                configuredModelValid = found != null,
                usedFallback = false,
                message = if (found == null) {
                    "指定嵌入模型 $requestedModelId 不存在或不可用。Available models: " +
                        available.joinToString("; ") { "${it.modelId} (${it.label()})" }.ifBlank { "none" }
                } else null,
                available = available,
            )
        }
        val resolved = resolution.resolved ?: return abort(
            deps, base, run,
            message = resolution.message ?: "未配置可用的嵌入模型，无法建立索引",
        )
        if ((resolution.usedFallback || !resolution.configuredModelValid) && base.dimensions > 0) {
            // Vector spaces differ between embedding models; an item-only rebuild after a model
            // change/fallback must upgrade to a full library rebuild.
            effectiveTargetItemId = null
        }
        val sameBinding = base.embeddingModelId == resolved.modelId &&
            (base.embeddingProviderId == null || base.embeddingProviderId == resolved.providerId)
        if (!sameBinding && base.dimensions > 0) {
            effectiveTargetItemId = null
        }
        val dimensions = if (effectiveTargetItemId != null && sameBinding && base.dimensions > 0) base.dimensions else {
            deps.resolver.probeDimensions(resolved) ?: return abort(
                deps, base, run,
                message = "探测嵌入维度失败，无法建立索引",
            )
        }
        if (deps.repository.hasIncompatibleStagedEmbeddings(baseId, run.generation, resolved.modelId, dimensions)) {
            return abort(deps, base, run, "续跑时嵌入模型或维度已变更，请重建索引")
        }
        // 只有成功提交时才发布新模型与维度，召回在此之前始终读取旧代次。
        val indexingBase = base.copy(
            embeddingModelId = resolved.modelId,
            embeddingProviderId = resolved.providerId,
            dimensions = dimensions,
            status = KnowledgeBaseEntity.STATUS_INDEXING,
            updatedAt = System.currentTimeMillis(),
        )
        deps.repository.updateBaseStatus(baseId, KnowledgeBaseEntity.STATUS_INDEXING)

        // ---- 3. 选取条目 ----
        val candidates = deps.itemDao.listByStatus(
            baseId,
            listOf(
                KnowledgeItemEntity.STATUS_IDLE,
                KnowledgeItemEntity.STATUS_COMPLETED,
                KnowledgeItemEntity.STATUS_FAILED,
                KnowledgeItemEntity.STATUS_PARSING,
                KnowledgeItemEntity.STATUS_CHUNKING,
                KnowledgeItemEntity.STATUS_EMBEDDING,
            ),
        ).let { candidates ->
            if (effectiveTargetItemId == null) candidates else candidates.filter { it.id == effectiveTargetItemId }
        }
        val plan = KnowledgeIndexPlanner.plan(candidates, targetGeneration = run.generation)
        var current = run.copy(
            phase = KnowledgeIndexRunEntity.PHASE_PARSE,
            totalItems = maxOf(run.totalItems, run.doneItems + plan.remainingCandidates),
        )
        deps.repository.upsertIndexRun(current)
        notifyProgress(current)

        // ---- 4. 逐条目处理（§8.3 循环体） ----
        for (item in plan.items) {
            if (isStopped) return cancelled(deps, indexingBase, current)

            current = current.copy(currentItemId = item.id)
            deps.repository.upsertIndexRun(current)

            val outcome = deps.indexer.indexItem(
                base = indexingBase,
                resolved = resolved,
                generation = current.generation,
                item = item,
                expectedDimensions = dimensions,
            )
            when (outcome) {
                KnowledgeItemIndexer.Outcome.Completed ->
                    current = current.copy(doneItems = current.doneItems + 1)

                is KnowledgeItemIndexer.Outcome.Failed -> {
                    current = current.copy(failedItems = current.failedItems + 1)
                    // Per-item parse/OCR/embedding failures are recorded on the item. Keep going so
                    // one unsupported file does not block the rest of the library; if every item
                    // fails we abort below to preserve any previously committed index.
                    Logging.log(TAG, "条目 ${item.id}（${item.title}）索引失败：${outcome.code.code}")
                }

                is KnowledgeItemIndexer.Outcome.Retryable -> {
                    // IO / 网络错误：保留已完成的条目，交给框架退避重试。
                    val attempts = (errorAttempts[current.id] ?: 0) + 1
                    errorAttempts[current.id] = attempts
                    if (attempts > MAX_ERROR_RETRIES) {
                        return abort(deps, indexingBase, current, outcome.message)
                    }
                    deps.repository.upsertIndexRun(current)
                    return Result.retry()
                }
            }
            deps.repository.upsertIndexRun(current)
            notifyProgress(current)
        }

        // ---- 5. 还有剩余条目 → 续跑（§9 的 10 分钟限制对策） ----
        if (plan.hasMore) {
            current = current.copy(phase = KnowledgeIndexRunEntity.PHASE_CHUNK, currentItemId = null)
            deps.repository.upsertIndexRun(current)
            return Result.retry()
        }

        if (current.doneItems == 0 && current.failedItems > 0) {
            return abort(
                deps, indexingBase, current,
                "全部 ${current.failedItems} 个条目索引失败，请查看条目错误并修复后重试",
            )
        }

        // ---- 6. 提交代次（§8.3：单事务切换，旧代次此时才删） ----
        return runCatching {
            current = current.copy(phase = KnowledgeIndexRunEntity.PHASE_COMMIT)
            deps.repository.upsertIndexRun(current)
            val failureSummary = if (current.failedItems > 0) {
                "${current.failedItems} 个条目索引失败，可在条目列表查看原因并重试"
            } else null
            deps.repository.finishIndex(
                current.copy(
                    currentItemId = null,
                    finishedAt = System.currentTimeMillis(),
                    errorMessage = failureSummary,
                ),
                effectiveTargetItemId, resolved.modelId, resolved.providerId, dimensions,
            )
            errorAttempts.remove(current.id)
            Result.success()
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            Logging.log(TAG, "提交代次失败：${error.message}")
            abort(deps, indexingBase, current, "提交索引失败：${error.message}")
        }
    }

    /**
     * 失败 / 取消清理（§8.3）：删掉本代次的半成品，库标 `failed`，
     * **generation 保持旧值**，旧索引继续可用。
     *
     * 同时把本轮已 `completed` 的条目退回 `idle`（[KnowledgeRepository.discardGeneration]）：
     * 本轮代次没有提交，`knowledge_base.generation` 仍是旧值，下一轮算出的目标代次与本轮**同号**；
     * 若不回滚这些条目的 `indexed_generation`，[KnowledgeIndexPlanner] 会认为「该代次已做过」而永久跳过
     * 它们——它们的 chunk 已经在这里被删掉了，于是永远缺索引。
     *
     * 还要把**正在处理的那一条**从中间态（`parsing` / `chunking` / `embedding`）里救出来：
     * [KnowledgeItemIndexer] 会把条目推进到这三个状态，而它们不满足
     * [KnowledgeRepository.discardGeneration] 的 `indexed_generation == 本轮代次` 条件
     * （中间态刻意不写目标代次，见该类的注释）。不处理的话 UI 会永远显示「解析中」，
     * 直到下次启动才被 [KnowledgeIndexRecovery.markInterrupted] 兜住。这里直接复用同一段恢复逻辑。
     *
     * 库与运行记录保存失败原因。WorkManager 继续执行排在这次运行之后的重建请求。
     */
    private suspend fun abort(
        deps: Deps,
        base: KnowledgeBaseEntity,
        run: KnowledgeIndexRunEntity,
        message: String,
    ): Result {
        Logging.log(TAG, "索引 ${base.id} 中止：$message")
        // 四步各自兜异常：任何一步失败都不该让后面的状态落库被跳过，否则库会停在 `indexing`
        // （虽然启动钩子能自愈，但那要等下次启动，期间 UI 一直在转圈）。
        runCatching { deps.repository.discardGeneration(base.id, run.generation) }
            .onFailure { Logging.log(TAG, "放弃代次 ${run.generation} 失败：${it.message}") }
        runCatching { KnowledgeIndexRecovery.markInterrupted(deps.itemDao, base.id) }
            .onFailure { Logging.log(TAG, "恢复中间态条目失败：${it.message}") }
        runCatching {
            deps.repository.updateBaseStatus(base.id, KnowledgeBaseEntity.STATUS_FAILED)
        }.onFailure { Logging.log(TAG, "标记库失败状态失败：${it.message}") }
        runCatching {
            deps.repository.upsertIndexRun(
                run.copy(
                    currentItemId = null,
                    errorMessage = message.take(512),
                    finishedAt = System.currentTimeMillis(),
                )
            )
        }.onFailure { Logging.log(TAG, "结束索引任务失败：${it.message}") }
        errorAttempts.remove(run.id)
        // The run row carries the failure. Success at the scheduler level lets queued rebuilds run.
        return Result.success()
    }

    /**
     * 被取消（`isStopped`）：清掉本代次半成品后正常结束。
     *
     * WorkManager 终止协程时由下一次索引或启动恢复接管清理。
     */
    private suspend fun cancelled(
        deps: Deps,
        base: KnowledgeBaseEntity,
        run: KnowledgeIndexRunEntity,
    ): Result = abort(deps, base, run, CANCELLED_MESSAGE)

    /** §8.1：P1 用 `setForeground` 展示进度；失败只记日志，不影响索引本身。 */
    private suspend fun notifyProgress(run: KnowledgeIndexRunEntity) {
        runCatching {
            setProgress(
                workDataOf(
                    PROGRESS_DONE_ITEMS to run.doneItems,
                    PROGRESS_TOTAL_ITEMS to run.totalItems,
                    PROGRESS_PHASE to run.phase,
                )
            )
        }
        runCatching {
            // 必须显式带 dataSync 类型：两参数 ForegroundInfo 在 API 29+ 的
            // foregroundServiceType 是 none，targetSdk 34+ 会直接杀进程（Binder 线程，runCatching 抓不住）。
            setForeground(
                ForegroundInfo(
                    NOTIFICATION_ID,
                    NotificationCompat.Builder(applicationContext, KnowledgeIndexRecovery.NOTIFICATION_CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_stat_rikkahub)
                        .setContentTitle("知识库索引中")
                        .setContentText("已完成 ${run.doneItems} / ${run.totalItems}")
                        .setProgress(run.totalItems.coerceAtLeast(1), run.doneItems, false)
                        .setOngoing(true)
                        .setSilent(true)
                        .build(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            )
        }.onFailure {
            // 前台服务不可用时降级为纯数据库进度。
            Logging.log(TAG, "无法进入前台服务，索引继续但无进度通知：${it.message}")
        }
    }
}

/**
 * 单条目的索引管线：解析 → 分段 → 嵌入（`docs/knowledge-base-design.md` §5.3）。
 *
 * 从 [KnowledgeIndexWorker] 抽出：Worker 是 `CoroutineWorker`，构造需要 Android `Context` 与
 * `WorkerParameters`，条目状态序列没法在 JVM 单测里验证。这里只依赖可替换的接缝
 * （[KnowledgeRepository] + 假 DAO、[KnowledgeParser]、[KnowledgeChunker]、[KnowledgeEmbedder] + 假 requester），
 * 不含 Android 类。
 *
 * 状态推进（§5.3）：
 * ```
 * parsing → chunking → embedding → completed
 *    ↘ 读正文失败   ↘ 分段失败/空   ↘ 嵌入失败   ↘ failed
 * ```
 * 中间态**一律不写 `indexedGeneration`**：只有 `completed` 才写目标代次。否则
 * [KnowledgeIndexPlanner.plan] 的「同代次已完成即跳过」会把中途失败的条目误判成已完成，
 * 而它的 chunk 已经被删掉，于是永远缺索引（P1-B）。
 *
 * 写库次数：每条目最多 3 次额外 `updateItem`（三个中间态各一次），不做额外节流机制。
 */
internal class KnowledgeItemIndexer(
    private val repository: KnowledgeRepository,
    private val parser: KnowledgeParser,
    private val localPdfOcr: LocalPdfOcr = LocalPdfOcr(),
    private val localImageOcr: LocalImageOcr = LocalImageOcr(),
    private val chunker: KnowledgeChunker,
    private val embedder: KnowledgeEmbedder,
    private val mediaEmbedder: KnowledgeMediaEmbedder? = null,
) {

    /** 单条目的处理结果。 */
    sealed interface Outcome {
        data object Completed : Outcome

        /** 条目级失败（解析 / 嵌入），已落库，继续下一条。 */
        data class Failed(val code: KnowledgeErrorCode) : Outcome

        /** 整次运行该退避重试（IO / 网络，§8.1 唯一允许 `retry()` 的情形）。 */
        data class Retryable(val message: String) : Outcome
    }

    private sealed interface TextRead {
        data class Ok(val text: String) : TextRead

        data class Failure(val code: KnowledgeErrorCode, val message: String) : TextRead
    }

    suspend fun indexItem(
        base: KnowledgeBaseEntity,
        resolved: ResolvedEmbeddingModel,
        generation: Int,
        item: KnowledgeItemEntity,
        expectedDimensions: Int,
    ): Outcome {
        // ---- 解析：读正文（§5.3 第一步） ----
        markInProgress(item, KnowledgeItemEntity.STATUS_PARSING)
        val imageMime = knowledgeImageMime(item.title).takeIf { item.type == KnowledgeItemEntity.TYPE_FILE }
        val google = (resolved.providerSetting as? me.rerere.ai.provider.ProviderSetting.Google)
            ?.takeIf { resolved.supportsMedia() && mediaEmbedder != null }
        val mime = imageMime ?: "application/pdf".takeIf {
            item.type == KnowledgeItemEntity.TYPE_FILE && extensionOf(item.title) == "pdf"
        }
        if (google != null && mime != null) {
            return indexMedia(base, item, generation, resolved, google, mime, expectedDimensions)
        }
        val read: TextRead = if (imageMime != null) {
            val relativePath = item.relativePath
            if (relativePath == null) {
                markFailed(item, KnowledgeErrorCode.PARSE_FAILED, "条目缺少 relative_path")
                return Outcome.Failed(KnowledgeErrorCode.PARSE_FAILED)
            }
            when (val ocr = localImageOcr.recognize(repository.resolve(relativePath))) {
                is KnowledgeParseResult.Success -> TextRead.Ok(ocr.text)
                is KnowledgeParseResult.Failure -> TextRead.Failure(ocr.code, ocr.message)
            }
        } else {
            readItemText(item)
        }
        val text = when (read) {
            is TextRead.Ok -> read.text
            is TextRead.Failure -> {
                markFailed(item, read.code, read.message)
                return Outcome.Failed(read.code)
            }
        }

        // ---- 分段 ----
        markInProgress(item, KnowledgeItemEntity.STATUS_CHUNKING)
        val drafts = runCatching {
            val raw = chunker.chunk(
                text = text,
                chunkSize = base.chunkSize,
                chunkOverlap = base.chunkOverlap,
                strategy = base.chunkStrategy,
                separator = base.chunkSeparator,
            )
            // 本地嵌入模型走 llama.cpp，真正受限的是 n_ctx（默认 2048 tokens），而 chunkSize 是
            // 估算 token 预算，两者单位一致但精度不同。按 Cherry Studio 的做法在索引前再做一次
            // token 级收敛，保证单条输入不会撞 CONTEXT_OVERFLOW。
            if (resolved.isLocalLlamaCpp()) {
                LocalEmbeddingTokenLimit.refine(
                    drafts = raw,
                    sourceText = text,
                    budget = LocalEmbeddingTokenLimit.budgetFor(
                        chunkSize = base.chunkSize,
                        chunkOverlap = base.chunkOverlap,
                    ),
                )
            } else {
                raw
            }
        }.getOrElse { error ->
            markFailed(item, KnowledgeErrorCode.PARSE_FAILED, error.message.orEmpty())
            return Outcome.Failed(KnowledgeErrorCode.PARSE_FAILED)
        }
        if (drafts.isEmpty()) {
            markFailed(item, KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT, "分段后没有可索引内容")
            return Outcome.Failed(KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT)
        }

        // 只清掉该条目**本代次**的残留分块（同一代次内 (item_id, generation, ordinal) 唯一，
        // 续跑/重试时可能留下半成品）。**不能**按 item 全删：旧代次的 chunk 要一直留到
        // commitGeneration，否则重建一开始就把在用的旧索引删了。
        repository.deleteChunksByItemAndGeneration(item.id, generation)

        val chunks = drafts.map { draft ->
            KnowledgeChunkEntity(
                id = Uuid.random().toString(),
                itemId = item.id,
                baseId = item.baseId,
                ordinal = draft.ordinal,
                text = draft.text,
                tokenEstimate = draft.tokenEstimate,
                startOffset = draft.startOffset,
                endOffset = draft.endOffset,
                heading = draft.heading,
                contentHash = sha256(draft.text),
                generation = generation,
                createdAt = System.currentTimeMillis(),
            )
        }
        repository.insertChunks(chunks)

        // ---- 嵌入（§6.1：输入 = heading + "\n" + chunk.text） ----
        markInProgress(item, KnowledgeItemEntity.STATUS_EMBEDDING)
        val inputs = drafts.map { draft ->
            draft.heading?.takeIf { it.isNotBlank() }?.let { heading -> "$heading\n${draft.text}" }
                ?: draft.text
        }
        val embedded = try {
            embedder.embed(resolved, inputs, expectedDimensions)
        } catch (e: CancellationException) {
            throw e
        } catch (e: KnowledgeEmbeddingException) {
            // 维度不一致是库级问题，重试同一条也不会变好 → 条目级失败。
            // 已经写入本代次的分块没有向量，会变成孤儿：这里清掉，失败条目的 chunk_count 归零。
            repository.deleteChunksByItemAndGeneration(item.id, generation)
            markFailed(item, e.code, e.message)
            return Outcome.Failed(e.code)
        } catch (e: Exception) {
            repository.deleteChunksByItemAndGeneration(item.id, generation)
            if (e.isNetworkLike()) {
                restoreForRetry(item)
                return Outcome.Retryable(e.message ?: e::class.simpleName.orEmpty())
            }
            markFailed(item, KnowledgeErrorCode.EMBEDDING_FAILED, e.message.orEmpty())
            return Outcome.Failed(KnowledgeErrorCode.EMBEDDING_FAILED)
        }

        val byIndex = embedded.associateBy { it.chunkIndex }
        val embeddings = chunks.mapIndexedNotNull { index, chunk ->
            val vector = byIndex[index] ?: return@mapIndexedNotNull null
            KnowledgeEmbeddingEntity(
                chunkId = chunk.id,
                modelId = resolved.modelId,
                dimensions = vector.dimensions,
                vectorQ = vector.vectorQ,
                scale = vector.scale,
                contentHash = chunk.contentHash,
                updatedAt = System.currentTimeMillis(),
            )
        }
        repository.insertEmbeddings(embeddings)

        // ---- 完成：**只有这里**写目标代次 ----
        repository.updateItem(
            item.copy(
                status = KnowledgeItemEntity.STATUS_COMPLETED,
                errorCode = null,
                errorMessage = null,
                chunkCount = chunks.size,
                indexedGeneration = generation,
            )
        )
        return Outcome.Completed
    }

    private suspend fun indexMedia(
        base: KnowledgeBaseEntity,
        item: KnowledgeItemEntity,
        generation: Int,
        resolved: ResolvedEmbeddingModel,
        provider: me.rerere.ai.provider.ProviderSetting.Google,
        mime: String,
        expectedDimensions: Int,
    ): Outcome {
        markInProgress(item, KnowledgeItemEntity.STATUS_CHUNKING)
        repository.deleteChunksByItemAndGeneration(item.id, generation)
        markInProgress(item, KnowledgeItemEntity.STATUS_EMBEDDING)
        var ordinal = 0
        suspend fun stage(text: String, heading: String?, vector: KnowledgeEmbedder.Embedded) {
            val now = System.currentTimeMillis()
            val chunk = KnowledgeChunkEntity(
                id = Uuid.random().toString(), itemId = item.id, baseId = item.baseId,
                ordinal = ordinal, text = text, tokenEstimate = KnowledgeTokenizer.estimateTokens(text),
                startOffset = 0, endOffset = 0, heading = heading,
                contentHash = sha256(text), generation = generation, createdAt = now,
            )
            repository.insertChunks(listOf(chunk))
            repository.insertEmbeddings(listOf(KnowledgeEmbeddingEntity(
                chunkId = chunk.id, modelId = resolved.modelId, dimensions = vector.dimensions,
                vectorQ = vector.vectorQ, scale = vector.scale, contentHash = chunk.contentHash, updatedAt = now,
            )))
            ordinal++
        }
        return try {
            val file = repository.resolve(requireNotNull(item.relativePath) { "媒体文件路径缺失" })
            checkNotNull(mediaEmbedder).embed(file, mime, provider) { location, vector ->
                if (expectedDimensions > 0 && vector.size != expectedDimensions) throw KnowledgeEmbeddingException(
                    KnowledgeErrorCode.EMBEDDING_DIMENSION_MISMATCH, "媒体分片向量的维度与知识库不一致",
                )
                val packed = quantizeEmbedding(vector) ?: throw KnowledgeEmbeddingException(
                    KnowledgeErrorCode.EMBEDDING_FAILED, "媒体分片向量无效",
                )
                stage(listOfNotNull(item.title, location).joinToString(" · "), location,
                    KnowledgeEmbedder.Embedded(0, packed.first, packed.second, packed.third))
            }
            check(ordinal > 0) { "没有可索引的媒体分片" }
            if (mime == "application/pdf") {
                val parsed = parser.parse(file, item.title)
                if (parsed is KnowledgeParseResult.Success) {
                    val drafts = chunker.chunk(parsed.text, base.chunkSize, base.chunkOverlap, base.chunkStrategy, base.chunkSeparator)
                    val inputs = drafts.map { draft -> listOfNotNull(draft.heading, draft.text).joinToString("\n") }
                    val vectors = embedder.embed(resolved, inputs, expectedDimensions)
                    for (vector in vectors) {
                        val draft = drafts[vector.chunkIndex]
                        stage(draft.text, draft.heading, vector)
                    }
                }
            }
            repository.updateItem(item.copy(
                status = KnowledgeItemEntity.STATUS_COMPLETED, errorCode = null, errorMessage = null,
                chunkCount = ordinal, indexedGeneration = generation,
            ))
            Outcome.Completed
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            repository.deleteChunksByItemAndGeneration(item.id, generation)
            if (error.isNetworkLike()) {
                restoreForRetry(item)
                Outcome.Retryable(error.message.orEmpty())
            } else {
                val code = (error as? KnowledgeEmbeddingException)?.code ?: KnowledgeErrorCode.EMBEDDING_FAILED
                markFailed(item, code, error.message.orEmpty())
                Outcome.Failed(code)
            }
        }
    }

    /**
     * 把条目推进到某个中间态并落库（§5.3 的 `parsing` / `chunking` / `embedding`）。
     *
     * 只改 `status` 与错误字段：`chunkCount` / `indexedGeneration` 保持原值——旧代次的分块
     * 在提交前仍然在用，把代次提前写成目标值会让 [KnowledgeIndexPlanner] 误判该条目已完成。
     *
     * 同时清掉上一条错误：重试或重建时，行内副标题不该继续显示旧的失败原因。
     */
    private suspend fun markInProgress(item: KnowledgeItemEntity, status: String) {
        repository.updateItem(
            item.copy(
                status = status,
                errorCode = null,
                errorMessage = null,
            )
        )
    }

    private suspend fun markFailed(
        item: KnowledgeItemEntity,
        code: KnowledgeErrorCode,
        message: String,
    ) {
        repository.updateItem(
            item.copy(
                status = KnowledgeItemEntity.STATUS_FAILED,
                errorCode = code.code,
                errorMessage = message.take(512),
            )
        )
    }

    /**
     * 整轮要退避重试（IO / 网络）：把条目状态回滚成进本轮之前的样子。
     *
     * 不回滚的话条目会停在 `embedding`，UI 一直显示「向量化中」；一旦重试次数耗尽走到
     * [KnowledgeIndexWorker.abort]，那条目就永久停在中间态（`abort` 只回滚
     * `indexedGeneration == 本轮代次` 的条目，中间态不在其中）。
     *
     * 原本就停在中间态（上次进程被杀留下的）时退回 `idle`，交给本轮重做；其余状态
     * （`idle` / `completed` / `failed`）原样恢复，`completed` 指向旧代次的引用因此保住。
     *
     * 备注：当前 [KnowledgeEmbedder] 会把 requester 的所有异常包装成
     * [KnowledgeEmbeddingException]，所以 `isNetworkLike()` 很难在这条分支命中。保留回滚是
     * 因为 §8.1 要求网络错误可重试，嵌入层一旦改为透传 cause 就立刻需要这段清理。
     */
    private suspend fun restoreForRetry(item: KnowledgeItemEntity) {
        val restored = if (item.status in KnowledgeIndexRecovery.INTERRUPTED_STATUSES) {
            item.copy(
                status = KnowledgeItemEntity.STATUS_IDLE,
                errorCode = null,
                errorMessage = null,
            )
        } else {
            item
        }
        repository.updateItem(restored)
    }

    /**
     * 取条目正文（§5.3 第一步）。
     *
     * 文件走 [KnowledgeParser]；笔记直接读 `knowledge_note`；链接读抓取快照。
     * 目录条目在计划阶段已被排除，这里再兜一次。
     */
    private suspend fun readItemText(item: KnowledgeItemEntity): TextRead =
        when (item.type) {
            KnowledgeItemEntity.TYPE_FILE -> {
                val relativePath = item.relativePath ?: return TextRead.Failure(
                    KnowledgeErrorCode.PARSE_FAILED, "条目缺少 relative_path"
                )
                val file: File = repository.resolve(relativePath)
                when (val parsed = parser.parse(file, item.title)) {
                    is KnowledgeParseResult.Success -> TextRead.Ok(parsed.text)
                    is KnowledgeParseResult.Failure -> {
                        if (parsed.code != KnowledgeErrorCode.SCANNED_PDF_NO_TEXT ||
                            !item.title.endsWith(".pdf", ignoreCase = true)
                        ) {
                            TextRead.Failure(parsed.code, parsed.message)
                        } else {
                            when (val ocr = localPdfOcr.recognize(file)) {
                                is KnowledgeParseResult.Success -> TextRead.Ok(ocr.text)
                                is KnowledgeParseResult.Failure -> TextRead.Failure(ocr.code, ocr.message)
                            }
                        }
                    }
                }
            }

            KnowledgeItemEntity.TYPE_NOTE -> {
                val markdown = repository.getNote(item.id).orEmpty()
                if (markdown.length < MIN_INDEXABLE_TEXT_LENGTH) {
                    TextRead.Failure(KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT, "笔记正文过短")
                } else {
                    TextRead.Ok(markdown)
                }
            }

            KnowledgeItemEntity.TYPE_URL -> {
                val snapshot = repository.getUrlSnapshot(item.id)
                val markdownPath = snapshot?.markdownPath
                if (markdownPath == null) {
                    TextRead.Failure(
                        KnowledgeErrorCode.URL_FETCH_FAILED,
                        snapshot?.failureReason ?: "链接尚未抓取",
                    )
                } else {
                    val file = repository.resolve(markdownPath)
                    when (val parsed = parser.parse(file, "snapshot.md")) {
                        is KnowledgeParseResult.Success -> TextRead.Ok(parsed.text)
                        is KnowledgeParseResult.Failure -> TextRead.Failure(parsed.code, parsed.message)
                    }
                }
            }

            else -> TextRead.Failure(KnowledgeErrorCode.DIRECTORY_NOT_MIGRATED, "目录条目不参与索引")
        }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }
}

/** 网络类错误的启发式判定：`IOException` 之外，Ktor / OkHttp 会抛带这些名字的异常。 */
internal fun Throwable.isNetworkLike(): Boolean {
        var current: Throwable? = this
        var depth = 0
        while (current != null && depth < 8) {
            if (current is IOException) return true
            val name = current::class.java.simpleName
            if (name.contains("Timeout") || name.contains("Connect") || name.contains("Socket") ||
                name.contains("UnknownHost") || name.contains("Network")
            ) {
                return true
            }
            current = current.cause
            depth += 1
        }
        return false
}
